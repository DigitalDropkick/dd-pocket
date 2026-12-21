package com.digitaldropkick.pocket;

import android.app.job.*;
import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import android.util.AtomicFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.zip.*;
import org.json.*;

/**
 * The folder index belongs to Pocket. The source journals remain its original record of evidence.
 */
final class SweepSessions {
  private static final String META = "session.json";
  private static final String PENDING = "sweep-pending-receipts";
  private static final java.util.concurrent.Executor RECEIPTS =
      java.util.concurrent.Executors.newSingleThreadExecutor();

  static File root(Context c) {
    return new File(c.getFilesDir(), "sweeps");
  }

  static File[] folders(Context c) {
    File[] dirs =
        root(c).listFiles(f -> f.isDirectory() && f.getName().matches("Survey-[0-9]{6,10}"));
    if (dirs == null) return new File[0];
    Arrays.sort(dirs, (a, b) -> Integer.compare(number(b), number(a)));
    return dirs;
  }

  private static int number(File dir) {
    return Integer.parseInt(dir.getName().substring(7));
  }

  static JSONObject read(File dir) throws Exception {
    return new JSONObject(
        new String(new AtomicFile(new File(dir, META)).readFully(), StandardCharsets.UTF_8));
  }

  private static void write(File dir, JSONObject value) throws IOException {
    AtomicFile target = new AtomicFile(new File(dir, META));
    FileOutputStream out = target.startWrite();
    try {
      out.write(value.toString().getBytes(StandardCharsets.UTF_8));
      target.finishWrite(out);
    } catch (IOException e) {
      target.failWrite(out);
      throw e;
    }
  }

  static synchronized void begin(Context c, String id) throws Exception {
    begin(c,id,"",0);
  }

  static synchronized void begin(Context c, String id, String series, int slice) throws Exception {
    File[] old = folders(c);
    File dir =
        new File(
            root(c),
            String.format(Locale.ROOT, "Survey-%06d", old.length == 0 ? 1 : number(old[0]) + 1));
    if (!dir.mkdirs()) throw new IOException("Could not create survey directory");
    JSONObject session = new JSONObject()
            .put("schema", "dd-pocket-sweep-v1")
            .put("folder", dir.getName())
            .put("run", id)
            .put("receiver_model", android.os.Build.MODEL)
            .put("receiver_manufacturer", android.os.Build.MANUFACTURER)
            .put("receiver_api", android.os.Build.VERSION.SDK_INT)
            .put("capture_product_commit", BuildConfig.PRODUCT_COMMIT)
            .put("started", System.currentTimeMillis())
            .put("status", "recording");
    if (!series.isEmpty()) {
      session.put("collector",StationMode.PROFILE).put("series",series).put("slice",slice);
    }
    write(dir,session);
    if (!series.isEmpty()) {
      try { StationOutbox.reserve(c,dir,session); }
      catch (Exception problem) {
        write(dir,session.put("status","failed").put("ended",System.currentTimeMillis())
                .put("outcome","Station queue unavailable · no recording started"));
        throw problem;
      }
    }

  }

  static File find(Context c, String folder) throws FileNotFoundException {
    if (folder == null || !folder.matches("Survey-[0-9]{6,10}"))
      throw new FileNotFoundException("Select a saved survey");
    File dir = new File(root(c), folder);
    if (!dir.isDirectory()) throw new FileNotFoundException("Missing survey");
    return dir;
  }

  static synchronized File ended(Context c, String id, String outcome) {
    File sealed = null;
    try {
      for (File dir : folders(c)) {
        JSONObject m = read(dir);
        if (!id.equals(m.optString("run"))) continue;
        SharedPreferences p = Rounds.prefs(c);
        if (p.getBoolean("nativeWasSweep", false) && id.equals(p.getString("nativeOwner", "")))
          m.put("closing_native_session", p.getString("nativeId", ""));
        if (p.getLong(SweepLimit.END, 0) > 0) {
          m.put("planned_stop_ms", p.getLong(SweepLimit.WALL, 0))
              .put("planned_duration_ms", p.getLong(SweepLimit.END, 0) - p.getLong("start", 0))
              .put("stop_basis", "elapsed")
              .put("powered_guard", true)
              .put("thermal_policy", p.getLong(SweepLimit.UNTIL,0)>0 ? "supervised_first_cycle" : "standard")
              .put("supervised_ms", Math.max(0,p.getLong(SweepLimit.UNTIL,0)-p.getLong("start",0)));
          if (m.optLong("supervised_ms") > 0)
            m.put("supervised_limit_deci_c", SweepLimit.ATTENDED_STOP);
          if (p.contains("guardTemperature") && p.getLong("guardAt",0)>=p.getLong("start",0))
            m.put("guard_battery_deci_c", p.getInt("guardTemperature",0))
                .put("guard_elapsed_ms", p.getLong("guardAt",0)-p.getLong("start",0));
          long elapsed = android.os.SystemClock.elapsedRealtime() - p.getLong("start", 0);
          if (elapsed >= 0 && p.getLong("boot", -2) == android.provider.Settings.Global.getInt(
              c.getContentResolver(), "boot_count", -1)) m.put("elapsed_duration_ms", elapsed);
        }
        if (StationMode.station(m)) {
          m.put("filter_request",p.getBoolean(StationFilters.KEY,false)?"company_service":"ad_type")
              .put("stop_basis","managed_station").put("thermal_policy","standard")
              .put("planned_duration_ms",StationMode.PERIOD);
          if (id.equals(p.getString("lastRun",""))) {
            m.put("elapsed_duration_ms",android.os.SystemClock.elapsedRealtime()-p.getLong("start",0));
            if (p.contains("guardTemperature") && p.getLong("guardAt",0)>=p.getLong("start",0))
              m.put("guard_battery_deci_c",p.getInt("guardTemperature",0));
          }
        }
        m.put("ended", System.currentTimeMillis())
            .put("outcome", outcome)
            .put("native_status", p.getString("nativeNote", ""))
            .put("profile", p.getBoolean("root", false) ? p.getString("rootProfile", "") : "")
            .put("classic_requested", p.getBoolean("classic", false))
            .put("classic_interval_minutes",p.getInt("classicMinutes",0))
            .put("native_group_size",p.getInt("groupSize",0))
            .put("cycle_minutes", p.getInt("cycle", 10))
            .put("requested_repeat_minutes", p.getInt("requestedCycle", 0))
            .put("root_requested", p.getBoolean("root", false))
            .put("usb_status", p.getString("usbNote", ""))
            .put("gps_requested", p.getBoolean("roundGps", false))
            .put("motion_requested", p.getBoolean(ReceiverContext.OPTION, false))
            .put("mesh_filter_requested", p.getBoolean(BleWindow.MESH, false))
            .put("status", "saving");
        write(dir, m);
        sealed = dir;
        break;
      }
    } catch (Exception e) {
      android.util.Log.e("Sweep", "Could not finalize survey index", e);
    }
    schedule(c);
    return sealed;
  }

  // Android can defer an ordinary persisted job beyond its deadline during idle.
  // For a short managed pass, hand off only after the journal worker has drained.
  // Keep the persisted job as the crash fallback. Do not hold a wake lock, touch
  // a receiver, or delay closing the foreground service to package the archive.
  static boolean quickCandidate(JSONObject m) {
    long start=m.optLong("started"), end=m.optLong("ended");
    long planned=m.optLong("planned_duration_ms",-1);
    long elapsed=m.optLong("elapsed_duration_ms",-1);
    // Closing the last child and draining its journal can put a nominal 30-minute
    // timer just over the wall-time boundary. This affects dispatch only. It never
    // changes a recorder deadline, thermal guard, journal limit or recovery check.
    boolean timed="elapsed".equals(m.optString("stop_basis")) && planned>0
        && planned<=30*60_000L && elapsed>=planned && elapsed-planned<=10_000L;
    return "saving".equals(m.optString("status")) && start>0 && end>=start
        && (end-start<=30*60_000L || timed) && !m.has("sha256")
        && (StationMode.station(m) || m.optString("outcome").startsWith("Completed"))
        && !m.optBoolean("root_requested", true) && !m.optBoolean("gps_requested", true)
        && m.optString("closing_native_session").isEmpty()
        && m.optString("usb_status").isEmpty();
  }

  private static final Set<File> PUBLISHING = java.util.concurrent.ConcurrentHashMap.newKeySet();

  static void afterDrain(Context c, File dir) {
    Context app=c.getApplicationContext();
    new Thread(()->{
      try (RfLedger ledger=new RfLedger(app,false)) {
        publish(app,ledger,dir,true);
      } catch(Exception unavailable) {
        android.util.Log.w("Sweep","Archive remains queued");
      }
    },"sweep-closed-pass").start();
  }

  static boolean publish(Context c,RfLedger ledger,File dir,boolean immediate) throws Exception {
    if(!PUBLISHING.add(dir)) return false;
    try {
      // The other publisher may already have finished since the folder listing.
      JSONObject m=read(dir);
      if(!"saving".equals(m.optString("status"))) return true;
      if(immediate) {
        String active=Rounds.prefs(c).getString("id","");
        if(!quickCandidate(m) || (!active.isEmpty() && (!StationMode.station(m) || active.equals(m.optString("run"))))) return false;
        SQLiteDatabase db=ledger.getReadableDatabase();
        String prefix=prefix(m);
        if(openChildren(db,prefix))return false;
        try(Cursor limit=db.rawQuery("SELECT 1 FROM observation WHERE sid IN "+MEMBERS
                +" LIMIT 1 OFFSET 12000",new String[]{prefix})){
          if(limit.moveToFirst())return false;
        }
        m.put("archive_dispatch","after_writer_drain");
      }
      try {
        return build(c,ledger,dir,m);
      } catch(Exception problem) {
        if(immediate) return false;
        failure(dir,m,problem);
        return true;
      }
    } finally {PUBLISHING.remove(dir);}
  }

  static void nativeReceipt(Context c, String owner, String sid, JSONObject value) {
    if (!RoundNative.archiveCandidate(true, owner, sid, value)) return;
    Context app = c.getApplicationContext();
    String key = owner + "/" + sid;
    SharedPreferences pending = app.getSharedPreferences(PENDING, 0);
    // Survive the handoff from the broadcast receiver to the writer. A later Sweep cannot
    // claim this receipt. The save job also drains it if the process exits mid-write.
    pending.edit().putString(key, value.toString()).apply();
    RECEIPTS.execute(() -> {
      try (RfLedger db = new RfLedger(app, false)) {
        storePending(db.getWritableDatabase(), pending, key);
      } catch (Exception unavailable) {
        // Keep the receipt pending for the archive job or an explicit repack.
      }
    });
  }

  private static void storePending(SQLiteDatabase db, SharedPreferences pending, String key)
      throws JSONException {
    String encoded = pending.getString(key, "");
    int slash = key.indexOf('/');
    if (slash <= 0 || encoded.isEmpty()) return;
    String owner = key.substring(0, slash), sid = key.substring(slash + 1);
    JSONObject value = new JSONObject(encoded);
    if (!RoundNative.archiveCandidate(true, owner, sid, value)) return;
    db.beginTransactionNonExclusive();
    try {
      // The original ownership link normally exists. A process death immediately after
      // dispatch can interrupt that first write. Restore only the dispatcher's exact link.
      db.execSQL("INSERT OR IGNORE INTO receipt(name,row) VALUES(?,?)",
          new Object[]{CycleCoverage.key(owner, sid), new JSONObject().put("source", RfEvidence.NATIVE).toString()});
      db.execSQL("INSERT OR IGNORE INTO receipt(name,row) VALUES(?,?)",
          new Object[]{"sweep-native/" + sid, encoded});
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
    pending.edit().remove(key).apply();
  }

  static String receiptProblem(String sid, JSONObject receipt) {
    if (receipt != null && RoundNative.recoveryBlocked(sid, receipt))
      return "managed Wi-Fi recovery unverified";
    if (receipt == null || !RoundNative.verified("session", receipt, sid, 0))
      return "terminal recovery receipt unavailable";
    String state = receipt.optString("state");
    if (!RoundNative.completedGroup(state)) return "incomplete native capture · " + state;
    return RoundNative.measuredPlan(receipt.optString("profile"), receipt)
        ? "" : "short or unverified channel timing";
  }

  static boolean published(String owner, String sid, JSONObject receipt) {
    return RoundNative.archiveCandidate(true, owner, sid, receipt)
        && "available".equals(receipt.optString("originals"));
  }

  // Termux writes session.json first. Only the later terminal receipt knows whether its
  // no-replace publication succeeded. A same-name file or successful restore proves neither.
  static boolean matchesOriginal(BufferedInputStream in, JSONObject receipt) throws IOException {
    in.mark(131072);
    try (ZipInputStream zip = new ZipInputStream(new FilterInputStream(in) {
      @Override public void close() {} // The caller will stream the original, without rewriting it.
    })) {
      ZipEntry first = zip.getNextEntry();
      if (first == null || !"session.json".equals(first.getName())) return false;
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      byte[] buf = new byte[4096];
      int n;
      while ((n = zip.read(buf)) != -1) {
        if (bytes.size() + n > 65536) return false;
        bytes.write(buf, 0, n);
      }
      JSONObject inner = new JSONObject(bytes.toString("UTF-8"));
      for (String key : new String[] {"id", "profile", "state", "survey"}) {
        if (!receipt.optString(key).equals(inner.optString(key))) return false;
      }
      in.reset();
      return true;
    } catch (JSONException malformed) {
      return false;
    }
  }

  static void preserveOriginals(File dest, String expected, Map<String, String> candidate)
      throws Exception {
    if (!dest.exists()) return;
    if (!SurveyExports.digest(new FileInputStream(dest)).equals(expected))
      throw new IOException("Previous ZIP checksum unverified. Kept the existing file.");
    try (ZipFile prior = new ZipFile(dest)) {
      Enumeration<? extends ZipEntry> entries = prior.entries();
      while (entries.hasMoreElements()) {
        ZipEntry entry = entries.nextElement();
        if (!entry.getName().startsWith("native/")) continue;
        if (!SurveyExports.digest(prior.getInputStream(entry)).equals(candidate.get(entry.getName())))
          throw new IOException("Rebuild would lose or replace native evidence. Kept previous ZIP.");
      }
    }
  }

  static void schedule(Context c) {
    JobScheduler js = c.getSystemService(JobScheduler.class);
    if (js.getPendingJob(841932) == null)
      js.schedule(
          new JobInfo.Builder(841932, new ComponentName(c, SweepSaveJob.class))
              .setPersisted(true)
              .setMinimumLatency(3000)
              .setOverrideDeadline(10000)
              .build());
  }

  static final String MEMBERS =
      "(SELECT substr(name,length(?1)+1) FROM receipt WHERE name GLOB ?1||'*')";

  static String prefix(JSONObject m) throws JSONException {
    return "coverage-owner/" + m.getString("run") + "/";
  }

  static synchronized boolean repack(Context c, String folder) throws Exception {
    File dir = find(c, folder);
    JSONObject m = read(dir);
    if (!m.has("ended") || (StationMode.station(m) && m.has("sha256"))) return false;
    write(dir, m.put("status", "saving"));
    schedule(c);
    return true;
  }

  private static void jsonFile(
      ZipOutputStream zip, Map<String, String> sums, String name, String value) throws Exception {
    member(zip, sums, name, new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8)));
  }

  private static void member(
      ZipOutputStream zip, Map<String, String> sums, String name, InputStream in) throws Exception {
    try (InputStream src = in) {
      MessageDigest d = MessageDigest.getInstance("SHA-256");
      SurveyExports.entry(zip, name);
      byte[] b = new byte[65536];
      int n;
      while ((n = src.read(b)) != -1) {
        zip.write(b, 0, n);
        d.update(b, 0, n);
      }
      zip.closeEntry();
      sums.put(name, SurveyExports.hex(d.digest()));
    }
  }

  private static long rows(
      ZipOutputStream zip,
      Map<String, String> sums,
      String name,
      SQLiteDatabase db,
      String sql,
      String prefix)
      throws Exception {
    MessageDigest d = MessageDigest.getInstance("SHA-256");
    SurveyExports.entry(zip, name);
    DigestOutputStream out = new DigestOutputStream(zip, d);
    long n = 0;
    try (Cursor c = db.rawQuery(sql, new String[] {prefix})) {
      while (c.moveToNext()) {
        JSONObject row = RfLedger.columns(c);
        for (String key : new String[] {"row", "body"})
          if (row.has(key)) row.put(key, new JSONObject(row.getString(key)));
        SurveyExports.bytes(out, row.toString());
        n++;
      }
    }
    zip.closeEntry();
    sums.put(name, SurveyExports.hex(d.digest()));
    return n;
  }

  static final String SELECT_OBS =
      "SELECT o.src,o.k,o.sid,o.identity,o.t,o.row FROM observation o WHERE o.sid IN " + MEMBERS;
  static final String SELECT_EVENTS =
      "SELECT e.seq,e.sid,e.kind,e.t,e.row FROM session_event e WHERE e.sid IN " + MEMBERS;

  private static boolean openChildren(SQLiteDatabase db, String prefix) {
    try (Cursor c =
        db.rawQuery(
            "SELECT 1 FROM field_run WHERE id IN "
                + MEMBERS
                + " AND state='collecting' UNION ALL SELECT 1 FROM receiver_run WHERE id IN "
                + MEMBERS
                + " AND ended IS NULL LIMIT 1",
            new String[] {prefix})) {
      return c.moveToFirst();
    }
  }

  // The service can release its parent before the writer's final transaction commits.
  // Report the persisted child outcomes, including cache-only windows and failed writes.
  static String fieldProblem(String state, long measured, long received, long inserted,
      long duplicates, long failed) {
    if (!Arrays.asList("complete", "stopped", "insufficient").contains(state))
      return "recording " + state;
    if (failed > 0) return "writer failures";
    if (received < 0) return measured == 0 ? "no fresh measurements" : "writer receipt missing";
    if (inserted < 0 || duplicates < 0 || failed < 0 || measured < 0 || inserted < measured
        || received != inserted + duplicates + failed) return "writer counts disagree";
    return "insufficient".equals(state) || measured == 0 ? "no fresh measurements" : "";
  }

  private static void childLimitations(SQLiteDatabase db, String prefix, JSONObject meta,
      JSONArray gaps) throws JSONException {
    Set<String> missing = new LinkedHashSet<>(Arrays.asList(RfEvidence.BLE, RfEvidence.WIFI));
    if (meta.optBoolean("classic_requested")) missing.add(PhoneBluetooth.CLASSIC);
    if (meta.optBoolean("gps_requested")) missing.add("USB / GPS");
    Map<String, Integer> problems = new LinkedHashMap<>();
    String sql = "SELECT o.row,f.sources,f.state,f.ended,f.measured,w.received,w.inserted,"
        + "w.duplicates,w.failed,r.body,r.ended,EXISTS(SELECT 1 FROM session_event e"
        + " WHERE e.sid=r.id AND e.kind='fix') FROM receipt o"
        + " LEFT JOIN field_run f ON f.id=substr(o.name,length(?1)+1)"
        + " LEFT JOIN write_health w ON w.sid=f.id"
        + " LEFT JOIN receiver_run r ON r.id=substr(o.name,length(?1)+1)"
        + " WHERE o.name GLOB ?2";
    try (Cursor c = db.rawQuery(sql, new String[] {prefix, prefix + "*"})) {
      while (c.moveToNext()) {
        String source = new JSONObject(c.getString(0)).optString("source");
        if (RfEvidence.NATIVE.equals(source)) continue;
        missing.remove(source);
        String problem;
        if ("USB / GPS".equals(source)) {
          if (c.isNull(9) || c.isNull(10)) problem = "final receiver receipt missing";
          else {
            JSONObject body = new JSONObject(c.getString(9));
            String state = body.optString("state", "unknown");
            problem = Arrays.asList("complete", "stopped").contains(state) ? "" : "receiver " + state;
            if (body.optInt("gps") == 1 && c.getInt(11) == 0)
              problems.merge("Receiver GPS · no saved fixes", 1, Integer::sum);
          }
        } else if (!source.equals(c.getString(1)) || c.isNull(2) || c.isNull(3)) {
          problem = "final recording receipt missing";
        } else {
          problem = fieldProblem(c.getString(2), c.getLong(4), c.isNull(5) ? -1 : c.getLong(5),
              c.getLong(6), c.getLong(7), c.getLong(8));
        }
        if (!problem.isEmpty()) problems.merge(source + " · " + problem, 1, Integer::sum);
      }
    }
    for (String source : missing) gaps.put(source + " · no owned session");
    for (Map.Entry<String, Integer> entry : problems.entrySet())
      gaps.put(entry.getKey() + (entry.getValue() == 1 ? "" : " (" + entry.getValue() + " windows)"));
  }

  private static String watermark(SQLiteDatabase db, String prefix) {
    String sql =
        "SELECT (SELECT count(*) FROM receipt WHERE name GLOB ?1||'*'),"
            + "(SELECT count(*) FROM observation WHERE sid IN "
            + MEMBERS
            + "),"
            + "(SELECT count(*) FROM session_event WHERE sid IN "
            + MEMBERS
            + "),"
            + "(SELECT count(*) FROM receipt WHERE name LIKE 'sweep-native/%' AND "
            + "substr(name,length('sweep-native/')+1) IN " + MEMBERS + ")";
    try (Cursor c = db.rawQuery(sql, new String[] {prefix})) {
      c.moveToFirst();
      return c.getLong(0) + "/" + c.getLong(1) + "/" + c.getLong(2) + "/" + c.getLong(3);
    }
  }

  private static boolean build(Context c, RfLedger ledger, File dir, JSONObject m) throws Exception {
    String prefix = prefix(m);
    SQLiteDatabase db = ledger.getWritableDatabase();
    long age = System.currentTimeMillis() - m.getLong("ended");
    boolean grace = age >= 0 && age < 120000L;
    SharedPreferences pending = c.getSharedPreferences(PENDING, 0);
    JSONArray gaps = new JSONArray();
    for (String key : pending.getAll().keySet()) {
      if (!key.startsWith(m.getString("run") + "/")) continue;
      try { storePending(db, pending, key); }
      catch (JSONException | SQLiteException unavailable) {
        if (grace) return false;
        gaps.put("A pending native receipt could not be stored");
      }
    }
    if (grace && openChildren(db, prefix)) return false;
    List<String> natives = new ArrayList<>();
    try (Cursor cur =
        db.rawQuery(
            "SELECT substr(name,length(?1)+1),row FROM receipt WHERE name GLOB ?1||'*'",
            new String[] {prefix})) {
      while (cur.moveToNext())
        if (RfEvidence.NATIVE.equals(new JSONObject(cur.getString(1)).optString("source")))
          natives.add(cur.getString(0));
    }
    String closing = m.optString("closing_native_session");
    if (!closing.isEmpty() && !natives.contains(closing)) {
      if (grace) return false;
      gaps.put("Final native ownership receipt unavailable");
    }
    RfFeed feed = new RfFeed(c, ledger);
    Map<String, JSONObject> originals = new LinkedHashMap<>();
    for (String sid : natives) {
      if (!sid.matches("[a-f0-9]{32}")) {
        gaps.put("Invalid native session reference");
        continue;
      }
      JSONObject receipt = null;
      try {
        receipt = ledger.queryJson("SELECT row FROM receipt WHERE name=?", "sweep-native/" + sid)
            .optJSONObject(0);
      } catch (JSONException damaged) { /* Preserve all original rows and report the gap below. */ }
      if (receipt == null && grace && sid.equals(closing)) return false;
      String problem = receiptProblem(sid, receipt);
      if (!problem.isEmpty()) gaps.put(sid + " · " + problem);
      if (published(m.getString("run"), sid, receipt)) originals.put(sid, receipt);
      else gaps.put(sid + " · native original publication "
          + (receipt != null && "unavailable".equals(receipt.optString("originals"))
              ? "failed" : "unconfirmed"));
      try (InputStream in = feed.open("beacons-" + sid + ".index.json")) {
        JSONObject index = new JSONObject(RfFeed.read(in));
        if (!sid.equals(index.optString("session")))
          throw new IOException("Native journal session mismatch");
        if (Arrays.asList("starting", "listening", "restoring").contains(index.optString("state"))
            && grace) return false;
        long target = index.getLong("seq"), seen = -1;
        do {
          BeaconJournal.ingest(feed, index, false);
          JSONObject pos =
              ledger
                  .queryJson("SELECT row FROM receipt WHERE name=?", "beacon-offset/" + sid)
                  .optJSONObject(0);
          long next = pos == null ? 0 : pos.optLong("seq");
          if (next == seen && next < target) throw new IOException("Native journal cursor stalled");
          seen = next;
        } while (seen < target);
        if (!"complete".equals(index.optString("state")))
          gaps.put(sid + " native state " + index.optString("state"));
      } catch (Exception ex) {
        gaps.put(sid + " native journal unavailable: " + ex.getMessage());
      }
    }
    childLimitations(db, prefix, m, gaps);
    if (m.optBoolean("root_requested") && natives.isEmpty()) gaps.put("No native session started");
    if (m.optString("outcome").contains("partial")) gaps.put(m.optString("outcome"));
    if (!m.optString("usb_status").isEmpty()) gaps.put(m.optString("usb_status"));
    if (m.optBoolean("root_requested")
        && !m.optString("native_status").isEmpty()
        && m.optString("outcome").contains("partial")) gaps.put(m.optString("native_status"));
    File dest = new File(dir, "evidence.zip");
    File tmp = File.createTempFile("export-", ".part", dir);
    try {
      Map<String, String> sums = new LinkedHashMap<>();
      JSONObject counts = new JSONObject();
      try (FileOutputStream fo = new FileOutputStream(tmp);
          ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(fo))) {
        // The child journals are append-only. Seal against their watermarks without
        // holding SQLite's single writer for the duration of compression.
        String before = watermark(db, prefix);
        counts.put(
            "observations",
            rows(
                zip,
                sums,
                "observations.jsonl",
                db,
                SELECT_OBS + " ORDER BY o.sid,o.t,o.k",
                prefix));
        counts.put(
            "receiver_events",
            rows(
                zip,
                sums,
                "receiver-events.jsonl",
                db,
                SELECT_EVENTS + " ORDER BY e.sid,e.seq",
                prefix));
        counts.put(
            "field_runs",
            rows(
                zip,
                sums,
                "field-runs.jsonl",
                db,
                "SELECT * FROM field_run WHERE id IN " + MEMBERS,
                prefix));
        counts.put(
            "receiver_runs",
            rows(
                zip,
                sums,
                "receiver-runs.jsonl",
                db,
                "SELECT * FROM receiver_run WHERE id IN " + MEMBERS,
                prefix));
        counts.put(
            "writer_receipts",
            rows(
                zip,
                sums,
                "writer-health.jsonl",
                db,
                "SELECT * FROM write_health WHERE sid IN " + MEMBERS,
                prefix));
        rows(
            zip,
            sums,
            "ownership.jsonl",
            db,
            "SELECT name,row FROM receipt WHERE name GLOB ?1||'*'",
            prefix);
        rows(
            zip,
            sums,
            "native-receipts.jsonl",
            db,
            "SELECT name,row FROM receipt WHERE substr(name,instr(name,'/')+1) IN "
                + MEMBERS
                + " AND (name LIKE 'beacon-complete/%' OR name LIKE 'beacon-offset/%' OR name LIKE"
                + " 'sweep-native/%')",
            prefix);
        if (!before.equals(watermark(db, prefix))) return false;
        for (Map.Entry<String, JSONObject> original : originals.entrySet()) {
          String sid = original.getKey();
          InputStream source;
          try {
            source = feed.open("beacons-" + sid + ".zip");
          } catch (IOException | SecurityException missing) {
            if (grace && feed.tree() != null) return false;
            gaps.put(sid + " original native files unavailable");
            continue;
          }
          try (BufferedInputStream in = new BufferedInputStream(source)) {
            boolean matches;
            try { matches = matchesOriginal(in, original.getValue()); }
            catch (IOException damaged) { matches = false; }
            if (!matches) {
              gaps.put(sid + " · original native session unverified");
              continue;
            }
            member(zip, sums, "native/" + sid + ".zip", in);
          }
        }
        JSONObject manifest = new JSONObject(m.toString());
        manifest.remove("status");
        manifest.remove("sha256");
        manifest.remove("counts");
        manifest.remove("error");
        manifest
            .put("counts", counts)
            .put("limitations", gaps)
            .put("product_commit", BuildConfig.PRODUCT_COMMIT)
            .put("saved_at", System.currentTimeMillis())
            .put("receiver_coordinates", "Recording handset only");
        jsonFile(zip, sums, "manifest.json", manifest.toString(2));
        StringBuilder lines = new StringBuilder();
        for (Map.Entry<String, String> e : sums.entrySet())
          lines.append(e.getValue()).append("  ").append(e.getKey()).append('\n');
        SurveyExports.entry(zip, "SHA256SUMS");
        zip.write(lines.toString().getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
        zip.finish();
        zip.flush();
        fo.getFD().sync();
      }
      try (ZipFile z = new ZipFile(tmp)) {
        for (Map.Entry<String, String> e : sums.entrySet())
          if (!SurveyExports.digest(z.getInputStream(z.getEntry(e.getKey()))).equals(e.getValue()))
            throw new IOException("Archive checksum mismatch");
      }
      String digest = SurveyExports.digest(new FileInputStream(tmp));
      preserveOriginals(dest, m.optString("sha256"), sums);
      android.system.Os.rename(tmp.getPath(), dest.getPath());
      m.remove("error");
      write(
          dir,
          m.put("status", gaps.length() == 0 ? "saved" : "saved with gaps")
              .put("counts", counts)
              .put("limitations", gaps)
              .put("sha256", digest));
      if (StationMode.station(m)) StationOutbox.ready(c,dir);
      return true;
    } finally {
      if (tmp.exists()) tmp.delete();
    }
  }

  static void failure(File dir, JSONObject m, Exception e) throws Exception {
    write(dir, m.put("status", m.has("sha256") ? "rebuild failed · previous ZIP retained" : "save failed")
        .put("error", String.valueOf(e.getMessage())));
  }
}
