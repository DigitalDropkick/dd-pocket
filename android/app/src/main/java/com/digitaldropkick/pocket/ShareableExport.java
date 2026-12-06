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

    static void write(RfLedger db, Path output, Set<String> include) throws Exception {
        SQLiteDatabase sql = db.getReadableDatabase();
        long rows = 0;
        try (ZipOutputStream zip =
                new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(output)))) {
            sql.beginTransactionNonExclusive();
            List<String> sums = new ArrayList<>();
            try {
                SurveyExports.entry(zip, "measurements.jsonl");
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                DigestOutputStream out = new DigestOutputStream(zip, md);
                try (Cursor c = sql.rawQuery("SELECT row FROM observation ORDER BY rowid", null)) {
                    while (c.moveToNext()) {
                        JSONObject raw = new JSONObject(c.getString(0));
                        JSONObject safe = measurement(raw, include);
                        if (include.contains("label")
                                && !AssetRegistry.protocol(raw.optString("src")).isEmpty()) {
                            JSONObject claim =
                                    LiveRegistry.claim(
                                            sql,
                                            AssetRegistry.protocol(raw.optString("src")),
                                            raw.optString("addr").toUpperCase(Locale.ROOT));
                            if (claim != null) safe.put("equipment_name", claim.optString("name"));
                        }
                        SurveyExports.bytes(out, safe.toString());
                        rows++;
                    }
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
                sql.setTransactionSuccessful();
            } finally {
                sql.endTransaction();
            }
        }
    }
}
