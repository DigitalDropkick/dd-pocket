package com.digitaldropkick.pocket;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.*;
import org.json.*;

/** Derived from original measured timestamps and explicit source-session ownership. */
final class HomeTrialReport {
  static final List<String> SOURCES =
      Arrays.asList(RfEvidence.BLE, RfEvidence.WIFI, PhoneBluetooth.CLASSIC);
  static final String LINK = "coverage-owner/";
  static final String[] TARGET = {
    "", "iPhone hotspot", "iPhone Bluetooth", "iPad Bluetooth", "Beats", ""
  };

  static String key(String p, String addr) {
    return p + "|" + addr;
  }

  static final class Signal {
    long n, first = Long.MAX_VALUE, last;
    final TreeMap<Integer, Long> levels = new TreeMap<>();
    final Set<String> companies = new TreeSet<>(),
        services = new TreeSet<>(),
        types = new TreeSet<>();

    void add(JSONObject row) throws JSONException {
      long at = row.getLong("at");
      n++;
      first = Math.min(first, at);
      last = Math.max(last, at);
      if (RfEvidence.signal(row.optString("src"), row.optDouble("rssi")))
        levels.merge(row.getInt("rssi"), 1L, Long::sum);
      if (row.has("address_type")) types.add(row.getString("address_type"));
      JSONObject m = row.optJSONObject("metadata");
      if (m != null) {
        fields(m.optJSONArray("companies"), "id", "company", companies);
        fields(m.optJSONArray("services"), "uuid", "signature", services);
      }
    }

    static void fields(JSONArray a, String id, String name, Set<String> result) {
      for (int i = 0; a != null && i < a.length(); i++) {
        JSONObject r = a.optJSONObject(i);
        if (r != null && r.has(id)) result.add(r.optString(id) + " " + r.optString(name));
      }
    }

    JSONObject json(long eligibleMs, boolean ble) throws JSONException {
      return new JSONObject()
          .put("records", n)
          .put("first_ms", first)
          .put("last_ms", last)
          .put(
              "median_dbm",
              levels.isEmpty() ? JSONObject.NULL : HistoricalSurveys.Stat.median(levels))
          .put("min_dbm", levels.isEmpty() ? JSONObject.NULL : levels.firstKey())
          .put("max_dbm", levels.isEmpty() ? JSONObject.NULL : levels.lastKey())
          .put(
              "ble_ads_per_recording_second",
              ble && eligibleMs > 0 ? n * 1000.0 / eligibleMs : JSONObject.NULL)
          .put("companies", new JSONArray(companies))
          .put("services", new JSONArray(services))
          .put("reported_address_types", new JSONArray(types));
    }
  }

  static final class Stage {
    final Map<String, Signal> identities = new TreeMap<>(), bySource = new TreeMap<>();
    final Map<String, Long> coverage = new TreeMap<>(),
        other = new TreeMap<>(),
        outside = new TreeMap<>(),
        localByEvent = new TreeMap<>();
    final Set<String> gaps = new TreeSet<>();
    final JSONArray receivers = new JSONArray(), segments = new JSONArray();
    long fixes, local;
    boolean sealed;

    void accept(JSONObject row) throws JSONException {
      String src = row.getString("src");
      if (PhoneBluetooth.PHONE.equals(src)) {
        local++;
        localByEvent.merge(row.optString("name", "Unlabeled local record"), 1L, Long::sum);
        return;
      }
      if (!SOURCES.contains(src) || !RfEvidence.localRf(row)) {
        other.merge(src + " / " + row.optString("class"), 1L, Long::sum);
        return;
      }
      String protocol = AssetRegistry.protocol(src),
          addr = AssetRegistry.address(protocol, row.getString("addr"));
      identities.computeIfAbsent(key(protocol, addr), k -> new Signal()).add(row);
      bySource.computeIfAbsent(src, k -> new Signal()).add(row);
    }

    boolean usable(String src) {
      return sealed
          && coverage.getOrDefault(src, 0L) > 0
          && bySource.containsKey(src)
          && !gaps.contains(src);
    }
  }

  interface EvidenceSink {
    void row(String table, String session, int stage, long at, String raw) throws Exception;
  }

  static String source(String protocol) {
    return protocol.equals("wifi")
        ? RfEvidence.WIFI
        : protocol.equals("ble") ? RfEvidence.BLE : PhoneBluetooth.CLASSIC;
  }

  static Stage[] stages(SQLiteDatabase db, JSONObject trial, EvidenceSink sink) throws Exception {
    Stage[] out = new Stage[HomeTrial.NAMES.length];
    for (int i = 0; i < out.length; i++) out[i] = new Stage();
    JSONArray a = trial.getJSONArray("segments");
    for (int i = 0; i < a.length(); i++) {
      JSONObject s = a.getJSONObject(i);
      int n = s.getInt("stage");
      Stage stage = out[n];
      stage.segments.put(s);
      stage.sealed = trial.getInt("stage") > n;
      long start = s.getLong("start_ms");
      long end = start + (s.has("active_ms") ? s.getLong("active_ms") : s.getLong("planned_ms"));
      String prefix = LINK + s.getString("owner") + "/";
      try (Cursor links =
          db.rawQuery(
              "SELECT name,row FROM receipt WHERE name>=? AND name<? ORDER BY name",
              new String[] {prefix, prefix.substring(0, prefix.length() - 1) + "0"})) {
        while (links.moveToNext()) {
          String sid = links.getString(0).substring(prefix.length());
          String src = new JSONObject(links.getString(1)).optString("source");
          if (!SOURCES.contains(src) && !"USB / GPS".equals(src)) continue;
          JSONObject receiver = new JSONObject().put("source", src).put("session", sid);
          long lastMeasured = -1, maxGap = 0, firstMeasured = 0, lastRecorded = 0;
          String receiverState = "";
          long windowStart = start, windowEnd = end;
          stage.receivers.put(receiver);
          try (Cursor c =
              db.rawQuery(
                  "SELECT sources,started,ended,state FROM field_run WHERE id=?",
                  new String[] {sid})) {
            if (c.moveToFirst()) {
              String state = c.getString(3);
              receiverState = state;
              receiver.put("state", state);
              long stop = c.isNull(2) ? Math.min(System.currentTimeMillis(), end) : c.getLong(2);
              windowStart = Math.max(start, c.getLong(1));
              windowEnd = Math.min(end, stop);
              long coverage = Math.max(0, windowEnd - windowStart);
              receiver.put("recording_window_ms", coverage);
              stage.coverage.merge(src, coverage, Long::sum);
              if (!Arrays.asList("complete", "stopped", "collecting", "running").contains(state))
                stage.gaps.add(src);
            }
          }
          try (Cursor c =
              db.rawQuery("SELECT failed FROM write_health WHERE sid=?", new String[] {sid})) {
            if (c.moveToFirst()) {
              receiver.put("writer_losses", c.getLong(0));
              if (c.getLong(0) > 0) stage.gaps.add(src);
            }
          }
          try (Cursor c =
              db.rawQuery(
                  "SELECT t,row FROM observation WHERE sid=? ORDER BY t,k", new String[] {sid})) {
            while (c.moveToNext()) {
              long at = c.getLong(0);
              String raw = c.getString(1);
              if (sink != null) sink.row("observation", sid, n, at, raw);
              if (at < start || at >= end) {
                stage.outside.merge(src, 1L, Long::sum);
                continue;
              }
              try {
                JSONObject record = new JSONObject(raw);
                stage.accept(record);
                if (src.equals(record.optString("src")) && RfEvidence.localRf(record)) {
                  if (lastMeasured >= 0) maxGap = Math.max(maxGap, at - lastMeasured);
                  else firstMeasured = at;
                  lastMeasured = at;
                }
                lastRecorded = Math.max(lastRecorded, at);
              } catch (JSONException malformed) {
                stage.gaps.add(src);
                stage.other.merge(src + " / undecodable", 1L, Long::sum);
              }
            }
          }
          receiver
              .put("first_measurement_ms", firstMeasured == 0 ? JSONObject.NULL : firstMeasured)
              .put("last_measurement_ms", lastMeasured < 0 ? JSONObject.NULL : lastMeasured)
              .put(
                  "largest_between_measurement_gap_ms",
                  lastMeasured <= firstMeasured ? JSONObject.NULL : maxGap)
              .put("last_record_ms", lastRecorded == 0 ? JSONObject.NULL : lastRecorded);
          if (firstMeasured != 0 && !receiverState.isEmpty())
            receiver
                .put("first_wait_ms", Math.max(0, firstMeasured - windowStart))
                .put("quiet_tail_ms", Math.max(0, windowEnd - lastMeasured));
          try (Cursor c =
              db.rawQuery(
                  "SELECT kind,t,row FROM session_event WHERE sid=? ORDER BY seq",
                  new String[] {sid})) {
            while (c.moveToNext()) {
              String kind = c.getString(0);
              long at = c.getLong(1);
              if (sink != null) sink.row(kind, sid, n, at, c.getString(2));
              if (kind.equals("fix") && at >= start && at < end) stage.fixes++;
            }
          }
        }
      }
    }
    for (Stage st : out) {
      if (st.segments.length() > 0)
        for (String src : SOURCES) if (!st.bySource.containsKey(src)) st.gaps.add(src);
    }
    return out;
  }

  static JSONObject history(
      SQLiteDatabase db, String p, String address, long before, LocationBook.State sites)
      throws JSONException {
    String src = source(p);
    Set<String> ids = new HashSet<>(), homes = new HashSet<>();
    Signal signal = new Signal();
    Map<String, Long> other = new TreeMap<>();
    try (Cursor c =
        db.rawQuery(
            "SELECT sid,row FROM observation WHERE src=? AND radio_addr=? AND t<? ORDER BY t",
            new String[] {src, address, Long.toString(before)})) {
      while (c.moveToNext()) {
        JSONObject row = new JSONObject(c.getString(1));
        String sid = c.getString(0);
        if (!RfEvidence.localRf(row)) {
          other.merge(row.optString("class", "unknown"), 1L, Long::sum);
          continue;
        }
        signal.add(row);
        ids.add(sid);
        if ("home".equals(sites.location("survey/" + sid))) homes.add(sid);
      }
    }
    JSONArray assets = new JSONArray();
    try (Cursor c =
        db.rawQuery(
            "SELECT i.protocol,i.confidence,a.name,d.name FROM asset_identity i JOIN asset a ON"
                + " a.id=i.asset_id LEFT JOIN receipt d ON"
                + " d.name=?||i.protocol||'/'||i.addr||'/'||i.asset_id WHERE i.addr=? ORDER BY"
                + " i.protocol",
            new String[] {InventoryBatch.DISPUTE, address})) {
      while (c.moveToNext())
        assets.put(
            new JSONObject()
                .put("role", c.getString(0))
                .put("confidence", c.isNull(3) ? c.getString(1) : "disputed")
                .put("asset", c.getString(2))
                .put("same_radio_role", p.equals(c.getString(0))));
    }
    return new JSONObject()
        .put("measured", signal.n)
        .put("earlier_nonlive_rows_by_class", new JSONObject(other))
        .put("sessions", ids.size())
        .put("explicit_home_surveys", homes.size())
        .put("registry", assets)
        .put("statistics", signal.n == 0 ? JSONObject.NULL : signal.json(0, false));
  }

  static JSONArray relatedReports(
      SQLiteDatabase db, Set<String> wanted, long before, LocationBook.State sites)
      throws JSONException {
    JSONArray reports = new JSONArray();
    try (Cursor c =
        db.rawQuery(
            "SELECT row FROM receipt WHERE name>=? AND name<? ORDER BY name",
            new String[] {LegacySiteSurveys.PREFIX, LegacySiteSurveys.PREFIX + "~"})) {
      while (c.moveToNext()) {
        JSONObject doc = new JSONObject(c.getString(0));
        long at = LegacySiteSurveys.time(doc.optString("capture"));
        if (at >= before) continue;
        JSONArray entries = doc.optJSONArray("observations");
        for (int i = 0; entries != null && i < entries.length(); i++) {
          JSONObject entry = entries.optJSONObject(i);
          if (entry == null || !wanted.contains(entry.optString("bssid").toUpperCase(Locale.ROOT)))
            continue;
          reports.put(
              new JSONObject()
                  .put("evidence", doc.optString("evidence"))
                  .put("source", doc.optString("source"))
                  .put("capture_ms", at == 0 ? JSONObject.NULL : at)
                  .put("operator_site_label", doc.optString("site"))
                  .put("assigned_site", sites.location("survey/" + doc.optString("session")))
                  .put("entry", entry)
                  .put(
                      "scope",
                      "Historical summary; may overlap the original native journal. Counts remain"
                          + " separate."));
        }
      }
    }
    return reports;
  }

  static JSONObject analyze(SQLiteDatabase db, JSONObject t, EvidenceSink sink) throws Exception {
    Stage[] stages = stages(db, t, sink);
    Set<String> earlier = new HashSet<>();
    JSONArray views = new JSONArray(), cases = new JSONArray();
    Map<String, Set<String>> roles = new TreeMap<>();
    JSONArray nominated = t.getJSONArray("priorities");
    for (int i = 0; i < nominated.length(); i++)
      roles.put(nominated.getString(i), new TreeSet<>(Arrays.asList("ble", "classic", "wifi")));
    for (int i = 0; i < stages.length; i++) {
      Stage s = stages[i];
      Set<String> current = s.identities.keySet();
      Set<String> previous = i == 0 ? Collections.emptySet() : stages[i - 1].identities.keySet();
      Set<String> appeared = new TreeSet<>(current);
      appeared.removeAll(previous);
      Set<String> left = new TreeSet<>(previous);
      left.removeAll(current);
      Set<String> returned = new TreeSet<>(appeared);
      returned.retainAll(earlier);
      Set<String> first = new TreeSet<>(current);
      first.removeAll(earlier);
      JSONArray records = new JSONArray(), protocols = new JSONArray();
      Map<String, Set<String>> perAddress = new TreeMap<>();
      for (Map.Entry<String, Signal> e : s.identities.entrySet()) {
        String[] parts = e.getKey().split("\\|", 2);
        String p = parts[0], addr = parts[1];
        roles.computeIfAbsent(addr, k -> new TreeSet<>()).add(p);
        perAddress.computeIfAbsent(addr, k -> new TreeSet<>()).add(p);
        records.put(
            e.getValue()
                .json(s.coverage.getOrDefault(source(p), 0L), p.equals("ble"))
                .put("role", p)
                .put("address", addr)
                .put("address_scope", AssetRegistry.scope(p, addr)));
      }
      JSONObject overlaps = new JSONObject();
      for (Map.Entry<String, Set<String>> e : perAddress.entrySet())
        if (e.getValue().size() > 1) overlaps.put(e.getKey(), new JSONArray(e.getValue()));
      for (String src : SOURCES) {
        Signal group = s.bySource.get(src);
        long ms = s.coverage.getOrDefault(src, 0L);
        protocols.put(
            new JSONObject()
                .put("source", src)
                .put("recording_window_ms", ms)
                .put("observations", group == null ? 0 : group.n)
                .put("eligible_for_comparison", s.usable(src))
                .put(
                    "statistics",
                    group == null ? JSONObject.NULL : group.json(ms, src.equals(RfEvidence.BLE))));
      }
      views.put(
          new JSONObject()
              .put("name", HomeTrial.NAMES[i])
              .put("completed", s.sealed)
              .put("has_measurement_window", s.segments.length() > 0)
              .put("unique_radio_identities", current.size())
              .put("unique_exact_addresses", perAddress.size())
              .put("identities", records)
              .put("sources", protocols)
              .put("first_in_test", new JSONArray(first))
              .put("appeared_since_previous", new JSONArray(appeared))
              .put(
                  "not_reobserved",
                  s.segments.length() == 0 ? new JSONArray() : new JSONArray(left))
              .put("returned", new JSONArray(returned))
              .put("same_address_across_protocols", overlaps)
              .put("gps_fixes", s.fixes)
              .put("phone_local_events", s.local)
              .put("phone_local_records_by_kind", new JSONObject(s.localByEvent))
              .put("other_rows", new JSONObject(s.other))
              .put("outside_stage_rows_by_source", new JSONObject(s.outside))
              .put("source_gaps", new JSONArray(s.gaps))
              .put("recorders", s.receivers));
      earlier.addAll(current);
    }
    LocationBook.State sites = LocationBook.read(db, Long.MAX_VALUE);
    JSONArray historical = new JSONArray();
    for (Map.Entry<String, Set<String>> role : roles.entrySet())
      for (String p : role.getValue()) {
        String a = role.getKey(), k = key(p, a);
        JSONObject h =
            history(db, p, a, t.getLong("created_ms"), sites).put("address", a).put("role", p);
        historical.put(h);
        for (int i = 1; i < 5; i++) {
          if ((i == 1) != p.equals("wifi")) continue;
          boolean on = i == 4,
              previous = stages[i - 1].identities.containsKey(k),
              here = stages[i].identities.containsKey(k);
          if (!stages[i].usable(source(p))
              || !stages[i - 1].usable(source(p))
              || previous == here
              || here != on) continue;
          boolean restored =
              stages[5].usable(source(p)) && stages[5].identities.containsKey(k) != on;
          Signal positive = on ? stages[i].identities.get(k) : stages[i - 1].identities.get(k);
          String quality =
              positive.n < 3
                  ? "Sparse match"
                  : restored ? "Supported candidate" : "Tentative candidate";
          cases.put(
              new JSONObject()
                  .put("key", i + "|" + k)
                  .put("stage", i)
                  .put("subject", TARGET[i])
                  .put("role", p)
                  .put("address", a)
                  .put("candidate_confidence", quality)
                  .put("pattern", on ? "Observed after power-on" : "Not reobserved after disabling")
                  .put("positive_samples", positive.n)
                  .put("restored_pattern_supported", restored)
                  .put(
                      "limitation",
                      "Intermittent advertising and cumulative device changes can produce the same"
                          + " pattern."));
        }
      }
    JSONArray nativeEvidence = new JSONArray();
    Set<String> bssids = new HashSet<>();
    for (Map.Entry<String, Set<String>> entry : roles.entrySet())
      if (entry.getValue().contains("wifi")) {
        String addr = entry.getKey();
        bssids.add(addr);
        try (Cursor c =
            db.rawQuery(
                "SELECT category,count(*),min(t),max(t),min(signal),max(signal) FROM observation"
                    + " WHERE src=? AND radio_addr=? AND t<? GROUP BY category",
                new String[] {RfEvidence.NATIVE, addr, Long.toString(t.getLong("created_ms"))})) {
          while (c.moveToNext())
            nativeEvidence.put(
                new JSONObject()
                    .put("address", addr)
                    .put("class", c.getString(0))
                    .put("rows", c.getLong(1))
                    .put("first_ms", c.getLong(2))
                    .put("last_ms", c.getLong(3))
                    .put("min_dbm", c.isNull(4) ? JSONObject.NULL : c.getDouble(4))
                    .put("max_dbm", c.isNull(5) ? JSONObject.NULL : c.getDouble(5)));
        }
      }
    return new JSONObject()
        .put("schema", "dd-pocket-guided-home-report-v1")
        .put("earlier_native_journal", nativeEvidence)
        .put(
            "earlier_root_and_fieldkit_summaries",
            relatedReports(db, bssids, t.getLong("created_ms"), sites))
        .put("trial", t)
        .put("stages", views)
        .put("historical_before_trial", historical)
        .put("suggestions", cases)
        .put(
            "history_scope",
            "All earlier rows in the local observation journal by exact source and address. Home"
                + " counts require explicit site links. Native and indexed FieldKit survey"
                + " summaries are shown separately. Undated report aggregates cannot establish an"
                + " appearance time.")
        .put(
            "rate_definition",
            "BLE callback records per second of its recorded scanner window; scanner coverage and"
                + " transmitter rate can differ.")
        .put(
            "address_privacy",
            "The same exact bytes can occur in different roles. Unreported address type or rotation"
                + " remains unknown. No different addresses are joined.")
        .put(
            "external_receivers",
            "OnePlus only unless a separate timestamped household capture is supplied.");
  }
}
