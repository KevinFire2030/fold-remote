package kr.local.foldremote;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.util.Log;

/** Temporarily silences the host's media stream while a viewer receives playback audio. */
final class HostMediaMute {
  private static final int MUSIC = AudioManager.STREAM_MUSIC;
  private static final String RESTORE_MUTE = "restore_media_mute";
  private final AudioManager audio;
  private final SharedPreferences journal;
  private boolean ownsMute;

  HostMediaMute(Context context) {
    audio = context.getSystemService(AudioManager.class);
    journal = context.getSharedPreferences("host-audio", Context.MODE_PRIVATE);
    ownsMute = journal.getBoolean(RESTORE_MUTE, false);
    // Android can kill a projecting process without calling Service.onDestroy().
    release();
  }

  synchronized boolean acquire() {
    try {
      if (audio.isStreamMute(MUSIC) || audio.getStreamVolume(MUSIC) == 0) return true;
      if (audio.isVolumeFixed()) return false;
      // Persist ownership before changing the device. ADJUST_MUTE retains the exact volume,
      // including Samsung's finer media-volume steps and the saved level for each output.
      if (!journal.edit().putBoolean(RESTORE_MUTE, true).commit()) {
        journal.edit().remove(RESTORE_MUTE).apply();
        return false;
      }
      ownsMute = true;
      audio.adjustStreamVolume(MUSIC, AudioManager.ADJUST_MUTE, 0);
      if (audio.isStreamMute(MUSIC)) return true;
    } catch (SecurityException e) {
      Log.w("FoldAudio", "Android denied host media mute", e);
    }
    release();
    return false;
  }

  synchronized void release() {
    if (!ownsMute) return;
    try {
      if (audio.isStreamMute(MUSIC)) {
        audio.adjustStreamVolume(MUSIC, AudioManager.ADJUST_UNMUTE, 0);
        if (audio.isStreamMute(MUSIC)) return;
      }
      ownsMute = false;
      if (!journal.edit().remove(RESTORE_MUTE).commit()) {
        Log.w("FoldAudio", "Could not clear the completed mute recovery record");
      }
    } catch (SecurityException e) {
      Log.w("FoldAudio", "Android denied host media restore", e);
    }
  }
}
