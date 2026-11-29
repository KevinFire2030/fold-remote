package kr.local.foldremote;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

public final class MainActivity extends Activity {
  private static final int INK = 0xff222329,
      MUTED = 0xff61636e,
      BLUE = 0xff486bc2,
      PALE = 0xfff5f5f7;
  private static final int ACCESS = 11, MEDIA = 12, PROJECTION = 13;
  private final Handler handler = new Handler(Looper.getMainLooper());
  private LinearLayout page, devices;
  private EditText search;
  private TextView account, connection, shareState, initials, rosterTitle, updated;
  private Button share, copyUrl, aiButton, appAccess;
  private String self = "", pendingViewer, accessAction = "";
  private boolean wantAudio, pendingAi;
  private PeerReachability reachability;
  private final Runnable update =
      new Runnable() {
        @Override
        public void run() {
          refresh();
          handler.postDelayed(this, 2000);
        }
      };

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    if (state != null) {
      pendingViewer = state.getString("viewer");
      accessAction = state.getString("action", "");
      wantAudio = state.getBoolean("audio");
      pendingAi = state.getBoolean("ai");
    }
    getWindow().setStatusBarColor(PALE);
    getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
    page = column();
    page.setBackgroundColor(Color.WHITE);
    setContentView(page);
    LinearLayout top = column();
    top.setBackgroundColor(PALE);
    top.setPadding(px(18), px(18), px(18), px(14));
    page.addView(top);
    LinearLayout identity = row();
    top.addView(identity);
    LinearLayout labels = column();
    identity.addView(labels, weight());
    account = label("", 21, INK, true);
    labels.addView(account);
    connection = label("", 15, BLUE, false);
    labels.addView(connection);
    initials = label("", 17, Color.WHITE, true);
    initials.setGravity(Gravity.CENTER);
    initials.setBackground(box(BLUE, 32));
    identity.addView(initials, px(44), px(44));
    identity.setOnClickListener(v -> openTailscale());
    LinearLayout host = column();
    host.setPadding(px(14), px(10), px(14), px(10));
    host.setBackground(box(Color.WHITE, 16));
    LinearLayout.LayoutParams card = new LinearLayout.LayoutParams(-1, -2);
    card.topMargin = px(15);
    top.addView(host, card);
    LinearLayout hostRow = row();
    host.addView(hostRow);
    LinearLayout shareLabels = column();
    hostRow.addView(shareLabels, weight());
    shareLabels.addView(label("이 기기 화면 공유", 15, INK, true));
    shareState = label("", 13, MUTED, false);
    shareLabels.addView(shareState);
    share = button("공유 시작");
    hostRow.addView(share);
    share.setOnClickListener(
        v -> {
          if (SharingService.active()) stopSharing();
          else beginShare(false);
        });
    copyUrl = button("웹 접속 주소 복사");
    copyUrl.setVisibility(View.GONE);
    host.addView(copyUrl);
    copyUrl.setOnClickListener(
        v -> {
          if (!SharingService.active() || !Tailnet.isAddress(self)) return;
          getSystemService(android.content.ClipboardManager.class)
              .setPrimaryClip(
                  android.content.ClipData.newPlainText("Fold Remote", Tailnet.url(self) + "/"));
          Toast.makeText(this, "허용된 기기에서 열 수 있는 주소를 복사했습니다.", Toast.LENGTH_SHORT).show();
        });
    LinearLayout body = column();
    body.setPadding(px(18), px(16), px(18), 0);
    page.addView(body);
    search = new EditText(this);
    search.setSingleLine();
    search.setHint("기기 이름 또는 IP 검색");
    search.setTextSize(16);
    search.setPadding(px(18), 0, px(10), 0);
    search.setBackground(box(PALE, 26));
    body.addView(search, -1, px(46));
    page.setFocusableInTouchMode(true);
    page.requestFocus();
    LinearLayout title = row();
    body.addView(title);
    rosterTitle = label("Tailscale 기기", 19, INK, true);
    title.addView(rosterTitle, weight());
    Button sync = button("목록 가져오기");
    title.addView(sync);
    sync.setOnClickListener(v -> beginSync());
    updated = label("", 12, MUTED, false);
    body.addView(updated);
    ScrollView scroll = new ScrollView(this);
    page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    devices = column();
    scroll.addView(devices);
    LinearLayout aiRow = row();
    page.addView(aiRow);
    aiButton = button("AI PC 연결");
    aiRow.addView(aiButton, weight());
    aiButton.setOnClickListener(v -> {
      if (SharingService.agent()!=null) agentInfo();
      else if (SharingService.active()) message("화면 공유 중", "현재 공유를 종료한 뒤 AI PC를 선택하세요.");
      else beginShare(true);
    });
    Button patterns = button("사용 패턴");
    aiRow.addView(patterns, weight());
    patterns.setOnClickListener(v -> patternOptions());
    appAccess = button("MCP 앱 허용");
    aiRow.addView(appAccess, weight());
    appAccess.setOnClickListener(v -> {
      Intent intent = new Intent(this,AppAccessActivity.class);
      AgentEndpoint endpoint = SharingService.agent();
      AgentEndpoint.Review review = endpoint == null ? null : endpoint.review();
      if (review != null) intent.putExtra("request",review.id);
      startActivity(intent);
    });
    if (Build.VERSION.SDK_INT >= 30
        && getPackageManager().hasSystemFeature(PackageManager.FEATURE_SENSOR_HINGE_ANGLE)) {
      Button folding = button("접고 펼칠 때 화면 공유");
      page.addView(folding);
      folding.setOnClickListener(v -> new AlertDialog.Builder(this)
          .setTitle("접고 펼칠 때 화면 공유")
          .setMessage("공유하거나 조작 중인 폰을 접었다 펼치면 드래그 잠금에서 원래 화면으로 돌아갑니다. 보안 잠금은 직접 풀어 주세요.\n\n"
              + "Galaxy Z Fold에서 접을 때에도 공유하려면 디스플레이 설정의 ‘커버 화면에서 앱 이어서 사용’을 확인하세요. "
              + "‘항상’은 평소에도 적용됩니다. Android가 화면 잠금으로 공유를 종료하면 새 승인이 필요합니다.")
          .setNegativeButton("닫기", null)
          .setPositiveButton("디스플레이 설정", (dialog, which) ->
              startActivity(new Intent(Settings.ACTION_DISPLAY_SETTINGS)))
          .show());
    }
    search.addTextChangedListener(
        new TextWatcher() {
          public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

          public void onTextChanged(CharSequence s, int start, int before, int count) {
            drawRows();
          }

          public void afterTextChanged(Editable e) {}
        });
    reachability = new PeerReachability(this, this::drawRows);
    refresh();
    handleResult(getIntent());
  }

  @Override
  protected void onResume() {
    super.onResume();
    handler.removeCallbacks(update);
    update.run();
  }

  @Override
  protected void onPause() {
    handler.removeCallbacks(update);
    reachability.reset();
    lastRows = "";
    super.onPause();
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    setIntent(intent);
    handleResult(intent);
  }

  @Override
  protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    state.putString("viewer", pendingViewer);
    state.putString("action", accessAction);
    state.putBoolean("audio", wantAudio);
    state.putBoolean("ai", pendingAi);
  }

  private void handleResult(Intent intent) {
    if (!intent.hasExtra("directoryResult")) return;
    boolean ok = intent.getBooleanExtra("directoryResult", false);
    intent.removeExtra("directoryResult");
    refresh();
    if (!ok)
      message(
          "목록을 가져오지 못했습니다",
          "Tailscale에서 Google 계정으로 로그인하고 연결을 켠 뒤, 검색어를 지우고 전체 기기 목록의 맨 위에서 다시 가져오세요.");
  }

  private String lastRows = "";

  private void refresh() {
    self = Tailnet.local(this);
    String email = Tailnet.email(this, self);
    setLabel(account, email.isEmpty() ? "Tailscale 계정" : email);
    setLabel(initials, email.isEmpty() ? "TS" : email.substring(0, 1).toUpperCase(Locale.ROOT));
    setLabel(connection, self.isEmpty() ? "Tailscale 열기 · 연결 필요" : "● 연결됨  ·  " + self);
    String target = SharingService.viewer();
    boolean ai = SharingService.agent()!=null;
    setLabel(shareState, target == null ? "공유 꺼짐" : (ai ? "AI PC · " : "") + Tailnet.name(this, self, target) + " 허용");
    setLabel(share, target == null ? "공유 시작" : "공유 종료");
    setLabel(aiButton, ai ? "AI 연결 정보" : "AI PC 연결");
    AgentEndpoint endpoint = SharingService.agent();
    AgentEndpoint.Review review = endpoint == null ? null : endpoint.review();
    setLabel(appAccess,review == null ? "MCP 앱 허용" : "앱 요청 " + review.packages.size() + "개");
    copyUrl.setVisibility(target == null || ai ? View.GONE : View.VISIBLE);
    setLabel(
        updated,
        email.isEmpty()
            ? ""
            : "가져온 시간  "
                + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                    .format(new Date(Tailnet.updated(this))));
    String signature = self + "/" + Tailnet.updated(this);
    if (!signature.equals(lastRows)) {
      reachability.reset();
      lastRows = signature;
      drawRows();
    }
    reachability.check(self, Tailnet.devices(this, self));
  }

  private void drawRows() {
    devices.removeAllViews();
    JSONArray peers = Tailnet.devices(this, self);
    rosterTitle.setText(
        peers.length() == 0
            ? getString(R.string.roster)
            : getString(R.string.roster_count, peers.length()));
    String filter = search.getText().toString().trim().toLowerCase(Locale.ROOT);
    for (int i = 0; i < peers.length(); i++) {
      JSONObject peer = peers.optJSONObject(i);
      String ip = peer.optString("ip"), name = peer.optString("name");
      if (!(name + " " + ip).toLowerCase(Locale.ROOT).contains(filter)) continue;
      boolean mine = ip.equals(self);
      LinearLayout item = row();
      item.setPadding(px(18), px(12), px(18), px(12));
      item.setMinimumHeight(px(72));
      item.setBackgroundColor(mine ? 0xffefeff1 : Color.WHITE);
      devices.addView(item);
      boolean online = mine || reachability.confirmed(ip);
      View dot = new View(this);
      dot.setBackground(box(online ? 0xff159574 : 0xff98a2b3, 12));
      dot.setContentDescription(online ? "연결 확인됨" : "응답 미확인");
      LinearLayout.LayoutParams mark = new LinearLayout.LayoutParams(px(10), px(10));
      mark.rightMargin = px(12);
      item.addView(dot, mark);
      LinearLayout detail = column();
      item.addView(detail, weight());
      detail.addView(label(name, 19, INK, true));
      detail.addView(label(ip, 15, MUTED, false));
      item.addView(label(mine ? "이 기기" : "접속  ›", 14, mine ? MUTED : BLUE, false));
      if (!mine) item.setOnClickListener(v -> connect(ip, name));
      View line = new View(this);
      line.setBackgroundColor(0xffededf0);
      devices.addView(line, -1, px(1));
    }
    if (devices.getChildCount() == 0) {
      TextView empty =
          label(
              peers.length() > 0
                  ? "검색 결과가 없습니다."
                  : self.isEmpty()
                      ? "위의 계정을 눌러 Tailscale에서 Google 계정으로 로그인하고 VPN을 연결하세요."
                      : "목록 가져오기를 눌러 이 계정의 기기를 표시하세요.",
              15,
              MUTED,
              false);
      empty.setPadding(px(20), px(24), px(20), px(24));
      devices.addView(empty);
    }
  }

  private void openTailscale() {
    Intent open = getPackageManager().getLaunchIntentForPackage(Tailnet.APP);
    if (open == null) {
      message("Tailscale 설치 필요", "Google Play에서 Tailscale을 설치하고 같은 계정으로 로그인하세요.");
      return;
    }
    startActivity(open);
  }

  private void beginSync() {
    if (self.isEmpty()) {
      openTailscale();
      return;
    }
    if (!RemoteAccess.enabled()) {
      access("sync");
      return;
    }
    if (RemoteAccess.requestDirectory()) openTailscale();
  }

  private void access(String action) {
    new AlertDialog.Builder(this)
        .setTitle("Fold Remote 접근성 사용")
        .setMessage(
            "목록 가져오기를 누른 동안 Tailscale의 기기 이름, 주소, 계정 이메일을 읽어 이 폰에 저장합니다. 공유 중에는 허용한 기기의 터치와 탐색 버튼을"
                + " 전달합니다. Android 설정에서 ‘Fold Remote 기기 목록 및 터치’를 켜세요.")
        .setNegativeButton("취소", null)
        .setPositiveButton(
            "접근성 설정",
            (dlg, w) -> {
              accessAction = action;
              startActivityForResult(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), ACCESS);
            })
        .show();
  }

  private void beginShare(boolean ai) {
    pendingAi = ai;
    if (self.isEmpty()) {
      openTailscale();
      return;
    }
    if (!RemoteAccess.enabled()) {
      access(ai ? "ai" : "share");
      return;
    }
    ArrayList<String> ips = new ArrayList<>(), labels = new ArrayList<>();
    JSONArray peers = Tailnet.devices(this, self);
    for (int i = 0; i < peers.length(); i++) {
      JSONObject p = peers.optJSONObject(i);
      String ip = p.optString("ip");
      if (!ip.equals(self)) {
        ips.add(ip);
        labels.add(p.optString("name") + "  ·  " + ip);
      }
    }
    if (ips.isEmpty()) {
      message("허용할 기기가 없습니다", "목록 가져오기로 상대 폰을 먼저 불러오세요.");
      return;
    }
    new AlertDialog.Builder(this)
        .setTitle(ai ? "AI를 사용할 PC 선택" : "이 화면을 보고 제어할 기기")
        .setItems(
            labels.toArray(new String[0]),
            (dlg, i) -> {
              pendingViewer = ips.get(i);
              if (ai) {
                new AlertDialog.Builder(this).setTitle("AI PC 공유 시작")
                    .setMessage(labels.get(i) + "의 MCP가 앱을 열고 미디어 음량을 조절하며 지원 앱을 보고 터치할 수 있습니다. 패턴 학습이 켜져 있으면 작업 요약도 조회합니다. 첫 등록은 ‘AI 연결 정보’에서 PC 코드를 확인하세요.")
                    .setNegativeButton("취소", null).setPositiveButton("AI 공유 시작",(d,w) -> permissions(false)).show();
                return;
              }
              new AlertDialog.Builder(this)
                  .setTitle("화면 공유 시작")
                  .setMessage(
                      Tailnet.name(this, self, pendingViewer)
                          + "에서 이 폰의 화면을 보고 터치할 수 있습니다."
                          + (Build.VERSION.SDK_INT >= 29
                              ? " 재생음을 함께 공유하면 연결 중에는 상대 기기에서만 미디어 소리가 납니다."
                              : ""))
                  .setNeutralButton("취소", null)
                  .setNegativeButton("화면만", (d, w) -> permissions(false))
                  .setPositiveButton(
                      Build.VERSION.SDK_INT >= 29 ? "화면과 재생음" : "시작",
                      (d, w) -> permissions(Build.VERSION.SDK_INT >= 29))
                  .show();
            })
        .setNegativeButton("취소", null)
        .show();
  }

  private void permissions(boolean audio) {
    wantAudio = audio;
    ArrayList<String> needed = new ArrayList<>();
    if (audio
        && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.RECORD_AUDIO);
    if (Build.VERSION.SDK_INT >= 33
        && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED)
      needed.add(Manifest.permission.POST_NOTIFICATIONS);
    if (!needed.isEmpty()) requestPermissions(needed.toArray(new String[0]), MEDIA);
    else project();
  }

  @Override
  public void onRequestPermissionsResult(int code, String[] p, int[] results) {
    super.onRequestPermissionsResult(code, p, results);
    if (code == MEDIA) project();
  }

  private void project() {
    if (!Tailnet.isAddress(pendingViewer)) return;
    if (wantAudio
        && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
      wantAudio = false;
      Toast.makeText(this, "재생음 권한이 없어 화면만 공유합니다.", Toast.LENGTH_LONG).show();
    }
    MediaProjectionManager manager = getSystemService(MediaProjectionManager.class);
    Intent intent =
        Build.VERSION.SDK_INT >= 34
            ? manager.createScreenCaptureIntent(
                MediaProjectionConfig.createConfigForDefaultDisplay())
            : manager.createScreenCaptureIntent();
    startActivityForResult(intent, PROJECTION);
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request == ACCESS) {
      String action = accessAction;
      accessAction = "";
      handler.postDelayed(
          () -> {
            if (RemoteAccess.enabled()) {
              if ("sync".equals(action)) beginSync();
              else if ("share".equals(action) || "ai".equals(action)) beginShare("ai".equals(action));
            }
          },
          350);
    } else if (request == PROJECTION
        && result == RESULT_OK
        && data != null
        && Tailnet.isAddress(pendingViewer)) {
      startForegroundService(
          new Intent(this, SharingService.class)
              .putExtra("projection", data)
              .putExtra("viewer", pendingViewer)
              .putExtra("ai",pendingAi)
              .putExtra("audio", wantAudio));
      pendingViewer = null;
    }
  }

  private void stopSharing() {
    stopService(new Intent(this, SharingService.class));
    handler.postDelayed(this::refresh, 200);
  }

  private void patternOptions() {
    boolean enabled = TaskPatterns.enabled(this);
    new AlertDialog.Builder(this).setTitle("사용 패턴")
        .setMessage("학습은 현재 " + (enabled ? "켜져" : "꺼져") + " 있습니다. 잠금을 푼 동안 유튜브·브라우저·GitHub를 연 횟수와 직접 저장하거나 Fold Remote에서 실행한 작업을 이 폰에 보관합니다. AI 공유 중에 등록한 PC에서 요약을 조회할 수 있습니다.")
        .setNegativeButton("닫기", null)
        .setNeutralButton("작업 관리", (d,w) -> startActivity(new Intent(this,PatternActivity.class)))
        .setPositiveButton(enabled ? "학습 끄기" : "학습 켜기", (d,w) -> TaskPatterns.enable(this,!enabled)).show();
  }

  private void agentInfo() {
    AgentEndpoint endpoint=SharingService.agent();
    if (endpoint==null) return;
    String peer=SharingService.viewer();
    String heading=Tailnet.name(this,self,peer)+" · "+peer+"\n폰 주소 "+self+"\n\n";
    String[] displayed={null};
    AlertDialog dialog=new AlertDialog.Builder(this).setTitle("AI 연결 정보").setMessage(heading)
        .setNegativeButton("닫기",null).setNeutralButton("등록 해제",(d,w)->endpoint.pairing.revoke())
        .setPositiveButton("이 PC 등록",null).create();
    // The number is a public fingerprint. The key never appears in this dialog.
    dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    dialog.show();
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
    Runnable redraw=new Runnable() {
      @Override public void run() {
        if (!dialog.isShowing()) return;
        if (SharingService.agent()!=endpoint || isFinishing() || isDestroyed()) { dialog.dismiss(); return; }
        displayed[0]=endpoint.pairing.pending();
        dialog.setMessage(heading+(displayed[0]==null ? "PC에서 pair.mjs를 실행하면 여기에 확인 코드가 표시됩니다."
            : "PC에 표시된 코드와 일치하면 등록하세요.\n\n"+AgentPairing.digits(displayed[0])));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(displayed[0]!=null);
        handler.postDelayed(this,600);
      }
    };
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
      if (SharingService.agent()==endpoint && endpoint.pairing.approve(displayed[0])) {
        dialog.dismiss(); Toast.makeText(this,"이 PC를 등록했습니다.",Toast.LENGTH_SHORT).show();
      }
    });
    dialog.setOnDismissListener(d -> handler.removeCallbacks(redraw));
    redraw.run();
  }

  private void connect(String ip, String name) {
    if (!Tailnet.isAddress(ip) || Tailnet.local(this).isEmpty()) {
      refresh();
      return;
    }
    Runnable go =
        () ->
            startActivity(
                new Intent(this, ViewerActivity.class).putExtra("ip", ip).putExtra("name", name));
    if (SharingService.active())
      new AlertDialog.Builder(this)
          .setTitle("조작하는 기기로 전환")
          .setMessage("이 폰의 화면 공유를 종료하고 " + name + "에 접속합니다.")
          .setNegativeButton("취소", null)
          .setPositiveButton(
              "전환",
              (dlg, w) -> {
                stopSharing();
                go.run();
              })
          .show();
    else go.run();
  }

  private void message(String title, String body) {
    new AlertDialog.Builder(this)
        .setTitle(title)
        .setMessage(body)
        .setPositiveButton("확인", null)
        .show();
  }

  private void setLabel(TextView view, String value) {
    if (!value.contentEquals(view.getText())) view.setText(value);
  }

  private int px(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  private LinearLayout column() {
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(LinearLayout.VERTICAL);
    return l;
  }

  private LinearLayout row() {
    LinearLayout l = new LinearLayout(this);
    l.setGravity(Gravity.CENTER_VERTICAL);
    return l;
  }

  private LinearLayout.LayoutParams weight() {
    return new LinearLayout.LayoutParams(0, -2, 1);
  }

  private GradientDrawable box(int color, int radius) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(px(radius));
    return d;
  }

  private TextView label(String value, int size, int color, boolean bold) {
    TextView v = new TextView(this);
    v.setText(value);
    v.setTextSize(size);
    v.setTextColor(color);
    if (bold) v.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
    return v;
  }

  private Button button(String value) {
    Button b = new Button(this);
    b.setText(value);
    b.setTextSize(14);
    b.setTextColor(BLUE);
    b.setAllCaps(false);
    b.setBackgroundTintList(ColorStateList.valueOf(0xffe8edf9));
    return b;
  }
}
