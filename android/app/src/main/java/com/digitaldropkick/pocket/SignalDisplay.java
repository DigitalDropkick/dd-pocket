package com.digitaldropkick.pocket;

import java.util.*;
import org.json.*;

/** Same interpretation for live and replay, using only evidence at or before the playhead. */
final class SignalDisplay {
  enum Group {
    PERSONAL("Mine", 0xff76eba1),
    FAMILIAR("Familiar", 0xff72b9ff),
    NEW("New", 0xffffdf68),
    PERSISTENT("Persistent unknown", 0xffffa36a),
    TRANSIENT("Brief signal pattern", 0xffc5a3ff),
    EARLIER("Earlier", 0xffa5b0ba),
    UNKNOWN("Unclassified", 0xffe6edf3);
    final String label;
    final int color;

    Group(String s, int c) {
      label = s;
      color = c;
    }
  }

  static final String[] FILTERS = {
    "All identities",
    "Hide my devices",
    "Unknown only",
    "New arrivals",
    "Changing signals",
    "Persistent devices",
    "Changes from baseline"
  };
  static final String[] RADIOS = {"All radios", "Wi-Fi", "BLE", "Classic", "LoRa"};
  static final long[] WINDOWS = {30_000, 60_000, 300_000, 900_000};
  static final int[] TRAILS = {15, 30, 60};

  static class Entry {
    final SignalHistory.Reading reading;
    final Group group;
    final boolean personal, familiar, known, delta;
    private String frameLabel;

    Entry(SignalHistory.Reading r, SignalSite site) {
      reading = r;
      JSONObject row = r.lane.row;
      String rank = row.optString("registry_confidence");
      boolean verified =
          !contested(row) && "verified".equals(rank) && !row.optString("asset_id").isEmpty();
      personal =
          verified
              && ("My device".equals(row.optString("relationship"))
                  || site != null && site.owned.contains(r.lane.id));
      familiar =
          !contested(row)
              && (row.has("relationship")
                  || "familiar".equals(row.optString("registry_confidence"))
                  || site != null && site.familiar.contains(r.lane.id));
      known = verified || familiar;
      delta = site != null && site.note.isEmpty() && site.comparable(r.lane) && !site.prior(r.lane);
      if (!r.fresh) group = Group.EARLIER;
      else if (personal) group = Group.PERSONAL;
      else if (familiar) group = Group.FAMILIAR;
      else if (verified) group = Group.UNKNOWN;
      else if (r.pass) group = Group.TRANSIENT;
      else if (r.persistent) group = Group.PERSISTENT;
      else if (IdentityReview.isNew(row) || r.arrived) group = Group.NEW;
      else group = Group.UNKNOWN;
    }

    private static boolean contested(JSONObject row) {
      return RadioLabel.contested(row);
    }

    String label() {
      // Sorting can compare a row many times. Decode once per frame, never per address.
      if (frameLabel == null) frameLabel = measuredLabel();
      return frameLabel;
    }

    private String measuredLabel() {
      JSONObject e = reading.lane.row;
      if (!contested(e)) {
        String asset = DeviceRecognition.assetLabel(e);
        if (!asset.isEmpty()) return asset;
        if (!e.optString("label").isEmpty()) return e.optString("label");
      }
      if (RadioLabel.applies(e)) return RadioLabel.title(e);
      for (String f : new String[] {"name", "ssid"})
        if (!e.optString(f).trim().isEmpty()) return e.optString(f);
      return e.optString("addr");
    }

    String caption() {
      JSONObject row = reading.lane.row;
      String rank = row.optString("registry_confidence");
      String prefix = reading.fresh ? "" : "Earlier · ";
      if (WifiRoles.wifi(row) && !WifiRoles.accessPoint(row)) return prefix + WifiRoles.kind(row);
      if (rank.equals("disputed")) return prefix + "Disputed match";
      if (contested(row)) return prefix + "Changed evidence";
      if (rank.equals("probable")) return prefix + "Probable match";
      return group == Group.UNKNOWN && known ? "Registered" : group.label;
    }

    boolean filter(String f) {
      switch (f) {
        case "Hide my devices":
          return !personal;
        case "Unknown only":
          return !known;
        case "New arrivals":
          return reading.fresh && reading.arrived;
        case "Changing signals":
          return reading.fresh && reading.changing;
        case "Persistent devices":
          return reading.persistent;
        case "Changes from baseline":
          return reading.fresh && delta;
        default:
          return true;
      }
    }
  }

  final List<Entry> lanes = new ArrayList<>();
  final Set<String> current = new HashSet<>(),
      recognized = new HashSet<>(),
      arrivals = new HashSet<>(),
      changing = new HashSet<>(),
      earlier = new HashSet<>(),
      changes = new HashSet<>();

  static boolean radio(String src, String rf) {
    return "All radios".equals(rf)
        || ("Wi-Fi".equals(rf) && (RfEvidence.WIFI.equals(src) || RfEvidence.NATIVE.equals(src)))
        || "BLE".equals(rf) && RfEvidence.BLE.equals(src)
        || "Classic".equals(rf) && PhoneBluetooth.CLASSIC.equals(src)
        || "LoRa".equals(rf) && RfEvidence.LORA.equals(src);
  }

  SignalDisplay(
      SignalHistory.Frame frame,
      SignalSite site,
      long window,
      String radio,
      String filter,
      String enabled,
      int floor,
      long age,
      String rank) {
    for (SignalHistory.Lane lane : frame.lanes) {
      if (!radio(lane.src, radio)
          || !("All".equals(enabled)
              || enabled.equals(lane.src)
              || enabled.contains("|" + lane.src + "|"))) continue;
      if (lane.last() <= frame.at - window) continue;
      SignalHistory.Reading r = new SignalHistory.Reading(lane, frame.at, window);
      Entry e = new Entry(r, site);
      if (r.fresh) {
        current.add(lane.id);
        if (e.known) recognized.add(lane.id);
        if (r.arrived) arrivals.add(lane.id);
        if (r.changing) changing.add(lane.id);
        if (e.delta) changes.add(lane.id);
      } else earlier.add(lane.id);
      String conf = lane.row.optString("registry_confidence", "unclassified");
      if ("verified".equals(conf) && lane.row.has("enrollment_change")) conf = "review";
      boolean matches =
          "All".equals(rank)
              || rank.equals(conf)
              || "known".equals(rank) && ("verified".equals(conf) || "probable".equals(conf))
              || IdentityReview.HIDE_VERIFIED.equals(rank) && !"verified".equals(conf)
              || IdentityReview.FILTER.equals(rank) && IdentityReview.isNew(lane.row);
      if (e.filter(filter)
          && matches
          && lane.row.optDouble("rssi") >= floor
          && (!r.fresh || frame.at - lane.last() <= age)) lanes.add(e);
    }
    earlier.removeAll(current);
    lanes.sort(
        Comparator.comparing((Entry e) -> e.label().toLowerCase(Locale.ROOT))
            .thenComparing(e -> e.reading.lane.key));
  }

  static double radiusAngle(String id) {
    return (Integer.toUnsignedLong(id.hashCode() * 0x9e3779b9) % 36000) * Math.PI / 18000;
  }
}
