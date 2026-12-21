package com.digitaldropkick.pocket;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.*;
import java.util.*;
import org.json.*;

/** Same-signer, read-only interface. All paths and queries are fixed and arguments are bound. */
public final class SweepProvider extends ContentProvider {
  private RfLedger ledger;

  public boolean onCreate() {
    ledger = new RfLedger(getContext(), false);
    SweepSessions.schedule(getContext());
    return true;
  }

  private static MatrixCursor result() {
    return new MatrixCursor(new String[] {"json"});
  }

  private static void add(MatrixCursor out, JSONObject j) {
    out.addRow(new Object[] {j.toString()});
  }

  private static long before(Uri u) {
    try {
      return Math.max(1, Long.parseLong(u.getQueryParameter("before")));
    } catch (Exception e) {
      return Long.MAX_VALUE;
    }
  }

  // Same presentation for a live projection or one saved record. Keep it out of the original row.
  static void present(JSONObject row, JSONObject display) throws JSONException {
    WifiRoles.project(row, display);
    if (!display.optBoolean("wifi_ap", true)) {
      for (String key : new String[] {"asset_name", "label", "name", "registry_confidence", "site_expected"})
        display.remove(key);
    }
    if (RadioLabel.applies(row)) {
      display.put("radio_title", RadioLabel.title(row));
      display.put("interpretation", RadioLabel.facts(row).json());
    }
  }

  static JSONObject eventPresentation(String kind, JSONObject row) throws JSONException {
    String source = "packet".equals(kind) ? "USB receiving radio"
        : "fix".equals(kind) ? "Handset location provider" : "";
    String category = row.optString("class", kind);
    if (!com.digitaldropkick.radio.BroadcastFacts.supported(source,category)) return null;
    com.digitaldropkick.radio.BroadcastFacts f =
        com.digitaldropkick.radio.BroadcastFacts.from(row,source,category);
    return new JSONObject().put("src",source).put("class",category)
        .put("radio_title",f.title()).put("interpretation",f.json());
  }

  // Read only compact, exact receiver receipts. Cache misses for this query, never across polls.
  private void present(JSONObject row, JSONObject display, Map<String, JSONObject> dwells)
      throws JSONException {
    present(row, display);
    if (!RfEvidence.NATIVE.equals(row.optString("src"))
        || !"beacon".equals(row.optString("class")) || !display.optBoolean("wifi_ap")) return;
    String sid = row.optString("session");
    if (sid.matches("[a-f0-9]{32}") && !dwells.containsKey(sid) && dwells.size() < 41) {
      JSONObject receipt = null;
      try (Cursor c = ledger.getReadableDatabase().rawQuery(
          "SELECT row FROM receipt WHERE name=? AND length(row)<=65536",
          new String[] {"sweep-native/" + sid})) {
        if (c.moveToFirst()) receipt = new JSONObject(c.getString(0));
      } catch (JSONException | android.database.sqlite.SQLiteException unavailable) {
        // A missing or damaged optional receipt must not hide the original observation.
      }
      dwells.put(sid, receipt);
    }
    display.put("wifi_dwell", WifiRoles.dwell(row, dwells.get(sid)));
  }

  // Never mutate a source object in the shared Live snapshot.
  static JSONObject recorderStatus(JSONObject prior, JSONObject metrics, String lease, long now)
      throws JSONException {
    if (lease.isEmpty()) return prior;
    if (metrics == null || metrics.optInt("version") != 1 || !lease.equals(metrics.optString("session")))
      return new JSONObject().put("session", lease).put("state", "awaiting recorder receipt")
          .put("detail", "A recording was requested. Listening and saved samples are unconfirmed.");
    JSONObject copy = prior == null || !lease.equals(prior.optString("session"))
        ? new JSONObject() : new JSONObject(prior.toString());
    boolean current = RfEvidence.recent(metrics.optLong("updated_ms"), now, ReceiverEvidence.HEARTBEAT);
    return copy.put("session", lease).put("at", metrics.optLong("updated_ms"))
        .put("state", current ? metrics.optString("state") : "stale recorder receipt")
        .put("detail", CaptureMetrics.describe(metrics, now, current));
  }

  private JSONObject health(Context c, JSONObject existing) throws JSONException {
    JSONObject out = new JSONObject();
    if (existing != null)
      for (Iterator<String> keys = existing.keys(); keys.hasNext();) {
        String k = keys.next();
        out.put(k, existing.opt(k));
      }
    SharedPreferences runtime = c.getSharedPreferences(FieldCaptureService.PREF, 0);
    try {
      JSONObject sample = ledger.queryJson("SELECT row FROM receipt WHERE name=?", SweepHealth.KEY)
          .optJSONObject(0);
      JSONObject instrument = SweepHealth.display(sample, Rounds.prefs(c).getString("id", ""),
          android.os.SystemClock.elapsedRealtime());
      if (instrument != null) out.put("Phone", instrument);
    } catch (JSONException | android.database.sqlite.SQLiteException unavailable) {
      // Instrument diagnostics are optional. Always return the actual source receipts.
    }
    for (String source : FieldCaptureService.TYPES) {
      String lease = runtime.getString("id/" + source, "");
      if (lease.isEmpty()) continue;
      JSONObject m = CaptureMetrics.latest(ledger.getReadableDatabase(), source);
      JSONObject sourceStatus = recorderStatus(out.optJSONObject(source), m, lease, System.currentTimeMillis());
      if (sourceStatus != null) out.put(source, sourceStatus);
    }
    return out;
  }

  public Cursor query(Uri u, String[] columns, String selection, String[] args, String order) {
    MatrixCursor out = result();
    try {
      List<String> path = u.getPathSegments();
      if (path.size() != 1) throw new IllegalArgumentException("Unknown view");
      Context c = getContext();
      SharedPreferences p = Rounds.prefs(c);
      Map<String, JSONObject> dwells = new HashMap<>();
      switch (path.get(0)) {
        case "state":
          {
            boolean recording = Rounds.active(c);
            JSONObject state =
                new JSONObject()
                    .put("active", recording)
                    .put("ours", p.getBoolean("sweep", false))
                    .put("run", p.getString("id", ""))
                    .put("status", Rounds.status(c))
                    .put("root", p.getString("nativeNote", ""))
                    .put("usb", p.getString("usbNote", ""))
                    .put("native_active", RoundNative.busy(c))
                    .put("recovery_review", !recording && RoundNative.busy(c)
                        ? new RoundNative(c).recoveryReview() : "")
                    .put("report_folder", FieldDashboard.linkedTree(c) != null)
                    .put("root_requested", p.getBoolean("root", false))
                    .put("station_available",true)
                    .put("station_configured",StationMode.valid(StationMode.target(c)))
                    .put("station_running",recording && p.getBoolean(StationMode.KEY,false))
                    .put("station_series",p.getString(StationMode.SERIES,""))
                    .put("station_delivery",StationMode.status(c))
                    .put("lora_quick_start", true)
                    .put("product", BuildConfig.VERSION_NAME);
            if (recording && state.optBoolean("ours")) {
              state.put("cycle_minutes", p.getInt("cycle", 10))
                  .put("requested_repeat_minutes", p.getInt("requestedCycle", 0));
            }
            if (recording && state.optBoolean("ours") && state.optBoolean("root_requested")) {
              state.put("pass_timing", SweepBudget.describe(p.getString("rootProfile", ""),
                  p.getInt("groupSize", 0)));
              long remaining = p.getLong("managedUntil", 0) - android.os.SystemClock.elapsedRealtime();
              if (remaining > 0) state.put("managed_wait_s", (remaining + 999) / 1000);
            }
            EnvironmentEngine engine = EnvironmentEngine.get(c);
            boolean needPoints = !"1".equals(u.getQueryParameter("summary"));
            if (needPoints) engine.sweepView();
            EnvironmentState s = engine.latest;
            JSONArray points = new JSONArray();
            if (recording && state.optBoolean("ours"))
              state.put("health", health(c, s == null ? null : s.health));
            else if (s != null) state.put("health", s.health);
            if (s != null) {
              state
                  .put("sequence", s.sequence)
                  .put("generated", s.generated)
                  .put("gps", s.gps)
                  .put("backlog", s.backlog)
                  .put("projection_evictions", s.evictions)
                  .put("site", s.site);
              long now = System.currentTimeMillis();
              if (needPoints) for (JSONObject row : s.measurements) {
                if (!RfEvidence.recent(
                    row.optLong("at"), now, RfEvidence.freshFor(row.optString("src")))) continue;
                JSONObject brief = new JSONObject();
                for (String key :
                    new String[] {
                      "src",
                      "key",
                      "addr",
                      "name",
                      "at",
                      "rssi",
                      "plot_rssi",
                      "registry_confidence",
                      "asset_name",
                      "label",
                      "site_expected",
                      "window_samples",
                      "window_median",
                      "window_rssi_samples",
                      "saved_frame",
                      "class",
                      "session",
                      "raw_ref",
                      "enrollment_change",
                      "mhz",
                      "snr",
                      "path",
                      "measurement_scope",
                      "relay_node"
                    }) if (row.has(key)) brief.put(key, row.get(key));
                present(row, brief, dwells);
                brief.put("key", row.optString("journal_key", row.optString("key")));
                points.put(brief);
              }
            }
            // Each identity is its own CursorWindow row, including ones without RSSI.
            add(out, state.put("points", points.length()));
            for (int n = 0; n < points.length(); n++) add(out, points.getJSONObject(n));
            break;
          }
        case "records":
          {
            String type = u.getQueryParameter("type");
            boolean events = "events".equals(type);
            String sql =
                events
                    ? "SELECT seq AS cursor,sid,kind,t,row FROM session_event WHERE seq<?"
                    : "SELECT rowid AS cursor,src,k,sid,identity,t,row FROM observation WHERE"
                        + " rowid<?";
            ArrayList<String> bind = new ArrayList<>();
            bind.add(Long.toString(before(u)));
            String folder = u.getQueryParameter("folder");
            if (folder != null) {
              String prefix =
                  SweepSessions.prefix(SweepSessions.read(SweepSessions.find(c, folder)));
              sql +=
                  " AND sid IN (SELECT substr(name,length(?)+1) FROM receipt WHERE name GLOB"
                      + " ?||'*')";
              bind.add(prefix);
              bind.add(prefix);
            }
            if (events) {
              String kind = u.getQueryParameter("kind");
              if (kind != null) {
                sql += " AND kind=?";
                bind.add(kind);
              }
            } else {
              for (String key : new String[] {"src", "addr", "k"}) {
                String term = u.getQueryParameter(key);
                if (term != null) {
                  sql += " AND " + ("addr".equals(key) ? "radio_addr" : key) + "=?";
                  bind.add(term);
                }
              }
            }
            sql += events ? " ORDER BY seq DESC LIMIT 41" : " ORDER BY rowid DESC LIMIT 41";
            try (Cursor cur =
                ledger.getReadableDatabase().rawQuery(sql, bind.toArray(new String[0]))) {
              while (cur.moveToNext()) {
                JSONObject record = RfLedger.columns(cur);
                JSONObject row = new JSONObject(record.getString("row"));
                record.put("row", row);
                if (!events) {
                  JSONObject display = new JSONObject();
                  if (record.optString("sid").equals(row.optString("session")))
                    present(row, display, dwells);
                  else present(row, display);
                  if (display.length() > 0) record.put("presentation", display);
                } else {
                  JSONObject display = eventPresentation(record.optString("kind"), row);
                  if (display != null) record.put("presentation", display);
                }
                add(out, record);
              }
            }
            break;
          }
        case "history":
          {
            for (File dir : SweepSessions.folders(c)) add(out, SweepSessions.read(dir));
            break;
          }
        default:
          throw new IllegalArgumentException("Unknown view");
      }
    } catch (Exception e) {
      out.close();
      throw new IllegalArgumentException("Could not read Pocket evidence", e);
    }
    return out;
  }

  public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
    List<String> p = u.getPathSegments();
    if (!"r".equals(mode) || p.size() != 2 || !"archive".equals(p.get(0)))
      throw new FileNotFoundException();
    File dir = SweepSessions.find(getContext(), p.get(1));
    return ParcelFileDescriptor.open(
        new File(dir, "evidence.zip"), ParcelFileDescriptor.MODE_READ_ONLY);
  }

  public String getType(Uri u) {
    return u.getPath().startsWith("/archive/")
        ? "application/zip"
        : "vnd.android.cursor.dir/vnd.ddpocket.evidence";
  }

  public Uri insert(Uri u, ContentValues v) {
    throw new UnsupportedOperationException();
  }

  public int update(Uri u, ContentValues v, String s, String[] a) {
    throw new UnsupportedOperationException();
  }

  public int delete(Uri u, String s, String[] a) {
    throw new UnsupportedOperationException();
  }
}
