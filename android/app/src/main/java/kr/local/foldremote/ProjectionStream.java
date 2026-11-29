package kr.local.foldremote;

import android.app.ActivityManager;
import android.content.ComponentCallbacks;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.Display;
import android.view.WindowManager;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.CompletionException;

final class ProjectionStream implements DisplayManager.DisplayListener {
  private static final int TILE_TOUCH_MS = 8, TOUCH_FRAME_MS = 16, MOTION_FRAME_MS = 42, STILL_FRAME_MS = 240;
  private static final int PREVIEW_EDGE = 1600;
  private static final int DETAIL_QUALITY = 96, MOTION_QUALITY = 90, PREVIEW_QUALITY = 84;
  private final DisplayManager displays;
  private final Context displayWindow;
  private final DirectServer server;
  private final MediaProjection projection;
  private final HandlerThread thread = new HandlerThread("fold-screen");
  private final Handler handler;
  private final Runnable stopped;
  private final int dpi;
  private final int maxEdge, maxPixels;
  private boolean tilesEnabled, lastWasTiled;
  private TileEncoder tiles;
  private final ByteArrayOutputStream compressed = new ByteArrayOutputStream(160000);
  private VirtualDisplay virtual;
  private ImageReader reader;
  private Bitmap bitmap, preview;
  private String capturedApp = "";
  private Canvas previewCanvas;
  private final Paint previewFilter = new Paint(Paint.FILTER_BITMAP_FLAG);
  private final Rect crop = new Rect(), previewBounds = new Rect();
  private ByteBuffer packedRows;
  private int surfaceWidth, surfaceHeight;
  private int width, height;
  private boolean captureSizeReported, fullDisplay;
  private long previous;
  private int images, published;
  private boolean frameScheduled;
  private volatile boolean closed;
  private final Runnable readLatest = this::readQueuedImage;
  private final Runnable resumeCapture = this::resumeRead;
  private final Runnable sendDetail = () -> refreshImage(false);
  private final ComponentCallbacks displayConfiguration = new ComponentCallbacks() {
    @Override public void onConfigurationChanged(Configuration config) {
      handler.post(ProjectionStream.this::readDisplay);
    }

    @Override public void onLowMemory() {}
  };
  private final MediaProjection.Callback callback =
      new MediaProjection.Callback() {
        @Override
        public void onStop() {
          if (server.agent != null) server.agent.stop();
          android.util.Log.i("FoldCapture", "Android ended the screen sharing session");
          stopped.run();
        }

        @Override
        public void onCapturedContentResize(int w, int h) {
          if (w <= 0 || h <= 0) return;
          captureSizeReported = true;
          resize(w, h, displayBounds());
        }
      };

  ProjectionStream(
      Context context, MediaProjection projection, DirectServer server, Runnable stopped) {
    this.projection = projection;
    this.server = server;
    this.stopped = stopped;
    displays = context.getSystemService(DisplayManager.class);
    Display screen = displays.getDisplay(Display.DEFAULT_DISPLAY);
    displayWindow = Build.VERSION.SDK_INT >= 30 && screen != null
        ? context.createDisplayContext(screen).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION, null)
        : null;
    dpi = context.getResources().getConfiguration().densityDpi;
    boolean lowMemory = context.getSystemService(ActivityManager.class).isLowRamDevice();
    maxEdge = lowMemory ? 1920 : 3200;
    maxPixels = lowMemory ? 2_100_000 : 4_608_000;
    tilesEnabled = !lowMemory;
    thread.start();
    handler = new Handler(thread.getLooper());
  }

  void start() {
    server.setCaptureCallbacks(() -> handler.post(() -> refreshImage(true)), () -> handler.post(() -> {
      if (lastWasTiled && !tiles.last().detail) {
        handler.removeCallbacks(sendDetail);
        handler.postDelayed(sendDetail, STILL_FRAME_MS);
      }
      if (lastWasTiled && frameScheduled) {
        handler.removeCallbacks(readLatest);
        readQueuedImage();
      }
    }));
    projection.registerCallback(callback, handler);
    displays.registerDisplayListener(this, handler);
    if (displayWindow != null) displayWindow.registerComponentCallbacks(displayConfiguration);
    handler.post(this::readDisplay);
  }

  private Rect displayBounds() {
    if (Build.VERSION.SDK_INT >= 30 && displayWindow != null) {
      return displayWindow.getSystemService(WindowManager.class).getMaximumWindowMetrics().getBounds();
    }
    Display screen = displays.getDisplay(Display.DEFAULT_DISPLAY);
    Point size = new Point();
    if (screen != null) screen.getRealSize(size);
    return new Rect(0, 0, size.x, size.y);
  }

  private void readDisplay() {
    if (closed) return;
    Rect bounds = displayBounds();
    // The screen configuration and the captured region can arrive in either order.
    // On Android 14+ only MediaProjection knows the dimensions of the selected region.
    if (Build.VERSION.SDK_INT >= 34 && captureSizeReported) resize(width, height, bounds);
    else resize(bounds.width(), bounds.height(), bounds);
  }

  @Override
  public void onDisplayAdded(int id) {}

  @Override
  public void onDisplayRemoved(int id) {}

  @Override
  public void onDisplayChanged(int id) {
    if (id == Display.DEFAULT_DISPLAY) readDisplay();
  }

  private void resize(int w, int h, Rect bounds) {
    if (closed || w <= 0 || h <= 0) return;
    boolean whole = (Build.VERSION.SDK_INT < 34 || captureSizeReported)
        && w == bounds.width() && h == bounds.height();
    if (w == width && h == height) {
      if (whole != fullDisplay) {
        fullDisplay = whole;
        server.size(w, h, whole);
        refreshImage(true); // The new input epoch needs a baseline even on a static screen.
      }
      return;
    }
    width = w;
    height = h;
    fullDisplay = whole;
    // Since Android 12L the compositor fits and centers the captured display on the surface.
    // Keeping that surface alive also keeps Samsung's frame producer attached across rotations.
    boolean centered = Build.VERSION.SDK_INT >= 32;
    int longSide = Math.max(w, h);
    double scale = Math.min(1d, Math.sqrt((double) maxPixels / ((long) w * h)));
    int edge = Math.max(1, Math.min(maxEdge, (int) Math.floor(longSide * scale)));
    int sw = Math.max(1, (int) Math.round(w * (double) edge / longSide));
    int sh = Math.max(1, (int) Math.round(h * (double) edge / longSide));
    int sourceW = centered ? edge : sw, sourceH = centered ? edge : sh;
    int left = (sourceW - sw) / 2, top = (sourceH - sh) / 2;
    crop.set(left, top, left + sw, top + sh);
    android.util.Log.d(
        "FoldCapture",
        "Resize " + w + "x" + h + ", display " + bounds.width() + "x" + bounds.height()
            + " after " + images + " images, " + published + " frames");
    recycle();
    previous = 0;
    images = 0;
    published = 0;
    server.size(w, h, whole);
    if (reader != null && sourceW == surfaceWidth && sourceH == surfaceHeight) return;
    ImageReader next = null;
    try {
      next = ImageReader.newInstance(sourceW, sourceH, PixelFormat.RGBA_8888, 2);
      next.setOnImageAvailableListener(this::scheduleFrame, handler);
      if (virtual == null)
        virtual =
            projection.createVirtualDisplay(
                "Fold Remote",
                sourceW,
                sourceH,
                dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                next.getSurface(),
                null,
                handler);
      else {
        virtual.setSurface(null);
        virtual.resize(sourceW, sourceH, dpi);
        virtual.setSurface(next.getSurface());
      }
    } catch (RuntimeException e) {
      if (next != null) next.close();
      stopped.run();
      return;
    }
    if (reader != null) reader.close();
    reader = next;
    surfaceWidth = sourceW;
    surfaceHeight = sourceH;
  }

  private void scheduleFrame(ImageReader source) {
    if (closed || source != reader || frameScheduled) return;
    frameScheduled = true;
    int interval = server.watching() ? MOTION_FRAME_MS : 250;
    if (server.interacting()) interval = lastWasTiled ? TILE_TOUCH_MS : TOUCH_FRAME_MS;
    handler.postAtTime(readLatest, previous + interval);
  }

  private void resumeRead() {
    handler.post(readLatest);
  }

  private void readQueuedImage() {
    if (closed) return;
    if (lastWasTiled && server.deferTileCapture(resumeCapture)) return;
    frameScheduled = false;
    if (reader != null) image(reader);
  }

  private void image(ImageReader source) {
    if (closed || source != reader) return;
    images++;
    try (Image frame = source.acquireLatestImage()) {
      if (frame == null) return;
      long now = SystemClock.uptimeMillis();
      boolean moving = previous != 0 && now - previous < STILL_FRAME_MS;
      previous = now;
      handler.removeCallbacks(sendDetail);
      Image.Plane plane = frame.getPlanes()[0];
      int quality = moving ? MOTION_QUALITY : DETAIL_QUALITY;
      lastWasTiled = false;
      // Two RGBA references, the compressor bitmap and a packed patch can coexist per tile.
      long tileBytes = 16L * crop.width() * crop.height();
      if (tilesEnabled && tileBytes <= Runtime.getRuntime().maxMemory() / 2
          && server.wantsTiles() && plane.getPixelStride() == 4) {
        try {
          if (tiles == null) tiles = new TileEncoder(crop.width(), crop.height());
          server.tiles(tiles.capture(plane, crop, quality, server.canBuildOn(tiles.last()), server.displayEpoch()));
          lastWasTiled = true;
          if (bitmap != null) releaseBitmaps();
        } catch (CompletionException | IllegalStateException e) {
          android.util.Log.w("FoldCapture", "Switching to full frames", e);
          tilesEnabled = false;
        }
      }
      if (!lastWasTiled) {
        if (tiles != null) { tiles.close(); tiles = null; }
        String app = server.agent == null ? "" : RemoteAccess.agentSurface();
        copyContent(plane);
        capturedApp = !app.isEmpty() && app.equals(RemoteAccess.agentSurface()) ? app : "";
        if (moving && server.prefersPreview() && Math.max(bitmap.getWidth(), bitmap.getHeight()) > PREVIEW_EDGE)
          publish(previewFrame(), PREVIEW_QUALITY);
        else publish(bitmap, quality);
      }
      // A static app drawer may produce no more ImageReader events after the last scroll frame.
      if (lastWasTiled ? !tiles.last().detail : moving) handler.postDelayed(sendDetail, STILL_FRAME_MS);
    } catch (IllegalStateException e) {
      if (!closed && images <= 3)
        android.util.Log.w("FoldCapture", "Capture buffer unavailable", e);
    }
  }

  private void refreshImage(boolean force) {
    if (closed) return;
    if (lastWasTiled) {
      if (tilesEnabled && server.wantsTiles()) {
        try {
          if (force) server.tiles(tiles.keyframe(DETAIL_QUALITY, server.displayEpoch()));
          else if (!tiles.last().detail) {
            if (server.canRefine(tiles.last())) server.tiles(tiles.refineOne(DETAIL_QUALITY, server.displayEpoch()));
            if (!tiles.last().detail) handler.postDelayed(sendDetail, 32);
          }
          return;
        } catch (CompletionException | IllegalStateException e) {
          tilesEnabled = false;
        }
      }
      ensureBitmap();
      tiles.copyTo(bitmap);
    }
    if (bitmap != null) publish(bitmap, DETAIL_QUALITY);
  }

  private void ensureBitmap() {
    if (bitmap == null)
      bitmap = Bitmap.createBitmap(crop.width(), crop.height(), Bitmap.Config.ARGB_8888);
  }

  private void copyContent(Image.Plane plane) {
    ensureBitmap();
    ByteBuffer pixels = plane.getBuffer();
    int stride = plane.getRowStride();
    int first = pixels.position() + crop.top * stride + crop.left * plane.getPixelStride();
    int bytesPerRow = crop.width() * 4;
    if (stride == bytesPerRow && bitmap.getRowBytes() == bytesPerRow) {
      pixels.position(first);
      bitmap.copyPixelsFromBuffer(pixels);
      return;
    }
    // Pack only the visible rectangle. The square rotation surface and driver padding can be
    // much larger than the phone screen; the final row need not include any trailing padding.
    if (packedRows == null) packedRows = ByteBuffer.allocateDirect(bitmap.getByteCount());
    packedRows.clear();
    for (int row = 0; row < crop.height(); row++) {
      int start = first + row * stride;
      pixels.limit(start + bytesPerRow);
      pixels.position(start);
      packedRows.position(row * bitmap.getRowBytes());
      packedRows.put(pixels);
    }
    packedRows.rewind();
    bitmap.copyPixelsFromBuffer(packedRows);
  }

  private Bitmap previewFrame() {
    if (preview == null) {
      float scale = (float) PREVIEW_EDGE / Math.max(bitmap.getWidth(), bitmap.getHeight());
      preview = Bitmap.createBitmap(
          Math.max(1, Math.round(bitmap.getWidth() * scale)),
          Math.max(1, Math.round(bitmap.getHeight() * scale)), Bitmap.Config.ARGB_8888);
      previewCanvas = new Canvas(preview);
      previewBounds.set(0, 0, preview.getWidth(), preview.getHeight());
    }
    previewCanvas.drawBitmap(bitmap, null, previewBounds, previewFilter);
    return preview;
  }

  private void publish(Bitmap picture, int quality) {
    compressed.reset();
    if (!picture.compress(Bitmap.CompressFormat.JPEG, quality, compressed)) return;
    server.frame(compressed.toByteArray(), picture == bitmap, capturedApp);
    if (published++ == 0)
      android.util.Log.d(
          "FoldCapture", "First frame " + picture.getWidth() + "x" + picture.getHeight());
  }

  private void recycle() {
    capturedApp = "";
    handler.removeCallbacks(sendDetail);
    if (tiles != null) { tiles.close(); tiles = null; }
    lastWasTiled = false;
    releaseBitmaps();
  }

  private void releaseBitmaps() {
    if (preview != null) preview.recycle();
    if (bitmap != null) bitmap.recycle();
    preview = null;
    previewCanvas = null;
    bitmap = null;
    packedRows = null;
  }

  void close() {
    closed = true;
    if (displayWindow != null) displayWindow.unregisterComponentCallbacks(displayConfiguration);
    displays.unregisterDisplayListener(this);
    handler.post(
        () -> {
          projection.unregisterCallback(callback);
          if (virtual != null) virtual.release();
          if (reader != null) reader.close();
          recycle();
          projection.stop();
          thread.quitSafely();
        });
  }
}
