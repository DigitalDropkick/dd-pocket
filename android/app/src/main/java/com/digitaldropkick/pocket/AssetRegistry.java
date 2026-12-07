package com.digitaldropkick.pocket;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.json.*;

import java.util.*;

/** Operator-confirmed exact identities. No vendor or address rotation matching. */
final class AssetRegistry {
    static final String SCHEMA = "dd-pocket-personal-registry-v1";
    static final String NETWORK_SCHEMA = "dd-pocket-personal-registry-v2";
    static final String HOST_SCHEMA = "dd-pocket-personal-registry-v3";
    static final String CLIENT = "network_client";
    static final String CONTROLLER = "bt_controller";
    static final String PAIRING = "bt_pairing";
    static final String DEVICE_LIST_NETWORK = "dd-pocket-device-list-v2";
    static final String DEVICE_LIST = "dd-pocket-device-list-v1";

    /**
     * Normalize an external, owner-authored device list without joining entries by name or vendor.
     */
    static JSONObject importDocument(JSONObject document) throws JSONException {
        if (SCHEMA.equals(document.optString("schema"))
                || NETWORK_SCHEMA.equals(document.optString("schema")) || HOST_SCHEMA.equals(document.optString("schema"))) {
            validate(document);
            return document;
        }
        boolean network = DEVICE_LIST_NETWORK.equals(document.optString("schema"));
        if (!network && !DEVICE_LIST.equals(document.optString("schema")))
            throw new JSONException("Unknown registry format");
        String source = fieldText(document, "source", 80, true);
        long at = document.getLong("confirmed_at_ms");
        if (at <= 0) throw new JSONException("A source confirmation timestamp is required");
        JSONArray devices = document.getJSONArray("devices"), assets = new JSONArray();
        if (devices.length() > 2048) throw new JSONException("Asset limit exceeded");
        for (int i = 0; i < devices.length(); i++) {
            JSONObject device = devices.getJSONObject(i);
            String key = fieldText(device, "id", 120, true);
            String id =
                    UUID.nameUUIDFromBytes(
                                    ("DD Pocket device list\n" + source + "\n" + key)
                                            .getBytes(java.nio.charset.StandardCharsets.UTF_8))
                            .toString();
            JSONArray assigned = new JSONArray();
            if (!network && device.has("network_clients"))
                throw new JSONException("Network interfaces require a v2 device list");
            for (String radio : new String[] {"bluetooth", "wifi", "lora", "network_clients"}) {
                if (!device.has(radio)) continue;
                JSONArray addresses = device.getJSONArray(radio);
                if (addresses.length() > 8192) throw new JSONException("Identity limit exceeded");
                for (int j = 0; j < addresses.length(); j++) {
                    JSONObject identity = addresses.getJSONObject(j);
                    String protocol =
                            radio.equals("network_clients")
                                    ? CLIENT
                                    : radio.equals("bluetooth") ? "ble" : radio;
                    String addr = address(protocol, identity.getString("address"));
                    JSONObject proof =
                            new JSONObject()
                                    .put("confirmed_at", at)
                                    .put("note", fieldText(identity, "evidence", 512, true))
                                    .put("source_registry", source)
                                    .put("source_asset_id", key)
                                    .put("address_scope", scope(protocol, addr));
                    if (CLIENT.equals(protocol)) {
                        for (String k :
                                new String[] {
                                    "label",
                                    "medium",
                                    "network",
                                    "recorded_ip",
                                    "expected_band",
                                    "allowed"
                                }) if (identity.has(k)) proof.put(k, identity.get(k));
                    }
                    assigned.put(
                            new JSONObject()
                                    .put("protocol", protocol)
                                    .put("address", addr)
                                    .put("confidence", identity.optString("confidence", "probable"))
                                    .put(
                                            "hostname",
                                            fieldText(identity, "hostname", 253, false))
                                    .put("evidence", proof));
                }
            }
            assets.put(
                    new JSONObject()
                            .put("id", id)
                            .put("name", fieldText(device, "name", 80, true))
                            .put("identities", assigned));
        }
        JSONObject normalized =
                new JSONObject()
                        .put("schema", network ? NETWORK_SCHEMA : SCHEMA)
                        .put("assets", assets);
        validate(normalized);
        return normalized;
    }

    static void create(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE asset(id TEXT PRIMARY KEY,name TEXT NOT NULL)");
        db.execSQL(
                "CREATE TABLE asset_identity(protocol TEXT NOT NULL,addr TEXT NOT NULL,asset_id"
                    + " TEXT NOT NULL,confidence TEXT NOT NULL,hostname TEXT NOT NULL,evidence TEXT"
                    + " NOT NULL,PRIMARY KEY(protocol,addr))");
        db.execSQL("CREATE INDEX asset_members ON asset_identity(asset_id)");
    }

    static String protocol(String src) {
        if (RfEvidence.BLE.equals(src)) return "ble";
        if (PhoneBluetooth.CLASSIC.equals(src)) return "classic";
        if (RfEvidence.WIFI.equals(src) || RfEvidence.NATIVE.equals(src)) return "wifi";
        if (RfEvidence.LORA.equals(src)) return "lora";
        return "";
    }

    static String address(String protocol, String input) throws JSONException {
        String canon = input.trim().toUpperCase(Locale.ROOT);
        if (("ble".equals(protocol)
                        || "classic".equals(protocol)
                        || "wifi".equals(protocol)
                        || CONTROLLER.equals(protocol)
                        || PAIRING.equals(protocol)
                        || CLIENT.equals(protocol))
                && canon.matches("([0-9A-F]{2}:){5}[0-9A-F]{2}")) return canon;
        if ("lora".equals(protocol) && canon.matches("![0-9A-F]{8}")) return canon;
        throw new JSONException("Invalid observed address");
    }

    static String scope(String protocol, String addr) {
        if (PAIRING.equals(protocol)) return "Existing host Bluetooth pairing. The radio transport was unavailable.";
        if (CONTROLLER.equals(protocol)) return "Host-reported local Bluetooth controller address.";
        if (CLIENT.equals(protocol))
            return "Owner-recorded LAN interface. A current connection requires a dated"
                       + " infrastructure record.";
        if ("ble".equals(protocol))
            return "Bluetooth address type unverified on Android 13. A private address can rotate.";
        if ("classic".equals(protocol)) return "Exact Bluetooth Classic discovery address.";
        if ("wifi".equals(protocol))
            return (Integer.parseInt(addr.substring(0, 2), 16) & 2) != 0
                    ? "Locally administered Wi-Fi address. Randomization is possible."
                    : "Globally administered Wi-Fi address. The prefix alone cannot establish"
                            + " equipment ownership.";
        return "Self-reported mesh node identifier.";
    }

    static String text(String s, int length, boolean required) throws JSONException {
        String t = s.trim();
        if ((required && t.isEmpty()) || t.length() > length || !t.equals(RfEvidence.clean(t)))
            throw new JSONException("Invalid registry text");
        return t;
    }

    static String fieldText(JSONObject object, String key, int max, boolean required)
            throws JSONException {
        if (!required && !object.has(key)) return "";
        Object value = object.opt(key);
        if (!(value instanceof String)) throw new JSONException("Expected text for " + key);
        return text((String) value, max, required);
    }

    static List<JSONObject> assets(SQLiteDatabase db) throws JSONException {
        List<JSONObject> out = new ArrayList<>();
        try (Cursor c =
                db.rawQuery("SELECT id,name FROM asset ORDER BY name COLLATE NOCASE,id", null)) {
            while (c.moveToNext())
                out.add(new JSONObject().put("id", c.getString(0)).put("name", c.getString(1)));
        }
        return out;
    }

    static JSONArray members(SQLiteDatabase db, String id) throws JSONException {
        JSONArray out = new JSONArray();
        try (Cursor c =
                db.rawQuery(
                        "SELECT protocol,addr,confidence,hostname,evidence FROM asset_identity"
                                + " WHERE asset_id=? ORDER BY protocol,addr",
                        new String[] {id})) {
            while (c.moveToNext())
                out.put(
                        new JSONObject()
                                .put("protocol", c.getString(0))
                                .put("address", c.getString(1))
                                .put("confidence", c.getString(2))
                                .put("hostname", c.getString(3))
                                .put("evidence", new JSONObject(c.getString(4))));
        }
        return out;
    }

    static JSONObject bundle(SQLiteDatabase db) throws JSONException {
        JSONArray assets = new JSONArray();
        db.beginTransactionNonExclusive();
        try {
            for (JSONObject a : assets(db))
                assets.put(a.put("identities", members(db, a.getString("id"))));
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        boolean network = false, localBluetooth = false;
        for (int i = 0; i < assets.length(); i++) {
            JSONArray identities = assets.getJSONObject(i).getJSONArray("identities");
            for (int j = 0; j < identities.length(); j++) {
                String role=identities.getJSONObject(j).getString("protocol");
                network |= CLIENT.equals(role);
                localBluetooth |= CONTROLLER.equals(role) || PAIRING.equals(role);
            }
        }
        return new JSONObject()
                .put("schema", localBluetooth ? HOST_SCHEMA : (network ? NETWORK_SCHEMA : SCHEMA))
                .put("assets", assets);
    }

    static void validate(JSONObject bundle) throws JSONException {
        boolean localBluetooth=HOST_SCHEMA.equals(bundle.optString("schema"));
        boolean network = localBluetooth || NETWORK_SCHEMA.equals(bundle.optString("schema"));
        if (!network && !SCHEMA.equals(bundle.optString("schema")))
            throw new JSONException("Unsupported registry format");
        JSONArray assets = bundle.getJSONArray("assets");
        if (assets.length() > 2048) throw new JSONException("Asset limit exceeded");
        Set<String> ids = new HashSet<>(), claims = new HashSet<>();
        int total = 0;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.getJSONObject(i);
            String id = a.getString("id");
            if (!id.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}") || !ids.add(id))
                throw new JSONException("Invalid or duplicate asset ID");
            fieldText(a, "name", 80, true);
            JSONArray members = a.getJSONArray("identities");
            total += members.length();
            if (total > 8192) throw new JSONException("Identity limit exceeded");
            for (int j = 0; j < members.length(); j++) {
                JSONObject m = members.getJSONObject(j);
                String p = m.getString("protocol"), addr = address(p, m.getString("address"));
                if (!claims.add(p + "|" + addr))
                    throw new JSONException("Duplicate address assignment");
                if (!Arrays.asList("verified", "probable", "unclassified")
                        .contains(m.getString("confidence")))
                    throw new JSONException("Unsupported confidence");
                if (!fieldText(m, "hostname", 253, false).isEmpty()
                        && !"wifi".equals(p)
                        && !CLIENT.equals(p))
                    throw new JSONException("Hostnames belong to Wi-Fi records");
                JSONObject e = m.getJSONObject("evidence");
                if (e.toString().length() > 16384 || e.optLong("confirmed_at") <= 0)
                    throw new JSONException("Invalid evidence");
                if ((CONTROLLER.equals(p) || PAIRING.equals(p)) && !localBluetooth) throw new JSONException("Host Bluetooth records require registry v3");
                if (CLIENT.equals(p)) {
                    if (!network) throw new JSONException("Client interfaces require registry v2");
                    fieldText(e, "label", 100, true);
                    if (!Arrays.asList("wifi", "ethernet", "unknown")
                                    .contains(fieldText(e, "medium", 16, true))
                            || !(e.opt("allowed") instanceof Boolean))
                        throw new JSONException("Invalid client interface role or approval");
                    fieldText(e, "network", 32, false);
                    String band = fieldText(e, "expected_band", 16, false);
                    if (!band.isEmpty()
                            && !Arrays.asList("2.4 GHz", "5 GHz", "6 GHz").contains(band))
                        throw new JSONException("Invalid expected band");
                    String ip = fieldText(e, "recorded_ip", 45, false);
                    if (!ip.isEmpty() && !NetworkReports.numericIp(ip))
                        throw new JSONException("Expected a numeric recorded IP address");
                }
                String note = fieldText(e, "note", 512, false);
                JSONObject comparison = e.optJSONObject("comparison");
                if (comparison != null) {
                    JSONArray windows = comparison.getJSONArray("windows");
                    if (windows.length() != 3)
                        throw new JSONException("Expected three measured windows");
                    long previous = 0;
                    for (int k = 0; k < 3; k++) {
                        JSONObject w = windows.getJSONObject(k);
                        long start = w.getLong("start_ms"), end = w.getLong("end_ms");
                        if (start <= 0
                                || start < previous
                                || end - start != EnrollmentComparison.MILLIS
                                || w.getInt("source_callbacks") < 0)
                            throw new JSONException("Invalid enrollment window");
                        previous = end;
                        JSONObject record = w.optJSONObject("identity");
                        if (record != null
                                && !(record.getString("protocol").equals(p)
                                        && address(p, record.getString("address")).equals(addr)
                                        && record.getInt("samples") > 0
                                        && record.getInt("samples") <= w.getInt("source_callbacks")
                                        && record.getLong("first") >= start
                                        && record.getLong("last") < end
                                        && record.getLong("last") >= record.getLong("first")))
                            throw new JSONException("Evidence identity mismatch");
                    }
                }
                boolean independent = !note.isEmpty();
                JSONArray reviews = e.optJSONArray("reviews");
                if (reviews != null && reviews.length() > 0) {
                    JSONObject latest = reviews.getJSONObject(reviews.length() - 1);
                    independent |=
                            m.getString("confidence").equals(latest.getString("confidence"))
                                    && !fieldText(latest, "note", 512, false).isEmpty();
                }
                if (!independent
                        && ("verified".equals(m.getString("confidence"))
                                || comparison == null
                                || comparison.optBoolean("coverage_limited", true)
                                || !"Disappeared when off · reappeared when on"
                                        .equals(comparison.optString("pattern"))))
                    throw new JSONException("Independent supporting evidence required");
            }
        }
    }

    /**
     * Identical reimport is a no-op. A conflicting name, address claim or evidence aborts the whole
     * import.
     */
    static void merge(SQLiteDatabase db, JSONObject bundle) throws JSONException {
        validate(bundle);
        db.beginTransaction();
        try {
            JSONArray list = bundle.getJSONArray("assets");
            for (int i = 0; i < list.length(); i++) {
                JSONObject a = list.getJSONObject(i);
                String id = a.getString("id"), name = a.getString("name").trim();
                try (Cursor c =
                        db.rawQuery("SELECT name FROM asset WHERE id=?", new String[] {id})) {
                    if (c.moveToFirst() && !name.equals(c.getString(0)))
                        throw new JSONException("Asset name conflict");
                }
                db.execSQL("INSERT OR IGNORE INTO asset VALUES(?,?)", new Object[] {id, name});
                JSONArray members = a.getJSONArray("identities");
                for (int j = 0; j < members.length(); j++) {
                    JSONObject m = members.getJSONObject(j);
                    String p = m.getString("protocol"),
                            addr = address(p, m.getString("address")),
                            rank = m.getString("confidence"),
                            host = m.optString("hostname").trim(),
                            evidence = m.getJSONObject("evidence").toString();
                    try (Cursor c =
                            db.rawQuery(
                                    "SELECT asset_id,confidence,hostname,evidence FROM"
                                            + " asset_identity WHERE protocol=? AND addr=?",
                                    new String[] {p, addr})) {
                        if (c.moveToFirst()
                                && !(id.equals(c.getString(0))
                                        && rank.equals(c.getString(1))
                                        && host.equals(c.getString(2))
                                        && canonical(new JSONObject(evidence))
                                                .equals(canonical(new JSONObject(c.getString(3))))))
                            throw new JSONException(
                                    "Existing identity assignment or evidence conflicts");
                    }
                    db.execSQL(
                            "INSERT OR IGNORE INTO asset_identity VALUES(?,?,?,?,?,?)",
                            new Object[] {p, addr, id, rank, host, evidence});
                }
            }
            if (android.database.DatabaseUtils.longForQuery(db, "SELECT COUNT(*) FROM asset", null)
                            > 2048
                    || android.database.DatabaseUtils.longForQuery(
                                    db, "SELECT COUNT(*) FROM asset_identity", null)
                            > 8192) throw new JSONException("Registry capacity exceeded");
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    static String canonical(Object value) throws JSONException {
        if (value instanceof JSONObject) {
            JSONObject obj = (JSONObject) value;
            List<String> keys = new ArrayList<>();
            obj.keys().forEachRemaining(keys::add);
            Collections.sort(keys);
            List<String> fields = new ArrayList<>();
            for (String key : keys)
                fields.add(JSONObject.quote(key) + ":" + canonical(obj.get(key)));
            return "{" + String.join(",", fields) + "}";
        }
        if (value instanceof JSONArray) {
            JSONArray a = (JSONArray) value;
            List<String> v = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) v.add(canonical(a.get(i)));
            return "[" + String.join(",", v) + "]";
        }
        return value instanceof String ? JSONObject.quote((String) value) : String.valueOf(value);
    }

    static JSONObject entry(
            String id,
            String name,
            String p,
            String address,
            String rank,
            String hostname,
            JSONObject evidence)
            throws JSONException {
        JSONObject member =
                new JSONObject()
                        .put("protocol", p)
                        .put("address", address(p, address))
                        .put("confidence", rank)
                        .put("hostname", hostname)
                        .put("evidence", evidence);
        JSONObject asset =
                new JSONObject()
                        .put("id", id)
                        .put("name", name)
                        .put("identities", new JSONArray().put(member));
        return new JSONObject().put("schema", (CONTROLLER.equals(p) || PAIRING.equals(p)) ? HOST_SCHEMA : (CLIENT.equals(p) ? NETWORK_SCHEMA : SCHEMA)).put("assets", new JSONArray().put(asset));
    }
}
