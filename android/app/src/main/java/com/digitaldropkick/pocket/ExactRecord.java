package com.digitaldropkick.pocket;

import android.database.sqlite.SQLiteDatabase;
import java.util.*;
import org.json.*;

/** Owner comparison with an independent record for one explicitly selected radio role. */
final class ExactRecord {
  static String[] sources(String protocol) {
    switch (protocol) {
      case "wifi":
        return new String[] {
          "Access point's per-radio BSSID", "Connected BSSID on my associated client"
        };
      case "ble":
        return new String[] {"Equipment's BLE address", "Existing pairing for this BLE interface"};
      case "classic":
        return new String[] {
          "Equipment's Bluetooth Classic address", "Existing pairing for this Classic interface"
        };
      case "lora":
        return new String[] {"Node ID on my radio", "Node ID in my radio configuration"};
      default:
        return new String[0];
    }
  }

  static String normalize(String p, String value) throws JSONException {
    String text = value.trim().toUpperCase(Locale.ROOT);
    if (!p.equals("lora")) {
      if (text.matches("([0-9A-F]{2}-){5}[0-9A-F]{2}")) text = text.replace('-', ':');
      else if (text.matches("[0-9A-F]{12}")) text = text.replaceAll("(..)(?!$)", "$1:");
    }
    return AssetRegistry.address(p, text);
  }

  static boolean matches(String protocol, String observed, String entered) {
    try {
      return sources(protocol).length > 0
          && normalize(protocol, observed).equals(normalize(protocol, entered));
    } catch (JSONException invalid) {
      return false;
    }
  }

  static void confirm(
      SQLiteDatabase db,
      String protocol,
      String observed,
      String entered,
      String source,
      JSONObject asset,
      String name,
      JSONObject previous,
      boolean mine,
      JSONObject measurement,
      long now)
      throws JSONException {
    if (!matches(protocol, observed, entered) || !Arrays.asList(sources(protocol)).contains(source))
      throw new JSONException("The record must match this radio role and exact address.");
    String address = normalize(protocol, observed);
    String id = asset == null ? UUID.randomUUID().toString() : asset.getString("id");
    String label = AssetRegistry.text(asset == null ? name : asset.getString("name"), 80, true);
    String note = "Operator matched the full " + protocol + " identity against " + source + ".";
    db.beginTransaction();
    try {
      JSONObject current = LiveRegistry.claim(db, protocol, address);
      if (current != null
          && InventoryBatch.read(
                  db,
                  InventoryBatch.DISPUTE + protocol + "/" + address + "/" + current.getString("id"))
              != null)
        throw new JSONException("Review the conflicting assignment in Asset coverage first.");
      if ((current == null) != (previous == null)
          || current != null
              && (!id.equals(current.getString("id"))
                  || !current.getString("evidence").equals(previous.getString("evidence"))
                  || !current.getString("confidence").equals(previous.getString("confidence"))))
        throw new JSONException("The registry changed. Open the signal again.");
      JSONObject check =
          new JSONObject()
              .put("source", source)
              .put("protocol", protocol)
              .put("address", address)
              .put("checked_at", now);
      JSONObject observedProfile = IdentityReconciliation.profile(measurement);
      if (observedProfile.length() > 0) check.put("advertised_profile", observedProfile);
      if (current == null) {
        JSONObject evidence =
            new JSONObject()
                .put("confirmed_at", now)
                .put("note", note)
                .put("address_scope", AssetRegistry.scope(protocol, address))
                .put("exact_record", check);
        AssetRegistry.merge(
            db, AssetRegistry.entry(id, label, protocol, address, "verified", "", evidence));
      } else {
        JSONObject evidence = new JSONObject(current.getString("evidence"));
        JSONArray reviews = evidence.optJSONArray("reviews");
        if (reviews == null) {
          reviews = new JSONArray();
          evidence.put("reviews", reviews);
        }
        reviews.put(
            new JSONObject()
                .put("previous", current.getString("confidence"))
                .put("confidence", "verified")
                .put("note", note)
                .put("time", now)
                .put("exact_record", check));
        AssetRegistry.validate(
            AssetRegistry.entry(
                id, label, protocol, address, "verified", current.getString("hostname"), evidence));
        db.execSQL(
            "UPDATE asset_identity SET confidence='verified',evidence=? WHERE protocol=? AND addr=?"
                + " AND asset_id=?",
            new Object[] {evidence.toString(), protocol, address, id});
      }
      if (mine) {
        JSONObject mark = LiveRegistry.classification(db, protocol, address);
        LiveRegistry.classify(
            db, protocol, address, "My device", mark == null ? "" : mark.optString("label"));
      }
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }
}
