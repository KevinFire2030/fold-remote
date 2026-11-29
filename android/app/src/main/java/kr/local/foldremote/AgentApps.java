package kr.local.foldremote;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;

/** Only ordinary launcher intents, two settings pages and public searches cross this boundary. */
final class AgentApps {
  static final String YOUTUBE = "com.google.android.youtube";
  static final String[] CALCULATORS = {"com.sec.android.app.popupcalculator", "com.google.android.calculator", "com.android.calculator2"};
  static final String[] CLOCKS = {"com.sec.android.app.clockpackage", "com.google.android.deskclock", "com.android.deskclock"};

  static String interactive(String pkg) {
    if (YOUTUBE.equals(pkg)) return "youtube";
    for (String p : CALCULATORS) if (p.equals(pkg)) return "calculator";
    for (String p : CLOCKS) if (p.equals(pkg)) return "clock";
    return "";
  }

  static Intent launch(Context c, String app) {
    if ("display_settings".equals(app)) return new Intent(Settings.ACTION_DISPLAY_SETTINGS);
    if ("sound_settings".equals(app)) return new Intent(Settings.ACTION_SOUND_SETTINGS);
    if ("web".equals(app)) return new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/"));
    if ("github".equals(app)) return new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/"));
    String[] packages;
    switch (app) {
      case "youtube": packages = new String[]{YOUTUBE}; break;
      case "calculator": packages = CALCULATORS; break;
      case "clock": packages = CLOCKS; break;
      default: throw new IllegalArgumentException("지원하는 앱 또는 설정을 선택하세요.");
    }
    for (String p : packages) {
      Intent i = c.getPackageManager().getLaunchIntentForPackage(p);
      if (i != null) return i;
    }
    throw new IllegalArgumentException("이 폰에 해당 앱이 설치되어 있지 않습니다.");
  }

  static Intent task(Context c, String kind, String raw) {
    if ("app".equals(kind)) return launch(c, raw);
    String value = TaskPatterns.value(kind, raw);
    Uri url;
    switch (kind) {
      case "youtube": url = Uri.parse("https://www.youtube.com/results").buildUpon().appendQueryParameter("search_query", value).build(); break;
      case "web": url = Uri.parse("https://www.google.com/search").buildUpon().appendQueryParameter("q", value).build(); break;
      case "github": url = Uri.parse("https://github.com/search").buildUpon().appendQueryParameter("q", value).build(); break;
      case "channel":
        Uri.Builder base = Uri.parse("https://www.youtube.com").buildUpon();
        if (!value.startsWith("@")) base.appendPath("channel");
        url = base.appendPath(value).build(); break;
      case "video": url = Uri.parse("https://www.youtube.com/watch").buildUpon().appendQueryParameter("v", value).build(); break;
      default: throw new IllegalArgumentException("지원하지 않는 작업입니다.");
    }
    Intent i = new Intent(Intent.ACTION_VIEW, url);
    if (("youtube".equals(kind) || "channel".equals(kind) || "video".equals(kind))
        && c.getPackageManager().getLaunchIntentForPackage(YOUTUBE) != null) i.setPackage(YOUTUBE);
    return i;
  }
}
