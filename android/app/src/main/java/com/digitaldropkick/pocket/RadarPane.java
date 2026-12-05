package com.digitaldropkick.pocket;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.InputStream;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;
import org.json.JSONArray;
import org.json.JSONObject;

/** Shared by the foreground report screen and the service-backed command center. */
final class RadarPane extends LinearLayout {
    private final Activity activity;
    private final RfLedger ledger;
    private final Executor worker;
    private final LongSupplier clock;
    private final RfPlot.Pick otherEvidence;
    private final RfPlot plot;
    private final TextView counts;
    private final Button choose;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable changed = this::request;
    private final Runnable heartbeat = new Runnable() {
        @Override public void run() {
            request();
            main.postDelayed(this, 2500);
        }
    };
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS z", Locale.ROOT)
            .withZone(ZoneId.systemDefault());
    private String source, session, query;
    private final int limit;
    private int minimum = -200;
    private boolean attached, busy, paused, motion, again;
    private int generation;
    private RadarFrame frame;
    private long measuredAt;
    private JSONObject site;

    RadarPane(Activity activity, RfLedger ledger, Executor worker, LongSupplier clock,
              String source, String session, int limit, RfPlot.Pick otherEvidence) {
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
        label(this, "Rings show received signal in dBm. Angle is layout only.  ● LoRa   ■ Wi-Fi   ▲ BLE", 13);
        choose = new Button(activity);
        choose.setAllCaps(false);
        choose.setText("Select a radar point");
        choose.setEnabled(false);
        choose.setOnClickListener(v -> choices());
        addView(choose);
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

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        RadarUpdates.listen(changed);
        main.post(heartbeat);
    }

    @Override protected void onDetachedFromWindow() {
        attached = false;
        generation++;
        RadarUpdates.remove(changed);
        main.removeCallbacks(heartbeat);
        super.onDetachedFromWindow();
    }

    private void request() {
        if (!attached || paused || activity.isFinishing() || activity.isDestroyed()
                || !isShown() || getWindowVisibility() != View.VISIBLE) return;
        if (busy) { again = true; return; }
        busy = true;
        int ticket = generation;
        String filter = source, sid = session;
        int floor = minimum;
        worker.execute(() -> {
            long at = clock.getAsLong();
            RadarFrame next = null;
            try {
                if (query == null) {
                    try (InputStream in = activity.getAssets().open("radar-window.sql")) {
                        query = RfFeed.read(in);
                    }
                }
                next = RadarFrame.read(ledger, query, at, filter, sid, limit, floor);
            } catch (Exception unavailable) {
                // The UI reports the failure without presenting old points as current.
            }
            RadarFrame result = next;
            main.post(() -> {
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
        measuredAt = at;
        if (next == null) {
            choose.setEnabled(false);
            plot.onRendered = null;
            plot.set(java.util.Collections.emptyList(), at, false, false, limit);
            counts.setText("Radar journal unavailable. Measurements could not be refreshed.");
            return;
        }
        for (JSONObject point : next.points) {
            String proof = RfEvidence.provenance(point, site);
            if (proof.startsWith("Operator labeled") || proof.startsWith("Locally bonded")) {
                try { point.put("evidence_mark", true); } catch (org.json.JSONException ignored) { }
            }
        }
        plot.onRendered = n -> {
            long drawnAt = System.currentTimeMillis();
            // Complete the meter outside Canvas drawing, after actual hit targets exist.
            post(() -> {
                if (!attached || frame != next) return;
                choose.setEnabled(n > 0);
                String hint = next.eligible > n ? "\nDensity limit " + limit + " identities." : "";
                if (next.received > 0 && next.eligible == 0 && !source.equals("All"))
                    hint += "\nNo matching signal for this source filter.";
                counts.setText("Received " + next.received + "  ·  Eligible " + next.eligible
                        + "  ·  Rendered " + n + "  ·  Filtered " + next.filtered
                        + "\nLast UI update " + TIME.format(Instant.ofEpochMilli(drawnAt))
                        + "\n" + (session.isEmpty() ? "5 min · all incoming rows" : "This scan · last 5 min")
                        + " · filter " + source + hint);
            });
        };
        plot.set(next.points, at, motion, paused, limit);
    }

    private void choices() {
        List<JSONObject> shown = new ArrayList<>(plot.hits);
        String[] items = new String[shown.size()];
        for (int i = 0; i < items.length; i++) {
            JSONObject e = shown.get(i);
            items[i] = e.optString("src") + " · " + e.optString("addr") + " · " + e.optInt("rssi") + " dBm";
        }
        new AlertDialog.Builder(activity).setTitle("Rendered radar points")
                .setItems(items, (dialog, i) -> pick(shown.get(i)))
                .setNegativeButton("Close", null).show();
    }

    private void pick(JSONObject row) {
        if (!RfEvidence.BLE.equals(row.optString("src")) && otherEvidence != null) {
            otherEvidence.show(row);
            return;
        }
        long at = measuredAt;
        worker.execute(() -> {
            try {
                List<JSONObject> history = ledger.identityHistory(row);
                main.post(() -> { if (attached && !activity.isDestroyed()) details(row, history, at); });
            } catch (Exception failure) {
                main.post(() -> { if (attached) counts.setText("Selected identity history unavailable."); });
            }
        });
    }

    private void details(JSONObject selected, List<JSONObject> history, long at) {
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(VERTICAL);
        body.setPadding(dp(18), dp(8), dp(18), dp(8));
        label(body, selected.optString("addr") + " · Bluetooth LE", 16);
        label(body, "Measured " + TIME.format(Instant.ofEpochMilli(selected.optLong("at")))
                + " · " + selected.optInt("rssi") + " dBm", 15);
        label(body, RfEvidence.provenance(selected, site), 14);
        label(body, "RSSI history", 17);
        List<JSONObject> measured = new ArrayList<>();
        Set<String> companies = new LinkedHashSet<>(), services = new LinkedHashSet<>();
        int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
        for (JSONObject e : history) {
            if (RfEvidence.recent(e.optLong("at"), at, RfEvidence.WINDOW)
                    && RfEvidence.localRf(e) && RfEvidence.signal(RfEvidence.BLE, e.optDouble("rssi"))) {
                measured.add(e);
                min = Math.min(min, e.optInt("rssi"));
                max = Math.max(max, e.optInt("rssi"));
            }
            JSONObject meta = e.optJSONObject("metadata");
            if (meta == null) continue;
            assignments(companies, meta.optJSONArray("companies"), "company", "id");
            assignments(services, meta.optJSONArray("services"), "signature", "uuid");
        }
        RfPlot chart = new RfPlot(activity, "rssi", null);
        body.addView(chart, new LayoutParams(-1, dp(90)));
        chart.set(measured, at, false, true, limit);
        chart.setContentDescription("RSSI history in dBm for this advertising identity");
        label(body, measured.size() + " samples in chart · last 5 min · latest 256 rows"
                + (measured.isEmpty() ? "" : "\nObserved range " + min + " to " + max + " dBm"), 14);
        label(body, "Identification evidence", 17);
        label(body, "Advertised company IDs · " + (companies.isEmpty() ? "None recorded" : String.join(", ", companies)), 14);
        label(body, "Service identifiers · " + (services.isEmpty() ? "None recorded" : String.join(", ", services)), 14);
        label(body, "Assignments describe advertised fields. Ownership requires separate evidence.", 13);
        JSONObject m = selected.optJSONObject("metadata");
        if (m != null) label(body, "Connectable · " + (m.has("connectable") ? (m.optBoolean("connectable") ? "Yes" : "No") : "Unknown")
                + "\nAdvertised TX power · " + (m.has("advertised_tx_dbm") ? m.optInt("advertised_tx_dbm") + " dBm" : "Unavailable"), 14);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(body);
        new AlertDialog.Builder(activity).setTitle(selected.optString("name", "BLE observation"))
                .setView(scroll).setPositiveButton("Done", null).show();
    }

    private static void assignments(Set<String> out, JSONArray values, String label, String key) {
        for (int i = 0; values != null && i < values.length(); i++) {
            JSONObject v = values.optJSONObject(i);
            if (v != null) out.add(v.optString(label) + " (" + v.optString(key) + ")");
        }
    }
}
