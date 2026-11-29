package kr.local.foldremote;

import android.app.AlarmManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.media.AudioManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.provider.AlarmClock;
import android.provider.Settings;
import android.text.format.DateFormat;
import java.util.TimeZone;
import org.json.JSONException;
import org.json.JSONObject;

/** Public Android intents and device preferences available without privileged device access. */
final class DeviceActions {
  private static final String[][] HEADINGS = {
      {"display","디스플레이","Display"},{"sound","소리 및 진동","소리","Sound and vibration","Sound"},
      {"wifi","Wi-Fi","와이파이"},{"bluetooth","블루투스","Bluetooth"},{"wireless","연결","네트워크 및 인터넷","Connections","Network & internet"},
      {"date_time","날짜 및 시간","날짜 및 시각","Date and time"},{"language","언어","Language","Languages"},
      {"keyboard","기본 키보드 및 추가 키보드 설정","키보드 목록 및 기본값","Keyboard list and default","화면 키보드","On-screen keyboard"},
      {"device_info","휴대전화 정보","휴대전화 정보 보기","About phone"},{"storage","저장공간","저장공간 관리","Storage"},
      {"battery","배터리","배터리 사용량","Battery","Battery usage"},{"battery_saver","절전 모드","절전","Power saving","Battery Saver"},
      {"notifications","앱 알림","알림","App notifications","Notifications"},{"accessibility","접근성","Accessibility"},
      {"captions","자막 설정","자막 환경설정","Caption preferences","자막"},{"night_display","편안하게 화면 보기","Eye comfort shield","Night Light"},
      {"cast","Smart View","화면 전송","Cast"},{"print","인쇄","Printing","인쇄 서비스"},
      {"app_notifications","Fold Remote","알림 허용","Allow notifications"},{"app_info","Fold Remote","애플리케이션 정보","App info"}
  };

  static JSONObject panel(String page) throws JSONException {
    android.view.accessibility.AccessibilityNodeInfo root=RemoteAccess.agentRoot();
    String pkg=root==null ? "" : String.valueOf(root.getPackageName());
    boolean host=pkg.equals("com.android.settings") || pkg.equals("com.samsung.android.lool") || pkg.equals("com.samsung.android.sm") || pkg.equals("com.android.printspooler");
    for(String[] labels:HEADINGS)if(labels[0].equals(page)) {
      org.json.JSONArray terms=new org.json.JSONArray(java.util.Arrays.asList(labels).subList(1,labels.length));
      String marker=host ? PlayTasks.match(root,terms,false) : "";
      return new JSONObject().put("settingsVisible",host).put("marker",marker).put("verified",!marker.isEmpty());
    }
    throw new IllegalArgumentException("지원하는 설정을 선택하세요.");
  }

  static JSONObject clockVisible(String view,String label) throws JSONException {
    android.view.accessibility.AccessibilityNodeInfo root=RemoteAccess.agentRoot();
    boolean clock=root!=null && "clock".equals(AgentApps.interactive(String.valueOf(root.getPackageName())));
    String[] terms;
    switch(view) {
      case "alarms":terms=new String[]{"알람","Alarm","Alarms"};break;
      case "timers":terms=new String[]{"타이머","Timer","Timers"};break;
      case "label":terms=new String[]{"Fold Remote · "+TaskPatterns.clean(label,60)};break;
      default:throw new IllegalArgumentException("알람 또는 타이머를 선택하세요.");
    }
    String marker=clock?PlayTasks.match(root,new org.json.JSONArray(terms),false):"";
    return new JSONObject().put("clockVisible",clock).put("marker",marker).put("verified",!marker.isEmpty());
  }

  static JSONObject disableNamedAlarm(String label) throws JSONException {
    String expected="Fold Remote · "+TaskPatterns.clean(label,60);
    android.view.accessibility.AccessibilityNodeInfo root=RemoteAccess.agentRoot();
    if(root==null || !"clock".equals(AgentApps.interactive(String.valueOf(root.getPackageName()))))throw new IllegalStateException("시계의 알람 목록을 먼저 여세요.");
    for(android.view.accessibility.AccessibilityNodeInfo item:root.findAccessibilityNodeInfosByText(expected)) {
      if(!item.isVisibleToUser() || !(expected.contentEquals(String.valueOf(item.getText())) || expected.contentEquals(String.valueOf(item.getContentDescription()))))continue;
      for(int i=0;item!=null && i<4;i++,item=item.getParent()) {
        String name=String.valueOf(item.getClassName());
        if(name.contains("RecyclerView")||name.contains("ListView"))break;
        android.view.accessibility.AccessibilityNodeInfo toggle=null;
        for(int n=0;n<item.getChildCount();n++) {
          android.view.accessibility.AccessibilityNodeInfo child=item.getChild(n);
          if(child!=null && child.isCheckable() && child.isVisibleToUser()) { if(toggle!=null){toggle=null;break;}toggle=child; }
        }
        if(toggle!=null && (!toggle.isChecked() || toggle.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)))return new JSONObject().put("namedAlarm","off_requested");
      }
    }
    throw new IllegalStateException("현재 알람 목록에 이 이름의 조절 버튼이 보이지 않습니다.");
  }
  static Intent settings(Context c, String page) {
    switch (page) {
      case "display": return new Intent(Settings.ACTION_DISPLAY_SETTINGS);
      case "sound": return new Intent(Settings.ACTION_SOUND_SETTINGS);
      case "wifi": return new Intent(Settings.ACTION_WIFI_SETTINGS);
      case "bluetooth": return new Intent(Settings.ACTION_BLUETOOTH_SETTINGS);
      case "wireless": return new Intent(Settings.ACTION_WIRELESS_SETTINGS);
      case "date_time": return new Intent(Settings.ACTION_DATE_SETTINGS);
      case "language": return new Intent(Settings.ACTION_LOCALE_SETTINGS);
      case "keyboard": return new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS);
      case "device_info": return new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS);
      case "storage": return new Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS);
      case "battery": return new Intent(Intent.ACTION_POWER_USAGE_SUMMARY);
      case "battery_saver": return new Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS);
      case "notifications": return new Intent(android.os.Build.VERSION.SDK_INT>=33 ? Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS : "android.settings.NOTIFICATION_SETTINGS");
      case "accessibility": return new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
      case "captions": return new Intent(Settings.ACTION_CAPTIONING_SETTINGS);
      case "night_display": return new Intent(Settings.ACTION_NIGHT_DISPLAY_SETTINGS);
      case "cast": return new Intent(Settings.ACTION_CAST_SETTINGS);
      case "print": return new Intent(Settings.ACTION_PRINT_SETTINGS);
      case "app_notifications": return new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,c.getPackageName());
      case "app_info": return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.fromParts("package",c.getPackageName(),null));
      default: throw new IllegalArgumentException("지원하는 설정 페이지를 선택하세요.");
    }
  }

  static JSONObject state(Context c) throws JSONException {
    Configuration config=c.getResources().getConfiguration();
    AudioManager audio=c.getSystemService(AudioManager.class);
    Intent battery=c.registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
    JSONObject out=new JSONObject();
    out.put("theme",(config.uiMode & Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES ? "dark":"light");
    out.put("language",config.getLocales().get(0).toLanguageTag()).put("fontScale",(double)config.fontScale)
        .put("timezone",TimeZone.getDefault().getID()).put("clock24h",DateFormat.is24HourFormat(c))
        .put("autoRotate",setting(c,Settings.System.ACCELEROMETER_ROTATION)).put("screenTimeoutMs",setting(c,Settings.System.SCREEN_OFF_TIMEOUT))
        .put("brightness",setting(c,Settings.System.SCREEN_BRIGHTNESS)).put("autoBrightness",setting(c,Settings.System.SCREEN_BRIGHTNESS_MODE))
        .put("widthDp",config.screenWidthDp).put("heightDp",config.screenHeightDp);
    if(battery!=null)out.put("batteryLevel",battery.getIntExtra(BatteryManager.EXTRA_LEVEL,-1))
        .put("batteryScale",battery.getIntExtra(BatteryManager.EXTRA_SCALE,-1)).put("plugged",battery.getIntExtra(BatteryManager.EXTRA_PLUGGED,0));
    for (String name:new String[]{"music","alarm","ring","notification"}) {
      int stream=stream(name);
      out.put(name,new JSONObject().put("level",audio.getStreamVolume(stream)).put("max",audio.getStreamMaxVolume(stream)));
    }
    AlarmManager.AlarmClockInfo next=c.getSystemService(AlarmManager.class).getNextAlarmClock();
    return out.put("nextAlarmMs",next==null ? 0 : next.getTriggerTime());
  }

  private static int setting(Context c,String name) { return Settings.System.getInt(c.getContentResolver(),name,-1); }
  private static int stream(String name) {
    switch(name) {
      case "music": return AudioManager.STREAM_MUSIC;
      case "alarm": return AudioManager.STREAM_ALARM;
      case "ring": return AudioManager.STREAM_RING;
      case "notification": return AudioManager.STREAM_NOTIFICATION;
      default: throw new IllegalArgumentException("지원하지 않는 음량 종류입니다.");
    }
  }

  static JSONObject volume(Context c,String name,int level) throws JSONException {
    AudioManager a=c.getSystemService(AudioManager.class);
    int stream=stream(name);
    if(level<0 || level>a.getStreamMaxVolume(stream))throw new IllegalArgumentException("이 폰의 음량 범위를 확인하세요.");
    if(a.getStreamVolume(stream)!=level) {
      try { a.setStreamVolume(stream,level,0); }
      catch(SecurityException e) { throw new IllegalStateException("Android의 소리 모드 또는 방해 금지 권한이 이 음량 변경을 제한합니다."); }
    }
    return new JSONObject().put("stream",name).put("level",a.getStreamVolume(stream));
  }

  static Intent clock(JSONObject args) throws JSONException {
    String mode=args.getString("mode");
    if("show_alarms".equals(mode))return new Intent(AlarmClock.ACTION_SHOW_ALARMS);
    if("show_timers".equals(mode))return new Intent(AlarmClock.ACTION_SHOW_TIMERS);
    String label=TaskPatterns.clean(args.optString("label"),60);
    if(label.isEmpty())throw new IllegalArgumentException("알람 또는 타이머 이름을 입력하세요.");
    label="Fold Remote · "+label;
    if("set_alarm".equals(mode)) {
      int hour=args.getInt("hour"), minute=args.getInt("minute");
      if(hour<0 || hour>23 || minute<0 || minute>59)throw new IllegalArgumentException("알람 시간을 확인하세요.");
      return new Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR,hour).putExtra(AlarmClock.EXTRA_MINUTES,minute)
          .putExtra(AlarmClock.EXTRA_MESSAGE,label).putExtra(AlarmClock.EXTRA_SKIP_UI,true);
    }
    if("dismiss_alarm".equals(mode))return new Intent(AlarmClock.ACTION_DISMISS_ALARM)
        .putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE,AlarmClock.ALARM_SEARCH_MODE_LABEL).putExtra(AlarmClock.EXTRA_MESSAGE,label);
    if("set_timer".equals(mode)) {
      int seconds=args.getInt("seconds");
      if(seconds<1 || seconds>86400)throw new IllegalArgumentException("타이머는 1초부터 24시간까지 설정할 수 있습니다.");
      return new Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH,seconds)
          .putExtra(AlarmClock.EXTRA_MESSAGE,label).putExtra(AlarmClock.EXTRA_SKIP_UI,true);
    }
    throw new IllegalArgumentException("지원하지 않는 시계 작업입니다.");
  }
}
