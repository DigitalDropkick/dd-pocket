package com.digitaldropkick.pocket;

import android.content.Context;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.os.Build;

import org.json.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.*;
import java.util.zip.*;

/** Private original analysis subset. Exact membership only, no time- or address-based joins. */
final class RunEvidence {
    static final String ALL = "All sources", GPS = "GPS", USB = "USB / GPS";
    static final String[] SOURCES = {
        RfEvidence.BLE,
        RfEvidence.WIFI,
        RfEvidence.NATIVE,
        PhoneBluetooth.CLASSIC,
        PhoneBluetooth.PHONE,
        GPS,
        RfEvidence.LORA
    };
    static final int PRIVATE = AnalysisExport.PRIVATE | AnalysisExport.ORIGINALS;
    final String id, kind, label;
    final long started;
    final JSONObject sweep;
    final Map<String, String> children = new LinkedHashMap<>();
    final Set<String> sources = new LinkedHashSet<>();
    final Map<String, Set<String>> perChild = new LinkedHashMap<>();

    private RunEvidence(String kind, String id, String label, long started, JSONObject sweep) {
        this.kind = kind;
        this.id = id;
        this.label = label;
        this.started = started;
        this.sweep = sweep;
    }

    String title() {
        return (started > 0
                        ? DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                                        .format(new Date(started))
                                + " · "
                        : "")
                + label
                + (sweep == null ? " · " + id.substring(0, Math.min(id.length(), 10)) : "");
    }

    static List<RunEvidence> list(Context c, SQLiteDatabase db, String folder) throws Exception {
        List<RunEvidence> result = new ArrayList<>();
        for (File dir : SweepSessions.folders(c)) {
            if (!folder.isEmpty() && !folder.equals(dir.getName())) continue;
            JSONObject m;
            try {
                m = SweepSessions.read(dir);
            } catch (Exception broken) {
                if (folder.isEmpty()) continue;
                throw broken;
            }
            if (!m.has("ended") || !m.has("sha256")) continue;
            result.add(
                    new RunEvidence(
                            "sweep", m.getString("run"), dir.getName(), m.getLong("started"), m));
        }
        if (!folder.isEmpty()) return result;
        // Also expose a single child when a long, repeated survey has multiple radio sessions.
        try (Cursor rows =
                db.rawQuery(
                        "SELECT id,started,sources FROM field_run WHERE state!='collecting' AND"
                                + " ended IS NOT NULL UNION ALL SELECT id,started,'USB / GPS' FROM"
                                + " receiver_run WHERE ended IS NOT NULL",
                        null)) {
            while (rows.moveToNext()) {
                String source = rows.getString(2);
                result.add(
                        new RunEvidence(
                                USB.equals(source) ? "receiver" : "field",
                                rows.getString(0),
                                source,
                                rows.getLong(1),
                                null));
            }
        }
        try (Cursor rows =
                db.rawQuery(
                        "SELECT name,row FROM receipt WHERE name GLOB 'beacon-complete/*' OR name"
                                + " GLOB 'archive-index/*'",
                        null)) {
            while (rows.moveToNext()) {
                String key = rows.getString(0), sid = key.substring(key.indexOf('/') + 1);
                boolean ble = key.startsWith("archive-");
                JSONObject meta = new JSONObject(rows.getString(1));
                long at = meta.optLong("heartbeat", 0);
                if (ble && sid.matches("archive-[0-9]{1,15}-[0-9a-f]{64}"))
                    at = Long.parseLong(sid.split("-")[1]);
                result.add(
                        new RunEvidence(
                                ble ? "archive" : "native",
                                sid,
                                ble ? "BLE · legacy aggregate" : RfEvidence.NATIVE,
                                at,
                                null));
            }
        }
        result.sort(Comparator.comparingLong((RunEvidence r) -> r.started).reversed());
        return result;
    }

    private void child(SQLiteDatabase db, String sid, String source) throws Exception {
        if (!sid.matches("[A-Za-z0-9_.:-]{1,160}") || children.put(sid, source) != null)
            throw new IOException("Invalid ownership");
        Set<String> available = new LinkedHashSet<>();
        for (String name : SOURCES) if (source.contains(name)) available.add(name);
        if (USB.equals(source)) {
            try (Cursor c =
                    db.rawQuery(
                            "SELECT body FROM receiver_run WHERE id=? AND ended IS NOT NULL",
                            new String[] {sid})) {
                if (c.moveToFirst()) {
                    JSONObject run = new JSONObject(c.getString(0));
                    if (run.optInt("gps") == 1) available.add(GPS);
                    if (run.optBoolean("radio", true)) available.add(RfEvidence.LORA);
                }
            }
        }
        try (Cursor c =
                db.rawQuery(
                        "SELECT DISTINCT src FROM observation WHERE sid=?", new String[] {sid})) {
            while (c.moveToNext())
                if (Arrays.asList(SOURCES).contains(c.getString(0))) available.add(c.getString(0));
        }
        perChild.put(sid, available);
        sources.addAll(available);
    }

    void load(SQLiteDatabase db) throws Exception {
        children.clear();
        sources.clear();
        perChild.clear();
        if (sweep == null) child(db, id, kind.equals("archive") ? RfEvidence.BLE : label);
        else {
            try (Cursor c =
                    db.rawQuery(
                            "SELECT substr(name,length(?1)+1),row FROM receipt WHERE name GLOB"
                                    + " ?1||'*' ORDER BY name",
                            new String[] {SweepSessions.prefix(sweep)})) {
                while (c.moveToNext())
                    child(db, c.getString(0), new JSONObject(c.getString(1)).getString("source"));
            }
        }
        if (children.isEmpty()) throw new IOException("No ownership records");
    }

    Map<String, String> selected(String source) throws IOException {
        Map<String, String> chosen = new LinkedHashMap<>();
        for (String sid : children.keySet())
            if (ALL.equals(source) || perChild.get(sid).contains(source))
                chosen.put(sid, children.get(sid));
        if (chosen.isEmpty()) throw new IOException("No matching recordings");
        return chosen;
    }

    static String sqlList(Collection<String> ids) {
        StringJoiner parts = new StringJoiner(",", "(", ")");
        for (String sid : ids) parts.add(DatabaseUtils.sqlEscapeString(sid));
        return parts.toString();
    }

    static String eventFilter(String source) {
        if (ALL.equals(source)) return "";
        if (GPS.equals(source)) return " AND e.kind!='packet'";
        return " AND e.kind NOT IN ('fix','gnss','nmea'"
                + (RfEvidence.LORA.equals(source) ? "" : ",'packet'")
                + ")";
    }

    static String seqQuery(String sids, String source) {
        String obs =
                ALL.equals(source)
                        ? ""
                        : GPS.equals(source)
                                ? " AND 0"
                                : " AND o.src=" + DatabaseUtils.sqlEscapeString(source);
        return "SELECT a.seq FROM observation o LEFT JOIN analysis_stream a ON a.kind='observation'"
                + " AND a.src=o.src AND a.k=o.k WHERE o.sid IN "
                + sids
                + obs
                + " UNION ALL SELECT a.seq FROM session_event e LEFT JOIN analysis_stream a ON"
                + " a.kind='event' AND a.src='' AND a.k=CAST(e.seq AS TEXT) WHERE e.sid IN "
                + sids
                + eventFilter(source);
    }

    private static void recordState(JSONObject totals, JSONObject r, String source)
            throws JSONException {
        String state = null;
        if (RfEvidence.BLE.equals(source)) {
            JSONObject md = r.optJSONObject("metadata");
            if (md == null || !md.has("raw_hex")) state = "ble_no_buffer";
            else if (md.optBoolean("truncated")
                    || md.optString("raw_hex").length() != 2L * md.optInt("raw_bytes", -1))
                state = "ble_partial_storage";
            else state = "ble_buffer";
            if (md != null && md.optInt("data_status") == 2)
                bump(totals, "ble_controller_truncated");
            if (md != null && md.optBoolean("malformed_ad")) bump(totals, "ble_malformed");
        } else if (RfEvidence.WIFI.equals(source)) {
            JSONObject set = r.optJSONObject("wifi_elements");
            state =
                    "wifi_"
                            + (set == null
                                    ? "historical_summary"
                                    : set.optString("state", "unknown"));
            if ("platform_cache".equals(r.optString("class"))) bump(totals, "wifi_cache");
        } else if (RfEvidence.NATIVE.equals(source))
            state = r.has("raw_ref") ? "native_reference" : "native_no_reference";
        else if (PhoneBluetooth.CLASSIC.equals(source)) state = "classic_framework_summary";
        if (state != null) bump(totals, state);
    }

    private static void bump(JSONObject totals, String key) throws JSONException {
        totals.put(key, totals.optLong(key) + 1);
    }

    private long originals(
            SQLiteDatabase db,
            AnalysisExport out,
            String install,
            String query,
            long upper,
            JSONObject totals)
            throws Exception {
        long last = 0, count = 0;
        out.open("records.jsonl");
        try (Cursor ids = db.rawQuery(query + " ORDER BY 1", null)) {
            while (ids.getPosition() + 1 < ids.getCount()) {
                int batch = 0;
                StringJoiner slots = new StringJoiner(",", "(", ")");
                while (batch < 256 && ids.moveToNext()) {
                    long seq = ids.getLong(0);
                    if (ids.isNull(0) || seq <= last || seq > upper)
                        throw new IOException("Changed or incomplete journal");
                    last = seq;
                    slots.add(Long.toString(seq));
                    batch++;
                }
                try (Cursor c =
                        db.rawQuery(
                                AnalysisExport.ORIGINAL_SQL
                                        + "a.seq IN "
                                        + slots
                                        + " ORDER BY a.seq",
                                null)) {
                    while (c.moveToNext()) {
                        out.original(c, install, PRIVATE, null);
                        if ("observation".equals(c.getString(1)))
                            recordState(totals, new JSONObject(c.getString(4)), c.getString(8));
                        else bump(totals, "event_" + c.getString(6));
                        count++;
                        batch--;
                    }
                }
                if (batch != 0) throw new IOException("Journal changed during export");
            }
        }
        out.end();
        return count;
    }

    private void context(SQLiteDatabase db, AnalysisExport out, String sids, JSONArray gaps)
            throws Exception {
        for (String table : new String[] {"field_run", "receiver_run", "write_health", "receipt"}) {
            String where = ("write_health".equals(table) ? "sid" : "id") + " IN " + sids;
            if (table.equals("receipt")) {
                StringJoiner rules = new StringJoiner(" OR ");
                for (String prefix :
                        new String[] {
                            "beacon-complete/", "beacon-offset/", "sweep-native/", "archive-index/"
                        })
                    rules.add(
                            "name GLOB '"
                                    + prefix
                                    + "*' AND substr(name,"
                                    + (prefix.length() + 1)
                                    + ") IN "
                                    + sids);
                if (sweep != null)
                    rules.add(
                            "name GLOB "
                                    + DatabaseUtils.sqlEscapeString(
                                            SweepSessions.prefix(sweep) + "*")
                                    + " AND substr(name,"
                                    + (SweepSessions.prefix(sweep).length() + 1)
                                    + ") IN "
                                    + sids);
                where = rules.toString();
            }
            out.open("context/" + table + ".jsonl");
            try (Cursor c =
                    db.rawQuery(
                            "SELECT * FROM " + table + " WHERE " + where + " ORDER BY 1", null)) {
                while (c.moveToNext()) {
                    JSONObject row = RfLedger.columns(c);
                    for (String key : new String[] {"body", "row"})
                        if (row.has(key)) row.put(key, new JSONObject(row.getString(key)));
                    if ((table.endsWith("_run")
                            && (row.isNull("ended")
                                    || "collecting".equals(row.optString("state")))))
                        throw new IOException("Run is still open");
                    if (table.equals("write_health") && row.optLong("failed") > 0)
                        gaps.put("Writer reported failed observations");
                    out.line(row);
                }
            }
            out.end();
        }
    }

    private int attachments(
            Context c,
            RfLedger ledger,
            AnalysisExport out,
            Map<String, String> chosen,
            boolean include,
            JSONArray gaps)
            throws Exception {
        if (kind.equals("archive")) {
            if (!id.matches("archive-[0-9]{1,15}-[0-9a-f]{64}")) {
                gaps.put("Unverified historical file name");
                return 0;
            }
            java.nio.file.Path file =
                    new LocalReports(c.getFilesDir().toPath())
                            .folder(true)
                            .resolve(id.substring(8) + ".json");
            if (java.nio.file.Files.isRegularFile(file)
                    && id.endsWith(
                            SurveyExports.digest(java.nio.file.Files.newInputStream(file)))) {
                try (InputStream in = java.nio.file.Files.newInputStream(file)) {
                    out.attach("reports/ble-surveys/" + file.getFileName(), in);
                }
            } else gaps.put("Original BLE aggregate unavailable or changed");
        }
        if (!chosen.containsValue(RfEvidence.NATIVE)) return 0;
        if (!include) {
            gaps.put("Native files omitted by request");
            return 0;
        }
        JSONObject parent = sweep;
        if (parent == null && kind.equals("native")) {
            for (File dir : SweepSessions.folders(c)) {
                JSONObject candidate;
                try {
                    candidate = SweepSessions.read(dir);
                } catch (Exception invalid) {
                    continue;
                }
                if (candidate.has("sha256")
                        && DatabaseUtils.longForQuery(
                                        ledger.getReadableDatabase(),
                                        "SELECT count(*) FROM receipt WHERE name=?",
                                        new String[] {SweepSessions.prefix(candidate) + id})
                                == 1) {
                    parent = candidate;
                    break;
                }
            }
        }
        File original = null;
        if (parent != null) {
            original = new File(SweepSessions.find(c, parent.getString("folder")), "evidence.zip");
            if (!parent.getString("sha256")
                    .equals(SurveyExports.digest(new FileInputStream(original))))
                throw new IOException("Source archive checksum changed");
        }
        int saved = 0;
        try (ZipFile sealed = original == null ? null : new ZipFile(original)) {
            for (Map.Entry<String, String> entry : chosen.entrySet()) {
                if (!RfEvidence.NATIVE.equals(entry.getValue())) continue;
                String sid = entry.getKey(), path = "native/" + sid + ".zip";
                if (!sid.matches("[0-9a-f]{32}")) {
                    gaps.put("Native session reference unavailable");
                    continue;
                }
                if (sealed != null) {
                    ZipEntry member = sealed.getEntry(path);
                    if (member == null) {
                        gaps.put(sid + " · no original in sealed ZIP");
                        continue;
                    }
                    try (InputStream in = sealed.getInputStream(member)) {
                        out.attach(path, in);
                    }
                    saved++;
                } else {
                    JSONObject receipt =
                            ledger.queryJson(
                                            "SELECT row FROM receipt WHERE name=?",
                                            "beacon-complete/" + sid)
                                    .optJSONObject(0);
                    if (receipt == null || !sid.equals(receipt.optString("session"))) {
                        gaps.put(sid + " · native receipt unavailable");
                        continue;
                    }
                    InputStream linked;
                    try {
                        linked = new RfFeed(c, ledger).open("beacons-" + sid + ".zip");
                    } catch (SecurityException | IOException missing) {
                        gaps.put(sid + " · original not linked");
                        continue;
                    }
                    try (BufferedInputStream in = new BufferedInputStream(linked)) {
                        if (!SweepSessions.matchesOriginal(
                                in, new JSONObject(receipt.toString()).put("id", sid))) {
                            gaps.put(sid + " · original not verified");
                            continue;
                        }
                        out.attach(path, in);
                    }
                    saved++;
                }
            }
        }
        return saved;
    }

    JSONObject write(Context c, RfLedger ledger, File file, String source, boolean includeNative)
            throws Exception {
        SQLiteDatabase db = ledger.getReadableDatabase();
        load(db);
        Map<String, String> chosen = selected(source);
        String install = DatabaseUtils.stringForQuery(db, "SELECT id FROM analysis_instance", null);
        long upper =
                DatabaseUtils.longForQuery(
                        db, "SELECT coalesce(max(seq),0) FROM analysis_stream", null);
        String sids = sqlList(chosen.keySet());
        String query = seqQuery(sids, source);
        String countSql = "SELECT count(*) FROM (" + query + ")";
        long expected = DatabaseUtils.longForQuery(db, countSql, null);
        JSONObject totals = new JSONObject();
        JSONArray gaps = new JSONArray();
        JSONObject scope =
                new JSONObject()
                        .put("version", "run/1")
                        .put("id", id)
                        .put("kind", kind)
                        .put("source", source)
                        .put("sessions", new JSONObject(chosen))
                        .put("capture", totals)
                        .put("limitations", gaps)
                        .put("native_requested", includeNative);
        if (sweep != null) {
            scope.put("sweep", sweep);
            if (sweep.optJSONArray("limitations") != null
                    && sweep.optJSONArray("limitations").length() > 0)
                gaps.put("Parent Sweep reported gaps. See sweep.limitations.");
            JSONObject counts = sweep.optJSONObject("counts");
            if (ALL.equals(source)
                    && counts != null
                    && expected
                            != counts.optLong("observations") + counts.optLong("receiver_events"))
                gaps.put(
                        "Current retained journal count differs from the sealed export. Preserve"
                                + " both.");
        }
        if (expected == 0) gaps.put("No retained journal entries for this selection");
        JSONObject manifest =
                new JSONObject()
                        .put("schema", AnalysisExport.SCHEMA)
                        .put("mode", "run")
                        .put("run", scope)
                        .put("installation_id", install)
                        .put("database_schema", db.getVersion())
                        .put("version", BuildConfig.VERSION_NAME)
                        .put("version_code", BuildConfig.VERSION_CODE)
                        .put("device_model", Build.MODEL)
                        .put("android_api", Build.VERSION.SDK_INT)
                        .put("product_commit", BuildConfig.PRODUCT_COMMIT)
                        .put("backend_fingerprint", BuildConfig.BACKEND_ID)
                        .put("created_utc", java.time.Instant.now().toString())
                        .put("after_cursor", 0)
                        .put("through_cursor", upper)
                        .put(
                                "synchronization",
                                "Private subset. Original cursors may be sparse. No"
                                        + " acknowledgement.")
                        .put("journal_time_unit", "Unix milliseconds")
                        .put("rssi_unit", "dBm")
                        .put("position_role", "receiver")
                        .put("interpretation", com.digitaldropkick.radio.BroadcastFacts.REVISION);
        try (FileOutputStream fo = new FileOutputStream(file);
                ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(fo))) {
            AnalysisExport out = new AnalysisExport(zip);
            long written = originals(db, out, install, query, upper, totals);
            context(db, out, sids, gaps);
            int nativeFiles = attachments(c, ledger, out, chosen, includeNative, gaps);
            scope.put("native_files", nativeFiles);
            manifest.put(
                    "privacy_mask",
                    PRIVATE | (nativeFiles > 0 ? AnalysisExport.BACKEND | AnalysisExport.PCAP : 0));
            if (expected != written || expected != DatabaseUtils.longForQuery(db, countSql, null))
                throw new IOException("Selected rows changed. Retry after saving finishes.");
            manifest.put("indexed_in_range", expected).put("records_exported", written);
            out.note(
                    "Private saved run · "
                            + source
                            + " · "
                            + written
                            + " journal entries\n"
                            + "Open records.jsonl and keep measurement.retained_original."
                            + " Interpretations are separate.\n"
                            + "Route fixes, NMEA and GNSS are receiver data. USB packets and LoRa"
                            + " views can represent one reception.\n"
                            + "Check run.capture and run.limitations. Android may omit fields."
                            + " Cache and legacy aggregates are not fresh observations.\n"
                            + "This file never advances a sync cursor. Keep original ZIPs for"
                            + " future decoders.");
            out.finish(manifest);
            zip.finish();
            zip.flush();
            fo.getFD().sync();
        }
        verify(file);
        return manifest;
    }

    // Check the original stream in the finished outer file. A valid checksum for a ZIP
    // alone does not establish the session that supplied it or validate its PCAPs.
    static void verifyNative(InputStream source, String sid) throws Exception {
        final int maxMetadata = 256 * 1024;
        long remaining = 4096L * 1024 * 1024;
        Map<String, String> actual = new HashMap<>(), expected = new HashMap<>();
        Set<String> names = new HashSet<>();
        byte[] buffer = new byte[32768];
        try (ZipInputStream z = new ZipInputStream(new BufferedInputStream(source))) {
            ZipEntry item;
            while ((item = z.getNextEntry()) != null) {
                String name = item.getName();
                if (names.size() >= 128
                        || !names.add(name)
                        || !name.matches(
                                "SHA256SUMS|session\\.json|collector\\.log|coverage\\.csv|inventory\\.(csv|json)|"
                                    + "recovery\\.json|[0-9]{4}\\.(log|tune\\.txt|dwell\\.json|beacons\\.pcap)"))
                    throw new IOException("Unexpected native member");
                boolean meta = name.equals("session.json") || name.equals("SHA256SUMS");
                java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
                ByteArrayOutputStream note = new ByteArrayOutputStream();
                int n;
                while ((n = z.read(buffer)) != -1) {
                    remaining -= n;
                    if (remaining < 0 || (meta && note.size() + n > maxMetadata))
                        throw new IOException("Excessive native member");
                    md.update(buffer, 0, n);
                    if (meta) note.write(buffer, 0, n);
                }
                if (name.equals("SHA256SUMS")) {
                    try (BufferedReader lines =
                            new BufferedReader(new StringReader(note.toString("UTF-8")))) {
                        String line;
                        while ((line = lines.readLine()) != null) {
                            if (!line.matches("[a-f0-9]{64}  .+")
                                    || expected.put(line.substring(66), line.substring(0, 64))
                                            != null)
                                throw new IOException("Invalid native checksums");
                        }
                    }
                } else {
                    actual.put(name, SurveyExports.hex(md.digest()));
                    if (meta && !sid.equals(new JSONObject(note.toString("UTF-8")).optString("id")))
                        throw new IOException("Native session mismatch");
                }
            }
        }
        if (!actual.containsKey("session.json") || !expected.equals(actual))
            throw new IOException("Native verification failed");
    }

    static void verify(File file) throws Exception {
        try (ZipFile z = new ZipFile(file);
                BufferedReader lines =
                        new BufferedReader(
                                new InputStreamReader(
                                        z.getInputStream(z.getEntry("SHA256SUMS")),
                                        StandardCharsets.UTF_8))) {
            Set<String> checked = new HashSet<>();
            String line;
            while ((line = lines.readLine()) != null) {
                if (line.length() < 67 || !line.startsWith("  ", 64))
                    throw new IOException("Invalid checksum");
                String member = line.substring(66);
                ZipEntry item = z.getEntry(member);
                if (item == null
                        || !checked.add(member)
                        || !line.substring(0, 64)
                                .equals(SurveyExports.digest(z.getInputStream(item))))
                    throw new IOException("Archive verification failed");
                if (member.startsWith("native/")) {
                    if (!member.matches("native/[0-9a-f]{32}\\.zip"))
                        throw new IOException("Invalid native name");
                    verifyNative(z.getInputStream(item), member.substring(7, 39));
                }
            }
            if (checked.size() + 1 != z.size()
                    || !checked.contains("records.jsonl")
                    || !checked.contains("manifest.json"))
                throw new IOException("Incomplete archive");
        }
    }
}
