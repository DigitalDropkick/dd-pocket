package com.digitaldropkick.pocket;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.json.*;

import java.util.*;

/** All reviewed changes, including their inverse, commit in the same transaction. */
final class SiteChanges {
    static Map<String, Long> members(SQLiteDatabase db, long ref) {
        Map<String, Long> m = new LinkedHashMap<>();
        try (Cursor c =
                db.rawQuery(
                        "SELECT protocol,addr,observed FROM site_expectation WHERE ref=?",
                        new String[] {"" + ref})) {
            while (c.moveToNext()) m.put(c.getString(0) + "|" + c.getString(1), c.getLong(2));
        }
        return m;
    }

    static JSONArray diff(
            Map<String, Long> current, Map<String, Long> additions, Collection<String> removals)
            throws JSONException {
        JSONArray result = new JSONArray();
        for (Map.Entry<String, Long> item : additions.entrySet())
            if (!current.containsKey(item.getKey()))
                entry(result, item.getKey(), false, item.getValue());
        for (String id : removals)
            if (current.containsKey(id)) entry(result, id, true, current.get(id));
        return result;
    }

    private static void entry(JSONArray a, String id, boolean before, long seen)
            throws JSONException {
        int split = id.indexOf('|');
        if (split < 1) throw new JSONException("Invalid identity");
        String protocol = id.substring(0, split);
        String address = AssetRegistry.address(protocol, id.substring(split + 1));
        a.put(
                new JSONObject()
                        .put("protocol", protocol)
                        .put("addr", address)
                        .put("before", before)
                        .put("after", !before)
                        .put("observed", seen));
    }

    static void apply(SQLiteDatabase db, long ref, JSONArray changes, boolean reverse, long edit)
            throws JSONException {
        if (changes.length() == 0) throw new JSONException("No membership changes selected");
        db.beginTransaction();
        try {
            long target = CanonicalSites.resolve(CanonicalSites.receipt(db), ref);
            if (reverse && target != ref)
                throw new JSONException("The original edit is archived. Review current membership to make a new change.");
            ref = target;
            if (reverse)
                try (Cursor c =
                        db.rawQuery(
                                "SELECT id,body FROM site_edit WHERE ref=? AND undone=0 ORDER BY id"
                                    + " DESC LIMIT 1",
                                new String[] {"" + ref})) {
                    if (!c.moveToFirst()
                            || c.getLong(0) != edit
                            || !c.getString(1).equals(changes.toString()))
                        throw new JSONException("Review the latest change before undoing");
                }
            for (int i = 0; i < changes.length(); i++) {
                JSONObject o = changes.getJSONObject(i);
                String p = o.getString("protocol"), a = o.getString("addr");
                if (LiveRegistry.contains(db, ref, p, a)
                        != o.getBoolean(reverse ? "after" : "before"))
                    throw new JSONException(
                            "Membership changed since review. Refresh and review again.");
                LiveRegistry.expect(
                        db,
                        ref,
                        p,
                        a,
                        o.getLong("observed"),
                        o.getBoolean(reverse ? "before" : "after"));
                if (o.getBoolean(reverse ? "before" : "after"))
                    LiveRegistry.recordFrequency(db, ref, p, a, o.getLong("observed"), o.optInt("mhz"));
            }
            if (reverse)
                db.execSQL(
                        "UPDATE site_edit SET undone=1 WHERE id=? AND ref=?",
                        new Object[] {edit, ref});
            else
                db.execSQL(
                        "INSERT INTO site_edit(ref,t,body) VALUES(?,?,?)",
                        new Object[] {ref, System.currentTimeMillis(), changes.toString()});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }
}
