package com.digitaldropkick.pocket;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.time.*;
import java.util.*;
import org.json.*;

/** Read-only projection of local source IDs. No exported hash is used as a local row key. */
final class HistoricalSurveys {
  static final List<String> METHODS =
      Arrays.asList(RfEvidence.BLE, RfEvidence.WIFI, RfEvidence.NATIVE, PhoneBluetooth.CLASSIC);

  static final class Stat {
    final String id;
    long first = Long.MAX_VALUE, last, rows, samples, reportRows;
    int strongest = Integer.MIN_VALUE, weakest = Integer.MAX_VALUE;
    String name = "";
    long nameTime;
    final Set<String> methods = new TreeSet<>();
    final Set<Integer> frequencies = new HashSet<>();
    final Set<String> companies = new TreeSet<>(),
        services = new TreeSet<>(),
        configs = new TreeSet<>(),
        days = new TreeSet<>();
    final Map<String, TreeMap<Integer, Long>> signalsByMethod = new HashMap<>();

    void sourceSignal(String source, Double value) {
      if (value != null)
        signalsByMethod
            .computeIfAbsent(source, k -> new TreeMap<>())
            .merge((int) Math.round(value), 1L, Long::sum);
    }

    final long[] byHour = new long[24];
    final TreeMap<Integer, Long> signals = new TreeMap<>();

    Stat(String id) {
      this.id = id;
    }

    void add(long t, Double signal, String day, int hour) {
      first = Math.min(first, t);
      last = Math.max(last, t);
      days.add(day);
      byHour[hour]++;
      rows++;
      if (signal != null) {
        int s = (int) Math.round(signal);
        strongest = Math.max(strongest, s);
        weakest = Math.min(weakest, s);
        signals.put(s, signals.getOrDefault(s, 0L) + 1);
      }
    }

    static double median(Map<Integer, Long> values) {
      long n = 0;
      for (long count : values.values()) n += count;
      if (n == 0) return Double.NaN;
      long cursor = 0;
      Integer left = null;
      for (Map.Entry<Integer, Long> e : values.entrySet()) {
        cursor += e.getValue();
        if (left == null && cursor > (n - 1) / 2) left = e.getKey();
        if (cursor > n / 2) return (left + e.getKey()) / 2.0;
      }
      return Double.NaN;
    }
  }

  static final class Survey {
    final String id;
    String label = "",
        status = "no completion receipt",
        hint = "",
        limitation = "",
        gpsDecision = "";
    long reportRows;
    final Set<String> nativeFrequencies = new HashSet<>(),
        reportIdentityFrequencies = new HashSet<>();
    long lastFix = -1;
    final Set<String> methods = new TreeSet<>(), completeMethods = new HashSet<>();
    final Set<Integer> coverage = new HashSet<>();
    final Map<String, Stat> identities = new HashMap<>();
    final Set<String> snapshotIds = new TreeSet<>();
    final Set<String> gpsPlaces = new HashSet<>(),
        gpsEdges = new HashSet<>(),
        gpsUncertain = new HashSet<>();
    final long[] hour = new long[24];
    long first = Long.MAX_VALUE,
        last,
        rows,
        samples,
        duplicates,
        duplicateBle,
        excluded,
        gps,
        snapshotMembers;
    int strongest = Integer.MIN_VALUE;
    boolean snapshot;
    long declaredStart, declaredEnd, observedContext;
    final Map<String, Map<String, Long>> countsBySource = new HashMap<>();
    final Map<String, Set<String>> idsBySource = new HashMap<>();
    final Map<String, Long> rowsBySource = new HashMap<>();

    Survey(String id) {
      this.id = id;
    }

    long start() {
      return declaredStart > 0
          ? declaredStart
          : first == Long.MAX_VALUE ? Math.max(last, observedContext) : first;
    }

    long end() {
      return Math.max(Math.max(last, declaredEnd), rows == 0 ? observedContext : 0);
    }

    String title() {
      return label.isEmpty() ? String.join(" + ", methods) : label;
    }

    boolean eligible(String src, Set<Integer> channels) {
      if (!completeMethods.contains(src)
          || end() - start() < 1000
          || !rowsBySource.containsKey(src)) return false;
      return !RfEvidence.NATIVE.equals(src)
          || (!coverage.isEmpty() && !Collections.disjoint(coverage, channels));
    }
  }

  final Map<String, Survey> surveys = new LinkedHashMap<>();
  final Map<String, String> equipment = new HashMap<>(),
      familiar = new HashMap<>(),
      asset = new HashMap<>();
  final Map<String, String> aliases = new HashMap<>();
  final Map<String, Set<String>> captureKeys = new HashMap<>();
  final Set<String> ambiguousNames = new HashSet<>();

  void registerCapture(String name, String key) {
    if (name.isEmpty() || ambiguousNames.contains(name)) return;
    String previous = aliases.putIfAbsent(name, key);
    if (previous != null && !previous.equals(key)) {
      aliases.remove(name);
      Set<String> old = captureKeys.get(previous);
      if (old != null) old.remove("capture/" + name);
      ambiguousNames.add(name);
    } else captureKeys.computeIfAbsent(key, ignored -> new HashSet<>()).add("capture/" + name);
  }

  String location(LocationBook.State state, String key) {
    String direct = state.location(key);
    if (state.assign.containsKey(key)) return direct;
    Set<String> sites = new HashSet<>();
    if (!direct.isEmpty()) sites.add(direct);
    for (String capture : captureKeys.getOrDefault(key, Collections.emptySet())) {
      String site = state.location(capture);
      if (!site.isEmpty()) sites.add(site);
    }
    if (sites.isEmpty()) return "";
    return sites.size() == 1 ? sites.iterator().next() : "(conflicting legacy assignments)";
  }
  final Set<String> originals = new HashSet<>();
  final Map<String, String> originalBleByArchive = new HashMap<>();
  final Set<String> originalNativeKeys = new HashSet<>();
  final List<long[]> fixes =
      new ArrayList<>(); // time, latitude/longitude scaled to 1e-7 degrees, millimetres accuracy
  final ZoneId zone = ZoneId.systemDefault();
  java.util.function.LongConsumer progress;
  int unreadableReports;
  long unresolvedRows, environmentRows, indexedUntil = Long.MAX_VALUE;

  private Survey get(String id) {
    return surveys.computeIfAbsent(id, Survey::new);
  }

  private long hourStart = Long.MIN_VALUE, hourEnd;
  private String day;
  private int hour;

  private void parts(long t) {
    if (t >= hourStart && t < hourEnd) return;
    ZonedDateTime at = Instant.ofEpochMilli(t).atZone(zone);
    day = at.toLocalDate().toString();
    hour = at.getHour();
    hourStart = at.withMinute(0).withSecond(0).withNano(0).toInstant().toEpochMilli();
    hourEnd = hourStart + 3600000;
  }

  static String minutes(long millis) {
    return Math.max(0, millis) / 60000 + "m " + (Math.max(0, millis) / 1000) % 60 + "s";
  }

  void load(SQLiteDatabase db, List<ReceiverPlace> places) throws JSONException {
    load(db, places, 0, Long.MAX_VALUE, 0);
  }

  void load(SQLiteDatabase db, List<ReceiverPlace> places, long from, long until, int daylight)
      throws JSONException {
    load(db, places, from, until, daylight, Long.MAX_VALUE);
  }

  void load(
      SQLiteDatabase db,
      List<ReceiverPlace> places,
      long from,
      long until,
      int daylight,
      long watermark)
      throws JSONException {
    load(db,places,from,until,daylight,watermark,LocationBook.read(db,Long.MAX_VALUE));
  }

  void load(SQLiteDatabase db, List<ReceiverPlace> places, long from, long until, int daylight,
            long watermark, LocationBook.State locationState) throws JSONException {
    Map<String,List<long[]>> cuts=new HashMap<>();
    for(String assignment:locationState.assign.keySet()){
      String[] k=assignment.split("/",4);
      if(k.length!=4 || !k[0].equals("segment") || locationState.assign.get(assignment).isEmpty())continue;
      try{long start=Long.parseLong(k[2]),end=Long.parseLong(k[3]);
        if(start<end)cuts.computeIfAbsent("survey/"+k[1],v->new ArrayList<>()).add(new long[]{start,end});}
      catch(NumberFormatException invalid){continue;}
    }
    try (Cursor c =
        db.rawQuery(
            "SELECT i.protocol,i.addr,a.id,a.name,i.confidence FROM asset_identity i JOIN asset a"
                + " ON a.id=i.asset_id LEFT JOIN receipt d ON"
                + " d.name=?||i.protocol||'/'||i.addr||'/'||i.asset_id WHERE d.name IS NULL",
            new String[] {InventoryBatch.DISPUTE})) {
      while (c.moveToNext()) {
        String id = c.getString(0) + "|" + c.getString(1);
        if ("verified".equals(c.getString(4))) {
          equipment.put(id, c.getString(3));
          asset.put(id, c.getString(2));
        }
      }
    }
    try (Cursor c = db.rawQuery("SELECT protocol,addr,relationship FROM familiar_identity", null)) {
      while (c.moveToNext()) familiar.put(c.getString(0) + "|" + c.getString(1), c.getString(2));
    }
    try (Cursor c = db.rawQuery("SELECT id,started,ended,sources,state FROM field_run", null)) {
      while (c.moveToNext()) {
        String source = c.getString(3);
        if (source == null || METHODS.stream().noneMatch(source::contains)) continue;
        Survey s = get("survey/" + c.getString(0));
        s.declaredStart = c.getLong(1);
        s.declaredEnd = c.getLong(2);
        s.status = c.getString(4);
        for (String m : METHODS)
          if (source.contains(m)) {
            s.methods.add(m);
            if ("complete".equals(s.status)) s.completeMethods.add(m);
          }
      }
    }
    try (Cursor c =
        db.rawQuery(
            "SELECT name,row FROM receipt WHERE name LIKE 'beacon-complete/%' OR name LIKE"
                + " 'archive-index/%'",
            null)) {
      while (c.moveToNext()) {
        String k = c.getString(0), sid = k.substring(k.indexOf('/') + 1);
        JSONObject r = new JSONObject(c.getString(1));
        Survey s = get("survey/" + sid);
        if (k.startsWith("beacon")) {
          s.methods.add(RfEvidence.NATIVE);
          s.status = r.optString("state", "unknown");
          s.label = r.optString("survey");
          registerCapture(s.label, s.id);
          if ("complete".equals(s.status)) s.completeMethods.add(RfEvidence.NATIVE);
        } else {
          s.methods.add(RfEvidence.BLE);
          s.status = "archived aggregate";
          s.label = r.optString("report");
        }
      }
    }
    try (Cursor c =
        db.rawQuery(
            "SELECT name,row FROM receipt WHERE name LIKE 'ble-original/%' OR name LIKE"
                + " 'ble-window/%'",
            null)) {
      while (c.moveToNext()) {
        String name = c.getString(0);
        JSONObject r = new JSONObject(c.getString(1));
        if (name.startsWith("ble-original/")) {
          originalBleByArchive.put(name.substring("ble-original/".length()), r.getString("survey"));
          continue;
        }
        Survey s = get("survey/" + name.substring("ble-window/".length()));
        s.methods.add(RfEvidence.BLE);
        s.status = r.optString("state");
        s.declaredStart = r.optLong("start");
        s.declaredEnd = r.optLong("end");
        if ("complete".equals(s.status) && !r.optBoolean("truncated"))
          s.completeMethods.add(RfEvidence.BLE);
      }
    }
    try (Cursor c =
        db.rawQuery(
            "SELECT name,row FROM receipt WHERE name LIKE 'inventory-collection-location/%'",
            null)) {
      while (c.moveToNext()) {
        String choice = new JSONObject(c.getString(1)).optString("site");
        if (!choice.isEmpty()
            && !"Suggest automatically".equals(choice)
            && !SurveyLocation.GPS.equals(choice))
          get("survey/" + c.getString(0).substring("inventory-collection-location/".length()))
                  .hint =
              choice;
      }
    }
    try (Cursor c =
        db.rawQuery("SELECT name,row FROM receipt WHERE name LIKE 'location-gps-result/%'", null)) {
      while (c.moveToNext()) {
        JSONObject r = new JSONObject(c.getString(1));
        Survey s = get("survey/" + c.getString(0).substring(GpsSurveyLocation.PREFIX.length()));
        s.gpsDecision =
            r.optString("outcome")
                + (r.optString("site").isEmpty() ? "" : " · " + r.optString("site"))
                + " · "
                + r.optLong("rows")
                + " measured rows · "
                + r.optLong("fixes")
                + " receiver fixes";
      }
    }
    // Exact byte-identical exported/archived summaries may be indexed again by another service.
    // Only an original capture match can suppress an aggregate.
    // Older beacons can have a capture name and a local UUID without a completion receipt.
    try (Cursor c =
        db.rawQuery(
            "SELECT sid,row FROM observation WHERE src=? AND category='beacon' AND sid<>'' AND"
                + " rowid<=? GROUP BY sid",
            new String[] {RfEvidence.NATIVE, Long.toString(watermark)})) {
      while (c.moveToNext()) {
        JSONObject r = new JSONObject(c.getString(1));
        String name = r.optString("survey");
        if (!name.isEmpty()) {
          registerCapture(name, "survey/" + c.getString(0));
          originals.add(name);
        }
      }
    }
    try (Cursor c =
        db.rawQuery("SELECT t,row FROM session_event WHERE kind='fix' ORDER BY t,seq", null)) {
      while (c.moveToNext()) {
        JSONObject f = new JSONObject(c.getString(1));
        if (RfEvidence.validFix(f) && RfEvidence.ms(f, "time") == c.getLong(0))
          fixes.add(
              new long[] {
                c.getLong(0),
                Math.round(f.getDouble("lat") * 1e7),
                Math.round(f.getDouble("lon") * 1e7),
                Math.round(f.getDouble("accuracy_m") * 1000)
              });
      }
    }
    try (Cursor c =
        db.rawQuery(
            "SELECT DISTINCT sid,radio_addr,identity FROM observation WHERE src=? AND"
                + " category='beacon' AND sid<>'' AND rowid<=?",
            new String[] {RfEvidence.NATIVE, Long.toString(watermark)})) {
      while (c.moveToNext())
        originalNativeKeys.add(
            "survey/"
                + c.getString(0)
                + "|"
                + c.getString(1).toUpperCase(Locale.ROOT)
                + "|"
                + EnvironmentState.frequencyOf(c.getString(2)));
    }
    Map<String, Set<String>> bleRaw = new HashMap<>();
    for (String sid : new HashSet<>(originalBleByArchive.values()))
      try (Cursor c =
          db.rawQuery(
              "SELECT DISTINCT radio_addr FROM observation INDEXED BY observations_by_session WHERE sid=? AND src=? AND"
                  + " category='advertisement' AND rowid<=?",
              new String[] {sid, RfEvidence.BLE, Long.toString(watermark)})) {
        while (c.moveToNext())
          bleRaw
              .computeIfAbsent(sid, k -> new HashSet<>())
              .add(c.getString(0).toUpperCase(Locale.ROOT));
      }
    int fi = -1;
    // Each Android CursorWindow starts at the beginning of its SQL result. Bound the SQL
    // result itself and seek using the time index so a full archive is read exactly once.
    long measuredWatermark = watermark == Long.MAX_VALUE
        ? android.database.DatabaseUtils.longForQuery(db, "SELECT coalesce(max(rowid),0) FROM observation", null)
        : watermark;
    String sql = "SELECT src,sid,radio_addr,t,category,signal,identity,row,rowid FROM observation"
        + " INDEXED BY by_time WHERE src IN (?,?,?,?) AND (t,rowid)>(?,CAST(? AS INTEGER)) AND t<?"
        + " AND rowid<=? ORDER BY t,rowid LIMIT 512";
    String[] args = {METHODS.get(0), METHODS.get(1), METHODS.get(2), METHODS.get(3),
                     Long.toString(from), Long.toString(Long.MIN_VALUE),
                     Long.toString(until), Long.toString(measuredWatermark)};
    while (true) {
      int fetched = 0;
      try (Cursor c = db.rawQuery(sql, args)) {
        while (c.moveToNext()) {
          long t = c.getLong(3);
          fetched++;
          args[4] = Long.toString(t);
          args[5] = Long.toString(c.getLong(8));
          parts(t);
          if ((daylight == 1 && (hour < 7 || hour >= 19))
              || (daylight == 2 && hour >= 7 && hour < 19)) continue;
          if (progress != null && (environmentRows & 8191) == 0) progress.accept(environmentRows);
          if ((environmentRows++ & 1023) == 0 && Thread.currentThread().isInterrupted())
            throw new android.os.OperationCanceledException();
          String src = c.getString(0),
              sid = c.getString(1),
              addr = c.getString(2),
              kind = c.getString(4);
          if (addr == null || addr.isEmpty()) {
            unresolvedRows++;
            continue;
          }
          JSONObject raw = null;
          boolean summary = "dwell".equals(kind) || "dwell_summary".equals(kind),
              archive = "historical_import".equals(kind) && RfEvidence.BLE.equals(src);
          String key = sid == null || sid.isEmpty() ? "" : "survey/" + sid;
          if (summary || archive || key.isEmpty()) {
            raw = new JSONObject(c.getString(7));
            String named = raw.optString("survey");
            if (RfEvidence.NATIVE.equals(src) && !named.isEmpty())
              key = aliases.getOrDefault(named, "capture/" + named);
          }
          if (key.isEmpty()) {
            unresolvedRows++;
            continue;
          }
          String original = archive ? originalBleByArchive.get(sid) : null;
          if (original != null) key = "survey/" + original;
          String originalKey = key;
          List<long[]> ranges=cuts.get(key);
          if(ranges!=null)for(long[] range:ranges)if(t>=range[0]&&t<range[1]){
            key="segment/"+key.substring(7)+"/"+range[0]+"/"+range[1];
            break;
          }
          Survey s = get(key);
          s.methods.add(src);
          // A native dwell summary of a capture with original beacon rows is supporting evidence
          // only.
          if (summary
              && originalKey.startsWith("survey/")
              && raw != null
              && originals.contains(raw.optString("survey"))
              && originalNativeKeys.contains(
                  originalKey
                      + "|"
                      + addr.toUpperCase(Locale.ROOT)
                      + "|"
                      + EnvironmentState.frequencyOf(c.getString(6)))) {
            s.duplicates++;
            if (s.hint.isEmpty()) s.hint = raw.optString("site");
            continue;
          }
          if (original != null
              && bleRaw
                  .getOrDefault(original, Collections.emptySet())
                  .contains(addr.toUpperCase(Locale.ROOT))) {
            s.duplicateBle++;
            continue;
          }
          if (!("beacon".equals(kind)
              || "advertisement".equals(kind)
              || "platform_update".equals(kind)
              || "classic_response".equals(kind)
              || summary
              || archive)) {
            s.excluded++;
            if (s.first == Long.MAX_VALUE && s.declaredStart == 0) {
              s.observedContext = Math.max(s.observedContext, t);
            }
            continue;
          }
          s.first = Math.min(s.first, t);
          s.last = Math.max(s.last, t);
          String id = AssetRegistry.protocol(src) + "|" + addr.toUpperCase(Locale.ROOT);
          Stat item = s.identities.computeIfAbsent(id, k -> new Stat(k));
          Double signal = c.isNull(5) ? null : c.getDouble(5);
          if (signal != null && !RfEvidence.signal(src, signal)) signal = null;
          item.add(t, signal, day, hour);
          item.sourceSignal(src, signal);
          item.methods.add(src);
          s.countsBySource.computeIfAbsent(src, k -> new HashMap<>()).merge(id, 1L, Long::sum);
          s.idsBySource.computeIfAbsent(src, x -> new HashSet<>()).add(id);
          s.hour[hour]++;
          s.rows++;
          s.rowsBySource.merge(src, 1L, Long::sum);
          if (signal != null) s.strongest = Math.max(s.strongest, item.strongest);
          if (RfEvidence.NATIVE.equals(src) || RfEvidence.WIFI.equals(src)) {
            int mhz = EnvironmentState.frequencyOf(c.getString(6));
            if (mhz > 0) {
              item.frequencies.add(mhz);
              s.coverage.add(mhz);
              if (RfEvidence.NATIVE.equals(src)) s.nativeFrequencies.add(id + "|" + mhz);
            }
          }
          // Large BLE histories use platform callbacks individually. Read each format variant's
          // advertiser clues from actual metadata. Never keep payload bytes in the derived state.
          if (raw == null) raw = new JSONObject(c.getString(7));
          item.samples += raw.optLong("samples", 1);
          s.samples += raw.optLong("samples", 1);
          String nick = raw.optString("name");
          if (!nick.isEmpty()) {
            item.name = nick;
            item.nameTime = t;
          }
          if (s.hint.isEmpty()) s.hint = raw.optString("site");
          if ((summary || archive) && raw.has("min") && RfEvidence.signal(src, raw.optDouble("min")))
            item.weakest = Math.min(item.weakest, raw.optInt("min"));
          if ((summary || archive) && raw.has("max") && RfEvidence.signal(src, raw.optDouble("max")))
            item.strongest = Math.max(item.strongest, raw.optInt("max"));
          if (archive) {
            try {
              long first = Instant.parse(raw.optString("first_reported")).toEpochMilli();
              if (first > 0 && first <= t) {
                item.first = Math.min(item.first, first);
                s.first = Math.min(s.first, first);
              }
            } catch (java.time.format.DateTimeParseException unavailable) {
            }
          }
          s.strongest = Math.max(s.strongest, item.strongest);
          JSONObject meta = raw.optJSONObject("metadata");
          if (meta != null) {
            collect(meta.optJSONArray("companies"), "company", item.companies);
            collect(meta.optJSONArray("services"), "uuid", item.services);
          }
          if (raw.has("capabilities")) item.configs.add(raw.optString("capabilities"));
          while (fi + 1 < fixes.size() && fixes.get(fi + 1)[0] <= t) fi++;
          if (fi >= 0
              && RfEvidence.recent(fixes.get(fi)[0], t, ReceiverPlace.MAX_FIX_AGE)
              && !archive
              && (!summary || key.startsWith("capture/"))) {
            s.gps++;
            long[] f = fixes.get(fi);
            // Compute geometry per survey and distinct GPS fix, not per advertisement.
            if (f[0] != s.lastFix) {
              s.lastFix = f[0];
              for (ReceiverPlace p : places) {
                ReceiverPlace.Match m = p.locate(f[1] / 1e7, f[2] / 1e7, f[3] / 1000.);
                if (m == ReceiverPlace.Match.INSIDE) s.gpsPlaces.add(LocationBook.key(p.name));
                else if (m == ReceiverPlace.Match.OUTSIDE) s.gpsEdges.add(LocationBook.key(p.name));
                else s.gpsUncertain.add(LocationBook.key(p.name));
              }
            }
          }
        }
      }
      if (fetched < 512) break;
    }
    LegacySiteSurveys.project(this, db, from, until, daylight, indexedUntil);
    try (Cursor c =
        db.rawQuery(
            "SELECT s.id,s.t,count(m.identity) FROM snapshot s LEFT JOIN snapshot_member m ON"
                + " m.snapshot_id=s.id GROUP BY s.id",
            null)) {
      while (c.moveToNext()) {
        Survey s = get("snapshot/" + c.getString(0));
        s.snapshot = true;
        s.label = "Snapshot";
        s.first = s.last = c.getLong(1);
        s.snapshotMembers = c.getLong(2);
        s.status = "membership evidence only";
      }
    }
    try (Cursor c = db.rawQuery("SELECT snapshot_id,identity FROM snapshot_member", null)) {
      while (c.moveToNext()) {
        Survey snap = surveys.get("snapshot/" + c.getString(0));
        if (snap != null) snap.snapshotIds.add(c.getString(1));
      }
    }
  }

  static void collect(JSONArray a, String key, Set<String> out) {
    if (a != null)
      for (int i = 0; i < a.length(); i++) {
        JSONObject row = a.optJSONObject(i);
        if (row != null && !row.optString(key).isEmpty()) out.add(row.optString(key));
      }
  }

  List<Survey> ordered() {
    List<Survey> list = new ArrayList<>(surveys.values());
    list.sort(Comparator.comparingLong(Survey::start).reversed());
    return list;
  }

  static int visits(Collection<Survey> surveys) {
    List<Survey> sorted = new ArrayList<>(surveys);
    sorted.sort(Comparator.comparingLong(Survey::start));
    int count = 0;
    long end = -1;
    for (Survey s : sorted) {
      if (s.snapshot || s.rows == 0) continue;
      if (s.start() > end) count++;
      end = Math.max(end, s.end());
    }
    return count;
  }
}
