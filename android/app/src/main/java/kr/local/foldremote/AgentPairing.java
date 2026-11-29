package kr.local.foldremote;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/** Only a local button confirms the fingerprint of a key generated on the selected PC. */
final class AgentPairing {
  private final SharedPreferences grants;
  private final String peer;
  private String pending;
  private long expires;

  AgentPairing(Context c, String self, String remote) {
    grants = c.getSharedPreferences("mcp-pairing", Context.MODE_PRIVATE);
    peer = self + "/" + remote;
  }

  synchronized String request(String fingerprint) {
    if (!fingerprint.matches("[A-Za-z0-9+/]{43}=") ||
        !fingerprint.equals(Base64.encodeToString(Base64.decode(fingerprint, Base64.DEFAULT), Base64.NO_WRAP)))
      throw new IllegalArgumentException("올바른 PC 키 지문이 필요합니다.");
    if (fingerprint.equals(grants.getString(peer, ""))) return "paired";
    if (pending() == null) {
      pending = fingerprint;
      expires = SystemClock.elapsedRealtime() + 120_000;
    }
    return fingerprint.equals(pending) ? "pending" : "busy";
  }

  synchronized String pending() {
    if (SystemClock.elapsedRealtime() >= expires) pending = null;
    return pending;
  }

  static String digits(String fingerprint) {
    long n = java.nio.ByteBuffer.wrap(Base64.decode(fingerprint, Base64.DEFAULT)).getInt() & 0xffffffffL;
    return String.format(Locale.ROOT, "%08d", n % 100_000_000);
  }

  synchronized boolean approve(String fingerprint) {
    if (fingerprint == null || !fingerprint.equals(pending())) return false;
    pending = null;
    return grants.edit().putString(peer, fingerprint).commit();
  }

  synchronized boolean accepts(String authorization) {
    if (authorization == null || !authorization.matches("Bearer [A-Za-z0-9_-]{43}")) return false;
    String expected = grants.getString(peer, "");
    return !expected.isEmpty() && MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),
        hash(authorization.substring(7)).getBytes(StandardCharsets.US_ASCII));
  }

  synchronized String pairedFingerprint() { return grants.getString(peer, ""); }

  synchronized void revoke() {
    pending = null;
    grants.edit().remove(peer).apply();
  }

  private static String hash(String value) {
    try {
      return Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII)), Base64.NO_WRAP);
    } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
  }
}
