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
    volatile long capacityEvictions, backlog;
    final Map<String, long[]> stages = new TreeMap<>();
    final Map<String, Long> lostBySource = new TreeMap<>();
    long lastLatency;
    // Limit each receiver in memory and remove surplus samples from noisy identities first.
    static final String EVICT_SQL =
            "DELETE FROM observation WHERE rowid IN (SELECT rid FROM (SELECT rowid"
                + " rid,t,row_number() OVER(PARTITION BY radio_addr ORDER BY t DESC,rowid DESC)"
                + " depth FROM observation WHERE src=?) ORDER BY depth DESC,t,rid LIMIT ?)";

    long durableCursor() { return cursor; }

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

    final SignalHistory signalHistory = new SignalHistory();

    void accept(JSONObject raw) throws JSONException {
        accept(raw, false);
    }

    private void accept(JSONObject raw, boolean durable) throws JSONException {
        String src = raw.optString("src");
        long[] counts = stages.computeIfAbsent(src, k -> new long[5]);
        counts[0]++;
        if (AssetRegistry.protocol(raw.optString("src")).isEmpty()) return;
        // Receipt summaries have no individual frame timestamp. Historical imports are replay-only.
        if (Arrays.asList("dwell", "dwell_summary", "historical_import")
                .contains(raw.optString("class"))) return;
        if (labels.add(RfEvidence.addressKey(raw)))
            LiveRegistry.refresh(disk.getReadableDatabase(), buffer.getWritableDatabase(), raw);
        // Scanner subscriptions can receive the same physical sample with different session
        // prefixes.
        JSONObject e = new JSONObject(raw.toString());
        e.put("saved_frame",durable).put("key", frameKey(raw)).put("journal_key", raw.getString("key"))
                .put("raw_ref", raw.optString("raw_ref", raw.optString("key")));
        counts[1]++;
        if (buffer.add(e)) {
            counts[2]++;
            signalHistory.accept(e, System.currentTimeMillis());
        }
        else {
            counts[3]++;
            // Identical Android timestamp/address received through both subscriptions.
            // Promote only in RAM without incrementing the RF history a second time.
            if (durable && buffer.promote(e)) signalHistory.promote(e);
        }
        lastLatency =
                Math.max(
                        0,
                        System.currentTimeMillis() - raw.optLong("ingested_at", raw.optLong("at")));
    }

    void reset() {
        signalHistory.clear();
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
                accept(raw, true);
                nextCursor = c.getLong(0);
            }
            if (!more) nextCursor = high;
            if (now - prunedAt >= 1000) {
                dst.delete("observation", "t<?", new String[] {"" + (now - RfEvidence.WINDOW)});
                Map<String, Long> excess = new LinkedHashMap<>();
                try (Cursor groups =
                        dst.rawQuery("SELECT src,count(*) FROM observation GROUP BY src", null)) {
                    while (groups.moveToNext()) {
                        String source = groups.getString(0);
                        int quota =
                                RfEvidence.BLE.equals(source)
                                        ? 12000
                                        : RfEvidence.WIFI.equals(source)
                                                ? 5000
                                                : RfEvidence.LORA.equals(source)
                                                        ? 3000
                                                        : RfEvidence.NATIVE.equals(source)
                                                                ? 2500
                                                                : 1500;
                        long surplus = groups.getLong(1) - quota;
                        if (surplus > 0) excess.put(source, surplus);
                    }
                }
                for (Map.Entry<String, Long> group : excess.entrySet()) {
                    dst.execSQL(EVICT_SQL, new Object[] {group.getKey(), group.getValue()});
                    capacityEvictions += group.getValue();
                    lostBySource.merge(group.getKey(), group.getValue(), Long::sum);
                }
                if (labels.size() > 4096) labels.clear();
                prunedAt = now;
            }
            dst.setTransactionSuccessful();
        } finally {
            dst.endTransaction();
        }
        cursor = nextCursor;
        backlog = Math.max(0, high - cursor);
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
