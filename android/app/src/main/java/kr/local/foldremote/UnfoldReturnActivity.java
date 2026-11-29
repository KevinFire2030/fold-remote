package kr.local.foldremote;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.TextView;

/** A short, visible system-keyguard handoff; closing this task reveals the shared app. */
public final class UnfoldReturnActivity extends Activity {
  private final Handler main = new Handler(Looper.getMainLooper());
  private boolean requested;

  static void forSharedScreen(Context context) {
    try {
      context.startActivity(new Intent(context, UnfoldReturnActivity.class)
          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
          .putExtra("viewer", SharingService.viewer()));
    } catch (SecurityException e) {
      android.util.Log.i("FoldUnfold", "Android declined the unfold activity", e);
    }
  }

  @Override protected void onCreate(Bundle state) {
    super.onCreate(state);
    KeyguardManager guard = getSystemService(KeyguardManager.class);
    String peer = getIntent().getStringExtra("viewer");
    if (peer == null || !peer.equals(SharingService.viewer()) || !SharingService.connected()
        || guard.isKeyguardSecure() || !guard.isKeyguardLocked()) {
      finishAndRemoveTask();
      return;
    }
    if (android.os.Build.VERSION.SDK_INT >= 27) setShowWhenLocked(true);
    TextView message = new TextView(this);
    message.setText("Fold Remote · 펼친 화면으로 돌아가는 중");
    message.setGravity(Gravity.CENTER);
    setContentView(message);
    main.postDelayed(this::finishAndRemoveTask, 2500);
  }

  @Override public void onWindowFocusChanged(boolean hasFocus) {
    super.onWindowFocusChanged(hasFocus);
    if (!hasFocus || requested || isFinishing()) return;
    requested = true;
    KeyguardManager guard = getSystemService(KeyguardManager.class);
    if (!SharingService.connected() || guard.isKeyguardSecure() || !guard.isKeyguardLocked()) {
      finishAndRemoveTask();
      return;
    }
    guard.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
      @Override public void onDismissSucceeded() { finishAndRemoveTask(); }
      @Override public void onDismissCancelled() { finishAndRemoveTask(); }
      @Override public void onDismissError() { finishAndRemoveTask(); }
    });
  }

  @Override protected void onDestroy() {
    main.removeCallbacksAndMessages(null);
    super.onDestroy();
  }
}
