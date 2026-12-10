package com.digitaldropkick.pocket;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.nio.file.Path;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.json.*;

/** The app's previously opened, validated backend summaries may outlive the bridge. */
final class LegacySiteSurveys {
  static final String PREFIX = "inventory-legacy-survey/";
  static final String FIELDKIT = "Termux FieldKit Wi-Fi";

  static long time(String v) {
    if (v == null || v.isEmpty()) return 0;
    try {
      return Instant.parse(v).toEpochMilli();
    } catch (DateTimeException ignored) {
    }
    for (DateTimeFormatter f :
        new DateTimeFormatter[] {
          DateTimeFormatter.ISO_LOCAL_DATE_TIME, DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
        })
      try {
        return LocalDateTime.parse(v, f).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
      } catch (DateTimeException ignored) {
      }
    return 0;
  }

  static void retain(RfLedger db, JSONObject report) throws JSONException {
    String schema = report.optString("schema");
    boolean field = ReportModel.FIELDKIT.equals(schema);
    if (!field && !ReportModel.ROOT_SURVEY.equals(schema)) return;
    JSONObject meta = report.optJSONObject(field ? "source" : "session");
    if (meta == null || !meta.optString("id").matches("[a-f0-9]{32}")) return;
    String key = PREFIX + meta.getString("id");
    SQLiteDatabase sql = db.getWritableDatabase();
    JSONObject inventory = report.optJSONObject("inventory");
    JSONArray rows =
        field
            ? report.optJSONArray("observations")
            : inventory == null ? null : inventory.optJSONArray("observations");
    if (rows == null) return;
    JSONObject receipt =
        new JSONObject()
            .put("source", field ? FIELDKIT : RfEvidence.NATIVE)
            .put("title", meta.optString("title"))
            .put("session", meta.optString("session_id"))
            .put("site", meta.optString("site"))
            .put("indexed_at", System.currentTimeMillis())
            .put("capture", meta.optString("captured"))
            .put("state", meta.optString("state", "completion unverified"))
            .put("evidence", meta.getString("id"))
            .put("limit", report.optString("limitation"));
    JSONArray retained = new JSONArray();
    for (int i = 0; i < rows.length(); i++) {
      JSONObject r = rows.optJSONObject(i);
      if (r == null || !r.optString("bssid").matches("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}")) continue;
      JSONObject item =
          new JSONObject()
              .put("bssid", r.getString("bssid").toUpperCase(Locale.ROOT))
              .put("name", r.optString("ssid"))
              .put("mhz", r.optInt("frequency_mhz", r.optInt("frequency")))
              .put("samples", r.optInt("samples", 1));
      for (String col : new String[] {"rssi_avg", "rssi_min", "rssi_max", "rssi", "level"})
        if (r.has(col) && !r.isNull(col)) item.put(col, r.get(col));
      retained.put(item);
    }
    receipt.put("original_rows", rows.length()).put("observations", retained);
    // Keep the first detailed projection as scope evidence. Reopening the same result is
    // idempotent.
    android.content.ContentValues v = new android.content.ContentValues();
    v.put("name", key);
    v.put("row", receipt.toString());
    sql.insertWithOnConflict("receipt", null, v, SQLiteDatabase.CONFLICT_IGNORE);
  }

  static int existing(Context ctx, RfLedger db) throws Exception {
    int unreadable = 0;
    LocalReports local = new LocalReports(ctx.getFilesDir().toPath());
    for (Path p : local.list(false)) {
      if (Thread.currentThread().isInterrupted()) throw new android.os.OperationCanceledException();
      String name = p.getFileName().toString();
      try {
        if (name.endsWith(".json") && p.getParent().equals(local.folder(true))) {
          String id = "archive-" + name.substring(0, name.length() - 5);
          if (!row(db, "archive-index/" + id))
            ArchivedObservations.index(db, p, LocalReports.read(p, true));
        } else if (name.startsWith("Root-Wi-Fi-survey_") || name.startsWith("FieldKit-Wi-Fi_"))
          retain(db, LocalReports.read(p, false));
      } catch (java.io.IOException | JSONException damaged) {
        unreadable++;
      }
    }
    RetainedResults cache = new RetainedResults(ctx);
    for (Map.Entry<String, ?> pref :
        ctx.getSharedPreferences("saved-result-library", 0).getAll().entrySet()) {
      if (!pref.getKey().startsWith("view.")
          || !(pref.getValue() instanceof String)
          || row(db, PREFIX + pref.getKey().substring(5))) continue;
      try {
        Path f = cache.cacheFile((String) pref.getValue());
        if (java.nio.file.Files.isRegularFile(f)) retain(db, RetainedResults.json(f));
      } catch (java.io.IOException | JSONException damaged) {
        unreadable++;
      }
    }
    return unreadable;
  }

  static boolean row(RfLedger db, String name) {
    try (Cursor c =
        db.getReadableDatabase()
            .rawQuery("SELECT 1 FROM receipt WHERE name=?", new String[] {name})) {
      return c.moveToFirst();
    }
  }

  static void project(
      HistoricalSurveys b,
      SQLiteDatabase db,
      long from,
      long until,
      int daylight,
      long indexedUntil)
      throws JSONException {
    try (Cursor c =
        db.rawQuery(
            "SELECT row FROM receipt WHERE name>=? AND name<? ORDER BY name",
            new String[] {PREFIX, PREFIX + "~"})) {
      while (c.moveToNext()) {
        JSONObject doc = new JSONObject(c.getString(0));
        if (doc.optLong("indexed_at") > indexedUntil) continue;
        String src = doc.getString("source");
        boolean field = FIELDKIT.equals(src);
        String title = doc.optString("title"),
            sid = doc.optString("session"),
            id = "capture/" + (title.isEmpty() ? doc.getString("evidence") : title);
        if (field) id = "capture/fieldkit-" + doc.getString("evidence");
        else if (!sid.isEmpty()) {
          id = "survey/" + sid;
          b.registerCapture(title, id);
        }
        else id = b.aliases.getOrDefault(title, id);
        long t = time(doc.optString("capture"));
        if (t > 0 && (t < from || t >= until)) continue;
        HistoricalSurveys.Survey s = b.surveys.computeIfAbsent(id, HistoricalSurveys.Survey::new);
        s.methods.add(src);
        if (s.label.isEmpty()) s.label = title;
        if (s.hint.isEmpty()) s.hint = doc.optString("site");
        if (s.status.equals("no completion receipt")) s.status = doc.optString("state");
        if (t > 0) {
          s.first = Math.min(s.first, t);
          s.last = Math.max(s.last, t);
        }
        JSONArray entries = doc.getJSONArray("observations");
        if (field || t <= 0) {
          s.excluded += entries.length();
          s.limitation =
              field
                  ? "FieldKit cache age unverified. Rows are available in Saved results."
                  : "Original survey time unavailable";
          continue;
        }
        ZonedDateTime at = Instant.ofEpochMilli(t).atZone(b.zone);
        int hour = at.getHour();
        if ((daylight == 1 && (hour < 7 || hour >= 19))
            || (daylight == 2 && hour >= 7 && hour < 19)) continue;
        s.limitation =
            "Original report aggregates use survey capture time. Per-beacon timing is unavailable.";
        Set<String> present = s.reportIdentityFrequencies;
        for (int i = 0; i < entries.length(); i++) {
          JSONObject r = entries.getJSONObject(i);
          String addr = r.getString("bssid"), identity = "wifi|" + addr;
          int mhz = r.optInt("mhz");
          String channel = identity + "|" + mhz;
          if (!present.add(channel)
              || b.originalNativeKeys.contains(id + "|" + addr + "|" + mhz)
              || s.nativeFrequencies.contains(channel)) {
            s.duplicates++;
            continue;
          }
          HistoricalSurveys.Stat x =
              s.identities.computeIfAbsent(identity, HistoricalSurveys.Stat::new);
          double dbm = r.optDouble("rssi_avg");
          x.add(t, RfEvidence.signal(src, dbm) ? dbm : null, at.toLocalDate().toString(), hour);
          x.sourceSignal(src, RfEvidence.signal(src, dbm) ? dbm : null);
          x.methods.add(src);
          if (!r.optString("name").isEmpty() && t >= x.nameTime) {
            x.name = r.optString("name");
            x.nameTime = t;
          }
          if (RfEvidence.signal(src, r.optDouble("rssi_min")))
            x.weakest = Math.min(x.weakest, r.optInt("rssi_min"));
          if (RfEvidence.signal(src, r.optDouble("rssi_max")))
            x.strongest = Math.max(x.strongest, r.optInt("rssi_max"));
          int samples = r.optInt("samples", 1);
          x.samples += samples;
          s.samples += samples;
          s.strongest = Math.max(s.strongest, x.strongest);
          if (mhz > 0) {
            x.frequencies.add(mhz);
            s.coverage.add(mhz);
          }
          s.rows++;
          s.reportRows++;
          s.hour[hour]++;
          x.reportRows++;
          s.rowsBySource.merge(src, 1L, Long::sum);
          s.idsBySource.computeIfAbsent(src, k -> new HashSet<>()).add(identity);
          s.countsBySource
              .computeIfAbsent(src, k -> new HashMap<>())
              .merge(identity, 1L, Long::sum);
        }
      }
    }
  }
}
