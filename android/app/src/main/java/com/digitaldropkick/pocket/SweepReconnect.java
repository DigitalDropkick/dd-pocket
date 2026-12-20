package com.digitaldropkick.pocket;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.PowerManager;
import android.os.SystemClock;
import org.json.JSONObject;

/** One due platform request during an owned restoration. Never changes a lease or accepts results. */
final class SweepReconnect {
    private String nativeId = "", inspection = "";
    private boolean disabled, finished;
    private long requested, enabledAt = -1;

    static boolean managed(JSONObject result, String id) {
        JSONObject stages = result.optJSONObject("managed");
        return !id.isEmpty() && id.equals(result.optString("restoring_sweep"))
                && "handset".equals(result.optString("recovery_mode"))
                && Boolean.TRUE.equals(result.opt("guard_present"))
                && Boolean.FALSE.equals(result.opt("ready")) && !result.has("error")
                && stages != null && "verified".equals(stages.opt("driver"))
                && "verified".equals(stages.opt("android_wifi"))
                && "unverified".equals(stages.opt("association"))
                && "unverified".equals(stages.opt("global_ip"));
    }

    boolean inspect(String id, int state, boolean due, long now) {
        if (!id.equals(nativeId)) {
            nativeId = id;
            disabled = finished = false;
            inspection = "";
            enabledAt = -1;
        }
        if (finished) return false;
        if (enabledAt >= 0 && (now < enabledAt || now - enabledAt > 12_000
                || state != WifiManager.WIFI_STATE_ENABLED)) {
            finished = true;
            return false;
        }
        if (state == WifiManager.WIFI_STATE_DISABLED) disabled = true;
        if (disabled && state == WifiManager.WIFI_STATE_ENABLED && enabledAt < 0) enabledAt = now;
        return enabledAt >= 0 && !id.isEmpty() && inspection.isEmpty() && due;
    }

    void submitted(String token, long now) {
        inspection = token;
        requested = now;
    }

    boolean consume(String token, long now, long done, JSONObject result) {
        if (finished || inspection.isEmpty() || !inspection.equals(token)) return false;
        finished = true;
        return enabledAt >= 0 && requested >= enabledAt && done >= requested && now >= done
                && now - enabledAt <= 12_000 && now - done <= 6_000 && managed(result, nativeId);
    }

    static boolean superseded(long began, long stop, long restore, String id, JSONObject session) {
        if (began < 0 || stop >= began || restore >= began) return true;
        if (!id.equals(session.optString("id"))) return false;
        String state = session.optString("state");
        return !("starting".equals(state) || "listening".equals(state) || "restoring".equals(state));
    }

    boolean due(Context c, SharedPreferences round, ManagedWifi wifi, Intent power, long next) {
        String id = round.getString("nativeId", "");
        if (finished && id.equals(nativeId)) return false;
        if (!round.getBoolean("sweep", false) || !round.getBoolean("localRoot", false)
                || !round.getBoolean("nativeWasSweep", false) || round.getBoolean("stopSent", false)
                || !"start".equals(round.getString("nativeOp", ""))
                || !RoundNative.owns(round.getString("id", ""), round.getString("nativeOwner", ""))
                || power == null || power.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) == 0
                || FieldPower.level(power) <= 5) return false;
        SharedPreferences bridge = MonitorBridge.prefs(c);
        if (!MonitorBridge.pending(bridge, "start")
                || !id.equals(bridge.getString("requested-session.start", ""))
                || !bridge.getString("start-profile", "").startsWith("sweep@")
                || !bridge.getString("id.start", "").equals(round.getString("nativeRequest", ""))
                || MonitorBridge.pending(bridge, "stop") || MonitorBridge.pending(bridge, "restore"))
            return false;
        long now = SystemClock.elapsedRealtime();
        int state = wifi.state();
        boolean check = inspect(id, state, now >= next, now);
        if (finished || state != WifiManager.WIFI_STATE_ENABLED || now < next) return false;
        PowerManager pm = c.getSystemService(PowerManager.class);
        if (pm == null || pm.isInteractive() || pm.getCurrentThermalStatus() != PowerManager.THERMAL_STATUS_NONE)
            return false;
        if (check && !MonitorBridge.pending(bridge, "inspect")) {
            // Do not replace the start token. Its final receipt still owns recovery.
            try {
                submitted(MonitorBridge.send(c, "inspect", "handset"), now);
            } catch (RuntimeException unavailable) {
                finished = true;
            }
            return false;
        }
        if (inspection.isEmpty() || !inspection.equals(bridge.getString("completed_id.inspect", "")))
            return false;
        return consume(inspection, now, bridge.getLong("done.inspect", -1),
                MonitorBridge.result(bridge, "inspect"))
                && !superseded(bridge.getLong("at.start", -1), bridge.getLong("done.stop", -1),
                    bridge.getLong("done.restore", -1), id, MonitorBridge.result(bridge, "session"))
                && !HomeTrialController.wifi(c);
    }
}
