package kr.local.foldremote;

import android.app.Activity;
import android.os.Bundle;
import android.webkit.WebView;

/** An offline document for checking the system WebView provider on the current device. */
public final class PublicPreviewActivity extends Activity {
  @Override protected void onCreate(Bundle state) {
    super.onCreate(state);
    WebView view=new WebView(this);
    view.getSettings().setAllowFileAccess(false);
    view.getSettings().setAllowContentAccess(false);
    view.loadDataWithBaseURL(null,"<html lang='ko'><meta charset='UTF-8'><h1>WebView 문서</h1><p>Fold Remote에서 연 오프라인 문서입니다.</p></html>","text/html","UTF-8",null);
    setContentView(view);
  }
}
