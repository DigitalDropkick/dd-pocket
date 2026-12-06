package com.digitaldropkick.pocket;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.json.*;

import java.util.*;

/** Pages come from the full per-packet journal. Plot sampling has an independent explicit limit. */
final class MeshHistory {
    static final int PAGE = 24, PLOT = 400;
    final List<JSONObject> page = new ArrayList<>(),
            points = new ArrayList<>(),
            fixes = new ArrayList<>();
    final Map<String, Integer> classes = new TreeMap<>(), links = new LinkedHashMap<>();
    final Map<String, String> names = new TreeMap<>();
    final Set<String> cachedNodes = new TreeSet<>();
    final Map<String, Set<String>> neighbors = new LinkedHashMap<>();
    final Set<String> nodes = new TreeSet<>();
    int total, geoTotal, signalTotal, fresh;
    // A reproducible reservoir samples eligible measurements regardless of unrelated packet volume.
    private final Random signalSampler = new Random(41), fixSampler = new Random(43);

    static void sample(List<JSONObject> rows, JSONObject row, int eligible, Random random) {
        if (rows.size() < PLOT) rows.add(row);
        else {
            int slot = random.nextInt(eligible);
            if (slot < PLOT) rows.set(slot, row);
        }
    }

    static JSONObject marker(JSONObject row) throws JSONException {
        JSONObject fix = row.optJSONObject("fix");
        if (!"fresh".equals(kind(row)) || !RfEvidence.validFix(fix)) return null;
        JSONObject marker =
                new JSONObject(fix.toString())
                        .put("rf_reception", true)
                        .put("coordinate_role", "receiver")
                        .put("observed_at", row.getLong("at"))
                        .put("session", row.optString("session"))
                        .put("origin", row.optString("addr"))
                        .put("measurement_scope", "receiving radio link")
                        .put("path", row.optString("path", "unknown"));
        for (String key :
                new String[] {"snr", "packet_id", "receiver_node", "relay_node", "gps_reason"})
            if (!row.isNull(key)) marker.put(key, row.get(key));
        if (!row.isNull("rssi")) marker.put("signal", row.get("rssi"));
        return marker;
    }

    String lastReceiver = "", status = "";

    static String path(JSONObject r) {
        String p = r.optString("path", "unknown");
        return p.equals("no_hop_decrement")
                ? "Apparently direct"
                : p.equals("relayed") ? "Relayed" : "Unknown path";
    }

    static String kind(JSONObject r) {
        return r.optString("recorded_class", r.optString("class", "unverified"));
    }

    static String description(JSONObject r) {
        return kind(r)
                + " · "
                + path(r)
                + " · "
                + (r.has("rssi") ? r.optInt("rssi") + " dBm at receiver" : "RSSI unavailable")
                + (r.has("snr") ? " · " + r.optDouble("snr") + " dB SNR" : "");
    }

    static List<JSONObject> route(RfLedger store, long from, long until, String sid, String node)
            throws JSONException {
        List<JSONObject> fixes = new ArrayList<>();
        List<String> args = new ArrayList<>(Arrays.asList("" + from, "" + until));
        String filter = "";
        if (!sid.isEmpty()) {
            filter = " AND sid=?";
            args.add(sid);
        } else if (!node.isEmpty()) {
            filter =
                    " AND sid IN (SELECT sid FROM observation WHERE src='LoRa' AND radio_addr=? AND"
                        + " t BETWEEN ? AND ?)";
            Collections.addAll(args, node, "" + from, "" + until);
        }
        // Determine real continuity before thinning points for display.
        String query =
                "WITH raw AS (SELECT row,seq,t,sid,lag(t) OVER(PARTITION BY sid ORDER BY t,seq)"
                    + " prev FROM session_event WHERE kind='fix' AND t BETWEEN ? AND ?"
                        + filter
                        + "), timed AS (SELECT row,sid,row_number() OVER(ORDER BY t,seq)-1"
                        + " n,count(*) OVER() total, sum(CASE WHEN prev IS NULL OR t-prev>20000"
                        + " THEN 1 ELSE 0 END) OVER(PARTITION BY sid ORDER BY t,seq ROWS UNBOUNDED"
                        + " PRECEDING) segment FROM raw) SELECT row,sid,segment FROM timed WHERE"
                        + " n=total-1 OR n % max(1,(total+398)/399)=0 ORDER BY n DESC";
        try (Cursor c = store.getReadableDatabase().rawQuery(query, args.toArray(new String[0]))) {
            while (c.moveToNext()) {
                JSONObject f = new JSONObject(c.getString(0));
                if (RfEvidence.validFix(f))
                    fixes.add(f.put("session", c.getString(1)).put("route_segment", c.getInt(2)));
            }
        }
        return fixes;
    }

    String name(String id) {
        return names.containsKey(id) ? names.get(id) + " · " + id : id;
    }

    static MeshHistory read(
            RfLedger ledger,
            long from,
            long until,
            String sid,
            String node,
            int skip,
            EnvironmentState state)
            throws JSONException {
        MeshHistory m = new MeshHistory();
        SQLiteDatabase db = ledger.getReadableDatabase();
        Map<String, String> receiver = new HashMap<>();
        try (Cursor c = db.rawQuery("SELECT id,body FROM receiver_run", null)) {
            while (c.moveToNext())
                receiver.put(c.getString(0), new JSONObject(c.getString(1)).optString("node"));
        }
        try (Cursor c =
                db.rawQuery(
                        "SELECT node,long_name,short_name FROM mesh_node ORDER BY updated", null)) {
            while (c.moveToNext()) {
                String addr = c.getString(0).toUpperCase(Locale.ROOT), label = c.getString(1);
                if (label == null || label.isEmpty()) label = c.getString(2);
                m.nodes.add(addr);
                m.cachedNodes.add(addr);
                if (label != null && !label.isEmpty()) m.names.put(addr, label + " (radio cache)");
            }
        }
        try (Cursor c =
                db.rawQuery(
                        "SELECT i.addr,a.name FROM asset_identity i JOIN asset a ON a.id=i.asset_id"
                                + " WHERE i.protocol='lora' AND i.confidence='verified'",
                        null)) {
            while (c.moveToNext())
                m.names.put(
                        c.getString(0).toUpperCase(Locale.ROOT), c.getString(1) + " (verified)");
        }
        String clause =
                " FROM observation WHERE src='LoRa' AND t BETWEEN ? AND ?"
                        + (sid.isEmpty() ? "" : " AND sid=?")
                        + (node.isEmpty() ? "" : " AND radio_addr=?");
        List<String> filters = new ArrayList<>(Arrays.asList("" + from, "" + until));
        if (!sid.isEmpty()) filters.add(sid);
        if (!node.isEmpty()) filters.add(node);
        String[] args = filters.toArray(new String[0]);
        List<JSONObject> temporary = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (state != null && sid.isEmpty()) {
            for (JSONObject r : state.temporaryMesh)
                if (r.optBoolean("temporary_usb")
                        && "fresh".equals(r.optString("class"))
                        && r.optLong("at") >= from
                        && r.optLong("at") <= until
                        && (node.isEmpty() || r.optString("addr").equalsIgnoreCase(node))
                        && seen.add(r.optString("key"))) temporary.add(r);
        }
        temporary.sort((a, b) -> Long.compare(b.optLong("at"), a.optLong("at")));
        int index = 0, nextTemporary = 0;
        // Read one stable SQLite view, including any packet that arrived while another page was
        // open.
        try (Cursor c =
                db.rawQuery(
                        "SELECT row,count(*) OVER()" + clause + " ORDER BY t DESC,rowid DESC",
                        args)) {
            while (c.moveToNext()) {
                m.total = c.getInt(1);
                JSONObject row = new JSONObject(c.getString(0));
                String origin = row.optString("addr").toUpperCase(Locale.ROOT);
                String rx =
                        row.optString(
                                        "receiver_node",
                                        receiver.getOrDefault(row.optString("session"), ""))
                                .toUpperCase(Locale.ROOT);
                if (!rx.isEmpty()) row.put("receiver_node", rx);
                if (m.lastReceiver.isEmpty()) m.lastReceiver = rx;
                String kind = kind(row);
                m.nodes.add(origin);
                m.classes.merge(kind + " · " + path(row), 1, Integer::sum);
                while (nextTemporary < temporary.size()
                        && temporary.get(nextTemporary).optLong("at") >= row.optLong("at")) {
                    if (index >= skip && index < skip + PAGE)
                        m.page.add(temporary.get(nextTemporary));
                    index++;
                    nextTemporary++;
                }
                if (index >= skip && index < skip + PAGE) m.page.add(row);
                if ("fresh".equals(kind)) {
                    if ("fresh".equals(row.optString("class"))
                            && RfEvidence.recent(
                                    row.optLong("at"), until, RfEvidence.freshFor(RfEvidence.LORA)))
                        m.fresh++;
                    if ("no_hop_decrement".equals(row.optString("path"))
                            && !rx.isEmpty()
                            && !rx.equals(origin)) {
                        m.links.merge(origin + " → " + rx, 1, Integer::sum);
                        m.neighbors.computeIfAbsent(rx, k -> new TreeSet<>()).add(origin);
                    }
                    JSONObject fix = marker(row);
                    if (fix != null) sample(m.fixes, fix, ++m.geoTotal, m.fixSampler);
                    if (row.has("rssi") || row.has("snr"))
                        sample(m.points, row, ++m.signalTotal, m.signalSampler);
                }
                index++;
            }
        }
        try (Cursor c =
                db.rawQuery("SELECT DISTINCT radio_addr FROM observation WHERE src='LoRa'", null)) {
            while (c.moveToNext()) m.nodes.add(c.getString(0));
        }
        if (state != null) {
            JSONObject h = state.health.optJSONObject(RfEvidence.LORA);
            if (h != null) m.status = h.optString("state") + " · " + h.optString("detail");
        }
        while (nextTemporary < temporary.size()) {
            if (index >= skip && index < skip + PAGE) m.page.add(temporary.get(nextTemporary));
            index++;
            nextTemporary++;
        }
        for (JSONObject r : temporary) {
            m.total++;
            m.classes.merge(kind(r) + " · " + path(r), 1, Integer::sum);
            m.nodes.add(r.optString("addr").toUpperCase(Locale.ROOT));
            if (RfEvidence.recent(r.optLong("at"), until, RfEvidence.freshFor(RfEvidence.LORA)))
                m.fresh++;
            if (r.has("rssi") || r.has("snr"))
                sample(m.points, r, ++m.signalTotal, m.signalSampler);
            JSONObject fix = marker(r);
            if (fix != null) sample(m.fixes, fix, ++m.geoTotal, m.fixSampler);
        }
        m.fixes.sort((a, b) -> Long.compare(RfEvidence.ms(b, "time"), RfEvidence.ms(a, "time")));
        m.points.sort((a, b) -> Long.compare(b.optLong("at"), a.optLong("at")));
        return m;
    }
}
