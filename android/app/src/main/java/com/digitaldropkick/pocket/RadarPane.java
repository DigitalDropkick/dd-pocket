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
    private android.app.Dialog expanded;
    private RfPlot large;
    private TextView largeStatus;
    private long frameTime;
    private final TextView counts;
    private final TextView recent;
    private final TextView legend;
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
    private long lookback = RfEvidence.WINDOW;

    void lookback(long millis) {
        lookback = millis;
        registryChanged();
    }

    private boolean attached, busy, paused, motion, again, forceAgain;
    private int generation;
    private RadarFrame frame;
    private SignalLocator locator;
    RfPlot.Pick pointDetails;
    LiveDetails identityTools;
    Runnable requestWifi;
    private boolean names = true;
    private java.util.Set<String> expected = java.util.Collections.emptySet();
    private java.util.Map<String, JSONObject> previous = java.util.Collections.emptyMap();

    boolean shared;
    private EnvironmentState state, heldDisplay;
    private SignalPanel signalPanel;
    void enableSignalHistory() {
        shared=true;
        legend.setText("Signal strength rings · center ≥ −40 dBm, edge ≤ −120 dBm. Stable layout angle. Triangle BLE, square Wi-Fi, diamond Classic, circle LoRa.");
        signalPanel=new SignalPanel(activity,false,this::drawShared,this::pick);
        removeView(plot);
        android.view.View expandAction=getChildAt(0);
        removeView(expandAction);
        addView(signalPanel,0);
        signalPanel.addView(plot,2);
        signalPanel.addView(expandAction,3);
        activity.getWindow().getDecorView().post(this::drawShared);
    }
    private long displayedSequence;
    private int displayedPoints;
    private java.util.Map<String, Integer> displayedBySource = new java.util.HashMap<>();

    int displayed(String src, long seq) {
        return displayedSequence == seq ? displayedBySource.getOrDefault(src, 0) : -1;
    }

    int displayed(long seq) {
        return displayedSequence == seq ? displayedPoints : -1;
    }

    void environment(EnvironmentState next) {
        if (state == next && frame != null && frame.sequence == next.sequence) return;
        state = next;
        if (shared && !paused) drawShared();
    }

    android.os.Bundle graphicsControls(){return signalPanel==null?null:signalPanel.controls();}
    void restoreGraphics(android.os.Bundle saved){if(signalPanel!=null)signalPanel.restoreControls(saved);}
    private long stateSequence() {
        return state == null ? 0 : state.sequence;
    }

    private void drawShared() {
        EnvironmentState chosen=paused && heldDisplay!=null?heldDisplay:state;
        if (chosen == null || !attached) return;
        try {
            RadarFrame next=chosen.radar(source,confidence,minimum,lookback,limit);
            if(signalPanel!=null && chosen.signalFrame!=null){
                signalPanel.show(chosen.signalFrame,chosen.signalSite,source,minimum,lookback,confidence,
                    chosen.expected==0?"":chosen.site+" · "+chosen.missing.size()+" expected earlier · "+chosen.insufficient.size()+" lack coverage");
                next.points.clear();
                next.points.addAll(signalPanel.radarRows(limit));
                java.util.Set<String> eligible=new java.util.HashSet<>();
                for(JSONObject point:next.points)if(!point.optBoolean("signal_earlier"))eligible.add(ObservationWindow.identity(point));
                next.eligible=eligible.size();
                next.filtered=Math.max(0,next.unfiltered-next.eligible);
            }
            applyFrame(next, chosen.generated);
        } catch (org.json.JSONException failure) {
            applyFrame(null, state.generated);
        }
    }

    void labels(boolean show) {
        names = show;
        plot.showNames = show;
        plot.invalidate();
        if (large != null) {
            large.showNames = show;
            large.invalidate();
        }
    }

    void expectations(java.util.Set<String> entries) {
        expected = entries;
        registryChanged();
    }

    void registryChanged() {
        generation++;
        request(true);
    }

    private void decorate(RadarFrame next) throws org.json.JSONException {
        java.util.Map<String, JSONObject> current = new java.util.HashMap<>();
        String pinned = activity.getSharedPreferences("live-awareness", 0).getString("pin", "");
        for (JSONObject row : next.points) {
            String key = RfEvidence.addressKey(row);
            JSONObject old = previous.get(key);
            double raw = row.optDouble("rssi"), smooth = raw;
            if (old != null
                    && RfEvidence.recent(old.optLong("at"), row.optLong("at"), RfEvidence.WINDOW)) {
                double prior = old.optDouble("plot_rssi", raw);
                smooth = old.optLong("at") == row.optLong("at") ? prior : .4 * raw + .6 * prior;
            }
            row.put("plot_rssi", smooth)
                    .put("pinned", pinned.equals(ObservationWindow.identity(row)))
                    .put(
                            "site_expected",
                            expected.contains(
                                    AssetRegistry.protocol(row.optString("src"))
                                            + "|"
                                            + row.optString("addr").toUpperCase(Locale.ROOT)));
            current.put(key, row);
        }
        previous = current;
    }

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
        plot.groupPick = rows -> choices(rows, "Signals at this point");
        plot.setContentDescription("Relative RSSI scope. Tap a point or use Select a radar point.");
        addView(plot, new LayoutParams(-1, dp(202)));
        action(this, "Expand radar", this::expand);
        counts = label(this, "Waiting for the first radar frame.", 14);
        legend=label(
                this,
                "RSSI rings · center ≥ −40 dBm, edge ≤ −120 dBm. Angle is layout only.  ● LoRa   ■"
                    + " Wi-Fi   ▲ BLE\n"
                    + "White outline · verified or familiar. Amber · probable. Gray · advertised"
                    + " clue. Green underline · expected here. Amber + on Live · new to saved history."
                    + " Addresses can rotate.",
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
                    String[] ranks = shared
                            ? new String[]{"All", IdentityReview.HIDE_VERIFIED, IdentityReview.FILTER, "known", "familiar", "unclassified", "verified", "probable"}
                            : new String[]{"All", IdentityReview.HIDE_VERIFIED, "known", "familiar", "unclassified", "verified", "probable"};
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
        request(true);
    }

    void display(boolean paused, boolean motion, JSONObject site) {
        boolean resume = this.paused && !paused;
        if(paused && !this.paused)heldDisplay=state;
        if(!paused)heldDisplay=null;
        this.paused = paused;
        this.motion = motion;
        this.site = site;
        if (large != null) {
            large.frozen = paused;
            large.motion = motion;
            large.invalidate();
        }
        plot.frozen = paused;
        plot.motion = motion && expanded == null;
        plot.invalidate();
        if (resume) request();
    }

    void minimum(int dbm) {
        minimum = dbm;
        generation++;
        request(true);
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
        if (locator != null) locator.dismiss();
        if (identityTools != null) identityTools.close();
        if (expanded != null) expanded.dismiss();
        generation++;
        RadarUpdates.remove(changed);
        main.removeCallbacks(heartbeat);
        super.onDetachedFromWindow();
    }

    private void request() {
        request(false);
    }

    private void request(boolean refreshLabels) {
        if (!attached
                || (paused && !refreshLabels)
                || activity.isFinishing()
                || activity.isDestroyed()
                || ((!isShown() || getWindowVisibility() != View.VISIBLE)
                        && (expanded == null || !expanded.isShowing()))) return;
        if (shared) {
            if (refreshLabels || frame == null || frame.sequence != stateSequence()) drawShared();
            return;
        }
        if (busy) {
            forceAgain |= refreshLabels;
            again = true;
            return;
        }
        busy = true;
        int ticket = generation;
        String filter = source, sid = session, rank = confidence;
        int floor = minimum;
        final long frozenAt = paused && refreshLabels ? frameTime : 0;
        worker.execute(
                () -> {
                    long at = frozenAt > 0 ? frozenAt : clock.getAsLong();
                    RadarFrame next = null;
                    try {
                        if (query == null) {
                            try (InputStream in = activity.getAssets().open("radar-window.sql")) {
                                query = RfFeed.read(in);
                            }
                        }
                        next =
                                RadarFrame.read(
                                        ledger, query, at, filter, sid, limit, floor, rank,
                                        lookback);
                    } catch (Exception unavailable) {
                        // The UI reports the failure without presenting old points as current.
                    }
                    RadarFrame result = next;
                    main.post(
                            () -> {
                                busy = false;
                                if (!attached || activity.isDestroyed()) return;
                                if ((!paused || refreshLabels) && ticket == generation)
                                    applyFrame(result, at);
                                if (again || ticket != generation) {
                                    again = false;
                                    boolean force = forceAgain;
                                    forceAgain = false;
                                    request(force);
                                }
                            });
                });
    }

    private void applyFrame(RadarFrame next, long at) {
        frame = next;
        frameTime = at;
        if (next == null) {
            renderLarge();
            recent.setText("");
            choose.setEnabled(false);
            plot.onRendered = null;
            plot.set(java.util.Collections.emptyList(), at, false, false, limit);
            counts.setText("Radar journal unavailable. Measurements could not be refreshed.");
            return;
        }
        try {
            if (!shared) decorate(next);
            else
                for (JSONObject row : next.points)
                    row.put(
                            "pinned",
                            activity.getSharedPreferences("live-awareness", 0)
                                    .getString("pin", "")
                                    .equals(ObservationWindow.identity(row)));
        } catch (org.json.JSONException ignored) {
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
        java.util.Map<String, Integer> totals = new java.util.TreeMap<>();
        for (JSONObject item : next.points) totals.merge(item.optString("src"), 1, Integer::sum);
        java.util.List<String> bySource = new java.util.ArrayList<>();
        for (String src : RfEvidence.SOURCES)
            if (source.equals("All") || source.contains(src))
                bySource.add(src + " " + totals.getOrDefault(src, 0));
        final String byRadio = String.join("  ·  ", bySource);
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
                                displayedSequence = next.sequence;
                                int ghosts=0;
                                for(JSONObject hit:plot.hits)if(hit.optBoolean("signal_earlier"))ghosts++;
                                displayedPoints = n-ghosts;
                                displayedBySource.clear();
                                for (JSONObject hit : plot.hits)
                                    if(!hit.optBoolean("signal_earlier"))displayedBySource.merge(hit.optString("src"), 1, Integer::sum);
                                counts.setText(
                                        (shared
                                                        ? "Sequence "
                                                                + next.sequence
                                                                + " · "
                                                                + next.unfiltered
                                                                + " current identities (all"
                                                                + " sources)\n"
                                                        : "")
                                                + "Received "
                                                + next.received
                                                + "  ·  Eligible "
                                                + next.eligible
                                                + "  ·  Rendered "
                                                + n
                                                + "  ·  Filtered "
                                                + next.filtered
                                                + (ghosts==0?"":" · "+ghosts+" earlier markers")
                                                + "\n"
                                                + (shared
                                                        ? "Identity filters: "
                                                                + confidence
                                                                + " · floor "
                                                                + minimum
                                                                + " dBm · "
                                                                + (lookback / 1000)
                                                                + " s\n"
                                                        : "")
                                                + byRadio
                                                + "\nLast UI update "
                                                + TIME.format(Instant.ofEpochMilli(drawnAt))
                                                + "\n"
                                                + (session.isEmpty()
                                                        ? "5 min · all incoming rows"
                                                        : "This scan · last 5 min")
                                                + " · filter "
                                                + (source.equals("|") || source.equals("||")
                                                        ? "none"
                                                        : source.replaceAll("^\\||\\|$", "")
                                                                .replace("|", " + "))
                                                + hint);
                            });
                };
        plot.set(next.points, at, motion && expanded == null, paused, limit);
        renderLarge();
    }

    private void choices() {
        choices(new ArrayList<>(plot.hits), "Rendered radar points");
    }

    private void choices(List<JSONObject> shown, String title) {
        String[] items = new String[shown.size()];
        for (int i = 0; i < items.length; i++) {
            JSONObject e = shown.get(i);
            items[i] =
                    e.optString("addr")
                            + " · "
                            + description(e, clock.getAsLong())
                            + (large == null ? "" : large.changeDescription(e));
        }
        new AlertDialog.Builder(activity)
                .setTitle(title)
                .setItems(items, (dialog, i) -> pick(shown.get(i)))
                .setNegativeButton("Close", null)
                .show();
    }

    private Button action(LinearLayout parent, String title, Runnable task) {
        Button b = new Button(activity);
        b.setAllCaps(false);
        b.setText(title);
        b.setMinHeight(dp(48));
        b.setOnClickListener(v -> task.run());
        if (parent.getOrientation() == HORIZONTAL) parent.addView(b, new LayoutParams(0, -2, 1));
        else parent.addView(b);
        return b;
    }

    private void expand() {
        if (expanded != null) return;
        android.app.Dialog dialog = new android.app.Dialog(activity);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(VERTICAL);
        body.setBackgroundColor(RfPlot.BG);
        LinearLayout top = new LinearLayout(activity);
        body.addView(top);
        action(top, "Back", dialog::dismiss);
        action(
                top,
                "Signal list",
                () -> {
                    if (frame == null || frame.points.isEmpty()) {
                        RegistryForms.error(activity, "Waiting for measured signals.");
                        return;
                    }
                    choices(new ArrayList<>(frame.points), "Signals in this radar frame");
                });
        android.widget.CheckBox history = new android.widget.CheckBox(activity);
        history.setText("Changes");
        history.setMinHeight(dp(48));
        history.setContentDescription("Show recent signal strength changes");
        top.addView(history, new LayoutParams(0, -2, 1));
        if (activity instanceof CommandActivity
                && !((CommandActivity) activity).demo
                && (source.equals("All") || source.equals(RfEvidence.WIFI)))
            action(
                    body,
                    "Scan nearby Wi-Fi",
                    () -> {
                        dialog.dismiss();
                        ((CommandActivity) activity).openManagedWifi();
                    });
        if (requestWifi != null && (source.equals("All") || source.contains(RfEvidence.WIFI)))
            action(body, "Scan nearby Wi-Fi", requestWifi);
        largeStatus = label(body, "Waiting for measured signals.", 16);
        large = new RfPlot(activity, "scope", this::pick);
        large.showNames = names;
        large.enableNavigation();
        large.setContentDescription(
                "Expanded signal strength radar. Pinch or use zoom controls. Signal list opens"
                        + " every plotted identity.");
        large.groupPick = rows -> choices(rows, "Signals at this point");
        body.addView(large, new LayoutParams(-1, 0, 1));
        LinearLayout controls = new LinearLayout(activity);
        body.addView(controls);
        action(controls, "−", () -> large.zoomBy(1 / 1.5f)).setContentDescription("Zoom out");
        action(controls, "+", () -> large.zoomBy(1.5f)).setContentDescription("Zoom in");
        action(controls, "Fit", () -> large.fit()).setContentDescription("Fit entire radar");
        action(
                controls,
                "Pan",
                () ->
                        new AlertDialog.Builder(activity)
                                .setTitle("Pan zoomed radar")
                                .setItems(
                                        new String[] {"Left", "Right", "Up", "Down"},
                                        (d, i) -> {
                                            if (large.zoomLevel() == 1) large.zoomBy(1.5f);
                                            float step =
                                                    Math.min(large.getWidth(), large.getHeight())
                                                            * .28f;
                                            large.pan(
                                                    i == 0 ? step : i == 1 ? -step : 0,
                                                    i == 2 ? step : i == 3 ? -step : 0);
                                        })
                                .setNegativeButton("Close", null)
                                .show());
        final RfPlot expandedPlot = large;
        final TextView expandedStatus = largeStatus;
        history.setOnCheckedChangeListener((v, enabled) -> expandedPlot.showChanges(enabled));
        large.onRendered =
                visible -> {
                    RadarFrame drawn = frame;
                    if (drawn == null) return;
                    String info =
                            String.format(
                                    Locale.ROOT,
                                    "%.1f× · %d visible · %s",
                                    expandedPlot.zoomLevel(),
                                    visible,
                                    paused ? "Paused" : "Stronger toward center");
                    expandedStatus.post(
                            () -> {
                                if (large == expandedPlot && frame == drawn)
                                    expandedStatus.setText(
                                            info
                                                    + " · angle is layout only"
                                                    + (history.isChecked()
                                                            ? "\nHollow mark = previous strength"
                                                            : ""));
                            });
                };
        dialog.setContentView(body);
        dialog.setOnDismissListener(
                v -> {
                    expanded = null;
                    large = null;
                    largeStatus = null;
                    plot.motion = motion;
                    plot.invalidate();
                });
        expanded = dialog;
        plot.motion = false;
        dialog.show();
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setLayout(-1, -1);
        }
        renderLarge();
        request();
    }

    private void renderLarge() {
        if (large == null) return;
        large.set(
                frame == null ? java.util.Collections.emptyList() : frame.points,
                frameTime,
                motion,
                paused,
                limit);
        if (frame == null && largeStatus != null)
            largeStatus.setText("Waiting for measured signals.");
    }

    private String description(JSONObject e, long at) {
        String name = DeviceRecognition.assetLabel(e);
        if (name.isEmpty()) name = e.optString("label");
        if (name.isEmpty())
            name =
                    RfEvidence.WIFI.equals(e.optString("src")) && e.has("ssid_state")
                            ? WifiFamily.ssid(e)
                            : RadioLabel.title(e);
        String technology = e.optString("src");
        String summary =
                (name.isEmpty() || name.equals(technology) ? technology : name + " · " + technology)
                        + " · "
                        + e.optInt("rssi")
                        + " dBm · "
                        + SignalReading.evidence(e)
                        + " · "
                        + SignalReading.freshness(e.optString("src"), e.optLong("at"), at);
        if (e.has("review_status")) summary += " · " + e.optString("review_status");
        if (!e.optString("relationship").isEmpty()
                && !"Familiar".equals(e.optString("relationship")))
            summary += " · " + e.optString("relationship");
        if (e.optBoolean("site_expected")) summary += " · expected here";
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
        if (pointDetails != null) {
            pointDetails.show(row);
            return;
        }
        if (!RfEvidence.BLE.equals(row.optString("src")) && otherEvidence != null) {
            otherEvidence.show(row);
            return;
        }
        locate(row);
    }

    void find(JSONObject row) {
        openLocator(row, true);
    }

    void locate(JSONObject row) {
        openLocator(row, false);
    }

    private void openLocator(JSONObject row, boolean startFind) {
        if (locator != null) locator.dismiss();
        if (identityTools == null && !ledger.demo) {
            // The bounded BLE report uses the durable ledger for both readings and registry.
            identityTools =
                    new LiveDetails(
                            activity,
                            ledger,
                            ledger,
                            worker,
                            activity.getSharedPreferences("live-awareness", 0),
                            point -> registryChanged(),
                            this::locate,
                            this::expectations);
            identityTools.reloadExpected();
        }
        LiveDetails editor =
                AssetRegistry.protocol(row.optString("src")).isEmpty() ? null : identityTools;
        String proof =
                editor == null
                        ? RfEvidence.provenance(row, site)
                        : "Source · " + row.optString("src");
        locator = new SignalLocator(activity, ledger, worker, clock, proof, row, editor, startFind);
    }

    void cameraPermission(boolean granted) {
        if (locator != null) locator.cameraPermission(granted);
    }

    void closeCamera() {
        if (locator != null) locator.closeCamera();
    }

    void liveAdvertisement(String address, long measuredNanos, long arrivedNanos, int dbm) {
        if (locator != null) locator.advertisement(address, measuredNanos, arrivedNanos, dbm);
    }

    void clearTemporaryView() {
        generation++;
        if (locator != null) locator.dismiss();
        frame = null;
        previous = java.util.Collections.emptyMap();
        renderLarge();
        plot.onRendered = null;
        plot.set(java.util.Collections.emptyList(), clock.getAsLong(), false, false, limit);
        choose.setEnabled(false);
        counts.setText("Waiting for the first radar frame.");
        recent.setText("");
    }

}
