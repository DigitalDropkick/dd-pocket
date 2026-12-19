package com.digitaldropkick.pocket;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.json.*;

/**
 * A stable installation-local keyed alias groups exact identities across owner-selected exports.
 */
final class PeriodIdentities {
  private final Mac hmac;
  private final SQLiteDatabase db;
  private final ExportPeriod window;
  private final Map<String, JSONObject> summaries = new LinkedHashMap<>();
  private final long ref;
  private final int opts;
  private final Map<String, Integer> categories = new TreeMap<>();

  PeriodIdentities(Context context, SQLiteDatabase db, ExportPeriod window, int opts)
      throws Exception {
    this.db = db;
    this.window = window;
    this.opts = opts;
    ref = context.getSharedPreferences("live-awareness", 0).getLong("reference", 0);
    hmac = Mac.getInstance("HmacSHA256");
    hmac.init(new SecretKeySpec(key(context), "HmacSHA256"));
  }

  private static synchronized byte[] key(Context c) throws java.io.IOException {
    android.content.SharedPreferences prefs = c.getSharedPreferences("analysis-aliases", 0);
    String value = prefs.getString("key", "");
    if (value.isEmpty()) {
      byte[] seed = new byte[32];
      new java.security.SecureRandom().nextBytes(seed);
      value = android.util.Base64.encodeToString(seed, android.util.Base64.NO_WRAP);
      if (!prefs.edit().putString("key", value).commit())
        throw new java.io.IOException("Alias storage unavailable");
    }
    return android.util.Base64.decode(value, android.util.Base64.NO_WRAP);
  }

  private String alias(String kind, String value) {
    return SurveyExports.hex(hmac.doFinal((kind + "|" + value).getBytes(StandardCharsets.UTF_8)));
  }

  String observe(String src, String addr, long at, JSONObject raw) throws Exception {
    String proto = AssetRegistry.protocol(src);
    if (proto.isEmpty()) return "";
    try {
      addr = AssetRegistry.address(proto, addr);
    } catch (JSONException invalid) {
      return "";
    }
    String key = proto + "|" + addr;
    JSONObject out = summaries.get(key);
    if (out == null) {
      JSONObject claim = reviewed(proto, addr);
      JSONObject mark = LiveRegistry.classification(db, proto, addr);
      boolean expected;
      try (Cursor c =
          db.rawQuery(
              "SELECT 1 FROM site_expectation WHERE ref=? AND protocol=? AND addr=?",
              new String[] {Long.toString(ref), proto, addr})) {
        expected = c.moveToFirst();
      }
      boolean prior = IdentityReview.prior(db, proto, addr, window.start);
      String rank =
          claim != null
              ? claim.getString("confidence")
              : mark != null ? "familiar" : "unclassified";
      out =
          new JSONObject()
              .put("identity_ref", alias("identity", key))
              .put("protocol", proto)
              .put("registry_confidence", rank)
              .put("seen_before_window", prior)
              .put("selected_site_expected", expected)
              .put("first_ms", at)
              .put("last_ms", at)
              .put("journal_rows", 0)
              .put("measured_rows", 0)
              .put("company_ids", new JSONArray())
              .put("assigned_services", new JSONArray());
      if (claim != null) {
        out.put("asset_ref", alias("asset", claim.getString("id")));
        if ((opts & AnalysisExport.NAMES) != 0) out.put("asset_name", claim.getString("name"));
      }
      if ((opts & AnalysisExport.NAMES) != 0 && mark != null)
        out.put("familiar_label", mark.optString("label"));
      if ((opts & AnalysisExport.ADDRESS) != 0) out.put("address", addr);
      summaries.put(key, out);
    }
    out.put("first_ms", Math.min(out.getLong("first_ms"), at));
    out.put("last_ms", Math.max(out.getLong("last_ms"), at));
    out.put("journal_rows", out.getLong("journal_rows") + 1);
    if (RfEvidence.localRf(raw) && !"dwell".equals(raw.optString("class")))
      out.put("measured_rows", out.getLong("measured_rows") + 1);
    JSONObject meta = raw.optJSONObject("metadata");
    if (meta != null) {
      JSONArray ids = meta.optJSONArray("companies"), services = meta.optJSONArray("services");
      for (int i = 0; ids != null && i < ids.length(); i++) {
        JSONObject company = ids.optJSONObject(i);
        int id = company == null ? -1 : company.optInt("id", -1);
        if (id >= 0 && id <= 65535) add(out.getJSONArray("company_ids"), id);
      }
      for (int i = 0; services != null && i < services.length(); i++) {
        JSONObject item = services.optJSONObject(i);
        String uuid = item == null ? "" : item.optString("uuid").toLowerCase(Locale.ROOT);
        if (AssignedNumbers.SERVICES.containsKey(uuid))
          add(out.getJSONArray("assigned_services"), uuid);
      }
    }
    return out.getString("identity_ref");
  }

  private JSONObject reviewed(String proto, String addr) throws JSONException {
    JSONObject claim = LiveRegistry.claim(db,proto,addr);
    if (claim != null && InventoryBatch.read(db, InventoryBatch.DISPUTE + proto + "/" + addr
            + "/" + claim.optString("id")) != null) return null;
    return claim;
  }

  JSONObject archived(JSONObject item) throws Exception {
    String address = AssetRegistry.address("ble", item.getString("address"));
    String ref = alias("identity", "ble|" + address);
    JSONObject claim = reviewed("ble", address),
        mark = LiveRegistry.classification(db, "ble", address);
    JSONObject o =
        new JSONObject()
            .put("identity_ref", ref)
            .put(
                "registry_confidence",
                claim != null
                    ? claim.getString("confidence")
                    : mark != null ? "familiar" : "unclassified");
    for (String k :
        new String[] {
          "samples",
          "rssi_min",
          "rssi_avg",
          "rssi_max",
          "incomplete_data_samples",
          "connectable_samples",
          "local_bond_state"
        }) if (item.opt(k) instanceof Number) o.put(k, item.get(k));
    for (String k : new String[] {"first_seen_utc", "last_seen_utc"})
      if (ExportPeriod.stamp(item.optString(k), java.time.ZoneOffset.UTC) > 0)
        o.put(k, item.get(k));
    if (claim != null) {
      o.put("asset_ref", alias("asset", claim.getString("id")));
      if ((opts & AnalysisExport.NAMES) != 0) o.put("asset_name", claim.getString("name"));
    }
    if ((opts & AnalysisExport.ADDRESS) != 0) o.put("address", address);
    if ((opts & AnalysisExport.NAMES) != 0) o.put("advertised_name", item.optString("name"));
    JSONArray codes = item.optJSONArray("manufacturer_ids"), allowed = new JSONArray();
    for (int i = 0; codes != null && i < codes.length(); i++) {
      int n = codes.optInt(i, -1);
      if (n >= 0 && n <= 65535) add(allowed, n);
    }
    o.put("company_ids", allowed);
    JSONArray services = new JSONArray();
    for (String field : new String[] {"service_uuids", "service_data_uuids"}) {
      JSONArray source = item.optJSONArray(field);
      for (int i = 0; source != null && i < source.length(); i++) {
        String uuid = source.optString(i).toLowerCase(Locale.ROOT);
        if (AssignedNumbers.SERVICES.containsKey(uuid)) add(services, uuid);
      }
    }
    return o.put("assigned_services", services);
  }

  private static void add(JSONArray values, Object value) {
    for (int i = 0; i < values.length(); i++) if (value.equals(values.opt(i))) return;
    values.put(value);
  }

  Collection<JSONObject> rows() throws JSONException {
    for (JSONObject o : summaries.values()) {
      String status =
          IdentityReview.status(
              o.getString("registry_confidence"),
              o.getBoolean("selected_site_expected"),
              o.getBoolean("seen_before_window"));
      if (status.equals(IdentityReview.NEW) && o.getLong("measured_rows") == 0)
        status = "Historical or cached only";
      o.put("review_status", status);
      categories.merge(status, 1, Integer::sum);
    }
    return summaries.values();
  }

  JSONObject counts() {
    return new JSONObject(categories);
  }

  JSONObject publicClues() throws JSONException {
    JSONObject companies = new JSONObject(), services = new JSONObject();
    for (JSONObject o : summaries.values()) {
      JSONArray codes = o.getJSONArray("company_ids"), ids = o.getJSONArray("assigned_services");
      for (int i = 0; i < codes.length(); i++) {
        int code = codes.getInt(i);
        if (AssignedNumbers.COMPANIES.containsKey(code))
          companies.put(Integer.toString(code), AssignedNumbers.COMPANIES.get(code));
      }
      for (int i = 0; i < ids.length(); i++) {
        String id = ids.getString(i);
        services.put(id, AssignedNumbers.SERVICES.get(id));
      }
    }
    return new JSONObject()
        .put("company_ids", companies)
        .put("assigned_services", services)
        .put("reference_revision", AssignedNumbers.REVISION)
        .put(
            "interpretation",
            "Advertised clues apply to an exact observation. A company ID alone does not establish"
                + " a physical device or owner.");
  }
}
