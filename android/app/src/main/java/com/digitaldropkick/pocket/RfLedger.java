package com.digitaldropkick.pocket;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;

import org.json.*;

import java.util.*;

final class RfLedger extends SQLiteOpenHelper {
    final boolean demo;

    RfLedger(Context c, boolean demo) {
        super(c, demo ? "rf-training-v1.db" : "rf-field-v1.db", null, 2);
        this.demo = demo;
        setWriteAheadLoggingEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL(
                "CREATE TABLE observation(src TEXT NOT NULL,k TEXT NOT NULL,identity TEXT NOT"
                        + " NULL,t INTEGER NOT NULL,row TEXT NOT NULL,PRIMARY KEY(src,k))");
        db.execSQL("CREATE INDEX by_time ON observation(t DESC)");
        db.execSQL("CREATE INDEX by_identity ON observation(identity,t)");
        db.execSQL("CREATE TABLE receipt(name TEXT PRIMARY KEY,row TEXT NOT NULL)");
        db.execSQL(
                "CREATE TABLE snapshot(id TEXT PRIMARY KEY,t INTEGER NOT NULL,row TEXT NOT NULL)");
        createRuns(db);
    }

    private void createRuns(SQLiteDatabase db) {
        db.execSQL(
                "CREATE TABLE field_run(id TEXT PRIMARY KEY,started INTEGER,duration"
                        + " INTEGER,sources TEXT,state TEXT,ended INTEGER,measured INTEGER)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int a, int b) {
        if (a == 1 && b == 2) createRuns(db);
        else throw new IllegalStateException("Unknown schema");
    }

    void startRun(String id, long started, int duration, String sources) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.execSQL("UPDATE field_run SET state='interrupted' WHERE state='collecting'");
            db.execSQL(
                    "INSERT INTO field_run VALUES(?,?,?,?,'collecting',NULL,0)",
                    new Object[] {id, started, duration, sources});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    void endRun(String id, String state, int samples, long ended) {
        getWritableDatabase()
                .execSQL(
                        "UPDATE field_run SET state=?,ended=?,measured=? WHERE id=? AND"
                                + " state='collecting'",
                        new Object[] {state, ended, samples, id});
    }

    boolean add(JSONObject e) throws JSONException {
        ContentValues v = new ContentValues();
        v.put("src", e.getString("src"));
        v.put("k", e.getString("key"));
        v.put("identity", RfEvidence.addressKey(e));
        v.put("t", e.getLong("at"));
        v.put("row", e.toString());
        return getWritableDatabase()
                        .insertWithOnConflict(
                                "observation", null, v, SQLiteDatabase.CONFLICT_IGNORE)
                != -1;
    }

    void receipt(String key, JSONObject obj) {
        ContentValues v = new ContentValues();
        v.put("name", key);
        v.put("row", obj.toString());
        getWritableDatabase()
                .insertWithOnConflict("receipt", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    JSONObject receipts() throws JSONException {
        JSONObject all = new JSONObject();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT name,row FROM receipt", null)) {
            while (c.moveToNext()) all.put(c.getString(0), new JSONObject(c.getString(1)));
        }
        JSONArray sessions = new JSONArray();
        try (Cursor c =
                getReadableDatabase()
                        .rawQuery(
                                "SELECT id,started,duration,sources,state,ended,measured FROM"
                                        + " field_run ORDER BY started DESC LIMIT 32",
                                null)) {
            while (c.moveToNext())
                sessions.put(
                        new JSONObject()
                                .put("id", c.getString(0))
                                .put("started", c.getLong(1))
                                .put("seconds", c.getInt(2))
                                .put("sources", c.getString(3))
                                .put("state", c.getString(4))
                                .put("ended", c.getLong(5))
                                .put("measured", c.getInt(6)));
        }
        return all.put("android_history", new JSONObject().put("runs", sessions));
    }

    List<JSONObject> latest(long since, int max) throws JSONException {
        ArrayList<JSONObject> rows = new ArrayList<>();
        try (Cursor c =
                getReadableDatabase()
                        .rawQuery(
                                "SELECT o.row,(SELECT MIN(t) FROM observation a WHERE"
                                        + " a.identity=o.identity) FROM observation o WHERE o.t>=?"
                                        + " ORDER BY o.t DESC,o.rowid DESC LIMIT ?",
                                new String[] {Long.toString(since), Integer.toString(max)})) {
            while (c.moveToNext())
                rows.add(new JSONObject(c.getString(0)).put("first", c.getLong(1)));
        }
        return rows;
    }

    static JSONObject snapshot(
            List<JSONObject> rows,
            JSONObject health,
            long now,
            boolean demo,
            boolean linked,
            boolean gps,
            boolean clipped)
            throws JSONException {
        JSONObject states = new JSONObject(), hist = new JSONObject(), scopes = new JSONObject();
        JSONArray observations = new JSONArray();
        JSONObject site = health.optJSONObject("site"), lora = health.optJSONObject("lora-feed");
        for (String src : RfEvidence.SOURCES) {
            states.put(src, RfEvidence.state(src, health, rows, now, demo, linked));
            hist.put(src, new JSONArray(Arrays.asList(0, 0, 0, 0)));
        }
        for (JSONObject e : rows) {
            if (!RfEvidence.recent(e.optLong("at"), now, RfEvidence.WINDOW)) continue;
            JSONObject copy = new JSONObject(e.toString());
            copy.remove("fix");
            copy.put("equipment", RfEvidence.provenance(e, site))
                    .put("reference", RfEvidence.baseline(e, site));
            observations.put(copy);
            double r = e.optDouble("rssi");
            if (RfEvidence.localRf(e) && RfEvidence.signal(r)) {
                JSONArray bins = hist.getJSONArray(e.getString("src"));
                int b = r < -100 ? 0 : r < -80 ? 1 : r < -60 ? 2 : 3;
                bins.put(b, bins.getInt(b) + 1);
            }
        }
        for (String key : new String[] {"wifi-feed", "collection", "recovery"})
            if (health.has(key)) {
                JSONObject r = health.getJSONObject(key);
                if (key.equals("wifi-feed")) {
                    JSONObject channels = r.optJSONObject("channels"), clean = new JSONObject();
                    if (channels != null)
                        for (Iterator<String> it = channels.keys(); it.hasNext(); ) {
                            String k = it.next();
                            JSONObject ch = channels.getJSONObject(k);
                            clean.put(
                                    k,
                                    new JSONObject()
                                            .put("status", ch.optString("status"))
                                            .put("beacons", ch.optInt("valid_beacons"))
                                            .put("at", RfEvidence.ms(ch, "time"))
                                            .put("total_ap_rows", ch.optInt("total_rows"))
                                            .put(
                                                    "retained_ap_rows",
                                                    ch.optJSONArray("observations") == null
                                                            ? 0
                                                            : ch.optJSONArray("observations")
                                                                    .length()));
                        }
                    scopes.put("native_channels", clean)
                            .put("survey", r.optString("survey"))
                            .put("site", r.optString("site"));
                } else scopes.put(key, r.optString(key.equals("recovery") ? "outcome" : "status"));
            }
        JSONObject session = lora == null ? null : lora.optJSONObject("session");
        if (session != null)
            scopes.put("lora_session", session.optString("id"))
                    .put("lora_session_packet_receipts", session.optInt("packets"))
                    .put("lora_heartbeat_at", RfEvidence.ms(session, "heartbeat"))
                    .put("lora_state", session.optString("state"));
        scopes.put("lora_feed_max_packets", 96)
                .put("native_feed_max_rows_per_channel", 128)
                .put("journal_window_max_rows", 1000);
        JSONObject ref = site == null ? null : site.optJSONObject("comparison");
        JSONObject snap =
                new JSONObject()
                        .put("schema", "dd-pocket-snapshot-v1")
                        .put("id", UUID.randomUUID().toString())
                        .put("at", now)
                        .put("window_ms", RfEvidence.WINDOW)
                        .put("simulated", demo)
                        .put("sources", states)
                        .put("observations", observations)
                        .put("signal_bins", hist)
                        .put("signal_bin_edges_dbm", new JSONArray(Arrays.asList(-100, -80, -60)))
                        .put("coverage", scopes)
                        .put("reference", ref == null ? "" : ref.optString("name"))
                        .put("clipped", clipped);
        JSONArray fixes = lora == null ? null : lora.optJSONArray("fixes");
        JSONObject f = fixes == null ? null : fixes.optJSONObject(0);
        if (gps
                && RfEvidence.validFix(f)
                && RfEvidence.recent(RfEvidence.ms(f, "time"), now, 15000))
            snap.put("receiver_fix", f);
        snap.put("first_seen_ids", new JSONArray(firstSeen(snap)));
        return snap;
    }

    void save(JSONObject snap) throws JSONException {
        ContentValues v = new ContentValues();
        v.put("id", snap.getString("id"));
        v.put("t", snap.getLong("at"));
        v.put("row", snap.toString());
        getWritableDatabase().insertOrThrow("snapshot", null, v);
    }

    List<JSONObject> snapshots(int max) throws JSONException {
        List<JSONObject> out = new ArrayList<>();
        try (Cursor c =
                getReadableDatabase()
                        .rawQuery(
                                "SELECT row FROM snapshot ORDER BY t DESC LIMIT ?",
                                new String[] {Integer.toString(max)})) {
            while (c.moveToNext()) out.add(new JSONObject(c.getString(0)));
        }
        return out;
    }

    static Set<String> firstSeen(JSONObject snap) {
        Set<String> keys = new TreeSet<>();
        JSONArray rows = snap.optJSONArray("observations");
        for (int i = 0; rows != null && i < rows.length(); i++) {
            JSONObject e = rows.optJSONObject(i);
            if (e != null
                    && RfEvidence.localRf(e)
                    && RfEvidence.recent(e.optLong("first"), snap.optLong("at"), RfEvidence.WINDOW))
                keys.add(RfEvidence.addressKey(e));
        }
        return keys;
    }

    static Set<String> members(JSONObject s) {
        Set<String> result = new TreeSet<>();
        JSONArray rows = s.optJSONArray("observations");
        for (int i = 0; rows != null && i < rows.length(); i++) {
            JSONObject e = rows.optJSONObject(i);
            if (e != null && RfEvidence.localRf(e)) result.add(RfEvidence.addressKey(e));
        }
        return result;
    }
}
