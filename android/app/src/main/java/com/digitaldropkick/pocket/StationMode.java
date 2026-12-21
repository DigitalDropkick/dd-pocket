package com.digitaldropkick.pocket;

import android.content.*;
import android.os.BatteryManager;
import android.os.PowerManager;

import org.json.JSONObject;

/** A managed, unassigned profile. Never reads or modifies the operator's normal Sweep choices. */
final class StationMode {
    static final String KEY = "station15",
            PROFILE = "managed-15/v1",
            SERIES = "stationSeries",
            SLICE = "stationSlice";
    static final String LOCAL = "local";
    static final int MINUTES = 15;
    static final long PERIOD = MINUTES * Rounds.MINUTE, RESERVE = 1L << 30;

    static SharedPreferences settings(Context c) {
        return c.getSharedPreferences("station-delivery", 0);
    }

    static String target(Context c) {
        return settings(c).getString("target", "");
    }

    static boolean valid(String target) {
        return LOCAL.equals(target) || target.matches("[0-9a-f]{64}");
    }

    static boolean station(JSONObject m) {
        return PROFILE.equals(m.optString("collector"));
    }

    static String check(int battery, int temperature, int thermal, int health, long space) {
        if (battery < 0 || temperature <= 0 || health < BatteryManager.BATTERY_HEALTH_GOOD)
            return "Safety reading unavailable";
        if (battery <= 5) return "Low battery";
        if (space < RESERVE) return "Less than 1 GiB free · preserve and offload existing surveys";
        // This profile permits loss of external power. All the other standard checks apply.
        return SweepLimit.policy(true, temperature, thermal, health, false);
    }

    static String hold(Context c, Intent battery) {
        if (battery == null) return "Safety reading unavailable";
        try {
            return check(
                    FieldPower.level(battery),
                    battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE),
                    c.getSystemService(PowerManager.class).getCurrentThermalStatus(),
                    battery.getIntExtra(BatteryManager.EXTRA_HEALTH, -1),
                    c.getFilesDir().getUsableSpace());
        } catch (RuntimeException unavailable) {
            return "Safety reading unavailable";
        }
    }

    static String preflight(Context c) {
        return hold(c, c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED)));
    }

    static Intent request(Context c) {
        return new Intent(c, FieldCaptureService.class)
                .setAction(Rounds.ACTION)
                .putExtra("sweep", true)
                .putExtra(KEY, true)
                .putExtra("cycle", MINUTES)
                .putExtra("minutes", 0)
                .putExtra(BleWindow.BALANCED, true)
                .putExtra("locationChoice", "{\"site\":\"\",\"auto\":false}");
    }

    static boolean stopMatches(
            String active, boolean station, String series, String requested, String expected) {
        return !active.isEmpty()
                && (active.equals(requested)
                        || station && !series.isEmpty() && series.equals(expected));
    }

    static String status(Context c) {
        SharedPreferences s = settings(c);
        String choice = target(c);
        if (choice.isEmpty()) return "";
        if (LOCAL.equals(choice)) return "Station · local archives only";
        String label = s.getString("label", "Station");
        int n = s.getInt("pending", 0);
        long last = s.getLong("last", 0);
        String at =
                last > 0
                        ? " · confirmed "
                                + new java.text.SimpleDateFormat("MMM d HH:mm", java.util.Locale.US)
                                        .format(new java.util.Date(last))
                        : " · no receipt yet";
        return label
                + at
                + (n > 0 ? " · " + n + " pending" : "")
                + (s.getBoolean("paused", false) ? " · uploads paused" : s.getString("note", ""));
    }
}
