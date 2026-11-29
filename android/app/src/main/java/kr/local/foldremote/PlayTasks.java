package kr.local.foldremote;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Published Play listings and their pre-defined, non-transactional tasks. */
final class PlayTasks {
  private final Context context;
  private final JSONArray apps;
  private JSONObject current;
  private int step;
  private static final String[] GOOGLE_SIGN_IN={"Google로 계속","Google 계정으로 계속","Google로 로그인","Google 계정으로 로그인","Continue with Google","Sign in with Google"};

  PlayTasks(Context c) {
    context=c;
    try (InputStream in=c.getAssets().open("play-catalog.json"); java.util.Scanner scanner=new java.util.Scanner(in,StandardCharsets.UTF_8.name())) {
      apps=new JSONArray(scanner.useDelimiter("\\A").next());
    } catch(Exception e) { throw new IllegalStateException("Play 목록을 읽을 수 없습니다.",e); }
  }

  private JSONObject row(int rank) throws JSONException {
    if(rank<1 || rank>apps.length())throw new IllegalArgumentException("Play 목록 번호를 확인하세요.");
    return apps.getJSONObject(rank-1);
  }

  void addSupportedPackages(java.util.Set<String> packages) {
    for(int i=0;i<apps.length();i++)packages.add(apps.optJSONObject(i).optString("pkg"));
  }

  JSONObject info(int rank) throws JSONException {
    JSONObject r=row(rank); String pkg=r.getString("pkg");
    JSONObject value=new JSONObject().put("rank",rank).put("package",pkg).put("name",r.getString("name")).put("task",r.getString("task"));
    try {
      ApplicationInfo app=context.getPackageManager().getApplicationInfo(pkg,0);
      value.put("installed",true).put("enabled",app.enabled).put("version",context.getPackageManager().getPackageInfo(pkg,0).versionName);
    } catch(PackageManager.NameNotFoundException e) { value.put("installed",false); }
    return value;
  }

  Intent store(int rank) throws JSONException {
    return new Intent(Intent.ACTION_VIEW,Uri.parse("market://details?id="+row(rank).getString("pkg"))).setPackage("com.android.vending");
  }

  Intent start(int rank, boolean task) throws JSONException {
    current=row(rank); step=0;
    String pkg=current.getString("pkg"), route=task ? current.getString("route") : "launch";
    if (!info(rank).optBoolean("installed"))throw new IllegalArgumentException("이 폰에 설치되지 않았습니다. Play 스토어에서 설치하세요.");
    switch(route) {
      case "launch": {
        Intent i=context.getPackageManager().getLaunchIntentForPackage(pkg);
        if(i==null)throw new IllegalArgumentException("이 기기에서 독립 실행 화면을 제공하지 않습니다.");
        return i;
      }
      case "google_settings":return new Intent("com.google.android.gms.settings.GOOGLE_SETTINGS");
      case "tts":return new Intent("com.android.settings.TTS_SETTINGS");
      case "webview":return new Intent(context,PublicPreviewActivity.class);
      case "wiki":return view("https://ko.wikipedia.org/wiki/온톨로지",pkg);
      case "google_search":return new Intent(Intent.ACTION_WEB_SEARCH).putExtra(android.app.SearchManager.QUERY,"서울 날씨").setPackage(pkg);
      case "mail":return new Intent(Intent.ACTION_SENDTO,Uri.parse("mailto:")).setPackage(pkg);
      case "sms":return new Intent(Intent.ACTION_SENDTO,Uri.parse("smsto:")).setPackage(pkg);
      case "accessibility":return DeviceActions.settings(context,"accessibility");
      case "ime":
        for(InputMethodInfo ime:context.getSystemService(InputMethodManager.class).getInputMethodList())
          if(pkg.equals(ime.getPackageName()) && ime.getSettingsActivity()!=null)return new Intent(Intent.ACTION_MAIN).setClassName(pkg,ime.getSettingsActivity());
        throw new IllegalArgumentException("이 키보드에서 설정 화면을 제공하지 않습니다.");
      case "android_auto":return new Intent("com.google.android.projection.gearhead.settings.START_CONNECTION_SETTINGS").setPackage(pkg);
      case "wellbeing":return new Intent("android.settings.WELLBEING_SETTINGS");
      case "calendar":return view("content://com.android.calendar/time/1796083200000",pkg);
      case "notifications":return new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,pkg);
      case "ar":return view("https://arvr.google.com/scene-viewer/1.0?file=https%3A%2F%2Fmodelviewer.dev%2Fshared-assets%2Fmodels%2FAstronaut.glb&mode=ar_preferred","com.google.android.googlequicksearchbox");
      case "rcs":return new Intent("android.settings.RCS_SETTINGS");
      case "live_caption":return new Intent("com.android.settings.action.LIVE_CAPTION_SETTINGS");
      case "app_info":return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.fromParts("package",pkg,null));
      case "contact":return new Intent(ContactsContract.Intents.Insert.ACTION).setType(ContactsContract.RawContacts.CONTENT_TYPE).setPackage(pkg);
      case "assistant":return new Intent(Intent.ACTION_VOICE_COMMAND).setPackage("com.google.android.googlequicksearchbox");
      case "dial":return new Intent(Intent.ACTION_DIAL,Uri.parse("tel:")).setPackage(pkg);
      case "note":return new Intent("android.intent.action.CREATE_NOTE").setPackage(pkg);
      default:
        if(route.startsWith("https://") || route.startsWith("geo:"))return view(route,pkg);
        throw new IllegalStateException("등록되지 않은 앱 동작입니다.");
    }
  }

  private static Intent view(String uri,String pkg) { return new Intent(Intent.ACTION_VIEW,Uri.parse(uri)).setPackage(pkg); }

  static String match(AccessibilityNodeInfo root,JSONArray terms,boolean click) {
    if(root==null)return "";
    for(int i=0;i<terms.length();i++) {
      String term=terms.optString(i);
      for(AccessibilityNodeInfo node:root.findAccessibilityNodeInfosByText(term)) {
        if(!node.isVisibleToUser() || node.isPassword())continue;
        String label=String.valueOf(node.getText()),desc=String.valueOf(node.getContentDescription());
        if(!matchesLabel(label,term,click) && !matchesLabel(desc,term,click))continue;
        if(!click)return term;
        for(int depth=0;node!=null && depth<4;depth++,node=node.getParent())
          if(node.isEnabled() && node.isClickable() && node.performAction(AccessibilityNodeInfo.ACTION_CLICK))return term;
      }
    }
    return "";
  }

  private static boolean matchesLabel(String actual,String expected,boolean click) {
    String label=actual.trim().toLowerCase(java.util.Locale.ROOT),term=expected.toLowerCase(java.util.Locale.ROOT);
    if(label.equals(term))return true;
    // Android commonly appends a tab position or button role after the displayed label.
    if(label.startsWith(term+",") || label.startsWith(term+"\n"))return true;
    if(click || term.length()<2)return false;
    return java.util.regex.Pattern.compile("(?:^|[\\s\\p{Punct}·])"+java.util.regex.Pattern.quote(term)+"(?:$|[\\s\\p{Punct}·])").matcher(label).find();
  }

  JSONObject inspect(int rank,boolean advance) throws JSONException {
    if(current==null || current.optInt("rank")!=rank)throw new IllegalStateException("먼저 이 앱의 작업을 시작하세요.");
    AccessibilityNodeInfo root=RemoteAccess.agentRoot();
    String pkg=current.getString("pkg"), route=current.getString("route");
    String visible=root==null ? "" : String.valueOf(root.getPackageName());
    boolean intended=pkg.equals(visible);
    if("webview".equals(route))intended=context.getPackageName().equals(visible) && android.webkit.WebView.getCurrentWebViewPackage()!=null
        && pkg.equals(android.webkit.WebView.getCurrentWebViewPackage().packageName);
    if("ar".equals(route)||"assistant".equals(route))intended="com.google.android.googlequicksearchbox".equals(visible);
    if(java.util.Arrays.asList("google_settings","tts","accessibility","wellbeing","notifications","rcs","live_caption","app_info").contains(route))
      intended=intended || "com.android.settings".equals(visible);
    JSONObject out=new JSONObject().put("intendedForeground",intended).put("step",step);
    if(!intended) {
      if("com.google.android.gms".equals(visible)) {
        String chooser=match(root,new JSONArray(new String[]{"계정 선택","계정을 선택하세요","Choose an account"}),false);
        if(!chooser.isEmpty())out.put("accountChooser",true).put("loginVisible",true);
      }
      return out.put("verified",false);
    }
    JSONArray steps=current.getJSONArray("steps");
    if(advance && step<steps.length()) {
      String clicked=match(root,steps.getJSONArray(step),true);
      if(!clicked.isEmpty())step++;
      return out.put("step",step).put("clicked",clicked).put("verified",false);
    }
    String marker=match(root,current.getJSONArray("markers"),false);
    String google=match(root,new JSONArray(GOOGLE_SIGN_IN),false);
    String login=match(root,new JSONArray(new String[]{"로그인","Sign in","Log in","전화번호","Phone number","Google로 계속","Continue with Google"}),false);
    return out.put("verified",step==steps.length() && !marker.isEmpty()).put("marker",marker)
        .put("nextStep",step<steps.length()).put("googleSignInOffered",!google.isEmpty()).put("loginVisible",!login.isEmpty());
  }

  JSONObject signIn(int rank,boolean google) throws JSONException {
    if(current==null || current.optInt("rank")!=rank)throw new IllegalStateException("먼저 해당 앱의 작업을 시작하세요.");
    AccessibilityNodeInfo root=RemoteAccess.agentRoot();
    if(root==null || !current.getString("pkg").equals(String.valueOf(root.getPackageName())))throw new IllegalStateException("선택한 앱에서 Google 로그인 화면을 여세요.");
    String[] choices=google ? GOOGLE_SIGN_IN : new String[]{"로그인","Sign in","Log in"};
    String button=match(root,new JSONArray(choices),true);
    if(button.isEmpty())throw new IllegalStateException("이 화면에서 해당 로그인 버튼을 찾지 못했습니다.");
    return new JSONObject().put("signIn",google?"started":"options_requested");
  }

  JSONObject skipIntro(int rank) throws JSONException {
    if(current==null || current.optInt("rank")!=rank)throw new IllegalStateException("먼저 해당 앱의 작업을 시작하세요.");
    AccessibilityNodeInfo root=RemoteAccess.agentRoot();
    if(root==null || !current.getString("pkg").equals(String.valueOf(root.getPackageName())))
      return new JSONObject().put("skipped","");
    String button=match(root,new JSONArray(new String[]{"건너뛰기","둘러보기 건너뛰기","나중에","Skip","Skip tutorial","Not now"}),true);
    return new JSONObject().put("skipped",button);
  }
}
