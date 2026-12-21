package com.digitaldropkick.pocket;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.SystemClock;
import org.json.JSONException;
import org.json.JSONObject;

/** One BLE recording only. Never request location here or retain sensor axes in an export. */
final class ReceiverContext implements SensorEventListener {
    static final String OPTION = "receiverMotion";
    static final String LABEL = "Record receiver movement hints";
    static final String EXPLAIN = "Optional low-rate accelerometer summaries while recording BLE. "
            + "A quiet phone can still be moving. Tilt cannot give a bearing. "
            + "GPS quality uses existing requested fixes only. Private recordings only.";

    private SensorManager manager;
    private String sensor = "unavailable";
    private final Window interval;
    private static volatile Quality quality;
    private static volatile String requestedOwner = "";
    private final String owner;
    private final boolean gps;

    ReceiverContext(Context context, String owner, boolean gps) {
        this.owner = owner;
        this.gps = gps;
        if (gps) requestedOwner = owner;
        interval = new Window(SystemClock.elapsedRealtime(), System.currentTimeMillis());
        try {
            manager = context.getSystemService(SensorManager.class);
            Sensor s = manager == null ? null : manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER, false);
            if (s != null) {
                // A sampling hint. Even when the device delivers faster, reduce at most 2 Hz.
                sensor = manager.registerListener(this, s, 500_000) ? "registered" : "declined";
            }
        } catch (RuntimeException unavailable) {
            sensor = "declined";
        }
    }

    void close() {
        if (gps && owner.equals(requestedOwner)) {
            requestedOwner = "";
            quality = null;
        }
        if (manager == null) return;
        try {
            manager.unregisterListener(this);
        } catch (RuntimeException stopped) {
            // Receiver teardown must still finish if SensorService has gone away.
        }
        manager = null;
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (manager == null || event.values.length < 3) return;
        interval.sample(event.timestamp / 1_000_000L, SystemClock.elapsedRealtime(),
                event.values[0], event.values[1], event.values[2]);
    }

    @Override public void onAccuracyChanged(Sensor s, int accuracy) {}

    private static final class Quality {
        final String owner, band;
        final long tick;
        Quality(String owner, long tick, float accuracy) {
            this.owner = owner;
            this.tick = tick;
            band = accuracy <= 10 ? "up_to_10m" : accuracy <= 30 ? "up_to_30m" : "over_30m";
        }
    }

    static void position(String owner, long tick, float accuracy) {
        if (owner.equals(requestedOwner) && !owner.isEmpty() && tick > 0 && Float.isFinite(accuracy) && accuracy > 0)
            quality = new Quality(owner, tick, accuracy);
    }

    static String confidence(String owner, boolean gps, long tick) {
        if (!gps) return "not_requested";
        Quality fix = quality;
        if (fix == null || owner.isEmpty() || !owner.equals(fix.owner) || tick < fix.tick)
            return "no_fix";
        return tick - fix.tick > 15_000 ? "stale" : fix.band;
    }

    JSONObject summary(long tick, long wall) throws JSONException {
        return interval.finish(tick, wall, sensor).put("position", confidence(owner, gps, tick));
    }

    static String text(JSONObject row) {
        if (row == null) return "";
        return "\nReceiver accelerometer · " + row.optString("sensor") + " · "
                + row.optInt("samples") + " samples · " + row.optString("motion")
                + " · tilt " + row.optString("tilt")
                + (row.optBoolean("clock_change") ? " · clock shifted" : "")
                + "\nGPS accuracy · " + row.optString("position").replace('_', ' ');
    }

    /** Adjacent summaries use the recorder's elapsed clock. No inference across long gaps. */
    static final class Window {
        private long start, wallStart, last = -1, largest;
        private int samples, delayed, dynamic, stable, tilted;
        private double ax, ay, az;
        private boolean changed, haveAxis;

        Window(long tick, long wall) {
            start = tick;
            wallStart = wall;
        }

        void sample(long tick, long received, double x, double y, double z) {
            if (tick < start || tick > received || received - tick > 3000 || tick <= last) {
                delayed++;
                return;
            }
            if (last >= 0 && tick - last < 500) return;
            double length = Math.sqrt(x*x + y*y + z*z);
            if (!Double.isFinite(length) || length < 0.1 || length > 200) {
                delayed++;
                return;
            }
            long gap = tick - (last < 0 ? start : last);
            largest = Math.max(largest, gap);
            last = tick;
            samples++;
            if (gap > 5000) {
                haveAxis = false;
                tilted = 0;
            }
            // Conservative hints only. Two consistent samples must support a tilt change.
            if (Math.abs(length - 9.81) > 1.2) {
                dynamic++;
                tilted = 0;
                return;
            }
            stable++;
            if (!haveAxis) {
                ax = x/length;
                ay = y/length;
                az = z/length;
                haveAxis = true;
                return;
            }
            if ((x*ax + y*ay + z*az)/length < Math.cos(Math.PI/6)) {
                if (++tilted >= 2) changed = true;
            } else tilted = 0;
        }

        JSONObject finish(long tick, long wall, String sensor) throws JSONException {
            long span = tick - start;
            long gap = Math.max(largest, tick - (last < 0 ? start : last));
            boolean jump = span < 0 || Math.abs((wall - wallStart) - span) > 2000;
            boolean enough = "registered".equals(sensor) && !jump && span >= 5000
                    && gap <= 5000 && samples >= 5 && delayed == 0;
            JSONObject out = new JSONObject().put("version", 1).put("sensor", sensor)
                    .put("from_elapsed_ms", start).put("through_elapsed_ms", tick)
                    .put("samples", samples).put("discarded", delayed)
                    .put("max_gap_ms", gap).put("clock_change", jump)
                    .put("motion", !enough ? "unknown" : dynamic >= 2 ? "variation"
                            : dynamic == 0 ? "quiet" : "unknown")
                    .put("tilt", !enough || stable < 3 ? "unknown" : changed ? "changed" : "similar");
            if (last >= 0) out.put("age_ms", tick - last);
            start = tick;
            wallStart = wall;
            largest = 0;
            samples = delayed = dynamic = stable = tilted = 0;
            // Retain an in-memory gravity reference only across adjacent well-covered windows.
            if (!enough || changed || tick-last > 2500) haveAxis = false;
            changed = false;
            last = -1;
            return out;
        }
    }
}
