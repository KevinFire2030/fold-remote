package kr.local.foldremote;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.content.Intent;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Patterns;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public final class RemoteAccess extends AccessibilityService {
  private static volatile RemoteAccess instance;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final LiveTouch touch = new LiveTouch(this);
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
    configureEvents();
  }

  static void configureEvents() {
    RemoteAccess s = instance;
    if (s == null) return;
    AccessibilityServiceInfo info = s.getServiceInfo();
    if (info == null) return;
    java.util.Set<String> packages=new java.util.LinkedHashSet<>();
    packages.add(Tailnet.APP);
    if(TaskPatterns.enabled(s))java.util.Collections.addAll(packages,AgentApps.YOUTUBE,"com.android.chrome","com.sec.android.app.sbrowser","com.github.android");
    AgentEndpoint agent=SharingService.agent();
    if(agent!=null) {
      agent.addSupportedPackages(packages);
      java.util.Collections.addAll(packages,AgentApps.CALCULATORS);
      java.util.Collections.addAll(packages,AgentApps.CLOCKS);
      java.util.Collections.addAll(packages,s.getPackageName(),"com.android.settings","com.android.printspooler","com.samsung.android.sm","com.sec.android.app.launcher","com.google.android.apps.nexuslauncher","com.android.launcher3");
      info.flags|=AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
    } else info.flags&=~(AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS);
    info.packageNames=packages.toArray(new String[0]);
    s.setServiceInfo(info);
  }

  @Override
  public void onDestroy() {
    main.removeCallbacksAndMessages(null);
    if (instance == this) instance = null;
    touch.reset();
    super.onDestroy();
  }

  @Override
  public void onInterrupt() {
    touch.reset();
  }

  @Override
  public void onAccessibilityEvent(AccessibilityEvent event) {
    if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && event.getPackageName() != null
        && TaskPatterns.enabled(this) && agentUnlocked())
      TaskPatterns.foreground(this, event.getPackageName().toString());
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

  static void touch(String action, float x, float y) {
    RemoteAccess service = instance;
    if (service != null) service.touch.offer(action, x, y);
  }

  static void resetTouch() {
    RemoteAccess service = instance;
    if (service != null) service.touch.reset();
  }

  static void key(int action) {
    RemoteAccess service = instance;
    if (service != null)
      service.main.post(
          () -> {
            if (service.inputAllowed()) service.performGlobalAction(action);
          });
  }

  boolean inputAllowed() {
    return instance == this && SharingService.active() && !AppAccessActivity.reviewing()
        && !getSystemService(KeyguardManager.class).isDeviceLocked();
  }

  static boolean deviceInteractive(android.content.Context context) {
    KeyguardManager guard=context.getSystemService(KeyguardManager.class);
    return context.getSystemService(PowerManager.class).isInteractive() && !guard.isDeviceLocked() && !guard.isKeyguardLocked();
  }

  private boolean agentUnlocked() { return deviceInteractive(this); }

  static RemoteAccess forAgent() {
    RemoteAccess s = instance;
    if (s == null) throw new IllegalStateException("폰의 Fold Remote 접근성 서비스가 준비되어야 합니다.");
    if (!s.agentUnlocked()) throw new IllegalStateException("폰 화면을 켜고 잠금을 풀어 주세요.");
    return s;
  }

  static AccessibilityNodeInfo agentRoot() {
    RemoteAccess service=instance;
    if(service==null || !service.agentUnlocked())return null;
    for(android.view.accessibility.AccessibilityWindowInfo window:service.getWindows()) {
      if(window.isFocused()) {
        if(window.getType()!=android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION)return null;
        AccessibilityNodeInfo root=window.getRoot();
        if(root!=null && root.refresh())return root;
        return null;
      }
    }
    return null;
  }

  static String agentForeground() {
    RemoteAccess service = instance;
    if (service == null || !service.agentUnlocked()) return "";
    AccessibilityNodeInfo root = agentRoot();
    if (root == null || root.getPackageName() == null) return "";
    String pkg = root.getPackageName().toString();
    String app = AgentApps.interactive(pkg);
    if (!app.isEmpty()) return app;
    switch (pkg) {
      case "com.android.settings": return "settings";
      case "com.android.chrome": case "com.sec.android.app.sbrowser": return "web";
      case "com.github.android": return "github";
      case "com.sec.android.app.launcher": case "com.google.android.apps.nexuslauncher":
      case "com.android.launcher3": return "home";
      case "kr.local.foldremote": return "fold_remote";
      default: return "other";
    }
  }

  static boolean focusedPackageIs(String pkg) {
    AccessibilityNodeInfo root = agentRoot();
    if (root == null) return false;
    try { return pkg.contentEquals(root.getPackageName() == null ? "" : root.getPackageName()); }
    finally { root.recycle(); }
  }

  // No text or node tree leaves the phone. Limit free-form input to the foreground work apps.
  static String agentSurface() {
    RemoteAccess s = instance;
    if (s == null || !s.agentUnlocked()) return "";
    AccessibilityNodeInfo root = agentRoot();
    if (root == null || root.getPackageName() == null) return "";
    String app = AgentApps.interactive(root.getPackageName().toString());
    if (app.isEmpty()) return "";
    AccessibilityNodeInfo field = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
    if(field==null)return app;
    if(field.isPassword())return "";
    if(!field.isEditable())return app;
    String id=field.getViewIdResourceName();
    boolean formula="calculator".equals(app) && ("com.sec.android.app.popupcalculator:id/calc_edt_formula".equals(id)
        || "com.google.android.calculator:id/formula".equals(id) || "com.android.calculator2:id/formula".equals(id));
    return formula ? app : "";
  }

  static boolean agentGesture(float x, float y, float endX, float endY, int duration, BooleanSupplier valid)
      throws InterruptedException {
    RemoteAccess s = forAgent();
    CountDownLatch done = new CountDownLatch(1);
    AtomicBoolean completed = new AtomicBoolean();
    long deadline = SystemClock.uptimeMillis() + 1500;
    s.main.post(() -> {
      if (SystemClock.uptimeMillis() > deadline || !valid.getAsBoolean()) { done.countDown(); return; }
      Path path = new Path(); path.moveTo(x,y);
      if (x != endX || y != endY) path.lineTo(endX,endY);
      GestureDescription gesture = new GestureDescription.Builder()
          .addStroke(new GestureDescription.StrokeDescription(path,0,duration)).build();
      boolean accepted = s.dispatchGesture(gesture, new GestureResultCallback() {
        @Override public void onCompleted(GestureDescription g) { completed.set(true); done.countDown(); }
        @Override public void onCancelled(GestureDescription g) { done.countDown(); }
      }, s.main);
      if (!accepted) done.countDown();
    });
    return done.await(3, TimeUnit.SECONDS) && completed.get();
  }
}
