package com.digitaldropkick.pocket;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.json.*;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;

/**
 * Strict allowlist: new metadata fields, labels, raw keys, coordinates and nested records cannot
 * leak by default.
 */
final class ShareableExport {
    private static final Set<String> KINDS =
            new HashSet<>(
                    Arrays.asList(
                            "advertisement",
                            "beacon",
                            "platform_update",
                            "platform_cache",
                            "classic_response",
                            "local_event",
                            "fresh",
                            "local",
                            "mqtt",
                            "unverified",
                            "undated",
                            "clock_uncertain",
                            "historical",
                            "historical_import",
                            "dwell",
                            "dwell_summary",
                            "simulated"));

    static JSONObject measurement(JSONObject raw, Set<String> include) throws JSONException {
        JSONObject safe = new JSONObject();
        String source = raw.optString("src"),
                kind = raw.optString("class"),
                path = raw.optString("path");
        safe.put(
                "src",
                Arrays.asList(RfEvidence.SOURCES).contains(source)
                                || PhoneBluetooth.PHONE.equals(source)
                        ? source
                        : "unclassified source");
        safe.put("class", KINDS.contains(kind) ? kind : "unclassified record");
        if (Arrays.asList("relayed", "no_hop_decrement", "unknown").contains(path))
            safe.put("path", path);
        for (String k :
                new String[] {
                    "rssi", "snr", "noise_dbm", "mhz", "channel", "samples", "at", "min", "max"
                }) {
            Object value = raw.opt(k);
            if (value instanceof Number && Double.isFinite(((Number) value).doubleValue()))
                safe.put(k, value);
        }
        if (include.contains("address")) safe.put("address", raw.optString("addr"));
        if (include.contains("ssid") && "wifi".equals(AssetRegistry.protocol(raw.optString("src"))))
            safe.put("ssid", raw.optString("name"));
        if (include.contains("gps") && RfEvidence.validFix(raw.optJSONObject("fix"))) {
            JSONObject f = raw.getJSONObject("fix"), position = new JSONObject();
            for (String k : new String[] {"lat", "lon", "accuracy_m", "time"})
                position.put(k, f.getDouble(k));
            safe.put("receiver_fix", position);
        }
        return safe;
    }

    // Opting in to equipment names must not turn a candidate or disputed label into a fact.
    static String reviewedName(JSONObject raw, JSONObject claim, boolean disputed) {
        if (claim == null || disputed || !"verified".equals(claim.optString("confidence"))
                || RadioLabel.contested(raw) || WifiRoles.wifi(raw) && !WifiRoles.accessPoint(raw))
            return "";
        try {
            JSONObject evidence = claim.optJSONObject("evidence");
            if (evidence == null && !claim.isNull("evidence"))
                evidence = new JSONObject(claim.getString("evidence"));
            if (!IdentityReconciliation.differences(IdentityReconciliation.remembered(evidence), raw).isEmpty())
                return "";
            return DeviceRecognition.text(claim,"name");
        } catch (JSONException malformed) {
            return "";
        }
    }

    // A local copy can run during a survey. Keep the writer available while ZIP compression runs.
    // Both upper bounds come from the same statement. A later deletion invalidates this snapshot
    // even if SQLite reuses a rowid. New rows above the boundary belong to the next copy.
    static final String BOUNDS =
            "SELECT (SELECT coalesce(max(rowid),0) FROM observation),"
                    + "(SELECT coalesce(max(seq),0) FROM analysis_stream)";
    static final String PAGE =
            "SELECT rowid,row FROM observation WHERE rowid>? AND rowid<=? ORDER BY rowid LIMIT 256";
    static final String REMOVED =
            "SELECT 1 FROM analysis_stream WHERE seq>? AND kind='removed' AND CAST(k AS INTEGER)<=? LIMIT 1";
    static final String REVIEWED =
            "SELECT i.protocol,i.addr,a.id,a.name,i.confidence,i.evidence FROM asset_identity i"
                    + " JOIN asset a ON a.id=i.asset_id WHERE i.confidence='verified'"
                    + " AND NOT EXISTS (SELECT 1 FROM receipt WHERE name=?||i.protocol||'/'||i.addr||'/'||a.id)";

    private static Map<String, JSONObject> labels(SQLiteDatabase sql) throws JSONException {
        Map<String, JSONObject> names = new HashMap<>();
        try (Cursor c = sql.rawQuery(REVIEWED, new String[] {InventoryBatch.DISPUTE})) {
            while (c.moveToNext()) {
                names.put(c.getString(0) + "|" + c.getString(1), RfLedger.columns(c));
            }
        }
        return names;
    }

    static boolean unchanged(Map<String, JSONObject> before, Map<String, JSONObject> after) {
        if (!before.keySet().equals(after.keySet())) return false;
        for (String key : before.keySet())
            if (!before.get(key).toString().equals(after.get(key).toString())) return false;
        return true;
    }

    static void write(RfLedger db, Path output, Set<String> include) throws Exception {
        SQLiteDatabase sql = db.getReadableDatabase();
        long high, sequence;
        try (Cursor c = sql.rawQuery(BOUNDS, null)) {
            if (!c.moveToFirst()) throw new IOException("Journal unavailable");
            high = c.getLong(0);
            sequence = c.getLong(1);
        }
        Map<String, JSONObject> names = include.contains("label") ? labels(sql) : null;
        long rows = 0, last = 0;
        try (ZipOutputStream zip =
                new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(output)))) {
            List<String> sums = new ArrayList<>();
            SurveyExports.entry(zip, "measurements.jsonl");
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            DigestOutputStream out = new DigestOutputStream(zip, md);
            while (last < high) {
                long previous = last;
                try (Cursor c = sql.rawQuery(PAGE, new String[] {"" + last, "" + high})) {
                    while (c.moveToNext()) {
                        last = c.getLong(0);
                        JSONObject raw = new JSONObject(c.getString(1));
                        JSONObject safe = measurement(raw, include);
                        if (names != null) {
                            JSONObject claim = names.get(ObservationWindow.identity(raw));
                            String name = reviewedName(raw, claim, false);
                            if (!name.isEmpty()) safe.put("equipment_name", name);
                        }
                        SurveyExports.bytes(out, safe.toString());
                        rows++;
                    }
                }
                if (last == previous) throw new IOException("Measurements changed. Retry the copy.");
            }
            try (Cursor c = sql.rawQuery(REMOVED, new String[] {"" + sequence, "" + sequence})) {
                if (c.moveToFirst() || (names != null && !unchanged(names, labels(sql))))
                    throw new IOException("Measurements or equipment labels changed. Retry the copy.");
            }
            zip.closeEntry();
            sums.add(SurveyExports.hex(md.digest()) + "  measurements.jsonl");
            JSONObject manifest =
                    new JSONObject()
                            .put("schema", "dd-pocket-shareable-measurements-v1")
                            .put("records", rows)
                            .put("included_private_fields", new JSONArray(include))
                            .put(
                                    "scope",
                                    "Android observation journal, including ingested native"
                                        + " measurements. Original files, messages, raw"
                                        + " metadata and private session identifiers are"
                                        + " excluded.");
            SurveyExports.entry(zip, "manifest.json");
            MessageDigest manifestHash = MessageDigest.getInstance("SHA-256");
            SurveyExports.bytes(new DigestOutputStream(zip, manifestHash), manifest.toString());
            zip.closeEntry();
            sums.add(SurveyExports.hex(manifestHash.digest()) + "  manifest.json");
            SurveyExports.entry(zip, "SHA256SUMS");
            for (String line : sums) SurveyExports.bytes(zip, line);
            zip.closeEntry();
        }
    }
}
