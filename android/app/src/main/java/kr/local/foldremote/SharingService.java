package kr.local.foldremote;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.widget.Toast;
import java.io.IOException;

public final class SharingService extends Service {
  private static volatile SharingService current;
  private String allowed;
  private String local;
  private final Handler main = new Handler(Looper.getMainLooper());
  private DirectServer server;
  private ProjectionStream video;
  private PlaybackStream audio;
  private MediaProjection projection;
  private UnfoldRecovery unfold;
  private ConnectivityManager networks;
  private static final String CHANNEL = "direct-screen";

  static boolean active() {
    return current != null;
  }

  static String viewer() {
    SharingService service = current;
    return service == null ? null : service.allowed;
  }

  static boolean connected() {
    SharingService service = current;
    return service != null && service.server.watching();
  }

  static AgentEndpoint agent() {
    SharingService s=current;
    return s==null ? null : s.server.agent;
  }

  private final Runnable check =
      () -> {
        if (server != null && !local.equals(Tailnet.local(this))) stopSelf();
      };
  private final ConnectivityManager.NetworkCallback networkWatch =
      new ConnectivityManager.NetworkCallback() {
        @Override
        public void onAvailable(Network n) {
          main.post(check);
        }

        @Override
        public void onLost(Network n) {
          main.post(check);
        }
      };

  @Override
  public IBinder onBind(Intent i) {
    return null;
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int id) {
    if (intent == null || "stop".equals(intent.getAction())) {
      stopSelf();
      return START_NOT_STICKY;
    }
    if (server != null) return START_NOT_STICKY;
    String peer = intent.getStringExtra("viewer");
    boolean ai = intent.getBooleanExtra("ai",false);
    local = Tailnet.local(this);
    Intent consent = intent.getParcelableExtra("projection");
    getSystemService(NotificationManager.class)
        .createNotificationChannel(
            new NotificationChannel(CHANNEL, "화면 공유", NotificationManager.IMPORTANCE_LOW));
    PendingIntent open =
        PendingIntent.getActivity(
            this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
    PendingIntent stop =
        PendingIntent.getService(
            this,
            1,
            new Intent(this, SharingService.class).setAction("stop"),
            PendingIntent.FLAG_IMMUTABLE);
    Notification note =
        new Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle(ai ? "Fold Remote · AI PC 공유 중" : "Fold Remote 화면 공유 중")
            .setContentText(
                Tailnet.name(this, local, peer == null ? "" : peer) + "에서 화면과 터치를 사용할 수 있습니다")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(new Notification.Action.Builder(null, "공유 종료", stop).build())
            .build();
    if (Build.VERSION.SDK_INT >= 29)
      startForeground(15, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
    else startForeground(15, note);
    boolean listed = false;
    org.json.JSONArray peers = Tailnet.devices(this, local);
    for (int i = 0; i < peers.length(); i++)
      if (peers.optJSONObject(i).optString("ip").equals(peer)) listed = true;
    if (!listed
        || !Tailnet.isAddress(peer)
        || !Tailnet.isAddress(local)
        || local.equals(peer)
        || consent == null
        || !RemoteAccess.enabled()) {
      fail("Tailscale 연결, 허용 기기, 화면 공유 승인을 확인하세요.");
      return START_NOT_STICKY;
    }
    try {
      projection =
          getSystemService(MediaProjectionManager.class)
              .getMediaProjection(Activity.RESULT_OK, consent);
      if (projection == null) throw new IllegalStateException("Missing projection");
      server =
          new DirectServer(this, local, peer, ((FoldRemoteApp) getApplication()).hostMediaMute(), ai);
      server.start(15000, true);
      video = new ProjectionStream(this, projection, server, this::stopSelf);
      video.start();
      if (!ai && Build.VERSION.SDK_INT >= 29 && intent.getBooleanExtra("audio", false)) {
        try {
          audio = new PlaybackStream(this, projection, server);
        } catch (RuntimeException e) {
          Toast.makeText(this, "재생음을 열 수 없어 화면만 공유합니다.", Toast.LENGTH_LONG).show();
        }
      }
      allowed = peer;
      current = this;
      if(ai)RemoteAccess.configureEvents();
      unfold = new UnfoldRecovery(this, SharingService::connected,
          () -> UnfoldReturnActivity.forSharedScreen(this));
      unfold.start();
      networks = getSystemService(ConnectivityManager.class);
      networks.registerDefaultNetworkCallback(networkWatch);
    } catch (IOException | RuntimeException e) {
      fail("공유를 열 수 없습니다. Tailscale 연결과 Android 화면 공유 승인을 확인하세요.");
    }
    return START_NOT_STICKY;
  }

  private void fail(String reason) {
    Toast.makeText(this, reason, Toast.LENGTH_LONG).show();
    stopSelf();
  }

  @Override
  public void onDestroy() {
    if (current == this) current = null;
    if(server!=null && server.agent!=null)RemoteAccess.configureEvents();
    if (unfold != null) unfold.stop();
    main.removeCallbacksAndMessages(null);
    if (networks != null) {
      try {
        networks.unregisterNetworkCallback(networkWatch);
      } catch (IllegalArgumentException ignored) {
      }
    }
    if (server != null) server.shutdown();
    if (audio != null) audio.close();
    if (video != null) video.close();
    else if (projection != null) projection.stop();
    stopForeground(STOP_FOREGROUND_REMOVE);
    super.onDestroy();
  }
}
