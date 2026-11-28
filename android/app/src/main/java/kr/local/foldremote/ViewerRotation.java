package kr.local.foldremote;

import android.app.Activity;
import android.content.pm.ActivityInfo;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.OrientationEventListener;
import android.view.Surface;

final class ViewerRotation {
    private final Activity activity;
    private final Runnable onPortrait;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final OrientationEventListener sensor;
    private final ContentObserver rotationSetting;
    private boolean open, resumed, watching, sawLandscape, portraitPending, lockedLandscape;
    private int previousOrientation;
    private String remote = "auto";

    ViewerRotation(Activity activity, Runnable onPortrait) {
        this.activity = activity;
        this.onPortrait = onPortrait;
        sensor = new OrientationEventListener(activity) {
            @Override public void onOrientationChanged(int degrees) { sampleTilt(degrees); }
        };
        // Also honor a deliberate Android rotation change, including scrcpy's
        // rotate-device command, while the activity is displaying landscape.
        rotationSetting = new ContentObserver(handler) {
            @Override public void onChange(boolean selfChange) { readRotationSetting(); }
        };
    }

    void begin() {
        previousOrientation = activity.getRequestedOrientation();
        open = true;
    }

    void show(String direction) {
        if (!open || direction.equals(remote)) return;
        int requested;
        switch (direction) {
            case "landscape": requested = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE; break;
            case "portrait": requested = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT; break;
            case "auto": requested = previousOrientation; break;
            default: return;
        }
        remote = direction;
        activity.setRequestedOrientation(requested);
        updateWatch();
    }

    void end() {
        if (!open) return;
        open = false;
        remote = "auto";
        updateWatch();
        activity.setRequestedOrientation(previousOrientation);
    }

    void setResumed(boolean value) {
        resumed = value;
        updateWatch();
    }

    private void updateWatch() {
        boolean needed = open && resumed && "landscape".equals(remote);
        if (watching == needed) return;
        watching = needed;
        sawLandscape = lockedLandscape = false;
        cancelPortrait();
        if (needed) {
            if (sensor.canDetectOrientation()) sensor.enable();
            activity.getContentResolver().registerContentObserver(
                    Settings.System.getUriFor(Settings.System.USER_ROTATION), false, rotationSetting);
            activity.getContentResolver().registerContentObserver(
                    Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION), false, rotationSetting);
            readRotationSetting();
        } else {
            sensor.disable();
            activity.getContentResolver().unregisterContentObserver(rotationSetting);
        }
    }

    private void readRotationSetting() {
        if (!watching) return;
        boolean locked = Settings.System.getInt(activity.getContentResolver(),
                Settings.System.ACCELEROMETER_ROTATION, 1) == 0;
        int rotation = Settings.System.getInt(activity.getContentResolver(), Settings.System.USER_ROTATION, 0);
        boolean landscape = rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270;
        if (lockedLandscape && locked && !landscape) onPortrait.run();
        lockedLandscape = locked && landscape;
    }

    private final Runnable confirmPortrait = this::confirmPhysicalPortrait;

    private void confirmPhysicalPortrait() {
        portraitPending = false;
        if (watching && sawLandscape) {
            sawLandscape = false;
            onPortrait.run();
        }
    }

    private void cancelPortrait() {
        handler.removeCallbacks(confirmPortrait);
        portraitPending = false;
    }

    private void sampleTilt(int degrees) {
        if (!watching) return;
        if (degrees == OrientationEventListener.ORIENTATION_UNKNOWN) { cancelPortrait(); return; }
        int nearest = ((degrees + 45) / 90) % 4;
        int difference = Math.abs((degrees - nearest * 90 + 540) % 360 - 180);
        if (difference > 27) { cancelPortrait(); return; }
        if (nearest % 2 != 0) {
            sawLandscape = true;
            cancelPortrait();
        } else if (sawLandscape && !portraitPending) {
            portraitPending = true;
            handler.postDelayed(confirmPortrait, 250);
        }
    }
}
