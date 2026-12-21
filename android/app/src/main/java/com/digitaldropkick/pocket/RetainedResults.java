package com.digitaldropkick.pocket;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.provider.DocumentsContract;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.ZipOutputStream;

/** Local evidence only. The SAF bridge is confined to the existing Termux reports grant. */
final class RetainedResults {
    static final String CATALOG = "dd-pocket-result-catalog-v1";
    static final int PAGE = 30;
    private final Context context;
    private final Path cache;

    RetainedResults(Context c) throws IOException {
        context = c.getApplicationContext();
        cache = Files.createDirectories(c.getCacheDir().toPath().resolve("saved-results"));
    }

    Path cacheFile(String name) throws IOException {
        if (!name.matches("saved-[a-f0-9]{64}\\.(?:json|zip)"))
            throw new IOException("Invalid result receipt.");
        return cache.resolve(name);
    }

    static long copy(InputStream src, OutputStream dest) throws IOException {
        byte[] buf = new byte[65536];
        long count = 0;
        int n;
        while ((n = src.read(buf)) != -1) {
            dest.write(buf, 0, n);
            count += n;
        }
        return count;
    }

    Path receive(JSONObject receipt) throws Exception {
        String name = receipt.getString("file"), sha = receipt.getString("sha256");
        Path dest = cacheFile(name);
        if (!name.startsWith("saved-" + sha + "."))
            throw new IOException("Result receipt and digest disagree.");
        Uri root = FieldDashboard.linkedTree(context);
        if (!RfFeed.allowed(root))
            throw new IOException("Link Termux → DD-Pocket-Reports to open saved Termux results.");
        Path tmp = Files.createTempFile(cache, "incoming-", ".part");
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            Uri uri =
                    DocumentsContract.buildDocumentUriUsingTree(
                            root, RfFeed.DIRECTORY + "/" + name);
            try (InputStream src = context.getContentResolver().openInputStream(uri);
                    OutputStream out = new DigestOutputStream(Files.newOutputStream(tmp), digest)) {
                if (src == null || copy(src, out) != receipt.getLong("bytes"))
                    throw new IOException("Incomplete transfer. Keep the original and retry.");
            }
            if (!SurveyExports.hex(digest.digest()).equals(sha))
                throw new IOException("SHA-256 verification failed. Reopen the original result.");
            Files.move(
                    tmp, dest, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return dest;
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    static JSONObject json(Path p) throws Exception {
        if (Files.size(p) > 16L * 1024 * 1024)
            throw new IOException(
                    "This report exceeds the 16 MiB screen limit. Export the complete bundle to"
                            + " review it.");
        return new JSONObject(new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
    }

    static void writeLocal(Context c, Uri uri, Path file) throws Exception {
        String authority = uri.getAuthority();
        if (!"content".equals(uri.getScheme())
                || !(SurveyExports.AUTH.equals(authority)
                        || "com.android.providers.downloads.documents".equals(authority)))
            throw new IOException("Choose Downloads or local device storage.");
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (OutputStream out = c.getContentResolver().openOutputStream(uri, "wt");
                InputStream in = new DigestInputStream(Files.newInputStream(file), digest)) {
            if (out == null) throw new IOException("Destination unavailable.");
            copy(in, out);
        }
        String expected = SurveyExports.hex(digest.digest());
        try (InputStream saved = c.getContentResolver().openInputStream(uri)) {
            if (!expected.equals(SurveyExports.digest(saved)))
                throw new IOException("Saved copy failed SHA-256 verification.");
        }
    }

    static JSONArray localSessions(SQLiteDatabase db) throws Exception {
        JSONArray list = new JSONArray();
        try (Cursor c =
                db.rawQuery(
                        "SELECT id,started,sources AS title,state,'android' AS kind,NULL AS body FROM field_run"
                            + " UNION ALL SELECT id,started,'LoRa / GPS',CASE WHEN ended IS NULL"
                            + " THEN 'open · receiver status unavailable' ELSE 'saved · outcome unavailable' END,'receiver',body FROM receiver_run"
                            + " ORDER BY started DESC",
                        null)) {
            while (c.moveToNext()) {
                JSONObject row = RfLedger.columns(c);
                Object body = row.remove("body");
                if (body != null) {
                    try {
                        JSONObject receipt = new JSONObject((String) body);
                        String outcome = receipt.optString("state");
                        if (!outcome.isEmpty()) row.put("state", outcome);
                        row.put("detail", receipt.optString("detail"));
                    } catch (org.json.JSONException unreadable) {
                        row.put("detail", "Receiver receipt unreadable. Original journal retained.");
                    }
                }
                list.put(row);
            }
        }
        return list;
    }

    static ReportModel sessionPage(SQLiteDatabase db, JSONObject row, int page) throws Exception {
        String id = row.getString("id");
        String union =
                "SELECT t,kind,row,0 AS source_order,seq AS n FROM session_event WHERE sid=? UNION"
                        + " ALL SELECT t,'observation',row,1,rowid FROM observation WHERE sid=?";
        String[] args = {id, id};
        long count =
                android.database.DatabaseUtils.longForQuery(
                        db, "SELECT count(*) FROM (" + union + ")", args);
        ReportModel model = new ReportModel();
        model.title = row.optString("title");
        model.subtitle = new Date(row.optLong("started")).toString();
        model.note =
                ReportModel.human(row.optString("state"))
                        + " · "
                        + count
                        + " retained rows (journal entries and observation summaries).";
        if (!row.optString("detail").isEmpty())
            model.note += "\n" + row.optString("detail");
        try (Cursor c =
                db.rawQuery(
                        "SELECT received,inserted,duplicates,failed FROM write_health WHERE sid=?",
                        new String[] {id})) {
            if (c.moveToFirst())
                model.note +=
                        "\nWriter received "
                                + c.getLong(0)
                                + " · stored "
                                + c.getLong(1)
                                + " · duplicates "
                                + c.getLong(2)
                                + " · uncommitted "
                                + c.getLong(3)
                                + ".";
        }
        try (Cursor c =
                db.rawQuery(
                        "SELECT kind,row,t FROM ("
                                + union
                                + ") ORDER BY t,source_order,n LIMIT 30 OFFSET ?",
                        new String[] {id, id, Long.toString((long) page * PAGE)})) {
            while (c.moveToNext()) {
                JSONObject o = new JSONObject(c.getString(1));
                String title = RadioLabel.title(o);
                if (title.isEmpty())
                    title = o.optString("identity", o.optString("source", c.getString(0)));
                String measured = o.isNull("rssi") ? "" : " · " + o.optString("rssi") + " dBm";
                model.rows.add(
                        new ReportModel.Row(
                                title,
                                ReportModel.RECORD,
                                c.getString(0) + measured + " · " + new Date(c.getLong(2))
                                    + (RadioLabel.applies(o) ? "\nSaved · " + o.optString("addr") + " · " + RadioLabel.facts(o).level() : ""),
                                (RfEvidence.NATIVE.equals(o.optString("src"))?WifiRoles.beaconDetails(o)+"\n":
                                 "Android Wi-Fi".equals(o.optString("src"))?WifiMetadata.loadDetails(o)+"\n":"")+RadioLabel.details(o)+"\n"+ReportModel.fields(o),
                                1).transmitter("wifi".equals(AssetRegistry.protocol(o.optString("src"))) ? o.optString("addr") : "",o.optInt("mhz"),false));
            }
        }
        return model;
    }

    /**
     * Streams unpaged records in one read transaction, including retained observations outside a
     * formal survey.
     */
    static int phoneArchive(
            Context context,
            RfLedger db,
            Path file,
            Path termux,
            int limitations,
            boolean includeClassifications)
            throws Exception {
        List<String> sums = new ArrayList<>();
        JSONObject manifest =
                new JSONObject()
                        .put("schema", "dd-pocket-all-results-v1")
                        .put("created_utc", java.time.Instant.now().toString())
                        .put("source", "DD Pocket retained measurements")
                        .put("termux_results_included", termux != null)
                        .put("private_device_and_site_labels_included", includeClassifications)
                        .put("termux_limitations", limitations);
        int count = 0;
        try (ZipOutputStream zip =
                new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(file)))) {
            SQLiteDatabase sql = db.getReadableDatabase();
            sql.beginTransactionNonExclusive();
            try {
                List<String> tables =
                        new ArrayList<>(
                                Arrays.asList(
                                        "field_run",
                                        "write_health",
                                        "receiver_run",
                                        "session_event",
                                        "observation",
                                        "snapshot",
                                        "snapshot_member"));
                if (includeClassifications)
                    tables.addAll(
                            Arrays.asList(
                                    "asset",
                                    "asset_identity",
                                    "familiar_identity",
                                    "identity_note",
                                    "site_reference",
                                    "site_revision",
                                    "site_note",
                                    "site_expectation",
                                    "site_wifi_frequency",
                                    "site_edit",
                                    "site_survey",
                                    "mesh_node"));
                for (String table : tables) {
                    String name = "android/" + table + ".jsonl";
                    SurveyExports.entry(zip, name);
                    MessageDigest md = MessageDigest.getInstance("SHA-256");
                    DigestOutputStream out = new DigestOutputStream(zip, md);
                    int n = 0;
                    try (Cursor c =
                            sql.rawQuery("SELECT * FROM " + table + " ORDER BY rowid", null)) {
                        while (c.moveToNext()) {
                            JSONObject o = RfLedger.columns(c);
                            for (String key : new String[] {"row", "body", "evidence"})
                                if (o.has(key)) o.put(key, new org.json.JSONTokener(o.getString(key)).nextValue());
                            SurveyExports.bytes(out, o.toString());
                            n++;
                        }
                    }
                    zip.closeEntry();
                    sums.add(SurveyExports.hex(md.digest()) + "  " + name);
                    manifest.put(table, n);
                    count += n;
                }
                sql.setTransactionSuccessful();
            } finally {
                sql.endTransaction();
            }
            LocalReports reports = new LocalReports(context.getFilesDir().toPath());
            List<Path> summaries = reports.list(false);
            for (Path p : summaries)
                try (InputStream in = Files.newInputStream(p)) {
                    add(
                            zip,
                            sums,
                            "reports/" + p.getParent().getFileName() + "/" + p.getFileName(),
                            in);
                }
            manifest.put("archived_reports", summaries.size());
            Uri tree = FieldDashboard.linkedTree(context);
            int journals = 0;
            boolean linkedJournals = termux != null && RfFeed.allowed(tree);
            if (linkedJournals) {
                Uri children =
                        DocumentsContract.buildChildDocumentsUriUsingTree(tree, RfFeed.DIRECTORY);
                try (Cursor c =
                        context.getContentResolver()
                                .query(
                                        children,
                                        new String[] {"document_id", "_display_name"},
                                        null,
                                        null,
                                        null)) {
                    if (c == null) throw new IOException("Cannot enumerate linked LoRa journals.");
                    while (c.moveToNext()) {
                        String name = c.getString(1);
                        if (name != null
                                && name.matches("lora-[a-f0-9]{32}\\.jsonl")
                                && (RfFeed.DIRECTORY + "/" + name).equals(c.getString(0))) {
                            try (InputStream in =
                                    context.getContentResolver()
                                            .openInputStream(
                                                    DocumentsContract.buildDocumentUriUsingTree(
                                                            tree, c.getString(0)))) {
                                if (in == null)
                                    throw new IOException("Linked LoRa journal unavailable.");
                                add(zip, sums, "linked/" + name, in);
                                journals++;
                            }
                        }
                    }
                }
            }
            manifest.put("linked_lora_folder", linkedJournals)
                    .put("linked_lora_journals", journals);
            if (termux != null)
                try (InputStream in = Files.newInputStream(termux)) {
                    add(zip, sums, "termux/results.zip", in);
                }
            add(
                    zip,
                    sums,
                    "manifest.json",
                    new ByteArrayInputStream(
                            manifest.toString(2).getBytes(StandardCharsets.UTF_8)));
            SurveyExports.entry(zip, "SHA256SUMS");
            for (String line : sums) SurveyExports.bytes(zip, line);
            zip.closeEntry();
        }
        return count;
    }

    static void comparisonArchive(Path output, Path original, Path selected) throws Exception {
        List<String> sums = new ArrayList<>();
        try (ZipOutputStream zip =
                        new ZipOutputStream(
                                new BufferedOutputStream(Files.newOutputStream(output)));
                InputStream frozen = Files.newInputStream(original);
                InputStream view = Files.newInputStream(selected)) {
            add(zip, sums, "frozen-reference.zip", frozen);
            add(zip, sums, "selected-comparison.json", view);
            SurveyExports.entry(zip, "SHA256SUMS");
            for (String line : sums) SurveyExports.bytes(zip, line);
            zip.closeEntry();
        }
    }

    private static void add(ZipOutputStream zip, List<String> sums, String name, InputStream in)
            throws Exception {
        SurveyExports.entry(zip, name);
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        copy(in, new DigestOutputStream(zip, md));
        zip.closeEntry();
        sums.add(SurveyExports.hex(md.digest()) + "  " + name);
    }
}
