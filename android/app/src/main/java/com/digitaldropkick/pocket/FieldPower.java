package com.digitaldropkick.pocket;

import android.content.Intent;
import android.os.BatteryManager;

final class FieldPower {
    static int level(Intent b) {
        if (b == null) return -1;
        int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
                scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        return scale > 0 && level >= 0 && level <= scale ? Math.round(level * 100f / scale) : -1;
    }

    static boolean low(Intent b) {
        int p = level(b);
        return p >= 0 && p <= 15 && b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) == 0;
    }

    static boolean critical(Intent b) {
        return low(b) && level(b) <= 5;
    }

    static String nativeHold(int level, int thermal) {
        if (thermal >= android.os.PowerManager.THERMAL_STATUS_SEVERE)
            return "Severe thermal throttling or higher · let the phone cool";
        if (level >= 0 && level <= 5)
            return "Critical battery even on external power · charge above 5%";
        return "";
    }

    static String nativeHold(android.content.Context context) {
        Intent b = context.registerReceiver(null,
                new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int status = -1;
        try {
            status = context.getSystemService(android.os.PowerManager.class).getCurrentThermalStatus();
        } catch (RuntimeException unavailable) {
            // Battery evidence is still useful on devices without thermal telemetry.
        }
        return nativeHold(level(b), status);
    }

    static String thermal(android.os.PowerManager manager) {
        if (manager == null) return "Android thermal status unavailable";
        int status;
        try {
            status = manager.getCurrentThermalStatus();
        } catch (RuntimeException unavailable) {
            return "Android thermal status unavailable";
        }
        String[] names = {
            "none", "light", "moderate", "severe", "critical", "emergency", "shutdown"
        };
        return status >= 0 && status < names.length
                ? "Android thermal status · " + names[status]
                : "Android thermal status unavailable";
    }

    static String runtime(Intent b, BatteryManager m) {
        if (b == null || b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
            return "Runtime estimate unavailable while externally powered";
        int charge = m.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
        int current = m.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE);
        if (charge <= 0 || current == Integer.MIN_VALUE || current >= -1000)
            return "Runtime estimate unavailable · average discharge data missing";
        double hours = charge / -(double) current;
        return hours >= 0.02 && hours <= 72
                ? String.format(
                        java.util.Locale.US,
                        "Estimated %.1f h at the measured average draw · load may change",
                        hours)
                : "Runtime estimate unavailable";
    }
}
