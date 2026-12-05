package com.digitaldropkick.pocket;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Volatile changes between fresh rendered frames, keyed by the exact scoped radio identity. */
final class SignalChanges {
    static final long VISIBLE_MS = 10_000;
    private Map<String, JSONObject> last = new HashMap<>();
    private final Map<String, JSONObject> origin = new HashMap<>();
    private final Map<String, Long> changedAt = new HashMap<>();

    void update(List<JSONObject> rows, long now) {
        Map<String, JSONObject> next = new HashMap<>();
        for (JSONObject row : rows) {
            long time = row.optLong("at");
            if (!RfEvidence.localRf(row)
                    || !RfEvidence.signal(row.optString("src"), row.optDouble("rssi"))
                    || !RfEvidence.recent(time, now, RfEvidence.FRESH)) continue;
            String id = RfEvidence.addressKey(row);
            next.put(id, row);
            JSONObject old = last.get(id);
            if (old != null
                    && time > old.optLong("at")
                    && RfEvidence.recent(old.optLong("at"), time, RfEvidence.FRESH)
                    && Math.abs(row.optDouble("rssi") - old.optDouble("rssi")) >= 3) {
                origin.put(id, old);
                changedAt.put(id, time);
            }
        }
        last = next;
        changedAt
                .entrySet()
                .removeIf(
                        e ->
                                !next.containsKey(e.getKey())
                                        || !RfEvidence.recent(e.getValue(), now, VISIBLE_MS));
        origin.keySet().retainAll(changedAt.keySet());
    }

    JSONObject previous(JSONObject row, long now) {
        String id = RfEvidence.addressKey(row);
        JSONObject old = origin.get(id);
        if (old == null
                || !RfEvidence.recent(changedAt.get(id), now, VISIBLE_MS)
                || !RfEvidence.recent(old.optLong("at"), now, RfEvidence.FRESH)
                || Math.abs(row.optDouble("rssi") - old.optDouble("rssi")) < 3) return null;
        return old;
    }
}
