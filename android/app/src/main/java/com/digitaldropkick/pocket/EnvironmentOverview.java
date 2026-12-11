package com.digitaldropkick.pocket;

import android.app.*;
import android.content.SharedPreferences;
import android.widget.*;

import org.json.*;

import java.util.*;
import java.util.concurrent.Executor;

/** Presentation of one already published generation. */
final class EnvironmentOverview {
    private final Activity owner;
    private final SharedPreferences prefs;
    private final LiveDetails details;
    private final Runnable manager;
    private final TextView counts, totals, baseline, changes, pinned, coverage;
    private final ProgressBar coverageBar;
    private final Map<String, TextView> radioLabels = new LinkedHashMap<>();
    private final Map<String, ActivitySpark> sparks = new LinkedHashMap<>();
    private EnvironmentState state = new EnvironmentState(0, 0, new JSONObject());
    private String search = "";

    EnvironmentOverview(
            Activity owner,
            PocketUi ui,
            LinearLayout parent,
            RfLedger db,
            Executor worker,
            SharedPreferences prefs,
            LiveDetails details,
            Runnable manager,
            Runnable recording,
            Runnable saved,
            Runnable diagnostics) {
        this.owner = owner;
        this.prefs = prefs;
        this.details = details;
        this.manager = manager;
        LinearLayout summary = ui.panel(parent);
        counts = ui.info(summary, "Waiting for receiver measurements");
        counts.setTextSize(28);
        totals = ui.info(summary, "");
        ui.pair(summary, "Browse observations", () -> list(false), "Search or pin", this::search);
        ui.section(parent, "Site coverage");
        LinearLayout site = ui.panel(parent);
        baseline = ui.info(site, "");
        coverageBar = new ProgressBar(owner, null, android.R.attr.progressBarStyleHorizontal);
        site.addView(coverageBar, -1, ui.dp(9));
        coverage = ui.info(site, "");
        ui.pair(site, "Baseline Manager", manager, "Review coverage", this::missing);
        ui.button(
                site,
                "Frozen revisions and notes",
                false,
                () -> SiteReview.open(owner, db, worker, prefs, state.current.values()));
        ui.section(parent, "Receiver activity · last 5 minutes");
        LinearLayout radios = ui.panel(parent);
        for (String src : RfEvidence.SOURCES) {
            LinearLayout line = ui.row();
            radios.addView(line);
            TextView label = ui.info(line, src);
            label.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            ActivitySpark chart = new ActivitySpark(owner, src);
            line.addView(chart, new LinearLayout.LayoutParams(ui.dp(82), ui.dp(40)));
            line.setOnClickListener(v -> receiver(src));
            line.setFocusable(true);
            radioLabels.put(src, label);
            sparks.put(src, chart);
            ui.divider(radios);
        }
        ui.button(radios, "Receiver diagnostics", false, diagnostics);
        ui.section(parent, "Changes and pinned equipment");
        LinearLayout events = ui.panel(parent);
        changes = ui.info(events, "");
        pinned = ui.info(events, "");
        ui.pair(
                events,
                "Recent changes",
                () -> list(true),
                "Open pinned signal",
                () -> {
                    JSONObject row = state.current.get(prefs.getString("pin", ""));
                    if (row == null) search();
                    else details.show(row);
                });
        ui.pair(parent, "Persistent recording", recording, "Saved recordings", saved);
    }

    void unavailable(String error) {
        counts.setText("Environment unavailable");
        totals.setText(error);
    }

    void show(EnvironmentState next) {
        state = next;
        counts.setText(
                state.observed.size()
                        + " current identities · "
                        + state.verified.size()
                        + " verified assets");
        totals.setText(
                "Sequence "
                        + state.sequence
                        + " · "
                        + state.unclassified
                        + " unclassified · "
                        + state.newHere
                        + " first seen in window"
                        + " · " + state.reviewNew.size() + " new to saved history"
                        + (state.recordingStarted > 0
                                ? "\nOldest open recording · "
                                        + Math.max(
                                                0,
                                                (state.generated - state.recordingStarted) / 1000)
                                        + " s"
                                : ""));
        baseline.setText(
                state.site
                        + " · "
                        + (state.expected - state.missing.size() - state.insufficient.size())
                        + " / "
                        + state.expected
                        + " observed");
        coverageBar.setMax(Math.max(1, state.expected));
        coverageBar.setProgress(state.expected - state.missing.size() - state.insufficient.size());
        coverage.setText(
                state.missing.size()
                        + " without recent reception · "
                        + state.insufficient.size()
                        + " insufficient coverage");
        for (String src : RfEvidence.SOURCES) {
            JSONObject h = state.health.optJSONObject(src), best = state.strongest.get(src);
            String status = h == null ? "No receiver receipt" : h.optString("state", "Unavailable");
            if (RfEvidence.NATIVE.equals(src) && h != null && h.optInt("frequency_mhz") > 0)
                status += " · " + h.optInt("frequency_mhz") + " MHz";
            if (h != null && h.optLong("at") > 0 && state.generated - h.optLong("at") > 30000)
                status +=
                        " · last reported " + (state.generated - h.optLong("at")) / 1000 + " s ago";
            radioLabels
                    .get(src)
                    .setText(
                            src
                                    + "   "
                                    + state.bySource.getOrDefault(src, 0)
                                    + " · "
                                    + (best == null
                                            ? "no fresh RSSI"
                                            : best.optInt("rssi") + " dBm")
                                    + "\n"
                                    + status);
            sparks.get(src).show(state.activity.get(src));
        }
        JSONObject pin = state.current.get(prefs.getString("pin", ""));
        pinned.setText(
                pin != null
                        ? "Pinned · " + label(pin)
                        : prefs.getString("pin", "").isEmpty()
                                ? "No pinned identity"
                                : "Pinned identity outside the window");
        changes.setText(
                (state.events.isEmpty()
                                ? "No recent change"
                                : state.events.get(0).optString("change")
                                        + " · "
                                        + label(state.events.get(0)))
                        + "\n"
                        + state.rows
                        + " measured records in 5 min · "
                        + state.gps);
    }

    private void receiver(String src) {
        JSONObject receipt = state.health.optJSONObject(src), best = state.strongest.get(src);
        StringBuilder body =
                new StringBuilder("Sequence ")
                        .append(state.sequence)
                        .append("\n")
                        .append(state.bySource.getOrDefault(src, 0))
                        .append(" current identities")
                        .append("\n")
                        .append(state.receivedRows.getOrDefault(src, 0L))
                        .append(" retained rows in five minutes")
                        .append("\nFreshness window · ")
                        .append(RfEvidence.freshFor(src) / 1000)
                        .append(" s");
        if (receipt != null) {
            long heartbeat = receipt.optLong("at");
            body.append("\nReceiver · ").append(receipt.optString("state", "unavailable"));
            if (heartbeat > 0)
                body.append("\nLast receipt · ").append(java.time.Instant.ofEpochMilli(heartbeat));
            if (receipt.has("detail")) body.append("\n").append(receipt.optString("detail"));
            if (RfEvidence.NATIVE.equals(src)) {
                if (receipt.optInt("frequency_mhz") > 0)
                    body.append("\nTuned frequency · ")
                            .append(receipt.optInt("frequency_mhz"))
                            .append(" MHz");
                if (receipt.has("pending_capture_bytes"))
                    body.append("\nBeacon decoder queue · ").append(receipt.optLong("pending_capture_bytes")).append(" bytes pending");
                if (receipt.optJSONObject("decoder_errors")!=null && receipt.optJSONObject("decoder_errors").length()>0)
                    body.append("\nDecode limitations · ").append(receipt.optJSONObject("decoder_errors"));
                JSONObject drops = receipt.optJSONObject("drops_by_mhz");
                body.append("\nChannel dwells complete · ")
                        .append(receipt.optString("completed_channels", "unreported"))
                        .append(" / ")
                        .append(receipt.optString("planned_channels", "unreported"))
                        .append("\nFrames / decoded beacons · ")
                        .append(receipt.optString("frames", "unreported"))
                        .append(" / ")
                        .append(receipt.optString("beacons", "unreported"))
                        .append("\nBeacons committed / ingested · ")
                        .append(receipt.optString("seq", "unreported"))
                        .append(" / ")
                        .append(receipt.optString("ingested", "unreported"))
                        .append("\nCapture drops by MHz · ")
                        .append(drops == null || drops.length() == 0 ? "unreported" : drops)
                        .append("\nThese counts describe captured beacon activity.");
            }
        } else body.append("\nNo receiver receipt");
        AlertDialog.Builder d =
                new AlertDialog.Builder(owner)
                        .setTitle(src + " evidence")
                        .setMessage(body.toString())
                        .setNegativeButton("Close", null);
        if (best != null) d.setPositiveButton("Strongest signal", (v, w) -> details.show(best));
        d.show();
    }

    private String label(JSONObject row) {
        String name = row.optString("asset_name", row.optString("name"));
        return (name.isEmpty() ? row.optString("addr") : name)
                + " · "
                + row.optString("src")
                + " · "
                + (row.has("rssi") ? row.optDouble("rssi") + " dBm" : "RSSI unavailable");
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
                        JSONObject measured = e;
                        if (events && e.has("measured_at")) {
                            try {
                                measured =
                                        new JSONObject(e.toString())
                                                .put("at", e.getLong("measured_at"));
                            } catch (JSONException invalid) {
                                return;
                            }
                        }
                        final JSONObject evidence = measured;
                        new AlertDialog.Builder(owner)
                                .setTitle(label(e))
                                .setMessage(
                                        e.optString("addr")
                                                + "\n"
                                                + e.optString("provenance", e.optString("class")))
                                .setPositiveButton("Evidence", (v, w) -> details.show(evidence))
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

    private String reason(String id) {
        String note = state.coverageNotes.get(id);
        return note == null ? "" : "\n" + note;
    }

    private void missing() {
        List<String> items = new ArrayList<>();
        for (String id : state.missing) items.add("No recent observation · " + id + reason(id));
        for (String id : state.insufficient) items.add("Insufficient coverage · " + id + reason(id));
        new AlertDialog.Builder(owner)
                .setTitle(state.site)
                .setMessage(
                        state.expected == 0
                                ? "This site has no selected expectations."
                                : items.isEmpty()
                                        ? "All selected expectations have recent observations."
                                        : String.join("\n", items))
                .setPositiveButton("Baseline Manager", (d, w) -> manager.run())
                .setNegativeButton("Close", null)
                .show();
    }
}
