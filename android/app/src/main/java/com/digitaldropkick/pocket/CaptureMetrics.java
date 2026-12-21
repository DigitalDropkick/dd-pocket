package com.digitaldropkick.pocket;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.ArrayDeque;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Per-lease listener, callback and storage evidence. Only counters and operating state live here.
 * Active time measures a registered listener or owned inquiry, never guaranteed RF airtime.
 */
final class CaptureMetrics {
    static final String PREFIX = "capture/v1/";
    private static final int LIMIT = 64;
    private final String source, sid;
    private final long started;
    private final ArrayDeque<long[]> intervals = new ArrayDeque<>();
    private final ArrayDeque<String> intervalModes = new ArrayDeque<>();
    private String requestedMode = "unknown", openMode = "unknown";
    private long openTick = -1, openWall, activeMillis, lastCallback, lastMeasured;
    private long lastCommit, lastSaved, lag = -1, maxLag = -1, callbacks, accepted, inserted;
    private long duplicates, rejected, failed, cached, filtered, queuePeak, omitted, next;
    private long lagCount, lagSum, maxQuiet;
    private long overlaps, maxSkew;

    synchronized void overlap(long skewNanos) {
        overlaps++;
        maxSkew = Math.max(maxSkew, skewNanos);
    }
    private String mode = "pending", filter = "", state = "starting", detail = "";
    private boolean interrupted;
    private int balancedRequests, lowPowerRequests, scanGaps;
    private boolean scanGapOpen;

    synchronized void bleRequest(boolean balanced) {
        requestedMode = balanced ? "balanced" : "low_power";
        if (balanced) balancedRequests++;
        else lowPowerRequests++;
    }

    // Consecutive failures without a fresh accepted observation count as one known outage.
    synchronized void bleGap() {
        if (!scanGapOpen) scanGaps++;
        scanGapOpen = true;
    }

    synchronized int bleGaps() { return scanGaps; }

    synchronized String closingState(String requested) {
        return scanGaps > 0 && "complete".equals(requested) ? "partial" : requested;
    }

    CaptureMetrics(String source, String sid, long started) {
        this.source = source;
        this.sid = sid;
        this.started = started;
    }

    synchronized void mode(String value, String filterStatus) {
        mode = value;
        filter = filterStatus;
    }

    synchronized void filter(String value) {
        filter = value;
    }

    synchronized void interrupted() {
        interrupted = true;
    }

    synchronized void transition(String condition, String reason, boolean listening,
                                 long wall, long elapsed, long nextElapsed) {
        state = condition;
        detail = reason;
        next = nextElapsed > elapsed ? wall + (nextElapsed - elapsed) : 0;
        if (listening && openTick < 0) {
            openWall = wall;
            openTick = elapsed;
            openMode = requestedMode;
        } else if (!listening && openTick >= 0) {
            long duration = Math.max(0, elapsed - openTick);
            if (intervals.size() >= LIMIT) {
                intervals.removeFirst();
                intervalModes.removeFirst();
                omitted++;
            }
            intervals.add(new long[]{openWall, wall, duration});
            intervalModes.add(openMode);
            activeMillis += duration;
            openTick = -1;
        }
    }

    synchronized void callback(long wall, boolean background) {
        if (wall >= lastCallback)
            maxQuiet=Math.max(maxQuiet,wall-(lastCallback>0?lastCallback:started));
        lastCallback = wall;
        callbacks++;
        if (background) filtered++;
    }

    synchronized void reject(boolean duplicate) {
        if (duplicate) duplicates++;
        else rejected++;
    }

    synchronized void accept(long measured, boolean cache) {
        if (cache) cached++;
        else {
            accepted++;
            scanGapOpen = false;
            lastMeasured = Math.max(lastMeasured, measured);
        }
    }

    synchronized void queue(int depth) {
        queuePeak = Math.max(queuePeak, depth);
    }

    synchronized void fail() {
        failed++;
    }

    // A timestamp assigned inside db.add() cannot establish that endTransaction succeeded.
    synchronized void committed(long measured, long commitWall, long commitTick, long callbackTick) {
        inserted++;
        lastCommit = commitWall;
        lastSaved = Math.max(lastSaved, measured);
        lag = callbackTick >= 0 && commitTick >= callbackTick ? commitTick - callbackTick : -1;
        if (lag >= 0) {
            maxLag = Math.max(maxLag, lag);
            lagSum += lag;
            lagCount++;
        }
    }

    synchronized JSONObject snapshot(long wall, long elapsed) throws JSONException {
        JSONArray spans = new JSONArray(), modes = new JSONArray();
        for (String value : intervalModes) modes.put(value);
        for (long[] part : intervals)
            spans.put(new JSONArray().put(part[0]).put(part[1]).put(part[2]));
        long duration = openTick >= 0 ? Math.max(0, elapsed - openTick) : 0;
        if (openTick >= 0) {
            spans.put(new JSONArray().put(openWall).put(JSONObject.NULL).put(duration));
            modes.put(openMode);
        }
        JSONObject result = new JSONObject()
                .put("version", 1).put("source", source).put("session", sid)
                .put("state", state).put("detail", detail).put("mode", mode)
                .put("filter_status", filter).put("started_ms", started).put("updated_ms", wall)
                .put("listener_registered", openTick >= 0).put("active_ms", activeMillis + duration)
                .put("intervals", spans).put("omitted_intervals", omitted)
                .put("interval_modes", modes).put("ble_scan_gaps", scanGaps)
                .put("interrupted", interrupted).put("next_ms", next)
                .put("max_callback_silence_ms",Math.max(maxQuiet,wall-(lastCallback>0?lastCallback:started)))
                .put("last_callback_ms", lastCallback).put("last_measured_ms", lastMeasured)
                .put("last_commit_ms", lastCommit).put("committed_measurement_ms", lastSaved)
                .put("last_commit_lag_ms", lag).put("max_commit_lag_ms", maxLag)
                .put("commit_lag_count", lagCount).put("commit_lag_total_ms", lagSum)
                .put("ble_balanced_requests", balancedRequests).put("ble_low_power_requests", lowPowerRequests)
                .put("callbacks", callbacks).put("filtered_callbacks", filtered)
                .put("accepted", accepted).put("inserted", inserted)
                .put("duplicates", duplicates).put("rejected", rejected).put("failed", failed)
                .put("cached", cached).put("queue_peak", queuePeak).put("rf_loss", "unknown");
        if (RfEvidence.BLE.equals(source)) result.put("ble_overlap_version", BleOverlap.VERSION)
                .put("ble_overlap_callbacks", overlaps)
                .put("ble_overlap_max_skew_ns", maxSkew);
        return result;
    }

    static String deliveries(JSONObject m) {
        if (m == null || !RfEvidence.BLE.equals(m.optString("source"))) return "";
        long subset = m.optLong("filtered_callbacks"), total = m.optLong("callbacks");
        if (m.optInt("ble_overlap_version") == BleOverlap.VERSION) {
            return "BLE callbacks · " + (total - subset) + " unfiltered · " + subset
                    + " filtered · " + m.optLong("ble_overlap_callbacks")
                    + " probable overlaps counted once";
        }
        return subset > 0 && subset < total
                ? "Both BLE scans delivered. Saved row counts may include overlapping callbacks."
                : "";
    }

    static String sessionDeliveries(SQLiteDatabase db, String sid) {
        try (Cursor c = db.rawQuery("SELECT row FROM session_event WHERE sid=? AND kind='receipt'"
                + " ORDER BY seq DESC LIMIT 64", new String[]{sid})) {
            while (c.moveToNext()) {
                JSONObject row = new JSONObject(c.getString(0));
                if (!"capture_summary".equals(row.optString("state"))
                        || !("capture_summary-" + sid).equals(row.optString("receipt_id"))) continue;
                JSONObject m = row.optJSONObject("capture");
                if (m != null && sid.equals(m.optString("session"))) return deliveries(m);
            }
        } catch (JSONException | RuntimeException unavailable) {
            // Historical summaries are optional. Never borrow another run's latest receipt.
        }
        return "";
    }

    static JSONObject latest(SQLiteDatabase db, String source) {
        try (Cursor c = db.rawQuery("SELECT row FROM receipt WHERE name=?",
                new String[]{PREFIX + source})) {
            if (c.moveToFirst()) return new JSONObject(c.getString(0));
        } catch (JSONException | RuntimeException unavailable) {
            // Reading historical diagnostics must never stop the operator's workspace.
        }
        return new JSONObject();
    }

    private static String age(long then, long now) {
        return then <= 0 ? "none" : then > now ? "clock changed" : (now - then) / 1000L + " s ago";
    }

    static String describe(JSONObject m, long now) {
        return describe(m, now, true);
    }

    static String describe(JSONObject m, long now, boolean active) {
        if (m == null || m.optInt("version") != 1) return "Recorder timing unavailable";
        String delivery = deliveries(m);
        long lag = m.optLong("last_commit_lag_ms", -1);
        long next = m.optLong("next_ms");
        String filter = m.optString("filter_status");
        long heartbeat = m.optLong("updated_ms");
        boolean stale = heartbeat > now || now - heartbeat > 15000;
        return (stale ? "Previous receipt · " : "") + m.optString("state")
                + " · " + m.optString("mode") + (filter.isEmpty() ? "" : " · " + filter)
                + "\nRegistered " + m.optLong("active_ms") / 1000 + " s"
                + (RfEvidence.BLE.equals(m.optString("source")) && m.has("max_callback_silence_ms")
                    ? " · longest time without a BLE callback " + m.optLong("max_callback_silence_ms")/1000 + " s" : "")
                + (m.optBoolean("interrupted") ? " since restart · gap" : "")
                + (m.optInt("ble_scan_gaps") > 0 ? " · BLE scan gaps " + m.optInt("ble_scan_gaps") : "")
                + " · last callback " + age(m.optLong("last_callback_ms"), now)
                + "\nLatest saved measurement " + age(m.optLong("committed_measurement_ms"), now)
                + " · write completed " + age(m.optLong("last_commit_ms"), now)
                + (lag >= 0 ? " · callback to commit " + lag + " ms" : "")
                + "\n" + m.optLong("callbacks") + " callbacks · " + m.optLong("inserted") + " fresh rows · " + m.optLong("cached")
                + " cache rows · " + m.optLong("duplicates") + " repeats · "
                + m.optLong("rejected") + " excluded · " + m.optLong("failed")
                + " failed writes · peak queue " + m.optLong("queue_peak")
                + " · RF loss unknown"
                + (delivery.isEmpty() ? "" : "\n" + delivery)
                + (active && !stale && next > now ? "\nNext check in " + (next - now + 999) / 1000 + " s" : "")
                + (m.optString("detail").isEmpty() ? "" : "\n" + m.optString("detail"));
    }
}
