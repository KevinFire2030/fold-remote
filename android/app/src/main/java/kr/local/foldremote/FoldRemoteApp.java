package kr.local.foldremote;

import android.app.Application;

public final class FoldRemoteApp extends Application {
  private HostMediaMute hostMediaMute;

  @Override
  public void onCreate() {
    super.onCreate();
    hostMediaMute = new HostMediaMute(this);
  }

  HostMediaMute hostMediaMute() {
    return hostMediaMute;
  }
}
