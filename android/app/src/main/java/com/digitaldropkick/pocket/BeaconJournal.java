package com.digitaldropkick.pocket;

import android.database.sqlite.SQLiteDatabase;

import org.json.*;

import java.io.*;
import java.nio.charset.StandardCharsets;

/**
 * Reads only the byte prefix the Termux writer has committed. Cursor and measurements commit
 * together.
 */
final class BeaconJournal {
    static final String SCHEMA = "dd-pocket-beacon-stream-v1";
    private static final int BATCH = 512;

    static synchronized void ingest(RfFeed feed, JSONObject index, boolean latest)
            throws Exception {
        String sid = index.getString("session");
        if (!SCHEMA.equals(index.optString("schema")) || !sid.matches("[a-f0-9]{32}"))
            throw new IOException("Invalid beacon stream index");
        long end = index.getLong("committed_bytes"), count = index.getLong("seq");
        if (end < 0 || count < 0) throw new IOException("Invalid beacon journal bounds");
        RfLedger db = feed.db;
        String key = "beacon-offset/" + sid;
        JSONArray cursors = db.queryJson("SELECT row FROM receipt WHERE name=?", key);
        JSONObject cursor = cursors.optJSONObject(0);
        long offset = cursor == null ? 0 : cursor.getLong("bytes"),
                seq = cursor == null ? 0 : cursor.getLong("seq");
        if (offset > end || seq > count || (offset == end && seq != count))
            throw new IOException("Beacon journal regressed");
        String survey = index.optString("survey");
        if (offset < end && !survey.matches("[0-9]{8}-[0-9]{6}-[A-Za-z0-9]+"))
            throw new IOException("Invalid beacon survey");
        if (offset < end) {
            String file = "beacons-" + sid + ".jsonl";
            try (InputStream raw = feed.open(file);
                    BufferedInputStream in = new BufferedInputStream(raw)) {
                long skip = offset;
                while (skip > 0) {
                    long n = in.skip(skip);
                    if (n == 0) {
                        if (in.read() == -1) throw new EOFException();
                        n = 1;
                    }
                    skip -= n;
                }
                SQLiteDatabase sql = db.getWritableDatabase();
                sql.beginTransactionNonExclusive();
                try {
                    for (int n = 0; n < BATCH && offset < end; n++) {
                        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                        int b;
                        do {
                            if (offset >= end || bytes.size() > 8192 || (b = in.read()) == -1)
                                throw new IOException("Incomplete beacon entry");
                            offset++;
                            if (b != '\n') bytes.write(b);
                        } while (b != '\n');
                        JSONObject frame =
                                new JSONObject(bytes.toString(StandardCharsets.UTF_8.name()));
                        db.add(event(frame, sid, survey, ++seq));
                    }
                    if (seq > count || (offset == end && seq != count))
                        throw new IOException("Beacon count mismatch");
                    db.receipt(key, new JSONObject().put("bytes", offset).put("seq", seq));
                    sql.setTransactionSuccessful();
                } finally {
                    sql.endTransaction();
                }
            }
        }
        if (latest) {
            JSONObject health =
                    new JSONObject(index.toString())
                            .put("native", true)
                            .put("at", index.optLong("heartbeat"))
                            .put("ingested", seq)
                            .put("backlog", count - seq);
            JSONObject previous =
                    db.queryJson("SELECT row FROM receipt WHERE name='beacon-stream'")
                            .optJSONObject(0);
            if (previous == null || !previous.toString().equals(health.toString())) {
                db.receipt("beacon-stream", health);
                db.receipt(RfEvidence.NATIVE, health);
            }
        }
        if (offset == end
                && !java.util.Arrays.asList("starting", "listening", "restoring")
                        .contains(index.optString("state"))
                && db.queryJson("SELECT row FROM receipt WHERE name=?", "beacon-complete/" + sid)
                                .length()
                        == 0) {
            db.receipt("beacon-complete/"+sid,index);
            SurveyLocation.complete(db,sid,"complete".equals(index.optString("state"))&&seq>0);
        }
    }

    static JSONObject event(JSONObject f, String sid, String survey, long seq) throws Exception {
        int mhz = f.getInt("mhz");
        double rssi = f.optDouble("rssi", Double.NaN);
        if (!sid.equals(f.optString("session"))
                || !survey.equals(f.optString("survey"))
                || f.getLong("seq") != seq
                || (f.has("rssi") && !RfEvidence.signal(RfEvidence.NATIVE, rssi))
                || mhz < 2400
                || mhz > 7125
                || f.getLong("log_offset") < 0)
            throw new IOException("Invalid beacon sequence or measurement");
        String addr = AssetRegistry.address("wifi", f.getString("bssid"));
        JSONObject e =
                RfEvidence.event(
                                RfEvidence.NATIVE,
                                sid + "/" + seq,
                                addr,
                                f.getString("ssid"),
                                f.getLong("at"),
                                "beacon",
                                rssi,
                                1)
                        .put("mhz", mhz)
                        .put("session", sid)
                        .put("survey", survey)
                        .put("raw_ref", survey + "/" + mhz + ".log@" + f.getLong("log_offset"))
                        .put("provenance", "tcpdump beacon / radiotap")
                        .put("address_role", "access point BSSID");
        if (f.optJSONObject("address_allocation") != null) e.put("address_allocation", f.getJSONObject("address_allocation"));
        if (f.has("pcap_offset")) {
            long offset = f.getLong("pcap_offset");
            if (offset < 24 || offset != f.getLong("log_offset")) throw new IOException("Invalid PCAP offset");
            e.put("raw_ref", survey + "/" + mhz + ".beacons.pcap@" + offset);
        }
        if (f.optJSONObject("advertisement") != null) {
            JSONObject ad = f.getJSONObject("advertisement");
            e.put("advertisement", ad).put("ssid_state", ad.optString("ssid_state","unavailable"));
        } else if (!f.optString("ssid").isEmpty()) e.put("ssid_state","named");
        if (f.has("noise_dbm")) {
            int noise = f.getInt("noise_dbm");
            if (noise >= -160 && noise <= 0) e.put("noise_dbm", noise);
        }
        return e;
    }
}
