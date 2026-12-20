package com.digitaldropkick.pocket;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.json.*;

import java.util.*;

/** A published generation is built on the projection worker and never mutated by a view. */
final class EnvironmentState {
    // SQLite keeps the left side of CROSS JOIN outermost. Start with the few
    // selected expectations and probe (src,radio_addr,t) for each exact sample.
    private static final String REFERENCE_WIFI =
            "SELECT e.addr,o.identity FROM site_expectation e CROSS JOIN observation o"
                    + " ON o.radio_addr=e.addr AND o.t=e.observed AND o.src IN (?,?)"
                    + " AND o.category IN ('beacon','platform_update') WHERE e.ref=? AND e.protocol='wifi'";

    final long sequence, generated;
    final Map<String, JSONObject> current = new LinkedHashMap<>(),
            strongest = new LinkedHashMap<>();
    final Map<String, List<JSONObject>> sourcesByIdentity = new LinkedHashMap<>();
    final Map<String, List<double[]>> histories = new HashMap<>();
    final Map<String, List<double[]>> boundaryHistories = new HashMap<>();
    NearbySignals nearby;
    SignalHistory.Frame signalFrame;
    SignalSite signalSite;
    final Map<String, Integer> bySource = new LinkedHashMap<>();
    final Map<String, int[]> activity = new LinkedHashMap<>();
    final Map<String, Long> receivedRows = new LinkedHashMap<>();
    final Set<String> observed = new LinkedHashSet<>(),
            verified = new HashSet<>(),
            expectations = new TreeSet<>();
    final List<String> missing = new ArrayList<>(), insufficient = new ArrayList<>();
    final List<JSONObject> events = new ArrayList<>();
    final Map<String,ReceiverChart.Bin[]> signalBins = new LinkedHashMap<>();
    final int[] trend = new int[5];
    final JSONObject health;
    int unclassified, expected, newHere;
    final List<JSONObject> reviewNew = new ArrayList<>();
    final List<JSONObject> measurements = new ArrayList<>();
    final List<JSONObject> temporaryMesh = new ArrayList<>();
    long lastIngestionLatency;
    long rows,
            allRows,
            backlog,
            evictions,
            queueMs,
            ingestMs,
            projectionMs,
            pollMs,
            failures,
            queuedTemporary;
    String site = "No site selected", error = "", gps = "Receiver GPS unavailable";
    long recordingStarted, siteRevision;
    RecordingPanel.Status recordings = new RecordingPanel.Status();
    final Set<Integer> measuredFrequencies = new TreeSet<>();
    final Map<String, Set<Integer>> expectedFrequencies = new HashMap<>();
    final Map<String, String> coverageNotes = new HashMap<>();
    final Map<String, long[]> stages = new TreeMap<>();
    final Map<String, JSONObject> durableWriters = new TreeMap<>();

    EnvironmentState(long seq, long at, JSONObject health) {
        sequence = seq;
        generated = at;
        this.health = health;
    }

    static EnvironmentState read(
            SQLiteDatabase db,
            SQLiteDatabase registry,
            long seq,
            long now,
            long ref,
            JSONObject health)
            throws JSONException {
        EnvironmentState s = new EnvironmentState(seq, now, health);
        s.recordings = RecordingPanel.read(registry, health, now);
        Map<String, String[]> names = new HashMap<>(), marks = new HashMap<>();
        Map<String, JSONObject> fingerprints = new HashMap<>();
        try (Cursor c =
                registry.rawQuery(
                        "SELECT i.protocol,i.addr,a.id,a.name,CASE WHEN d.name IS NULL THEN"
                            + " i.confidence ELSE 'disputed' END,i.hostname,i.evidence FROM"
                            + " asset_identity i JOIN asset a ON a.id=i.asset_id LEFT JOIN receipt"
                            + " d ON d.name='"
                                + InventoryBatch.DISPUTE
                                + "'||i.protocol||'/'||i.addr||'/'||i.asset_id",
                        null)) {
            while (c.moveToNext()) {
                String key = c.getString(0) + "|" + c.getString(1);
                names.put(
                        key,
                        new String[] {
                            c.getString(2), c.getString(3), c.getString(4), c.getString(5)
                        });
                if ("verified".equals(c.getString(4))
                        && c.getString(6).contains("\"advertised_profile\"")) {
                    try {
                        JSONObject saved =
                                IdentityReconciliation.remembered(new JSONObject(c.getString(6)));
                        if (saved != null) fingerprints.put(key, saved);
                    } catch (JSONException invalid) {
                        /* Legacy evidence can be a plain supporting note. */
                    }
                }
            }
        }
        try (Cursor c =
                registry.rawQuery(
                        "SELECT protocol,addr,relationship,label FROM familiar_identity", null)) {
            while (c.moveToNext())
                marks.put(
                        c.getString(0) + "|" + c.getString(1),
                        new String[] {c.getString(2), c.getString(3)});
        }
        try (Cursor c =
                registry.rawQuery(
                        "SELECT site,name FROM site_reference WHERE id=?",
                        new String[] {"" + ref})) {
            if (c.moveToFirst()) {
                String original = c.getString(0);
                s.site = CanonicalSites.KEYS.contains(original) && CanonicalSites.display(original).equals(c.getString(1))
                        ? c.getString(1) : LiveRegistry.locationGroups(registry).getOrDefault(
                        original.trim().toLowerCase(Locale.ROOT), original) + " / " + c.getString(1);
            }
        }
        try (Cursor c =
                registry.rawQuery(
                        "SELECT protocol,addr FROM site_expectation WHERE ref=?",
                        new String[] {"" + ref})) {
            while (c.moveToNext()) s.expectations.add(c.getString(0) + "|" + c.getString(1));
        }
        s.siteRevision = android.database.DatabaseUtils.longForQuery(registry,
                "SELECT coalesce(max(id),0) FROM site_revision WHERE ref=?", new String[]{"" + ref});
        // Existing memberships can reuse the exact enrolled observation in the durable journal.
        // Keep an enrollment based solely on an equipment name or address explicitly unscoped.
        try (Cursor c = registry.rawQuery(
                REFERENCE_WIFI,
                new String[]{RfEvidence.NATIVE, RfEvidence.WIFI, "" + ref})) {
            while (c.moveToNext()) s.referenceFrequency(c.getString(0), frequencyOf(c.getString(1)));
        }
        try (Cursor c = registry.rawQuery(
                "SELECT f.addr,f.mhz FROM site_wifi_frequency f JOIN site_expectation e"
                + " ON e.ref=f.ref AND e.addr=f.addr AND e.observed=f.observed"
                + " WHERE e.protocol='wifi' AND e.ref=?", new String[]{"" + ref})) {
            while (c.moveToNext()) s.referenceFrequency(c.getString(0), c.getInt(1));
        }
        String[] time = {"" + (now - RfEvidence.WINDOW), "" + now};
        try (Cursor c =
                db.rawQuery(
                        "SELECT src,count(*),sum(CASE WHEN category IN "
                                + ObservationWindow.MEASURED
                                + " THEN 1 ELSE 0 END),min(4,(t-?1)/60000) bucket FROM observation"
                                + " WHERE t BETWEEN ?1 AND ?2 GROUP BY src,bucket",
                        time)) {
            while (c.moveToNext()) {
                String src = c.getString(0);
                int bucket = c.getInt(3), n = c.getInt(2);
                s.rows += n;
                s.allRows += c.getLong(1);
                s.receivedRows.merge(src, c.getLong(1), Long::sum);
                s.trend[bucket] += n;
                s.activity.computeIfAbsent(src, k -> new int[5])[bucket] += n;
            }
        }
        // Read compact indexed columns for the history. Decode the latest evidence for each
        // receiver/identity only.
        String sql =
                "SELECT src,radio_addr,t,signal,k,identity FROM observation WHERE t BETWEEN ? AND ?"
                    + " AND category IN "
                        + ObservationWindow.MEASURED
                        + " ORDER BY t,rowid";
        Map<String, Stats> stats = new LinkedHashMap<>();
        try (Cursor c = db.rawQuery(sql, time)) {
            while (c.moveToNext()) {
                String src = c.getString(0), addr = c.getString(1), key = src + "|" + addr;
                if ((RfEvidence.WIFI.equals(src) || RfEvidence.NATIVE.equals(src))
                        && RfEvidence.recent(c.getLong(2), now, RfEvidence.freshFor(src))) {
                    int mhz = frequencyOf(c.getString(5));
                    if (mhz > 0) s.measuredFrequencies.add(mhz);
                }
                ReceiverChart.measure(s.signalBins, src, now, c.getLong(2), c.isNull(3) ? Double.NaN : c.getDouble(3));
                Stats v = stats.computeIfAbsent(key, k -> new Stats(src, addr));
                v.add(
                        c.getLong(2),
                        c.isNull(3) ? Double.NaN : c.getDouble(3),
                        c.getString(4),
                        c.getString(5));
            }
        }
        List<Stats> ordered = new ArrayList<>(stats.values());
        ordered.sort((a, b) -> Long.compare(b.at, a.at));
        for (Stats v : ordered) {
            String id = AssetRegistry.protocol(v.src) + "|" + v.addr;
            try (Cursor c =
                    db.rawQuery(
                            "SELECT row FROM observation WHERE src=? AND k=?",
                            new String[] {v.src, v.key})) {
                if (!c.moveToFirst()) continue;
                JSONObject row = new JSONObject(c.getString(0));
                boolean eligible = !WifiRoles.wifi(row) || WifiRoles.accessPoint(row);
                String[] claim = eligible ? names.get(id) : null, mark = eligible ? marks.get(id) : null;
                String rank = claim != null ? claim[2] : mark != null ? "familiar" : "unclassified";
                if (claim != null && !"disputed".equals(rank))
                    row.put("asset_id", claim[0])
                            .put("asset_name", claim[1])
                            .put("known_hostname", claim[3]);
                if ((RfEvidence.BLE.equals(v.src) || PhoneBluetooth.CLASSIC.equals(v.src))
                        && !"verified".equals(rank)) {
                    JSONArray candidates = new JSONArray();
                    for (String role :
                            new String[] {AssetRegistry.PAIRING, AssetRegistry.CONTROLLER}) {
                        String[] record = names.get(role + "|" + v.addr);
                        if (record != null && "verified".equals(record[2]))
                            candidates.put(
                                    new JSONObject()
                                            .put("name", record[1])
                                            .put("role", role)
                                            .put("basis", "verified host record · exact address"));
                    }
                    if (candidates.length() > 0) row.put("host_candidates", candidates);
                }
                List<String> changes =
                        IdentityReconciliation.differences(eligible ? fingerprints.get(id) : null, row);
                if (!changes.isEmpty()) {
                    row.put("enrollment_change", new JSONArray(changes));
                    if ("verified".equals(rank)) rank = "review";
                }
                if (mark != null) row.put("relationship", mark[0]).put("label", mark[1]);
                row.put("registry_confidence", rank)
                        .put("site_expected", eligible && s.expectations.contains(id))
                        .put("first", v.first)
                        .put("window_samples", v.count);
                if (v.signals > 0)
                    row.put("window_median",Advertisement.median(v.levels)).put("window_rssi_samples", v.signals)
                            .put("min", v.min)
                            .put("max", v.max)
                            .put("average", v.total / v.signals)
                            .put("plot_rssi", v.smooth);
                v.latest = row;
                s.histories.put(v.src + "|" + v.addr, new ArrayList<>(v.history));
                if (!v.boundaryHistory.isEmpty())
                    s.boundaryHistories.put(v.src + "|" + v.addr, new ArrayList<>(v.boundaryHistory));
                s.current.putIfAbsent(id, row);
                if (!RfEvidence.recent(v.at, now, RfEvidence.freshFor(v.src))) continue;
                s.sourcesByIdentity.computeIfAbsent(id, k -> new ArrayList<>()).add(row);
                s.observed.add(id);
                s.bySource.merge(v.src, 1, Integer::sum);
                if (claim != null && "verified".equals(rank)) s.verified.add(claim[0]);
                JSONObject best = s.strongest.get(v.src);
                if (row.has("rssi")
                        && (best == null || row.optDouble("rssi") > best.optDouble("rssi")))
                    s.strongest.put(v.src, row);
                if (RfEvidence.LORA.equals(v.src))
                    s.event(
                            row,
                            v.at,
                            "Fresh mesh reception · " + row.optString("path", "unknown"));
                else if (v.interfaceChanged) s.event(row, v.at, "Frequency changed");
                else if (Math.abs(v.lastDelta) >= 10)
                    s.event(row, v.at, "Signal changed by at least 10 dB");
            }
        }
        // Reuse the decoded evidence for each source/identity, including the source-specific time.
        // This list retains one latest actual reading per source/identity, even when RSSI is absent.
        for (Stats v : ordered)
            if (v.latest != null) s.measurements.add(v.latest);
        for (Map.Entry<String, List<JSONObject>> entry : s.sourcesByIdentity.entrySet())
            s.current.put(entry.getKey(), entry.getValue().get(0));
        for (String id : s.observed)
            if ("unclassified"
                    .equals(s.sourcesByIdentity.get(id).get(0).optString("registry_confidence")))
                s.unclassified++;
        s.expected = s.expectations.size();
        for (String id : s.expectations)
            if (!s.observed.contains(id)) {
                if (s.covered(id)) s.missing.add(id);
                else s.insufficient.add(id);
            }
        try (Cursor c =
                registry.rawQuery(
                        "SELECT min(started) FROM field_run WHERE state='collecting'", null)) {
            if (c.moveToFirst() && !c.isNull(0)) s.recordingStarted = c.getLong(0);
        }
        JSONObject mesh = health.optJSONObject("lora-feed");
        JSONObject session = mesh == null ? null : mesh.optJSONObject("session");
        if (session != null
                && session.isNull("ended")
                && RfEvidence.recent(RfEvidence.ms(session, "heartbeat"), now, 30000)) {
            long start = RfEvidence.ms(session, "started");
            if (start > 0 && (s.recordingStarted == 0 || start < s.recordingStarted))
                s.recordingStarted = start;
        }
        JSONArray fixes = mesh == null ? null : mesh.optJSONArray("fixes");
        JSONObject fix = fixes == null ? null : fixes.optJSONObject(0);
        if (RfEvidence.validFix(fix))
            s.gps =
                    "Receiver GPS · "
                            + Math.max(0, (now - RfEvidence.ms(fix, "time")) / 1000)
                            + " s old · ±"
                            + fix.optDouble("accuracy_m")
                            + " m";
        return s;
    }

    static int frequencyOf(String identity) {
        try {
            int value = Integer.parseInt(identity.substring(identity.lastIndexOf('|') + 1));
            return value > 0 ? value : 0;
        } catch (NumberFormatException invalid) {
            return 0;
        }
    }

    private void referenceFrequency(String address, int mhz) {
        if (mhz > 0) expectedFrequencies.computeIfAbsent("wifi|" + address, k -> new TreeSet<>()).add(mhz);
    }

    boolean covered(String id) {
        if (id.startsWith("wifi|")) {
            Set<Integer> reference = expectedFrequencies.getOrDefault(id, Collections.emptySet());
            boolean comparable = !Collections.disjoint(reference, measuredFrequencies);
            coverageNotes.put(id, reference.isEmpty() ? "No measured enrollment frequency"
                    : "Enrolled at " + reference + " MHz · recent measured channels "
                        + (measuredFrequencies.isEmpty() ? "unavailable" : measuredFrequencies + " MHz"));
            return comparable;
        }
        String protocol = id.substring(0, id.indexOf('|'));
        for (String src : RfEvidence.SOURCES)
            if (protocol.equals(AssetRegistry.protocol(src)) && bySource.getOrDefault(src, 0) > 0)
                return true;
        return false;
    }

    void event(JSONObject row, long at, String description) throws JSONException {
        JSONObject event = new JSONObject(row.toString()).put("at", at).put("change", description);
        if (row.has("at")) event.put("measured_at", row.optLong("at"));
        events.add(event);
    }

    RadarFrame radar(String sources, String confidence, int minimum, long lookback, int limit)
            throws JSONException {
        RadarFrame f = new RadarFrame();
        f.received = allRows;
        f.sequence = sequence;
        f.unfiltered = observed.size();
        for (List<JSONObject> alternatives : sourcesByIdentity.values()) {
            for (JSONObject row : alternatives) {
                String src = row.optString("src"), rank = row.optString("registry_confidence");
                if (!("All".equals(sources)
                        || sources.equals(src)
                        || sources.contains("|" + src + "|"))) continue;
                if (!("All".equals(confidence)
                        || confidence.equals(rank)
                        || (IdentityReview.HIDE_VERIFIED.equals(confidence) && !"verified".equals(rank))
                        || (IdentityReview.FILTER.equals(confidence) && IdentityReview.isNew(row))
                        || ("known".equals(confidence)
                                && ("verified".equals(rank) || "probable".equals(rank))))) continue;
                if (!row.has("rssi")
                        || row.optDouble("rssi") < minimum
                        || generated - row.optLong("at") > lookback) continue;
                f.eligible++;
                if (f.points.size() < limit) f.points.add(new JSONObject(row.toString()));
                break;
            }
        }
        f.filtered = f.unfiltered - f.eligible;
        return f;
    }

    private static final class Stats {
        final String src, addr;
        JSONObject latest;
        long at, first;
        String key = "", iface = "";
        int count, signals;
        double min, max, total, smooth, last, lastDelta;
        boolean interfaceChanged;
        final List<Double> levels = new ArrayList<>();
        final ArrayDeque<double[]> history = new ArrayDeque<>();
        final ArrayDeque<double[]> boundaryHistory = new ArrayDeque<>();

        Stats(String src, String addr) {
            this.src = src;
            this.addr = addr;
        }

        void add(long t, double signal, String k, String next) {
            if (count++ == 0) first = t;
            at = t;
            key = k;
            interfaceChanged = !iface.isEmpty() && !iface.equals(next);
            iface = next;
            if (!Double.isFinite(signal)) return;
            levels.add(signal);
            if (signals++ == 0) {
                min = max = smooth = signal;
            } else {
                min = Math.min(min, signal);
                max = Math.max(max, signal);
                lastDelta = signal - last;
                smooth = .4 * signal + .6 * smooth;
            }
            last = signal;
            total += signal;
            if (history.size() == 32) history.removeFirst();
            history.addLast(new double[] {t, signal});
            if (RfEvidence.BLE.equals(src)) {
                // One actual sample per second avoids a busy advertiser using the whole time window in a burst.
                if (!boundaryHistory.isEmpty() && (long)boundaryHistory.peekLast()[0] / 1000 == t / 1000)
                    boundaryHistory.removeLast();
                if (boundaryHistory.size() == 31) boundaryHistory.removeFirst();
                boundaryHistory.addLast(new double[] {t, signal});
            }
        }
    }
}
