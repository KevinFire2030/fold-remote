package kr.local.foldremote;

import android.app.Activity;
import android.os.Bundle;
import android.media.AudioManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebChromeClient;
import android.net.Uri;
import android.view.View;
import android.view.WindowManager;
import android.os.Build;
import android.widget.FrameLayout;

public class MainActivity extends Activity {
    private String relayHost;
    private WebView web;
    private View fullScreenView;
    private WebChromeClient.CustomViewCallback fullScreenCallback;
    private ViewerRotation rotation;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        relayHost = getString(R.string.fold_remote_host);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setMediaPlaybackRequiresUserGesture(false);
        rotation = new ViewerRotation(this, () -> web.evaluateJavascript(
                "window.dispatchEvent(new Event('fold-physical-portrait'))", null));
        web.addJavascriptInterface(new Object() {
            @JavascriptInterface public void setOrientation(String direction) {
                runOnUiThread(() -> {
                    if (fullScreenView == null || direction == null || web.getUrl() == null) return;
                    Uri page = Uri.parse(web.getUrl());
                    if ("https".equals(page.getScheme()) && relayHost.equals(page.getHost()) && page.getPort() == 9443) {
                        rotation.show(direction);
                    }
                });
            }
        }, "FoldDisplay");
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onShowCustomView(View view, CustomViewCallback callback) {
                if (fullScreenView != null) { callback.onCustomViewHidden(); return; }
                fullScreenView = view;
                fullScreenCallback = callback;
                rotation.begin();
                if (Build.VERSION.SDK_INT >= 28) {
                    WindowManager.LayoutParams attrs = getWindow().getAttributes();
                    attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                    getWindow().setAttributes(attrs);
                }
                ((FrameLayout) getWindow().getDecorView()).addView(view, new FrameLayout.LayoutParams(-1, -1));
                getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
                web.evaluateJavascript("window.dispatchEvent(new Event('fold-display-ready'))", null);
            }
            @Override public void onHideCustomView() {
                if (fullScreenView == null) return;
                ((FrameLayout) getWindow().getDecorView()).removeView(fullScreenView);
                fullScreenView = null;
                rotation.end();
                getWindow().getDecorView().setSystemUiVisibility(0);
                if (Build.VERSION.SDK_INT >= 28) {
                    WindowManager.LayoutParams attrs = getWindow().getAttributes();
                    attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
                    getWindow().setAttributes(attrs);
                }
                fullScreenCallback.onCustomViewHidden();
                fullScreenCallback = null;
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, android.webkit.WebResourceRequest request) {
                Uri uri = request.getUrl();
                return !"https".equals(uri.getScheme()) || !relayHost.equals(uri.getHost()) || uri.getPort() != 9443;
            }
        });
        setContentView(web);
        web.loadUrl("https://" + relayHost + ":9443/");
    }
    @Override protected void onResume() { super.onResume(); rotation.setResumed(true); }
    @Override protected void onPause() { rotation.setResumed(false); super.onPause(); }
    @Override public void onBackPressed() { if (fullScreenView != null) web.evaluateJavascript("document.exitFullscreen()", null); else if (web.canGoBack()) web.goBack(); else super.onBackPressed(); }
}
