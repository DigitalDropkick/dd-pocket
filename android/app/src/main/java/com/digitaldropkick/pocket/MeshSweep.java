package com.digitaldropkick.pocket;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.json.*;

import java.util.*;

/** Current USB deliveries, explicitly separate from the historical measurement-time browser. */
final class MeshSweep {
    static final long GRAPH_MS = 300_000, HEARTBEAT_MS = 30_000;
    final String source;
    final JSONObject session;
    final List<JSONObject> plot = new ArrayList<>();
    final int retained;
    final long packets, now;
    JSONObject latestRf, latestDelivery;
    private final Map<String, Integer> classes = new TreeMap<>();

    MeshSweep(String source, JSONObject session, List<JSONObject> rows, long packets, long now) {
        this.source = source;
        this.session = session;
        this.now = now;
        retained = rows.size();
        this.packets = packets;
        for (JSONObject e : rows) {
            if (!session.optString("id").equals(e.optString("session"))) continue;
            classes.merge(e.optString("class", "unverified"), 1, Integer::sum);
            if (latestDelivery == null
                    || e.optLong("received") > latestDelivery.optLong("received"))
                latestDelivery = e;
            if (!receivedRf(e)) continue;
            if (latestRf == null || e.optLong("at") > latestRf.optLong("at")) latestRf = e;
            if (RfEvidence.recent(e.optLong("at"), now, GRAPH_MS)) plot.add(e);
        }
        plot.sort(Comparator.comparingLong(e -> e.optLong("at")));
    }

    static boolean receivedRf(JSONObject row) {
        return "fresh".equals(row.optString("class"))
                && !row.optBoolean("via_mqtt")
                && row.optInt("transport") >= 1
                && row.optInt("transport") <= 4
                && row.optLong("rx_time") > 0;
    }

    static boolean cameraEligible(JSONObject row) {
        long delay = row.optLong("received") - row.optLong("rx_time");
        return receivedRf(row)
                && row.has("rssi")
                && RfEvidence.signal(row.optDouble("rssi"))
                && "listening".equals(row.optString("arrival_phase"))
                && delay >= 0
                && delay <= 2500;
    }

    static MeshSweep read(RfLedger ledger, long now) throws JSONException {
        SQLiteDatabase db = ledger.getReadableDatabase();
        JSONObject nativeRun = null;
        try (Cursor c =
                db.rawQuery(
                        "SELECT body FROM receiver_run WHERE ended IS NULL ORDER BY started DESC"
                                + " LIMIT 1",
                        null)) {
            if (c.moveToFirst()) nativeRun = new JSONObject(c.getString(0));
        }
        if (nativeRun != null
                && nativeRun.optBoolean("radio", true)
                && RfEvidence.recent(RfEvidence.ms(nativeRun, "heartbeat"), now, HEARTBEAT_MS))
            return nativeSweep(db, nativeRun, now);
        MeshSweep temporary = MeshPulse.temporarySweep(now);
        if (temporary != null) return temporary;
        try (Cursor c = db.rawQuery("SELECT row FROM receipt WHERE name='lora-feed'", null)) {
            if (c.moveToFirst()) {
                JSONObject doc = new JSONObject(c.getString(0));
                JSONObject s = doc.optJSONObject("session");
                if (s != null
                        && s.isNull("ended")
                        && s.optBoolean("radio", true)
                        && (nativeRun == null
                                || RfEvidence.ms(s, "heartbeat")
                                        > RfEvidence.ms(nativeRun, "heartbeat"))) {
                    JSONArray packets = doc.optJSONArray("packets");
                    if (doc.has("usb_health")) s.put("usb_health", doc.optJSONObject("usb_health"));
                    List<JSONObject> rows = new ArrayList<>();
                    for (int i = 0; packets != null && i < Math.min(96, packets.length()); i++)
                        rows.add(RfEvidence.packet(packets.getJSONObject(i), s.getString("id")));
                    return new MeshSweep(
                            "Linked Termux receipt", s, rows, s.optLong("packets"), now);
                }
            }
        }
        return nativeRun == null || !nativeRun.optBoolean("radio", true)
                ? null
                : nativeSweep(db, nativeRun, now);
    }

    private static MeshSweep nativeSweep(SQLiteDatabase db, JSONObject s, long now)
            throws JSONException {
        String sid = s.getString("id");
        List<JSONObject> rows = new ArrayList<>();
        long packetCount = 0;
        // An uncorrelated count and the limited tail share a single read snapshot and session
        // index.
        String sql =
                "SELECT seq,row,(SELECT count(*) FROM session_event WHERE sid=?1 AND kind='packet')"
                    + " FROM session_event WHERE sid=?1 AND kind='packet' ORDER BY seq DESC LIMIT "
                        + MeshPulse.CAPACITY;
        try (Cursor c = db.rawQuery(sql, new String[] {sid})) {
            while (c.moveToNext()) {
                packetCount = c.getLong(2);
                rows.add(
                        RfEvidence.packet(
                                new JSONObject(c.getString(1)).put("seq", c.getLong(0)), sid));
            }
        }
        return new MeshSweep("Native USB", s, rows, packetCount, now);
    }

    String status() {
        String health =
                RfEvidence.recent(RfEvidence.ms(session, "heartbeat"), now, HEARTBEAT_MS)
                        ? session.optString("state", "awaiting status")
                        : "heartbeat stale";
        return source + " · " + health + " · " + packets + " packet deliveries";
    }

    String lastReading() {
        if (latestRf == null) return "Waiting for a measured incoming RF packet";
        long age = now - latestRf.optLong("at");
        String when = age < 0 ? "radio clock ahead" : (age / 1000) + " s ago";
        String strength =
                latestRf.has("rssi") ? latestRf.optInt("rssi") + " dBm" : "RSSI unavailable";
        String snr = latestRf.has("snr") ? " · " + latestRf.optDouble("snr") + " dB SNR" : "";
        return strength
                + snr
                + " · "
                + when
                + (age > RfEvidence.freshFor(RfEvidence.LORA) ? " · stale" : "")
                + "\nOrigin "
                + latestRf.optString("addr")
                + " · "
                + MeshHistory.path(latestRf);
    }

    String receiverSummary() {
        JSONObject health = session.optJSONObject("usb_health");
        JSONObject counts = health == null ? null : health.optJSONObject("counts");
        JSONObject last = health == null ? null : health.optJSONObject("last");
        String gps = session.optInt("gps") == 1 ? "GPS enabled" : "GPS off";
        if (session.optInt("gps") == 1 && last != null && RfEvidence.ms(last, "gps") > 0) {
            long age = now - RfEvidence.ms(last, "gps");
            if (age >= 0) gps += " · last fix " + age / 1000 + " s ago";
        }
        return session.optString("antenna", "Antenna unrecorded")
                + " · "
                + gps
                + (counts != null && counts.has("frames")
                        ? " · " + counts.optLong("frames") + " decoded frames"
                        : "");
    }

    String deliverySummary() {
        StringJoiner types = new StringJoiner(" · ");
        for (Map.Entry<String, Integer> e : classes.entrySet())
            types.add(e.getValue() + " " + e.getKey());
        return retained == 0
                ? "No packet deliveries yet"
                : "Latest " + retained + " deliveries · " + types;
    }
}
