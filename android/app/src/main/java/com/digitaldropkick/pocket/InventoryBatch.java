package com.digitaldropkick.pocket;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.json.*;

import java.util.*;

/** Additive, atomic reviewed imports with compare-before-undo history. */
final class InventoryBatch {
    static final String SCHEMA = "dd-pocket-asset-inventory-v1";
    private static final String PREFIX = "inventory-apply/";
    static final String SOURCE = "inventory-last-review";
    static final String STATIONS = "inventory-station-snapshot";

    static JSONObject bundle(JSONArray assets) throws JSONException {
        return new JSONObject().put("schema", AssetRegistry.HOST_SCHEMA).put("assets", assets);
    }

    static JSONArray choices(JSONObject document) throws JSONException {
        if (!SCHEMA.equals(document.getString("schema")))
            throw new JSONException("Invalid inventory schema");
        JSONArray assets = document.getJSONArray("assets"), choices = new JSONArray();
        AssetRegistry.validate(bundle(assets));
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.getJSONObject(i);
            JSONArray identities = asset.getJSONArray("identities");
            for (int j = 0; j < identities.length(); j++)
                choices.put(
                        new JSONObject()
                                .put("id", asset.getString("id"))
                                .put("name", asset.getString("name"))
                                .put(
                                        "identities",
                                        new JSONArray().put(identities.getJSONObject(j))));
        }
        return choices;
    }

    static JSONObject read(SQLiteDatabase db, String key) throws JSONException {
        try (Cursor c = db.rawQuery("SELECT row FROM receipt WHERE name=?", new String[] {key})) {
            return c.moveToFirst() ? new JSONObject(c.getString(0)) : null;
        }
    }

    static JSONObject existing(SQLiteDatabase db, String role, String address)
            throws JSONException {
        try (Cursor c =
                db.rawQuery(
                        "SELECT asset_id,confidence,hostname,evidence FROM asset_identity WHERE"
                            + " protocol=? AND addr=?",
                        new String[] {role, address})) {
            if (!c.moveToFirst()) return null;
            return new JSONObject()
                    .put("asset_id", c.getString(0))
                    .put("confidence", c.getString(1))
                    .put("hostname", c.getString(2))
                    .put("evidence", new JSONObject(c.getString(3)));
        }
    }

    private static boolean named(SQLiteDatabase db, String id, String name) throws JSONException {
        try (Cursor c = db.rawQuery("SELECT name FROM asset WHERE id=?", new String[] {id})) {
            if (!c.moveToFirst()) return false;
            if (!name.equals(c.getString(0)))
                throw new JSONException("An asset was renamed; review the import again");
            return true;
        }
    }

    static final String DISPUTE = "inventory-dispute/";

    static void indexDisputes(SQLiteDatabase db, JSONArray conflicts) throws JSONException {
        db.delete("receipt", "name GLOB 'inventory-dispute/*'", null);
        for (int i = 0; conflicts != null && i < conflicts.length(); i++) {
            JSONObject conflict = conflicts.optJSONObject(i);
            if (conflict == null || conflict.optString("asset_id").isEmpty()) continue;
            String key = DISPUTE + conflict.optString("role") + "/"
                    + conflict.optString("address").toUpperCase(Locale.ROOT) + "/" + conflict.optString("asset_id");
            db.execSQL("INSERT OR REPLACE INTO receipt VALUES(?,?)", new Object[]{key, "{}"});
        }
        db.execSQL("INSERT OR REPLACE INTO receipt VALUES('inventory-disputes-index','{}')");
    }

    static void restoreDisputeIndex(SQLiteDatabase db) {
        if (db.isReadOnly()) return;
        try (Cursor c = db.rawQuery("SELECT 1 FROM receipt WHERE name=? AND NOT EXISTS "
                + "(SELECT 1 FROM receipt WHERE name='inventory-disputes-index')", new String[]{SOURCE})) {
            if (!c.moveToFirst()) return;
        }
        db.beginTransaction();
        try {
            JSONObject source = read(db, SOURCE);
            if (source != null) indexDisputes(db, source.optJSONArray("conflicts"));
            db.setTransactionSuccessful();
        } catch (JSONException invalid) {
            android.util.Log.w("DDPocket", "Unreadable prior inventory conflict receipt");
        } finally {
            db.endTransaction();
        }
    }

    static void reviewSource(SQLiteDatabase db, JSONObject source) throws JSONException {
        JSONArray incoming = source.optJSONArray("station_snapshots");
        if (incoming != null) {
            JSONArray rows = new JSONArray();
            for (int i=0; i<incoming.length(); i++) {
                JSONObject r=incoming.getJSONObject(i);
                String client=r.getString("address"), ap=r.getString("bssid"), at=r.getString("observed");
                String provider=r.getString("source").trim();
                if (!WifiRoles.unicast(client) || !WifiRoles.unicast(ap) || provider.isEmpty() || at.trim().isEmpty())
                    throw new JSONException("Station entries require a source, snapshot time, client MAC and AP BSSID");
                rows.put(new JSONObject().put("address",client.toUpperCase(Locale.ROOT))
                        .put("bssid",ap.toUpperCase(Locale.ROOT)).put("observed",at).put("source",provider));
            }
            db.execSQL("INSERT OR REPLACE INTO receipt VALUES(?,?)",new Object[]{STATIONS,
                new JSONObject().put("station_snapshots",rows).toString()});
        }
        JSONObject metadata = new JSONObject();
        for (String k :
                new String[] {
                    "run_id",
                    "collected_at",
                    "sources",
                    "candidates",
                    "conflicts",
                    "site_visits",
                    "dates"
                }) if (source.has(k)) metadata.put(k, source.get(k));
        db.execSQL(
                "INSERT OR REPLACE INTO receipt VALUES(?,?)",
                new Object[] {SOURCE, metadata.toString()});
        indexDisputes(db, metadata.optJSONArray("conflicts"));
    }

    static int apply(SQLiteDatabase db, JSONObject source, JSONArray chosen) throws JSONException {
        db.beginTransaction();
        try {
            LinkedHashMap<String, JSONObject> assets = new LinkedHashMap<>();
            JSONArray inserts = new JSONArray(), created = new JSONArray();
            Set<String> keys = new HashSet<>();
            for (int i = 0; i < chosen.length(); i++) {
                JSONObject a = chosen.getJSONObject(i),
                        m = a.getJSONArray("identities").getJSONObject(0);
                String id = a.getString("id"),
                        name = a.getString("name"),
                        p = m.getString("protocol"),
                        addr = AssetRegistry.address(p, m.getString("address"));
                if (!keys.add(p + "|" + addr))
                    throw new JSONException("Duplicate selected identity");
                JSONObject old = existing(db, p, addr);
                if (old != null) {
                    if (!id.equals(old.getString("asset_id")))
                        throw new JSONException("An identity already belongs to another asset");
                    continue; // Preserve the already recorded evidence and confidence.
                }
                if (!assets.containsKey(id)) {
                    if (!named(db, id, name))
                        created.put(new JSONObject().put("id", id).put("name", name));
                    assets.put(
                            id,
                            new JSONObject()
                                    .put("id", id)
                                    .put("name", name)
                                    .put("identities", new JSONArray()));
                }
                assets.get(id).getJSONArray("identities").put(m);
                inserts.put(new JSONObject().put("id", id).put("p", p).put("addr", addr));
            }
            AssetRegistry.merge(db, bundle(new JSONArray(assets.values())));
            for (int i = 0; i < inserts.length(); i++) {
                JSONObject x = inserts.getJSONObject(i);
                x.put("after", existing(db, x.getString("p"), x.getString("addr")));
            }
            if (source.has("sources")) reviewSource(db, source);
            if (inserts.length() > 0) {
                JSONObject audit =
                        new JSONObject()
                                .put("time", System.currentTimeMillis())
                                .put("changes", inserts)
                                .put("created", created)
                                .put("run", source.optString("run_id"))
                                .put("undone", false);
                db.execSQL(
                        "INSERT INTO receipt VALUES(?,?)",
                        new Object[] {PREFIX + UUID.randomUUID(), audit.toString()});
            }
            db.setTransactionSuccessful();
            return inserts.length();
        } finally {
            db.endTransaction();
        }
    }

    static void retire(SQLiteDatabase db, JSONObject conflict) throws JSONException {
        String id = conflict.getString("asset_id"),
                p = conflict.getString("role"),
                addr = AssetRegistry.address(p, conflict.getString("address"));
        db.beginTransaction();
        try {
            JSONObject prior = existing(db, p, addr);
            if (prior == null || !id.equals(prior.getString("asset_id")))
                throw new JSONException("The reported assignment has changed");
            JSONObject removed = new JSONObject().put("p", p).put("addr", addr).put("prior", prior);
            JSONObject audit =
                    new JSONObject()
                            .put("time", System.currentTimeMillis())
                            .put("changes", new JSONArray())
                            .put("created", new JSONArray())
                            .put("removed", removed)
                            .put("run", "owner-reviewed role conflict")
                            .put("undone", false);
            db.execSQL(
                    "INSERT INTO receipt VALUES(?,?)",
                    new Object[] {PREFIX + UUID.randomUUID(), audit.toString()});
            db.delete(
                    "asset_identity",
                    "protocol=? AND addr=? AND asset_id=?",
                    new String[] {p, addr, id});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    static String latest(SQLiteDatabase db) throws JSONException {
        try (Cursor c =
                db.rawQuery(
                        "SELECT name,row FROM receipt WHERE name LIKE 'inventory-apply/%' ORDER BY"
                            + " rowid DESC",
                        null)) {
            while (c.moveToNext())
                if (!new JSONObject(c.getString(1)).getBoolean("undone")) return c.getString(0);
        }
        return null;
    }

    static void undo(SQLiteDatabase db, String key) throws JSONException {
        db.beginTransaction();
        try {
            if (key == null || !key.equals(latest(db)))
                throw new JSONException("Review the latest active batch first");
            JSONObject audit = read(db, key);
            JSONArray rows = audit.getJSONArray("changes"), assets = audit.getJSONArray("created");
            for (int i = 0; i < rows.length(); i++) {
                JSONObject x = rows.getJSONObject(i);
                String p = x.getString("p"), addr = x.getString("addr");
                JSONObject now = existing(db, p, addr);
                if (now == null
                        || !AssetRegistry.canonical(now)
                                .equals(AssetRegistry.canonical(x.getJSONObject("after"))))
                    throw new JSONException(
                            "A selected assignment has since changed; review it individually");
                db.delete(
                        "asset_identity",
                        "protocol=? AND addr=? AND asset_id=?",
                        new String[] {p, addr, x.getString("id")});
            }
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.getJSONObject(i);
                db.execSQL(
                        "DELETE FROM asset WHERE id=? AND name=? AND NOT EXISTS (SELECT 1 FROM"
                            + " asset_identity WHERE asset_id=?)",
                        new Object[] {a.getString("id"), a.getString("name"), a.getString("id")});
            }
            JSONObject removed = audit.optJSONObject("removed");
            if (removed != null) {
                String p = removed.getString("p"), addr = removed.getString("addr");
                JSONObject old = removed.getJSONObject("prior");
                if (existing(db, p, addr) != null)
                    throw new JSONException("Another assignment now uses this address");
                try (Cursor c =
                        db.rawQuery(
                                "SELECT 1 FROM asset WHERE id=?",
                                new String[] {old.getString("asset_id")})) {
                    if (!c.moveToFirst())
                        throw new JSONException("The original asset is no longer available");
                }
                db.execSQL(
                        "INSERT INTO asset_identity VALUES(?,?,?,?,?,?)",
                        new Object[] {
                            p,
                            addr,
                            old.getString("asset_id"),
                            old.getString("confidence"),
                            old.getString("hostname"),
                            old.getJSONObject("evidence").toString()
                        });
            }
            audit.put("undone", true);
            db.execSQL(
                    "UPDATE receipt SET row=? WHERE name=?", new Object[] {audit.toString(), key});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }
}
