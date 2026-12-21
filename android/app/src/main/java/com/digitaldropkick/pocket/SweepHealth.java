package com.digitaldropkick.pocket;

import android.content.Context;
import android.content.Intent;
import android.os.BatteryManager;
import android.os.PowerManager;
import java.util.Locale;
import org.json.JSONException;
import org.json.JSONObject;

/** Anonymous operating counters for a running Sweep. No additional timer or wake lock. */
final class SweepHealth {
    static final String KEY = "sweep-health/v1";
    private static final long INTERVAL = 30_000;
    private String owner = "";
    private long lastTick, lastCpu;

    boolean due(String run, long tick) {
        return !run.isEmpty() && (!run.equals(owner) || tick < lastTick || tick - lastTick >= INTERVAL);
    }

    JSONObject frame(String run, long at, long tick, long cpu) throws JSONException {
        JSONObject row = new JSONObject().put("state", "sweep_health").put("version", 1)
                .put("at", at).put("elapsed_ms", tick);
        if (run.equals(owner) && tick > lastTick && cpu >= lastCpu && lastCpu >= 0) {
            row.put("interval_ms", tick - lastTick).put("app_cpu_ms", cpu - lastCpu);
        }
        owner = run;
        lastTick = tick;
        lastCpu = cpu;
        return row;
    }

    static void power(JSONObject row, Context context, Intent battery) throws JSONException {
        if (battery != null) {
            int level = FieldPower.level(battery);
            if (level >= 0 && level <= 100) row.put("battery_pct", level);
            for (String key : new String[] {BatteryManager.EXTRA_TEMPERATURE,
                    BatteryManager.EXTRA_PLUGGED, BatteryManager.EXTRA_STATUS, BatteryManager.EXTRA_HEALTH, BatteryManager.EXTRA_VOLTAGE}) {
                if (!battery.hasExtra(key)) continue;
                int v = battery.getIntExtra(key, Integer.MIN_VALUE);
                if (v == Integer.MIN_VALUE) continue;
                if (key.equals(BatteryManager.EXTRA_TEMPERATURE)) row.put("battery_deci_c", v);
                if (key.equals(BatteryManager.EXTRA_HEALTH)) row.put("battery_health", v);
                if (key.equals(BatteryManager.EXTRA_PLUGGED)) row.put("plugged", v);
                if (key.equals(BatteryManager.EXTRA_STATUS)) row.put("battery_status", v);
                if (key.equals(BatteryManager.EXTRA_VOLTAGE)) row.put("voltage_mv", v);
            }
        }
        try {
            PowerManager pm = context.getSystemService(PowerManager.class);
            if (pm != null) {
                row.put("interactive", pm.isInteractive());
                row.put("thermal_status", pm.getCurrentThermalStatus());
            }
        } catch (RuntimeException unavailable) { /* Preserve the other measurements. */ }
        try {
            BatteryManager bm = context.getSystemService(BatteryManager.class);
            if (bm != null) {
                int current = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
                if (current != Integer.MIN_VALUE) row.put("reported_current_ua", current);
            }
        } catch (RuntimeException unavailable) { /* No estimate from cable state. */ }
    }

    static JSONObject counters(JSONObject metrics, long wall) throws JSONException {
        JSONObject values = new JSONObject();
        for (String key : new String[] {"listener_registered", "callbacks", "inserted", "cached",
                "failed", "duplicates", "rejected", "queue_peak", "ble_scan_gaps",
                "filtered_callbacks", "max_commit_lag_ms"}) {
            if (metrics.has(key)) values.put(key, metrics.get(key));
        }
        long t = metrics.optLong("committed_measurement_ms");
        if (t > 0 && t <= wall) values.put("last_measurement_age_ms", wall - t);
        return values;
    }

    static JSONObject display(JSONObject row, String run, long tick) throws JSONException {
        if (row == null || run.isEmpty() || !run.equals(row.optString("run"))
                || row.optInt("version") != 1) return null;
        long age = tick - row.optLong("elapsed_ms", -1);
        if (age < 0 || age > INTERVAL * 2 || !row.has("elapsed_ms"))
            return new JSONObject().put("state", "stale").put("detail", "Check the recording service");
        StringBuilder s = new StringBuilder();
        if (row.has("battery_pct")) s.append(row.optInt("battery_pct")).append("% · ");
        if (row.has("battery_deci_c"))
            s.append(String.format(Locale.US, "%.1f °C · ", row.optInt("battery_deci_c") / 10.0));
        if (row.has("plugged")) s.append(row.optInt("plugged") == 0 ? "battery" : "external power");
        if (row.has("thermal_status")) s.append("\nAndroid thermal status ").append(row.optInt("thermal_status"));
        long interval = row.optLong("interval_ms");
        if (interval > 0 && row.optLong("app_cpu_ms", -1) >= 0)
            s.append(String.format(Locale.US, "\nPocket CPU %.1f%% of one core over %.0f s",
                    100.0 * row.optLong("app_cpu_ms") / interval, interval / 1000.0));
        s.append(ReceiverContext.text(row.optJSONObject("receiver_context")));
        return new JSONObject().put("state", age / 1000 + " s ago").put("detail", s.toString());
    }
}
