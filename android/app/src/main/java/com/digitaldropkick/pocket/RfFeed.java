package com.digitaldropkick.pocket;

import android.content.*;
import android.net.Uri;
import android.provider.DocumentsContract;

import org.json.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class RfFeed {
    static final String DIRECTORY = "/data/data/com.termux/files/home/DD-Pocket-Reports",
            AUTH = "com.termux.documents";
    static final String[] NAMES = {
        "lora-field.json",
        "rf-wifi.json",
        "instrument-health.json",
        "collection.json",
        "site-review.json"
    };
    final Context context;
    final RfLedger db;
    final Map<String, String> previous = new HashMap<>();
    boolean linked, loraReadable, wifiReadable;
    String status = "Reports folder unlinked";

    RfFeed(Context c, RfLedger db) {
        context = c;
        this.db = db;
    }

    static boolean allowed(Uri tree) {
        try {
            return "content".equals(tree.getScheme())
                    && AUTH.equals(tree.getAuthority())
                    && DIRECTORY.equals(DocumentsContract.getTreeDocumentId(tree));
        } catch (RuntimeException e) {
            return false;
        }
    }

    Uri tree() {
        String val =
                context.getSharedPreferences("DashboardActivity", 0)
                        .getString("termux_report_folder", "");
        Uri u = Uri.parse(val);
        return allowed(u) ? u : null;
    }

    InputStream open(String name) throws IOException {
        if (!Arrays.asList(NAMES).contains(name) && !name.matches("lora-[a-f0-9]{32}\\.jsonl"))
            throw new IOException("Unknown report");
        Uri root = tree();
        if (root == null) throw new IOException("Reports folder unlinked");
        InputStream in =
                context.getContentResolver()
                        .openInputStream(
                                DocumentsContract.buildDocumentUriUsingTree(
                                        root, DIRECTORY + "/" + name));
        if (in == null) throw new IOException("Report unavailable");
        return in;
    }

    static String read(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) {
            if (b.size() + n > 1024 * 1024) throw new IOException("Report too large");
            b.write(buf, 0, n);
        }
        return b.toString("UTF-8");
    }

    void refresh() throws Exception {
        loraReadable = false;
        wifiReadable = false;
        if (db.demo) {
            linked = false;
            status = "Synthetic training fixture";
            return;
        }
        if (tree() == null) {
            linked = false;
            status = "Reports folder unlinked";
            return;
        }
        linked = false;
        status = "Termux folder linked";
        boolean any = false;
        String error = "";
        for (String name : NAMES) {
            try (InputStream in = open(name)) {
                String content = read(in);
                if (!content.equals(previous.get(name))) {
                    ingest(name, new JSONObject(content));
                    previous.put(name, content);
                }
                any = true;
                if (name.equals("lora-field.json")) loraReadable = true;
                if (name.equals("rf-wifi.json")) wifiReadable = true;
            } catch (FileNotFoundException e) {
                previous.remove(name);
            } catch (Exception e) {
                previous.remove(name);
                error = "Unavailable report · " + name;
            }
        }
        linked = any;
        status =
                !error.isEmpty()
                        ? error
                        : any
                                ? "Termux reports linked"
                                : "Linked folder · awaiting readable receipts";
    }

    void ingest(String name, JSONObject doc) throws JSONException {
        String schema = doc.optString("schema");
        boolean queued = false;
        android.database.sqlite.SQLiteDatabase sql = db.getWritableDatabase();
        sql.beginTransaction();
        try {
            switch (name) {
                case "lora-field.json":
                    {
                        if (!schema.equals("dd-pocket-lora-field-v1"))
                            throw new JSONException("LoRa receipt");
                        JSONObject session = doc.getJSONObject("session");
                        String sid = session.getString("id");
                        if (!sid.matches("[a-f0-9]{32}")) throw new JSONException("Session ID");
                        JSONArray packets = doc.getJSONArray("packets");
                        if (session.optInt("gps") != 1) doc.put("fixes", new JSONArray());
                        for (int i = 0; i < Math.min(96, packets.length()); i++) {
                            JSONObject p = packets.getJSONObject(i);
                            if (session.optInt("gps") != 1) p.remove("observer_gps");
                            db.add(RfEvidence.packet(p, sid));
                        }
                        db.receipt(
                                RfEvidence.LORA,
                                new JSONObject()
                                        .put("state", session.getString("state"))
                                        .put("session", sid)
                                        .put("at", RfEvidence.ms(session, "heartbeat")));
                        db.receipt("lora-feed", doc);
                        android.content.SharedPreferences settings =
                                context.getSharedPreferences(SurveyExports.PREF, 0);
                        if (!db.demo && settings.getBoolean("auto", false)) {
                            JSONArray history = doc.optJSONArray("history");
                            for (int h = 0; history != null && h < history.length(); h++) {
                                JSONObject saved = history.optJSONObject(h);
                                if (saved != null
                                        && RfEvidence.ms(saved, "ended")
                                                >= settings.getLong("enabled_at", Long.MAX_VALUE))
                                    queued |= SurveyExports.recordCompletion(
                                            context, db, saved.getString("id"), "termux");
                            }
                        }
                        break;
                    }
                case "rf-wifi.json":
                    {
                        if (!schema.equals("dd-pocket-wifi-field-v1"))
                            throw new JSONException("Beacon receipt");
                        JSONObject channels = doc.getJSONObject("channels");
                        long newest = 0;
                        String survey = doc.getString("survey");
                        for (Iterator<String> it = channels.keys(); it.hasNext(); ) {
                            String k = it.next();
                            JSONObject ch = channels.getJSONObject(k);
                            long t = RfEvidence.ms(ch, "time");
                            newest = Math.max(t, newest);
                            if (!"observed".equals(ch.optString("status"))) continue;
                            JSONArray rows = ch.getJSONArray("observations");
                            for (int i = 0; i < Math.min(rows.length(), 128); i++) {
                                JSONObject r = rows.getJSONObject(i);
                                String mac = r.getString("bssid");
                                db.add(
                                        RfEvidence.event(
                                                        RfEvidence.NATIVE,
                                                        survey + "/" + k + "/" + mac,
                                                        mac,
                                                        r.optString("ssid"),
                                                        t,
                                                        "dwell",
                                                        r.optDouble("rssi_avg"),
                                                        r.getInt("samples"))
                                                .put("mhz", ch.getInt("frequency_mhz"))
                                                .put("survey", survey)
                                                .put("site", doc.optString("site"))
                                                .put("min", r.opt("rssi_min"))
                                                .put("max", r.opt("rssi_max")));
                            }
                        }
                        db.receipt(
                                RfEvidence.NATIVE,
                                new JSONObject()
                                        .put("state", doc.optString("state", "dwell"))
                                        .put("session", survey)
                                        .put("at", newest));
                        db.receipt("wifi-feed", doc);
                        break;
                    }
                default:
                    if (name.equals("instrument-health.json") && schema.equals(ReportModel.HEALTH))
                        db.receipt("recovery", doc);
                    else if (name.equals("collection.json") && schema.equals(ReportModel.SESSION))
                        db.receipt("collection", doc);
                    else if (name.equals("site-review.json") && schema.equals(ReportModel.SITE))
                        db.receipt("site", doc);
                    else throw new JSONException("Unknown receipt schema");
            }
            sql.setTransactionSuccessful();
        } finally {
            sql.endTransaction();
        }
        if (queued) SurveyExports.schedule(context);
    }

    /**
     * Re-read a complete sealed survey for explicit export. Never send the receiver fix as node
     * position.
     */
    int export(String sid, boolean station, boolean receiverGps, OutputStream out)
            throws Exception {
        if (db.demo) throw new IOException("Training data is isolated");
        JSONArray nativeSessions = db.queryJson("SELECT body FROM receiver_run WHERE id=?", sid);
        if (nativeSessions.length() > 0) {
            JSONObject session = nativeSessions.getJSONObject(0);
            if (session.isNull("ended") || !station)
                throw new IOException("Choose a completed station export");
            int count = 0;
            Set<String> fixes = new HashSet<>();
            try (android.database.Cursor cursor =
                    db.getReadableDatabase()
                            .rawQuery(
                                    "SELECT seq,row FROM session_event WHERE sid=? AND"
                                        + " kind='packet' ORDER BY seq",
                                    new String[] {sid})) {
                while (cursor.moveToNext()) {
                    JSONObject p =
                            new JSONObject(cursor.getString(1)).put("seq", cursor.getLong(0));
                    JSONObject rf = RfEvidence.stationRecord(p, sid, session.optString("antenna"));
                    if (rf == null) continue;
                    JSONObject pos = RfEvidence.receiverPosition(p, session, receiverGps);
                    if (pos != null && fixes.add(pos.getString("ident"))) {
                        SurveyExports.bytes(out, pos.toString());
                        count++;
                    }
                    SurveyExports.bytes(out, rf.toString());
                    count++;
                }
            }
            return count;
        }
        try (BufferedReader r =
                        new BufferedReader(
                                new InputStreamReader(
                                        open("lora-" + sid + ".jsonl"), StandardCharsets.UTF_8));
                BufferedWriter w =
                        new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8))) {
            String line = readLine(r);
            if (line == null) throw new IOException("Empty survey");
            JSONObject head = new JSONObject(line), session = head.getJSONObject("session");
            if (!"dd-pocket-lora-session-v1".equals(head.optString("schema"))
                    || !sid.equals(session.optString("id")))
                throw new IOException("Survey mismatch");
            if (!station) {
                w.write(line);
                w.newLine();
            }
            int count = 0;
            Set<String> writtenFixes = new HashSet<>();
            while ((line = readLine(r)) != null) {
                JSONObject p = new JSONObject(line);
                if (station) {
                    if (!"packet".equals(p.optString("kind"))) continue;
                    JSONObject rec = RfEvidence.stationRecord(p, sid, session.optString("antenna"));
                    if (rec == null) continue;
                    JSONObject fix =
                            receiverGps ? RfEvidence.receiverPosition(p, session, true) : null;
                    if (fix != null && writtenFixes.add(fix.getString("ident"))) {
                        w.write(fix.toString());
                        w.newLine();
                        count++;
                    }
                    line = rec.toString();
                }
                w.write(line);
                w.newLine();
                count++;
            }
            return count;
        }
    }

    private static String readLine(BufferedReader r) throws IOException {
        StringBuilder b = new StringBuilder();
        int c;
        while ((c = r.read()) != -1 && c != '\n') {
            if (b.length() >= 16384) throw new IOException("Invalid survey row");
            b.append((char) c);
        }
        return c == -1 && b.length() == 0 ? null : b.toString();
    }
}
