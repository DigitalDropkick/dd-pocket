package com.digitaldropkick.pocket;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.*;
import org.json.*;

/**
 * Append-only metadata in the existing private site-context store. The raw journal remains
 * immutable.
 */
final class LocationBook {
  static final String PREFIX = "inventory-location/v1/";

  static String key(String site) {
    String name = site.trim();
    if (name.isEmpty() || name.length() > 64 || name.matches(".*[\\p{Cntrl}].*"))
      throw new IllegalArgumentException("Enter a location name of 1–64 characters");
    return name.toLowerCase(Locale.ROOT);
  }

  static final class State {
    final Map<String, String> labels = new TreeMap<>(),
        assign = new HashMap<>(),
        notes = new HashMap<>(),
        classification = new HashMap<>();
    final Map<String, Set<String>> inherited = new HashMap<>(),
        expected = new HashMap<>(),
        anchors = new HashMap<>();
    final List<JSONObject> revisions = new ArrayList<>();
    long revision, updated, watermark = Long.MAX_VALUE;

    String location(String id) {
      if (assign.containsKey(id)) return assign.get(id);
      Set<String> legacy = inherited.get(id);
      return legacy == null || legacy.isEmpty()
          ? ""
          : legacy.size() == 1 ? legacy.iterator().next() : "(conflicting legacy assignments)";
    }

    String classify(String site, String id) {
      return classification.getOrDefault(site + "\n" + id, "");
    }
  }

  static State read(SQLiteDatabase db, long until) throws JSONException {
    State out = new State();
    Map<Long, String> refs = new HashMap<>();
    try (Cursor c = db.rawQuery("SELECT id,site FROM site_reference ORDER BY id", null)) {
      while (c.moveToNext()) {
        String name = c.getString(1);
        if (name == null || name.trim().isEmpty()) continue;
        String loc = name.trim().toLowerCase(Locale.ROOT);
        out.labels.putIfAbsent(loc, name);
        refs.put(c.getLong(0), loc);
      }
    }
    try (Cursor c = db.rawQuery("SELECT ref,sid FROM site_survey", null)) {
      while (c.moveToNext()) {
        String loc = refs.get(c.getLong(0));
        if (loc != null)
          out.inherited.computeIfAbsent("survey/" + c.getString(1), k -> new HashSet<>()).add(loc);
      }
    }
    try (Cursor c = db.rawQuery("SELECT ref,protocol,addr FROM site_expectation", null)) {
      while (c.moveToNext()) {
        String loc = refs.get(c.getLong(0));
        if (loc != null)
          out.expected
              .computeIfAbsent(loc, k -> new HashSet<>())
              .add(c.getString(1) + "|" + c.getString(2));
      }
    }
    try (Cursor c =
        db.rawQuery(
            "SELECT row FROM receipt WHERE name>=? AND name<? ORDER BY name",
            new String[] {PREFIX, PREFIX + "~"})) {
      while (c.moveToNext()) {
        JSONObject r = new JSONObject(c.getString(0));
        long n = r.getLong("revision");
        if (n > until) break;
        apply(out, r);
        out.revisions.add(r);
        out.revision = n;
        out.updated = r.getLong("at");
        out.watermark = r.optLong("observation_watermark", Long.MAX_VALUE);
      }
    }
    if (until != Long.MAX_VALUE && !out.revisions.isEmpty()) {
      JSONObject snapshot = out.revisions.get(out.revisions.size() - 1).optJSONObject("legacy");
      if (snapshot != null) {
        out.labels.clear();
        out.inherited.clear();
        out.expected.clear();
        unpackLabels(snapshot.getJSONArray("locations"), out.labels);
        unpackSets(snapshot.getJSONArray("assignments"), out.inherited);
        unpackSets(snapshot.getJSONArray("expectations"), out.expected);
        for (JSONObject r : out.revisions) apply(out, r);
      }
    }
    return out;
  }

  private static void unpackLabels(JSONArray a, Map<String, String> out) throws JSONException {
    for (int i = 0; i < a.length(); i++) {
      JSONArray e = a.getJSONArray(i);
      out.put(e.getString(0), e.getString(1));
    }
  }

  private static void unpackSets(JSONArray a, Map<String, Set<String>> out) throws JSONException {
    for (int i = 0; i < a.length(); i++) {
      JSONArray e = a.getJSONArray(i);
      out.computeIfAbsent(e.getString(0), k -> new HashSet<>()).add(e.getString(1));
    }
  }

  private static JSONArray pairs(SQLiteDatabase db, String sql) throws JSONException {
    JSONArray rows = new JSONArray();
    try (Cursor c = db.rawQuery(sql, null)) {
      while (c.moveToNext()) rows.put(new JSONArray().put(c.getString(0)).put(c.getString(1)));
    }
    return rows;
  }

  private static JSONObject legacy(SQLiteDatabase db) throws JSONException {
    return new JSONObject()
        .put(
            "locations",
            pairs(
                db,
                "SELECT lower(trim(site)),min(site) FROM site_reference GROUP BY lower(trim(site))"
                    + " ORDER BY 1"))
        .put(
            "assignments",
            pairs(
                db,
                "SELECT DISTINCT 'survey/'||s.sid,lower(trim(r.site)) FROM site_survey s JOIN"
                    + " site_reference r ON r.id=s.ref ORDER BY 1,2"))
        .put(
            "expectations",
            pairs(
                db,
                "SELECT DISTINCT lower(trim(r.site)),e.protocol||'|'||e.addr FROM site_expectation"
                    + " e JOIN site_reference r ON r.id=e.ref ORDER BY 1,2"));
  }

  static void apply(State state, JSONObject r) throws JSONException {
    JSONArray events = r.getJSONArray("changes");
    for (int i = 0; i < events.length(); i++) {
      JSONObject e = events.getJSONObject(i);
      String k = e.getString("key"), v = e.getString("after");
      switch (e.getString("kind")) {
        case "assignment":
          state.assign.put(k, v);
          break;
        case "note":
          state.notes.put(k, v);
          break;
        case "location":
          if (v.isEmpty()) state.labels.remove(k);
          else state.labels.put(k, v);
          break;
        case "classification":
          state.classification.put(k, v);
          break;
        case "stationary":
          String[] parts = k.split("\n", 2);
          if (parts.length != 2) throw new JSONException("Invalid stationary record");
          Set<String> ids = state.anchors.computeIfAbsent(parts[0], x -> new HashSet<>());
          if (v.equals("yes")) ids.add(parts[1]);
          else ids.remove(parts[1]);
          break;
        default:
          throw new JSONException("Unsupported location update");
      }
    }
  }

  static String before(State s, String type, String k) {
    switch (type) {
      case "assignment":
        return s.location(k);
      case "note":
        return s.notes.getOrDefault(k, "");
      case "location":
        return s.labels.getOrDefault(k, "");
      case "classification":
        return s.classification.getOrDefault(k, "");
      case "stationary":
        String[] pair = k.split("\n", 2);
        return s.anchors.getOrDefault(pair[0], Collections.emptySet()).contains(pair[1])
            ? "yes"
            : "";
      default:
        throw new IllegalArgumentException("Unsupported location update");
    }
  }

  static void change(JSONArray out, State state, String type, String k, String v)
      throws JSONException {
    String previous = before(state, type, k);
    if (!previous.equals(v))
      out.put(
          new JSONObject().put("kind", type).put("key", k).put("before", previous).put("after", v));
  }

  static long commit(SQLiteDatabase db, long expected, JSONArray changes, String why)
      throws JSONException {
    if (changes.length() == 0) return expected;
    db.beginTransaction();
    try {
      State fresh = read(db, Long.MAX_VALUE);
      Set<String> distinct = new HashSet<>();
      if (fresh.revision != expected)
        throw new JSONException("Locations changed. Refresh and review again.");
      for (int n = 0; n < changes.length(); n++) {
        JSONObject e = changes.getJSONObject(n);
        if (!distinct.add(e.getString("kind") + "\u0000" + e.getString("key"))
            || !before(fresh, e.getString("kind"), e.getString("key"))
                .equals(e.getString("before")))
          throw new JSONException("A reviewed value changed.");
      }
      long id = expected + 1;
      JSONObject r =
          new JSONObject()
              .put("schema", "dd-pocket-location-revision-v1")
              .put("revision", id)
              .put(
                  "observation_watermark",
                  android.database.DatabaseUtils.longForQuery(
                      db, "SELECT COALESCE(MAX(rowid),0) FROM observation", null))
              .put("legacy", legacy(db))
              .put("at", System.currentTimeMillis())
              .put("reason", why)
              .put("changes", changes);
      ContentValues v = new ContentValues();
      v.put("name", String.format(Locale.ROOT, PREFIX + "%016d", id));
      v.put("row", r.toString());
      db.insertOrThrow("receipt", null, v);
      db.setTransactionSuccessful();
      return id;
    } finally {
      db.endTransaction();
    }
  }

  static JSONArray inverse(State state) throws JSONException {
    JSONArray a = new JSONArray();
    if (state.revisions.isEmpty()) return a;
    JSONArray previous = state.revisions.get(state.revisions.size() - 1).getJSONArray("changes");
    for (int i = previous.length() - 1; i >= 0; i--) {
      JSONObject e = previous.getJSONObject(i);
      change(a, state, e.getString("kind"), e.getString("key"), e.getString("before"));
    }
    return a;
  }

  static String display(State s, String site) {
    return s.labels.getOrDefault(site, site.isEmpty() ? "Unassigned" : site);
  }
}
