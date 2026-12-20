package com.digitaldropkick.pocket;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

final class SignalReading {
    static final int LIMIT = 256;
    final List<JSONObject> history = new ArrayList<>();
    final List<JSONObject> broadcasts = new ArrayList<>();
    boolean limited;
    final Set<String> companies = new LinkedHashSet<>(), services = new LinkedHashSet<>();
    JSONObject latest;
    double smooth = Double.NaN, change = Double.NaN;
    double minimum = Double.POSITIVE_INFINITY, maximum = Double.NEGATIVE_INFINITY, sum;

    static SignalReading held(JSONObject selected, List<JSONObject> earlier) {
        List<JSONObject> rows = new ArrayList<>();
        rows.add(selected);
        String identity = RfEvidence.addressKey(selected);
        String receiver = SignalHistory.receiver(selected);
        for (JSONObject e : earlier) {
            if (rows.size() >= LIMIT) break;
            if (identity.equals(RfEvidence.addressKey(e))
                    && receiver.equals(SignalHistory.receiver(e))
                    && selected.optString("session").equals(e.optString("session"))
                    && selected.optString("class").equals(e.optString("class"))
                    && !e.optString("key").equals(selected.optString("key"))
                    && !e.optBoolean("via_mqtt")
                    && !SignalHistory.aggregate(e)
                    && RfEvidence.recent(e.optLong("at"), selected.optLong("at"), RfEvidence.WINDOW))
                rows.add(e);
        }
        SignalReading reading = from(rows, selected.optLong("at"));
        reading.limited = earlier.size() >= LIMIT;
        return reading;
    }

    static SignalReading from(List<JSONObject> descending, long now) {
        SignalReading reading = new SignalReading();
        List<Double> recent = new ArrayList<>();
        for (JSONObject e : descending) {
            long time = e.optLong("at");
            if (!RfEvidence.localRf(e) || !RfEvidence.recent(time, now, RfEvidence.WINDOW)) continue;
            reading.broadcasts.add(e);
            JSONObject m = e.optJSONObject("metadata");
            if (m != null) {
                assignments(reading.companies, m.optJSONArray("companies"), "company", "id");
                assignments(reading.services, m.optJSONArray("services"), "signature", "uuid");
            }
            if (!RfEvidence.signal(e.optString("src"), e.optDouble("rssi"))) continue;
            if (reading.latest == null) reading.latest = e;
            reading.history.add(e);
            double dbm = e.optDouble("rssi");
            reading.minimum = Math.min(reading.minimum, dbm);
            reading.maximum = Math.max(reading.maximum, dbm);
            reading.sum += dbm;
            if (recent.size() < 10
                    && RfEvidence.recent(time, now, RfEvidence.freshFor(e.optString("src"))))
                recent.add(e.optDouble("rssi"));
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

    static JSONObject remembered(String evidence) {
        if (evidence == null || !evidence.contains("\"advertised_profile\"")) return null;
        try {
            return IdentityReconciliation.remembered(new JSONObject(evidence));
        } catch (org.json.JSONException ignored) {
            // Older supporting notes may be plain text.
            return null;
        }
    }

    static String evidence(JSONObject point) {
        String rank = point.optString("registry_confidence");
        if ("disputed".equals(rank)) return "Disputed";
        if (point.has("enrollment_change") || "review".equals(rank)) return "Review";
        if ("verified".equals(rank)) return "Verified";
        if ("probable".equals(rank)) return "Probable";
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
