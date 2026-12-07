package com.digitaldropkick.pocket;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.*;
import org.json.*;

/**
 * Per-role evidence. Shared public format clues describe a cohort, with no cross-address ownership
 * score.
 */
final class IdentityReconciliation {
  static Set<String> codes(JSONObject meta, String array, String key) {
    Set<String> out = new TreeSet<>();
    JSONArray values = meta == null ? null : meta.optJSONArray(array);
    for (int i = 0; values != null && i < values.length(); i++) {
      JSONObject v = values.optJSONObject(i);
      if (v != null && !DeviceRecognition.text(v, key).isEmpty())
        out.add(DeviceRecognition.text(v, key));
    }
    return out;
  }

  static JSONObject profile(JSONObject row) throws JSONException {
    JSONObject p = new JSONObject(), meta = row.optJSONObject("metadata");
    String src = row.optString("src");
    String name = DeviceRecognition.text(row, "name");
    if (RfEvidence.WIFI.equals(src) || RfEvidence.NATIVE.equals(src)) {
      if (!name.isEmpty() && "named".equals(row.optString("ssid_state"))) p.put("ssid", name);
    } else if (RfEvidence.BLE.equals(src) || PhoneBluetooth.CLASSIC.equals(src)) {
      if (!name.isEmpty() && !"BLE advertisement".equals(name) && !"Unnamed".equalsIgnoreCase(name))
        p.put("advertised_name", name);
      if (meta != null && !meta.optBoolean("truncated") && !meta.optBoolean("malformed_ad")) {
        Set<String> companies = codes(meta, "companies", "id");
        if (!companies.isEmpty()) p.put("company_ids", new JSONArray(companies));
      }
    }
    if (p.length() > 0) p.put("observed_at", row.optLong("at")).put("source", src);
    return p;
  }

  static List<String> differences(JSONObject expected, JSONObject row) {
    List<String> out = new ArrayList<>();
    if (expected == null) return out;
    try {
      JSONObject actual = profile(row);
      for (String key : new String[] {"ssid", "advertised_name"})
        if (expected.has(key)
            && actual.has(key)
            && !expected.getString(key).equals(actual.getString(key)))
          out.add(
              (key.equals("ssid") ? "SSID" : "Advertised name")
                  + " changed · "
                  + expected.getString(key)
                  + " → "
                  + actual.getString(key));
      JSONArray a = expected.optJSONArray("company_ids"), b = actual.optJSONArray("company_ids");
      if (a != null && b != null && a.length() > 0 && b.length() > 0) {
        Set<String> prior = new HashSet<>();
        for (int i = 0; i < a.length(); i++) prior.add(a.getString(i));
        boolean shared = false;
        for (int i = 0; i < b.length(); i++) shared |= prior.contains(b.getString(i));
        if (!shared) out.add("Different advertised company IDs · " + a + " → " + b);
      }
    } catch (JSONException ignored) {
      /* Unreported fields provide no comparison. */
    }
    return out;
  }

  static double priority(JSONObject r) {
    // Bounded triage within the same radio. Repetition and RSSI never change identity confidence.
    int samples = r.optInt("window_samples");
    long span = r.optLong("at") - r.optLong("first", r.optLong("at"));
    double value = 0;
    if (samples >= 3 && span >= 2000 && r.has("average")) {
      value += Math.max(0, Math.min(4, (r.optDouble("average", -100) + 100) / 12));
      value += Math.min(3, span / 10000.) + Math.min(2, Math.log1p(samples) / 2.);
      if (r.has("min") && r.has("max") && r.optDouble("max") - r.optDouble("min") <= 8) value += 1;
    }
    if (IdentityReview.RETURNING.equals(r.optString("review_status"))) value += 2;
    if (r.optBoolean("site_expected")) value += 1;
    return value;
  }

  static String triageClue(JSONObject r) {
    List<String> items = new ArrayList<>();
    int n = r.optInt("window_samples");
    long span = Math.max(0, r.optLong("at") - r.optLong("first", r.optLong("at")));
    if (n > 0) items.add(n + " current-window " + (n == 1 ? "sample" : "samples"));
    if (n >= 3 && span >= 2000 && r.has("average"))
      items.add("mean " + Math.round(r.optDouble("average")) + " dBm over " + span / 1000 + " s");
    if (IdentityReview.RETURNING.equals(r.optString("review_status")))
      items.add("seen in saved history");
    return String.join(" · ", items);
  }

  static final class History {
    long total, first, last, sessions, cadenceMs;
    int cadencePairs;
    final Set<String> comparisons = new LinkedHashSet<>();
    final Set<String> names = new TreeSet<>();
    double min = Double.NaN, max = Double.NaN;
    boolean capped;
  }

  static History history(SQLiteDatabase db, JSONObject r, JSONObject expected)
      throws JSONException {
    String source = r.optString("src"),
        addr = AssetRegistry.address(AssetRegistry.protocol(source), r.getString("addr"));
    String[] args = {source, addr};
    History h = new History();
    String where =
        " FROM observation WHERE src=? AND radio_addr=? AND category IN"
            + " ('advertisement','platform_update','classic_response','beacon','fresh')";
    try (Cursor c =
        db.rawQuery(
            "SELECT count(*),min(t),max(t),count(DISTINCT nullif(sid,'')),min(signal),max(signal)"
                + where,
            args)) {
      if (c.moveToFirst()) {
        h.total = c.getLong(0);
        h.first = c.getLong(1);
        h.last = c.getLong(2);
        h.sessions = c.getLong(3);
        if (!c.isNull(4)) {
          h.min = c.getDouble(4);
          h.max = c.getDouble(5);
        }
      }
    }
    try (Cursor c =
        db.rawQuery("SELECT row" + where + " ORDER BY t DESC,rowid DESC LIMIT 129", args)) {
      List<Double> gaps = new ArrayList<>();
      long previous = 0;
      String priorSession = "", priorReceiver = "";
      int n = 0;
      while (c.moveToNext()) {
        if (++n > 128) {
          h.capped = true;
          break;
        }
        JSONObject e = new JSONObject(c.getString(0));
        String session = e.optString("session"), receiver = SignalHistory.receiver(e);
        long at = e.optLong("at");
        if (!session.isEmpty()
            && session.equals(priorSession)
            && receiver.equals(priorReceiver)
            && previous > at) gaps.add((double) (previous - at));
        previous = at;
        priorSession = session;
        priorReceiver = receiver;
        JSONObject desc = profile(e);
        if (desc.has("ssid")) h.names.add(desc.getString("ssid"));
        if (desc.has("advertised_name")) h.names.add(desc.getString("advertised_name"));
        h.comparisons.addAll(differences(expected, e));
      }
      h.cadencePairs = gaps.size();
      if (!gaps.isEmpty()) h.cadenceMs = Math.round(FinderSignal.quantile(gaps, .5));
    }
    return h;
  }

  static JSONObject remembered(JSONObject evidence) {
    if (evidence == null) return null;
    JSONArray reviews = evidence.optJSONArray("reviews");
    for (int i = reviews == null ? -1 : reviews.length() - 1; i >= 0; i--) {
      JSONObject review = reviews.optJSONObject(i),
          check = review == null ? null : review.optJSONObject("exact_record");
      if (check != null && check.optJSONObject("advertised_profile") != null)
        return check.optJSONObject("advertised_profile");
    }
    JSONObject record = evidence.optJSONObject("exact_record");
    return record == null ? null : record.optJSONObject("advertised_profile");
  }

  static String publicGroup(JSONObject row) {
    JSONObject m = row.optJSONObject("metadata");
    Set<String> ids = codes(m, "companies", "id");
    if (ids.isEmpty() || !RfEvidence.BLE.equals(row.optString("src"))) return "";
    return "Company ID "
        + String.join(", ", ids)
        + " · AD types "
        + String.join("/", codes(m, "ad_fields", "type"));
  }

  private IdentityReconciliation() {}
}
