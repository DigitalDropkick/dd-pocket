package com.digitaldropkick.pocket;

import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import java.util.*;
import org.json.*;

/** Site views have their own editable membership; immutable references keep their original IDs. */
final class CanonicalSites {
    static final String RECEIPT = "site-canonical/v1";
    static final List<String> KEYS = Arrays.asList("home", "car", "brightview");

    static String display(String key) {
        return KEYS.contains(key) ? Character.toUpperCase(key.charAt(0)) + key.substring(1) : key;
    }

    static JSONObject receipt(SQLiteDatabase db) throws JSONException {
        try (Cursor c = db.rawQuery("SELECT row FROM receipt WHERE name=?", new String[]{RECEIPT})) {
            return c.moveToFirst() ? new JSONObject(c.getString(0)) : null;
        }
    }

    static String historyLocation(String value){
        String key=value.trim().toLowerCase(Locale.ROOT);
        return KEYS.contains(key)?key:"";
    }

    static void rememberSelection(android.content.Context c,SQLiteDatabase db) throws JSONException {
        android.content.SharedPreferences pref=c.getSharedPreferences("live-awareness",0);
        long old=pref.getLong("reference",0),target=resolve(receipt(db),old);
        if(old!=target)pref.edit().putLong("reference",target).apply();
    }

    static long resolve(JSONObject mapping, long ref) {
        if (mapping == null) return ref;
        String key = mapping.optJSONObject("aliases").optString(Long.toString(ref));
        return key.isEmpty() ? ref : mapping.optJSONObject("canonical").optLong(key, ref);
    }

    /** Preserve an incoming legacy reference and route subsequent edits to the same site. */
    static long register(SQLiteDatabase db, JSONObject mapping, long id, String site,
                         String name, String origin) throws JSONException {
        if (mapping == null || "canonical".equals(origin)) return id;
        String old = Long.toString(id);
        if (mapping.getJSONObject("aliases").has(old)) return resolve(mapping, id);
        String label = site.trim().toLowerCase(Locale.ROOT);
        Map<String,String> groups = LiveRegistry.locationGroups(db);
        String key = groups.getOrDefault(label, label);
        JSONArray pending = mapping.getJSONArray("unmapped");
        JSONObject entry = new JSONObject().put("id", id).put("site", site)
                .put("name", name).put("origin", origin);
        for (int i = 0; i < pending.length(); i++) {
            if (pending.getJSONObject(i).optLong("id") == id) {
                if (!KEYS.contains(key)) return id;
                pending.remove(i);
                break;
            }
        }
        if (KEYS.contains(key)) {
            mapping.getJSONObject("aliases").put(old, key);
            entry.put("destination", key).put("evidence",
                    groups.containsKey(label) ? "saved operator grouping" : "exact site label");
            mapping.getJSONArray("originals").put(entry);
        } else pending.put(entry);
        db.execSQL("UPDATE receipt SET row=? WHERE name=?", new Object[]{mapping.toString(), RECEIPT});
        return resolve(mapping, id);
    }

    /** Only the named site or an explicitly recorded operator grouping can supply an alias. */
    static void prepare(SQLiteDatabase db) throws JSONException {
        if (receipt(db) != null) return;
        db.beginTransaction();
        try {
            if (receipt(db) != null) { db.setTransactionSuccessful(); return; }
            Map<String,String> groups = LiveRegistry.locationGroups(db);
            JSONObject aliases = new JSONObject(), canonical = new JSONObject();
            JSONArray originals = new JSONArray(), pending = new JSONArray();
            for (String key : KEYS) {
                db.execSQL("INSERT OR IGNORE INTO site_reference(site,name,origin) VALUES(?,?,'canonical')",
                        new Object[]{key, display(key)});
                canonical.put(key, DatabaseUtils.longForQuery(db,
                        "SELECT id FROM site_reference WHERE site=? AND origin='canonical' AND name=?",
                        new String[]{key,display(key)}));
            }
            try (Cursor c = db.rawQuery("SELECT id,site,name,origin FROM site_reference WHERE origin<>'canonical' ORDER BY id",null)) {
                while (c.moveToNext()) {
                    long old = c.getLong(0);
                    String site = c.getString(1).trim().toLowerCase(Locale.ROOT);
                    String key = groups.getOrDefault(site, site);
                    JSONObject evidence = RfLedger.columns(c);
                    if (!KEYS.contains(key)) { pending.put(evidence); continue; }
                    aliases.put(Long.toString(old),key);
                    long target = canonical.getLong(key);
                    evidence.put("destination",key).put("evidence",groups.containsKey(site) ?
                            "saved operator grouping" : "exact site label");
                    originals.put(evidence);
                    Object[] args = {target,old};
                    db.execSQL("INSERT INTO site_expectation(ref,protocol,addr,added,observed)"
                        +" SELECT ?,protocol,addr,added,observed FROM site_expectation WHERE ref=?"
                        +" ON CONFLICT(ref,protocol,addr) DO UPDATE SET added=min(added,excluded.added),observed=max(observed,excluded.observed)",args);
                    db.execSQL("INSERT OR IGNORE INTO site_wifi_frequency SELECT ?,addr,observed,mhz FROM site_wifi_frequency WHERE ref=?",args);
                    db.execSQL("INSERT INTO site_survey SELECT ?,sid,linked_at FROM site_survey WHERE ref=?"
                        +" ON CONFLICT(ref,sid) DO UPDATE SET linked_at=min(linked_at,excluded.linked_at)",args);
                    try (Cursor n=db.rawQuery("SELECT note FROM site_note WHERE ref=?",new String[]{""+old})) {
                        if(n.moveToFirst() && !n.getString(0).isEmpty())
                            db.execSQL("INSERT INTO site_note VALUES(?,?) ON CONFLICT(ref) DO UPDATE SET note=note||char(10)||excluded.note",
                                    new Object[]{target,c.getString(2)+" · "+n.getString(0)});
                    }
                }
            }
            JSONObject r = new JSONObject().put("schema","dd-pocket-canonical-sites-v1")
                    .put("at",System.currentTimeMillis()).put("canonical",canonical).put("aliases",aliases)
                    .put("originals",originals).put("unmapped",pending);
            db.execSQL("INSERT INTO receipt(name,row) VALUES(?,?)",new Object[]{RECEIPT,r.toString()});
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
}
