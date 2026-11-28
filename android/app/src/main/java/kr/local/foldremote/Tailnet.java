package kr.local.foldremote;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class Tailnet {
  static final String APP = "com.tailscale.ipn";
  static final int PORT = 9425;

  static boolean isAddress(String value) {
    if (value == null
        || !value.matches("100\\.(?:0|[1-9]\\d{0,2})\\.(?:0|[1-9]\\d{0,2})\\.(?:0|[1-9]\\d{0,2})"))
      return false;
    String[] parts = value.split("\\.");
    int second = Integer.parseInt(parts[1]);
    return second >= 64
        && second < 128
        && Integer.parseInt(parts[2]) < 256
        && Integer.parseInt(parts[3]) < 256;
  }

  static String local(Context context) {
    ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
    Network network = manager.getActiveNetwork();
    NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
    LinkProperties properties = manager.getLinkProperties(network);
    if (capabilities == null
        || !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        || properties == null) return "";
    for (LinkAddress address : properties.getLinkAddresses()) {
      String ip = address.getAddress().getHostAddress();
      if (isAddress(ip)) return ip;
    }
    return "";
  }

  static String url(String address) {
    if (!isAddress(address)) throw new IllegalArgumentException("Tailscale IPv4 주소를 확인하세요");
    return "http://" + address + ":" + PORT;
  }

  private static SharedPreferences prefs(Context context) {
    return context.getSharedPreferences("tailscale-directory", Context.MODE_PRIVATE);
  }

  static void save(Context context, String email, String self, JSONArray devices) {
    prefs(context)
        .edit()
        .putString("email", email)
        .putString("self", self)
        .putString("devices", devices.toString())
        .putLong("updated", System.currentTimeMillis())
        .apply();
  }

  static boolean matches(Context context, String self) {
    return !self.isEmpty() && self.equals(prefs(context).getString("self", ""));
  }

  static String email(Context context, String self) {
    return matches(context, self) ? prefs(context).getString("email", "") : "";
  }

  static long updated(Context context) {
    return prefs(context).getLong("updated", 0);
  }

  static JSONArray devices(Context context, String self) {
    if (matches(context, self)) {
      try {
        return new JSONArray(prefs(context).getString("devices", "[]"));
      } catch (JSONException ignored) {
      }
    }
    return new JSONArray();
  }

  static String name(Context context, String self, String address) {
    JSONArray peers = devices(context, self);
    for (int i = 0; i < peers.length(); i++) {
      JSONObject peer = peers.optJSONObject(i);
      if (peer != null && address.equals(peer.optString("ip")))
        return peer.optString("name", address);
    }
    return address;
  }
}
