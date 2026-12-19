package com.digitaldropkick.pocket;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

final class SignalReading {
    final List<JSONObject> history = new ArrayList<>();
    final Set<String> companies = new LinkedHashSet<>(), services = new LinkedHashSet<>();
    JSONObject latest;
    double smooth = Double.NaN, change = Double.NaN;
    double minimum = Double.POSITIVE_INFINITY, maximum = Double.NEGATIVE_INFINITY, sum;

    static SignalReading from(List<JSONObject> descending, long now) {
        SignalReading reading = new SignalReading();
        List<Double> recent = new ArrayList<>();
        for (JSONObject e : descending) {
            long time = e.optLong("at");
            if (!RfEvidence.localRf(e)
                    || !RfEvidence.recent(time, now, RfEvidence.WINDOW)
                    || !RfEvidence.signal(e.optString("src"), e.optDouble("rssi"))) continue;
            if (reading.latest == null) reading.latest = e;
            reading.history.add(e);
            double dbm = e.optDouble("rssi");
            reading.minimum = Math.min(reading.minimum, dbm);
            reading.maximum = Math.max(reading.maximum, dbm);
            reading.sum += dbm;
            if (recent.size() < 10
                    && RfEvidence.recent(time, now, RfEvidence.freshFor(e.optString("src"))))
                recent.add(e.optDouble("rssi"));
            JSONObject m = e.optJSONObject("metadata");
            if (m == null) continue;
            assignments(reading.companies, m.optJSONArray("companies"), "company", "id");
            assignments(reading.services, m.optJSONArray("services"), "signature", "uuid");
        }
        if (!recent.isEmpty())
            reading.smooth = Advertisement.median(recent.subList(0, Math.min(5, recent.size())));
        if (recent.size() == 10)
            reading.change = reading.smooth - Advertisement.median(recent.subList(5, 10));
        return reading;
    }

    String trend() {
        return !Double.isFinite(change)
                ? "Trend pending"
                : change >= 4 ? "Stronger" : change <= -4 ? "Weaker" : "Steady";
    }

    static String freshness(long time, long now) {
        return freshness(RfEvidence.BLE, time, now);
    }

    static String freshness(String src, long time, long now) {
        if (!RfEvidence.recent(time, now, RfEvidence.WINDOW)) return "Expired";
        long seconds = (now - time) / 1000;
        return (RfEvidence.recent(time, now, RfEvidence.freshFor(src)) ? "Fresh" : "Stale")
                + " · last seen "
                + seconds
                + " s ago";
    }

    private static void assignments(Set<String> out, JSONArray values, String label, String key) {
        for (int i = 0; values != null && i < values.length(); i++) {
            JSONObject v = values.optJSONObject(i);
            if (v != null && v.has(key))
                out.add(v.optString(label) + " (" + v.optString(key) + ")");
        }
    }

    static String evidence(JSONObject point) {
        if (point.has("enrollment_change")) return "Review";
        String rank = point.optString("registry_confidence");
        if ("verified".equals(rank)) return "Verified";
        if ("probable".equals(rank)) return "Probable";
        if ("disputed".equals(rank)) return "Disputed";
        if ("familiar".equals(rank) || !point.optString("label").isEmpty()) return "Familiar";
        if (point.optBoolean("bonded")) return "Locally bonded";
        JSONObject m = point.optJSONObject("metadata");
        if (m != null
                && (m.optJSONArray("companies") != null && m.optJSONArray("companies").length() > 0
                        || m.optJSONArray("services") != null
                                && m.optJSONArray("services").length() > 0))
            return "Advertised clue";
        if (RadioLabel.applies(point) && !"unknown".equals(RadioLabel.facts(point).level())) return "Advertised clue";
        return "Unclassified";
    }
}
