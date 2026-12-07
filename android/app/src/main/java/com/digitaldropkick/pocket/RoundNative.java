package com.digitaldropkick.pocket;

import android.content.*;
import android.net.*;
import android.os.SystemClock;
import java.util.*;
import org.json.*;

/**
 * One guarded, metadata-only two-channel slot per round. All execution stays with MonitorBridge.
 */
final class RoundNative {
  static final long SLOT_OFFSET = 90_000L;
  final Context context;
  final SharedPreferences p, bridge;

  RoundNative(Context c) {
    context = c;
    p = Rounds.prefs(c);
    bridge = MonitorBridge.prefs(c);
  }

  static boolean busy(Context c) {
    return !Rounds.prefs(c).getString("nativeId", "").isEmpty();
  }

  static boolean ready(JSONObject r, boolean requestedPan, boolean ipv4, long lease) {
    JSONArray configured = r.optJSONArray("configured");
    boolean usesPan = configured != null && configured.optString(0).matches("bt-pan|bnep[0-9]+");
    return r.optBoolean("ready")
        && r.optBoolean("peer_verified")
        && r.optBoolean("restore")
        && !r.optBoolean("guard_present", true)
        && (!requestedPan || !usesPan || (ipv4 && lease >= 660000));
  }

  static boolean recovered(JSONObject r, String id) {
    JSONObject proof = r.optJSONObject("recovery");
    return !id.isEmpty()
        && id.equals(r.optString("id"))
        && proof != null
        && "verified".equals(proof.optString("outcome"));
  }

  static String outcome(JSONObject r) {
    String s = r.optString("state");
    if ("complete".equals(s)) return "Collected · managed Wi-Fi recovery verified";
    if ("insufficient_observations".equals(s))
      return "Listening finished · no valid beacons · recovery verified";
    return "Partial · " + s + " · managed Wi-Fi recovery verified";
  }

  private boolean atSite() {
    ReceiverPlace site = ReceiverPlace.read(context, p.getString("rootSite", ""));
    return site != null && site.insideNow(context);
  }

  private void note(String message, boolean gap) {
    SharedPreferences.Editor e = p.edit().putString("nativeNote", message);
    if (gap) e.putBoolean("gap", true);
    e.apply();
  }

  private void request(String op, String... args) {
    String token = MonitorBridge.send(context, op, args);
    p.edit()
        .putString("nativeOp", op)
        .putString("nativeRequest", token)
        .putLong("nativeAt", SystemClock.elapsedRealtime())
        .apply();
  }

  private void idle() {
    p.edit().remove("nativeOp").remove("nativeRequest").apply();
  }

  void cancel() {
    String id = p.getString("nativeId", "");
    if (id.isEmpty()) {
      idle();
      return;
    }
    if (!p.getBoolean("stopSent", false)) {
      try {
        MonitorBridge.send(context, "stop", id);
        p.edit().putBoolean("stopSent", true).apply();
      } catch (RuntimeException ignored) {
        /* The independent backend deadline still owns recovery. */
      }
    }
    note("Stop requested · awaiting this survey’s managed Wi-Fi recovery receipt", true);
  }

  String tick(long now) {
    String id = p.getString("nativeId", ""), op = p.getString("nativeOp", "");
    if (!op.isEmpty()) {
      String token = p.getString("nativeRequest", "");
      if (!token.equals(bridge.getString("completed_id." + op, ""))) {
        if (now >= p.getLong("nativeAt", 0)
            && now - p.getLong("nativeAt", 0) < MonitorBridge.timeout(op)) {
          if ("start".equals(op) && !atSite() && !p.getBoolean("stopSent", false)) cancel();
          return "";
        }
        idle();
        if (id.isEmpty()) {
          note("Native slot skipped · " + op + " preflight timed out", true);
          return "";
        }
        return recoverOrStop(id, "Native response timed out");
      }
      JSONObject r = MonitorBridge.result(bridge, op);
      idle();
      try {
        if ("start".equals(op) || "session".equals(op)) {
          if (!recovered(r, id))
            return recoverOrStop(
                id, "Recovery unverified · " + r.optString("state", "receipt unavailable"));
          p.edit().remove("nativeId").remove("stopSent").apply();
          note(outcome(r), !"complete".equals(r.optString("state")));
          try {
            checkLink(id);
          } catch (RuntimeException e) {
            note(p.getString("nativeNote", "") + " · path check unavailable", true);
          }
          return "";
        }
        if ("verify-link".equals(op)) {
          if (!p.getString("linkId", "").equals(r.optString("session"))) {
            note("Recovery verified · path receipt unavailable", true);
            return "";
          }
          String gateway = r.optString("gateway", "unconfirmed");
          note(
              p.getString("nativeNote", "")
                  + " · gateway "
                  + gateway
                  + " · DNS "
                  + r.optString("dns", "unconfirmed")
                  + " · HTTPS "
                  + r.optString("https", "unconfirmed"),
              !"verified".equals(gateway));
          return "";
        }
        if (!p.getBoolean("root", false) || p.getString("id", "").isEmpty()) return "";
        if (!atSite()) {
          note("Native slot skipped · receiver GPS cannot confirm the authorized place", true);
          return "";
        }
        if ("bridge".equals(op)) {
          if (!r.optBoolean("matched")) {
            note("Native slot skipped · " + r.optString("note", "backend unavailable"), true);
            return "";
          }
          request("inspect");
          note("Checking alternate link, root and restoration path", false);
        } else if ("inspect".equals(op)) {
          if (!ready(
              r,
              PanRecoveryService.held(),
              PanRecoveryService.hasIpv4(),
              PanRecoveryService.remaining())) {
            note(
                "Native slot skipped · "
                    + r.optString("peer_note", "root, managed Wi-Fi or recovery check incomplete"),
                true);
            return "";
          }
          if (MonitorBridge.pending(bridge, "start")
              || MonitorBridge.pending(bridge, "configure")) {
            note("Native slot skipped · another operator action is active", true);
            return "";
          }
          String next = UUID.randomUUID().toString().replace("-", "");
          // Save ownership before delivery. An interrupted dispatch must not authorize a repeat.
          if (!p.edit()
              .putString("nativeId", next)
              .putLong("nativeBegan", System.currentTimeMillis())
              .putBoolean("stopSent", false)
              .commit()) {
            note("Native slot skipped · could not persist recovery ownership", true);
            return "";
          }
          bridge.edit().putString("selected", next).apply();
          request("start", next, "quick");
          note("Native beacon capture requested · managed discovery paused", false);
        }
      } catch (RuntimeException failure) {
        if (busy(context))
          return recoverOrStop(
              p.getString("nativeId", ""), "Monitor request could not be verified");
        note("Native slot skipped · " + failure.getMessage(), true);
      }
      return "";
    }
    if (!id.isEmpty()) {
      // A manually verified emergency restoration also releases a suspended scheduler.
      JSONObject manual = MonitorBridge.result(bridge, "restore");
      if (manualAfter(manual, p.getLong("nativeBegan", Long.MAX_VALUE))) {
        p.edit().remove("nativeId").remove("stopSent").apply();
        note("Operator restoration verified · prior capture partial", true);
        return "";
      }
      if (recovered(MonitorBridge.result(bridge, "start"), id)
          || recovered(MonitorBridge.result(bridge, "session"), id)) {
        p.edit().remove("nativeId").remove("stopSent").apply();
        note("Managed Wi-Fi recovery verified · stopped cycle", true);
        return "";
      }
      return "Native capture suspended · verify restoration in Advanced Wi-Fi";
    }
    if (!p.getBoolean("root", false) || !Rounds.active(context)) return "";
    long elapsed = now - p.getLong("start", now), period = p.getInt("cycle", 10) * Rounds.MINUTE;
    long index = elapsed / period, offset = elapsed % period;
    if (index == p.getLong("nativeIndex", -1) || offset < SLOT_OFFSET) return "";
    p.edit().putLong("nativeIndex", index).apply();
    if (offset > SLOT_OFFSET + 30_000) {
      note("Native slot missed · service resumed after its start window", true);
      return "";
    }
    if (!atSite()) {
      note(
          "Native slot skipped · no recent accurate receiver GPS inside the authorized place",
          true);
      return "";
    }
    if (FieldDashboard.linkedTree(context) == null) {
      note("Native slot skipped · link DD-Pocket-Reports in Advanced Wi-Fi", true);
      return "";
    }
    try {
      request("bridge");
      note("Checking the version-matched Termux backend", false);
    } catch (RuntimeException unavailable) {
      note("Native slot skipped · " + unavailable.getMessage(), true);
    }
    return "";
  }

  static boolean manualAfter(JSONObject manual, long began) {
    JSONObject recovery = manual.optJSONObject("recovery");
    if (!manual.optBoolean("restored")
        || recovery == null
        || !"verified".equals(recovery.optString("outcome"))) return false;
    try {
      return java.time.Instant.parse(recovery.getString("ended_utc")).toEpochMilli() >= began;
    } catch (Exception incomplete) {
      return false;
    }
  }

  static void idleReceipt(Context c, String action, JSONObject receipt) {
    SharedPreferences p = Rounds.prefs(c);
    String id = p.getString("nativeId", "");
    if (id.isEmpty() || !p.getString("id", "").isEmpty()) return;
    boolean own = ("start".equals(action) || "session".equals(action)) && recovered(receipt, id);
    boolean manual =
        "restore".equals(action) && manualAfter(receipt, p.getLong("nativeBegan", Long.MAX_VALUE));
    if (own || manual)
      p.edit()
          .remove("nativeId")
          .remove("nativeOp")
          .remove("stopSent")
          .putString("nativeNote", "Managed Wi-Fi recovery verified · cycle stopped")
          .apply();
  }

  private String recoverOrStop(String id, String reason) {
    cancel();
    note(
        reason + " · automatic cycles suspended. Open Advanced Wi-Fi to verify restoration.", true);
    return reason;
  }

  private void checkLink(String id) {
    ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
    if (cm != null)
      for (Network network : cm.getAllNetworks()) {
        NetworkCapabilities cap = cm.getNetworkCapabilities(network);
        LinkProperties lp = cm.getLinkProperties(network);
        if (cap == null
            || lp == null
            || !cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            || !"wlan0".equals(lp.getInterfaceName())) continue;
        String gateway = "-";
        for (RouteInfo route : lp.getRoutes())
          if (route.isDefaultRoute() && route.getGateway() instanceof java.net.Inet4Address) {
            gateway = route.getGateway().getHostAddress();
            break;
          }
        p.edit().putString("linkId", id).apply();
        request(
            "verify-link",
            id,
            Long.toUnsignedString(network.getNetworkHandle()),
            gateway,
            bridge.getString("validation_host", ""));
        return;
      }
    note(p.getString("nativeNote", "") + " · Wi-Fi path unavailable for gateway check", true);
  }
}
