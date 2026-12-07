package com.digitaldropkick.pocket;

import org.json.*;

import java.util.*;

/**
 * Measurements for three explicit 30-second windows. Saved only after the owner confirms a claim.
 */
final class EnrollmentComparison {
    static final int MILLIS = 30_000, LIMIT = 2048;
    static final String[] PHASES = {
        "Baseline · device on", "Device powered off", "Device powered on again"
    };

    static final class Phase {
        long start, end;
        boolean complete, truncated;
        final Map<String, JSONObject> rows = new LinkedHashMap<>();
        final Map<String, Integer> counts = new HashMap<>();
    }

    final Phase[] phases = {new Phase(), new Phase(), new Phase()};
    int next;
    boolean running;

    void start(long now) {
        if (running || next == 3) throw new IllegalStateException();
        phases[next] = new Phase();
        phases[next].start = now;
        running = true;
    }

    void interrupt() {
        if (running) {
            phases[next] = new Phase();
            running = false;
        }
    }

    void finish(long now) {
        if (!running || now < phases[next].start + MILLIS) throw new IllegalStateException();
        phases[next].end = phases[next].start + MILLIS;
        phases[next].complete = true;
        next++;
        running = false;
    }

    void sample(JSONObject e) throws JSONException {
        if (!running || !RfEvidence.localRf(e)) return;
        long at = e.optLong("at");
        Phase phase = phases[next];
        if (at < phase.start || at >= phase.start + MILLIS) return;
        String p = AssetRegistry.protocol(e.optString("src"));
        if (p.isEmpty()) return;
        String addr = AssetRegistry.address(p, e.optString("addr")), key = p + "|" + addr;
        phase.counts.put(p, phase.counts.getOrDefault(p, 0) + 1);
        JSONObject row = phase.rows.get(key);
        if (row == null) {
            if (phase.rows.size() >= LIMIT) {
                phase.truncated = true;
                return;
            }
            row =
                    new JSONObject()
                            .put("protocol", p)
                            .put("address", addr)
                            .put("first", at)
                            .put("last", at)
                            .put("companies", new JSONObject())
                            .put("services", new JSONObject());
            phase.rows.put(key, row);
        }
        row.put("first", Math.min(at, row.getLong("first")))
                .put("last", Math.max(at, row.getLong("last")))
                .put("samples", row.optInt("samples") + 1);
        if (!e.optString("name").isEmpty())
            row.put("name", RfEvidence.bounded(e.getString("name")));
        if (RfEvidence.signal(e.optString("src"), e.optDouble("rssi"))) {
            int rssi = e.optInt("rssi");
            row.put("min_dbm", Math.min(rssi, row.optInt("min_dbm", rssi)))
                    .put("max_dbm", Math.max(rssi, row.optInt("max_dbm", rssi)));
        }
        JSONObject m = e.optJSONObject("metadata");
        if (m != null) {
            copy(row.getJSONObject("companies"), m.optJSONArray("companies"), "id", "company");
            copy(row.getJSONObject("services"), m.optJSONArray("services"), "uuid", "signature");
        }
    }

    private static void copy(JSONObject out, JSONArray arr, String key, String label)
            throws JSONException {
        for (int i = 0; arr != null && i < arr.length() && out.length() < 16; i++) {
            JSONObject v = arr.optJSONObject(i);
            if (v != null && v.has(key))
                out.put(v.optString(key), RfEvidence.bounded(v.optString(label)));
        }
    }

    Set<String> keys() {
        Set<String> out = new TreeSet<>();
        for (Phase p : phases) out.addAll(p.rows.keySet());
        return out;
    }

    boolean candidate(String key) {
        return phases[0].rows.containsKey(key)
                && !phases[1].rows.containsKey(key)
                && phases[2].rows.containsKey(key);
    }

    boolean repeatable(String key) {
        if (next != 3 || !candidate(key)) return false;
        try {
            JSONObject e = evidence(key);
            return !e.optBoolean("coverage_limited", true)
                    && !e.optBoolean("sparse_on_observations", true)
                    && e.optInt("same_protocol_controls") > 0;
        } catch (JSONException invalid) {
            return false;
        }
    }

    String support(String key, int earlier) {
        if (!candidate(key)) return "Control pattern did not repeat across on/off/on";
        if (!repeatable(key)) return "Weak candidate · sparse samples or inadequate controls";
        return earlier > 0
                ? "Repeated controlled match · independent record needed for verification"
                : "Single controlled match · repeat the cycle";
    }

    String transitions(String key) {
        boolean a = phases[0].rows.containsKey(key),
                b = phases[1].rows.containsKey(key),
                c = phases[2].rows.containsKey(key);
        if (a && !b && c) return "Disappeared when off · reappeared when on";
        List<String> out = new ArrayList<>();
        if (a != b) out.add(b ? "Appeared during off window" : "Disappeared during off window");
        if (b != c)
            out.add(c ? "Appeared during final on window" : "Disappeared during final on window");
        return out.isEmpty() ? "Observed in all three windows" : String.join(" · ", out);
    }

    JSONObject evidence(String key) throws JSONException {
        if (next != 3 || !keys().contains(key)) throw new JSONException("Comparison incomplete");
        String protocol = key.substring(0, key.indexOf('|'));
        JSONArray windows = new JSONArray();
        boolean clipped = false;
        for (Phase p : phases) {
            windows.put(
                    new JSONObject()
                            .put("start_ms", p.start)
                            .put("end_ms", p.end)
                            .put("source_callbacks", p.counts.getOrDefault(protocol, 0))
                            .put(
                                    "identity",
                                    p.rows.containsKey(key) ? p.rows.get(key) : JSONObject.NULL)
                            .put("identity_limit_reached", p.truncated));
            clipped |= p.truncated;
        }
        Set<String> controls = new HashSet<>(phases[0].rows.keySet());
        controls.retainAll(phases[1].rows.keySet());
        controls.retainAll(phases[2].rows.keySet());
        controls.removeIf(k -> k.equals(key) || !k.startsWith(protocol + "|"));
        boolean sparse =
                candidate(key)
                        && (!repeated(phases[0].rows.get(key))
                                || !repeated(phases[2].rows.get(key)));
        return new JSONObject()
                .put("windows", windows)
                .put("pattern", transitions(key))
                .put("same_protocol_controls", controls.size())
                .put("sparse_on_observations", sparse)
                .put("coverage_limited", clipped || controls.isEmpty() || sparse)
                .put(
                        "address_scope",
                        AssetRegistry.scope(protocol, key.substring(key.indexOf('|') + 1)));
    }

    private static boolean repeated(JSONObject row) {
        return row != null
                && row.optInt("samples") >= 2
                && row.optLong("last") - row.optLong("first") >= 3000;
    }
}
