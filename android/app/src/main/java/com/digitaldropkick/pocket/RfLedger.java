package com.digitaldropkick.pocket;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;

import org.json.*;

import java.util.*;

final class RfLedger extends SQLiteOpenHelper {
    final Context application;
    final boolean demo;
    private final boolean memoryOnly;

    RfLedger(Context c, boolean demo) {
        this(c, demo, false);
    }

    RfLedger(Context c, boolean demo, boolean memoryOnly) {
        super(c, memoryOnly ? null : demo ? "rf-training-v1.db" : "rf-field-v1.db", null, 13);
        this.application = c.getApplicationContext();
        this.demo = demo;
        this.memoryOnly = memoryOnly;
        if (!memoryOnly) setWriteAheadLoggingEnabled(true);
    }

    @Override
    public void onOpen(SQLiteDatabase db) {
        super.onOpen(db);
        if (!memoryOnly) {
            InventoryBatch.restoreDisputeIndex(db);
            // Apply once on an existing field installation. A transient or demo database stays isolated.
            if (!demo && !db.isReadOnly() && !db.inTransaction()) {
                try {
                    CanonicalSites.prepare(db);
                    CanonicalSites.rememberSelection(application,db);
                }
                catch (JSONException e) { throw new IllegalStateException("Site history could not be reconciled", e); }
            }
        }
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        // Multiple components may open the same file during launch. SQLiteOpenHelper can read
        // user_version before waiting for a different helper's migration transaction.
        if (db.getVersion() == 13) return;
        db.execSQL(
                "CREATE TABLE observation(src TEXT NOT NULL,k TEXT NOT NULL,identity TEXT NOT"
                        + " NULL,t INTEGER NOT NULL,row TEXT NOT NULL,PRIMARY KEY(src,k))");
        db.execSQL("CREATE INDEX by_time ON observation(t DESC)");
        db.execSQL("CREATE INDEX by_identity ON observation(identity,t)");
        db.execSQL("CREATE TABLE receipt(name TEXT PRIMARY KEY,row TEXT NOT NULL)");
        db.execSQL(
                "CREATE TABLE snapshot(id TEXT PRIMARY KEY,t INTEGER NOT NULL,row TEXT NOT NULL)");
        createRuns(db);
        createFieldTables(db);
        createAcknowledgements(db);
        AssetRegistry.create(db);
        LiveRegistry.create(db);
        createEnvironment(db);
        addRadioAddress(db);
        createOperational(db);
        createFieldEvidence(db);
        createFrequencyEvidence(db);
        if (!memoryOnly) AnalysisExport.create(db);
    }

    private void createRuns(SQLiteDatabase db) {
        db.execSQL(
                "CREATE TABLE field_run(id TEXT PRIMARY KEY,started INTEGER,duration"
                        + " INTEGER,sources TEXT,state TEXT,ended INTEGER,measured INTEGER)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int a, int b) {
        a = db.getVersion(); // Recheck while holding the framework's migration transaction.
        if (a == b) return;
        if (a < 1 || a > 12 || b != 13) throw new IllegalStateException("Unknown schema");
        if (a < 7) upgradeSeven(db, a);
        if (a < 8) createEnvironment(db);
        if (a < 9) addRadioAddress(db);
        if (a < 10) createOperational(db);
        if (a < 11) createFieldEvidence(db);
        if (a < 12) createFrequencyEvidence(db);
        AnalysisExport.create(db);
    }

    private static void createFrequencyEvidence(SQLiteDatabase db) {
        db.execSQL("CREATE INDEX field_ended ON field_run(ended DESC,id)");
        db.execSQL("CREATE INDEX receiver_ended ON receiver_run(ended DESC,id)");
        db.execSQL("CREATE TABLE site_wifi_frequency(ref INTEGER NOT NULL,addr TEXT NOT NULL,"
                + "observed INTEGER NOT NULL,mhz INTEGER NOT NULL,PRIMARY KEY(ref,addr,observed,mhz))");
    }

    private static void createFieldEvidence(SQLiteDatabase db) {
        db.execSQL(
                "CREATE TABLE snapshot_member(snapshot_id TEXT NOT NULL,identity TEXT NOT NULL,"
                        + "first_in_window INTEGER NOT NULL,PRIMARY KEY(snapshot_id,identity))");
        db.execSQL(
                "CREATE TABLE site_survey(ref INTEGER NOT NULL,sid TEXT NOT NULL,"
                        + "linked_at INTEGER NOT NULL,PRIMARY KEY(ref,sid))");
    }

    private void createOperational(SQLiteDatabase db) {
        db.execSQL(
                "CREATE TABLE site_edit(id INTEGER PRIMARY KEY,ref INTEGER NOT NULL,t INTEGER NOT"
                    + " NULL,body TEXT NOT NULL,undone INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX site_edit_by_ref ON site_edit(ref,id)");
        db.execSQL(
                "CREATE TABLE mesh_node(receiver TEXT NOT NULL,node TEXT NOT NULL,long_name"
                    + " TEXT,short_name TEXT,updated INTEGER NOT NULL,source TEXT NOT NULL,PRIMARY"
                    + " KEY(receiver,node))");
    }

    private void addRadioAddress(SQLiteDatabase db) {
        db.execSQL("ALTER TABLE observation ADD COLUMN radio_addr TEXT NOT NULL DEFAULT ''");
        // Earlier versions indexed each measurement as source|address|site|frequency.
        db.execSQL(
                "UPDATE observation SET"
                    + " radio_addr=upper(substr(substr(identity,length(src)+2),1,instr(substr(identity,length(src)+2),'|')-1))");
        db.execSQL("CREATE INDEX observations_by_radio ON observation(src,radio_addr,t)");
    }

    private void createEnvironment(SQLiteDatabase db) {
        db.execSQL(
                "CREATE TABLE site_revision(id INTEGER PRIMARY KEY,ref INTEGER NOT NULL,t INTEGER"
                    + " NOT NULL,body TEXT NOT NULL)");
        db.execSQL("CREATE INDEX site_revision_by_ref ON site_revision(ref,t)");
        db.execSQL("CREATE TABLE site_note(ref INTEGER PRIMARY KEY,note TEXT NOT NULL)");
        db.execSQL(
                "CREATE TABLE write_health(sid TEXT PRIMARY KEY,received INTEGER NOT NULL,inserted"
                    + " INTEGER NOT NULL,duplicates INTEGER NOT NULL,failed INTEGER NOT NULL)");
    }

    private void upgradeSeven(SQLiteDatabase db, int a) {
        if (a == 6) {
            db.execSQL(
                    "ALTER TABLE familiar_identity ADD COLUMN relationship TEXT NOT NULL DEFAULT"
                        + " 'Familiar'");
            db.execSQL("ALTER TABLE familiar_identity ADD COLUMN label TEXT NOT NULL DEFAULT ''");
            return;
        }
        if (a == 1) createRuns(db);
        if (a < 3) createFieldTables(db);
        if (a < 4) {
            createAcknowledgements(db);
            db.execSQL("UPDATE field_run SET state='interrupted' WHERE state='collecting'");
        }
        if (a < 5) AssetRegistry.create(db);
        LiveRegistry.create(db);
        try (Cursor c = db.rawQuery("SELECT row FROM receipt WHERE name='site'", null)) {
            if (c.moveToFirst()) {
                try {
                    LiveRegistry.remember(db, new JSONObject(c.getString(0)));
                } catch (JSONException invalid) {
                    /* The existing receipt is preserved. */
                }
            }
        }
    }

    private void createAcknowledgements(SQLiteDatabase sql) {
        sql.execSQL(
                "CREATE TABLE sync_ack(id TEXT PRIMARY KEY,station TEXT NOT NULL,verified INTEGER"
                        + " NOT NULL,key_sha TEXT NOT NULL,receipt TEXT NOT NULL)");
    }

    void acceptAck(JSONObject ack, java.security.PublicKey key) throws Exception {
        String id = ack.getString("session");
        SQLiteDatabase sql = getWritableDatabase();
        sql.beginTransaction();
        try (Cursor c =
                sql.rawQuery(
                        "SELECT sha FROM export_job WHERE id=? AND state IN"
                                + " ('exported','synchronized')",
                        new String[] {id})) {
            if (!c.moveToFirst())
                throw new java.security.GeneralSecurityException("No verified local export");
            SyncReceipt.verify(ack, id, c.getString(0), key, System.currentTimeMillis() / 1000);
            sql.execSQL(
                    "INSERT OR IGNORE INTO sync_ack VALUES(?,?,?,?,?)",
                    new Object[] {
                        id,
                        ack.getString("station"),
                        ack.getLong("verified_at"),
                        SyncReceipt.fingerprint(key),
                        ack.toString()
                    });
            sql.execSQL("UPDATE export_job SET state='synchronized' WHERE id=?", new Object[] {id});
            sql.setTransactionSuccessful();
        } finally {
            sql.endTransaction();
        }
    }

    private void createFieldTables(SQLiteDatabase sql) {
        sql.execSQL(
                "CREATE TABLE receiver_run(id TEXT PRIMARY KEY,started INTEGER NOT NULL,ended"
                        + " INTEGER,body TEXT NOT NULL)");
        sql.execSQL(
                "CREATE TABLE session_event(seq INTEGER PRIMARY KEY,sid TEXT NOT NULL,kind TEXT NOT"
                        + " NULL,t INTEGER NOT NULL,row TEXT NOT NULL)");
        sql.execSQL("CREATE INDEX by_run_event ON session_event(sid,kind,seq)");
        sql.execSQL(
                "CREATE TABLE export_job(id TEXT PRIMARY KEY,kind TEXT NOT NULL,target TEXT NOT"
                    + " NULL,state TEXT NOT NULL DEFAULT 'pending',uri TEXT NOT NULL DEFAULT '',sha"
                    + " TEXT NOT NULL DEFAULT '',detail TEXT NOT NULL DEFAULT '',updated INTEGER"
                    + " NOT NULL,staging TEXT NOT NULL DEFAULT '')");
        sql.execSQL("CREATE TABLE identity_note(identity TEXT PRIMARY KEY,label TEXT NOT NULL)");
        sql.execSQL(
                "CREATE TABLE proximity(identity TEXT NOT NULL,metres INTEGER NOT NULL,rssi REAL"
                        + " NOT NULL,spread REAL NOT NULL,n INTEGER NOT NULL,at INTEGER NOT"
                        + " NULL,PRIMARY KEY(identity,metres))");
        for (String column :
                new String[] {
                    "sid TEXT DEFAULT ''",
                    "category TEXT DEFAULT ''",
                    "nickname TEXT DEFAULT ''",
                    "signal REAL",
                    "screen INTEGER DEFAULT 0"
                }) sql.execSQL("ALTER TABLE observation ADD COLUMN " + column);
        long last = 0;
        for (; ; ) {
            int n = 0;
            try (Cursor c =
                    sql.rawQuery(
                            "SELECT rowid,row FROM observation WHERE rowid>? ORDER BY rowid LIMIT"
                                    + " 256",
                            new String[] {Long.toString(last)})) {
                while (c.moveToNext()) {
                    last = c.getLong(0);
                    n++;
                    try {
                        ContentValues v = new ContentValues();
                        indexValues(v, new JSONObject(c.getString(1)));
                        sql.update("observation", v, "rowid=?", new String[] {Long.toString(last)});
                    } catch (JSONException ignored) {
                        /* Retain an unreadable legacy row verbatim. */
                    }
                }
            }
            if (n < 256) break;
        }
        sql.execSQL("CREATE INDEX observations_by_session ON observation(sid,t)");
    }

    long journal(String sid, String kind, long at, JSONObject value) {
        ContentValues v = new ContentValues();
        v.put("sid", sid);
        v.put("kind", kind);
        v.put("t", at);
        v.put("row", value.toString());
        return getWritableDatabase().insertOrThrow("session_event", null, v);
    }

    void receiver(JSONObject value) throws JSONException {
        ContentValues v = new ContentValues();
        v.put("id", value.getString("id"));
        v.put("started", RfEvidence.ms(value, "started"));
        v.put("body", value.toString());
        if (value.isNull("ended")) v.putNull("ended");
        else v.put("ended", RfEvidence.ms(value, "ended"));
        getWritableDatabase()
                .insertWithOnConflict("receiver_run", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    JSONArray queryJson(String sql, String... args) throws JSONException {
        JSONArray results = new JSONArray();
        try (Cursor c = getReadableDatabase().rawQuery(sql, args)) {
            while (c.moveToNext()) results.put(new JSONObject(c.getString(0)));
        }
        return results;
    }

    JSONObject receiverFeed() throws JSONException {
        JSONArray sessions =
                queryJson("SELECT body FROM receiver_run ORDER BY started DESC LIMIT 32");
        if (sessions.length() == 0) return null;
        JSONObject s = sessions.getJSONObject(0),
                feed = new JSONObject().put("session", s).put("history", sessions);
        String sid = s.getString("id");
        for (String[] item :
                new String[][] {
                    {"packet", "packets", "96"},
                    {"fix", "fixes", "512"},
                    {"receipt", "receipts", "12"}
                }) {
            JSONArray rows = new JSONArray();
            try (Cursor c =
                    getReadableDatabase()
                            .rawQuery(
                                    "SELECT row,seq FROM session_event WHERE sid=? AND kind=? ORDER"
                                            + " BY seq DESC LIMIT "
                                            + item[2],
                                    new String[] {sid, item[0]})) {
                while (c.moveToNext())
                    rows.put(new JSONObject(c.getString(0)).put("seq", c.getLong(1)));
            }
            feed.put(item[1], rows);
        }
        return feed.put("usb_health", s.optJSONObject("usb_health"));
    }

    void startRun(String id, long started, int duration, String sources) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {

            db.execSQL(
                    "INSERT OR IGNORE INTO field_run VALUES(?,?,?,?,'collecting',NULL,0)",
                    new Object[] {id, started, duration, sources});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    void endRun(String id, String state, int samples, long ended) {
        getWritableDatabase()
                .execSQL(
                        "UPDATE field_run SET state=?,ended=?,measured=? WHERE id=? AND"
                                + " state='collecting'",
                        new Object[] {state, ended, samples, id});
    }

    void finishSource(String id, String source, long ended, String state, String detail)
            throws JSONException {
        int measured = 0;
        try (Cursor c =
                getReadableDatabase()
                        .rawQuery(
                                "SELECT count(*) FROM observation WHERE sid=? AND category IN"
                                        + " ('advertisement','platform_update','classic_response')",
                                new String[] {id})) {
            if (c.moveToFirst()) measured = c.getInt(0);
        }
        String outcome = state.equals("complete") && measured == 0 ? "insufficient" : state;
        JSONObject accounting = null;
        try (Cursor c =
                getReadableDatabase()
                        .rawQuery(
                                "SELECT received,inserted,duplicates,failed FROM write_health WHERE"
                                    + " sid=?",
                                new String[] {id})) {
            if (c.moveToFirst()) {
                accounting = columns(c);
                if (c.getLong(3) > 0) outcome = "partial";
            }
        }
        endRun(id, outcome, measured, ended);
        SurveyLocation.complete(this,id,"complete".equals(outcome) && measured>0);
        receipt(
                source,
                new JSONObject()
                        .put("session", id)
                        .put("state", outcome)
                        .put("write_health", accounting)
                        .put("at", ended)
                        .put("detail", measured + " verified rows · " + detail));
    }

    JSONArray inventory(String term, int page, String src, long now, int metres)
            throws JSONException {
        String q =
                "WITH grouped AS (SELECT identity,min(t) first,max(t) last,count(*) n FROM"
                    + " observation WHERE (?='' OR src=?) GROUP BY identity) SELECT"
                    + " o.row,g.first,g.last,g.n,coalesce(k.label,''),p.rssi,p.spread FROM grouped"
                    + " g JOIN observation o ON o.rowid=(SELECT a.rowid FROM observation a WHERE"
                    + " a.identity=g.identity ORDER BY a.t DESC,a.rowid DESC LIMIT 1) LEFT JOIN"
                    + " identity_note k ON k.identity=g.identity LEFT JOIN proximity p ON"
                    + " p.identity=g.identity AND p.metres=? WHERE instr(lower(g.identity||'"
                    + " '||coalesce(k.label,'')||' '||o.nickname),lower(?))>0 ORDER BY g.last"
                    + " DESC,g.identity LIMIT 26 OFFSET ?";
        JSONArray out = new JSONArray();
        String activeId = "";
        long began = 0;
        boolean continuous = false;
        try (Cursor c =
                getReadableDatabase()
                        .rawQuery(
                                "SELECT id,started FROM field_run WHERE sources=? AND"
                                        + " state='collecting' ORDER BY started DESC LIMIT 1",
                                new String[] {RfEvidence.BLE})) {
            if (c.moveToFirst()) {
                activeId = c.getString(0);
                began = c.getLong(1);
            }
        }
        if (!activeId.isEmpty()) {
            try (Cursor c =
                    getReadableDatabase()
                            .rawQuery(
                                    "SELECT count(DISTINCT ((t-?)/15000)),count(DISTINCT"
                                        + " coalesce(screen,0)) FROM observation WHERE src=? AND"
                                        + " t>=? AND t<? AND sid=?",
                                    new String[] {
                                        Long.toString(now - 60000),
                                        RfEvidence.BLE,
                                        Long.toString(now - 60000),
                                        Long.toString(now),
                                        activeId
                                    })) {
                if (c.moveToFirst()) continuous = c.getInt(0) == 4 && c.getInt(1) == 1;
            }
        }
        try (Cursor c =
                getReadableDatabase()
                        .rawQuery(
                                q,
                                new String[] {
                                    src,
                                    src,
                                    Integer.toString(metres),
                                    term,
                                    Integer.toString(page * 25)
                                })) {
            while (c.moveToNext()) {
                JSONObject e =
                        new JSONObject(c.getString(0))
                                .put("first", c.getLong(1))
                                .put("last", c.getLong(2))
                                .put("total", c.getInt(3))
                                .put("label", c.getString(4));
                if (!c.isNull(5))
                    e.put("boundary_dbm", c.getDouble(5)).put("boundary_spread", c.getDouble(6));
                if (e.optString("src").equals(RfEvidence.BLE)) {
                    if (!activeId.isEmpty() && activeId.equals(e.optString("session"))) {
                        if (continuous && e.optLong("last") < now - 60000)
                            e.put("presence", "No longer observed during 60 s of scan coverage");
                        else if (e.optLong("first") >= began) e.put("presence", "New this session");
                    }
                    List<Double> samples = samples(e, now);
                    e.put(
                            "proximity",
                            Advertisement.perimeter(
                                    samples,
                                    e.optDouble("boundary_dbm"),
                                    e.optDouble("boundary_spread", 0)));
                }
                out.put(e);
            }
        }
        return out;
    }

    String perimeterSummary(long now, int metres) throws JSONException {
        int near = 0, far = 0, overlap = 0, unknown = 0;
        String q =
                "SELECT o.row,p.rssi,p.spread FROM observation o LEFT JOIN proximity p ON"
                    + " p.identity=o.identity AND metres=? WHERE o.src=? AND o.t BETWEEN ? AND ?"
                    + " AND o.rowid=(SELECT a.rowid FROM observation a WHERE a.identity=o.identity"
                    + " ORDER BY a.t DESC,a.rowid DESC LIMIT 1)";
        try (Cursor c =
                getReadableDatabase()
                        .rawQuery(
                                q,
                                new String[] {
                                    Integer.toString(metres),
                                    RfEvidence.BLE,
                                    Long.toString(now - 30000),
                                    Long.toString(now)
                                })) {
            while (c.moveToNext()) {
                if (c.isNull(1)) {
                    unknown++;
                    continue;
                }
                String result =
                        Advertisement.perimeter(
                                samples(new JSONObject(c.getString(0)), now),
                                c.getDouble(1),
                                c.getDouble(2));
                if (result.startsWith("Stronger")) near++;
                else if (result.startsWith("Weaker")) far++;
                else if (result.startsWith("Boundary")) overlap++;
                else unknown++;
            }
        }
        return near
                + " likely inside · "
                + overlap
                + " overlap · "
                + far
                + " likely outside · "
                + unknown
                + " uncertain. Advertising identities over 30 s; per-identity calibration.";
    }

    boolean calibrationWindow(JSONObject e, long now) {
        String sql =
                "SELECT min(o.t),max(o.t) FROM observation o JOIN field_run f ON f.id=o.sid WHERE"
                    + " f.state='collecting' AND o.identity=? AND o.sid=? AND o.signal IS NOT NULL"
                    + " AND o.t BETWEEN ? AND ?";
        try (Cursor c =
                getReadableDatabase()
                        .rawQuery(
                                sql,
                                new String[] {
                                    RfEvidence.addressKey(e),
                                    e.optString("session"),
                                    Long.toString(now - 30000),
                                    Long.toString(now)
                                })) {
            return c.moveToFirst()
                    && !c.isNull(0)
                    && c.getLong(1) - c.getLong(0) >= 3000
                    && now - c.getLong(1) <= 5000;
        }
    }

    List<Double> samples(JSONObject e, long now) {
        List<Double> values = new ArrayList<>();
        try (Cursor c =
                getReadableDatabase()
                        .rawQuery(
                                "SELECT signal FROM observation WHERE identity=? AND t BETWEEN ?"
                                    + " AND ? AND sid=? AND category='advertisement' AND signal IS"
                                    + " NOT NULL ORDER BY t DESC LIMIT 128",
                                new String[] {
                                    RfEvidence.addressKey(e),
                                    Long.toString(now - 30000),
                                    Long.toString(now),
                                    e.optString("session")
                                })) {
            while (c.moveToNext()) values.add(c.getDouble(0));
        }
        return values;
    }

    List<JSONObject> identityHistory(JSONObject e) throws JSONException {
        JSONArray a =
                queryJson(
                        "SELECT row FROM observation WHERE identity=? ORDER BY t DESC,rowid DESC LIMIT 256",
                        RfEvidence.addressKey(e));
        List<JSONObject> out = new ArrayList<>();
        String receiver = SignalHistory.receiver(e);
        for (int i = 0; i < a.length(); i++) {
            JSONObject row = a.getJSONObject(i);
            if (receiver.equals(SignalHistory.receiver(row))) out.add(row);
        }
        return out;
    }

    // A held selection is the upper bound, even while the collector appends another frame.
    // If the selected row has been evicted, exclude all ambiguous same-millisecond siblings.
    static final String BEFORE_SELECTION =
            "SELECT row FROM observation WHERE identity=? AND t BETWEEN ? AND ?"
                    + " AND (t<? OR rowid<(SELECT rowid FROM observation WHERE src=? AND k=? AND t=?))"
                    + " AND sid=? AND category=? AND category IN " + ObservationWindow.MEASURED
                    + " ORDER BY t DESC,rowid DESC LIMIT " + SignalReading.LIMIT;

    List<JSONObject> earlierMeasurements(JSONObject selected) throws JSONException {
        String at = Long.toString(selected.getLong("at"));
        JSONArray rows =
                queryJson(
                        BEFORE_SELECTION,
                        RfEvidence.addressKey(selected),
                        Long.toString(selected.getLong("at") - RfEvidence.WINDOW),
                        at,
                        at,
                        selected.getString("src"),
                        selected.optString("key"),
                        at,
                        selected.optString("session"),
                        selected.optString("class"));
        List<JSONObject> out = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) out.add(rows.getJSONObject(i));
        return out;
    }

    static void indexValues(ContentValues v, JSONObject e) {
        v.put("sid", e.optString("session"));
        v.put("category", e.optString("class"));
        v.put("nickname", e.optString("name"));
        v.put("screen", e.optBoolean("screen_off") ? 1 : 0);
        if (e.has("rssi") && RfEvidence.signal(e.optString("src"), e.optDouble("rssi")))
            v.put("signal", e.optDouble("rssi"));
        else v.putNull("signal");
    }

    static JSONObject columns(Cursor c) throws JSONException {
        JSONObject value = new JSONObject();
        for (int i = 0; i < c.getColumnCount(); i++) {
            if (c.isNull(i)) continue;
            if (c.getType(i) == Cursor.FIELD_TYPE_INTEGER)
                value.put(c.getColumnName(i), c.getLong(i));
            else value.put(c.getColumnName(i), c.getString(i));
        }
        return value;
    }

    JSONArray exportJobs() throws JSONException {
        JSONArray out = new JSONArray();
        try (Cursor c =
                getReadableDatabase()
                        .rawQuery(
                                "SELECT e.id,e.state,e.sha AS"
                                    + " sha256,e.detail,e.uri,e.target,coalesce(a.station,'unconfirmed')"
                                    + " AS remote,a.verified AS remote_verified_at,a.key_sha FROM"
                                    + " export_job e LEFT JOIN sync_ack a ON a.id=e.id ORDER BY"
                                    + " updated DESC LIMIT 20",
                                null)) {
            while (c.moveToNext()) out.put(columns(c));
        }
        return out;
    }

    boolean add(JSONObject e) throws JSONException {
        if (!e.has("ingested_at")) e.put("ingested_at", System.currentTimeMillis());
        if (!e.has("radio_identity")) e.put("radio_identity", ObservationWindow.identity(e));
        if (!e.has("raw_ref")) e.put("raw_ref", e.getString("key"));
        if (!e.has("provenance"))
            e.put("provenance", e.optString("src") + " / " + e.optString("class"));
        if (!e.has("address_role")) {
            String proto = AssetRegistry.protocol(e.optString("src"));
            e.put(
                    "address_role",
                    proto.equals("wifi")
                            ? "access point BSSID"
                            : proto.equals("lora")
                                    ? "packet origin node"
                                    : proto.equals("ble")
                                            ? "advertising identity"
                                            : proto.equals("classic")
                                                    ? "Classic discovery address"
                                                    : "local adapter or profile event");
            if (proto.equals("ble") && !e.has("address_type")) e.put("address_type", "unknown");
        }
        ContentValues v = new ContentValues();
        indexValues(v, e);
        v.put("src", e.getString("src"));
        v.put("radio_addr", e.getString("addr").toUpperCase(Locale.ROOT));
        v.put("k", e.getString("key"));
        v.put("identity", RfEvidence.addressKey(e));
        v.put("t", e.getLong("at"));
        v.put("row", e.toString());
        boolean added =
                getWritableDatabase()
                                .insertWithOnConflict(
                                        "observation", null, v, SQLiteDatabase.CONFLICT_IGNORE)
                        != -1;
        if (!added
                && android.database.DatabaseUtils.longForQuery(
                                getReadableDatabase(),
                                "SELECT count(*) FROM observation WHERE src=? AND k=?",
                                new String[] {e.getString("src"), e.getString("key")})
                        != 1)
            throw new SQLiteException("Observation was rejected without a duplicate key");
        if (added) RadarUpdates.changed();
        return added;
    }

    boolean promote(JSONObject row) throws JSONException {
        if (!memoryOnly || !row.optBoolean("saved_frame")) return false;
        String[] key = {row.getString("src"),row.getString("key")};
        SQLiteDatabase db = getWritableDatabase();
        try (Cursor c = db.rawQuery("SELECT row FROM observation WHERE src=? AND k=?",key)) {
            if (!c.moveToFirst()) return false;
            JSONObject prior = new JSONObject(c.getString(0));
            if (prior.optBoolean("saved_frame") ||
                    !prior.optString("addr").equalsIgnoreCase(row.optString("addr")) ||
                    !prior.optString("class").equals(row.optString("class"))) return false;
        }
        ContentValues v = new ContentValues();
        indexValues(v,row);
        v.put("row",row.toString());
        v.put("t",row.getLong("at"));
        return db.update("observation",v,"src=? AND k=?",key)==1;
    }

    void receipt(String key, JSONObject obj) {
        if ("site".equals(key)) LiveRegistry.remember(getWritableDatabase(), obj);
        ContentValues v = new ContentValues();
        v.put("name", key);
        v.put("row", obj.toString());
        getWritableDatabase()
                .insertWithOnConflict("receipt", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    JSONObject observationHealth() throws JSONException {
        JSONObject h = new JSONObject();
        try (Cursor c =
                getReadableDatabase()
                        .rawQuery(
                                "SELECT name,row FROM receipt WHERE name IN ('Bluetooth"
                                    + " LE','Android Wi-Fi','Bluetooth Classic','Native"
                                    + " Wi-Fi','LoRa','beacon-stream','recovery','journal_fault')",
                                null)) {
            while (c.moveToNext()) h.put(c.getString(0), new JSONObject(c.getString(1)));
        }
        JSONObject external = h.optJSONObject(RfEvidence.LORA);
        JSONObject session = null, fix = null;
        try (Cursor c =
                getReadableDatabase()
                        .rawQuery(
                                "SELECT body FROM receiver_run ORDER BY started DESC LIMIT 1",
                                null)) {
            if (c.moveToFirst()) session = new JSONObject(c.getString(0));
        }
        if (session != null
                && (external == null
                        || RfEvidence.ms(session, "heartbeat") >= external.optLong("at"))) {
            String sid = session.getString("id");
            JSONObject source =
                    new JSONObject()
                            .put("at", RfEvidence.ms(session, "heartbeat"))
                            .put("native", true)
                            .put("session", sid)
                            .put(
                                    "state",
                                    session.optBoolean("radio", true)
                                            ? session.optString("state")
                                            : "gps_only")
                            .put("detail", session.optString("detail"))
                            .put("packets", session.optLong("packets"))
                            .put("usb_health", session.optJSONObject("usb_health"));
            h.put(RfEvidence.LORA, source);
            if (session.optInt("gps") == 1) {
                try (Cursor c =
                        getReadableDatabase()
                                .rawQuery(
                                        "SELECT row FROM session_event WHERE sid=? AND kind='fix' ORDER BY seq DESC LIMIT 1",
                                        new String[] {sid})) {
                    if (c.moveToFirst()) fix = new JSONObject(c.getString(0));
                }
            }
        } else if (external != null) {
            // New writers keep a compact receipt. Older installations still have the original feed.
            JSONObject compact =
                    queryJson("SELECT row FROM receipt WHERE name='mesh-environment'")
                            .optJSONObject(0);
            if (compact == null
                    || compact.optJSONObject("session") == null
                    || !external.optString("session")
                            .equals(compact.optJSONObject("session").optString("id")))
                compact =
                        queryJson("SELECT row FROM receipt WHERE name='lora-feed'")
                                .optJSONObject(0);
            session = compact == null ? null : compact.optJSONObject("session");
            if (session != null && external.optString("session").equals(session.optString("id"))) {
                JSONArray fixes = compact.optJSONArray("fixes");
                if (session.optInt("gps") == 1 && fixes != null) fix = fixes.optJSONObject(0);
            } else session = null;
        }
        if (session != null) {
            JSONObject mesh =
                    new JSONObject()
                            .put("session", session)
                            .put("fixes", new JSONArray())
                            .put("usb_health", session.optJSONObject("usb_health"));
            if (RfEvidence.validFix(fix)) mesh.getJSONArray("fixes").put(fix);
            h.put("lora-feed", mesh);
        }
        return h;
    }

    JSONObject receipts() throws JSONException {
        JSONObject all = new JSONObject();
        try (Cursor c =
                getReadableDatabase()
                        .rawQuery(
                                "SELECT name,row FROM receipt WHERE name NOT LIKE 'beacon-offset/%'"
                                    + " AND name NOT LIKE 'beacon-complete/%' AND name NOT LIKE"
                                    + " 'mesh-archive/%' AND name NOT LIKE 'archive-index/%' AND name NOT LIKE 'inventory-%'",
                                null)) {
            while (c.moveToNext()) all.put(c.getString(0), new JSONObject(c.getString(1)));
        }
        JSONArray sessions = new JSONArray();
        try (Cursor c =
                getReadableDatabase()
                        .rawQuery(
                                "SELECT id,started,duration,sources,state,ended,measured FROM"
                                        + " field_run ORDER BY started DESC LIMIT 32",
                                null)) {
            while (c.moveToNext())
                sessions.put(
                        new JSONObject()
                                .put("id", c.getString(0))
                                .put("started", c.getLong(1))
                                .put("seconds", c.getInt(2))
                                .put("sources", c.getString(3))
                                .put("state", c.getString(4))
                                .put("ended", c.getLong(5))
                                .put("measured", c.getInt(6)));
        }
        JSONObject nativeFeed = receiverFeed();
        if (nativeFeed != null) {
            JSONObject n = nativeFeed.getJSONObject("session");
            JSONObject external = all.optJSONObject("lora-feed");
            JSONArray externalHistory = external == null ? null : external.optJSONArray("history");
            if (externalHistory != null)
                for (int i = 0; i < externalHistory.length(); i++)
                    nativeFeed.getJSONArray("history").put(externalHistory.get(i));
            JSONObject ext = external == null ? null : external.optJSONObject("session");
            if (ext == null || n.optDouble("heartbeat") >= ext.optDouble("heartbeat")) {
                all.put("lora-feed", nativeFeed)
                        .put(
                                RfEvidence.LORA,
                                new JSONObject()
                                        .put("native", true)
                                        .put(
                                                "state",
                                                n.optBoolean("radio", true)
                                                        ? n.getString("state")
                                                        : "gps_only")
                                        .put("session", n.getString("id"))
                                        .put("at", RfEvidence.ms(n, "heartbeat")));
            } else {
                JSONArray h = external.optJSONArray("history");
                if (h != null) {
                    JSONArray nHist =
                            queryJson(
                                    "SELECT body FROM receiver_run ORDER BY started DESC LIMIT 32");
                    for (int i = 0; i < nHist.length(); i++) h.put(nHist.get(i));
                }
            }
        }
        return all.put("android_history", new JSONObject().put("runs", sessions));
    }

    List<JSONObject> latest(long since, int max) throws JSONException {
        ArrayList<JSONObject> rows = new ArrayList<>();
        try (Cursor c =
                getReadableDatabase()
                        .rawQuery(
                                "SELECT o.row,(SELECT MIN(t) FROM observation a WHERE"
                                    + " a.identity=o.identity),coalesce((SELECT label FROM"
                                    + " identity_note WHERE identity=o.identity),'') FROM"
                                    + " observation o WHERE o.t>=? ORDER BY o.t DESC,o.rowid DESC"
                                    + " LIMIT ?",
                                new String[] {Long.toString(since), Integer.toString(max)})) {
            while (c.moveToNext()) {
                JSONObject row = new JSONObject(c.getString(0));
                row.remove("metadata");
                rows.add(row.put("first", c.getLong(1)).put("label", c.getString(2)));
            }
        }
        return rows;
    }

    static JSONObject snapshot(
            List<JSONObject> rows,
            JSONObject health,
            long now,
            boolean demo,
            boolean linked,
            boolean gps,
            boolean clipped)
            throws JSONException {
        JSONObject states = new JSONObject(), hist = new JSONObject(), scopes = new JSONObject();
        JSONArray observations = new JSONArray();
        JSONObject site = health.optJSONObject("site"), lora = health.optJSONObject("lora-feed");
        for (String src : RfEvidence.SOURCES) {
            states.put(src, RfEvidence.state(src, health, rows, now, demo, linked));
            hist.put(src, new JSONArray(Arrays.asList(0, 0, 0, 0)));
        }
        for (JSONObject e : rows) {
            if (!RfEvidence.recent(e.optLong("at"), now, RfEvidence.WINDOW)) continue;
            JSONObject copy = new JSONObject(e.toString());
            copy.remove("fix");
            copy.put("equipment", RfEvidence.provenance(e, site))
                    .put("reference", RfEvidence.baseline(e, site));
            observations.put(copy);
            double r = e.optDouble("rssi");
            if (RfEvidence.localRf(e) && RfEvidence.signal(e.optString("src"), r)) {
                JSONArray bins = hist.getJSONArray(e.getString("src"));
                int b = r < -100 ? 0 : r < -80 ? 1 : r < -60 ? 2 : 3;
                bins.put(b, bins.getInt(b) + 1);
            }
        }
        for (String key : new String[] {"wifi-feed", "collection", "recovery"})
            if (health.has(key)) {
                JSONObject r = health.getJSONObject(key);
                if (key.equals("wifi-feed")) {
                    JSONObject channels = r.optJSONObject("channels"), clean = new JSONObject();
                    if (channels != null)
                        for (Iterator<String> it = channels.keys(); it.hasNext(); ) {
                            String k = it.next();
                            JSONObject ch = channels.getJSONObject(k);
                            clean.put(
                                    k,
                                    new JSONObject()
                                            .put("status", ch.optString("status"))
                                            .put("beacons", ch.optInt("valid_beacons"))
                                            .put("at", RfEvidence.ms(ch, "time"))
                                            .put("total_ap_rows", ch.optInt("total_rows"))
                                            .put(
                                                    "retained_ap_rows",
                                                    ch.optJSONArray("observations") == null
                                                            ? 0
                                                            : ch.optJSONArray("observations")
                                                                    .length()));
                        }
                    scopes.put("native_channels", clean)
                            .put("survey", r.optString("survey"))
                            .put("site", r.optString("site"));
                } else scopes.put(key, r.optString(key.equals("recovery") ? "outcome" : "status"));
            }
        JSONObject session = lora == null ? null : lora.optJSONObject("session");
        if (session != null)
            scopes.put("lora_session", session.optString("id"))
                    .put("lora_session_packet_receipts", session.optInt("packets"))
                    .put("lora_heartbeat_at", RfEvidence.ms(session, "heartbeat"))
                    .put("lora_state", session.optString("state"));
        scopes.put("lora_feed_max_packets", 96)
                .put("native_feed_max_rows_per_channel", 128)
                .put("journal_window_max_rows", 1000);
        JSONObject ref = site == null ? null : site.optJSONObject("comparison");
        JSONObject snap =
                new JSONObject()
                        .put("schema", "dd-pocket-snapshot-v1")
                        .put("id", UUID.randomUUID().toString())
                        .put("at", now)
                        .put("window_ms", RfEvidence.WINDOW)
                        .put("simulated", demo)
                        .put("sources", states)
                        .put("observations", observations)
                        .put("signal_bins", hist)
                        .put("signal_bin_edges_dbm", new JSONArray(Arrays.asList(-100, -80, -60)))
                        .put("coverage", scopes)
                        .put("reference", ref == null ? "" : ref.optString("name"))
                        .put("clipped", clipped);
        JSONArray fixes = lora == null ? null : lora.optJSONArray("fixes");
        JSONObject f = fixes == null ? null : fixes.optJSONObject(0);
        if (gps
                && RfEvidence.validFix(f)
                && RfEvidence.recent(RfEvidence.ms(f, "time"), now, 15000))
            snap.put("receiver_fix", f);
        snap.put("first_seen_ids", new JSONArray(firstSeen(snap)));
        return snap;
    }

    void save(JSONObject snap) throws JSONException {
        ContentValues v = new ContentValues();
        v.put("id", snap.getString("id"));
        v.put("t", snap.getLong("at"));
        v.put("row", snap.toString());
        getWritableDatabase().insertOrThrow("snapshot", null, v);
    }

    List<JSONObject> snapshots(int max) throws JSONException {
        List<JSONObject> out = new ArrayList<>();
        try (Cursor c =
                getReadableDatabase()
                        .rawQuery(
                                "SELECT row FROM snapshot ORDER BY t DESC LIMIT ?",
                                new String[] {Integer.toString(max)})) {
            while (c.moveToNext()) out.add(new JSONObject(c.getString(0)));
        }
        return out;
    }

    static Set<String> firstSeen(JSONObject snap) {
        Set<String> keys = new TreeSet<>();
        JSONArray rows = snap.optJSONArray("observations");
        for (int i = 0; rows != null && i < rows.length(); i++) {
            JSONObject e = rows.optJSONObject(i);
            if (e != null
                    && RfEvidence.localRf(e)
                    && RfEvidence.recent(e.optLong("first"), snap.optLong("at"), RfEvidence.WINDOW))
                keys.add(RfEvidence.addressKey(e));
        }
        return keys;
    }

    static Set<String> members(JSONObject s) {
        Set<String> result = new TreeSet<>();
        JSONArray rows = s.optJSONArray("observations");
        for (int i = 0; rows != null && i < rows.length(); i++) {
            JSONObject e = rows.optJSONObject(i);
            if (e != null && RfEvidence.localRf(e)) result.add(RfEvidence.addressKey(e));
        }
        return result;
    }
}
