package kr.local.foldremote;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.media.Image;
import android.os.Build;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Encodes verified changes between screen images in native pixel coordinates. */
final class TileEncoder {
  private static final int BLOCK = 16; // JPEG MCU height
  private static final int KEEP = 0, COPY = 1, IMAGE = 2;

  private static final class Strip {
    final int tile, col, row, width, height;
    final byte[] image; // null copies from the base; four bytes fill an opaque RGBA rectangle

    Strip(int tile, int col, int row, int width, int height, byte[] image) {
      this.tile = tile;
      this.col = col;
      this.row = row;
      this.width = width;
      this.height = height;
      this.image = image;
    }
  }

  static final class Snapshot {
    final int id, base;
    final boolean detail;
    private final byte[] packet;

    Snapshot(int id, int base, boolean detail, byte[] packet) {
      this.id = id;
      this.base = base;
      this.detail = detail;
      this.packet = packet;
    }

    byte[] packet() { return packet; }
  }

  private static final class Tile {
    final int index, x, y, width, height, stride;
    final Bitmap bitmap;
    final ByteArrayOutputStream compressed = new ByteArrayOutputStream();
    final ArrayList<Strip> strips = new ArrayList<>();
    final int[] actions;
    byte[] pixels, incoming, packed;
    boolean dirty, needsDetail, refine;

    Tile(int index, int x, int y, int width, int height) {
      this.index = index;
      this.x = x;
      this.y = y;
      this.width = width;
      this.height = height;
      stride = width * 4;
      bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
      pixels = new byte[stride * height];
      incoming = new byte[pixels.length];
      actions = new int[(height + BLOCK - 1) / BLOCK];
    }

    void read(ByteBuffer src, int origin, int rowStride) {
      int start = origin + y * rowStride + x * 4;
      for (int row = 0; row < height; row++) {
        src.position(start + row * rowStride);
        src.get(incoming, row * stride, stride);
      }
      dirty = !Arrays.equals(pixels, incoming);
      strips.clear();
      needsDetail = false;
    }

    Bitmap bitmap(byte[] raw, int col, int row, int w, int h) {
      if (bitmap.getWidth() != w || bitmap.getHeight() != h) bitmap.reconfigure(w,h,Bitmap.Config.ARGB_8888);
      int start = row * stride + col * 4;
      if (w == width) bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(raw,start,h*stride));
      else {
        int len = w*h*4;
        if (packed == null || packed.length < len) packed = new byte[len];
        for (int y = 0; y < h; y++)
          System.arraycopy(raw,start+y*stride,packed,y*w*4,w*4);
        bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(packed,0,len));
      }
      return bitmap;
    }

    private boolean flat(byte[] raw, int col, int row, int w, int rows) {
      int equal = 0, samples = 0;
      for (int y = row; y < row + rows; y += Math.max(1, rows / 12)) {
        for (int x = col+1; x < col+w; x += 13) {
          int i = y * stride + x * 4;
          if (raw[i] == raw[i-4] && raw[i+1] == raw[i-3] && raw[i+2] == raw[i-2]) equal++;
          samples++;
        }
      }
      return samples != 0 && equal * 100 >= samples * 90;
    }

    void encode(byte[] raw, int col, int row, int w, int rows, int quality) {
      int first = row*stride + col*4;
      if (raw[first+3] == (byte)255 && solid(raw,first,w,rows)) {
        strips.add(new Strip(index,col,row,w,rows,Arrays.copyOfRange(raw,first,first+4)));
        return;
      }
      boolean lossless = (quality >= 96 || w * rows <= 70000) && flat(raw,col,row,w,rows);
      Bitmap.CompressFormat format = lossless ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG;
      compressed.reset();
      if (!bitmap(raw,col,row,w,rows).compress(format, quality, compressed))
        throw new IllegalStateException("Screen encoding failed");
      strips.add(new Strip(index,col,row,w,rows,compressed.toByteArray()));
      needsDetail |= !lossless && quality < 96;
    }

    private boolean solid(byte[] raw, int start, int w, int rows) {
      for (int x = 1; x < w; x++) {
        int i = start+x*4;
        if (raw[i] != raw[start] || raw[i+1] != raw[start+1]
            || raw[i+2] != raw[start+2] || raw[i+3] != raw[start+3]) return false;
      }
      for (int y = 1; y < rows; y++)
        if (!equal(raw,start,raw,start+y*stride,w*4)) return false;
      return true;
    }

    void encodeDifference(int row, int rows, int quality) {
      int top = row, bottom = row+rows;
      while (top < bottom && equal(incoming,top*stride,pixels,top*stride,stride)) top++;
      if (top == bottom) return;
      while (bottom > top+1 && equal(incoming,(bottom-1)*stride,pixels,(bottom-1)*stride,stride)) bottom--;
      int left = width, right = 0;
      for (int y = top; y < bottom && (left > 0 || right < width); y++) {
        int start = y*stride;
        if (left > 0 && !equal(incoming,start,pixels,start,left*4)) {
          int x = 0;
          while (x < left && samePixel(start+x*4)) x++;
          left = x;
        }
        if (right < width && !equal(incoming,start+right*4,pixels,start+right*4,(width-right)*4)) {
          int x = width;
          while (x > right && samePixel(start+(x-1)*4)) x--;
          right = x;
        }
      }
      encode(incoming,left,top,right-left,bottom-top,quality);
    }

    private boolean samePixel(int i) {
      return pixels[i] == incoming[i] && pixels[i+1] == incoming[i+1]
          && pixels[i+2] == incoming[i+2] && pixels[i+3] == incoming[i+3];
    }

    void advance() {
      byte[] swap = pixels;
      pixels = incoming;
      incoming = swap;
    }
  }

  private final int width, height, tileWidth, tileHeight, columns;
  private final Tile[] tiles;
  private final ExecutorService workers;
  private int[] oldLines, newLines;
  private Snapshot last;
  private int sequence;

  TileEncoder(int w, int h) {
    width = w;
    height = h;
    tileWidth = span(w);
    tileHeight = span(h);
    columns = (w + tileWidth - 1) / tileWidth;
    tiles = new Tile[columns * ((h + tileHeight - 1) / tileHeight)];
    for (int i = 0; i < tiles.length; i++) {
      int x = i % columns * tileWidth, y = i / columns * tileHeight;
      tiles[i] = new Tile(i, x, y, Math.min(tileWidth, w-x), Math.min(tileHeight, h-y));
    }
    oldLines = new int[h];
    newLines = new int[h];
    int count = Math.min(tiles.length, Math.min(4, Runtime.getRuntime().availableProcessors()));
    workers = Executors.newFixedThreadPool(count, task -> new Thread(task, "fold-tile"));
  }

  private static int span(int length) {
    int count = (length + 639) / 640;
    return Math.min(length, BLOCK * ((length + BLOCK * count - 1) / (BLOCK * count)));
  }

  Snapshot last() { return last; }

  Snapshot capture(Image.Plane plane, Rect crop, int quality, boolean delta, int epoch) {
    ByteBuffer buffer = plane.getBuffer();
    int stride = plane.getRowStride();
    int origin = buffer.position() + crop.top * stride + crop.left * plane.getPixelStride();
    parallel(tile -> tile.read(buffer.duplicate(), origin, stride));
    boolean changed = false;
    for (Tile tile : tiles) changed |= tile.dirty;
    if (delta && !changed) return last;
    fingerprintLines();
    int shift = delta ? scrollOffset() : 0;
    parallel(tile -> {
      if (!delta) tile.encode(tile.incoming,0,0,tile.width,tile.height,quality);
      else if (tile.dirty) encodeChanges(tile, shift, quality);
    });
    // A scroll copy also inherits the compression quality of its previous source tile.
    // Read all previous flags before advancing any of the references.
    if (delta) for (Tile tile : tiles) {
      tile.needsDetail |= tile.refine;
      for (Strip strip : tile.strips) {
        if (strip.image != null) continue;
        int start = tile.y + strip.row + shift;
        int end = start + strip.height - 1;
        for (int row = start / tileHeight; row <= end / tileHeight; row++)
          tile.needsDetail |= tiles[row * columns + tile.index % columns].refine;
      }
    }
    for (Tile tile : tiles) {
      tile.refine = tile.needsDetail;
      tile.advance();
    }
    int[] swap = oldLines;
    oldLines = newLines;
    newLines = swap;
    return snapshot(delta ? last.id : 0, shift, epoch);
  }

  // Sparse fingerprints propose a vertical offset. Every copied byte is checked below.
  private void fingerprintLines() {
    int step = Math.max(1, width / 48);
    for (int y = 0; y < height; y++) {
      int hash = 1;
      for (int x = step / 2; x < width; x += step) {
        Tile tile = tiles[y / tileHeight * columns + x / tileWidth];
        int i = (y - tile.y) * tile.stride + (x - tile.x) * 4;
        byte[] p = tile.incoming;
        hash = 31 * hash + ((p[i] & 255) << 16 | (p[i+1] & 255) << 8 | (p[i+2] & 255));
      }
      newLines[y] = hash;
    }
  }

  private int scrollOffset() {
    int limit = Math.min(512, height / 3);
    int[] votes = new int[2 * limit + 1];
    int best = 0, score = 3;
    for (int y = 1; y < height-1; y += 3) {
      int row = newLines[y];
      if (row == oldLines[y] || row == newLines[y-1]) continue;
      int end = Math.min(height-2, y+limit);
      for (int src = Math.max(1, y-limit); src <= end; src++) {
        if (oldLines[src] != row || oldLines[src-1] != newLines[y-1]
            || oldLines[src+1] != newLines[y+1]) continue;
        int offset = src-y, n = ++votes[offset+limit];
        if (n > score || (n == score && Math.abs(offset) < Math.abs(best))) {
          best = offset;
          score = n;
        }
      }
    }
    return best;
  }

  private static boolean equal(byte[] a, int ai, byte[] b, int bi, int bytes) {
    if (Build.VERSION.SDK_INT >= 33) return Arrays.equals(a, ai, ai+bytes, b, bi, bi+bytes);
    for (int i = 0; i < bytes; i++) if (a[ai+i] != b[bi+i]) return false;
    return true;
  }

  private boolean matches(Tile tile, int row, int rows, int shift) {
    int y = tile.y + row + shift;
    if (y < 0 || y + rows > height) return false;
    while (rows > 0) {
      Tile src = tiles[y / tileHeight * columns + tile.index % columns];
      int local = y - src.y, take = Math.min(rows, src.height-local);
      if (!equal(tile.incoming, row*tile.stride, src.pixels, local*src.stride, take*tile.stride))
        return false;
      rows -= take;
      row += take;
      y += take;
    }
    return true;
  }

  private void encodeChanges(Tile tile, int shift, int quality) {
    int patches = 0, imageRows = 0;
    for (int i = 0; i < tile.actions.length; i++) {
      int row = i*BLOCK, rows = Math.min(BLOCK, tile.height-row);
      int action = KEEP;
      if (!matches(tile,row,rows,0))
        action = shift != 0 && matches(tile,row,rows,shift) ? COPY : IMAGE;
      tile.actions[i] = action;
      if (action == IMAGE) {
        imageRows += rows;
        if (i == 0 || tile.actions[i-1] != IMAGE) patches++;
      }
    }
    if (patches > 5 || imageRows * 5 >= tile.height * 4) {
      tile.encodeDifference(0,tile.height,quality);
      return;
    }
    for (int i = 0; i < tile.actions.length;) {
      int start = i, action = tile.actions[i++];
      while (i < tile.actions.length && tile.actions[i] == action) i++;
      int row = start * BLOCK, rows = Math.min(tile.height, i * BLOCK) - row;
      if (action == COPY) tile.strips.add(new Strip(tile.index,0,row,tile.width,rows,null));
      if (action == IMAGE) tile.encodeDifference(row,rows,quality);
    }
  }

  Snapshot keyframe(int quality, int epoch) {
    if (last != null && last.base == 0 && last.detail) return last;
    parallel(tile -> {
      tile.strips.clear();
      tile.needsDetail = false;
      tile.encode(tile.pixels,0,0,tile.width,tile.height,quality);
      tile.refine = tile.needsDetail;
    });
    return snapshot(0,0,epoch);
  }

  // One bounded detail update leaves the capture thread and the socket free for the next touch.
  Snapshot refineOne(int quality, int epoch) {
    for (Tile tile : tiles) tile.strips.clear();
    for (Tile tile : tiles) {
      if (!tile.refine) continue;
      tile.needsDetail = false;
      tile.encode(tile.pixels, 0, 0, tile.width, tile.height, quality);
      tile.refine = tile.needsDetail;
      return snapshot(last.id, 0, epoch);
    }
    return last;
  }

  private Snapshot snapshot(int base, int shift, int epoch) {
    int bytes = 24, id = ++sequence;
    if (id == 0) id = ++sequence;
    boolean detail = true;
    for (Tile tile : tiles) {
      detail &= !tile.refine;
      for (Strip s : tile.strips) bytes += 14 + (s.image == null ? 0 : s.image.length);
    }
    ByteBuffer out = ByteBuffer.allocate(bytes);
    out.put((byte) 2).put((byte) (base == 0 ? 1 : 0)).putInt(epoch);
    out.putShort((short) width).putShort((short) height).putShort((short) tileWidth).putShort((short) tileHeight);
    out.putInt(id).putInt(base).putShort((short) shift);
    for (Tile tile : tiles) for (Strip s : tile.strips) {
      out.putShort((short) s.tile).putShort((short) s.col).putShort((short) s.row);
      out.putShort((short) s.width).putShort((short) s.height);
      out.putInt(s.image == null ? 0 : s.image.length);
      if (s.image != null) out.put(s.image);
    }
    return last = new Snapshot(id,base,detail,out.array());
  }

  private void parallel(Consumer<Tile> action) {
    CompletableFuture<?>[] jobs = new CompletableFuture<?>[tiles.length];
    for (int i = 0; i < tiles.length; i++) {
      Tile tile = tiles[i];
      jobs[i] = CompletableFuture.runAsync(() -> action.accept(tile), workers);
    }
    // All plane reads finish before the ImageReader is allowed to reuse its buffer.
    CompletableFuture.allOf(jobs).join();
  }

  void copyTo(Bitmap target) {
    Canvas canvas = new Canvas(target);
    for (Tile tile : tiles) {
      canvas.drawBitmap(tile.bitmap(tile.pixels,0,0,tile.width,tile.height), null,
          new Rect(tile.x,tile.y,tile.x+tile.width,tile.y+tile.height),null);
    }
  }

  void close() {
    workers.shutdown();
    for (Tile tile : tiles) tile.bitmap.recycle();
    last = null;
  }
}
