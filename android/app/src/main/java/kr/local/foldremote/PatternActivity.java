package kr.local.foldremote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.WindowManager;
import android.widget.*;
import java.text.DateFormat;
import java.util.Date;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

public final class PatternActivity extends Activity {
  private LinearLayout page;
  private Spinner kind;
  private EditText name, query;
  private TextView history, feedback;

  @Override public void onCreate(Bundle state) {
    super.onCreate(state);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    ScrollView scroll = new ScrollView(this);
    page = new LinearLayout(this);
    page.setOrientation(LinearLayout.VERTICAL);
    int pad = (int)(18 * getResources().getDisplayMetrics().density);
    page.setPadding(pad,pad,pad,pad);
    scroll.addView(page); setContentView(scroll);
    TextView heading = line("사용 패턴"); heading.setTextSize(22);
    line("켜면 잠금 해제 중 유튜브·브라우저·GitHub의 앱 열림을 10분 단위로 집계합니다. 여기서 저장하거나 Fold Remote로 실행한 검색어·채널도 이 폰에 보관합니다. 등록한 PC는 AI 공유 중에 이 요약을 조회할 수 있습니다.");
    Switch learn = new Switch(this);
    learn.setText("사용 패턴 학습"); learn.setChecked(TaskPatterns.enabled(this)); page.addView(learn);
    kind = new Spinner(this);
    ArrayAdapter<String> choices = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, TaskPatterns.LABELS);
    kind.setAdapter(choices); page.addView(kind);
    name = input("작업 이름 (선택)");
    query = input("검색어, 유튜브 채널 또는 영상 주소");
    button("작업 저장", () -> save(false));
    button("저장하고 실행", () -> save(true));
    feedback = line("");
    history = line("");
    button("기록 삭제", () -> new AlertDialog.Builder(this).setMessage("이 폰에 저장한 작업과 사용 횟수를 모두 삭제할까요?")
        .setNegativeButton("취소", null).setPositiveButton("모두 삭제", (d,w) -> {
          TaskPatterns.clear(this); feedback.setText("기록을 삭제했습니다."); refresh();
        }).show());
    learn.setOnCheckedChangeListener((v,on) -> { TaskPatterns.enable(this,on); refresh(); });
    if (state == null && Intent.ACTION_SEND.equals(getIntent().getAction())) importShared(getIntent());
    refresh();
  }

  private TextView line(String text) {
    TextView v = new TextView(this); v.setText(text); v.setTextSize(16); page.addView(v); return v;
  }

  @Override protected void onResume() {
    super.onResume();
    refresh();
  }
  private EditText input(String hint) {
    EditText v = new EditText(this); v.setSingleLine(); v.setHint(hint);
    v.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(180)});
    page.addView(v); return v;
  }
  private void button(String title, Runnable action) {
    Button b = new Button(this); b.setText(title); page.addView(b); b.setOnClickListener(v -> action.run());
  }

  private void importShared(Intent intent) {
    String text = intent.getStringExtra(Intent.EXTRA_TEXT);
    if (text == null || text.length() > 3500) return;
    Matcher m = Pattern.compile("https://[^\\s<>]+").matcher(text);
    if (!m.find()) return;
    Uri u = Uri.parse(m.group()); String h = u.getHost(), path = u.getPath();
    if (u.getUserInfo() != null || u.getPort() != -1 || path == null) return;
    String category = null, value = null;
    if ("github.com".equals(h) && "/search".equals(path)) { category = "github"; value = u.getQueryParameter("q"); }
    if (("www.google.com".equals(h) || "www.google.co.kr".equals(h)) && "/search".equals(path)) {
      category = "web"; value = u.getQueryParameter("q");
    }
    if ("youtu.be".equals(h) || "www.youtube.com".equals(h) || "youtube.com".equals(h) || "m.youtube.com".equals(h)) {
      if ("/results".equals(path)) { category = "youtube"; value = u.getQueryParameter("search_query"); }
      else { category = path.startsWith("/@") || path.startsWith("/channel/") ? "channel" : "video"; value = u.toString(); }
    }
    if (category == null || value == null) { feedback.setText("지원하는 공개 검색이나 유튜브 링크를 선택하세요."); return; }
    try {
      value = TaskPatterns.value(category, value);
      kind.setSelection(java.util.Arrays.asList(TaskPatterns.KINDS).indexOf(category));
      query.setText(value);
      feedback.setText("작업 이름을 확인하고 저장하세요.");
    } catch (IllegalArgumentException e) { feedback.setText(e.getMessage()); }
  }

  private void save(boolean open) {
    try {
      String type = TaskPatterns.KINDS[kind.getSelectedItemPosition()];
      String value = TaskPatterns.value(type, query.getText().toString());
      JSONObject item = TaskPatterns.remember(this, type, value, name.getText().toString(), false);
      if (open) {
        startActivity(AgentApps.task(this, type, value));
        TaskPatterns.used(this, item.getString("id"), null);
      }
      feedback.setText("저장했습니다."); refresh();
    } catch (Exception e) { feedback.setText(e instanceof IllegalArgumentException ? e.getMessage() : "작업을 열거나 저장할 수 없습니다."); }
  }

  private void refresh() {
    if (!TaskPatterns.enabled(this)) { history.setText(R.string.pattern_learning_off); return; }
    try {
      JSONArray rows = TaskPatterns.suggestions(this,"",80);
      StringBuilder list = new StringBuilder("이 폰에 저장된 항목 ").append(rows.length()).append("개");
      for (int i=0;i<rows.length();i++) {
        JSONObject row=rows.getJSONObject(i);
        list.append("\n").append(row.getString("label")).append(" · ").append(TaskPatterns.label(row.getString("kind")))
            .append(" · ").append(row.getInt("uses")).append("회 · ")
            .append(DateFormat.getDateInstance().format(new Date(row.getLong("updated"))));
      }
      history.setText(list);
    } catch (Exception e) { history.setText("기록을 읽지 못했습니다."); }
  }
}
