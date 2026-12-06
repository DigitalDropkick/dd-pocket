package com.digitaldropkick.pocket;

import android.database.sqlite.SQLiteDatabase;

import org.json.*;

import java.io.*;
import java.nio.charset.StandardCharsets;

/**
 * Backfills the complete, finalized Termux packet journal when the rolling status page was missed.
 */
final class MeshArchive {
    private static final int BATCH = 256, MAX_LINE = 65536;
    private static final String PREFIX = "mesh-archive/";

    static synchronized boolean resume(RfFeed feed, String sid) throws Exception {
        if (!sid.matches("[0-9a-f]{32}")) throw new IOException("Invalid stored mesh session");
        String key = PREFIX + sid;
        RfLedger db = feed.db;
        JSONObject cursor =
                db.queryJson("SELECT row FROM receipt WHERE name=?", key).optJSONObject(0);
        if (cursor != null && cursor.optBoolean("complete")) return true;
        String receiver = cursor == null ? "" : cursor.optString("receiver_node");
        long offset = cursor == null ? 0 : cursor.getLong("offset");
        long packets = cursor == null ? 0 : cursor.getLong("packets");
        long expected = cursor == null ? -1 : cursor.getLong("expected_packets");
        long previous = cursor == null ? 0 : cursor.getLong("seq");
        boolean gps = cursor != null && cursor.optBoolean("gps");
        String filename = "lora-" + sid + ".jsonl";
        try (InputStream raw = feed.open(filename);
                BufferedInputStream in = new BufferedInputStream(raw)) {
            long skip = offset;
            while (skip > 0) {
                long n = in.skip(skip);
                if (n == 0) {
                    if (in.read() < 0) throw new EOFException("Retained mesh journal shortened");
                    n = 1;
                }
                skip -= n;
            }
            SQLiteDatabase sql = db.getWritableDatabase();
            sql.beginTransactionNonExclusive();
            try {
                boolean end = false;
                for (int i = 0; i < BATCH; i++) {
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    int b;
                    while ((b = in.read()) != -1 && b != '\n') {
                        if (bytes.size() >= MAX_LINE)
                            throw new IOException("Mesh journal entry too large");
                        bytes.write(b);
                    }
                    if (b == -1) {
                        if (bytes.size() > 0 || expected < 0 || packets != expected)
                            throw new IOException("Mesh journal incomplete");
                        end = true;
                        break;
                    }
                    JSONObject row = new JSONObject(bytes.toString(StandardCharsets.UTF_8.name()));
                    if (offset == 0) {
                        JSONObject summary = row.getJSONObject("session");
                        if (!"dd-pocket-lora-session-v1".equals(row.optString("schema"))
                                || !sid.equals(summary.optString("id"))
                                || RfEvidence.ms(summary, "ended") == 0)
                            throw new IOException("Mesh journal still active or invalid");
                        receiver = summary.optString("node");
                        gps = summary.optInt("gps") == 1;
                        expected = summary.getLong("packets");
                    } else {
                        long seq = row.getLong("seq");
                        if (seq <= previous) throw new IOException("Mesh sequence regressed");
                        previous = seq;
                        if ("packet".equals(row.optString("kind"))) {
                            if (!gps) row.remove("observer_gps");
                            JSONObject event = RfEvidence.packet(row, sid);
                            if (!receiver.isEmpty()) event.put("receiver_node", receiver);
                            event.put("recorded_class", event.getString("class"))
                                    .put("class", "historical_import")
                                    .put("provenance", "Finalized Termux mesh packet journal")
                                    .put("raw_ref", filename + "@" + offset);
                            db.add(event); // Same key as a previously ingested status-page event.
                            packets++;
                        }
                    }
                    offset += bytes.size() + 1;
                }
                db.receipt(
                        key,
                        new JSONObject()
                                .put("receiver_node", receiver)
                                .put("offset", offset)
                                .put("seq", previous)
                                .put("packets", packets)
                                .put("expected_packets", expected)
                                .put("gps", gps)
                                .put("complete", end));
                sql.setTransactionSuccessful();
                return end;
            } finally {
                sql.endTransaction();
            }
        }
    }
}
