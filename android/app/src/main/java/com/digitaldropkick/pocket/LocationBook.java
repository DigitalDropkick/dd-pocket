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
        groups = new TreeMap<>(),
        assign = new HashMap<>(),
        notes = new HashMap<>(),
        classification = new HashMap<>();
    boolean canonical;
    final Map<String, Set<String>> inherited = new HashMap<>(),
        expected = new HashMap<>(),
        anchors = new HashMap<>();
    final List<JSONObject> revisions = new ArrayList<>();
    long revision, updated, watermark = Long.MAX_VALUE;

    String location(String id) {
      Set<String> legacy = inherited.get(id);
      if (assign.containsKey(id)) {
        String site = assign.get(id);
        if (groups.containsKey(site) && legacy != null && legacy.contains("car"))
          return "(conflicting legacy assignments)";
        return groups.getOrDefault(site, site);
      }
      if (legacy == null || legacy.isEmpty()) return "";
      Set<String> active = new HashSet<>();
      for (String site : legacy) active.add(groups.getOrDefault(site, site));
      return active.size() == 1 ? active.iterator().next() : "(conflicting legacy assignments)";
    }

    String originalLocation(String id) {
      if (assign.containsKey(id)) return assign.get(id);
      Set<String> saved = inherited.get(id);
      return saved == null || saved.isEmpty()
          ? ""
          : saved.size() == 1 ? saved.iterator().next() : "(conflicting legacy assignments)";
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
        out.groups.clear();
        out.inherited.clear();
        out.expected.clear();
        unpackLabels(snapshot.getJSONArray("locations"), out.labels);
        unpackSets(snapshot.getJSONArray("assignments"), out.inherited);
        unpackSets(snapshot.getJSONArray("expectations"), out.expected);
        for (JSONObject r : out.revisions) apply(out, r);
      }
    }
    if (until == Long.MAX_VALUE && CanonicalSites.receipt(db) != null) {
      out.canonical=true;
      out.labels.clear();
      for (String site : CanonicalSites.KEYS) out.labels.put(site,CanonicalSites.display(site));
      // Original operator-selected recording locations extend browsing even if an interrupted
      // run did not qualify for auto-contribution. An explicit removal or reassignment wins.
      try (Cursor c=db.rawQuery("SELECT name,row FROM receipt WHERE name LIKE 'inventory-collection-location/%' OR name LIKE 'inventory-legacy-survey/%'",null)){
        while(c.moveToNext()){
          JSONObject row=new JSONObject(c.getString(1));
          String site=CanonicalSites.historyLocation(row.optString("site"));
          if(site.isEmpty())continue;
          String name=c.getString(0), k;
          if(name.startsWith("inventory-collection-location/"))k="survey/"+name.substring(name.indexOf('/')+1);
          else if(!row.optString("session").isEmpty())k="survey/"+row.optString("session");
          else if(!row.optString("title").isEmpty())k="capture/"+row.optString("title");
          else continue;
          out.inherited.computeIfAbsent(k,v->new HashSet<>()).add(site);
        }
      }
      // Editable membership comes from the canonical reference. Archived rows must not undo a removal.
      out.expected.clear();
      try (Cursor c=db.rawQuery("SELECT r.site,x.protocol,x.addr FROM site_reference r JOIN site_expectation x ON x.ref=r.id WHERE r.origin='canonical'",null)) {
        while(c.moveToNext()) out.expected.computeIfAbsent(c.getString(0),k->new HashSet<>()).add(c.getString(1)+"|"+c.getString(2));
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
          String target = e.optString("after_group");
          if (target.isEmpty()) state.groups.remove(k);
          else {
            if (!target.equals("home") || k.equals("home") || k.equals("car") || !v.isEmpty())
              throw new JSONException("Invalid location consolidation");
            state.groups.put(k, target);
          }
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
        return s.originalLocation(k);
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

  static void checkSegment(State state,String key,String target) throws JSONException {
    if(!key.startsWith("segment/")||target.isEmpty())return;
    String[] parts=key.split("/",-1);
    if(parts.length!=4 || parts[1].isEmpty() || !CanonicalSites.KEYS.contains(target))
      throw new JSONException("Invalid segment assignment");
    try{
      long lo=Long.parseLong(parts[2]),hi=Long.parseLong(parts[3]);
      if(lo<=0||hi<=lo)throw new JSONException("Invalid time range");
      for(Map.Entry<String,String> e:state.assign.entrySet()){
        if(e.getKey().equals(key)||e.getValue().isEmpty()||!e.getKey().startsWith("segment/"+parts[1]+"/"))continue;
        String[] k=e.getKey().split("/");
        if(k.length==4&&lo<Long.parseLong(k[3])&&Long.parseLong(k[2])<hi)
          throw new JSONException("Time intervals overlap. Remove the prior segment first.");
      }
    }catch(NumberFormatException e){throw new JSONException("Invalid segment timestamp");}
  }

  static void change(JSONArray out, State state, String type, String k, String v)
      throws JSONException {
    String previous = before(state, type, k);
    if (!previous.equals(v))
      out.put(
          new JSONObject().put("kind", type).put("key", k).put("before", previous).put("after", v));
  }

  static JSONArray consolidateHome(State state, Collection<String> sources) throws JSONException {
    if (!state.labels.containsKey("home")) throw new JSONException("Create Home first.");
    JSONArray edits = new JSONArray();
    for (String site : new TreeSet<>(sources)) {
      if (site.equals("home") || site.equals("car"))
        throw new JSONException("Home and Car are protected destinations.");
      if ("home".equals(state.groups.get(site))) continue;
      if (!state.labels.containsKey(site))
        throw new JSONException("Location changed. Refresh and review again.");
      change(edits, state, "location", site, "");
      edits.getJSONObject(edits.length() - 1).put("before_group", "").put("after_group", "home");
    }
    return edits;
  }

  static void checkGroup(State state, JSONObject e) throws JSONException {
    if (!e.has("before_group") && !e.has("after_group")) return;
    String k = e.getString("key"), target = e.getString("after_group");
    if (!"location".equals(e.getString("kind"))
        || !e.getString("before_group").equals(state.groups.getOrDefault(k, ""))
        || k.equals("home")
        || k.equals("car")
        || !state.labels.containsKey("home")
        || !(target.isEmpty() && !e.getString("after").isEmpty()
            || target.equals("home") && e.getString("after").isEmpty()))
      throw new JSONException("Invalid or changed location grouping.");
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
        checkGroup(fresh, e);
        if("assignment".equals(e.optString("kind")))checkSegment(fresh,e.getString("key"),e.getString("after"));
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
      if (e.has("after_group"))
        a.getJSONObject(a.length() - 1)
            .put("before_group", e.getString("after_group"))
            .put("after_group", e.getString("before_group"));
    }
    return a;
  }

  static String display(State s, String site) {
    return s.labels.getOrDefault(site, site.isEmpty() ? "Unassigned" : site);
  }
}
