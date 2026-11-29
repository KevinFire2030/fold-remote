package kr.local.foldremote;

import android.app.Activity;
import android.app.KeyguardManager;
import android.graphics.Color;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.ByteArrayInputStream;

public final class ViewerActivity extends Activity {
  private String ip;
  private WebView web;
  private FrameLayout root;
  private View custom, error;
  private WebChromeClient.CustomViewCallback callback;
  private ViewerRotation rotation;
  private UnfoldRecovery unfold;
  private boolean viewerSession, viewerInUse;
  private final android.os.Handler handler =
      new android.os.Handler(android.os.Looper.getMainLooper());
  private final Runnable timeout =
      () -> {
        web.stopLoading();
        failure();
      };

  @Override
  @android.annotation.SuppressLint(
      "SetJavaScriptEnabled") // The peer viewer uses JS. Navigation and subresources are restricted
                              // to the selected Tailnet origin.
  public void onCreate(Bundle saved) {
    super.onCreate(saved);
    ip = getIntent().getStringExtra("ip");
    if (!Tailnet.isAddress(ip) || Tailnet.local(this).isEmpty()) {
      finish();
      return;
    }
    setVolumeControlStream(AudioManager.STREAM_MUSIC);
    unfold = new UnfoldRecovery(this, () -> viewerInUse && viewerSession && !isFinishing(), () -> {
      KeyguardManager guard = getSystemService(KeyguardManager.class);
      if (!guard.isKeyguardSecure()) guard.requestDismissKeyguard(this, null);
    });
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    root = new FrameLayout(this);
    setContentView(root);
    web = new WebView(this);
    root.addView(web);
    web.getSettings().setJavaScriptEnabled(true);
    web.getSettings().setAllowFileAccess(false);
    web.getSettings().setAllowContentAccess(false);
    web.getSettings().setMediaPlaybackRequiresUserGesture(false);
    rotation =
        new ViewerRotation(
            this,
            () ->
                web.evaluateJavascript(
                    "window.dispatchEvent(new Event('fold-physical-portrait'))", null));
    web.addJavascriptInterface(
        new Object() {
          @JavascriptInterface
          public void setViewerSession(boolean active) {
            runOnUiThread(() -> {
              if (web == null || web.getUrl() == null || !trusted(Uri.parse(web.getUrl()))) return;
              viewerSession = active;
              if (viewerSession && viewerInUse) unfold.start();
              else unfold.stop();
            });
          }

          @JavascriptInterface
          public void setOrientation(String value) {
            runOnUiThread(
                () -> {
                  if (custom != null && web.getUrl() != null && trusted(Uri.parse(web.getUrl())))
                    rotation.show(value);
                });
          }
        },
        "FoldDisplay");
    web.setWebViewClient(
        new WebViewClient() {
          @Override
          public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            return !trusted(r.getUrl());
          }

          @Override
          public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            if (trusted(r.getUrl()) || "blob".equals(r.getUrl().getScheme())) return null;
            return new WebResourceResponse(
                "text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
          }

          @Override
          public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
            if (r.isForMainFrame()) failure();
          }

          @Override
          public void onReceivedHttpError(WebView v, WebResourceRequest r, WebResourceResponse e) {
            if (r.isForMainFrame()) failure();
          }

          @Override
          public void onPageFinished(WebView v, String url) {
            if (trusted(Uri.parse(url))) {
              handler.removeCallbacks(timeout);
              setTitle(getIntent().getStringExtra("name"));
            }
          }
        });
    web.setWebChromeClient(
        new WebChromeClient() {
          @Override
          public void onShowCustomView(View view, CustomViewCallback cb) {
            if (custom != null) {
              cb.onCustomViewHidden();
              return;
            }
            custom = view;
            callback = cb;
            rotation.begin();
            root.addView(view, new FrameLayout.LayoutParams(-1, -1));
            if (Build.VERSION.SDK_INT >= 28) {
              WindowManager.LayoutParams a = getWindow().getAttributes();
              a.layoutInDisplayCutoutMode =
                  WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
              getWindow().setAttributes(a);
            }
            getWindow()
                .getDecorView()
                .setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
            web.evaluateJavascript("window.dispatchEvent(new Event('fold-display-ready'))", null);
          }

          @Override
          public void onHideCustomView() {
            leaveFullscreen();
          }
        });
    load();
  }

  private boolean trusted(Uri uri) {
    return "http".equals(uri.getScheme())
        && ip.equals(uri.getHost())
        && uri.getPort() == Tailnet.PORT
        && uri.getUserInfo() == null;
  }

  private void load() {
    if (error != null) {
      root.removeView(error);
      error = null;
    }
    handler.removeCallbacks(timeout);
    handler.postDelayed(timeout, 8000);
    web.setVisibility(View.VISIBLE);
    web.loadUrl(Tailnet.url(ip) + "/");
  }

  private void failure() {
    handler.removeCallbacks(timeout);
    if (error != null || isFinishing()) return;
    viewerSession = false;
    unfold.stop();
    leaveFullscreen();
    web.setVisibility(View.GONE);
    LinearLayout panel = new LinearLayout(this);
    panel.setOrientation(LinearLayout.VERTICAL);
    panel.setGravity(Gravity.CENTER);
    int pad = Math.round(24 * getResources().getDisplayMetrics().density);
    panel.setPadding(pad, pad, pad, pad);
    TextView title = new TextView(this);
    title.setText(getString(R.string.cannot_connect, getIntent().getStringExtra("name")));
    title.setTextSize(21);
    title.setTextColor(Color.WHITE);
    panel.addView(title);
    TextView prompt = new TextView(this);
    prompt.setText(R.string.connection_help);
    prompt.setTextSize(16);
    prompt.setPadding(0, pad, 0, pad);
    panel.addView(prompt);
    Button retry = new Button(this);
    retry.setText("다시 연결");
    retry.setOnClickListener(v -> load());
    panel.addView(retry);
    Button back = new Button(this);
    back.setText("기기 목록");
    back.setOnClickListener(v -> finish());
    panel.addView(back);
    error = panel;
    root.addView(panel, new FrameLayout.LayoutParams(-1, -1));
  }

  private void leaveFullscreen() {
    if (custom == null) return;
    root.removeView(custom);
    custom = null;
    rotation.end();
    getWindow().getDecorView().setSystemUiVisibility(0);
    if (callback != null) {
      callback.onCustomViewHidden();
      callback = null;
    }
  }

  @Override
  protected void onResume() {
    super.onResume();
    viewerInUse = true;
    if (viewerSession) unfold.start();
    if (rotation != null) rotation.setResumed(true);
  }

  @Override
  protected void onPause() {
    if (rotation != null) rotation.setResumed(false);
    super.onPause();
  }

  @Override protected void onUserLeaveHint() {
    super.onUserLeaveHint();
    viewerInUse = false;
    if (unfold != null) unfold.stop();
  }

  @Override
  public void onBackPressed() {
    if (custom != null) web.evaluateJavascript("document.exitFullscreen()", null);
    else super.onBackPressed();
  }

  @Override
  protected void onDestroy() {
    viewerInUse = false;
    if (unfold != null) unfold.stop();
    handler.removeCallbacksAndMessages(null);
    if (web != null) {
      leaveFullscreen();
      web.removeJavascriptInterface("FoldDisplay");
      root.removeView(web);
      web.destroy();
    }
    super.onDestroy();
  }
}
