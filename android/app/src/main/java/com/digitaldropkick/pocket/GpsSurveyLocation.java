package com.digitaldropkick.pocket;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.LinkedHashMap;
import java.util.Map;
import org.json.JSONException;
import org.json.JSONObject;

/** Assign an opted-in, completed local survey only with continuous receiver location coverage. */
final class GpsSurveyLocation {
  static final String PREFIX = "location-gps-result/";
  static final String OPT_IN = "gps-contribute/";
  private static final String MEASURED =
      "((src='Bluetooth LE' AND category='advertisement')"
          + " OR (src='Android Wi-Fi' AND category='platform_update')"
          + " OR (src='Native Wi-Fi' AND category='beacon')"
          + " OR (src='Bluetooth Classic' AND category='classic_response'))";

  static final class Window {
    final ReceiverPlace place;
    final long first, last;
    long previous, count;
    boolean coveredStart, gap, crossed, uncertain, outside;

    Window(ReceiverPlace place, long first, long last) {
      this.place = place;
      this.first = first;
      this.last = last;
    }

    void fix(long t, ReceiverPlace.Match match) {
      if (t < first - ReceiverPlace.MAX_FIX_AGE || t > last) return;
      if (t <= first) {
        // Several fixes can share a timestamp. Conflicting evidence at that instant is retained.
        if (t != previous) {
          crossed = false;
          uncertain = false;
          outside = false;
          count = 0;
        }
        coveredStart = true;
      } else if (!coveredStart || t - previous > ReceiverPlace.MAX_FIX_AGE) {
        gap = true;
      }
      if (match != ReceiverPlace.Match.INSIDE) crossed = true;
      if (match == ReceiverPlace.Match.NO_FIX) uncertain = true;
      if (match == ReceiverPlace.Match.OUTSIDE) outside = true;
      if (previous != t) count++;
      previous = t;
    }

    boolean matches() {
      return validCoverage() && !crossed;
    }

    boolean validCoverage() {
      return coveredStart
          && !gap
          && count > 0
          && RfEvidence.recent(previous, last, ReceiverPlace.MAX_FIX_AGE);
    }
  }

  static void complete(RfLedger ledger, String sid, boolean finished) throws JSONException {
    SQLiteDatabase db = ledger.getWritableDatabase();
    if (!finished) {
      receipt(ledger, sid, "Survey did not complete with measurements", "", 0, 0);
      return;
    }
    if (ledger.demo) return;
    LocationBook.State state = LocationBook.read(db, Long.MAX_VALUE);
    Map<String, ReceiverPlace> enabled = new LinkedHashMap<>();
    Context c = ledger.application;
    for (String site : state.labels.keySet()) {
      if (!c.getSharedPreferences(SurveyLocation.PREF, 0).getBoolean(OPT_IN + site, false))
        continue;
      ReceiverPlace p = ReceiverPlace.forSite(c, site);
      if (p != null) enabled.put(site, p);
    }
    if (enabled.isEmpty()) {
      receipt(ledger, sid, "No enabled location with a saved GPS footprint", "", 0, 0);
      return;
    }
    long first, last, rows;
    try (Cursor observations =
        db.rawQuery(
            "SELECT min(t),max(t),count(*) FROM observation WHERE sid=? AND " + MEASURED,
            new String[] {sid})) {
      observations.moveToFirst();
      first = observations.getLong(0);
      last = observations.getLong(1);
      rows = observations.getLong(2);
    }
    if (first <= 0 || rows == 0) {
      receipt(ledger, sid, "No eligible original receiver measurements", "", 0, 0);
      return;
    }
    Map<String, Window> windows = new LinkedHashMap<>();
    for (Map.Entry<String, ReceiverPlace> e : enabled.entrySet())
      windows.put(e.getKey(), new Window(e.getValue(), first, last));
    // Only this phone's receiver journal can supply GPS. A fresh fix may precede the first RF row.
    try (Cursor fixes =
        db.rawQuery(
            "SELECT e.t,e.row FROM session_event e JOIN receiver_run r ON r.id=e.sid"
                + " WHERE e.kind='fix' AND e.t BETWEEN ? AND ? ORDER BY e.t,e.seq",
            new String[] {Long.toString(first - ReceiverPlace.MAX_FIX_AGE), Long.toString(last)})) {
      while (fixes.moveToNext()) {
        long t = fixes.getLong(0);
        JSONObject f = new JSONObject(fixes.getString(1));
        boolean valid =
            RfEvidence.validFix(f)
                && RfEvidence.ms(f, "time") == t
                && "gps".equals(f.optString("provider"))
                && f.has("mock")
                && !f.optBoolean("mock", true);
        for (Window w : windows.values())
          w.fix(
              t,
              valid
                  ? w.place.locate(
                      f.optDouble("lat"), f.optDouble("lon"), f.optDouble("accuracy_m"))
                  : ReceiverPlace.Match.NO_FIX);
      }
    }
    String match = "";
    int matches = 0, possible = 0;
    long fixes = 0;
    boolean full = false, unverified = false;
    for (Map.Entry<String, Window> e : windows.entrySet()) {
      Window win = e.getValue();
      full |= win.validCoverage();
      if (win.validCoverage() && !win.outside) possible++;
      unverified |= win.uncertain;
      fixes = Math.max(fixes, win.count);
      if (win.matches()) {
        match = e.getKey();
        matches++;
      }
    }
    if (matches != 1 || possible != 1) {
      String reason =
          matches > 0 && possible > 1
              ? "GPS cannot distinguish the enabled footprints"
              : unverified
                  ? "Unverified receiver GPS fix"
                  : full
                      ? "Receiver crossed a boundary or was outside"
                      : "Incomplete receiver GPS coverage";
      receipt(ledger, sid, reason, "", rows, fixes);
      return;
    }
    db.beginTransaction();
    try {
      state = LocationBook.read(db, Long.MAX_VALUE);
      String key = "survey/" + sid;
      if (!state.labels.containsKey(match)
          || !c.getSharedPreferences(SurveyLocation.PREF, 0).getBoolean(OPT_IN + match, false)) {
        receipt(ledger, sid, "Location rule changed during review", "", rows, fixes);
      } else if (state.assign.containsKey(key) || !state.location(key).isEmpty()) {
        if (!state.location(key).equals(match))
          receipt(ledger, sid, "Existing location decision preserved", "", rows, fixes);
      } else {
        org.json.JSONArray changes = new org.json.JSONArray();
        LocationBook.change(changes, state, "assignment", key, match);
        LocationBook.commit(
            db, state.revision, changes, "Completed survey · verified receiver GPS");
        receipt(ledger, sid, "Assigned by receiver GPS", match, rows, fixes);
      }
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  private static void receipt(
      RfLedger db, String sid, String outcome, String site, long rows, long fixes)
      throws JSONException {
    db.receipt(
        PREFIX + sid,
        new JSONObject()
            .put("outcome", outcome)
            .put("site", site)
            .put("rows", rows)
            .put("fixes", fixes));
  }

  private GpsSurveyLocation() {}
}
