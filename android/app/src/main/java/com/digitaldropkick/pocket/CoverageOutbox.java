package com.digitaldropkick.pocket;

import android.content.SharedPreferences;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.json.JSONException;
import org.json.JSONObject;

/** Durable handoff only for sparse recorder state changes. Never stores radio observations. */
final class CoverageOutbox {
    private static final String PREFIX = "pendingCoverage/";
    private static final int LIMIT = 64;
    private final SharedPreferences prefs;
    private final RfLedger db;

    CoverageOutbox(SharedPreferences prefs, RfLedger db) {
        this.prefs = prefs;
        this.db = db;
    }

    static JSONObject event(String source, String detail, long wall, long tick) throws JSONException {
        return new JSONObject().put("state","coverage").put("detail",detail).put("source",source)
                .put("at",wall).put("elapsed_ms",tick).put("receipt_id",UUID.randomUUID().toString());
    }

    /** Called before the worker receives the transition. A full outbox never evicts prior evidence. */
    String enqueue(String sid, JSONObject event) throws JSONException {
        if (pending("").size() >= LIMIT) return "";
        String key = PREFIX + sid + "/" + event.getLong("at") + "-" + event.getString("receipt_id");
        prefs.edit().putString(key, event.toString()).apply();
        return key;
    }

    private List<String> pending(String sid) {
        String prefix = PREFIX + (sid.isEmpty() ? "" : sid + "/");
        List<String> keys = new ArrayList<>();
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet())
            if (entry.getKey().startsWith(prefix)) keys.add(entry.getKey());
        Collections.sort(keys);
        return keys;
    }

    /** Called only on the journal worker. The prior insert may have committed before process death. */
    void deliver(String key) throws JSONException {
        String text = prefs.getString(key, "");
        if (text.isEmpty()) return;
        String sid = key.substring(PREFIX.length(), key.lastIndexOf('/'));
        JSONObject event = new JSONObject(text);
        SQLiteDatabase sql = db.getWritableDatabase();
        sql.beginTransactionNonExclusive();
        try {
            insertOnce(db, sid, event);
            sql.setTransactionSuccessful();
        } finally {
            sql.endTransaction();
        }
        prefs.edit().remove(key).apply();
    }

    static void insertOnce(RfLedger db, String sid, JSONObject event) throws JSONException {
        long at = event.getLong("at");
        if (DatabaseUtils.longForQuery(db.getWritableDatabase(),
                "SELECT count(*) FROM session_event WHERE sid=? AND kind='receipt' AND t=? AND instr(row,?)>0",
                new String[]{sid, Long.toString(at), event.getString("receipt_id")}) == 0)
            db.journal(sid, "receipt", at, event);
    }

    boolean retry(String sid) {
        boolean complete = true;
        for (String key : pending(sid)) {
            try {
                deliver(key);
            } catch (RuntimeException | JSONException unavailable) {
                complete = false;
            }
        }
        return complete;
    }
}
