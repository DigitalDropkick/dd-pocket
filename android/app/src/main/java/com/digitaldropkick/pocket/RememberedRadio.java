package com.digitaldropkick.pocket;

import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.usb.UsbDevice;
import android.provider.Settings;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.json.JSONObject;

/** Explicit enrollment. USB descriptors alone cannot identify a radio. No serial in exports. */
final class RememberedRadio {
  static final int SECONDS = 600;
  private static String liveSession = "", liveFingerprint = "";

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("remembered-receiver", 0);
  }

  static String fingerprint(UsbDevice device) {
    try {
      String serial = device.getSerialNumber();
      if (serial == null || serial.trim().isEmpty()) return "";
      byte[] digest = MessageDigest.getInstance("SHA-256")
          .digest(serial.getBytes(StandardCharsets.UTF_8));
      return Base64.encodeToString(digest, Base64.NO_WRAP);
    } catch (RuntimeException | NoSuchAlgorithmException unavailable) {
      return "";
    }
  }

  static String node(Context c) {
    return prefs(c).getString("node", "");
  }

  static boolean forget(Context c) {
    return prefs(c).edit().remove("node").remove("fingerprint").commit();
  }

  static boolean acceptsNode(String expected, String actual) {
    return actual.matches("![0-9a-f]{8}") && (expected.isEmpty() || expected.equals(actual));
  }

  static boolean matches(String expected, String actual, String node) {
    return !expected.isEmpty() && expected.equals(actual) && node.matches("![0-9a-f]{8}");
  }

  static boolean matches(Context c, UsbDevice d) {
    return matches(prefs(c).getString("fingerprint", ""), fingerprint(d), node(c));
  }

  // Remember only what this service actually opened and verified during a manual survey.
  static synchronized void verified(String sid, String fingerprint) {
    liveSession = sid;
    liveFingerprint = fingerprint;
  }

  static synchronized boolean enroll(Context c, JSONObject run) {
    SharedPreferences p = prefs(c);
    String node = run.optString("node"), sid = run.optString("id");
    String candidate = liveFingerprint;
    if (sid.isEmpty() || !sid.equals(liveSession)
        || !run.isNull("ended") || !"listening".equals(run.optString("state"))
        || candidate.isEmpty() || !node.matches("![0-9a-f]{8}")) return false;
    return p.edit().putString("node", node).putString("fingerprint", candidate).commit();
  }

  static boolean consume(Context c, int id) {
    int boot = Settings.Global.getInt(c.getContentResolver(), "boot_count", -1);
    if (boot < 0) return false;
    String key = boot + "/" + id;
    SharedPreferences p = prefs(c);
    return !key.equals(p.getString("lastAttach", "")) && p.edit().putString("lastAttach", key).commit();
  }
}
