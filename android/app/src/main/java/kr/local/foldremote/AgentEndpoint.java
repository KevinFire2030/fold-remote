package kr.local.foldremote;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;
import fi.iki.elonen.NanoHTTPD;
import fi.iki.elonen.NanoHTTPD.IHTTPSession;
import fi.iki.elonen.NanoHTTPD.Response;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.json.JSONException;
import org.json.JSONObject;

/** Phone side of the stdio MCP adapter. Lives exactly as long as the owner's AI sharing session. */
final class AgentEndpoint {
  final AgentPairing pairing;
  private final Context context;
  private final DirectServer server;
  private final PlayTasks catalog;
  private final android.os.PowerManager.WakeLock activeScreen;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final Semaphore operation = new Semaphore(1);
  private volatile boolean stopped;
  private String ticket;
  private String surface;
  private int epoch;
  private long observed;
  private Review pendingReview;

  static final class Review {
    final String id = UUID.randomUUID().toString();
    final String fingerprint;
    final Set<String> packages;
    Review(String fingerprint, Set<String> packages) { this.fingerprint = fingerprint; this.packages = packages; }
  }

  synchronized Review review() {
    if (!live() || (pendingReview != null && !pendingReview.fingerprint.equals(pairing.pairedFingerprint())))
      pendingReview = null;
    return pendingReview;
  }

  synchronized void finishReview(Review reviewed) {
    if (pendingReview == reviewed) pendingReview = null;
  }

  private synchronized JSONObject requestReview(JSONObject args, String auth) throws JSONException {
    Set<String> requested = AllowedApps.requested(args.getJSONArray("packages"));
    if (!authenticated(auth)) throw new IllegalStateException("PC 등록이 종료됐습니다.");
    Review active = review();
    if (active != null && !active.packages.equals(requested))
      return new JSONObject().put("state","another_review_pending");
    if (active == null) pendingReview = new Review(pairing.pairedFingerprint(),requested);
    return new JSONObject().put("state","pending_local_review").put("requestId",pendingReview.id)
        .put("requested",requested.size());
  }

  AgentEndpoint(Context c, DirectServer s, String self, String pc) {
    context = c;
    server = s;
    catalog = new PlayTasks(c);
    // Keep an already unlocked display available while an authenticated PC is actively using it.
    // There is no wake-up flag. Screen-off, lock and projection revocation still end access.
    activeScreen=c.getSystemService(android.os.PowerManager.class).newWakeLock(
        android.os.PowerManager.SCREEN_DIM_WAKE_LOCK,"FoldRemote:ActiveAiSession");
    activeScreen.setReferenceCounted(false);
    pairing = new AgentPairing(c,self,pc);
  }

  synchronized void stop() {
    stopped=true;
    if(activeScreen.isHeld())activeScreen.release();
  }

  private synchronized void keepInteractive() {
    if(!stopped)activeScreen.acquire(45_000L);
  }

  private boolean live() { return !stopped && SharingService.agent() == this; }
  void addSupportedPackages(Set<String> packages) {
    catalog.addSupportedPackages(packages);
    for (String pkg : AllowedApps.savedPackages(context)) if (AllowedApps.allowed(context,pkg)) packages.add(pkg);
  }
  private boolean authenticated(String auth) { return live() && pairing.accepts(auth); }

  Response serve(IHTTPSession request) {
    try {
      if (!live() || request.getMethod() != NanoHTTPD.Method.POST || request.getHeaders().containsKey("origin"))
        return error(Response.Status.FORBIDDEN,"PC의 MCP 어댑터로 접속하세요.");
      String path = request.getUri();
      boolean pair = "/ai/v1/pair".equals(path);
      if (!pair && !"/ai/v1/action".equals(path)) return error(Response.Status.NOT_FOUND,"지원하지 않는 경로입니다.");
      String auth = request.getHeaders().get("authorization");
      if (!pair && !authenticated(auth)) return error(Response.Status.UNAUTHORIZED,"이 PC를 폰에서 등록하세요.");
      String type = request.getHeaders().get("content-type");
      if (type == null || !type.split(";",2)[0].trim().toLowerCase(Locale.ROOT).equals("application/json")
          || request.getHeaders().containsKey("transfer-encoding")) throw new IllegalArgumentException("JSON 요청이 필요합니다.");
      String length = request.getHeaders().get("content-length");
      if (length == null || !length.matches("[0-9]{1,5}")) throw new IllegalArgumentException("잘못된 요청 크기입니다.");
      int size = Integer.parseInt(length);
      if (size < 2 || size > (pair ? 4096 : 16384)) throw new IllegalArgumentException("요청이 너무 깁니다.");
      byte[] data = new byte[size];
      InputStream in = request.getInputStream();
      for (int i=0;i<size;) {
        int n=in.read(data,i,size-i);
        if(n<=0) throw new IllegalArgumentException("요청이 중단됐습니다.");
        i+=n;
      }
      JSONObject input = new JSONObject(new String(data, StandardCharsets.UTF_8));
      if (size > 4096 && !"request_apps".equals(input.optString("action")))
        throw new IllegalArgumentException("요청이 너무 깁니다.");
      if (pair) {
        if(!RemoteAccess.deviceInteractive(context))return error(Response.Status.CONFLICT,"폰 화면을 켜고 잠금을 풀어 주세요.");
        return ok(new JSONObject().put("state",pairing.request(input.getString("fingerprint"))));
      }
      if (!operation.tryAcquire()) return error(Response.Status.CONFLICT,"다른 폰 작업이 진행 중입니다.");
      try {
        if (!authenticated(auth)) return error(Response.Status.UNAUTHORIZED,"PC 등록이 종료됐습니다.");
        JSONObject args = input.optJSONObject("arguments");
        return ok(action(input.getString("action"), args == null ? new JSONObject() : args, auth));
      } finally { operation.release(); }
    } catch (IllegalArgumentException | IllegalStateException e) {
      return error(Response.Status.BAD_REQUEST,e.getMessage());
    } catch (JSONException e) {
      return error(Response.Status.BAD_REQUEST,"요청 형식을 확인하세요.");
    } catch (Exception e) {
      return error(Response.Status.INTERNAL_ERROR,"Android에서 작업을 완료하지 못했습니다.");
    }
  }

  private JSONObject action(String action, JSONObject args, String auth) throws Exception {
    if ("status".equals(action)) {
      AudioManager audio = context.getSystemService(AudioManager.class);
      JSONObject out = new JSONObject().put("model",android.os.Build.MODEL)
          .put("version",context.getPackageManager().getPackageInfo(context.getPackageName(),0).versionName)
          .put("mediaVolume",audio.getStreamVolume(AudioManager.STREAM_MUSIC))
          .put("maxMediaVolume",audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
          .put("patternsEnabled",TaskPatterns.enabled(context));
      boolean unlocked=RemoteAccess.deviceInteractive(context);
      if(unlocked)keepInteractive();
      return out.put("unlocked",unlocked).put("accessibilityAvailable",RemoteAccess.enabled()).put("foreground",RemoteAccess.agentForeground())
          .put("interactiveApp",RemoteAccess.agentSurface());
    }
    RemoteAccess.forAgent();
    keepInteractive();
    if (AppAccessActivity.reviewing() && !"allowed_apps".equals(action) && !"request_apps".equals(action))
      throw new IllegalStateException("폰에서 앱 허용 목록을 검토하고 있습니다.");
    switch(action) {
      case "allowed_apps": {
        Review r = review();
        return new JSONObject().put("apps",AllowedApps.visibleGrants(context))
            .put("pendingReview",r == null ? JSONObject.NULL : r.id);
      }
      case "request_apps": return requestReview(args,auth);
      case "open_package": return openPackage(AllowedApps.packageName(args.getString("package")),auth);
      case "check_package": {
        String pkg = AllowedApps.packageName(args.getString("package"));
        return onUi(auth,() -> checkPackage(pkg));
      }
      case "play": {
        int rank=args.getInt("rank");
        switch(args.getString("mode")) {
          case "info": return catalog.info(rank);
          case "store": return launch(catalog.store(rank),auth);
          case "open": return launch(catalog.start(rank,false),auth);
          case "start": return launch(catalog.start(rank,true),auth);
          case "advance": return onUi(auth,() -> catalog.inspect(rank,true));
          case "inspect": return onUi(auth,() -> catalog.inspect(rank,false));
          case "google_sign_in": return onUi(auth,() -> catalog.signIn(rank,true));
          case "sign_in_options": return onUi(auth,() -> catalog.signIn(rank,false));
          case "skip_intro": return onUi(auth,() -> catalog.skipIntro(rank));
          default: throw new IllegalArgumentException("지원하는 앱 동작을 선택하세요.");
        }
      }
      case "theme": {
        String mode=args.getString("mode");
        if(!"light".equals(mode) && !"dark".equals(mode))throw new IllegalArgumentException("light 또는 dark를 선택하세요.");
        return onUi(auth,() -> {
          android.view.accessibility.AccessibilityNodeInfo root=RemoteAccess.agentRoot();
          if(root==null || !"com.android.settings".contentEquals(String.valueOf(root.getPackageName())))throw new IllegalStateException("디스플레이 설정을 먼저 여세요.");
          org.json.JSONArray choices=new org.json.JSONArray("dark".equals(mode)? new String[]{"다크","Dark"} : new String[]{"라이트","Light"});
          String selected=PlayTasks.match(root,choices,true);
          if(selected.isEmpty())throw new IllegalStateException("디스플레이 설정에서 해당 테마 선택 항목을 찾지 못했습니다.");
          return new JSONObject().put("selected",selected);
        });
      }
      case "settings": return launch(DeviceActions.settings(context,args.getString("page")),auth);
      case "settings_read": return DeviceActions.panel(args.getString("page"));
      case "clock_read": return DeviceActions.clockVisible(args.getString("view"),args.optString("label",""));
      case "device_state": return DeviceActions.state(context);
      case "clock":
        if("disable_named".equals(args.getString("mode")))return onUi(auth,() -> DeviceActions.disableNamedAlarm(args.getString("label")));
        return launch(DeviceActions.clock(args),auth);
      case "stream_volume": return onUi(auth,() -> DeviceActions.volume(context,args.getString("stream"),args.getInt("level")));
      case "screen": {
        String app = RemoteAccess.agentSurface();
        DirectServer.AgentImage frame = server.agentImage(app);
        if (frame == null || !app.equals(RemoteAccess.agentSurface()))
          throw new IllegalStateException("지원하는 앱(유튜브·계산기·시계)을 열고 전체 화면이 보일 때 다시 요청하세요.");
        ticket = UUID.randomUUID().toString(); surface = app; epoch = frame.epoch; observed = SystemClock.elapsedRealtime();
        return new JSONObject().put("snapshot",ticket).put("app",app).put("width",frame.width).put("height",frame.height)
            .put("jpeg",Base64.encodeToString(frame.jpeg,Base64.NO_WRAP));
      }
      case "tap": case "swipe": {
        String token = args.getString("snapshot");
        if (!token.equals(ticket) || SystemClock.elapsedRealtime()-observed > 20_000)
          throw new IllegalStateException("새 화면을 조회한 뒤 그 snapshot을 사용하세요.");
        ticket=null;
        final String app=surface; final int expected=epoch;
        DirectServer.AgentImage frame=server.agentImage(app);
        if(frame==null || frame.epoch!=expected || !app.equals(RemoteAccess.agentSurface()))
          throw new IllegalStateException("화면이 바뀌었습니다. 새 화면을 조회하세요.");
        float x = coord(args,"x",frame.width), y = coord(args,"y",frame.height);
        boolean swipe = "swipe".equals(action);
        float x2 = swipe ? coord(args,"toX",frame.width) : x, y2 = swipe ? coord(args,"toY",frame.height) : y;
        boolean done=RemoteAccess.agentGesture(x,y,x2,y2,swipe?320:65, () -> authenticated(auth)
            && expected==server.displayEpoch() && app.equals(RemoteAccess.agentSurface()));
        if (!done) throw new IllegalStateException("터치가 취소됐습니다. 현재 화면을 확인하세요.");
        return new JSONObject().put("gesture","completed");
      }
      case "open": {
        String app=args.getString("app");
        return launch(AgentApps.launch(context,app),auth);
      }
      case "navigate": {
        String key=args.getString("key");
        if (!"home".equals(key) && !"back".equals(key)) throw new IllegalArgumentException("home 또는 back을 선택하세요.");
        ticket=null;
        return onUi(auth, () -> {
          if ("back".equals(key) && RemoteAccess.agentSurface().isEmpty())
            throw new IllegalStateException("뒤로 가기는 현재 작업 앱에서 사용할 수 있습니다.");
          boolean ok=RemoteAccess.forAgent().performGlobalAction("home".equals(key)
              ? AccessibilityService.GLOBAL_ACTION_HOME : AccessibilityService.GLOBAL_ACTION_BACK);
          if (!ok) throw new IllegalStateException("Android 탐색이 거부됐습니다.");
          return new JSONObject().put("navigation","requested");
        });
      }
      case "volume": {
        int level=args.getInt("level"); AudioManager audio=context.getSystemService(AudioManager.class);
        if (level<0 || level>audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
          throw new IllegalArgumentException("status에 표시된 미디어 음량 범위를 사용하세요.");
        return onUi(auth, () -> {
          audio.setStreamVolume(AudioManager.STREAM_MUSIC,level,0);
          return new JSONObject().put("mediaVolume",audio.getStreamVolume(AudioManager.STREAM_MUSIC));
        });
      }
      case "patterns": case "suggest": {
        int limit = "patterns".equals(action) ? 80 : 8;
        return new JSONObject().put("enabled",TaskPatterns.enabled(context))
            .put("items",TaskPatterns.suggestions(context,args.optString("query",""),limit));
      }
      case "remember": {
        String kind=args.getString("kind");
        if(!java.util.Arrays.asList(TaskPatterns.KINDS).contains(kind))throw new IllegalArgumentException("지원하는 검색, 채널, 영상 중에서 선택하세요.");
        return TaskPatterns.remember(context,kind,args.getString("value"),args.optString("label",""),false);
      }
      case "search": {
        String kind=args.getString("service");
        if (!"web".equals(kind) && !"youtube".equals(kind) && !"github".equals(kind))
          throw new IllegalArgumentException("web, youtube, github 중에서 선택하세요.");
        String q=TaskPatterns.value(kind,args.getString("query"));
        JSONObject result=launch(AgentApps.task(context,kind,q),auth);
        if (TaskPatterns.enabled(context) && args.optBoolean("remember",true)) TaskPatterns.remember(context,kind,q,"",true);
        return result;
      }
      case "resume": {
        JSONObject row=TaskPatterns.find(context,args.getString("id"));
        String video=args.has("video") ? TaskPatterns.value("video",args.getString("video")) : null;
        if(video!=null && !"channel".equals(row.getString("kind"))) throw new IllegalArgumentException("채널 작업을 선택하세요.");
        JSONObject result=launch(AgentApps.task(context,video==null?row.getString("kind"):"video",
            video==null?row.getString("value"):video),auth);
        TaskPatterns.used(context,row.getString("id"),video);
        return result;
      }
      default: throw new IllegalArgumentException("지원하지 않는 작업입니다.");
    }
  }

  private float coord(JSONObject args, String key, int size) throws JSONException {
    Object value=args.get(key);
    if (!(value instanceof Number)) throw new IllegalArgumentException("좌표는 0~1 사이 숫자입니다.");
    double n=((Number)value).doubleValue();
    if (!Double.isFinite(n) || n<0 || n>1) throw new IllegalArgumentException("좌표는 0~1 범위입니다.");
    return (float)(n*(size-1));
  }

  private JSONObject checkPackage(String pkg) throws JSONException {
    boolean granted = AllowedApps.allowed(context,pkg);
    boolean focused = granted && RemoteAccess.focusedPackageIs(pkg);
    return new JSONObject().put("package",pkg).put("allowed",granted).put("foregroundVerified",focused)
        .put("state",!granted ? "not_allowed" : focused ? "foreground" : "foreground_unverified");
  }

  private JSONObject openPackage(String pkg, String auth) throws Exception {
    ticket = null;
    JSONObject result = onUi(auth,() -> {
      JSONObject r = new JSONObject().put("package",pkg).put("launchRequested",false).put("foregroundVerified",false);
      if (!AllowedApps.allowed(context,pkg)) return r.put("state","not_allowed");
      Intent i = AllowedApps.launchIntent(context,pkg);
      if (i == null) return r.put("state","not_launchable");
      try { start(i); }
      catch (IllegalStateException e) { return r.put("state","launch_rejected").put("detail",e.getMessage()); }
      return r.put("launchRequested",true).put("state","foreground_unverified");
    });
    if (!result.getBoolean("launchRequested")) return result;
    long started = SystemClock.elapsedRealtime(), matchingSince = -1;
    do {
      SystemClock.sleep(150);
      JSONObject check = onUi(auth,() -> checkPackage(pkg));
      if (!check.getBoolean("allowed")) return result.put("state","approval_revoked");
      long now = SystemClock.elapsedRealtime();
      if (check.getBoolean("foregroundVerified")) {
        if (matchingSince < 0) matchingSince = now;
        if (now - matchingSince >= 600)
          return result.put("state","foreground").put("foregroundVerified",true).put("elapsedMs",now-started);
      } else matchingSince = -1;
    } while (SystemClock.elapsedRealtime() - started < 3600);
    return result.put("elapsedMs",SystemClock.elapsedRealtime()-started);
  }

  private void start(Intent i) {
    // One UI can bring the previous settings panel to the front unless the target is reordered.
    String action=i.getAction();
    if(action!=null && (action.startsWith("android.settings.") || "com.android.settings.TTS_SETTINGS".equals(action)))
      i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
    try { RemoteAccess.forAgent().startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
    catch (android.content.ActivityNotFoundException e) { throw new IllegalStateException("이 Android 기기에 해당 작업을 여는 앱이 없습니다."); }
    catch (SecurityException e) { throw new IllegalStateException("Android 또는 대상 앱이 이 작업의 외부 실행을 제한합니다."); }
  }

  private JSONObject launch(Intent i, String auth) throws Exception {
    ticket=null;
    return onUi(auth, () -> { start(i); return new JSONObject().put("launch","requested"); });
  }

  private JSONObject onUi(String auth, Callable<JSONObject> call) throws Exception {
    FutureTask<JSONObject> work=new FutureTask<>(() -> {
      if (!authenticated(auth)) throw new IllegalStateException("AI 공유가 종료됐습니다.");
      RemoteAccess.forAgent();
      if (AppAccessActivity.reviewing()) throw new IllegalStateException("폰에서 앱 허용 목록을 검토하고 있습니다.");
      return call.call();
    });
    main.post(work);
    try { return work.get(2,TimeUnit.SECONDS); }
    catch (java.util.concurrent.ExecutionException e) {
      if (e.getCause() instanceof IllegalStateException) throw (IllegalStateException)e.getCause();
      throw e;
    } finally { main.removeCallbacks(work); work.cancel(false); }
  }

  private static Response ok(JSONObject object) { return response(Response.Status.OK,object.toString()); }
  private static Response error(Response.Status status,String message) {
    return response(status,"{\"error\":"+JSONObject.quote(message)+"}");
  }
  private static Response response(Response.Status status,String text) {
    Response r=NanoHTTPD.newFixedLengthResponse(status,"application/json; charset=utf-8",text);
    r.addHeader("Cache-Control","no-store"); r.addHeader("X-Content-Type-Options","nosniff");
    r.closeConnection(true);
    return r;
  }
}
