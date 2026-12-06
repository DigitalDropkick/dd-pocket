package com.digitaldropkick.pocket;

import android.app.*;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.widget.*;

import org.json.*;

import java.util.*;
import java.util.concurrent.Executor;

/** Both tabs stay in the same collecting Activity. Only the derived view changes. */
final class EnvironmentOverview {
    private final Activity owner;
    private final RfLedger buffer, known;
    private final SharedPreferences prefs;
    private final LiveDetails details;
    private final Executor worker;
    private final TextView counts, sources, changes, baseline, health, pinned;
    private final LinearLayout page;
    private boolean busy;
    private String search = "";
    private final Map<String, JSONObject> timeline = new LinkedHashMap<>();
    private final Map<String, String> receiverStates = new HashMap<>();
    private long currentStart = Long.MIN_VALUE;
    private State state = new State();

    static final class State {
        final Map<String, JSONObject> current = new LinkedHashMap<>(),
                strongest = new LinkedHashMap<>();
        final Map<String, Integer> bySource = new LinkedHashMap<>();
        final List<String> missing = new ArrayList<>();
        final Set<String> verified = new HashSet<>(), observed = new HashSet<>();
        final List<JSONObject> events = new ArrayList<>();
        final int[] trend = new int[5];
        int unclassified, expected, newHere;
        long rows;
        String site = "No site selected";
    }

    EnvironmentOverview(
            Activity owner,
            PocketUi ui,
            LinearLayout parent,
            RfLedger buffer,
            RfLedger known,
            Executor worker,
            SharedPreferences prefs,
            LiveDetails details) {
        this.owner = owner;
        this.buffer = buffer;
        this.known = known;
        this.worker = worker;
        this.prefs = prefs;
        this.details = details;
        this.page = parent;
        LinearLayout card = ui.panel(parent);
        counts = ui.info(card, "Waiting for measurements");
        counts.setTextSize(22);
        ui.pair(card, "Browse observations", () -> list(false), "Search or pin", this::search);
        sources = ui.info(card, "");
        sources.setOnClickListener(v -> list(false));
        pinned = ui.info(card, "");
        pinned.setOnClickListener(
                v -> {
                    JSONObject row = state.current.get(prefs.getString("pin", ""));
                    if (row != null) details.show(row);
                    else search();
                });
        baseline = ui.info(card, "");
        baseline.setOnClickListener(v -> missing());
        ui.pair(card, "Select site", details::selectSite, "Manage reference", this::manage);
        changes = ui.info(card, "");
        changes.setOnClickListener(v -> list(true));
        health = ui.info(card, "");
        health.setOnClickListener(
                v ->
                        new AlertDialog.Builder(owner)
                                .setTitle("Receiver evidence")
                                .setMessage(health.getText())
                                .setPositiveButton("Done", null)
                                .show());
    }

    void refresh(JSONObject receipts, long started, long evicted) {
        if (busy || page.getVisibility() != android.view.View.VISIBLE) return;
        busy = true;
        long now = System.currentTimeMillis(), ref = prefs.getLong("reference", 0);
        worker.execute(
                () -> {
                    try {
                        if (started != currentStart) {
                            timeline.clear();
                            receiverStates.clear();
                            currentStart = started;
                        }
                        State next =
                                read(
                                        buffer.getReadableDatabase(),
                                        known.getReadableDatabase(),
                                        now,
                                        started,
                                        ref);
                        StringBuilder status = new StringBuilder();
                        for (String src : RfEvidence.SOURCES) {
                            JSONObject h = receipts.optJSONObject(src);
                            if (h != null) {
                                String state = h.optString("state", "unknown");
                                String previous = receiverStates.put(src, state);
                                long at = h.optLong("at", h.optLong("heartbeat"));
                                boolean active =
                                        Arrays.asList(
                                                        "collecting",
                                                        "listening",
                                                        "starting",
                                                        "handshake")
                                                .contains(state);
                                status.append("\n").append(src).append(" · ").append(state);
                                if (active && !RfEvidence.recent(at, now, 30000))
                                    status.append(" · heartbeat stale");
                                if (previous != null && !previous.equals(state) && at > 0) {
                                    JSONObject event =
                                            new JSONObject()
                                                    .put("at", at)
                                                    .put("src", src)
                                                    .put("name", "Receiver")
                                                    .put("state", state)
                                                    .put("session", h.optString("session"))
                                                    .put("key", src + "/" + at + "/" + state)
                                                    .put("source_event", true)
                                                    .put(
                                                            "change",
                                                            "Receiver " + previous + " → " + state);
                                    next.events.add(event);
                                }
                                if (RfEvidence.LORA.equals(src)) {
                                    JSONObject usb = h.optJSONObject("usb_health");
                                    JSONObject last =
                                            usb == null ? null : usb.optJSONObject("last");
                                    if (last != null && RfEvidence.ms(last, "fresh_rf") > 0)
                                        status.append(" · last fresh RF ")
                                                .append(
                                                        SignalReading.freshness(
                                                                src,
                                                                RfEvidence.ms(last, "fresh_rf"),
                                                                now));
                                }
                            }
                            if (RfEvidence.NATIVE.equals(src) && h != null && h.has("frames")) {
                                status.append(" · ")
                                        .append(h.optInt("frequency_mhz"))
                                        .append(" MHz · ")
                                        .append(h.optLong("beacons"))
                                        .append(" verified beacons · journal backlog ")
                                        .append(h.optLong("backlog"));
                                if (h.has("drops_by_mhz"))
                                    status.append(" · kernel drops by MHz ")
                                            .append(h.optJSONObject("drops_by_mhz"));
                            }
                        }
                        for (JSONObject event : next.events) {
                            String k =
                                    event.optString("change")
                                            + "/"
                                            + event.optString("src")
                                            + "/"
                                            + event.optLong("at")
                                            + "/"
                                            + event.optString("addr");
                            timeline.putIfAbsent(k, event);
                        }
                        timeline.values().removeIf(e -> e.optLong("at") < now - RfEvidence.WINDOW);
                        while (timeline.size() > 128)
                            timeline.remove(timeline.keySet().iterator().next());
                        next.events.clear();
                        next.events.addAll(timeline.values());
                        next.events.sort((a, b) -> Long.compare(b.optLong("at"), a.optLong("at")));
                        JSONObject receiver = receipts.optJSONObject("lora-feed");
                        JSONArray fixes = receiver == null ? null : receiver.optJSONArray("fixes");
                        JSONObject fix = fixes == null ? null : fixes.optJSONObject(0);
                        String gps =
                                RfEvidence.validFix(fix)
                                        ? "Receiver GPS · "
                                                + SignalReading.freshness(
                                                        RfEvidence.ms(fix, "time"), now)
                                                + " · accuracy "
                                                + fix.optDouble("accuracy_m")
                                                + " m"
                                        : "Receiver GPS · no confirmed fix";
                        long sec = started > 0 ? Math.max(0, now - started) / 1000 : 0;
                        android.os.PowerManager power =
                                owner.getSystemService(android.os.PowerManager.class);
                        android.content.Intent battery =
                                owner.registerReceiver(
                                        null,
                                        new android.content.IntentFilter(
                                                android.content.Intent.ACTION_BATTERY_CHANGED));
                        int level = battery == null ? -1 : FieldPower.level(battery);
                        String report =
                                "Battery "
                                        + (level < 0 ? "unknown" : level + "%")
                                        + " · thermal status "
                                        + (power == null
                                                ? "unavailable"
                                                : Integer.toString(power.getCurrentThermalStatus()))
                                        + "\n"
                                        + gps
                                        + "\nAwareness open "
                                        + sec
                                        + " s · rolling window 5 min\nVolatile capacity evictions "
                                        + evicted
                                        + status;
                        owner.runOnUiThread(
                                () -> {
                                    busy = false;
                                    if (!owner.isDestroyed()) {
                                        state = next;
                                        render(report);
                                    }
                                });
                    } catch (Exception e) {
                        owner.runOnUiThread(
                                () -> {
                                    busy = false;
                                    counts.setText("Environmental totals unavailable · retrying");
                                });
                    }
                });
    }

    static State read(SQLiteDatabase db, SQLiteDatabase disk, long now, long opened, long ref)
            throws JSONException {
        State s = new State();
        Set<String> expected = new TreeSet<>(),
                ranked = new HashSet<>(),
                newIds = new HashSet<>(),
                covered = new HashSet<>();
        Map<String, JSONObject> claims = new HashMap<>();
        try (Cursor c =
                disk.rawQuery(
                        "SELECT i.protocol,i.addr,i.asset_id,a.name,i.confidence FROM"
                                + " asset_identity i JOIN asset a ON a.id=i.asset_id",
                        null)) {
            while (c.moveToNext())
                claims.put(
                        c.getString(0) + "|" + c.getString(1),
                        new JSONObject()
                                .put("id", c.getString(2))
                                .put("name", c.getString(3))
                                .put("confidence", c.getString(4)));
        }
        try (Cursor c = disk.rawQuery("SELECT protocol,addr FROM familiar_identity", null)) {
            while (c.moveToNext()) ranked.add(c.getString(0) + "|" + c.getString(1));
        }
        try (Cursor c =
                disk.rawQuery(
                        "SELECT site,name FROM site_reference WHERE id=?",
                        new String[] {"" + ref})) {
            if (c.moveToFirst()) s.site = c.getString(0) + " / " + c.getString(1);
        }
        try (Cursor c =
                disk.rawQuery(
                        "SELECT protocol,addr FROM site_expectation WHERE ref=?",
                        new String[] {"" + ref})) {
            while (c.moveToNext()) expected.add(c.getString(0) + "|" + c.getString(1));
        }
        s.expected = expected.size();
        String[] bounds = {"" + (now - RfEvidence.WINDOW), "" + now};
        String base =
                " FROM observation WHERE t BETWEEN ? AND ? AND category IN "
                        + ObservationWindow.MEASURED;
        try (Cursor c =
                db.rawQuery(
                        "SELECT count(*),min(4,cast((t-?1)/60000 AS integer)) bucket"
                                + base.replace("BETWEEN ? AND ?", "BETWEEN ?1 AND ?2")
                                + " GROUP BY bucket",
                        bounds)) {
            while (c.moveToNext()) {
                s.rows += c.getLong(0);
                s.trend[c.getInt(1)] = c.getInt(0);
            }
        }
        String sql =
                "WITH r AS (SELECT row,t,min(t) OVER w first_at,lag(signal) OVER(PARTITION BY"
                    + " src,radio_addr ORDER BY t,rowid) prev,row_number() OVER(PARTITION BY"
                    + " src,radio_addr ORDER BY t DESC,rowid DESC) rn,min(signal) OVER w"
                    + " lo,max(signal) OVER w hi,avg(signal) OVER w mean,count(signal) OVER w"
                    + " samples,lag(identity) OVER(PARTITION BY src,radio_addr ORDER BY t,rowid)"
                    + " prev_interface"
                        + base
                        + " WINDOW w AS (PARTITION BY src,radio_addr)) SELECT"
                        + " row,first_at,prev,lo,hi,mean,samples,prev_interface FROM r WHERE rn=1"
                        + " ORDER BY t DESC";
        try (Cursor c = db.rawQuery(sql, bounds)) {
            while (c.moveToNext()) {
                JSONObject row = new JSONObject(c.getString(0));
                String source = row.optString("src"), id = ObservationWindow.identity(row);
                long at = row.optLong("at");
                boolean fresh = RfEvidence.recent(at, now, RfEvidence.freshFor(source));
                row.put("first", c.getLong(1));
                JSONObject claim = claims.get(id);
                if (!c.isNull(3))
                    row.put("min", c.getDouble(3))
                            .put("max", c.getDouble(4))
                            .put("average", c.getDouble(5))
                            .put("window_samples", c.getInt(6));
                if (claim != null)
                    row.put("asset_name", claim.optString("name"))
                            .put("registry_confidence", claim.optString("confidence"));
                String reason = "";
                if (fresh) {
                    covered.add(id);
                    s.bySource.merge(source, 1, Integer::sum);
                    if (claim != null && "verified".equals(claim.optString("confidence")))
                        s.verified.add(claim.optString("id"));
                    else if (claim == null && !ranked.contains(id)) s.observed.add(id);
                    JSONObject old = s.strongest.get(source);
                    if (row.has("rssi")
                            && (old == null || old.optDouble("rssi") < row.optDouble("rssi")))
                        s.strongest.put(source, row);
                    if (opened > 0 && c.getLong(1) >= opened && newIds.add(id)) {
                        reason =
                                claim == null
                                        ? ("wifi".equals(AssetRegistry.protocol(source))
                                                ? "AP first seen in window"
                                                : "First seen in window")
                                        : "Registered identity observed";
                        s.events.add(
                                new JSONObject(row.toString())
                                        .put("at", c.getLong(1))
                                        .put("change", reason));
                        reason = "";
                    }
                    if (RfEvidence.LORA.equals(source))
                        reason =
                                "Fresh received mesh packet · "
                                        + row.optString("path", "unknown path");
                    else if ("wifi".equals(AssetRegistry.protocol(source))
                            && !c.isNull(7)
                            && !c.getString(7).endsWith("|" + row.optInt("mhz")))
                        reason = "Observed on a different Wi-Fi frequency";
                    else if (!c.isNull(2)
                            && row.has("rssi")
                            && Math.abs(row.optDouble("rssi") - c.getDouble(2)) >= 10)
                        reason = "Signal changed by at least 10 dB";
                }
                if (!reason.isEmpty())
                    s.events.add(new JSONObject(row.toString()).put("change", reason));
                if (!fresh && expected.contains(id)) {
                    long expired = at + RfEvidence.freshFor(source);
                    if (expired >= opened)
                        s.events.add(
                                new JSONObject(row.toString())
                                        .put("at", expired)
                                        .put("last_measurement", at)
                                        .put(
                                                "change",
                                                "Expected identity without recent reception"));
                }
                s.current.putIfAbsent(id, row);
            }
        }
        s.unclassified = s.observed.size();
        s.newHere = newIds.size();
        for (String id : expected) if (!covered.contains(id)) s.missing.add(id);
        s.observed.clear();
        s.observed.addAll(covered);
        return s;
    }

    private String label(JSONObject row) {
        String name = row.optString("asset_name", row.optString("name"));
        return (name.isEmpty() ? row.optString("addr") : name)
                + " · "
                + row.optString("src")
                + " · "
                + (row.has("rssi") ? row.optDouble("rssi") + " dBm" : "RSSI unavailable");
    }

    private void render(String status) {
        counts.setText(
                state.observed.size()
                        + " current identities · "
                        + state.verified.size()
                        + " verified assets\n"
                        + state.unclassified
                        + " unclassified · "
                        + state.newHere
                        + " first seen in window");
        StringBuilder text = new StringBuilder("Strongest recent signal by receiver");
        for (String src : RfEvidence.SOURCES) {
            JSONObject row = state.strongest.get(src);
            text.append("\n")
                    .append(src)
                    .append("  ")
                    .append(state.bySource.getOrDefault(src, 0))
                    .append(" · ")
                    .append(row == null ? "no fresh RSSI" : row.optDouble("rssi") + " dBm");
        }
        sources.setText(text.toString());
        String id = prefs.getString("pin", "");
        JSONObject pin = state.current.get(id);
        pinned.setText(
                pin != null
                        ? "Pinned · " + label(pin)
                        : id.isEmpty()
                                ? "No pinned identity"
                                : "Pinned identity outside the window");
        baseline.setText(
                state.site
                        + " · "
                        + state.expected
                        + " expectations · "
                        + state.missing.size()
                        + " without recent reception");
        String line =
                state.events.isEmpty()
                        ? "No recent change"
                        : state.events.get(0).optString("change")
                                + " · "
                                + label(state.events.get(0));
        changes.setText(
                line
                        + "\n5 min · "
                        + state.rows
                        + " individually measured records\nRecords by minute, oldest first  "
                        + Arrays.toString(state.trend));
        health.setText(status);
    }

    private void search() {
        EditText q = new EditText(owner);
        q.setSingleLine(true);
        q.setHint("Asset, address, SSID or node ID");
        q.setText(search);
        new AlertDialog.Builder(owner)
                .setTitle("Find an observation")
                .setView(q)
                .setPositiveButton(
                        "Search",
                        (d, w) -> {
                            search = q.getText().toString().trim().toLowerCase(Locale.ROOT);
                            list(false);
                        })
                .setNegativeButton("Close", null)
                .show();
    }

    private void list(boolean events) {
        List<JSONObject> rows = new ArrayList<>();
        for (JSONObject e : events ? state.events : state.current.values())
            if (events
                    || (label(e) + " " + e.optString("addr") + " " + e.optString("name"))
                            .toLowerCase(Locale.ROOT)
                            .contains(search)) rows.add(e);
        String[] names = new String[rows.size()];
        for (int i = 0; i < names.length; i++) {
            JSONObject e = rows.get(i);
            names[i] =
                    (events ? e.optString("change") + " · " : "")
                            + label(e)
                            + "\n"
                            + SignalReading.freshness(
                                    e.optString("src"),
                                    e.optLong("at"),
                                    System.currentTimeMillis());
        }
        AlertDialog.Builder dlg =
                new AlertDialog.Builder(owner)
                        .setTitle(events ? "Recent changes" : "Observed identities");
        if (rows.isEmpty()) dlg.setMessage("No matching observations in the last five minutes.");
        else
            dlg.setItems(
                    names,
                    (d, i) -> {
                        JSONObject e = rows.get(i);
                        if (e.optBoolean("source_event")) {
                            new AlertDialog.Builder(owner)
                                    .setTitle(e.optString("src") + " receiver")
                                    .setMessage(
                                            e.optString("change")
                                                    + "\n"
                                                    + java.time.Instant.ofEpochMilli(
                                                            e.optLong("at"))
                                                    + "\nSession "
                                                    + e.optString("session"))
                                    .setPositiveButton("Done", null)
                                    .show();
                            return;
                        }
                        String key = ObservationWindow.identity(e);
                        boolean pin = key.equals(prefs.getString("pin", ""));
                        JSONObject measured = state.current.getOrDefault(key, e);
                        new AlertDialog.Builder(owner)
                                .setTitle(label(e))
                                .setMessage(
                                        e.optString("addr")
                                                + "\n"
                                                + e.optString("provenance", e.optString("class")))
                                .setPositiveButton("Evidence", (v, w) -> details.show(measured))
                                .setNeutralButton(
                                        pin ? "Unpin" : "Pin",
                                        (v, w) ->
                                                prefs.edit()
                                                        .putString("pin", pin ? "" : key)
                                                        .apply())
                                .setNegativeButton("Close", null)
                                .show();
                    });
        dlg.setNegativeButton("Close", null).show();
    }

    private void missing() {
        new AlertDialog.Builder(owner)
                .setTitle(state.site)
                .setMessage(
                        state.missing.isEmpty()
                                ? "No outstanding selected expectations."
                                : String.join("\n", state.missing)
                                        + "\nNo recent measurement during available coverage.")
                .setPositiveButton("Review baseline", (d, w) -> details.selectSite())
                .setNegativeButton("Close", null)
                .show();
    }

    private void manage() {
        SiteReview.open(owner, known, worker, prefs, state.current.values());
    }
}
