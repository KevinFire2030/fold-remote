package kr.local.foldremote;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.os.SystemClock;
import fi.iki.elonen.NanoWSD;
import fi.iki.elonen.NanoWSD.WebSocketFrame.CloseCode;
import fi.iki.elonen.NanoWSD.WebSocketFrame.OpCode;
import java.io.IOException;
import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayDeque;
import java.util.List;
import org.json.JSONException;
import org.json.JSONObject;

final class DirectServer extends NanoWSD {
  private final Context context;
  private final String authority, origin;
  private final HostMediaMute hostMediaMute;
  final AgentEndpoint agent;
  private String frameApp = "";
  private final Object queue = new Object();
  private final ArrayDeque<byte[]> audio = new ArrayDeque<>();
  private volatile Session client;
  private Frame latest;
  private int width, height, epoch;
  private boolean captureReady, fullDisplay;
  private enum AudioState {
    OFF,
    STREAMING,
    CANNOT_MUTE_HOST
  }

  private AudioState audioState = AudioState.OFF;
  private boolean closed;
  private volatile long interactiveUntil;
  private Runnable refreshImage, touchStarted, deferredCapture;

  private static final class Frame {
    final byte[] jpeg;
    final TileEncoder.Snapshot tiles;
    final int epoch;
    final boolean fullSize;

    Frame(byte[] jpeg, TileEncoder.Snapshot tiles, int epoch, boolean fullSize) {
      this.jpeg = jpeg;
      this.tiles = tiles;
      this.epoch = epoch;
      this.fullSize = fullSize;
    }
  }

  DirectServer(Context context, String local, String allowed, HostMediaMute hostMediaMute, boolean ai) {
    super(local, Tailnet.PORT);
    this.context = context;
    this.hostMediaMute = hostMediaMute;
    authority = local + ":" + Tailnet.PORT;
    origin = Tailnet.url(local);
    agent = ai ? new AgentEndpoint(context,this,local,allowed) : null;
    // Authorize the actual TCP peer before any HTTP headers are parsed.
    setServerSocketFactory(
        () ->
            new ServerSocket() {
              @Override
              public Socket accept() throws IOException {
                while (true) {
                  Socket socket = super.accept();
                  if (allowed.equals(socket.getInetAddress().getHostAddress())
                      && local.equals(socket.getLocalAddress().getHostAddress())) {
                    socket.setTcpNoDelay(true);
                    return socket;
                  }
                  socket.close();
                }
              }
            });
  }

  @Override
  public Response serve(IHTTPSession req) {
    if (!authority.equals(req.getHeaders().get("host"))) return denied();
    if (agent != null) return agent.serve(req);
    if (req.getMethod() != Method.GET) return denied();
    if (isWebsocketRequested(req)
        && (!"/live".equals(req.getUri()) || !origin.equals(req.getHeaders().get("origin"))))
      return denied();
    return super.serve(req);
  }

  private Response denied() {
    return newFixedLengthResponse(Response.Status.FORBIDDEN, "text/plain", "Forbidden");
  }

  @Override
  protected Response serveHttp(IHTTPSession req) {
    String file, type;
    switch (req.getUri()) {
      case "/":
        file = "direct/index.html";
        type = "text/html; charset=utf-8";
        break;
      case "/direct.js":
      case "/frames.js":
      case "/stream-worker.js":
        file = "direct" + req.getUri();
        type = "text/javascript; charset=utf-8";
        break;
      case "/viewer.js":
        file = "viewer.js";
        type = "text/javascript; charset=utf-8";
        break;
      case "/style.css":
        file = "style.css";
        type = "text/css; charset=utf-8";
        break;
      default:
        return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Not found");
    }
    try {
      InputStream input = context.getAssets().open(file);
      Response response = newChunkedResponse(Response.Status.OK, type, input);
      response.addHeader("Cache-Control", "no-store");
      response.addHeader("X-Frame-Options", "DENY");
      response.addHeader("Referrer-Policy", "no-referrer");
      response.addHeader("X-Content-Type-Options", "nosniff");
      response.addHeader(
          "Content-Security-Policy",
          "default-src 'none'; script-src 'self'; worker-src 'self'; style-src 'self'; img-src 'self' blob:;"
              + " connect-src ws://"
              + authority
              + "; frame-ancestors 'none'; base-uri 'none'; form-action 'none'");
      return response;
    } catch (IOException e) {
      return newFixedLengthResponse(
          Response.Status.INTERNAL_ERROR, "text/plain", "Asset unavailable");
    }
  }

  @Override
  protected WebSocket openWebSocket(IHTTPSession req) {
    return new Session(req);
  }

  void size(int w, int h, boolean full) {
    synchronized (queue) {
      if (client != null) RemoteAccess.resetTouch();
      width = w;
      height = h;
      fullDisplay = full;
      epoch++;
      latest = null;
      frameApp = "";
      audio.clear();
      wakeCapture();
      queue.notifyAll();
    }
  }

  void frame(byte[] jpeg, boolean fullSize, String capturedApp) {
    synchronized (queue) {
      latest = new Frame(jpeg, null, epoch, fullSize);
      frameApp = capturedApp;
      queue.notifyAll();
    }
  }

  static final class AgentImage {
    final byte[] jpeg;
    final int width, height, epoch;
    AgentImage(byte[] jpeg,int w,int h,int e) { this.jpeg=jpeg; width=w; height=h; epoch=e; }
  }

  AgentImage agentImage(String app) {
    synchronized (queue) {
      if (closed || agent==null || !fullDisplay || app.isEmpty() || !app.equals(frameApp)
          || latest==null || latest.jpeg==null || !latest.fullSize || latest.epoch!=epoch) return null;
      return new AgentImage(latest.jpeg,width,height,epoch);
    }
  }

  void tiles(TileEncoder.Snapshot tiles) {
    synchronized (queue) {
      if (latest != null && latest.tiles == tiles) return;
      latest = new Frame(null, tiles, epoch, true);
      queue.notifyAll();
    }
  }

  void setCaptureCallbacks(Runnable refresh, Runnable onTouchStart) {
    synchronized (queue) {
      refreshImage = refresh;
      touchStarted = onTouchStart;
    }
  }

  boolean canBuildOn(TileEncoder.Snapshot base) {
    synchronized (queue) {
      return base != null && client != null && client.sent != null
          && client.sent.epoch == epoch && client.sent.tiles == base;
    }
  }

  boolean canRefine(TileEncoder.Snapshot base) {
    synchronized (queue) {
      return canBuildOn(base) && client.sent == latest && client.inFlight.isEmpty();
    }
  }

  // With a patch waiting to be sent, leave the newest image in the ImageReader.
  // The writer wakes capture as soon as that patch becomes the new reference.
  boolean deferTileCapture(Runnable resume) {
    synchronized (queue) {
      if (!wantsTiles() || latest == null || latest.tiles == null || client.sent == latest) return false;
      deferredCapture = resume;
      return true;
    }
  }

  private void wakeCapture() {
    if (deferredCapture != null) {
      deferredCapture.run();
      deferredCapture = null;
    }
  }

  int displayEpoch() {
    synchronized (queue) { return epoch; }
  }

  boolean wantsTiles() {
    Session viewer = client;
    return viewer != null && viewer.acceptsTiles && viewer.fullscreen;
  }

  void audioAvailable(boolean value) {
    synchronized (queue) {
      if (closed || captureReady == value) return;
      captureReady = value;
      updateAudio();
    }
  }

  // Called under queue on capture and authorized viewer transitions, never per audio packet.
  private void updateAudio() {
    if (captureReady && client != null && !closed) {
      audioState = hostMediaMute.acquire() ? AudioState.STREAMING : AudioState.CANNOT_MUTE_HOST;
    } else {
      hostMediaMute.release();
      audioState = AudioState.OFF;
    }
    audio.clear();
    queue.notifyAll();
  }

  void sound(byte[] packet) {
    synchronized (queue) {
      if (audioState != AudioState.STREAMING) return;
      if (audio.size() >= 6) audio.removeFirst();
      audio.addLast(packet);
      queue.notifyAll();
    }
  }

  boolean watching() {
    return client != null;
  }

  boolean interacting() {
    long now = SystemClock.uptimeMillis();
    Session viewer = client;
    return viewer != null && now < interactiveUntil
        && ((viewer.fullscreen && viewer.acceptsTiles) || now >= viewer.previewUntil);
  }

  boolean prefersPreview() {
    Session viewer = client;
    return agent==null && (viewer == null || (!viewer.fullscreen && SystemClock.uptimeMillis() < viewer.previewUntil));
  }

  void shutdown() {
    if (agent != null) agent.stop();
    synchronized (queue) {
      if (closed) return;
      closed = true;
      refreshImage = null;
      touchStarted = null;
      wakeCapture();
      if (client != null) RemoteAccess.resetTouch();
      client = null;
      updateAudio();
      latest = null;
    }
    stop();
  }

  private final class Session extends WebSocket {
    private static final int MAX_IN_FLIGHT = 2;
    private final boolean frameAcks;
    private final ArrayDeque<Long> inFlight = new ArrayDeque<>(MAX_IN_FLIGHT);
    private volatile long previewUntil;
    private volatile boolean fullscreen;
    private volatile boolean acceptsTiles;
    private Frame sent;

    Session(IHTTPSession req) {
      super(req);
      List<String> ack = req.getParameters().get("frameAck");
      frameAcks = ack != null && ack.contains("1");
      List<String> tiles = req.getParameters().get("tiles");
      acceptsTiles = frameAcks && tiles != null && tiles.contains("1");
      List<String> full = req.getParameters().get("fullscreen");
      fullscreen = full != null && full.contains("1");
    }

    private boolean hasNextFrame() {
      if (latest != null && latest.tiles != null) {
        boolean hasBase = latest.tiles.base == 0 || (sent != null && sent.epoch == epoch
            && sent.tiles != null && sent.tiles.id == latest.tiles.base);
        // An ordered, small input update can follow a frame already on the wire. The viewer
        // decodes them in order and holds at most one waiting frame.
        boolean smallUpdate = latest.tiles.base != 0 && latest.tiles.packet().length <= 8192
            && interacting() && inFlight.size() < MAX_IN_FLIGHT;
        return acceptsTiles && fullscreen && latest != sent && hasBase && (inFlight.isEmpty() || smallUpdate);
      }
      int limit = fullscreen && SystemClock.uptimeMillis() < previewUntil ? 1 : MAX_IN_FLIGHT;
      return latest != null && latest.epoch == epoch && latest != sent && (!fullscreen || latest.fullSize)
          && (!frameAcks || inFlight.size() < limit);
    }

    private void noteDelivery(long started) {
      long now = SystemClock.uptimeMillis();
      if (now - started > 120) previewUntil = now + 1500;
    }

    @Override
    protected void onOpen() {
      synchronized (queue) {
        if (closed || client != null) {
          try {
            close(CloseCode.PolicyViolation, "Already connected", false);
          } catch (IOException ignored) {
          }
          return;
        }
        client = this;
        updateAudio();
        if (refreshImage != null) refreshImage.run();
      }
      Thread writer = new Thread(this::write, "fold-peer-output");
      writer.setDaemon(true);
      writer.start();
    }

    private void write() {
      int sentEpoch = -1;
      AudioState sentAudio = null;
      try {
        while (true) {
          Frame next;
          byte[] pcm;
          String display = null;
          synchronized (queue) {
            while (!closed
                && client == this
                && !hasNextFrame()
                && audio.isEmpty()
                && sentEpoch == epoch
                && sentAudio == audioState) queue.wait();
            if (closed || client != this) return;
            if (sentEpoch != epoch || sentAudio != audioState) {
              display =
                  new JSONObject()
                      .put("type", "display")
                      .put("width", width)
                      .put("height", height)
                      .put("epoch", epoch)
                      .put("audio", audioState == AudioState.STREAMING)
                      .put("hostMuteFailed", audioState == AudioState.CANNOT_MUTE_HOST)
                      .put("control", fullDisplay)
                      .toString();
              sentEpoch = epoch;
              sentAudio = audioState;
            }
            next = hasNextFrame() ? latest : null;
            if (next != null) { sent = next; wakeCapture(); }
            if (next != null && frameAcks) inFlight.addLast(SystemClock.uptimeMillis());
            pcm = audio.pollFirst();
          }
          if (display != null) send(display);
          if (pcm != null) send(pcm);
          if (next != null) {
            long started = SystemClock.uptimeMillis();
            send(next.tiles != null ? next.tiles.packet() : next.jpeg);
            if (!frameAcks) noteDelivery(started);
          }
        }
      } catch (IOException | JSONException e) {
        try {
          close(CloseCode.GoingAway, "Disconnected", false);
        } catch (IOException ignored) {
        }
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      } finally {
        detach();
      }
    }

    private void detach() {
      synchronized (queue) {
        if (client == this) {
          RemoteAccess.resetTouch();
          interactiveUntil = 0;
          client = null;
          wakeCapture();
          updateAudio();
        }
      }
    }

    @Override
    protected void onClose(CloseCode code, String why, boolean remote) {
      detach();
    }

    @Override
    protected void onException(IOException e) {
      detach();
    }

    @Override
    protected void onPong(WebSocketFrame frame) {}

    @Override
    protected void onMessage(WebSocketFrame message) {
      if (client != this
          || message.getOpCode() != OpCode.Text
          || message.getBinaryPayload().length > 512) return;
      try {
        JSONObject cmd = new JSONObject(message.getTextPayload());
        String type = cmd.optString("type");
        if ("ping".equals(type)) return;
        synchronized (queue) {
          if (client != this || closed) return;
          if ("fullscreen".equals(type)) {
            boolean active = cmd.optBoolean("active");
            if (fullscreen != active) {
              fullscreen = active;
              wakeCapture();
              if (refreshImage != null) refreshImage.run();
            }
            queue.notifyAll();
            return;
          }
          if ("frame-ready".equals(type)) {
            if (!inFlight.isEmpty()) {
              noteDelivery(inFlight.removeFirst());
              boolean refresh = cmd.optBoolean("keyframe");
              if (refresh) sent = null;
              if (cmd.optBoolean("disableTiles") && acceptsTiles) {
                acceptsTiles = false;
                refresh = true;
              }
              if (refresh) { wakeCapture(); if (refreshImage != null) refreshImage.run(); }
              queue.notifyAll();
            }
            return;
          }
          if (!fullDisplay
              || latest == null
              || cmd.optInt("epoch", -1) != epoch) return;
          if ("touch".equals(type)) {
            touch(cmd);
            return;
          }
          if ("key".equals(type)) {
            switch (cmd.optString("key")) {
              case "back":
                RemoteAccess.key(AccessibilityService.GLOBAL_ACTION_BACK);
                break;
              case "home":
                RemoteAccess.key(AccessibilityService.GLOBAL_ACTION_HOME);
                break;
              case "recent":
                RemoteAccess.key(AccessibilityService.GLOBAL_ACTION_RECENTS);
                break;
            }
          }
          if ("exit-youtube".equals(type) && width > height)
            RemoteAccess.key(AccessibilityService.GLOBAL_ACTION_BACK);
        }
      } catch (JSONException ignored) {
      }
    }

    private void touch(JSONObject cmd) {
      int x = cmd.optInt("x", -1), y = cmd.optInt("y", -1);
      if (x < 0 || x > 10000 || y < 0 || y > 10000) return;
      float px = x * (width - 1) / 10000f, py = y * (height - 1) / 10000f;
      String action = cmd.optString("action");
      if ("down".equals(action) || "move".equals(action) || "up".equals(action))
        interactiveUntil = SystemClock.uptimeMillis() + 500;
      RemoteAccess.touch(action, px, py);
      if ("down".equals(action) && fullscreen && acceptsTiles && touchStarted != null) touchStarted.run();
    }
  }
}
