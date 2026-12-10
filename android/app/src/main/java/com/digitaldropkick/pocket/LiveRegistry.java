package com.digitaldropkick.pocket;

import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;

import org.json.*;

import java.util.*;

/** Explicit operator expectations. The linked native survey/reference is always read-only. */
final class LiveRegistry {
    static final String[] RELATIONSHIPS = {
        "Familiar", "My device", "Family device", "Device I manage"
    };

    static void create(SQLiteDatabase db) {
        db.execSQL(
                "CREATE TABLE familiar_identity(protocol TEXT,addr TEXT,relationship TEXT NOT NULL DEFAULT 'Familiar',"
                        + "label TEXT NOT NULL DEFAULT '',PRIMARY"
                        + " KEY(protocol,addr))");
        db.execSQL(
                "CREATE TABLE site_reference(id INTEGER PRIMARY KEY,site TEXT NOT NULL,name TEXT"
                    + " NOT NULL,origin TEXT NOT NULL,UNIQUE(site,name,origin))");
        db.execSQL(
                "CREATE TABLE site_expectation(ref INTEGER NOT NULL,protocol TEXT NOT NULL,addr"
                    + " TEXT NOT NULL,added INTEGER NOT NULL,observed INTEGER NOT NULL,PRIMARY"
                    + " KEY(ref,protocol,addr))");
    }

    static long reference(SQLiteDatabase db, String site, String name, String origin)
            throws JSONException {
        String s = AssetRegistry.text(site, 80, true), n = AssetRegistry.text(name, 80, true);
        db.beginTransaction();
        try {
            JSONObject mapping = CanonicalSites.receipt(db);
            String key = CanonicalSites.historyLocation(s);
            if (mapping != null && "local".equals(origin) && !key.isEmpty()
                    && n.equalsIgnoreCase(CanonicalSites.display(key))) {
                db.setTransactionSuccessful();
                return mapping.getJSONObject("canonical").getLong(key);
            }
            db.execSQL(
                "INSERT OR IGNORE INTO site_reference(site,name,origin) VALUES(?,?,?)",
                new Object[] {s, n, origin});
            long id = DatabaseUtils.longForQuery(
                db,
                "SELECT id FROM site_reference WHERE site=? AND name=? AND origin=?",
                new String[] {s, n, origin});
            long target = CanonicalSites.register(db, mapping, id, s, n, origin);
            db.setTransactionSuccessful();
            return target;
        } finally { db.endTransaction(); }
    }

    static void remember(SQLiteDatabase db, JSONObject receipt) {
        JSONArray refs = receipt.optJSONArray("references");
        for (int i = 0; refs != null && i < refs.length(); i++) {
            if (!(refs.opt(i) instanceof String)) continue;
            try {
                reference(db, receipt.optString("site"), refs.getString(i), "native");
            } catch (JSONException invalid) {
                /* Ignore malformed display names in an external receipt. */
            }
        }
    }

    private static final WeakHashMap<SQLiteDatabase,Map.Entry<Long,Map<String,String>>> groupCache = new WeakHashMap<>();

    static synchronized Map<String,String> locationGroups(SQLiteDatabase db) throws JSONException {
        // Location revisions are immutable and append-only, including undo and restore.
        long last = DatabaseUtils.longForQuery(db, "SELECT coalesce((SELECT rowid FROM receipt"
                + " WHERE name>=? AND name<? ORDER BY name DESC LIMIT 1),0)",
                new String[]{LocationBook.PREFIX,LocationBook.PREFIX+"~"});
        Map.Entry<Long,Map<String,String>> cached=groupCache.get(db);
        if (cached!=null && cached.getKey()==last) return cached.getValue();
        Map<String, String> groups = new HashMap<>();
        try (Cursor edits = db.rawQuery("SELECT row FROM receipt WHERE name>=? AND name<?"
                + " AND instr(row,?)>0 ORDER BY name",
                new String[]{LocationBook.PREFIX, LocationBook.PREFIX+"~", "\"after_group\""})) {
            while (edits.moveToNext()) {
                JSONArray changes = new JSONObject(edits.getString(0)).getJSONArray("changes");
                for (int i=0;i<changes.length();i++) {
                    JSONObject entry=changes.getJSONObject(i);
                    if (!entry.has("after_group")) continue;
                    String site=entry.getString("key"), target=entry.getString("after_group");
                    if (target.isEmpty()) groups.remove(site); else groups.put(site,target);
                }
            }
        }
        Map<String,String> result=Collections.unmodifiableMap(groups);
        groupCache.put(db,new AbstractMap.SimpleImmutableEntry<>(last,result));
        return result;
    }

    static List<JSONObject> references(SQLiteDatabase db) throws JSONException {
        List<JSONObject> out = new ArrayList<>();
        boolean unified = CanonicalSites.receipt(db) != null;
        Map<String, String> groups = locationGroups(db);
        try (Cursor c =
                db.rawQuery(
                        "SELECT id,site,name,origin FROM site_reference ORDER BY site COLLATE"
                            + " NOCASE,name COLLATE NOCASE,origin",
                        null)) {
            while (c.moveToNext()) {
                JSONObject r=RfLedger.columns(c);
                if (unified && !"canonical".equals(r.optString("origin"))) continue;
                String grouped=groups.get(r.getString("site").trim().toLowerCase(Locale.ROOT));
                if (grouped!=null) r.put("grouped_site",grouped);
                out.add(r);
            }
        }
        return out;
    }

    static JSONObject claim(SQLiteDatabase db, String p, String addr) throws JSONException {
        try (Cursor c =
                db.rawQuery(
                        "SELECT a.id,a.name,i.confidence,i.hostname,i.evidence FROM asset_identity"
                            + " i JOIN asset a ON a.id=i.asset_id WHERE i.protocol=? AND i.addr=?",
                        new String[] {p, addr})) {
            return c.moveToFirst() ? RfLedger.columns(c) : null;
        }
    }

    static JSONObject classification(SQLiteDatabase db, String p, String addr)
            throws JSONException {
        try (Cursor c =
                db.rawQuery(
                        "SELECT relationship,label FROM familiar_identity WHERE protocol=? AND addr=?",
                        new String[] {p, AssetRegistry.address(p, addr)})) {
            return c.moveToFirst() ? RfLedger.columns(c) : null;
        }
    }

    static void classify(
            SQLiteDatabase db, String p, String addr, String relationship, String label)
            throws JSONException {
        if (!Arrays.asList(RELATIONSHIPS).contains(relationship))
            throw new JSONException("Choose a relationship.");
        android.content.ContentValues values = new android.content.ContentValues();
        values.put("protocol", p);
        values.put("addr", AssetRegistry.address(p, addr));
        values.put("relationship", relationship);
        values.put("label", AssetRegistry.text(label, 80, false));
        db.replaceOrThrow("familiar_identity", null, values);
    }

    static void familiarity(SQLiteDatabase db, String p, String addr, boolean value)
            throws JSONException {
        String[] key = {p, AssetRegistry.address(p, addr)};
        if (value)
            db.execSQL("INSERT OR IGNORE INTO familiar_identity(protocol,addr) VALUES(?,?)", key);
        else db.delete("familiar_identity", "protocol=? AND addr=?", key);
    }

    static boolean contains(SQLiteDatabase db, long ref, String p, String addr) {
        try { ref = CanonicalSites.resolve(CanonicalSites.receipt(db),ref); }
        catch (JSONException invalid) { throw new IllegalStateException("Unreadable site mapping",invalid); }
        return DatabaseUtils.longForQuery(
                        db,
                        "SELECT count(*) FROM site_expectation WHERE ref=? AND protocol=? AND"
                            + " addr=?",
                        new String[] {Long.toString(ref), p, addr})
                != 0;
    }

    static void expect(
            SQLiteDatabase db, long ref, String p, String addr, long observed, boolean add)
            throws JSONException {
        ref = CanonicalSites.resolve(CanonicalSites.receipt(db), ref);
        String mac = AssetRegistry.address(p, addr), id = Long.toString(ref);
        if (DatabaseUtils.longForQuery(
                        db, "SELECT count(*) FROM site_reference WHERE id=?", new String[] {id})
                != 1) throw new JSONException("Choose an existing site baseline.");
        if (add)
            db.execSQL(
                    "INSERT OR IGNORE INTO site_expectation VALUES(?,?,?,?,?)",
                    new Object[] {ref, p, mac, System.currentTimeMillis(), observed});
        else
            db.delete(
                    "site_expectation",
                    "ref=? AND protocol=? AND addr=?",
                    new String[] {id, p, mac});
    }

    static void recordFrequency(SQLiteDatabase db, long ref, String protocol, String address,
            long observed, int mhz) throws JSONException {
        ref = CanonicalSites.resolve(CanonicalSites.receipt(db),ref);
        if ("wifi".equals(protocol) && observed > 0 && mhz > 0)
            db.execSQL("INSERT OR IGNORE INTO site_wifi_frequency(ref,addr,observed,mhz) VALUES(?,?,?,?)",
                    new Object[]{ref, address, observed, mhz});
    }

    /** Mirror only label metadata for a selected identity into the transient radar buffer. */
    static void refresh(SQLiteDatabase disk, SQLiteDatabase buffer, JSONObject observation)
            throws JSONException {
        String p = AssetRegistry.protocol(observation.optString("src"));
        String addr = AssetRegistry.address(p, observation.optString("addr"));
        String id = RfEvidence.addressKey(observation);
        JSONObject claim = claim(disk, p, addr);
        buffer.beginTransaction();
        try {
            buffer.delete("asset_identity", "protocol=? AND addr=?", new String[] {p, addr});
            if (claim != null) {
                buffer.execSQL(
                        "INSERT OR REPLACE INTO asset VALUES(?,?)",
                        new Object[] {claim.getString("id"), claim.getString("name")});
                buffer.execSQL(
                        "INSERT INTO asset_identity VALUES(?,?,?,?,?,?)",
                        new Object[] {
                            p,
                            addr,
                            claim.getString("id"),
                            claim.getString("confidence"),
                            claim.getString("hostname"),
                            "{}"
                        });
            }
            JSONObject mark = classification(disk, p, addr);
            if (mark == null) familiarity(buffer, p, addr, false);
            else classify(buffer, p, addr, mark.getString("relationship"), mark.getString("label"));
            buffer.delete("identity_note", "identity=?", new String[] {id});
            try (Cursor c =
                    disk.rawQuery(
                            "SELECT label FROM identity_note WHERE identity=?",
                            new String[] {id})) {
                if (c.moveToFirst())
                    buffer.execSQL(
                            "INSERT INTO identity_note VALUES(?,?)",
                            new Object[] {id, c.getString(0)});
            }
            buffer.setTransactionSuccessful();
        } finally {
            buffer.endTransaction();
        }
    }

    static void chooseLocation(android.app.Activity owner, String title, List<JSONObject> refs,
            java.util.function.Consumer<JSONObject> choose, String extraLabel, Runnable extra) {
        if (refs.stream().anyMatch(ref -> "canonical".equals(ref.optString("origin")))) {
            new android.app.AlertDialog.Builder(owner).setTitle(title)
                    .setItems(refs.stream().map(LiveRegistry::title).toArray(String[]::new),
                            (dialog, which) -> choose.accept(refs.get(which)))
                    .setNegativeButton("Cancel", null).show();
            return;
        }
        Map<String, List<JSONObject>> byLocation = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (JSONObject ref : refs) {
            String site = ref.optString("grouped_site", ref.optString("site")).trim();
            byLocation.computeIfAbsent(site, key -> new ArrayList<>()).add(ref);
        }
        List<List<JSONObject>> groups = new ArrayList<>(byLocation.values());
        List<String> labels = new ArrayList<>();
        byLocation.forEach((name,group) -> labels.add(group.size()==1 ? title(group.get(0))
                : name + " · " + group.size() + " saved references"));
        boolean showExtra=extra != null && refs.stream().noneMatch(r->"canonical".equals(r.optString("origin")));
        if (showExtra) labels.add(extraLabel);
        new android.app.AlertDialog.Builder(owner).setTitle(title)
                .setItems(labels.toArray(new String[0]), (d,i) -> {
                    if (i==groups.size()) { extra.run(); return; }
                    List<JSONObject> candidates=groups.get(i);
                    if (candidates.size()==1) { choose.accept(candidates.get(0)); return; }
                    String[] references = candidates.stream().map(LiveRegistry::title).toArray(String[]::new);
                    new android.app.AlertDialog.Builder(owner).setTitle("Choose a saved reference")
                            .setItems(references,(dialog,j)->choose.accept(candidates.get(j)))
                            .setNegativeButton("Back",(dialog,w)->chooseLocation(owner,title,refs,choose,extraLabel,extra)).show();
                }).setNegativeButton("Cancel",null).show();
    }

    static String title(JSONObject ref) {
        if ("canonical".equals(ref.optString("origin"))) return CanonicalSites.display(ref.optString("site"));
        return ref.optString("grouped_site",ref.optString("site"))
                + " / "
                + ref.optString("name")
                + (ref.has("grouped_site") ? " · original site "+ref.optString("site") : "")
                + ("native".equals(ref.optString("origin"))
                        ? " · frozen reference addendum"
                        : " · local");
    }
}
