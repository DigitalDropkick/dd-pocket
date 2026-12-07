package com.digitaldropkick.pocket;

import android.database.sqlite.SQLiteDatabase;

import org.json.*;

import java.util.*;

/** Explicit site visits. Only fresh rows from the shared measurement projection qualify. */
final class SiteVisits {
    static final String PREFIX = "inventory-visit/";

    static int save(SQLiteDatabase db, long ref, EnvironmentState s, long now)
            throws JSONException {
        if (ref <= 0 || s == null || now < s.generated || now - s.generated > 15000)
            throw new JSONException("Open Live, receive fresh measurements, then choose your site");
        JSONObject recent = new JSONObject(), identities = new JSONObject();
        for (JSONObject row : s.current.values()) {
            String src = row.optString("src"), role = AssetRegistry.protocol(src);
            long seen = row.optLong("at");
            if (role.isEmpty()
                    || !RfEvidence.localRf(row)
                    || !RfEvidence.recent(seen, now, RfEvidence.freshFor(src))) continue;
            String addr = AssetRegistry.address(role, row.getString("addr")),
                    id = role + "|" + addr;
            if (seen > recent.optLong(id)) recent.put(id, seen);
        }
        db.beginTransaction();
        try {
            boolean exists = false;
            for (JSONObject profile : LiveRegistry.references(db))
                if (profile.optLong("id") == ref) exists = true;
            if (!exists) throw new JSONException("Choose an existing site profile");
            JSONObject previous = InventoryBatch.read(db, PREFIX + ref);
            JSONObject state =
                    previous == null ? new JSONObject() : previous.getJSONObject("identities");
            Iterator<String> it = recent.keys();
            while (it.hasNext()) {
                String key = it.next();
                long seen = recent.getLong(key);
                JSONObject old = state.optJSONObject(key);
                if (old != null && seen <= old.optLong("last")) continue;
                if (old == null) old = new JSONObject().put("first", seen).put("visits", 0);
                long stamp = old.optLong("visit");
                long priorSeen = old.optLong("last");
                // Repeat taps during one visit cannot inflate independent visit counts.
                if (stamp == 0 || seen - priorSeen >= 30 * 60_000L)
                    old.put("visits", old.optInt("visits") + 1).put("visit", seen);
                old.put("last", seen);
                state.put(key, old);
                identities.put(key, seen);
            }
            if (identities.length() == 0)
                throw new JSONException("No additional fresh observations for this visit");
            JSONObject saved =
                    new JSONObject()
                            .put("identities", state)
                            .put("saved_at", now)
                            .put("sequence", s.sequence);
            db.execSQL(
                    "INSERT OR REPLACE INTO receipt VALUES(?,?)",
                    new Object[] {PREFIX + ref, saved.toString()});
            db.setTransactionSuccessful();
            return identities.length();
        } finally {
            db.endTransaction();
        }
    }
}
