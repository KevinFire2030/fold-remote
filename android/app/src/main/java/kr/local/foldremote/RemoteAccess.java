package kr.local.foldremote;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.content.Intent;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Patterns;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public final class RemoteAccess extends AccessibilityService {
  private static volatile RemoteAccess instance;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final LinkedHashMap<String, JSONObject> found = new LinkedHashMap<>();
  private long deadline;
  private String account, local;
  private int previousCount = -1;
  private final Runnable inspect = this::readDirectory;

  static boolean enabled() {
    return instance != null;
  }

  static boolean requestDirectory() {
    RemoteAccess service = instance;
    if (service == null) return false;
    service.deadline = SystemClock.elapsedRealtime() + 20000;
    service.account = "";
    service.local = Tailnet.local(service);
    service.found.clear();
    service.previousCount = -1;
    service.schedule(350);
    return true;
  }

  private void schedule(int delay) {
    main.removeCallbacks(inspect);
    main.postDelayed(inspect, delay);
  }

  @Override
  protected void onServiceConnected() {
    instance = this;
  }

  @Override
  public void onDestroy() {
    main.removeCallbacksAndMessages(null);
    if (instance == this) instance = null;
    super.onDestroy();
  }

  @Override
  public void onInterrupt() {}

  @Override
  public void onAccessibilityEvent(AccessibilityEvent event) {
    if (deadline != 0
        && Tailnet.APP.contentEquals(event.getPackageName() == null ? "" : event.getPackageName()))
      schedule(250);
  }

  private void finishImport(boolean success) {
    deadline = 0;
    main.removeCallbacks(inspect);
    if (success) Tailnet.save(this, account, local, new JSONArray(found.values()));
    found.clear();
    Intent back =
        new Intent(this, MainActivity.class)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("directoryResult", success);
    startActivity(back);
  }

  private void readDirectory() {
    if (deadline == 0) return;
    if (SystemClock.elapsedRealtime() >= deadline) {
      finishImport(false);
      return;
    }
    AccessibilityNodeInfo root = getRootInActiveWindow();
    if (root == null
        || !Tailnet.APP.contentEquals(root.getPackageName() == null ? "" : root.getPackageName())) {
      schedule(500);
      return;
    }
    ArrayList<String> labels = new ArrayList<>();
    AccessibilityNodeInfo[] scroll = {null};
    collect(root, labels, scroll, 0);
    for (String label : labels) {
      if (Patterns.EMAIL_ADDRESS.matcher(label).matches()) {
        account = label;
        break;
      }
    }
    // Device rows in the Tailscale client expose their name immediately before the address.
    for (int i = 1; i < labels.size(); i++) {
      String ip = labels.get(i), name = labels.get(i - 1);
      if (!Tailnet.isAddress(ip) || name.length() > 160 || Tailnet.isAddress(name)) continue;
      try {
        found.put(ip, new JSONObject().put("name", name).put("ip", ip));
      } catch (JSONException ignored) {
      }
    }
    if (!account.isEmpty() && found.containsKey(local)) {
      if (scroll[0] != null && found.size() != previousCount) {
        previousCount = found.size();
        if (scroll[0].performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
          schedule(500);
          return;
        }
      }
      if (local.equals(Tailnet.local(this))) {
        finishImport(true);
        return;
      }
    }
    schedule(500);
  }

  private void collect(
      AccessibilityNodeInfo node,
      ArrayList<String> labels,
      AccessibilityNodeInfo[] scroll,
      int depth) {
    if (depth > 35
        || labels.size() > 1000
        || node.isEditable()
        || node.isPassword()
        || "android.webkit.WebView"
            .contentEquals(node.getClassName() == null ? "" : node.getClassName())) return;
    CharSequence label = node.getText();
    if (label != null && label.length() > 0 && label.length() <= 254)
      labels.add(label.toString().trim());
    if (node.isScrollable()) scroll[0] = node;
    for (int i = 0; i < node.getChildCount(); i++) {
      AccessibilityNodeInfo child = node.getChild(i);
      if (child != null) collect(child, labels, scroll, depth + 1);
    }
  }

  static void gesture(Path path, long duration) {
    RemoteAccess service = instance;
    if (service == null) return;
    service.main.post(
        () -> {
          if (!service.inputAllowed()) return;
          GestureDescription.StrokeDescription stroke =
              new GestureDescription.StrokeDescription(path, 0, duration);
          service.dispatchGesture(
              new GestureDescription.Builder().addStroke(stroke).build(), null, null);
        });
  }

  static void key(int action) {
    RemoteAccess service = instance;
    if (service != null)
      service.main.post(
          () -> {
            if (service.inputAllowed()) service.performGlobalAction(action);
          });
  }

  private boolean inputAllowed() {
    return SharingService.active() && !getSystemService(KeyguardManager.class).isDeviceLocked();
  }
}
