package com.digitaldropkick.pocket;

import android.database.sqlite.SQLiteDatabase;

import org.json.*;

import java.nio.file.*;
import java.time.Instant;

/**
 * Each BLE archive row is one historical aggregate. Its sample count never creates artificial
 * packets.
 */
final class ArchivedObservations {
    static void index(RfLedger ledger, Path file, JSONObject report) throws Exception {
        BleArchive.Summary checked = new BleArchive.Summary(report);
        String id = "archive-" + file.getFileName().toString().replace(".json", "");
        if (ledger.queryJson("SELECT row FROM receipt WHERE name=?", "archive-index/" + id).length()
                > 0) return;
        SQLiteDatabase sql = ledger.getWritableDatabase();
        sql.beginTransactionNonExclusive();
        try {
            JSONArray rows = report.getJSONArray("observations");
            int dated = 0;
            for (int i = 0; i < rows.length(); i++) {
                JSONObject raw = rows.getJSONObject(i);
                String addr = AssetRegistry.address("ble", raw.getString("address"));
                String last = raw.optString("last_seen_utc", "");
                if (last.isEmpty())
                    continue; // The original aggregate remains accessible in the archive.
                long at = Instant.parse(last).toEpochMilli();
                JSONObject e =
                        RfEvidence.event(
                                        RfEvidence.BLE,
                                        id + "/" + i,
                                        addr,
                                        raw.optString("name"),
                                        at,
                                        "historical_import",
                                        raw.getDouble("rssi_avg"),
                                        raw.getInt("samples"))
                                .put("session", id)
                                .put("min", raw.getInt("rssi_min"))
                                .put("max", raw.getInt("rssi_max"))
                                .put("raw_ref", file.getFileName() + "#/observations/" + i)
                                .put("provenance", "Saved BLE aggregate")
                                .put("first_reported", raw.optString("first_seen_utc"))
                                .put("archive_truncated", checked.limited);
                ledger.add(e);
                dated++;
            }
            ledger.receipt(
                    "archive-index/" + id,
                    new JSONObject()
                            .put("report", file.getFileName().toString())
                            .put("addresses", checked.addresses)
                            .put("samples", checked.samples)
                            .put("dated_rows", dated)
                            .put("undated_rows", rows.length() - dated));
            sql.setTransactionSuccessful();
        } finally {
            sql.endTransaction();
        }
    }
}
