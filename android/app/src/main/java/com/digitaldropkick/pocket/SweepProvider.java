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

  public Cursor query(Uri u, String[] columns, String selection, String[] args, String order) {
    MatrixCursor out = result();
    try {
      List<String> path = u.getPathSegments();
      if (path.size() != 1) throw new IllegalArgumentException("Unknown view");
      Context c = getContext();
      SharedPreferences p = Rounds.prefs(c);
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
                    .put("report_folder", FieldDashboard.linkedTree(c) != null)
                    .put("root_requested", p.getBoolean("root", false))
                    .put("lora_quick_start", true)
                    .put("product", BuildConfig.VERSION_NAME);
            EnvironmentState s = EnvironmentEngine.get(c).latest;
            JSONArray points = new JSONArray();
            if (s != null) {
              state
                  .put("sequence", s.sequence)
                  .put("generated", s.generated)
                  .put("health", s.health)
                  .put("gps", s.gps)
                  .put("backlog", s.backlog)
                  .put("projection_evictions", s.evictions)
                  .put("site", s.site);
              long now = System.currentTimeMillis();
              for (JSONObject row : s.measurements) {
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
                      "mhz",
                      "snr",
                      "path",
                      "measurement_scope",
                      "relay_node"
                    }) if (row.has(key)) brief.put(key, row.get(key));
                if (RfEvidence.NATIVE.equals(row.optString("src"))) brief.put("beacon_details",WifiRoles.beaconDetails(row));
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
                record.put("row", new JSONObject(record.getString("row")));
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
