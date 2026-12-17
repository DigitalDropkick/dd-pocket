package com.digitaldropkick.pocket;

import android.content.*;
import android.hardware.usb.UsbDevice;
import android.os.SystemClock;
import java.util.UUID;
import org.json.JSONObject;

/** One explicit survey or reconnect request, shared by Home, receiver tools and Pocket Sweep. */
final class HomeReceiver {
  static final String[] LABELS = {
    "30 seconds", "2 minutes", "5 minutes", "15 minutes", "30 minutes", "1 hour", "10 minutes"
  };
  static final int[] SECONDS = {30, 120, 300, 900, 1800, 3600, 600};
  static final String ACTION = "com.digitaldropkick.pocket.SURVEY_USB_GRANT";
  static final long WAIT_MS = 120_000;

  static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("home-receiver", 0);
  }

  static boolean inWindow(long elapsed, long wall) {
    return elapsed >= 0 && elapsed < WAIT_MS && wall >= 0 && wall < WAIT_MS;
  }

  static boolean pending(SharedPreferences p) {
    return p.contains("request")
        && inWindow(
            SystemClock.elapsedRealtime() - p.getLong("elapsed", -1),
            System.currentTimeMillis() - p.getLong("wall", 0));
  }

  static boolean dispatching(SharedPreferences p) {
    long age = SystemClock.elapsedRealtime() - p.getLong("dispatchElapsed", -10000);
    return age >= 0 && age < 8000 && !p.getString("dispatch", "").isEmpty();
  }

  static void begin(Context c, int preset, String antenna, boolean gps, String session) {
    SharedPreferences p = prefs(c);
    if (pending(p) || dispatching(p)) return;
    p.edit()
        .remove("attempt")
        .remove("dispatch")
        .remove("token")
        .remove("note")
        .remove("chosen")
        .putInt("device", -1)
        .putString("request", UUID.randomUUID().toString())
        .putString("sid", session)
        .putString("antenna", antenna)
        .putBoolean("gps", gps)
        .putInt("seconds", SECONDS[preset])
        .putLong("elapsed", SystemClock.elapsedRealtime())
        .putLong("wall", System.currentTimeMillis())
        .commit();
  }

  static void finish(Context c, String note) {
    prefs(c)
        .edit()
        .remove("request")
        .remove("attempt")
        .remove("token")
        .putString("note", note)
        .commit();
  }

  static void forgetAttachment(SharedPreferences p) {
    p.edit().remove("attempt").putInt("device", -1).commit();
  }

  static void ask(Context c, ReceiverUsb usb, UsbDevice device) {
    SharedPreferences p = prefs(c);
    String attempt = UUID.randomUUID().toString();
    if (!p.edit().putString("attempt", attempt).putInt("device", device.getDeviceId()).commit())
      return;
    try {
      UsbGrant.request(c, usb.manager, device, ACTION, attempt);
    } catch (RuntimeException failure) {
      finish(c, "Android could not open USB permission. Recheck USB and try again.");
    }
  }

  static void granted(Context c, String attempt) {
    SharedPreferences p = prefs(c);
    if (!pending(p) || attempt == null || !attempt.equals(p.getString("attempt", ""))) return;
    ReceiverUsb usb = new ReceiverUsb(c);
    UsbDevice d = usb.find(p.getInt("device", -1));
    if (d == null) {
      if (p.getBoolean("chosen", false))
        finish(c, "Selected receiver disconnected. Start again to choose a radio.");
      else forgetAttachment(p);
    } else if (!usb.hasGrant(d))
      finish(c, "USB access declined. Tap Start or Reconnect to ask again.");
    // Only the visible, resumed survey screen dispatches after checking the actual grant again.
  }

  static void dispatch(Context c, UsbDevice device) {
    SharedPreferences p = prefs(c);
    if (!pending(p)) return;
    String token = p.getString("request", ""), sid = p.getString("sid", "");
    Intent i = new Intent(c, ReceiverService.class).putExtra("device", device.getDeviceId());
    if (sid.isEmpty())
      i.setAction("start")
          .putExtra("radio", true)
          .putExtra("gps", p.getBoolean("gps", false))
          .putExtra("seconds", p.getInt("seconds", 0))
          .putExtra("antenna", p.getString("antenna", "mobile"))
          .putExtra("home_request", token);
    else i.setAction("authorize").putExtra("sid", sid);
    if (!p.edit()
        .remove("request")
        .remove("attempt")
        .putString("dispatch", token)
        .putLong("dispatchElapsed", SystemClock.elapsedRealtime())
        .putString("note", "Opening USB receiver · waiting for handshake")
        .commit()) return;
    try {
      c.startForegroundService(i);
    } catch (RuntimeException ex) {
      p.edit()
          .remove("dispatch")
          .putString("note", "Android declined the start. Return to the survey and retry.")
          .commit();
    }
  }

  static String status(Context c, JSONObject s) {
    SharedPreferences p = prefs(c);
    if (pending(p))
      return p.contains("attempt")
          ? "Waiting for Android USB permission"
          : "Waiting for a USB receiver";
    if (s == null) return p.getString("note", "Ready to start a LoRa survey");
    JSONObject h = s.optJSONObject("usb_health"), n = h == null ? null : h.optJSONObject("counts");
    int fixes = n == null ? 0 : n.optInt("gps_fixes"),
        fresh = n == null ? 0 : n.optInt("packet_fresh");
    String text =
        (s.isNull("ended") ? "Current survey · " : "Last saved survey · ")
            + s.optString("state", "unknown")
            + " · "
            + fresh
            + " fresh RF packets · "
            + fixes
            + " GPS fixes";
    if (s.isNull("ended") && "listening".equals(s.optString("state"))) {
      JSONObject last = h == null ? null : h.optJSONObject("last");
      long replied = last == null ? 0 : RfEvidence.ms(last, "usb_reply");
      long heard = last == null ? 0 : RfEvidence.ms(last, "fresh_rf");
      long now = System.currentTimeMillis();
      if (replied > 0 && replied <= now)
        text += " · last USB reply " + (now - replied) / 1000 + " s ago";
      if (s.optInt("segments") > 1) text += " · USB segment " + s.optInt("segments");
      if (fresh == 0) text += " · waiting for first fresh reception";
      else if (heard > 0 && heard <= now)
        text += " · last fresh RF " + (now - heard) / 1000 + " s ago";
    }
    return text;
  }
}
