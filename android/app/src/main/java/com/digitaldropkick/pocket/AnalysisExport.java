package com.digitaldropkick.pocket;

import android.content.Context;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.os.Build;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;
import org.json.*;

/**
 * A local analysis stream. Explicit ingestion ordinals survive VACUUM and late radio timestamps.
 */
final class AnalysisExport {
  static final int GPS = 1,
      ADDRESS = 2,
      NAMES = 4,
      CONTEXT = 8,
      ORIGINALS = 16,
      BACKEND = 32,
      PCAP = 64;
  static final int PRIVATE = GPS | ADDRESS | NAMES;
  static final String SCHEMA = "dd-pocket-analysis-v1";
  static final String[] CONTEXT_TABLES = {
    "asset",
    "asset_identity",
    "identity_note",
    "familiar_identity",
    "proximity",
    "site_reference",
    "site_expectation",
    "site_wifi_frequency",
    "site_edit",
    "site_revision",
    "site_note",
    "site_survey",
    "mesh_node"
  };
  static final String[] RUN_TABLES = {
    "field_run", "receiver_run", "write_health", "snapshot", "snapshot_member", "receipt"
  };
  static final String[] HEALTH_TABLES = {
    "observation",
    "session_event",
    "field_run",
    "receiver_run",
    "snapshot",
    "asset",
    "site_reference",
    "export_job"
  };

  static void create(SQLiteDatabase db) {
    db.execSQL(
        "CREATE TABLE analysis_stream(seq INTEGER PRIMARY KEY AUTOINCREMENT,kind TEXT NOT NULL,src"
            + " TEXT NOT NULL,k TEXT NOT NULL,UNIQUE(kind,src,k))");
    db.execSQL("CREATE TABLE analysis_instance(id TEXT PRIMARY KEY)");
    db.execSQL(
        "INSERT INTO analysis_instance VALUES(?)", new Object[] {UUID.randomUUID().toString()});
    db.execSQL("CREATE TABLE analysis_watermark(profile INTEGER PRIMARY KEY,seq INTEGER NOT NULL)");
    db.execSQL(
        "INSERT INTO analysis_stream(kind,src,k) SELECT 'observation',src,k FROM observation ORDER"
            + " BY rowid");
    db.execSQL(
        "INSERT INTO analysis_stream(kind,src,k) SELECT 'event','',CAST(seq AS TEXT) FROM"
            + " session_event ORDER BY seq");
    db.execSQL(
        "CREATE TRIGGER analysis_observation AFTER INSERT ON observation BEGIN INSERT INTO"
            + " analysis_stream(kind,src,k) VALUES('observation',NEW.src,NEW.k); END");
    db.execSQL(
        "CREATE TRIGGER analysis_event AFTER INSERT ON session_event BEGIN INSERT INTO"
            + " analysis_stream(kind,src,k) VALUES('event','',CAST(NEW.seq AS TEXT)); END");
    deletion(db, "observation", "observation", "src=OLD.src AND k=OLD.k");
    deletion(db, "session_event", "event", "k=CAST(OLD.seq AS TEXT)");
  }

  private static void deletion(SQLiteDatabase db, String table, String kind, String identity) {
    String where = "kind='" + kind + "' AND " + identity;
    db.execSQL(
        "CREATE TRIGGER analysis_remove_"
            + table
            + " AFTER DELETE ON "
            + table
            + " BEGIN INSERT INTO analysis_stream(kind,src,k) SELECT 'removed','',CAST(seq AS TEXT)"
            + " FROM analysis_stream WHERE "
            + where
            + "; DELETE FROM analysis_stream WHERE "
            + where
            + "; END");
  }

  static long water(SQLiteDatabase db, int profile) {
    return DatabaseUtils.longForQuery(
        db,
        "SELECT coalesce(max(seq),0) FROM analysis_watermark WHERE profile=?",
        new String[] {Integer.toString(profile)});
  }

  static void confirm(SQLiteDatabase db, int profile, long upper) {
    db.execSQL(
        "INSERT INTO analysis_watermark(profile,seq) VALUES(?,?) ON CONFLICT(profile) DO UPDATE SET"
            + " seq=max(seq,excluded.seq)",
        new Object[] {profile, upper});
  }

  static void check(String mode, int options) throws IOException {
    if (!Arrays.asList("complete", "incremental", "diagnostic", "period").contains(mode)
        || (options & ~127) != 0)
      throw new IOException("Unknown analysis mode or privacy selection.");
    if ((options & (ORIGINALS | CONTEXT | BACKEND | PCAP)) != 0 && (options & PRIVATE) != PRIVATE)
      throw new IOException(
          "Private originals, site context and native bundles require all three private fields.");
    if ((options & PCAP) != 0 && (options & BACKEND) == 0)
      throw new IOException("Original PCAPs require a linked native bundle.");
    if ("diagnostic".equals(mode) && options != 0)
      throw new IOException("Diagnostics contain aggregate fields only.");
  }

  static JSONObject safe(JSONObject raw, int opts) throws JSONException {
    Set<String> include = new HashSet<>();
    if ((opts & GPS) != 0) include.add("gps");
    if ((opts & ADDRESS) != 0) include.add("address");
    if ((opts & NAMES) != 0) include.add("ssid");
    JSONObject o = ShareableExport.measurement(raw, include);
    for (String k :
        new String[] {
          "received",
          "ingested_at",
          "rx_time",
          "time",
          "hop_start",
          "hop_limit",
          "count",
          "accuracy_m"
        }) if (raw.opt(k) instanceof Number) o.put(k, raw.get(k));
    if (raw.opt("via_mqtt") instanceof Boolean) o.put("via_mqtt", raw.get("via_mqtt"));
    if ((opts & ADDRESS) != 0)
      for (String k :
          new String[] {"source", "receiver_node", "relay_node", "from", "to", "packet_id"})
        if (raw.has(k)) o.put(k, raw.get(k));
    if ((opts & NAMES) != 0 && raw.has("name")) o.put("advertised_name", raw.optString("name"));
    if ((opts & GPS) != 0) {
      JSONObject f = raw.optJSONObject("observer_gps");
      if (f == null && RfEvidence.validFix(raw)) f = raw;
      if (RfEvidence.validFix(f)) {
        JSONObject fix = new JSONObject();
        for (String k : new String[] {"lat", "lon", "accuracy_m", "time"})
          fix.put(k, f.getDouble(k));
        o.put("receiver_fix", fix);
      }
    }
    if ((opts & ORIGINALS) != 0) o.put("retained_original", raw);
    return o;
  }

  private static JSONObject typedColumns(Cursor cursor) throws JSONException {
    JSONObject row = RfLedger.columns(cursor);
    for (int i = 0; i < cursor.getColumnCount(); i++) {
      if (cursor.getType(i) == Cursor.FIELD_TYPE_FLOAT)
        row.put(cursor.getColumnName(i), cursor.getDouble(i));
      if (cursor.isNull(i)) row.put(cursor.getColumnName(i), JSONObject.NULL);
    }
    return row;
  }

  private final ZipOutputStream zip;
  private final List<String> hashes = new ArrayList<>();
  private final JSONObject counts = new JSONObject();
  private final JSONObject sourceTotals = new JSONObject();
  private DigestOutputStream section;
  private String name;
  private long written;

  AnalysisExport(ZipOutputStream stream) {
    zip = stream;
  }

  void open(String entry) throws Exception {
    name = entry;
    written = 0;
    SurveyExports.entry(zip, entry);
    section = new DigestOutputStream(zip, MessageDigest.getInstance("SHA-256"));
  }

  void line(JSONObject value) throws Exception {
    SurveyExports.bytes(section, value.toString());
    written++;
  }

  void end() throws Exception {
    zip.closeEntry();
    hashes.add(SurveyExports.hex(section.getMessageDigest().digest()) + "  " + name);
    counts.put(name, written);
  }

  private void file(String entry, Path p) throws Exception {
    open(entry);
    try (InputStream in = Files.newInputStream(p)) {
      RetainedResults.copy(in, section);
    }
    written = 1;
    end();
  }

  private static String alias(String installation, String id) throws Exception {
    if (id.isEmpty()) return "";
    return SurveyExports.hex(
        MessageDigest.getInstance("SHA-256")
            .digest((installation + "\n" + id).getBytes(StandardCharsets.UTF_8)));
  }

  // One journal identity and one retained original for every export scope.
  void original(Cursor c, String install, int opts, PeriodIdentities identities) throws Exception {
    long last = c.getLong(0);
    boolean obs = "observation".equals(c.getString(1));
    int col = obs ? 4 : 7;
    if (c.isNull(col))
      throw new IOException("An indexed original is unavailable at cursor " + last + ".");
    JSONObject raw = new JSONObject(c.getString(col));
    String sid = c.getString(2);
    JSONObject projected = raw;
    if (!obs && "packet".equals(c.getString(6))) {
      projected = new JSONObject(raw.toString());
      projected.put("src", RfEvidence.LORA);
    }
    JSONObject fields = safe(projected, opts);
    if ((opts & ORIGINALS) != 0) fields.put("retained_original", raw);
    JSONObject r =
        new JSONObject()
            .put("record_id", install + "/" + last)
            .put("cursor", last)
            .put("kind", obs ? "observation" : "receiver_event")
            .put("journal_time_ms", c.getLong(obs ? 3 : 5))
            .put("session_ref", alias(install, sid))
            .put("measurement", fields);
    if (identities != null && obs) {
      String ref =
          identities.observe(c.getString(8), raw.optString("addr"), c.getLong(3), raw);
      if (!ref.isEmpty()) r.put("identity_ref", ref);
    }
    if (!obs) {
      String event = c.getString(6);
      r.put("event_type", (opts & ORIGINALS) != 0 ? event : safeKind(event));
    }
    String provenance =
        obs
            ? fields.optString("src")
            : ("packet".equals(c.getString(6))
                ? "USB receiving radio"
                : ("fix".equals(c.getString(6))
                    ? "Handset location provider"
                    : "Receiver journal"));
    r.put("source", provenance);
    sourceTotals.put(provenance, sourceTotals.optLong(provenance) + 1);
    if ((opts & ORIGINALS) != 0) {
      r.put("original_session_id", sid);
      if (!obs && "packet".equals(c.getString(6))) r.put("event_seq", c.getLong(9));
      String category = raw.optString("class",r.optString("event_type"));
      if (com.digitaldropkick.radio.BroadcastFacts.supported(provenance,category))
        r.put("interpretation", com.digitaldropkick.radio.BroadcastFacts.from(raw,provenance,category).json());
    }
    line(r);
  }

  static final String ORIGINAL_SQL =
      "SELECT a.seq,a.kind,coalesce(o.sid,e.sid,''),o.t,o.row,e.t,e.kind,e.row,o.src,a.k FROM"
          + " analysis_stream a LEFT JOIN observation o ON a.kind='observation' AND o.src=a.src"
          + " AND o.k=a.k LEFT JOIN session_event e ON a.kind='event' AND e.seq=CAST(a.k AS"
          + " INTEGER) WHERE ";

  private long records(
      SQLiteDatabase db,
      String install,
      long lower,
      long upper,
      int opts,
      ExportPeriod period,
      PeriodIdentities identities)
      throws Exception {
    open("records.jsonl");
    long last = lower, total = 0;
    String sql = ORIGINAL_SQL + "a.seq>? AND a.seq<=?"
            + (period == null
                ? ""
                : " AND coalesce(o.t,e.t)>=CAST(? AS INTEGER) AND coalesce(o.t,e.t)<CAST(? AS"
                      + " INTEGER)")
            + " ORDER BY a.seq LIMIT 256";
    while (last < upper) {
      int batch = 0;
      String[] bounds =
          period == null
              ? new String[] {"" + last, "" + upper}
              : new String[] {"" + last, "" + upper, "" + period.start, "" + period.end};
      try (Cursor c = db.rawQuery(sql, bounds)) {
        while (c.moveToNext()) {
          last = c.getLong(0);
          batch++;
          if ("removed".equals(c.getString(1))) {
            line(
                new JSONObject()
                    .put("record_id", install + "/" + last)
                    .put("cursor", last)
                    .put("kind", "removed")
                    .put("removed_record_id", install + "/" + c.getString(9)));
            total++;
            continue;
          }
          original(c, install, opts, identities);
          total++;
        }
      }
      if (period != null && batch < 256) break;
      if (batch == 0)
        throw new IOException("Incomplete ingestion index. Retry without advancing the cursor.");
    }
    end();
    return total;
  }

  static String safeKind(String k) {
    return Arrays.asList(
                "packet",
                "fix",
                "gnss",
                "nmea",
                "receipt",
                "scanner",
                "broadcast",
                "power",
                "phase",
                "health",
                "usb",
                "battery")
            .contains(k)
        ? k
        : "other";
  }

  private void context(
      SQLiteDatabase db, String install, String table, int opts, ExportPeriod period)
      throws Exception {
    open("context/" + table + ".jsonl");
    String filter = "";
    if (table.equals("receipt")) {
      // Private registry export and review sharing are independent choices.
      // Only the sender's opt-in projection belongs in an analysis ZIP. The
      // full form (even for a shared profile) stays in the local database.
      filter = (opts & CONTEXT) == 0
          ? "name NOT LIKE 'inventory-%' AND name NOT GLOB 'isolation/v1/*'"
              + " AND name NOT GLOB 'comparison/v1/*'"
          : "name NOT GLOB 'inventory-local-review/*' AND name NOT GLOB 'inventory-review/*'";
    }
    String[] args = null;
    if (period != null) {
      String overlaps = "started<? AND (ended IS NULL OR ended>=?)";
      if (table.equals("field_run") || table.equals("receiver_run")) filter = overlaps;
      if (table.equals("write_health"))
        filter = "sid IN (SELECT id FROM field_run WHERE " + overlaps + ")";
      if (table.equals("receipt")) filter = (opts & CONTEXT) == 0 ? "0" : "(name GLOB 'isolation/v1/*' OR name GLOB 'inventory-share/v1/*')";
      else if (!filter.isEmpty()) args = new String[] {"" + period.end, "" + period.start};
      if (table.equals("snapshot") || table.equals("snapshot_member")) {
        filter =
            table.equals("snapshot")
                ? "t>=? AND t<?"
                : "snapshot_id IN (SELECT id FROM snapshot WHERE t>=? AND t<?)";
        args = new String[] {"" + period.start, "" + period.end};
      }
    }
    try (Cursor c =
        db.rawQuery(
            "SELECT * FROM "
                + table
                + (filter.isEmpty() ? "" : " WHERE " + filter)
                + " ORDER BY rowid",
            args)) {
      while (c.moveToNext()) {
        JSONObject o = typedColumns(c);
        if (period != null && table.equals("receipt")) {
          JSONObject test = new JSONObject(o.getString("row"));
          if (!period.overlaps(test.getLong("started"),test.optLong("ended",Long.MAX_VALUE))) continue;
        }
        if (Arrays.asList(CONTEXT_TABLES).contains(table) || (opts & ORIGINALS) != 0) line(o);
        else {
          JSONObject view = new JSONObject();
          String sid = o.optString("sid", o.optString("id"));
          if (!sid.isEmpty()) view.put("reference", alias(install, sid));
          for (String k :
              new String[] {
                "t",
                "started",
                "ended",
                "duration",
                "measured",
                "received",
                "inserted",
                "duplicates",
                "failed"
              }) if (o.opt(k) instanceof Number) view.put(k, o.get(k));
          JSONObject body = o.has("body") ? new JSONObject(o.getString("body")) : o;
          String state = body.optString("state");
          if (Arrays.asList(
                  "complete",
                  "completed",
                  "collecting",
                  "partial",
                  "insufficient",
                  "stopped",
                  "interrupted",
                  "failed",
                  "listening",
                  "awaiting_usb",
                  "disconnected",
                  "paused")
              .contains(state)) view.put("state", state);
          if ("receiver_run".equals(table)) {
            for (String k :
                new String[] {
                  "seconds", "segments", "packets", "gps", "radio", "battery_percent", "native"
                }) if (body.has(k)) view.put(k, body.get(k));
            if (body.has("firmware"))
              view.put("firmware", RfEvidence.bounded(body.optString("firmware")));
            if ((opts & NAMES) != 0)
              for (String k : new String[] {"antenna", "model"})
                if (body.has(k)) view.put(k, body.get(k));
            if ((opts & ADDRESS) != 0 && body.has("node"))
              view.put("receiver_node", body.get("node"));
            JSONObject health = body.optJSONObject("usb_health");
            JSONObject h = health == null ? null : health.optJSONObject("counts");
            if (h != null) {
              JSONObject samples = new JSONObject();
              for (String k :
                  new String[] {
                    "frames",
                    "usb_bytes",
                    "usb_interruptions",
                    "packet_fresh",
                    "packet_local",
                    "packet_historical",
                    "packet_mqtt",
                    "gps_fixes"
                  }) if (h.opt(k) instanceof Number) samples.put(k, h.getLong(k));
              view.put("receiver_counts", samples);
            }
          } else if ("snapshot".equals(table)) {
            JSONObject raw = new JSONObject(o.getString("row"));
            for (String k : new String[] {"window_ms", "clipped", "measured_identity_count"})
              if (raw.opt(k) instanceof Number || raw.opt(k) instanceof Boolean)
                view.put(k, raw.get(k));
            JSONObject t = raw.optJSONObject("window_totals");
            if (t != null) {
              JSONObject safe = new JSONObject();
              for (String k :
                  new String[] {"rows", "measured_rows", "cached_rows", "historical_rows"})
                if (t.opt(k) instanceof Number) safe.put(k, t.getLong(k));
              view.put("window_totals", safe);
            }
          }
          line(view);
        }
      }
    }
    end();
  }

  static void savePeriod(Context c, Path file, String target, String name) throws Exception {
    android.content.ContentResolver cr = c.getContentResolver();
    boolean media = SurveyExports.DOWNLOADS.equals(target);
    android.net.Uri dest = SurveyExports.create(cr, target, media ? name : name + ".partial");
    try {
      String sourceSha = SurveyExports.digest(Files.newInputStream(file));
      try (OutputStream out = cr.openOutputStream(dest, "wt");
          InputStream in = Files.newInputStream(file)) {
        if (out == null) throw new IOException("Local folder unavailable");
        RetainedResults.copy(in, out);
      }
      if (!sourceSha.equals(SurveyExports.digest(cr.openInputStream(dest))))
        throw new IOException("Export verification failed");
      if (media) {
        android.content.ContentValues values = new android.content.ContentValues();
        values.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0);
        if (cr.update(dest, values, null, null) != 1)
          throw new IOException("Downloads did not publish the ZIP");
      } else {
        android.net.Uri finalFile =
            android.provider.DocumentsContract.renameDocument(cr, dest, name);
        if (finalFile == null) throw new IOException("Folder could not publish the ZIP");
        dest = finalFile;
        if (!sourceSha.equals(SurveyExports.digest(cr.openInputStream(dest))))
          throw new IOException("Published ZIP changed");
      }
    } catch (Exception failure) {
      try {
        if (media) cr.delete(dest, null, null);
        else android.provider.DocumentsContract.deleteDocument(cr, dest);
      } catch (Exception ignored) {
      }
      throw failure;
    }
  }

  static JSONObject write(
      Context c, RfLedger ledger, Path destination, String mode, int opts, Path backend)
      throws Exception {
    return write(c, ledger, destination, mode, opts, backend, null);
  }

  static JSONObject write(
      Context c,
      RfLedger ledger,
      Path destination,
      String mode,
      int opts,
      Path backend,
      ExportPeriod period)
      throws Exception {
    check(mode, opts);
    if ("period".equals(mode) != (period != null))
      throw new IOException("Missing or unexpected period.");
    if (((opts & BACKEND) != 0) != (backend != null))
      throw new IOException("Selected Termux archive unavailable.");
    SQLiteDatabase db = ledger.getReadableDatabase();
    String install = DatabaseUtils.stringForQuery(db, "SELECT id FROM analysis_instance", null);
    long lower = mode.equals("incremental") ? water(db, opts) : 0;
    long upper =
        DatabaseUtils.longForQuery(db, "SELECT coalesce(max(seq),0) FROM analysis_stream", null);
    long expected =
        DatabaseUtils.longForQuery(
            db,
            "SELECT count(*) FROM analysis_stream WHERE seq>? AND seq<=?",
            new String[] {Long.toString(lower), Long.toString(upper)});
    if (period != null) {
      expected =
          DatabaseUtils.longForQuery(
                  db,
                  "SELECT count(*) FROM observation o JOIN analysis_stream a ON"
                      + " a.kind='observation' AND a.src=o.src AND a.k=o.k WHERE o.t>=?1 AND o.t<?2"
                      + " AND a.seq<=?3",
                  new String[] {"" + period.start, "" + period.end, "" + upper})
              + DatabaseUtils.longForQuery(
                  db,
                  "SELECT count(*) FROM session_event e JOIN analysis_stream a ON a.kind='event'"
                      + " AND a.src='' AND a.k=CAST(e.seq AS TEXT) WHERE e.t>=?1 AND e.t<?2 AND"
                      + " a.seq<=?3",
                  new String[] {"" + period.start, "" + period.end, "" + upper});
    }
    boolean diagnostic = mode.equals("diagnostic");
    JSONObject manifest =
        new JSONObject()
            .put("schema", SCHEMA)
            .put("mode", mode)
            .put("installation_id", install)
            .put("product_commit", BuildConfig.PRODUCT_COMMIT)
            .put("version", BuildConfig.VERSION_NAME)
            .put("version_code", BuildConfig.VERSION_CODE)
            .put("database_schema", db.getVersion())
            .put("backend_fingerprint", BuildConfig.BACKEND_ID)
            .put("device_model", Build.MODEL)
            .put("android_api", Build.VERSION.SDK_INT)
            .put("created_utc", java.time.Instant.now().toString())
            .put("after_cursor", lower)
            .put("through_cursor", upper)
            .put("privacy_mask", opts)
            .put("position_role", "receiver")
            .put("rssi_unit", "dBm")
            .put("snr_unit", "dB")
            .put("frequency_unit", "MHz")
            .put("journal_time_unit", "Unix milliseconds")
            .put(
                "rf_receipt_time_unit",
                "Original receiver event time and rx_time use Unix seconds; normalized observation"
                    + " at, received and ingested_at use Unix milliseconds.")
            .put(
                "validation",
                new JSONObject()
                    .put(
                        "method",
                        "Ingestion range reconciliation, member SHA-256 and local destination"
                            + " readback before confirming the cursor.")
                    .put(
                        "field_acceptance",
                        "Build-specific physical results are maintained in the engineering"
                            + " ledger."))
            .put(
                "coverage",
                "Append-only phone observations and receiver events through the cursor. Context is"
                    + " a replaceable snapshot per table. Missing fields were unavailable or"
                    + " excluded.")
            .put("synchronization", "local file")
            .put(
                "message_handling",
                (opts & ORIGINALS) != 0
                    ? "Private originals and separate versioned broadcast clues. No communications content interpretation."
                    : "Private original records excluded.");
    JSONObject totals = new JSONObject();
    for (String t : HEALTH_TABLES)
      totals.put(t, DatabaseUtils.longForQuery(db, "SELECT count(*) FROM " + t, null));
    manifest.put("current_table_counts", totals);
    try (ZipOutputStream zip =
        new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(destination)))) {
      AnalysisExport out = new AnalysisExport(zip);
      PeriodIdentities identities =
          period == null ? null : new PeriodIdentities(c, db, period, opts);
      long n = diagnostic ? 0 : out.records(db, install, lower, upper, opts, period, identities);
      if (!diagnostic && n != expected) throw new IOException("Stream totals did not reconcile.");
      manifest
          .put("indexed_in_range", expected)
          .put("records_exported", n)
          .put("records_by_source", out.sourceTotals);
      manifest.put("interpretation", (opts & ORIGINALS) == 0 ? "withheld"
              : com.digitaldropkick.radio.BroadcastFacts.REVISION);
      out.open("summary.txt");
      SurveyExports.bytes(out.section, "DD Pocket · " + mode + " · " + n + " journal rows\n"
              + "Counts include distinct journal sources. USB events can have normalized LoRa copies.\n"
              + "Measurements can include older cached results. See measurement time and class.\n"
              + "BLE counts describe stored rows. Older scans may contain dual deliveries. "
              + "Private recording receipts, when available, report overlap separately.\n"
              + ((opts & ORIGINALS) == 0
                  ? "Broadcast interpretations withheld. Private originals were excluded."
                  : "Private records contain separate broadcast evidence, never proof of ownership."));
      out.written = 1;
      out.end();
      if (period != null) {
        manifest
            .put("window", period.description())
            .put(
                "coverage",
                "Retained phone journal rows within the time window and fixed ingestion ceiling."
                    + " Temporary-only sightings and undated deletions are outside this export."
                    + " Session summaries cover their whole overlapping session. Registry and"
                    + " selected site are current context.")
            .put(
                "privacy",
                "Keyed installation-local identity and equipment aliases allow exact matches across"
                    + " exports. Radio address rotation can create additional identities.")
            .put(
                "native_originals",
                backend == null
                    ? "Not selected or linked; journaled native observations are included."
                    : "Overlapping source files, see termux/results.zip.");
        out.open("identities.jsonl");
        for (JSONObject identity : identities.rows()) out.line(identity);
        out.end();
        manifest
            .put("identity_counts", identities.counts())
            .put("public_bluetooth_clues", identities.publicClues());
      }
      for (String t : RUN_TABLES) {

        if (diagnostic && !t.equals("write_health") && !t.equals("receiver_run")) continue;
        if ((t.equals("receipt") || t.equals("snapshot_member")) && (opts & ORIGINALS) == 0)
          continue;
        out.context(db, install, t, opts, period);
      }
      if ((opts & CONTEXT) != 0) {
        for (String t : CONTEXT_TABLES) out.context(db, install, t, opts, null);
        List<JSONObject> notes=OperatorContext.list(c,period==null?0:period.start,period==null?Long.MAX_VALUE:period.end,"");
        JSONObject document=OperatorContext.packet(notes);
        out.open("context/operator-context.json");
        out.line(document);
        out.end();
        manifest.put("operator_context_entries",notes.size());
      }
      PeriodAttachments attachments = new PeriodAttachments();
      LocalReports reports = new LocalReports(c.getFilesDir().toPath());
      if (period != null) {
        out.open("reports-index.jsonl");
        List<Path> chosen = attachments.phone(reports, period);
        for (Path report : chosen) {
          boolean ble = report.getParent().equals(reports.folder(true));
          boolean pending = report.getFileName().toString().endsWith(".pending");
          JSONObject index =
              new JSONObject()
                  .put("collection", ble ? "Bluetooth" : "Saved report")
                  .put("partial", pending)
                  .put("original_included", (opts & ORIGINALS) != 0);
          if (ble && !pending) {
            JSONObject reportData = LocalReports.read(report, true);
            BleArchive.Summary s = new BleArchive.Summary(reportData);
            JSONArray original = reportData.getJSONArray("observations"),
                summaries = new JSONArray();
            for (int i = 0; i < original.length(); i++)
              summaries.put(identities.archived(original.getJSONObject(i)));
            index
                .put("advertising_summaries", summaries)
                .put("ended_utc", reportData.getString("ended_utc"));
            index
                .put("started_utc", s.start)
                .put("addresses", s.addresses)
                .put("samples", s.samples)
                .put("outcome", s.outcome)
                .put("truncated", s.limited);
          }
          if ((opts & ORIGINALS) != 0)
            index.put(
                "path", "reports/" + report.getParent().getFileName() + "/" + report.getFileName());
          out.line(index);
        }
        out.end();
        if ((opts & ORIGINALS) != 0)
          for (Path p : chosen)
            out.file("reports/" + p.getParent().getFileName() + "/" + p.getFileName(), p);
        if (backend != null) {
          Path filtered =
              Files.createTempFile(c.getCacheDir().toPath(), "analysis-native-", ".zip");
          try {
            attachments.nativeFiles(backend, period, filtered);
            out.file("termux/results.zip", filtered);
          } finally {
            Files.deleteIfExists(filtered);
          }
        }
        manifest.put("attachment_coverage", attachments.coverage);
      } else {
        if ((opts & ORIGINALS) != 0)
          for (Path p : reports.list(false))
            out.file("reports/" + p.getParent().getFileName() + "/" + p.getFileName(), p);
        if (backend != null) out.file("termux/results.zip", backend);
      }
      out.finish(manifest);
    }
    return manifest;
  }

  void note(String text) throws Exception {
    open("summary.txt");
    SurveyExports.bytes(section,text);
    written=1;
    end();
  }

  void attach(String name, InputStream in) throws Exception {
    open(name);
    RetainedResults.copy(in, section);
    written = 1;
    end();
  }

  void finish(JSONObject manifest) throws Exception {
    manifest.put("entries", new JSONObject(counts.toString())).put("records_by_source", sourceTotals);
    open("manifest.json");
    line(manifest);
    end();
    SurveyExports.entry(zip, "SHA256SUMS");
    for (String h : hashes) SurveyExports.bytes(zip, h);
    zip.closeEntry();
  }
}
