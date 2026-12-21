package com.digitaldropkick.pocket;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import org.json.*;

/** Owner actions and dated infrastructure evidence. No discovery or connection operations. */
final class CameraBook {
    static final String TOPIC = "camera";
    static final String[] SOURCES = {"Manufacturer app", "Equipment label", "Authorized NVR inventory"};
    static final String[] ROLES = {"Wi-Fi client", "Ethernet", "Temporary setup AP", "Setup BLE"};
    static final String[] CODES = {"wifi", "wired", "setup_ap", "setup_ble"};

    static JSONObject registration(String asset, String model, String site, String network,
                                   String source, String reference, boolean share, long time)
            throws JSONException {
        if (!Arrays.asList(SOURCES).contains(source)) throw new JSONException("Select an inventory source");
        return ReviewLog.start(TOPIC,asset,share,time)
                .put("model", AssetRegistry.text(model,100,true))
                .put("site", AssetRegistry.text(site,80,true))
                .put("network", AssetRegistry.text(network,32,true))
                .put("source",source)
                .put("reference",AssetRegistry.text(reference,100,SOURCES[2].equals(source)));
    }

    static String protocol(String role) throws JSONException {
        switch (role) {
            case "wifi": case "wired": return AssetRegistry.CLIENT;
            case "setup_ap": return "wifi";
            case "setup_ble": return "ble";
            default: throw new JSONException("Unknown interface role");
        }
    }

    static JSONObject link(JSONObject profile, String role, String address, String source, long at)
            throws JSONException {
        String protocol = protocol(role);
        String mac = AssetRegistry.address(protocol,address);
        if (mac.equals("00:00:00:00:00:00") || mac.equals("FF:FF:FF:FF:FF:FF")
                || !"ble".equals(protocol) && (Integer.parseInt(mac.substring(0,2),16) & 1) != 0)
            throw new JSONException("Enter a single interface address");
        if (!Arrays.asList(SOURCES).contains(source)) throw new JSONException("Select your evidence source");
        return ReviewLog.next(profile,"link",at).put("protocol",protocol).put("address",mac)
                .put("role",role).put("source",source);
    }

    static boolean permanent(JSONObject e) {
        return AssetRegistry.CLIENT.equals(e.optString("protocol"));
    }

    static boolean registered(SQLiteDatabase db, JSONObject link) {
        return permanent(link) && ReviewLog.verified(db,link.optString("asset_id"),
                link.optString("protocol"),link.optString("address"));
    }

    static String phase(List<JSONObject> active) {
        String phase = "installed";
        for (JSONObject e:active) {
            String action = e.optString("event");
            if (action.equals("setup_start") || action.equals("network_joined") || action.equals("setup_end"))
                phase = action;
        }
        return phase;
    }

    static void check(List<JSONObject> active, JSONObject e) throws JSONException {
        String event = e.getString("event");
        String phase = phase(active);
        boolean setup = phase.equals("setup_start") || phase.equals("network_joined");
        if (active.isEmpty() || !"register".equals(active.get(0).optString("event"))
                || !active.get(0).optString("profile").equals(e.optString("profile"))
                || !active.get(0).optString("asset_id").equals(e.optString("asset_id")))
            throw new JSONException("Open a current camera record");
        switch (event) {
            case "setup_start": if (!setup) return; break;
            case "network_joined": if ("setup_start".equals(phase)) return; break;
            case "setup_end": if (setup) return; break;
            case "link":
                if (!permanent(e) && !setup) throw new JSONException("Mark setup start first");
                for (JSONObject prior:active)
                    if ("link".equals(prior.optString("event"))
                            && prior.optString("address").equals(e.optString("address"))
                            && prior.optString("protocol").equals(e.optString("protocol")))
                        throw new JSONException("This exact interface is already recorded");
                return;
            case "snapshot":
                boolean linked = false;
                for (JSONObject prior:active) {
                    if (prior.optString("id").equals(e.optString("link")) && permanent(prior)
                            && prior.optString("address").equals(e.optString("address"))) linked = true;
                    if ("snapshot".equals(prior.optString("event"))
                            && prior.optString("digest").equals(e.optString("digest"))
                            && prior.optString("address").equals(e.optString("address")))
                        throw new JSONException("Already attached");
                }
                if (linked) return;
                break;
            case "withdraw":
                if (active.get(active.size()-1).getString("id").equals(e.getString("target"))) return;
                break;
        }
        throw new JSONException("This step changed. Reopen the camera record.");
    }

    /** Only retain this client's evidence. A lease and a wired entry have no Wi-Fi signal. */
    static JSONObject snapshot(JSONObject profile, JSONObject link, JSONObject doc, String digest, long now)
            throws JSONException {
        if (!permanent(link) || !profile.getString("id").equals(link.getString("profile"))
                || !NetworkReports.AP.equals(doc.optString("schema"))
                || !profile.getString("site").equals(doc.optString("site"))) return null;
        long at = NetworkReports.captured(doc).toEpochMilli();
        if (at <= 0 || at > now) return null;
        String mac = link.getString("address");
        JSONObject row = NetworkReports.snapshotRows(doc).get(mac);
        if (row == null) return null;
        String scope = row.optString("ssid",doc.optString("ssid"));
        if (!profile.getString("network").equals(scope)
                || !doc.optString("ssid").isEmpty() && !scope.equals(doc.optString("ssid"))) return null;
        String state = row.getString("state");
        boolean wired = "wired".equals(link.getString("role"));
        if (wired && "associated".equals(state) || !wired && "wired".equals(state)) return null;
        JSONObject result = ReviewLog.next(profile,"snapshot",now).put("measured",at)
                .put("link",link.getString("id")).put("address",mac).put("digest",digest)
                .put("ap",doc.getString("ap")).put("state",state).put("band",row.optString("band"));
        if (row.has("rssi_dbm")) result.put("rssi_dbm",row.getInt("rssi_dbm"));
        return result;
    }

    static JSONObject fromFile(JSONObject profile, JSONObject link, Path path, long now) throws Exception {
        if (!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)
                || !path.getFileName().toString().matches("[a-f0-9]{64}\\.json")
                || Files.size(path) > 1024*1024) return null;
        byte[] bytes = Files.readAllBytes(path);
        String digest = SurveyExports.hex(MessageDigest.getInstance("SHA-256").digest(bytes));
        if (!path.getFileName().toString().equals(digest+".json"))
            throw new JSONException("Saved AP list checksum changed. Review the original.");
        return snapshot(profile,link,new JSONObject(new String(bytes,java.nio.charset.StandardCharsets.UTF_8)),digest,now);
    }

    static String summary(JSONObject s, long now) {
        long at = s.optLong("measured");
        String state = s.optString("state");
        String meaning = "associated".equals(state) ? "AP reported Wi-Fi association" :
                "wired".equals(state) ? "Wired client" : "dhcp".equals(state) ?
                "DHCP assignment only · association unknown" : "offline".equals(state) ?
                "AP listed offline" : "State unknown";
        return (now-at>300000 ? "Historical · " : "") + meaning + " as of " + WifiRoles.stamp(at)
                + " · " + ReviewLog.age(at,now) + "\n" + s.optString("ap")
                + (s.has("rssi_dbm") ? " · " + s.optInt("rssi_dbm") + " dBm at this AP" : "")
                + " · list " + s.optString("digest").substring(0,12);
    }

    static void register(SQLiteDatabase db, String name, JSONObject p, JSONObject first) throws JSONException {
        db.beginTransaction();
        try {
            String asset = p.getString("asset_id");
            JSONObject a = new JSONObject().put("id",asset).put("name",AssetRegistry.text(name,80,true))
                    .put("identities",new JSONArray());
            AssetRegistry.merge(db,new JSONObject().put("schema",AssetRegistry.SCHEMA)
                    .put("assets",new JSONArray().put(a)));
            for (JSONObject e: ReviewLog.active(ReviewLog.read(db,TOPIC)))
                if ("register".equals(e.optString("event")) && asset.equals(e.optString("asset_id")))
                    throw new JSONException("This asset already has a camera record");
            ReviewLog.append(db,p,0);
            if (first != null) save(db,p,first);
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }

    static void save(SQLiteDatabase db, JSONObject p, JSONObject e) throws JSONException {
        db.beginTransaction();
        try {
            List<JSONObject> all = ReviewLog.group(ReviewLog.read(db,TOPIC),p.getString("id"));
            List<JSONObject> active = ReviewLog.active(all);
            check(active,e);
            String action = e.getString("event");
            if (action.equals("link")) addLink(db,p,e);
            if (action.equals("snapshot")) {
                boolean match = false;
                for (JSONObject l : active) if (e.getString("link").equals(l.optString("id"))
                        && registered(db,l)) match = true;
                if (!match) throw new JSONException("Review the client assignment first");
            }
            if (action.equals("withdraw")) {
                JSONObject last = active.get(active.size()-1);
                // Only an explicit undo of our own unmodified new link can release it.
                if (last.optBoolean("created")) {
                    JSONObject member = member(db,last);
                    if (member == null || !registered(db,last)
                            || !last.getString("id").equals(member.getJSONObject("evidence").optString("camera_review"))
                            || !AssetRegistry.canonical(member.getJSONObject("evidence"))
                                .equals(AssetRegistry.canonical(proof(p,last))))
                        throw new JSONException("Interface changed. Review its assignment in Known equipment.");
                    db.execSQL("DELETE FROM asset_identity WHERE protocol=? AND addr=? AND asset_id=?",
                            new Object[]{AssetRegistry.CLIENT,last.getString("address"),last.getString("asset_id")});
                }
            }
            ReviewLog.append(db,e,all.size());
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }

    static JSONObject member(SQLiteDatabase db, JSONObject link) throws JSONException {
        JSONArray list = AssetRegistry.members(db,link.getString("asset_id"));
        for (int i=0;i<list.length();i++) {
            JSONObject m = list.getJSONObject(i);
            if (m.getString("protocol").equals(link.getString("protocol"))
                    && m.getString("address").equals(link.getString("address"))) return m;
        }
        return null;
    }

    static JSONObject proof(JSONObject p, JSONObject e) throws JSONException {
        return new JSONObject().put("confirmed_at",e.getLong("started")).put("camera_review",e.getString("id"))
                .put("allowed",false).put("label","Camera network interface")
                .put("medium","wired".equals(e.getString("role")) ? "ethernet" : "wifi")
                .put("network",p.getString("network")).put("note","Owner confirmed · "+e.getString("source"));
    }

    private static void addLink(SQLiteDatabase db, JSONObject p, JSONObject e) throws JSONException {
        String asset = p.getString("asset_id");
        try (Cursor c = db.rawQuery("SELECT asset_id FROM asset_identity WHERE protocol=? AND addr=?",
                new String[]{e.getString("protocol"),e.getString("address")})) {
            if (c.moveToFirst()) {
                if (!asset.equals(c.getString(0)) || !ReviewLog.verified(db,asset,
                        e.getString("protocol"),e.getString("address")))
                    throw new JSONException("Existing or disputed assignment. Review it in Known equipment.");
                if (permanent(e)) {
                    JSONObject m = member(db,e).getJSONObject("evidence");
                    String medium = m.optString("medium","unknown");
                    if (!"unknown".equals(medium) && !proof(p,e).getString("medium").equals(medium)
                            || !m.optString("network").isEmpty() && !p.getString("network").equals(m.optString("network")))
                        throw new JSONException("Interface medium or network conflicts with the existing record");
                }
                return;
            }
        }
        if (!permanent(e)) return; // setup networks never become permanent equipment
        try (Cursor c = db.rawQuery("SELECT name FROM asset WHERE id=?",new String[]{asset})) {
            if (!c.moveToFirst()) throw new JSONException("Asset unavailable");
            AssetRegistry.merge(db,AssetRegistry.entry(asset,c.getString(0),AssetRegistry.CLIENT,
                    e.getString("address"),"verified","",proof(p,e)));
            e.put("created",true);
        }
    }
}
