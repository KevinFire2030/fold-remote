package kr.local.foldremote;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Owner-selected launcher apps in the current Android profile. A reinstall needs a new grant. */
final class AllowedApps {
  private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+");
  private static final String PREFS = "mcp-launcher-grants";

  static final class Entry {
    final String pkg, label;
    final long installed;
    Entry(String pkg, String label, long installed) {
      this.pkg = pkg;
      this.label = label;
      this.installed = installed;
    }
  }

  static String packageName(String value) {
    if (value.length() > 255 || !PACKAGE.matcher(value).matches())
      throw new IllegalArgumentException("Android 패키지 식별자가 필요합니다.");
    return value;
  }

  static Set<String> requested(JSONArray names) throws JSONException {
    if (names.length() < 1 || names.length() > 50)
      throw new IllegalArgumentException("한 번에 1~50개 앱의 검토를 요청하세요.");
    Set<String> packages = new LinkedHashSet<>();
    for (int i = 0; i < names.length(); i++) packages.add(packageName(names.getString(i)));
    return Collections.unmodifiableSet(packages);
  }

  private static Intent launcher(String pkg) {
    return new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg);
  }

  static long installedAt(Context c, String pkg) {
    try {
      return c.getPackageManager().getPackageInfo(pkg, 0).firstInstallTime;
    } catch (PackageManager.NameNotFoundException e) {
      return 0;
    }
  }

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
  }

  static boolean allowed(Context c, String pkg) {
    long saved = prefs(c).getLong(pkg, 0);
    return saved != 0 && saved == installedAt(c, pkg);
  }

  static List<Entry> choices(Context c, Set<String> filter) {
    PackageManager pm = c.getPackageManager();
    Map<String,Entry> byPackage = new LinkedHashMap<>();
    for (ResolveInfo item : pm.queryIntentActivities(launcher(null), 0)) {
      String pkg = item.activityInfo.packageName;
      if (!item.activityInfo.exported || byPackage.containsKey(pkg) || (filter != null && !filter.contains(pkg))) continue;
      long installed = installedAt(c, pkg);
      if (installed > 0) {
        String label = pm.getApplicationLabel(item.activityInfo.applicationInfo).toString()
            .replaceAll("[\\p{Cc}\\p{Cf}]+"," ").trim();
        byPackage.put(pkg, new Entry(pkg, label.isEmpty() ? pkg : label, installed));
      }
    }
    List<Entry> rows = new ArrayList<>(byPackage.values());
    Collator collator = Collator.getInstance();
    rows.sort((a,b) -> {
      int byName = collator.compare(a.label, b.label);
      return byName != 0 ? byName : a.pkg.compareTo(b.pkg);
    });
    return rows;
  }

  static synchronized void save(Context c, Map<String,Long> add, Set<String> remove) {
    SharedPreferences.Editor edit = prefs(c).edit();
    for (String pkg : remove) edit.remove(pkg);
    for (Map.Entry<String,Long> app : add.entrySet()) {
      if (app.getValue() != 0L && app.getValue() == installedAt(c, app.getKey()))
        edit.putLong(app.getKey(), app.getValue());
    }
    if (!edit.commit()) throw new IllegalStateException("앱 허용 설정을 저장할 수 없습니다.");
    RemoteAccess.configureEvents();
  }

  static Set<String> savedPackages(Context c) {
    return new LinkedHashSet<>(prefs(c).getAll().keySet());
  }

  static JSONArray visibleGrants(Context c) throws JSONException {
    JSONArray result = new JSONArray();
    Set<String> saved = savedPackages(c);
    if (!saved.isEmpty()) {
      for (Entry app : choices(c, saved)) {
        if (allowed(c, app.pkg))
          result.put(new JSONObject().put("package", app.pkg).put("label", app.label));
      }
    }
    return result;
  }

  static Intent launchIntent(Context c, String pkg) {
    for (ResolveInfo item : c.getPackageManager().queryIntentActivities(launcher(pkg), 0)) {
      if (pkg.equals(item.activityInfo.packageName) && item.activityInfo.exported)
        return Intent.makeMainActivity(new ComponentName(pkg, item.activityInfo.name));
    }
    return null;
  }
}
