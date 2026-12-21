package com.digitaldropkick.pocket;

import android.app.job.*;
import android.content.*;
import android.content.pm.*;
import android.database.DatabaseUtils;
import android.net.Uri;
import android.os.*;
import android.util.AtomicFile;

import com.digitaldropkick.radio.StationEndpoint;

import org.json.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.ZipFile;

/** Only station starts create tickets. A changed destination cannot inherit an earlier ticket. */
final class StationOutbox {
    private static final int JOB = 841936;

    private static final class Declined extends IOException {}

    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();

    private static File folder(Context c) {
        return new File(c.getFilesDir(), "station-queue");
    }

    private static File[] pending(Context c) {
        File[] rows =
                folder(c).listFiles(x -> x.isFile() && x.getName().matches("Survey-[0-9]{6,10}"));
        if (rows == null) return new File[0];
        Arrays.sort(rows, Comparator.comparingInt(x -> Integer.parseInt(x.getName().substring(7))));
        return rows;
    }

    private static void write(File dest, JSONObject body) throws Exception {
        AtomicFile a = new AtomicFile(dest);
        FileOutputStream out = a.startWrite();
        try {
            out.write(body.toString().getBytes(StandardCharsets.UTF_8));
            a.finishWrite(out);
        } catch (IOException e) {
            a.failWrite(out);
            throw e;
        }
    }

    private static JSONObject read(File f) throws Exception {
        return new JSONObject(new String(new AtomicFile(f).readFully(), StandardCharsets.UTF_8));
    }

    static void reserve(Context c, File directory, JSONObject m) throws Exception {
        String target = StationMode.target(c);
        if (StationMode.LOCAL.equals(target)) return;
        if (!StationMode.valid(target)) throw new IOException("Choose a station destination");
        File dir = folder(c);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot open private queue");
        write(
                new File(dir, directory.getName()),
                new JSONObject().put("run", m.getString("run")).put("target", target));
        schedule(c);
    }

    static void ready(Context c, File dir) {
        if (new File(folder(c), dir.getName()).exists()) retry(c);
    }

    static void retry(Context c) {
        submit(c, () -> {});
    }

    static void submit(Context c, Runnable finished) {
        Context app = c.getApplicationContext();
        WORK.execute(
                () -> {
                    try {
                        drain(app);
                    } finally {
                        finished.run();
                    }
                });
    }

    static void schedule(Context c) {
        try {
            JobScheduler js = c.getSystemService(JobScheduler.class);
            if (js.getPendingJob(JOB) == null)
                js.schedule(
                        new JobInfo.Builder(JOB, new ComponentName(c, StationJob.class))
                                .setPersisted(true)
                                .setMinimumLatency(300000)
                                .setBackoffCriteria(300000, JobInfo.BACKOFF_POLICY_LINEAR)
                                .build());
        } catch (RuntimeException unavailable) {
            StationMode.settings(c).edit().putString("note", " · retry when Sweep reopens").apply();
        }
    }

    static boolean due(Context c) {
        return pending(c).length != 0 && !StationMode.settings(c).getBoolean("paused", false);
    }

    private static void drain(Context c) {
        SharedPreferences p = StationMode.settings(c);
        String note = "";
        int attempts = 0;
        String active = Rounds.prefs(c).getString("id", "");
        int remaining = 0;
        File[] pending = pending(c);
        List<File> ordered = Arrays.asList(pending);
        // Resume after the last attempted ticket even when several older runs need review.
        String previous = p.getString("attempted", "");
        for (int i = 0; i < pending.length; i++) {
            if (previous.equals(pending[i].getName())) {
                Collections.rotate(ordered, -i - 1);
                break;
            }
        }
        for (File t : ordered) {
            try {
                JSONObject ticket = read(t);
                if (active.equals(ticket.getString("run"))) continue;
                File dir = SweepSessions.find(c, t.getName());
                JSONObject m = SweepSessions.read(dir);
                if (!StationMode.station(m) || !m.getString("run").equals(ticket.getString("run")))
                    throw new IOException();
                if (!m.has("sha256")) {
                    remaining++;
                    note = " · awaiting archive";
                    continue;
                }
                if (!ticket.getString("target").equals(StationMode.target(c))) {
                    remaining++;
                    note = " · previous destination required";
                    continue;
                }
                if (p.getBoolean("paused", false) || attempts >= 3) {
                    remaining++;
                    continue;
                }
                if (!StationMode.preflight(c).isEmpty()) {
                    remaining++;
                    note = " · safety hold";
                    continue;
                }
                attempts++;
                p.edit()
                        .putString("attempted", t.getName())
                        .putInt("pending", pending(c).length - (active.isEmpty() ? 0 : 1))
                        .putString("note", " · verifying")
                        .apply();
                if (!send(c, dir, m, ticket)) {
                    remaining++;
                    note = " · unconfirmed, retry queued";
                    attempts = 3; // network hold, rotate at retry
                    continue;
                }
                if (!t.delete() && t.exists()) throw new IOException();
            } catch (Declined rejected) {
                remaining++;
                note = " · archive declined, kept locally";
            } catch (Exception held) {
                remaining++;
                note = " · check archive or station profile";
            }
        }
        p.edit().putInt("pending", remaining).putString("note", note).apply();
        if (remaining > 0 && !p.getBoolean("paused", false)) schedule(c);
    }

    static boolean matches(
            JSONObject r, String run, String digest, String seal, long rows, String name) {
        return r != null
                && r.optInt("version") == 1
                && r.optLong("received", 0) > 0
                && run.equals(r.optString("run"))
                && digest.equals(r.optString("digest"))
                && seal.equals(r.optString("sealed"))
                && name.equals(r.optString("receiver"))
                && r.optLong("rows", -1) == rows
                && (r.optLong("added", -1) == 0 || r.optLong("added", -1) == rows);
    }

    static void authorize(StationEndpoint site, RfLedger db) throws Exception {
        if (!site.installation.equals(
                DatabaseUtils.stringForQuery(
                        db.getReadableDatabase(), "SELECT id FROM analysis_instance", null)))
            throw new IOException("Station profile belongs to another installation");
    }

    private static JSONObject manifest(File zip) throws Exception {
        try (ZipFile z = new ZipFile(zip);
                InputStream stream = z.getInputStream(z.getEntry("manifest.json"))) {
            return new JSONObject(RfFeed.read(stream));
        }
    }

    private static boolean send(Context c, File dir, JSONObject meta, JSONObject ticket)
            throws Exception {
        SharedPreferences p = StationMode.settings(c);
        String raw = p.getString("profile", "");
        StationEndpoint site = new StationEndpoint(raw, BuildConfig.DEBUG);
        if (!ticket.getString("target").equals(site.binding())) throw new IOException();
        File source = new File(dir, "evidence.zip"), analysis = new File(dir, "station-run.zip");
        String seal = meta.getString("sha256");
        if (!seal.equals(SurveyExports.digest(new FileInputStream(source))))
            throw new IOException();
        try (RfLedger db = new RfLedger(c, false)) {
            authorize(site, db);
            if (!analysis.exists()) {
                RunEvidence item =
                        RunEvidence.list(c, db.getReadableDatabase(), dir.getName()).get(0);
                File part = new File(dir, "station-run.part");
                item.write(c, db, part, RunEvidence.ALL, false);
                android.system.Os.rename(part.getPath(), analysis.getPath());
            }
        }
        if (analysis.length() > StationEndpoint.MAX || source.length() > StationEndpoint.MAX)
            throw new Declined();
        RunEvidence.verify(analysis);
        JSONObject header = manifest(analysis), scope = header.getJSONObject("run");
        String run = ticket.getString("run");
        long count = header.getLong("records_exported");
        JSONObject sources = header.getJSONObject("records_by_source");
        for (Iterator<String> it = sources.keys(); it.hasNext(); )
            if (!Arrays.asList(RfEvidence.BLE, RfEvidence.WIFI, "Receiver journal")
                    .contains(it.next())) throw new Declined();
        if (!run.equals(scope.getString("id"))
                || !seal.equals(scope.getJSONObject("sweep").getString("sha256"))
                || !RunEvidence.ALL.equals(scope.getString("source"))
                || !site.installation.equals(header.getString("installation_id")))
            throw new IOException();
        String digest = SurveyExports.digest(new FileInputStream(analysis));
        File record = new File(dir, "delivery.json");
        if (record.isFile() && matches(read(record), run, digest, seal, count, site.name))
            return true;
        String pkg = "com.digitaldropkick.pocket.sweep" + (BuildConfig.DEBUG ? ".debug" : "");
        String authority = pkg + ".delivery";
        PackageManager pm = c.getPackageManager();
        ProviderInfo provider = pm.resolveContentProvider(authority, 0);
        if (provider == null
                || !pkg.equals(provider.packageName)
                || pm.checkSignatures(c.getPackageName(), pkg) != PackageManager.SIGNATURE_MATCH)
            throw new IOException();
        if (p.getBoolean("paused", false)
                || !raw.equals(p.getString("profile", ""))
                || !StationMode.preflight(c).isEmpty()) return false;
        Bundle reply;
        try (ParcelFileDescriptor a =
                        ParcelFileDescriptor.open(analysis, ParcelFileDescriptor.MODE_READ_ONLY);
                ParcelFileDescriptor b =
                        ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY)) {
            Bundle extras = new Bundle();
            extras.putParcelable("runFile", a);
            extras.putParcelable("sweepFile", b);
            extras.putString("profile", raw);
            extras.putString("digest", digest);
            extras.putString("seal", seal);
            reply =
                    c.getContentResolver()
                            .call(Uri.parse("content://" + authority), "deliver", null, extras);
        }
        if (reply != null && reply.getBoolean("declined", false)) throw new Declined();
        if (reply == null || !reply.containsKey("receipt")) return false;
        JSONObject r = new JSONObject(reply.getString("receipt"));
        if (!matches(r, run, digest, seal, count, site.name)) return false;
        write(record, r);
        p.edit()
                .putLong("last", r.getLong("received"))
                .putLong("lastCount", count)
                .putString("lastFolder", dir.getName())
                .putString("note", "")
                .apply();
        return true;
    }
}
