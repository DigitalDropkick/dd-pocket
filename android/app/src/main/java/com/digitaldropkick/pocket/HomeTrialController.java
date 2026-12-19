package com.digitaldropkick.pocket;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.media.*;
import android.net.*;
import android.os.*;
import android.provider.Settings;
import org.json.*;

/** Owns operator gates, never owns a scanner. All hardware runs belong to FieldCaptureService. */
final class HomeTrialController {
  static final String CHANNEL = "guided-home-actions";
  static final int ALERT = 436;
  private final FieldCaptureService service;

  HomeTrialController(FieldCaptureService service) {
    this.service = service;
  }

  static boolean wifi(Context c) {
    ConnectivityManager manager = c.getSystemService(ConnectivityManager.class);
    for (Network network : manager.getAllNetworks()) {
      NetworkCapabilities caps = manager.getNetworkCapabilities(network);
      LinkProperties link = manager.getLinkProperties(network);
      if (caps != null
          && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
          && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
          && link != null
          && !link.getLinkAddresses().isEmpty()) return true;
    }
    return false;
  }

  static void channel(Context c) {
    NotificationChannel n =
        new NotificationChannel(
            CHANNEL, "Guided baseline actions", NotificationManager.IMPORTANCE_HIGH);
    n.setDescription("Sound and vibration when a device change or confirmation is due");
    n.enableVibration(true);
    n.setVibrationPattern(new long[] {0, 180, 120, 260});
    n.setSound(
        Settings.System.DEFAULT_NOTIFICATION_URI,
        new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT).build());
    c.getSystemService(NotificationManager.class).createNotificationChannel(n);
  }

  static void alert(Context c, String message) {
    channel(c);
    Intent open =
        new Intent(c, HomeTrialActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    Notification n =
        new Notification.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.pocket_mark)
            .setContentTitle("DD Pocket · Guided Home test")
            .setContentText(message)
            .setStyle(new Notification.BigTextStyle().bigText(message))
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(
                PendingIntent.getActivity(c, ALERT, open, PendingIntent.FLAG_IMMUTABLE))
            .build();
    if (c.getSystemService(NotificationManager.class).areNotificationsEnabled())
      c.getSystemService(NotificationManager.class).notify(ALERT, n);
  }

  private void issue(JSONObject t, String why) throws JSONException {
    HomeTrial.event(t, why, System.currentTimeMillis());
    HomeTrial.save(service, t);
    alert(service, why);
  }

  void command(Intent command) {
    try {
      JSONObject t = HomeTrial.get(service);
      if (t == null
          || !t.getString("id").equals(command.getStringExtra("trial"))
          || t.getInt("stage") != command.getIntExtra("step", -1)
          || t.getJSONArray("segments").length() != command.getIntExtra("revision", -1)
          || HomeTrial.terminal(t)) return;
      String op = command.getAction();
      if (HomeTrial.START.equals(op)) {
        if ("running".equals(t.getString("state"))) return;
        if (service.cycleInUse() || !service.runs.isEmpty() || RoundNative.busy(service)) {
          issue(
              t,
              "Another recording or native recovery owns the radios. Finish it, then confirm"
                  + " again.");
          return;
        }
        if (!wifi(service)) {
          issue(t, "Connect the OnePlus to independent Home Wi-Fi, then confirm again.");
          return;
        }
        if (service.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)
                != PackageManager.PERMISSION_GRANTED
            || service.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED
            || service.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
          issue(t, "Nearby devices and precise location permissions are required.");
          return;
        }
        long elapsed = SystemClock.elapsedRealtime(), wall = System.currentTimeMillis();
        JSONObject seg = HomeTrial.confirm(t, wall, elapsed, service.boot());
        seg.put("classic", command.getBooleanExtra("classic", false));
        HomeTrial.save(service, t);
        service.getSystemService(NotificationManager.class).cancel(ALERT);
        service.startGuidedRound(seg);
        if (!seg.getString("owner").equals(Rounds.prefs(service).getString("id", ""))) {
          HomeTrial.end(t, "Recorder declined", wall, elapsed, false);
          issue(t, Rounds.prefs(service).getString("outcome", "Recorder unavailable"));
        }
        return;
      }
      if ("running".equals(t.optString("state"))) {
        JSONObject s = HomeTrial.segment(t);
        if (!s.getString("owner").equals(Rounds.prefs(service).getString("id", ""))) return;
        service.finishRounds(
            HomeTrial.ABORT.equals(op) ? "Guided test aborted" : "Paused by operator");
      } else if (HomeTrial.ABORT.equals(op)) {
        HomeTrial.abort(t, System.currentTimeMillis());
        issue(
            t, "Test aborted. Restore the starting device states. Saved recordings are available.");
      }
    } catch (JSONException e) {
      alert(service, "Cannot update the guided test. Review its saved state.");
    }
  }

  void finish(String owner, String reason, String coverage) {
    try {
      JSONObject t = HomeTrial.get(service);
      if (t == null || !"running".equals(t.optString("state"))) return;
      JSONObject s = HomeTrial.segment(t);
      if (!owner.equals(s.optString("owner"))) return;
      long elapsed = SystemClock.elapsedRealtime(), wall = System.currentTimeMillis();
      boolean restart =
          reason.startsWith("Service restarted") || s.optLong("boot") != service.boot();
      if (restart) {
        // Last persisted heartbeat, never charge time when the process might have been absent.
        elapsed =
            Math.max(
                s.getLong("start_elapsed"),
                Rounds.prefs(service).getLong("guidedHeartbeat", s.getLong("start_elapsed")));
        wall = s.getLong("start_ms") + elapsed - s.getLong("start_elapsed");
      }
      s.put("coverage", coverage);
      HomeTrial.end(t, reason, wall, elapsed, reason.startsWith("Completed"));
      if (reason.equals("Guided test aborted")) HomeTrial.abort(t, wall);
      String state = t.getString("state");
      String next =
          state.equals("waiting")
              ? HomeTrial.INSTRUCTIONS[t.getInt("stage")]
              : state.equals("complete")
                  ? "All six stages finished. Review the comparisons."
                  : state.equals("aborted")
                      ? "Test aborted. Restore the original device states."
                      : "Test paused. " + reason + ". Confirm the current state to resume.";
      issue(t, next);
    } catch (JSONException e) {
      alert(service, "Could not seal the guided segment. Keep the saved recordings for review.");
    }
  }

  // Also handles loss between saving a confirmation and opening its bounded recorder.
  static void recoverOrphan(Context c) throws JSONException {
    JSONObject t = HomeTrial.get(c);
    if (t == null || !"running".equals(t.optString("state"))) return;
    JSONObject s = HomeTrial.segment(t);
    SharedPreferences p = Rounds.prefs(c);
    if (s.getString("owner").equals(p.getString("id", ""))) {
      if (s.optLong("boot") == Settings.Global.getInt(c.getContentResolver(), "boot_count", -1)
          && Rounds.active(c)) return;
      c.startForegroundService(new Intent(c, FieldCaptureService.class));
      return;
    }
    long start = s.getLong("start_elapsed");
    long last =
        s.getString("owner").equals(p.getString("lastRun", ""))
            ? p.getLong("guidedHeartbeat", start)
            : start;
    HomeTrial.end(
        t,
        "Interrupted before verified closure",
        s.getLong("start_ms") + Math.max(0, last - start),
        last,
        false);
    HomeTrial.save(c, t);
    alert(c, "Interrupted segment saved. Confirm the device states to resume.");
  }
}
