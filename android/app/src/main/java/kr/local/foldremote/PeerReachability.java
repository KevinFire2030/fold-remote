package kr.local.foldremote;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.net.InetAddress;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;

/** Only checks addresses explicitly imported from the user's Tailscale device list. */
final class PeerReachability {
  private final Set<String> reachable = new HashSet<>();
  private final Handler main = new Handler(Looper.getMainLooper());
  private final Context context;
  private final Runnable redraw;
  private int generation;
  private long nextCheck;
  private ExecutorService worker;

  PeerReachability(Context context, Runnable redraw) {
    this.context = context;
    this.redraw = redraw;
  }

  boolean confirmed(String ip) {
    return reachable.contains(ip);
  }

  void reset() {
    generation++;
    nextCheck = 0;
    reachable.clear();
    if (worker != null) {
      worker.shutdownNow();
      worker = null;
    }
  }

  void check(String local, JSONArray devices) {
    if (local.isEmpty() || devices.length() == 0 || SystemClock.elapsedRealtime() < nextCheck)
      return;
    nextCheck = SystemClock.elapsedRealtime() + 60000;
    if (worker == null) worker = Executors.newFixedThreadPool(2);
    int current = generation;
    for (int i = 0; i < devices.length(); i++) {
      String ip = devices.optJSONObject(i).optString("ip");
      if (!Tailnet.isAddress(ip) || local.equals(ip)) continue;
      worker.execute(
          () -> {
            if (!local.equals(Tailnet.local(context))) return;
            boolean replied = false;
            try {
              replied = InetAddress.getByName(ip).isReachable(1500);
            } catch (java.io.IOException ignored) {
            }
            final boolean online = replied;
            main.post(
                () -> {
                  if (current != generation) return;
                  boolean changed = online ? reachable.add(ip) : reachable.remove(ip);
                  if (changed) redraw.run();
                });
          });
    }
  }
}
