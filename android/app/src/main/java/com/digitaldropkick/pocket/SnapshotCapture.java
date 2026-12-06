package com.digitaldropkick.pocket;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Freeze one consistent source window and its complete measured membership. Only detail is sampled.
 */
final class SnapshotCapture {
    private static final int ROW_LIMIT = 1000, DETAIL_BYTES = 480 * 1024;
    private static final String MEASURED = ObservationWindow.MEASURED;

    static void save(
            RfLedger source,
            RfLedger destination,
            JSONObject health,
            long until,
            boolean linked,
            boolean gps,
            long evictions)
            throws JSONException {
        prepare(source, health, until, linked, gps, evictions, source == destination)
                .persist(destination);
    }

    /** The operator's held window lives only in memory until explicitly saved. */
    static final class Frozen {
        final JSONObject snapshot;
        final List<String> identities;
        final BitSet firstSeen;

        Frozen(JSONObject snapshot, List<String> identities, BitSet firstSeen) {
            this.snapshot = snapshot;
            this.identities = identities;
            this.firstSeen = firstSeen;
        }

        void persist(RfLedger destination) throws JSONException {
            SQLiteDatabase db = destination.getWritableDatabase();
            String id = snapshot.getString("id");
            db.beginTransactionNonExclusive();
            try {
                try (Cursor prior = db.rawQuery("SELECT 1 FROM snapshot WHERE id=?", new String[] {id})) {
                    if (prior.moveToFirst()) {
                        db.setTransactionSuccessful();
                        return;
                    }
                }
                destination.save(snapshot);
                try (android.database.sqlite.SQLiteStatement insert =
                        db.compileStatement("INSERT INTO snapshot_member VALUES(?,?,?)")) {
                    insert.bindString(1, id);
                    for (int i = 0; i < identities.size(); i++) {
                        insert.bindString(2, identities.get(i));
                        insert.bindLong(3, firstSeen.get(i) ? 1 : 0);
                        insert.executeInsert();
                    }
                }
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        }
    }

    static Frozen prepare(RfLedger source, JSONObject health, long until, boolean linked,
            boolean gps, long evictions, boolean recorded) throws JSONException {
        SQLiteDatabase src = source.getWritableDatabase();
        String[] time = {Long.toString(until - RfEvidence.WINDOW), Long.toString(until)};
        src.beginTransactionNonExclusive();
        try {
            List<JSONObject> preview = new ArrayList<>();
            int bytes = 0;
            // Select the most recent row of each receiver first. Rank compact IDs before reading
            // JSON.
            String query =
                    "WITH ranked AS (SELECT rowid rid,t,row_number() OVER(PARTITION BY src"
                            + " ORDER BY t DESC,rowid DESC) depth FROM observation WHERE t BETWEEN ? AND ?),"
                            + " picked AS (SELECT rid,depth FROM ranked ORDER BY depth,t DESC,rid DESC LIMIT "
                            + ROW_LIMIT
                            + ") SELECT o.row,(SELECT min(t) FROM observation a WHERE a.identity=o.identity),"
                            + "coalesce(n.label,'') FROM picked JOIN observation o ON o.rowid=picked.rid"
                            + " LEFT JOIN identity_note n ON n.identity=o.identity ORDER BY"
                            + " picked.depth,o.t DESC,o.rowid DESC";
            try (Cursor c = src.rawQuery(query, time)) {
                while (c.moveToNext()) {
                    JSONObject row = new JSONObject(c.getString(0));
                    row.remove("metadata");
                    row.remove("fix");
                    row.put("first", c.getLong(1)).put("label", c.getString(2));
                    int cost = row.toString().getBytes(StandardCharsets.UTF_8).length;
                    if (cost > DETAIL_BYTES - bytes) continue;
                    bytes += cost;
                    preview.add(row);
                }
            }
            JSONObject totals = ObservationWindow.totals(src, until - RfEvidence.WINDOW, until, "");
            JSONObject snap =
                    RfLedger.snapshot(
                            preview,
                            health,
                            until,
                            source.demo,
                            linked,
                            gps,
                            preview.size() < totals.getLong("rows"));
            snap.put("schema", "dd-pocket-snapshot-v2")
                    .put("window_totals", totals)
                    .put(
                            "snapshot_scope",
                            recorded ? "recorded_journal" : "retained_live_window");
            JSONObject coverage = snap.getJSONObject("coverage");
            coverage.remove("journal_window_max_rows");
            coverage.put("detail_max_rows", ROW_LIMIT)
                    .put("detail_payload_budget_bytes", DETAIL_BYTES)
                    .put("full_window_aggregates", true);
            if (!recorded) snap.put("volatile_capacity_evictions", evictions);
            JSONObject bins = snap.getJSONObject("signal_bins");
            try (Cursor c =
                    src.rawQuery(
                            "SELECT src,CASE WHEN signal < -100 THEN 0"
                                    + " WHEN signal < -80 THEN 1 WHEN signal < -60 THEN 2 ELSE 3 END bucket,count(*)"
                                    + " FROM observation WHERE t BETWEEN ? AND ? AND category IN "
                                    + MEASURED
                                    + " AND signal IS NOT NULL GROUP BY src,bucket",
                            time)) {
                for (String name : RfEvidence.SOURCES)
                    bins.put(name, new JSONArray(Arrays.asList(0, 0, 0, 0)));
                while (c.moveToNext())
                    bins.getJSONArray(c.getString(0)).put(c.getInt(1), c.getLong(2));
            }
            String members =
                    "SELECT w.identity,NOT EXISTS(SELECT 1 FROM observation p"
                            + " WHERE p.identity=w.identity AND p.t<?1 AND p.category IN "
                            + MEASURED
                            + ") FROM observation w WHERE w.t BETWEEN ?1 AND ?2 AND w.category IN "
                            + MEASURED
                            + " GROUP BY w.identity ORDER BY w.identity";
            List<String> identities = new ArrayList<>();
            BitSet firstSeen = new BitSet();
            JSONArray examples = new JSONArray();
            try (Cursor c = src.rawQuery(members, time)) {
                while (c.moveToNext()) {
                    String identity = c.getString(0);
                    if (c.getInt(1) == 1) {
                        firstSeen.set(identities.size());
                        if (examples.length() < 5) examples.put(identity);
                    }
                    identities.add(identity);
                }
            }
            snap.remove("first_seen_ids");
            snap.put("first_seen_examples", examples)
                    .put("first_seen_count", firstSeen.cardinality())
                    .put("measured_identity_count", identities.size());
            src.setTransactionSuccessful();
            return new Frozen(snap, identities, firstSeen);
        } finally {
            src.endTransaction();
        }
    }

    static boolean complete(JSONObject snap) {
        return "dd-pocket-snapshot-v2".equals(snap.optString("schema"));
    }

    static Set<String> members(RfLedger ledger, JSONObject snap) {
        if (!complete(snap)) return RfLedger.members(snap);
        Set<String> ids = new TreeSet<>();
        try (Cursor c = memberRows(ledger, snap)) {
            while (c.moveToNext()) ids.add(c.getString(0));
        }
        return ids;
    }

    private static Cursor memberRows(RfLedger ledger, JSONObject snap) {
        return ledger.getReadableDatabase()
                .rawQuery(
                        "SELECT identity,first_in_window FROM snapshot_member"
                                + " WHERE snapshot_id=? ORDER BY identity",
                        new String[] {snap.optString("id")});
    }

    static void export(RfLedger ledger, JSONObject snap, OutputStream output)
            throws IOException, JSONException {
        Writer out = new BufferedWriter(new OutputStreamWriter(output, StandardCharsets.UTF_8));
        String body = snap.toString();
        if (!complete(snap)) out.write(body);
        else {
            out.write(body, 0, body.length() - 1);
            out.write(",\"measured_identities\":[");
            try (Cursor c = memberRows(ledger, snap)) {
                while (c.moveToNext()) {
                    if (!c.isFirst()) out.write(",");
                    out.write(
                            new JSONObject()
                                    .put("identity", c.getString(0))
                                    .put("first_in_window", c.getInt(1) == 1)
                                    .toString());
                }
            }
            out.write("]}");
        }
        out.flush();
    }
}
