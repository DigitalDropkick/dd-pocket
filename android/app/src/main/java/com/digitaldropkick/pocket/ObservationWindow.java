package com.digitaldropkick.pocket;

import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;

import org.json.*;

import java.util.*;

/** Reuses the same SQLite journal schema for volatile Live and the durable survey store. */
final class ObservationWindow {
    static final String MEASURED =
            "('advertisement','platform_update','beacon','classic_response','fresh')";
    static final int MAX_VOLATILE_ROWS = 24000;
    private final RfLedger disk, buffer;
    private final Set<String> labels = new HashSet<>();
    private long cursor, prunedAt;
    volatile long capacityEvictions;

    void forgetLabels() {
        labels.clear();
    }

    ObservationWindow(RfLedger disk, RfLedger buffer) {
        this.disk = disk;
        this.buffer = buffer;
    }

    static String identity(JSONObject e) {
        return AssetRegistry.protocol(e.optString("src"))
                + "|"
                + e.optString("addr").toUpperCase(Locale.ROOT);
    }

    static String frameKey(JSONObject e) {
        String key = e.optString("key");
        int slash = key.indexOf('/');
        if (slash >= 0
                && (RfEvidence.BLE.equals(e.optString("src"))
                        || RfEvidence.WIFI.equals(e.optString("src"))))
            return key.substring(slash + 1);
        return key;
    }

    void accept(JSONObject raw) throws JSONException {
        if (AssetRegistry.protocol(raw.optString("src")).isEmpty()) return;
        // Receipt summaries have no individual frame timestamp. Historical imports are replay-only.
        if (Arrays.asList("dwell", "dwell_summary", "historical_import")
                .contains(raw.optString("class"))) return;
        if (labels.add(RfEvidence.addressKey(raw)))
            LiveRegistry.refresh(disk.getReadableDatabase(), buffer.getWritableDatabase(), raw);
        // Scanner subscriptions can receive the same physical sample with different session
        // prefixes.
        JSONObject e = new JSONObject(raw.toString());
        e.put("key", frameKey(raw)).put("raw_ref", raw.optString("raw_ref", raw.optString("key")));
        buffer.add(e);
    }

    void reset() {
        cursor = 0;
        labels.clear();
        prunedAt = 0;
        capacityEvictions = 0;
    }

    void refresh(long now) throws JSONException {
        SQLiteDatabase src = disk.getReadableDatabase(), dst = buffer.getWritableDatabase();
        long high =
                DatabaseUtils.longForQuery(
                        src, "SELECT coalesce(max(rowid),0) FROM observation", null);
        boolean more = false;
        long nextCursor = cursor;
        dst.beginTransaction();
        try (Cursor c =
                src.rawQuery(
                        "SELECT rowid,row FROM observation WHERE rowid>? AND rowid<=? AND t BETWEEN"
                            + " ? AND ? ORDER BY rowid LIMIT 513",
                        new String[] {
                            "" + cursor, "" + high, "" + (now - RfEvidence.WINDOW), "" + now
                        })) {
            int n = 0;
            while (c.moveToNext()) {
                if (++n > 512) {
                    more = true;
                    break;
                }
                JSONObject raw = new JSONObject(c.getString(1));
                accept(raw);
                nextCursor = c.getLong(0);
            }
            if (!more) nextCursor = high;
            if (now - prunedAt >= 1000) {
                dst.delete("observation", "t<?", new String[] {"" + (now - RfEvidence.WINDOW)});
                long count =
                        DatabaseUtils.longForQuery(dst, "SELECT count(*) FROM observation", null);
                if (count > MAX_VOLATILE_ROWS)
                    capacityEvictions +=
                            dst.delete(
                                    "observation",
                                    "rowid IN (SELECT rowid FROM observation ORDER BY t,rowid LIMIT"
                                        + " ?)",
                                    new String[] {"" + (count - MAX_VOLATILE_ROWS)});
                if (labels.size() > 4096) labels.clear();
                prunedAt = now;
            }
            dst.setTransactionSuccessful();
        } finally {
            dst.endTransaction();
        }
        cursor = nextCursor;
    }

    static JSONObject totals(SQLiteDatabase db, long from, long until, String sid)
            throws JSONException {
        String clause = " WHERE t BETWEEN ? AND ? AND (?='' OR sid=?)";
        String[] args = {"" + from, "" + until, sid, sid};
        JSONObject totals = new JSONObject();
        try (Cursor c =
                db.rawQuery(
                        "SELECT src,count(*),sum(CASE WHEN category IN "
                                + MEASURED
                                + " THEN 1 ELSE 0 END),count(DISTINCT identity) FROM observation"
                                + clause
                                + " GROUP BY src ORDER BY src",
                        args)) {
            long all = 0, measured = 0;
            JSONArray sources = new JSONArray();
            while (c.moveToNext()) {
                all += c.getLong(1);
                measured += c.getLong(2);
                sources.put(
                        new JSONObject()
                                .put("source", c.getString(0))
                                .put("rows", c.getLong(1))
                                .put("measured_rows", c.getLong(2))
                                .put("receiver_identities", c.getLong(3)));
            }
            return totals.put("rows", all).put("measured_rows", measured).put("sources", sources);
        }
    }
}
