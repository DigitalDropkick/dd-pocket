package com.digitaldropkick.pocket;

import android.app.*;
import android.content.*;
import android.widget.*;
import java.util.*;
import org.json.*;

/** Captures the operator's selection at start. Never infers a trusted assignment from RF clues. */
final class SurveyLocation {
  static final String PREF = "location-default";
  static final String GPS = "Match saved GPS places";
  final Activity a;
  final Button location;
  final CheckBox auto;
  String site;

  SurveyLocation(Activity a, LinearLayout f) {
    this.a = a;
    android.content.SharedPreferences p = a.getSharedPreferences(PREF, 0);
    site = p.getString("selected", "");
    location = new Button(a);
    location.setAllCaps(false);
    f.addView(location);
    auto = new CheckBox(a);
    auto.setText("Automatically contribute completed surveys to this baseline");
    auto.setChecked(p.getBoolean("auto", false));
    f.addView(auto);
    label();
    location.setOnClickListener(v -> choose());
  }

  private void label() {
    location.setText("Location · " + (site.isEmpty() ? "Unassigned" : site));
    auto.setVisibility(GPS.equals(site) ? android.view.View.GONE : android.view.View.VISIBLE);
  }

  private void choose() {
    java.util.concurrent.CompletableFuture.supplyAsync(
            () -> {
              try (RfLedger db = new RfLedger(a.getApplicationContext(), false)) {
                return new ArrayList<>(
                    LocationBook.read(db.getReadableDatabase(), Long.MAX_VALUE).labels.keySet());
              } catch (Exception e) {
                return new ArrayList<String>();
              }
            })
        .thenAccept(
            names ->
                a.runOnUiThread(
                    () -> {
                      if (a.isFinishing() || a.isDestroyed()) return;
                      for (String preset : new String[] {"home", "car"})
                        if (!names.contains(preset)) names.add(preset);
                      names.add(0, "Unassigned");
                      names.add(1, "Suggest automatically");
                      names.add(2, GPS);
                      names.add("Create location");
                      new AlertDialog.Builder(a)
                          .setTitle("Collection location")
                          .setItems(
                              names.toArray(new String[0]),
                              (d, i) -> {
                                if (i == names.size() - 1) {
                                  EditText name = new EditText(a);
                                  name.setHint("Location name");
                                  new AlertDialog.Builder(a)
                                      .setTitle("New collection location")
                                      .setView(name)
                                      .setNegativeButton("Cancel", null)
                                      .setPositiveButton(
                                          "Use location",
                                          (dialog, w) -> {
                                            try {
                                              site = LocationBook.key(name.getText().toString());
                                              label();
                                            } catch (Exception e) {
                                              RegistryForms.error(a, e.getMessage());
                                            }
                                          })
                                      .show();
                                } else {
                                  site = i == 0 ? "" : names.get(i);
                                  label();
                                }
                              })
                          .setNegativeButton("Cancel", null)
                          .show();
                    }));
  }

  String token() {
    a.getSharedPreferences(PREF, 0)
        .edit()
        .putString("selected", site)
        .putBoolean("auto", auto.isChecked())
        .apply();
    try {
      return new JSONObject()
          .put("site", site)
          .put(
              "auto",
              auto.isChecked()
                  && !site.isEmpty()
                  && !"Suggest automatically".equals(site)
                  && !GPS.equals(site))
          .toString();
    } catch (JSONException invalid) {
      return "";
    }
  }

  static void remember(RfLedger db, String sid, String token) throws JSONException {
    if (token == null || token.isEmpty()) return;
    JSONObject p = new JSONObject(token);
    db.receipt("inventory-collection-location/" + sid, p);
    String loc = p.optString("site");
    if (loc.isEmpty() || "Suggest automatically".equals(loc) || GPS.equals(loc)) return;
    android.database.sqlite.SQLiteDatabase sql = db.getWritableDatabase();
    sql.beginTransaction();
    try {
      LocationBook.State s = LocationBook.read(sql, Long.MAX_VALUE);
      String k = LocationBook.key(loc);
      if (!s.labels.containsKey(k) && !s.groups.containsKey(k)) {
        JSONArray edit = new JSONArray();
        LocationBook.change(edit, s, "location", k, loc);
        LocationBook.commit(sql, s.revision, edit, "Create collection location");
      }
      sql.setTransactionSuccessful();
    } finally {
      sql.endTransaction();
    }
  }

  static void complete(RfLedger db, String sid, boolean complete) throws JSONException {
    android.database.sqlite.SQLiteDatabase sql = db.getWritableDatabase();
    try (android.database.Cursor c =
        sql.rawQuery(
            "SELECT row FROM receipt WHERE name=?",
            new String[] {"inventory-collection-location/" + sid})) {
      if (!c.moveToFirst()) return;
      JSONObject p = new JSONObject(c.getString(0));
      if (GPS.equals(p.optString("site"))) {
        GpsSurveyLocation.complete(db, sid, complete);
        return;
      }
      if (!complete) return;
      if (!p.optBoolean("auto")) return;
      String loc = LocationBook.key(p.getString("site"));
      if ("suggest automatically".equals(loc)) return;
      sql.beginTransaction();
      try {
        LocationBook.State s = LocationBook.read(sql, Long.MAX_VALUE);
        loc = s.groups.getOrDefault(loc, loc);
        String k = "survey/" + sid;
        // An explicit operator removal is an existing decision, including when its value is empty.
        if (!s.assign.containsKey(k) && s.location(k).isEmpty() && s.labels.containsKey(loc)) {
          JSONArray e = new JSONArray();
          LocationBook.change(e, s, "assignment", k, loc);
          LocationBook.commit(sql, s.revision, e, "Completed survey · operator opt-in");
        }
        sql.setTransactionSuccessful();
      } finally {
        sql.endTransaction();
      }
    }
  }
}
