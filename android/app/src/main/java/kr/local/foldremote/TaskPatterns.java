package kr.local.foldremote;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Locale;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** A bounded, device-local record of app usage counts and tasks the owner chooses to remember. */
final class TaskPatterns {
  static final String[] KINDS = {"web", "youtube", "github", "channel", "video"};
  static final String[] LABELS = {"웹 검색", "유튜브 검색", "GitHub 검색", "유튜브 채널", "유튜브 영상"};
  private static final long DAY = 86_400_000L;
  private static final int MAX = 80;

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("personal-tasks", Context.MODE_PRIVATE);
  }

  static boolean enabled(Context c) { return prefs(c).getBoolean("enabled", false); }

  static synchronized void enable(Context c, boolean value) {
    prefs(c).edit().putBoolean("enabled", value).apply();
    RemoteAccess.configureEvents();
  }

  static synchronized void clear(Context c) {
    prefs(c).edit().remove("rows").apply();
  }

  static String label(String kind) {
    for (int i = 0; i < KINDS.length; i++) if (KINDS[i].equals(kind)) return LABELS[i];
    return "앱 열기";
  }

  static String clean(String text, int max) {
    String value = Normalizer.normalize(text, Normalizer.Form.NFKC).trim();
    if (value.length() > max || value.matches("(?s).*\\p{Cntrl}.*"))
      throw new IllegalArgumentException("입력 길이와 줄바꿈을 확인하세요.");
    return value;
  }

  static String value(String kind, String raw) {
    String s = clean(raw, 180);
    if (s.isEmpty()) throw new IllegalArgumentException("검색어나 공개 링크를 입력하세요.");
    if ("web".equals(kind) || "github".equals(kind) || "youtube".equals(kind)) return s;
    if (!"channel".equals(kind) && !"video".equals(kind)) throw new IllegalArgumentException("지원하지 않는 작업입니다.");
    if (s.startsWith("https://")) {
      Uri uri = Uri.parse(s);
      String host = uri.getHost();
      java.util.List<String> parts = uri.getPathSegments();
      if ("youtu.be".equals(host) && "video".equals(kind) && parts.size() == 1) s = parts.get(0);
      else if ("www.youtube.com".equals(host) || "youtube.com".equals(host) || "m.youtube.com".equals(host)) {
        if ("channel".equals(kind) && parts.size() == 2 && "channel".equals(parts.get(0))) s = parts.get(1);
        else if ("channel".equals(kind) && parts.size() == 1) s = parts.get(0);
        else if ("video".equals(kind) && "/watch".equals(uri.getPath())) s = uri.getQueryParameter("v");
        else if ("video".equals(kind) && parts.size() == 2 && "shorts".equals(parts.get(0))) s = parts.get(1);
      }
    }
    if (s != null && ("video".equals(kind) ? s.matches("[A-Za-z0-9_-]{11}")
        : s.matches("UC[A-Za-z0-9_-]{22}|@[\\p{L}\\p{M}\\p{N}_.-]{1,40}"))) return s;
    throw new IllegalArgumentException("유튜브 공개 채널 주소(@핸들 또는 UC ID)나 영상 주소를 확인하세요.");
  }

  static String appForPackage(String p) {
    switch (p) {
      case "com.google.android.youtube": return "youtube";
      case "com.android.chrome": case "com.sec.android.app.sbrowser": return "web";
      case "com.github.android": return "github";
      default: return "";
    }
  }

  static synchronized void foreground(Context c, String pkg) {
    String app = appForPackage(pkg);
    if (!enabled(c) || app.isEmpty()) return;
    try {
      remember(c, "app", app, "youtube".equals(app) ? "유튜브 · YouTube"
          : "github".equals(app) ? "GitHub · 깃허브" : "웹 브라우저", true);
    } catch (JSONException ignored) { }
  }

  private static ArrayList<JSONObject> read(Context c) throws JSONException {
    JSONArray all = new JSONArray(prefs(c).getString("rows", "[]"));
    ArrayList<JSONObject> rows = new ArrayList<>();
    long cutoff = System.currentTimeMillis() - 90 * DAY;
    for (int i = 0; i < all.length(); i++) {
      JSONObject row = all.getJSONObject(i);
      if (row.optLong("updated") >= cutoff) rows.add(row);
    }
    if (rows.size() != all.length()) write(c, rows);
    return rows;
  }

  private static void write(Context c, ArrayList<JSONObject> rows) {
    rows.sort(Comparator.comparingLong((JSONObject o) -> o.optLong("updated")).reversed());
    JSONArray out = new JSONArray();
    for (int i = 0; i < Math.min(MAX, rows.size()); i++) out.put(rows.get(i));
    prefs(c).edit().putString("rows", out.toString()).apply();
  }

  static synchronized JSONObject remember(Context c, String kind, String value, String display, boolean opened)
      throws JSONException {
    if (!enabled(c)) throw new IllegalArgumentException("폰에서 사용 패턴 학습을 먼저 켜세요.");
    if (!"app".equals(kind)) value = value(kind, value);
    display = clean(display, 120);
    ArrayList<JSONObject> rows = read(c);
    JSONObject row = null;
    for (JSONObject old : rows)
      if (kind.equals(old.optString("kind")) && value.equals(old.optString("value"))) { row = old; break; }
    long now = System.currentTimeMillis();
    if (row == null) {
      row = new JSONObject().put("id", UUID.randomUUID().toString()).put("kind", kind)
          .put("value", value).put("created", now).put("uses", 0);
      rows.add(row);
    } else if ("app".equals(kind) && now - row.optLong("updated") < 600_000L) return row;
    if (!display.isEmpty() || !row.has("label")) row.put("label", display.isEmpty() ? value : display);
    if (opened) row.put("uses", row.optInt("uses") + 1).put("lastOpened", now);
    row.put("updated", now);
    write(c, rows);
    return row;
  }

  static synchronized JSONObject find(Context c, String id) throws JSONException {
    if (enabled(c)) for (JSONObject row : read(c)) if (id.equals(row.optString("id"))) return row;
    throw new IllegalArgumentException("폰에서 학습을 켜고 저장된 작업을 다시 선택하세요.");
  }

  static synchronized void used(Context c, String id, String video) throws JSONException {
    if (!enabled(c)) return;
    ArrayList<JSONObject> rows = read(c);
    for (JSONObject row : rows) if (id.equals(row.optString("id"))) {
      long now = System.currentTimeMillis();
      row.put("uses", row.optInt("uses") + 1).put("lastOpened", now).put("updated", now);
      if (video != null) row.put("lastVideo", video);
      write(c, rows);
      return;
    }
  }

  static synchronized JSONArray suggestions(Context c, String query, int limit) throws JSONException {
    JSONArray output = new JSONArray();
    if (!enabled(c)) return output;
    String[] words = clean(query, 180).toLowerCase(Locale.ROOT).split("\\s+");
    ArrayList<JSONObject> rows = read(c);
    rows.removeIf(row -> {
      String kind = row.optString("kind");
      String surface = "app".equals(kind) ? row.optString("value") : kind;
      String aliases = "github".equals(surface) ? "깃허브 github 검색" : "web".equals(surface) ? "웹 구글 google 검색"
          : "youtube".equals(surface) || "channel".equals(surface) || "video".equals(surface) ? "유튜브 유뷰브 youtube" : "";
      String haystack = (row.optString("label") + " " + row.optString("value") + " " + aliases + " " + label(kind)).toLowerCase(Locale.ROOT);
      for (String word : words) if (!haystack.contains(word)) return true;
      return false;
    });
    long now = System.currentTimeMillis();
    rows.sort(Comparator.comparingDouble((JSONObject row) ->
        ("app".equals(row.optString("kind")) ? 0 : 4) + Math.log1p(row.optInt("uses"))
        + 3.0 / (1 + Math.max(0L, now - row.optLong("updated")) / (double) DAY)).reversed());
    for (int i = 0; i < Math.min(rows.size(), limit); i++) output.put(rows.get(i));
    return output;
  }
}
