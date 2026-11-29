package kr.local.foldremote;

import android.app.KeyguardManager;
import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import java.util.function.BooleanSupplier;

/** Follows a physical open → closed → open cycle within the current remote session. */
final class UnfoldRecovery implements SensorEventListener {
  private final SensorManager sensors;
  private final Sensor hinge;
  private final PowerManager power;
  private final KeyguardManager keyguard;
  private final BooleanSupplier connected;
  private final Runnable returnToContent;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final Runnable checkScreen = this::onSystemWake;
  private boolean watching, seenOpen, foldedInSession;
  private long wakeDeadline;

  UnfoldRecovery(Context context, BooleanSupplier connected, Runnable returnToContent) {
    sensors = context.getSystemService(SensorManager.class);
    Sensor sensor = null;
    if (Build.VERSION.SDK_INT >= 30 && sensors != null) {
      sensor = sensors.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE, true);
      if (sensor == null) sensor = sensors.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE);
    }
    hinge = sensor;
    power = context.getSystemService(PowerManager.class);
    keyguard = context.getSystemService(KeyguardManager.class);
    this.connected = connected;
    this.returnToContent = returnToContent;
  }

  void start() {
    if (!watching && hinge != null)
      watching = sensors.registerListener(this, hinge, SensorManager.SENSOR_DELAY_NORMAL, main);
  }

  void stop() {
    if (watching) sensors.unregisterListener(this);
    main.removeCallbacks(checkScreen);
    watching = seenOpen = foldedInSession = false;
  }

  @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}

  @Override public void onSensorChanged(SensorEvent event) {
    if (!watching) return;
    float angle = event.values[0];
    if (angle <= 15) {
      main.removeCallbacks(checkScreen);
      if (seenOpen) {
        foldedInSession = connected.getAsBoolean();
        if (foldedInSession) Log.d("FoldUnfold", "Physical closure during remote session");
      }
      seenOpen = false;
    } else if (angle >= 150) {
      seenOpen = true;
      if (!foldedInSession) return;
      foldedInSession = false;
      wakeDeadline = SystemClock.uptimeMillis() + 1800;
      onSystemWake();
    }
  }

  private void onSystemWake() {
    if (!watching || !connected.getAsBoolean() || keyguard.isKeyguardSecure()) return;
    if (power.isInteractive()) {
      if (keyguard.isKeyguardLocked()) {
        Log.i("FoldUnfold", "Physical unfold with active session and swipe keyguard");
        returnToContent.run();
      }
    } else if (SystemClock.uptimeMillis() < wakeDeadline) {
      // Samsung wakes the inner panel on unfolding. Its power event can follow the hinge event.
      main.postDelayed(checkScreen, 100);
    }
  }
}
