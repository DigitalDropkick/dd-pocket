package com.digitaldropkick.pocket;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;

/** Shared by the foreground report screen and the service-backed command center. */
final class RadarPane extends LinearLayout {
    private final Activity activity;
    private final RfLedger ledger;
    private final Executor worker;
    private final LongSupplier clock;
    private final RfPlot.Pick otherEvidence;
    private final RfPlot plot;
    private final TextView counts;
    private final TextView recent;
    private final Button choose;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable changed = this::request;
    private final Runnable heartbeat =
            new Runnable() {
                @Override
                public void run() {
                    request();
                    main.postDelayed(this, 2500);
                }
            };
    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("HH:mm:ss.SSS z", Locale.ROOT)
                    .withZone(ZoneId.systemDefault());
    private String source, session, query;
    private String confidence = "All";
    private final int limit;
    private int minimum = -200;
    private boolean attached, busy, paused, motion, again;
    private int generation;
    private RadarFrame frame;
    private SignalLocator locator;
    private JSONObject site;

    RadarPane(
            Activity activity,
            RfLedger ledger,
            Executor worker,
            LongSupplier clock,
            String source,
            String session,
            int limit,
            RfPlot.Pick otherEvidence) {
        super(activity);
        this.activity = activity;
        this.ledger = ledger;
        this.worker = worker;
        this.clock = clock;
        this.source = source;
        this.session = session;
        this.limit = limit;
        this.otherEvidence = otherEvidence;
        setOrientation(VERTICAL);
        plot = new RfPlot(activity, "scope", this::pick);
        plot.setContentDescription("Relative RSSI scope. Tap a point or use Select a radar point.");
        addView(plot, new LayoutParams(-1, dp(202)));
        counts = label(this, "Waiting for the first radar frame.", 14);
        label(
                this,
                "RSSI rings · center ≥ −40 dBm, edge ≤ −120 dBm. Angle is layout only.  ● LoRa   ■"
                    + " Wi-Fi   ▲ BLE\n"
                    + "White outline · verified or familiar. Amber · probable. Gray · advertised"
                    + " clue.",
                13);
        choose = new Button(activity);
        choose.setAllCaps(false);
        choose.setText("Select a radar point");
        choose.setEnabled(false);
        choose.setOnClickListener(v -> choices());
        addView(choose);
        Button registry = new Button(activity);
        registry.setAllCaps(false);
        registry.setText("Registry · all identities");
        registry.setOnClickListener(
                v -> {
                    String[] ranks = {"All", "known", "verified", "probable", "unclassified"};
                    new AlertDialog.Builder(activity)
                            .setTitle("Registry confidence")
                            .setItems(
                                    ranks,
                                    (dlg, i) -> {
                                        confidence = ranks[i];
                                        registry.setText("Registry · " + ranks[i]);
                                        generation++;
                                        request();
                                    })
                            .setNegativeButton("Cancel", null)
                            .show();
                });
        addView(registry);
        recent = label(this, "", 13);
    }

    private int dp(int n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }

    private TextView label(LinearLayout parent, String text, int size) {
        TextView v = new TextView(activity);
        v.setText(text);
        v.setTextSize(size);
        v.setTextColor(RfPlot.TEXT);
        v.setPadding(0, dp(2), 0, dp(2));
        parent.addView(v);
        return v;
    }

    void scope(String filter, String sid) {
        if (filter.equals(source) && sid.equals(session)) return;
        source = filter;
        session = sid;
        generation++;
        request();
    }

    void display(boolean paused, boolean motion, JSONObject site) {
        boolean resume = this.paused && !paused;
        this.paused = paused;
        this.motion = motion;
        this.site = site;
        plot.frozen = paused;
        plot.motion = motion;
        plot.invalidate();
        if (resume) request();
    }

    void minimum(int dbm) {
        minimum = dbm;
        generation++;
        request();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        RadarUpdates.listen(changed);
        main.post(heartbeat);
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        generation++;
        RadarUpdates.remove(changed);
        main.removeCallbacks(heartbeat);
        super.onDetachedFromWindow();
    }

    private void request() {
        if (!attached
                || paused
                || activity.isFinishing()
                || activity.isDestroyed()
                || !isShown()
                || getWindowVisibility() != View.VISIBLE) return;
        if (busy) {
            again = true;
            return;
        }
        busy = true;
        int ticket = generation;
        String filter = source, sid = session, rank = confidence;
        int floor = minimum;
        worker.execute(
                () -> {
                    long at = clock.getAsLong();
                    RadarFrame next = null;
                    try {
                        if (query == null) {
                            try (InputStream in = activity.getAssets().open("radar-window.sql")) {
                                query = RfFeed.read(in);
                            }
                        }
                        next = RadarFrame.read(ledger, query, at, filter, sid, limit, floor, rank);
                    } catch (Exception unavailable) {
                        // The UI reports the failure without presenting old points as current.
                    }
                    RadarFrame result = next;
                    main.post(
                            () -> {
                                busy = false;
                                if (!attached || activity.isDestroyed()) return;
                                if (!paused && ticket == generation) applyFrame(result, at);
                                if (again || ticket != generation) {
                                    again = false;
                                    request();
                                }
                            });
                });
    }

    private void applyFrame(RadarFrame next, long at) {
        frame = next;
        if (next == null) {
            recent.setText("");
            choose.setEnabled(false);
            plot.onRendered = null;
            plot.set(java.util.Collections.emptyList(), at, false, false, limit);
            counts.setText("Radar journal unavailable. Measurements could not be refreshed.");
            return;
        }
        for (JSONObject point : next.points) {
            String proof = RfEvidence.provenance(point, site);
            if (proof.startsWith("Operator labeled") || proof.startsWith("Locally bonded")) {
                try {
                    point.put("evidence_mark", true);
                } catch (org.json.JSONException ignored) {
                }
            }
        }
        StringBuilder lines = new StringBuilder();
        for (int i = 0; i < Math.min(3, next.points.size()); i++) {
            if (i > 0) lines.append('\n');
            lines.append(description(next.points.get(i), at));
        }
        recent.setText(lines.toString());
        plot.onRendered =
                n -> {
                    long drawnAt = System.currentTimeMillis();
                    // Complete the meter outside Canvas drawing, after actual hit targets exist.
                    post(
                            () -> {
                                if (!attached || frame != next) return;
                                choose.setEnabled(n > 0);
                                String hint =
                                        next.eligible > n
                                                ? "\nDensity limit " + limit + " identities."
                                                : "";
                                if (next.received > 0 && next.eligible == 0)
                                    hint += "\nNo current measurements match the active filters.";
                                counts.setText(
                                        "Received "
                                                + next.received
                                                + "  ·  Eligible "
                                                + next.eligible
                                                + "  ·  Rendered "
                                                + n
                                                + "  ·  Filtered "
                                                + next.filtered
                                                + "\nLast UI update "
                                                + TIME.format(Instant.ofEpochMilli(drawnAt))
                                                + "\n"
                                                + (session.isEmpty()
                                                        ? "5 min · all incoming rows"
                                                        : "This scan · last 5 min")
                                                + " · filter "
                                                + source
                                                + hint);
                            });
                };
        plot.set(next.points, at, motion, paused, limit);
    }

    private void choices() {
        List<JSONObject> shown = new ArrayList<>(plot.hits);
        String[] items = new String[shown.size()];
        for (int i = 0; i < items.length; i++) {
            JSONObject e = shown.get(i);
            items[i] = e.optString("addr") + " · " + description(e, clock.getAsLong());
        }
        new AlertDialog.Builder(activity)
                .setTitle("Rendered radar points")
                .setItems(items, (dialog, i) -> pick(shown.get(i)))
                .setNegativeButton("Close", null)
                .show();
    }

    private String description(JSONObject e, long at) {
        String name = e.optString("asset_name");
        if (name.isEmpty()) name = e.optString("label");
        if (name.isEmpty()) name = e.optString("name");
        String summary =
                (name.isEmpty() ? e.optString("src") : name)
                        + " · "
                        + e.optInt("rssi")
                        + " dBm · "
                        + SignalReading.evidence(e)
                        + " · "
                        + SignalReading.freshness(e.optLong("at"), at);
        JSONObject m = e.optJSONObject("metadata");
        if (m != null) {
            for (String key : new String[] {"companies", "services"}) {
                JSONArray a = m.optJSONArray(key);
                JSONObject item = a == null ? null : a.optJSONObject(0);
                if (item != null)
                    summary +=
                            " · "
                                    + item.optString(
                                            key.equals("companies") ? "company" : "signature");
            }
        }
        return summary;
    }

    private void pick(JSONObject row) {
        if (!RfEvidence.BLE.equals(row.optString("src")) && otherEvidence != null) {
            otherEvidence.show(row);
            return;
        }
        locator = new SignalLocator(activity, ledger, worker, clock, selectedLabel(row), row);
    }

    void clearTemporaryView() {
        generation++;
        if (locator != null) locator.dismiss();
        frame = null;
        plot.onRendered = null;
        plot.set(java.util.Collections.emptyList(), clock.getAsLong(), false, false, limit);
        choose.setEnabled(false);
        counts.setText("Waiting for the first radar frame.");
        recent.setText("");
    }

    private String selectedLabel(JSONObject row) {
        if (!row.optString("asset_name").isEmpty())
            return row.optString("asset_name")
                    + " · "
                    + row.optString("registry_confidence")
                    + (row.optString("known_hostname").isEmpty()
                            ? ""
                            : "\nKnown hostname · " + row.optString("known_hostname"));
        return RfEvidence.provenance(row, site);
    }
}
