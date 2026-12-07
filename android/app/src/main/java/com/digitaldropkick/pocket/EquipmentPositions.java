package com.digitaldropkick.pocket;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.*;
import org.json.*;

/** Private corroborated equipment positions. RSSI is never an input to movement classification. */
final class EquipmentPositions {
  static final String PREFIX = "inventory-equipment-position/v1/";
  static final int FIX_LIMIT = 300;
  static final long MAX_CARRY = 60 * 60000L;

  static String prefix(String asset) {
    return PREFIX + android.net.Uri.encode(asset) + "/";
  }

  static List<JSONObject> history(SQLiteDatabase db, String asset) throws JSONException {
    List<JSONObject> rows = new ArrayList<>();
    String prefix = prefix(asset);
    try (Cursor c =
        db.rawQuery(
            "SELECT row FROM receipt WHERE name>=? AND name<? ORDER BY name",
            new String[] {prefix, prefix + "~"})) {
      while (c.moveToNext()) rows.add(new JSONObject(c.getString(0)));
    }
    return rows;
  }

  static void save(SQLiteDatabase db, String asset, JSONObject entry) throws JSONException {
    db.beginTransaction();
    try {
      if (android.database.DatabaseUtils.longForQuery(
              db, "SELECT count(*) FROM asset WHERE id=?", new String[] {asset})
          != 1) throw new JSONException("Choose existing equipment from your registry.");
      long time = System.currentTimeMillis();
      String kind = entry.getString("kind");
      if ("carry".equals(kind) || "end".equals(kind) || "withdraw".equals(kind)) {
        List<JSONObject> existing = activeEntries(history(db, asset));
        Set<String> closed = new HashSet<>();
        for (JSONObject item : existing)
          if ("end".equals(item.optString("kind"))) closed.add(item.optString("target"));
        boolean found = false;
        for (JSONObject item : existing) {
          String id = item.optString("id");
          if ("carry".equals(kind)
              && "carry".equals(item.optString("kind"))
              && !closed.contains(id)
              && item.optLong("at") + MAX_CARRY > time
              && entry.optString("session").equals(item.optString("session")))
            throw new JSONException("A carried route is already active.");
          if (entry.optString("target").equals(id)
              && (("withdraw".equals(kind) && "rest".equals(item.optString("kind")))
                  || ("end".equals(kind)
                      && "carry".equals(item.optString("kind"))
                      && !closed.contains(id)))) found = true;
        }
        if (!"carry".equals(kind) && !found)
          throw new JSONException("This history has changed. Review the latest entries.");
      }
      entry
          .put("evidence_source", "operator confirmation")
          .put("asset", asset)
          .put("at", time)
          .put("schema", "dd-pocket-equipment-position-v1");
      String id = UUID.randomUUID().toString();
      ContentValues values = new ContentValues();
      values.put("name", prefix(asset) + String.format(Locale.ROOT, "%016d", time) + "/" + id);
      values.put("row", entry.put("id", id).toString());
      db.insertOrThrow("receipt", null, values);
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  static List<JSONObject> activeEntries(List<JSONObject> events) {
    Set<String> withdrawn = new HashSet<>();
    for (JSONObject e : events)
      if ("withdraw".equals(e.optString("kind"))) withdrawn.add(e.optString("target"));
    List<JSONObject> out = new ArrayList<>();
    for (JSONObject e : events)
      if (!withdrawn.contains(e.optString("id")) && !"withdraw".equals(e.optString("kind")))
        out.add(e);
    return out;
  }

  static boolean validPoint(JSONObject f, long stamp) {
    return RfEvidence.validFix(f)
        && RfEvidence.ms(f, "time") == stamp
        && "gps".equals(f.optString("provider"))
        && f.has("mock")
        && !f.optBoolean("mock", true);
  }

  static double metres(JSONObject a, JSONObject b) {
    double y1 = Math.toRadians(a.optDouble("lat")), y2 = Math.toRadians(b.optDouble("lat"));
    double lat = Math.sin((y2 - y1) / 2),
        lon = Math.sin(Math.toRadians(b.optDouble("lon") - a.optDouble("lon")) / 2);
    return 12742000
        * Math.asin(Math.sqrt(Math.min(1, lat * lat + Math.cos(y1) * Math.cos(y2) * lon * lon)));
  }

  static String shift(JSONObject previous, JSONObject latest) {
    double separation = metres(previous, latest),
        uncertainty = previous.optDouble("accuracy_m") + latest.optDouble("accuracy_m");
    return separation > uncertainty
        ? String.format(
            Locale.getDefault(),
            "%.0f m between receiver fixes · reported accuracy circles are separate",
            separation)
        : "The two receiver accuracy circles overlap";
  }

  static List<JSONObject> route(SQLiteDatabase db, long start, long end, String session)
      throws JSONException {
    List<JSONObject> points = new ArrayList<>();
    try (Cursor c =
        db.rawQuery(
            "SELECT t,row FROM session_event WHERE sid=? AND kind='fix' AND t>=? AND t<=? ORDER BY"
                + " seq DESC LIMIT ?",
            new String[] {
              session, Long.toString(start), Long.toString(end), Integer.toString(FIX_LIMIT)
            })) {
      while (c.moveToNext()) {
        long stamp = c.getLong(0);
        JSONObject f = new JSONObject(c.getString(1));
        if (validPoint(f, stamp)) {
          f.remove("route_segment");
          points.add(f.put("session", session));
        }
      }
    }
    points.sort((a, b) -> Long.compare(RfEvidence.ms(b, "time"), RfEvidence.ms(a, "time")));
    return points;
  }

  static String currentGps(SQLiteDatabase db) throws JSONException {
    try (Cursor c =
        db.rawQuery(
            "SELECT id,body FROM receiver_run WHERE ended IS NULL ORDER BY started DESC", null)) {
      while (c.moveToNext())
        if (new JSONObject(c.getString(1)).optInt("gps") == 1) return c.getString(0);
    }
    return "";
  }

  static List<String> signals(EnvironmentState state, String asset, long now) {
    List<String> result = new ArrayList<>();
    if (state == null) return result;
    for (List<JSONObject> alternatives : state.sourcesByIdentity.values())
      for (JSONObject e : alternatives) {
        String src = e.optString("src");
        long at = e.optLong("at");
        if (!asset.equals(e.optString("asset_id"))
            || !"verified".equals(e.optString("registry_confidence"))
            || !RfEvidence.localRf(e)
            || !RfEvidence.recent(at, now, RfEvidence.freshFor(src))) continue;
        String signal =
            e.has("rssi") && !e.isNull("rssi")
                ? String.format(Locale.getDefault(), "%.0f dBm", e.optDouble("rssi"))
                : "RSSI unavailable";
        result.add(src + " · " + signal + " · " + Math.max(0, (now - at) / 1000) + " s ago");
      }
    Collections.sort(result);
    return result;
  }

  private EquipmentPositions() {}
}
