package kr.local.foldremote;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckedTextView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SearchView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class AppAccessActivity extends Activity {
  private static volatile AppAccessActivity visible;
  static boolean reviewing() { return visible != null; }

  private final List<AllowedApps.Entry> apps = new ArrayList<>(), filtered = new ArrayList<>();
  private final Set<String> original = new HashSet<>(), selected = new HashSet<>();
  private final Rows rows = new Rows();
  private TextView count;
  private Button save, all;
  private SearchView search;
  private AgentEndpoint.Review review;
  private boolean loaded;

  @Override protected void onCreate(Bundle state) {
    super.onCreate(state);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    AgentEndpoint endpoint = SharingService.agent();
    String id = getIntent().getStringExtra("request");
    if (id != null) {
      review = endpoint == null ? null : endpoint.review();
      if (review == null || !id.equals(review.id)) { finish(); return; }
    }
    LinearLayout page = new LinearLayout(this);
    page.setOrientation(LinearLayout.VERTICAL);
    int space = (int)(16 * getResources().getDisplayMetrics().density);
    page.setPadding(space, space, space, space);
    setContentView(page);
    TextView title = new TextView(this);
    title.setText(review == null ? "MCP 앱 허용" : "PC에서 요청한 앱 검토");
    title.setTextSize(22);
    page.addView(title);
    TextView hint = new TextView(this);
    hint.setText("AI 공유의 기본 작업에 더해, 등록된 PC가 선택한 앱을 패키지명으로 실행하고 실제로 열렸는지 확인할 수 있습니다.");
    page.addView(hint);
    search = new SearchView(this);
    search.setIconifiedByDefault(false);
    search.setQueryHint("앱 이름 또는 패키지 검색");
    page.addView(search);
    count = new TextView(this);
    count.setText("설치된 앱을 읽는 중…");
    page.addView(count);
    ListView list = new ListView(this);
    list.setAdapter(rows);
    page.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
    list.setOnItemClickListener((parent,v,pos,rowId) -> {
      String pkg = filtered.get(pos).pkg;
      if (!selected.remove(pkg)) selected.add(pkg);
      update();
    });
    LinearLayout actions = new LinearLayout(this);
    page.addView(actions);
    Button cancel = button(actions,"취소");
    cancel.setOnClickListener(v -> {
      if (review != null && endpoint != null) endpoint.finishReview(review);
      finish();
    });
    if (review != null) {
      all = button(actions,"요청 전체 선택");
      all.setEnabled(false);
      all.setOnClickListener(v -> {
        for (AllowedApps.Entry a : apps) selected.add(a.pkg);
        update();
      });
    }
    save = button(actions,"선택 저장");
    save.setFilterTouchesWhenObscured(true);
    save.setEnabled(false);
    save.setOnClickListener(v -> save());
    search.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
      public boolean onQueryTextSubmit(String query) { return false; }
      public boolean onQueryTextChange(String query) { filter(query); return true; }
    });
    page.setFocusableInTouchMode(true);
    page.requestFocus();
    ArrayList<String> restored = state == null ? null : state.getStringArrayList("selected");
    String query = state == null ? "" : state.getString("query","");
    new Thread(() -> {
      List<AllowedApps.Entry> installed = AllowedApps.choices(this,review == null ? null : review.packages);
      Set<String> granted = new HashSet<>();
      for (AllowedApps.Entry app : installed)
        if (AllowedApps.allowed(this, app.pkg)) granted.add(app.pkg);
      runOnUiThread(() -> {
        if (isFinishing() || isDestroyed()) return;
        apps.addAll(installed);
        original.addAll(granted);
        Set<String> current = restored == null ? granted : new HashSet<>(restored);
        for (AllowedApps.Entry a : apps) if (current.contains(a.pkg)) selected.add(a.pkg);
        loaded = true;
        if (all != null) all.setEnabled(!apps.isEmpty());
        save.setEnabled(true);
        search.setQuery(query, false);
        filter(query);
      });
    }, "McpLauncherApps").start();
  }

  private Button button(LinearLayout bar, String label) {
    Button b = new Button(this);
    b.setText(label);
    b.setTextSize(14);
    bar.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
    return b;
  }

  private void save() {
    AgentEndpoint endpoint = SharingService.agent();
    if (review != null && (endpoint == null || endpoint.review() != review)) {
      Toast.makeText(this,"이 PC의 요청이 종료됐습니다.",Toast.LENGTH_LONG).show();
      finish(); return;
    }
    Map<String,Long> add = new HashMap<>();
    Set<String> remove = new HashSet<>(original);
    remove.removeAll(selected);
    for (AllowedApps.Entry item : apps) {
      if (selected.contains(item.pkg) && !original.contains(item.pkg)) add.put(item.pkg,item.installed);
    }
    try { AllowedApps.save(this,add,remove); }
    catch (IllegalStateException e) { Toast.makeText(this,e.getMessage(),Toast.LENGTH_LONG).show(); return; }
    if (review != null) endpoint.finishReview(review);
    Toast.makeText(this,"MCP 앱 허용 설정을 저장했습니다.",Toast.LENGTH_SHORT).show();
    finish();
  }

  private void filter(String text) {
    String q = text.trim().toLowerCase(Locale.ROOT);
    filtered.clear();
    for (AllowedApps.Entry a : apps)
      if (a.label.toLowerCase(Locale.ROOT).contains(q) || a.pkg.toLowerCase(Locale.ROOT).contains(q)) filtered.add(a);
    update();
  }

  private void update() {
    rows.notifyDataSetChanged();
    if (!loaded) return;
    String prefix = review == null ? "" : "PC 요청 "+review.packages.size()+"개 · ";
    count.setText(prefix+"실행 가능 "+apps.size()+"개 · 선택 "+selected.size()+"개");
  }

  @Override protected void onStart() { super.onStart(); visible = this; RemoteAccess.resetTouch(); }
  @Override protected void onStop() { if (visible == this) visible = null; super.onStop(); }
  @Override protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    if (loaded) state.putStringArrayList("selected",new ArrayList<>(selected));
    if (search != null) state.putString("query",search.getQuery().toString());
  }

  private final class Rows extends BaseAdapter {
    public int getCount() { return filtered.size(); }
    public AllowedApps.Entry getItem(int n) { return filtered.get(n); }
    public long getItemId(int n) { return n; }
    public View getView(int pos, View recycled, ViewGroup parent) {
      CheckedTextView view = recycled == null ? (CheckedTextView)getLayoutInflater()
          .inflate(android.R.layout.simple_list_item_multiple_choice,parent,false) : (CheckedTextView)recycled;
      AllowedApps.Entry a = getItem(pos);
      view.setSingleLine(false);
      view.setTextSize(15);
      view.setMinHeight((int)(60 * getResources().getDisplayMetrics().density));
      view.setLayoutParams(new AbsListView.LayoutParams(-1,-2));
      view.setText(a.label+"\n"+a.pkg);
      view.setChecked(selected.contains(a.pkg));
      return view;
    }
  }
}
