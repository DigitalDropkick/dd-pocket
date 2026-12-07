package com.digitaldropkick.pocket;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.*;
import org.json.*;

/**
 * Prior dated evidence for one exact protocol and address. Wi-Fi client interfaces have a separate
 * role.
 */
final class IdentityReview {
  static final String NEW = "New to saved history";
  static final String RETURNING = "Previously observed";
  static final String EXPECTED = "Expected at selected site";
  static final String HIDE_VERIFIED = "Hide verified equipment";
  static final String FILTER = "New to review";

  private final LinkedHashMap<String, Long> sightings = new LinkedHashMap<>(128, .75f, true);
  private final Map<String, Boolean> priorEvidence = new HashMap<>();
  private long visit, checked;

  void project(EnvironmentState state, SQLiteDatabase disk, long opened) throws JSONException {
    if (visit != opened) {
      sightings.clear();
      priorEvidence.clear();
      visit = opened;
    }
    if (state.generated - checked >= 10000) {
      priorEvidence.clear(); // Older reports can be imported while Live is open.
      checked = state.generated;
    }
    for (String id : state.observed) {
      JSONObject row = state.current.get(id);
      String protocol = AssetRegistry.protocol(row.optString("src"));
      String addr = row.optString("addr").toUpperCase(Locale.ROOT);
      if (addr.isEmpty() || protocol.isEmpty()) continue;
      Long previous = sightings.get(id);
      long start = previous == null ? Long.MAX_VALUE : previous;
      for (JSONObject e : state.sourcesByIdentity.get(id))
        start = Math.min(start, e.optLong("first", state.generated));
      if (previous == null || start < previous) priorEvidence.remove(id);
      sightings.put(id, start);
      if (sightings.size() > 8192) {
        String oldest = sightings.keySet().iterator().next();
        sightings.remove(oldest);
        priorEvidence.remove(oldest);
      }
      long before = Math.min(opened, start);
      boolean earlier = priorEvidence.computeIfAbsent(id, k -> prior(disk, protocol, addr, before));
      String status =
          status(row.optString("registry_confidence"), row.optBoolean("site_expected"), earlier);
      for (JSONObject e : state.sourcesByIdentity.get(id)) e.put("review_status", status);
      if (isNew(row)) state.reviewNew.add(row);
    }
  }

  static boolean prior(SQLiteDatabase db, String protocol, String address, long before) {
    String first, second;
    switch (protocol) {
      case "wifi":
        first = RfEvidence.WIFI;
        second = RfEvidence.NATIVE;
        break;
      case "ble":
        first = second = RfEvidence.BLE;
        break;
      case "classic":
        first = second = PhoneBluetooth.CLASSIC;
        break;
      case "lora":
        first = second = RfEvidence.LORA;
        break;
      default:
        return false;
    }
    String selection = " FROM observation WHERE src IN (?,?) AND radio_addr=? AND t>0 AND t<?";
    String[] args = {first, second, address, Long.toString(before)};
    String measured = "category IN " + ObservationWindow.MEASURED;
    // The dated BLE archive contains measured aggregates. A mesh import can also be local or MQTT.
    if ("ble".equals(protocol)) measured += " OR category='historical_import'";
    try (Cursor c = db.rawQuery("SELECT 1" + selection + " AND (" + measured + ") LIMIT 1", args)) {
      if (c.moveToFirst()) return true;
    }
    if ("lora".equals(protocol)) {
      try (Cursor c = db.rawQuery("SELECT row" + selection
          + " AND category='historical_import' ORDER BY t DESC", args)) {
        while (c.moveToNext()) {
          try {
            if ("fresh".equals(new JSONObject(c.getString(0)).optString("recorded_class"))) return true;
          } catch (JSONException ignored) {
            // An unclassified archive entry cannot establish a prior receiving-link measurement.
          }
        }
      }
    }
    return false;
  }

  static String status(String rank, boolean expected, boolean prior) {
    switch (rank) {
      case "verified":
        return "Verified equipment";
      case "disputed":
        return "Disputed assignment · review evidence";
      case "probable":
        return "Probable equipment match";
      case "familiar":
        return "Marked familiar";
      default:
        return expected ? EXPECTED : prior ? RETURNING : NEW;
    }
  }

  static boolean isNew(JSONObject row) {
    return NEW.equals(row.optString("review_status"));
  }
}
