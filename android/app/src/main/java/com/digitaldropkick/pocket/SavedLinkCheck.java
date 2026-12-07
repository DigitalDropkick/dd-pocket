package com.digitaldropkick.pocket;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;

/** Operator-requested, read-only, dated readiness check on the cycle form. */
final class SavedLinkCheck {
  final Activity owner;
  final SharedPreferences receipts;
  final Button button;
  final TextView status;
  private String token = "", action = "";
  private long deadline, nextInspect;
  private boolean requestedPan;
  private final Runnable poll = this::update;

  SavedLinkCheck(Activity owner, PocketUi ui, LinearLayout form) {
    this.owner = owner;
    receipts = MonitorBridge.prefs(owner);
    button = ui.button(form, "Connect my saved recovery link", false, this::start);
    status =
        ui.info(form, "Uses your saved interface and peer. Keep the paired iPhone hotspot on.");
  }

  void close() {
    status.removeCallbacks(poll);
    token = "";
  }

  private void start() {
    close();
    deadline = SystemClock.elapsedRealtime() + 90_000;
    requestedPan = false;
    nextInspect = 0;
    button.setEnabled(false);
    send("bridge", "Checking the installed backend…");
  }

  private void send(String operation, String progress) {
    try {
      action = operation;
      token = MonitorBridge.send(owner, operation);
      status.setText(progress);
      status.postDelayed(poll, 450);
    } catch (RuntimeException e) {
      finish(e.getMessage());
    }
  }

  private void finish(String message) {
    close();
    button.setEnabled(true);
    status.setText(message);
  }

  private void update() {
    if (!status.isAttachedToWindow()) {
      close();
      return;
    }
    long now = SystemClock.elapsedRealtime();
    if (now >= deadline) {
      finish(
          "Saved link unverified. Keep the hotspot on and check Internet access on the paired"
              + " iPhone in Android Bluetooth settings.");
      return;
    }
    if (nextInspect > 0) {
      if (now < nextInspect) {
        status.postDelayed(poll, 500);
        return;
      }
      nextInspect = 0;
      send("inspect", "Checking the saved peer over the alternate interface…");
      return;
    }
    if (!token.equals(receipts.getString("completed_id." + action, ""))) {
      if (!MonitorBridge.pending(receipts, action)) {
        finish("No matching backend reply. Check the Termux command permission and retry.");
        return;
      }
      status.postDelayed(poll, 450);
      return;
    }
    JSONObject r = MonitorBridge.result(receipts, action);
    if ("bridge".equals(action)) {
      if (r.optBoolean("matched"))
        send("inspect", "Checking the saved interface and recovery peer…");
      else finish(r.optString("note", "The installed backend did not match."));
      return;
    }
    JSONArray pair = r.optJSONArray("configured");
    if (!r.has("ready")) {
      finish(r.optString("error", "Backend readiness unavailable."));
      return;
    }
    if (pair == null || pair.length() != 2) {
      finish(
          "No saved peer yet. Open Tools → Advanced Wi-Fi to choose an owned recovery peer once.");
      return;
    }
    if (!requestedPan
        && RoundNative.needsLeaseRenewal(
            r,
            PanRecoveryService.held(),
            PanRecoveryService.hasIpv4(),
            PanRecoveryService.remaining())
        && PanRecoveryService.renewHeld()) {
      requestedPan = true;
      send("inspect", "Renewed the bounded Bluetooth hold · verifying the saved peer again…");
      return;
    }
    String problem =
        RoundNative.readinessProblem(
            r,
            PanRecoveryService.held(),
            PanRecoveryService.hasIpv4(),
            PanRecoveryService.remaining());
    if (problem.isEmpty()) {
      finish(
          "Ready · saved recovery peer replied over " + pair.optString(0) + " · checked just now");
      return;
    }
    if (!RoundNative.needsSavedPan(r)) {
      finish(problem);
      return;
    }
    try {
      if (!requestedPan && !PanRecoveryService.held()) PanRecoveryService.request(owner);
    } catch (RuntimeException e) {
      finish(
          "Android declined the paired Bluetooth network request. Check the iPhone hotspot and"
              + " Internet access.");
      return;
    }
    requestedPan = true;
    status.setText(
        "Waiting for Bluetooth IPv4 and a reply from the saved peer. Keep the iPhone hotspot on.");
    nextInspect = now + 8000;
    status.postDelayed(poll, 500);
  }
}
