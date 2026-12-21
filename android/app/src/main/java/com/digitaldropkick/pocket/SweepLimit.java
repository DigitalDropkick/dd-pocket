package com.digitaldropkick.pocket;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import android.os.PowerManager;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** A separate elapsed-time deadline. Never moves when a recording cycle rolls over. */
final class SweepLimit {
    static final String CHOICE = "sweepStopChoice", AT = "sweepStopAtMinute";
    static final String END = "sweepStopElapsed", WALL = "sweepStopWall";
    // Consent applies to one run only. Derive the boundary from the original elapsed
    // start, never from a renewable child or the wall clock.
    static final String SUPERVISE = "superviseFirstCycle";
    static final String UNTIL = "supervisedUntilElapsed";
    static final String HEALTH = "Battery health warning";
    static final int CLOCK = -1;
    static final int[] MINUTES = {0, 30, 60, 120, 240, 360, 480, 720, CLOCK};
    static final String[] LABELS = {"Manual stop", "After 30 minutes", "After 1 hour",
            "After 2 hours", "After 4 hours", "After 6 hours", "After 8 hours",
            "After 12 hours", "At a local time"};
    static final String RULE = "Timed repeat requires external power. Stop and save early on "
            + "power loss, any Android thermal warning, battery at 39°C or missing safety readings. "
            + "The timer follows elapsed time even if the clock changes.";
    static final long MAX = 25 * 60 * Rounds.MINUTE; // Fall-back day.
    static final int ATTENDED_STOP = 400;
    static final String ATTENDED_HOT = "Battery reached the supervised 40°C limit";
    static final String HOT = "Battery reached the 39°C limit";
    private static final DateTimeFormatter FORMAT =
            DateTimeFormatter.ofPattern("EEE HH:mm z", Locale.US);

    static long length(int choice, int minute, long wall, ZoneId zone) {
        if (choice == 0) return 0;
        if (choice != CLOCK) {
            if (Rotation.choice(MINUTES, choice) == 0)
                throw new IllegalArgumentException("Review the timed stop in Settings.");
            return choice * Rounds.MINUTE;
        }
        if (minute < 0 || minute >= 1440)
            throw new IllegalArgumentException("Choose a valid local stop time.");
        ZonedDateTime current = Instant.ofEpochMilli(wall).atZone(zone);
        LocalTime time = LocalTime.of(minute / 60, minute % 60);
        LocalDateTime target = LocalDateTime.of(current.toLocalDate(), time);
        if (minute < current.getHour() * 60 + current.getMinute()) target = target.plusDays(1);
        if (zone.getRules().getValidOffsets(target).size() != 1)
            throw new IllegalArgumentException("That hour changes with daylight saving. Choose a duration.");
        long delta = target.atZone(zone).toInstant().toEpochMilli() - wall;
        if (delta < Rounds.MINUTE || delta > MAX)
            throw new IllegalArgumentException("Choose a stop at least one minute ahead.");
        return delta;
    }

    static String when(long wall) {
        return FORMAT.format(Instant.ofEpochMilli(wall).atZone(ZoneId.systemDefault()));
    }

    static long cap(long desired, long deadline) {
        return deadline == 0 ? desired : Math.min(desired, deadline);
    }

    static long available(long remaining, long now, long deadline) {
        return deadline == 0 ? remaining : Math.max(0, Math.min(remaining, deadline - now));
    }

    static String guard(boolean plugged, int temp, int thermal) {
        if (!plugged) return "External power lost";
        if (thermal < 0 || temp == Integer.MIN_VALUE) return "Safety reading unavailable";
        if (thermal > 0) return "Android thermal warning";
        return temp >= 390 ? HOT : "";
    }

    static long supervisedEnd(boolean requested, long start, long length, long deadline) {
        if (!requested || start < 0 || length <= 0 || deadline <= start) return 0;
        return start + Math.min(Math.min(length, deadline - start), 60 * Rounds.MINUTE);
    }

    static boolean supervised(long start, long until, long deadline, long now) {
        return start >= 0 && until > start && until <= deadline && until - start <= 60 * Rounds.MINUTE
                && start <= now && now < until;
    }

    static boolean supervised(SharedPreferences p, long now) {
        return supervised(p.getLong("start",-1),p.getLong(UNTIL,0),p.getLong(END,0),now);
    }

    static String policy(boolean plugged, int temp, int thermal, int health, boolean attending) {
        String hold = guard(plugged, temp, thermal);
        if (!hold.isEmpty() && !HOT.equals(hold)) return hold;
        if (health > BatteryManager.BATTERY_HEALTH_GOOD) return HEALTH;
        if (!attending) return hold;
        if (health != BatteryManager.BATTERY_HEALTH_GOOD || temp <= 0)
            return "Safety reading unavailable";
        return temp >= ATTENDED_STOP ? ATTENDED_HOT : "";
    }

    static String check(Context context, Intent battery, boolean attending) {
        if (battery == null) return "Safety reading unavailable";
        try {
            return policy(battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) > 0,
                    battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE),
                    context.getSystemService(PowerManager.class).getCurrentThermalStatus(),
                    battery.getIntExtra(BatteryManager.EXTRA_HEALTH, -1), attending);
        } catch (RuntimeException unavailable) {
            return "Safety reading unavailable";
        }
    }

    static String preflight(Context context) { return preflight(context, false); }

    static String preflight(Context context, boolean attending) {
        return check(context, context.registerReceiver(null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED)), attending);
    }

    static String status(SharedPreferences prefs, long now) {
        long deadline = prefs.getLong(END, 0);
        if (deadline == 0) return "";
        long seconds = Math.max(0, (deadline - now + 999) / 1000);
        return String.format(Locale.US, "\nAuto-save · %s · %dh %02dm %02ds left",
                when(prefs.getLong(WALL, 0)), seconds / 3600, seconds / 60 % 60, seconds % 60)
                + (supervised(prefs,now) ? "\nSupervised · 40°C stop and Android warnings active"
                    : "\n39°C stop active");
    }
}
