package com.digitaldropkick.pocket;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;

/** Follows only the selected advertising identity. Haptics require a new fresh measurement. */
final class SignalLocator {
    private final Activity activity;
    private final RfLedger db;
    private final Executor worker;
    private final LongSupplier clock;
    private final JSONObject selected;
    private final String proof;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AlertDialog dialog;
    private final RfPlot chart;
    private final TextView measurement, history, evidence;
    private final CheckBox haptics;
    private long lastTick, lastHaptic;
    private final Runnable poll = this::read;

    SignalLocator(
            Activity activity,
            RfLedger db,
            Executor worker,
            LongSupplier clock,
            String proof,
            JSONObject selected) {
        this.activity = activity;
        this.db = db;
        this.worker = worker;
        this.clock = clock;
        this.proof = proof;
        this.selected = selected;
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(18), dp(8), dp(18), dp(8));
        String name = selected.optString("asset_name");
        if (name.isEmpty()) name = selected.optString("label");
        if (name.isEmpty()) name = selected.optString("name");
        text(
                body,
                name + " · " + selected.optString("src") + "\n" + selected.optString("addr"),
                16);
        measurement = text(body, "Reading signal…", 16);
        text(body, "RSSI history", 17);
        chart = new RfPlot(activity, "rssi", null);
        body.addView(chart, new LinearLayout.LayoutParams(-1, dp(90)));
        chart.setContentDescription("RSSI history in dBm for this exact observed identity");
        history = text(body, "", 13);
        haptics = new CheckBox(activity);
        haptics.setText("Vibrate when the signal strengthens");
        body.addView(haptics);
        text(body, "Identification evidence", 17);
        evidence = text(body, "", 14);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(body);
        dialog =
                new AlertDialog.Builder(activity)
                        .setTitle("Signal locator")
                        .setView(scroll)
                        .setPositiveButton("Done", null)
                        .create();
        dialog.setOnDismissListener(d -> main.removeCallbacks(poll));
        dialog.show();
        read();
    }

    void dismiss() {
        dialog.dismiss();
    }

    private int dp(int n) {
        return Math.round(n * activity.getResources().getDisplayMetrics().density);
    }

    private TextView text(LinearLayout body, String s, int sp) {
        TextView view = new TextView(activity);
        view.setText(s);
        view.setTextSize(sp);
        view.setTextColor(RfPlot.TEXT);
        view.setPadding(0, dp(3), 0, dp(3));
        body.addView(view);
        return view;
    }

    private boolean visible() {
        return dialog.isShowing() && !activity.isFinishing() && !activity.isDestroyed();
    }

    private void read() {
        if (!visible()) return;
        worker.execute(
                () -> {
                    long now = clock.getAsLong();
                    SignalReading reading = null;
                    try {
                        reading = SignalReading.from(db.identityHistory(selected), now);
                    } catch (Exception unavailable) {
                        /* UI reports read failures and retries. */
                    }
                    SignalReading result = reading;
                    main.post(
                            () -> {
                                if (!visible()) return;
                                if (result == null)
                                    measurement.setText("Local history unavailable.");
                                else render(result, now);
                                main.postDelayed(poll, 1000);
                            });
                });
    }

    private void render(SignalReading r, long now) {
        JSONObject latest = r.latest;
        chart.set(r.history, now, false, true, 0);
        history.setText(
                r.history.size()
                        + " samples in chart · 5 min · up to 256 samples\n"
                        + "Smoothing uses up to 5 recent samples. Trend compares two groups of 5 at"
                        + " a 4 dB threshold.");
        if (latest == null) {
            measurement.setText("Expired · waiting for another measurement.");
            haptics.setEnabled(false);
        } else {
            long t = latest.optLong("at");
            String at =
                    DateTimeFormatter.ofPattern("HH:mm:ss z", Locale.ROOT)
                            .withZone(ZoneId.systemDefault())
                            .format(Instant.ofEpochMilli(t));
            measurement.setText(
                    "Measured "
                            + latest.optInt("rssi")
                            + " dBm at "
                            + at
                            + "\n"
                            + SignalReading.freshness(t, now)
                            + "\nSmoothed "
                            + (Double.isFinite(r.smooth)
                                    ? String.format(Locale.ROOT, "%.1f dBm", r.smooth)
                                    : "unavailable")
                            + " · "
                            + r.trend());
            haptics.setEnabled(RfEvidence.recent(t, now, RfEvidence.FRESH));
            if (haptics.isEnabled()
                    && haptics.isChecked()
                    && t > lastTick
                    && r.change >= 4
                    && SystemClock.elapsedRealtime() - lastHaptic >= 2500) {
                haptics.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                lastHaptic = SystemClock.elapsedRealtime();
            }
            lastTick = t;
        }
        String info = proof;
        if (RfEvidence.BLE.equals(selected.optString("src"))) {
            info +=
                    "\nAdvertised company IDs · "
                            + (r.companies.isEmpty()
                                    ? "None recorded"
                                    : String.join(", ", r.companies))
                            + "\nService identifiers · "
                            + (r.services.isEmpty()
                                    ? "None recorded"
                                    : String.join(", ", r.services));
            JSONObject m = latest == null ? null : latest.optJSONObject("metadata");
            info +=
                    "\nConnectable · "
                            + (m == null || !m.has("connectable")
                                    ? "Unknown"
                                    : (m.optBoolean("connectable") ? "Yes" : "No"))
                            + "\nAdvertised TX power · "
                            + (m == null || !m.has("advertised_tx_dbm")
                                    ? "Unavailable"
                                    : m.optInt("advertised_tx_dbm") + " dBm");
        } else if (latest != null && latest.has("mhz"))
            info += "\nFrequency · " + latest.optInt("mhz") + " MHz";
        else if (latest != null && latest.has("snr"))
            info += "\nSNR · " + latest.optDouble("snr") + " dB";
        evidence.setText(info);
    }
}
