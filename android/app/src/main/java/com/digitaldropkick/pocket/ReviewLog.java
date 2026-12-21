package com.digitaldropkick.pocket;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.*;

/** Append-only operator records. Existing private inventory export rules apply.
 * No new survey events, cursor changes or receiver actions. */
final class ReviewLog {
    static final String PREFIX = "inventory-review/v1/";
    static final String STATION = "inventory-share/v1/";
    static final String LOCAL = "inventory-local-review/v1/";

    static JSONObject start(String topic, String asset, boolean share, long time) throws JSONException {
        String id = UUID.randomUUID().toString();
        return new JSONObject().put("id",id).put("profile",id).put("asset_id",asset)
                .put("started",time).put("ended",time).put("topic",topic)
                .put("event","register").put("share",share).put("sequence",1);
    }

    static JSONObject next(JSONObject profile, String action, long time) throws JSONException {
        JSONObject e = new JSONObject();
        for (String k : new String[]{"profile","asset_id","topic","share"}) e.put(k,profile.get(k));
        return e.put("id",UUID.randomUUID().toString()).put("event",action)
                .put("started",time).put("ended",time);
    }

    static List<JSONObject> read(SQLiteDatabase db, String topic) throws JSONException {
        List<JSONObject> events = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT name,row FROM receipt WHERE name GLOB ? OR name GLOB ? ORDER BY rowid",
                new String[]{PREFIX+"*",LOCAL+"*"})) {
            while (c.moveToNext()) {
                JSONObject e = new JSONObject(c.getString(1));
                if (topic.equals(e.optString("topic"))) {
                    if (!c.getString(0).equals(key(e))) throw new JSONException("Review reference mismatch");
                    events.add(e);
                }
            }
        }
        return events;
    }

    static String key(JSONObject e) throws JSONException {
        return (e.getBoolean("share") ? PREFIX : LOCAL) + e.getString("id");
    }

    // Separate privacy boundary at the sender. The sync reader never selects
    // full review rows, even for an approved profile. Reuse the same event ID.
    static JSONObject station(JSONObject e) throws JSONException {
        if (!e.getBoolean("share") || !Arrays.asList("camera","range").contains(e.getString("topic")))
            throw new JSONException("Review is private");
        JSONObject out=new JSONObject();
        for (String key:new String[]{"id","profile","asset_id","started","ended","topic","event","share",
                "sequence","target","also","model","source","protocol","address","role","link","digest",
                "measured","state","band","rssi_dbm","revision","receiver","mode","path","begin",
                "index","metres","duration_s","n","occupied","gap_ms","q1","q3","median","clean"})
            if (e.has(key)) out.put(key,e.get(key));
        return out;
    }

    static void append(SQLiteDatabase db, JSONObject event, int count) throws JSONException {
        if (!db.inTransaction()) throw new IllegalStateException("Transaction required");
        event.put("sequence",count+1);
        db.execSQL("INSERT INTO receipt(name,row) VALUES(?,?)",new Object[]{key(event),event.toString()});
        if (event.getBoolean("share"))
            db.execSQL("INSERT INTO receipt(name,row) VALUES(?,?)",
                    new Object[]{STATION+event.getString("id"),station(event).toString()});
    }

    static List<JSONObject> group(List<JSONObject> events, String profile) {
        List<JSONObject> items = new ArrayList<>();
        for (JSONObject e : events) if (profile.equals(e.optString("profile"))) items.add(e);
        items.sort(Comparator.comparingInt(e -> e.optInt("sequence")));
        return items;
    }

    static List<JSONObject> active(List<JSONObject> items) {
        Set<String> withdrawn = new HashSet<>();
        for (JSONObject e:items)
            if ("withdraw".equals(e.optString("event"))) { withdrawn.add(e.optString("target")); if ("range".equals(e.optString("topic")) && e.has("also")) withdrawn.add(e.optString("also")); }
        List<JSONObject> kept = new ArrayList<>();
        for (JSONObject e:items)
            if (!withdrawn.contains(e.optString("id")) && !"withdraw".equals(e.optString("event"))) kept.add(e);
        return kept;
    }

    static boolean verified(SQLiteDatabase db, String asset, String protocol, String address) {
        try (Cursor c = db.rawQuery("SELECT 1 FROM asset_identity i WHERE i.asset_id=? AND i.protocol=?"
                + " AND i.addr=? AND i.confidence='verified' AND NOT EXISTS (SELECT 1 FROM receipt"
                + " WHERE name='inventory-dispute/'||i.protocol||'/'||i.addr||'/'||i.asset_id)",
                new String[]{asset, protocol, address})) {
            return c.moveToFirst();
        }
    }

    static String age(long when, long now) {
        long elapsed = (now-when)/1000;
        if (when <= 0 || now < when) return "check timestamp";
        return (elapsed < 60 ? elapsed+" s" : elapsed < 3600 ? elapsed/60+" min" :
                elapsed < 86400 ? elapsed/3600+" h" : elapsed/86400+" days") + " ago";
    }
}
