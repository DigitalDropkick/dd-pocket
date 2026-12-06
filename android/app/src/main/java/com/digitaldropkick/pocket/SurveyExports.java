package com.digitaldropkick.pocket;

import android.app.job.*;
import android.content.*;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Environment;
import android.provider.*;

import org.json.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.zip.*;

/** Local-only export queue. A remote acknowledgement needs a separate authenticated interface. */
final class SurveyExports {
    static final String PREF = "survey-exports",
            DOWNLOADS = "downloads",
            AUTH = "com.android.externalstorage.documents";
    static final String DIRECTORY = Environment.DIRECTORY_DOWNLOADS + "/DDK-Surveys/";
    static final int JOB = 7404, SWEEP = 7405, WORK = 7406;

    static boolean allowed(Uri tree) {
        try {
            return "content".equals(tree.getScheme())
                    && AUTH.equals(tree.getAuthority())
                    && DocumentsContract.isTreeUri(tree);
        } catch (RuntimeException e) {
            return false;
        }
    }

    static String target(Context c) {
        return c.getSharedPreferences(PREF, 0).getString("target", DOWNLOADS);
    }

    // The caller commits the queue row with the survey, then submits the Android work item.
    static boolean recordCompletion(Context c, RfLedger db, String id, String kind) {
        return !db.demo && c.getSharedPreferences(PREF, 0).getBoolean("auto", false)
                && record(c, db, id, kind);
    }

    static void enqueue(Context c, RfLedger db, String id, String kind) {
        record(c, db, id, kind);
        schedule(c);
    }

    private static boolean record(Context c, RfLedger db, String id, String kind) {
        if (db.demo
                || !id.matches("(?:[0-9a-f]{32}|[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})")
                || !Arrays.asList("receiver", "android", "termux").contains(kind))
            throw new IllegalArgumentException("Unknown survey");
        ContentValues row = new ContentValues();
        row.put("id", id);
        row.put("kind", kind);
        row.put("target", target(c));
        row.put("updated", System.currentTimeMillis());
        boolean inserted = db.getWritableDatabase().insertWithOnConflict(
                "export_job", null, row, SQLiteDatabase.CONFLICT_IGNORE) != -1;
        if (inserted) ensureSweep(c);
        return inserted;
    }

    private static void ensureSweep(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        ComponentName name = new ComponentName(c, ExportJob.class);
        try {
            if (js.getPendingJob(SWEEP) == null)
                js.schedule(new JobInfo.Builder(SWEEP, name)
                        .setPeriodic(15 * 60_000).setPersisted(true).build());
        } catch (IllegalStateException | SecurityException unavailable) {
            android.util.Log.w("DDPocketExport", "Android deferred the periodic export job");
        }
    }

    static void resumePending(Context c, RfLedger db) {
        try (Cursor pending = db.getReadableDatabase().rawQuery(
                "SELECT 1 FROM export_job WHERE state='pending' LIMIT 1", null)) {
            if (pending.moveToFirst()) schedule(c);
        }
    }

    static void schedule(Context c) {
        ensureSweep(c);
        JobScheduler js = c.getSystemService(JobScheduler.class);
        JobInfo job = new JobInfo.Builder(WORK, new ComponentName(c, ExportJob.class))
                .setOverrideDeadline(1000).build();
        // Android 13 work items are transient. SQLite and the persisted sweep survive reboot.
        try {
            js.enqueue(job, new JobWorkItem(new Intent()));
        } catch (IllegalStateException | SecurityException unavailable) {
            android.util.Log.w("DDPocketExport", "Android deferred the immediate export job");
        }
    }

    static void retry(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js.getPendingJob(JOB) == null)
            js.schedule(new JobInfo.Builder(JOB, new ComponentName(c, ExportJob.class))
                    .setMinimumLatency(30_000).setPersisted(true).build());
    }

    static String hex(byte[] bytes) {
        StringBuilder s = new StringBuilder();
        for (byte v : bytes) {
            s.append(Character.forDigit((v >> 4) & 15, 16)).append(Character.forDigit(v & 15, 16));
        }
        return s.toString();
    }

    static String digest(InputStream in) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream src = in) {
            if (src == null) throw new IOException("File unavailable");
            byte[] b = new byte[32768];
            int n;
            while ((n = src.read(b)) != -1) md.update(b, 0, n);
        }
        return hex(md.digest());
    }

    static void bytes(OutputStream out, String line) throws IOException {
        out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
    }

    static void entry(ZipOutputStream out, String name) throws IOException {
        ZipEntry e = new ZipEntry(name);
        e.setTime(315532800000L);
        out.putNextEntry(e);
    }

    static void bundle(Context c, RfLedger db, String id, String kind, File file) throws Exception {
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        try (FileOutputStream fo = new FileOutputStream(file);
                ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(fo))) {
            entry(zip, "survey.jsonl");
            DigestOutputStream out = new DigestOutputStream(zip, hash);
            if ("termux".equals(kind)) {
                try (BufferedReader in =
                        new BufferedReader(
                                new InputStreamReader(
                                        new RfFeed(c, db).open("lora-" + id + ".jsonl"),
                                        StandardCharsets.UTF_8))) {
                    String line = in.readLine();
                    if (line == null) throw new IOException("Missing sealed journal");
                    JSONObject h = new JSONObject(line);
                    JSONObject s = h.getJSONObject("session");
                    if (!id.equals(s.optString("id"))
                            || s.isNull("ended")
                            || !"dd-pocket-lora-session-v1".equals(h.optString("schema")))
                        throw new IOException("Survey is unsealed");
                    bytes(out, line);
                    while ((line = in.readLine()) != null) bytes(out, line);
                }
            } else {
                SQLiteDatabase sql = db.getReadableDatabase();
                sql.beginTransactionNonExclusive();
                try {
                    String q =
                            kind.equals("receiver")
                                    ? "SELECT body FROM receiver_run WHERE id=? AND ended IS NOT"
                                          + " NULL"
                                    : "SELECT id,started AS started_ms,ended AS ended_ms,duration"
                                          + " AS seconds,sources,state,measured FROM field_run"
                                          + " WHERE id=? AND state!='collecting'";
                    try (Cursor cur = sql.rawQuery(q, new String[] {id})) {
                        if (!cur.moveToFirst())
                            throw new IOException("Survey is still active or missing");
                        bytes(
                                out,
                                new JSONObject()
                                        .put("schema", "dd-pocket-survey-v1")
                                        .put("source", kind)
                                        .put(
                                                "session",
                                                kind.equals("receiver")
                                                        ? new JSONObject(cur.getString(0))
                                                        : RfLedger.columns(cur))
                                        .toString());
                    }
                    try (Cursor cur =
                            sql.rawQuery(
                                    "SELECT seq,kind,t,row FROM session_event WHERE sid=? ORDER BY"
                                        + " seq",
                                    new String[] {id})) {
                        while (cur.moveToNext())
                            bytes(
                                    out,
                                    new JSONObject()
                                            .put("seq", cur.getLong(0))
                                            .put("kind", cur.getString(1))
                                            .put("at_ms", cur.getLong(2))
                                            .put("record", new JSONObject(cur.getString(3)))
                                            .toString());
                    }
                    if ("android".equals(kind)) {
                        try (Cursor cur =
                                sql.rawQuery(
                                        "SELECT received,inserted,duplicates,failed FROM"
                                            + " write_health WHERE sid=?",
                                        new String[] {id})) {
                            if (cur.moveToFirst())
                                bytes(
                                        out,
                                        new JSONObject()
                                                .put("kind", "write_health")
                                                .put("record", RfLedger.columns(cur))
                                                .toString());
                        }
                        try (Cursor cur =
                                sql.rawQuery(
                                        "SELECT row FROM observation WHERE sid=? ORDER BY t,k",
                                        new String[] {id})) {
                            while (cur.moveToNext())
                                bytes(
                                        out,
                                        new JSONObject()
                                                .put("kind", "observation")
                                                .put("record", new JSONObject(cur.getString(0)))
                                                .toString());
                        }
                    }
                    sql.setTransactionSuccessful();
                } finally {
                    sql.endTransaction();
                }
            }
            out.flush();
            zip.closeEntry();
            entry(zip, "SHA256SUMS");
            bytes(zip, hex(hash.digest()) + "  survey.jsonl");
            zip.closeEntry();
            zip.finish();
            zip.flush();
            fo.getFD().sync();
        }
    }

    static Uri existing(ContentResolver cr, String target, String name) throws IOException {
        boolean defaults = DOWNLOADS.equals(target);
        Uri root = defaults ? MediaStore.Downloads.EXTERNAL_CONTENT_URI : Uri.parse(target);
        if (!defaults && !allowed(root)) throw new IOException("Choose a local folder");
        Uri query =
                defaults
                        ? root
                        : DocumentsContract.buildChildDocumentsUriUsingTree(
                                root, DocumentsContract.getTreeDocumentId(root));
        String[] cols =
                defaults
                        ? new String[] {"_id", "_display_name"}
                        : new String[] {"document_id", "_display_name"};
        String where = defaults ? "relative_path=? AND _display_name=?" : null;
        String[] args = defaults ? new String[] {DIRECTORY, name} : null;
        try (Cursor cur = cr.query(query, cols, where, args, null)) {
            if (cur == null) throw new IOException("Folder unavailable");
            while (cur.moveToNext())
                if (name.equals(cur.getString(1)))
                    return defaults
                            ? ContentUris.withAppendedId(root, cur.getLong(0))
                            : DocumentsContract.buildDocumentUriUsingTree(root, cur.getString(0));
        }
        return null;
    }

    static Uri create(ContentResolver cr, String target, String name) throws IOException {
        if (DOWNLOADS.equals(target)) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, "application/zip");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, DIRECTORY);
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new IOException("Downloads unavailable");
            return uri;
        }
        Uri root = Uri.parse(target);
        if (!allowed(root)) throw new IOException("Local folder grant required");
        Uri u =
                DocumentsContract.createDocument(
                        cr,
                        DocumentsContract.buildDocumentUriUsingTree(
                                root, DocumentsContract.getTreeDocumentId(root)),
                        "application/octet-stream",
                        name);
        if (u == null) throw new IOException("Folder is read only");
        return u;
    }

    static void export(
            Context c, RfLedger db, String id, String kind, String target, String stagedUri)
            throws Exception {
        ContentResolver cr = c.getContentResolver();
        SQLiteDatabase sql = db.getWritableDatabase();
        File dir = new File(c.getFilesDir(), "survey-outbox");
        if (!dir.isDirectory() && !dir.mkdir()) throw new IOException("Outbox unavailable");
        File frozen = new File(dir, id + ".zip");
        if (!frozen.exists()) {
            File temp = new File(dir, id + ".partial");
            bundle(c, db, id, kind, temp);
            if (!temp.renameTo(frozen)) throw new IOException("Outbox staging failed");
        }
        String sha = digest(new FileInputStream(frozen));
        String name = "dd-pocket-" + kind + "-" + id + "-" + sha.substring(0, 16) + ".zip";
        boolean media = DOWNLOADS.equals(target);
        Uri dest = existing(cr, target, name);
        if (dest != null) {
            if (!sha.equals(digest(cr.openInputStream(dest)))
                    && !(media && dest.toString().equals(stagedUri)))
                throw new IOException("Existing file integrity mismatch");
            if (sha.equals(digest(cr.openInputStream(dest)))) {
                seal(cr, media, dest);
                done(sql, id, dest, sha);
                return;
            }
        }
        Uri stage = stagedUri.isEmpty() ? null : Uri.parse(stagedUri);
        if (stage == null) {
            // A final name is visible only after verification. Recover the exact staging object
            // after process death.
            String partial = ".ddp-" + id + "-" + sha.substring(0, 16) + ".partial";
            stage = existing(cr, target, partial);
            if (stage == null) stage = create(cr, target, partial);
            sql.execSQL(
                    "UPDATE export_job SET staging=? WHERE id=?",
                    new Object[] {stage.toString(), id});
        }
        try (InputStream in = new FileInputStream(frozen);
                OutputStream out = cr.openOutputStream(stage, "rwt")) {
            if (out == null) throw new IOException("Folder is unwritable");
            byte[] b = new byte[32768];
            int n;
            while ((n = in.read(b)) != -1) out.write(b, 0, n);
        }
        if (!sha.equals(digest(cr.openInputStream(stage))))
            throw new IOException("Read-back integrity mismatch");
        if (media) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (cr.update(stage, v, null, null) != 1)
                throw new IOException("Cannot finalize Downloads file");
            dest = stage;
        } else {
            dest = DocumentsContract.renameDocument(cr, stage, name);
            if (dest == null) throw new IOException("Folder does not support atomic rename");
        }
        if (!sha.equals(digest(cr.openInputStream(dest))))
            throw new IOException("Final file integrity mismatch");
        done(sql, id, dest, sha);
    }

    private static void seal(ContentResolver cr, boolean media, Uri dest) {
        if (media) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(dest, v, null, null);
        }
    }

    private static void done(SQLiteDatabase sql, String id, Uri dest, String sha) {
        sql.execSQL(
                "UPDATE export_job SET state='exported',uri=?,sha=?,detail='',staging='',updated=?"
                    + " WHERE id=?",
                new Object[] {dest.toString(), sha, System.currentTimeMillis(), id});
    }
}
