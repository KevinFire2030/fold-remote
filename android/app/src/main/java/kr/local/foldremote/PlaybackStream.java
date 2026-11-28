package kr.local.foldremote;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.os.Process;
import java.util.Arrays;

@android.annotation.TargetApi(android.os.Build.VERSION_CODES.Q)
final class PlaybackStream {
  private final AudioRecord record;
  private final DirectServer server;
  private volatile boolean running = true;

  PlaybackStream(android.content.Context context, MediaProjection projection, DirectServer server) {
    if (context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
      throw new SecurityException("Playback capture permission is required");
    }
    this.server = server;
    AudioPlaybackCaptureConfiguration capture =
        new AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .excludeUid(Process.myUid())
            .build();
    AudioFormat format =
        new AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .setSampleRate(48000)
            .build();
    int min =
        AudioRecord.getMinBufferSize(
            48000, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
    record =
        new AudioRecord.Builder()
            .setAudioPlaybackCaptureConfig(capture)
            .setAudioFormat(format)
            .setBufferSizeInBytes(Math.max(min, 15360))
            .build();
    try {
      record.startRecording();
    } catch (RuntimeException e) {
      record.release();
      throw e;
    }
    new Thread(this::pump, "fold-playback").start();
  }

  private void pump() {
    byte[] buffer = new byte[3841];
    buffer[0] = 1;
    server.audioAvailable(true);
    try {
      while (running) {
        int received = record.read(buffer, 1, buffer.length - 1, AudioRecord.READ_BLOCKING);
        if (received <= 0) break;
        if (server.watching()) server.sound(Arrays.copyOf(buffer, received + 1));
      }
    } finally {
      server.audioAvailable(false);
      record.release();
    }
  }

  void close() {
    running = false;
    try {
      record.stop();
    } catch (IllegalStateException ignored) {
    }
  }
}
