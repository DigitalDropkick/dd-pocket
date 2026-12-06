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
    int total, geoTotal, fresh;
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

    static List<JSONObject> route(RfLedger store,long from,long until,String sid,String node)throws JSONException{
        List<JSONObject> fixes=new ArrayList<>();
        String sessionFilter=!sid.isEmpty()?" AND sid=?":node.isEmpty()?"":" AND sid IN (SELECT sid FROM observation WHERE src='LoRa' AND radio_addr=? AND t BETWEEN ? AND ?)";
        List<String> args=new ArrayList<>(Arrays.asList(""+from,""+until));
        if(!sid.isEmpty())args.add(sid);else if(!node.isEmpty())Collections.addAll(args,node,""+from,""+until);
        String query="WITH timed AS (SELECT row,row_number() OVER(ORDER BY t,seq)-1 AS n,count(*) OVER() AS total FROM session_event WHERE kind='fix' AND t BETWEEN ? AND ?"+sessionFilter+") SELECT row FROM timed WHERE n=total-1 OR n % max(1,(total+398)/399)=0 ORDER BY n";
        try(Cursor c=store.getReadableDatabase().rawQuery(query,args.toArray(new String[0]))){while(c.moveToNext()){JSONObject f=new JSONObject(c.getString(0));if(RfEvidence.validFix(f))fixes.add(f);}}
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
        List<String> a = new ArrayList<>(Arrays.asList("" + from, "" + until));
        if (!sid.isEmpty()) a.add(sid);
        if (!node.isEmpty()) a.add(node);
        String[] args = a.toArray(new String[0]);
        // Read one stable SQLite view, including any packet that arrived while another page was
        // open.
        try (Cursor c =
                db.rawQuery(
                        "SELECT row,count(*) OVER()" + clause + " ORDER BY t DESC,rowid DESC",
                        args)) {
            int i = 0;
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
                if (i >= skip && i < skip + PAGE) m.page.add(row);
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
                    JSONObject fix = row.optJSONObject("fix");
                    if (RfEvidence.validFix(fix)) {
                        m.geoTotal++;
                        if (m.fixes.size() < PLOT) m.fixes.add(fix);
                    }
                    if ((row.has("rssi") || row.has("snr"))
                            && i % Math.max(1, (m.total + PLOT - 1) / PLOT) == 0
                            && m.points.size() < PLOT) m.points.add(row);
                }
                i++;
            }
        }
        try (Cursor c =
                db.rawQuery("SELECT DISTINCT radio_addr FROM observation WHERE src='LoRa'", null)) {
            while (c.moveToNext()) m.nodes.add(c.getString(0));
        }
        if (state != null) {
            JSONObject h = state.health.optJSONObject(RfEvidence.LORA);
            if (h != null) m.status = h.optString("state") + " · " + h.optString("detail");
            // A temporary USB listen has no durable rows. Include it only in the live time window,
            // by exact journal key.
            if (sid.isEmpty() && skip == 0)
                for (JSONObject r : state.temporaryMesh) {
                    if (!"fresh".equals(r.optString("class"))
                            || r.optLong("at") < from
                            || !node.isEmpty() && !r.optString("addr").equalsIgnoreCase(node))
                        continue;
                    m.page.add(0, r);
                    if (m.page.size() > PAGE) m.page.remove(PAGE);
                    m.nodes.add(r.optString("addr").toUpperCase(Locale.ROOT));
                    if (RfEvidence.recent(
                            r.optLong("at"), until, RfEvidence.freshFor(RfEvidence.LORA)))
                        m.fresh++;
                    if (m.points.size() < PLOT) m.points.add(r);
                }
        }
        return m;
    }
}
