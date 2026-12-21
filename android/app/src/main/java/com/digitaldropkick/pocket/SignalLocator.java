package com.digitaldropkick.pocket;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.widget.Button;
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
    private final LiveDetails classification;
    private final String proof;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AlertDialog dialog;
    private final RfPlot chart;
    private final TextView measurement, history, evidence;
    private final CheckBox haptics;
    private final SignalMeter meter;
    private final TextView meterValue;
    private final TextView identity;
    private final StrengthFeedback feedback = new StrengthFeedback();
    private final StrengthFeedback soundChange = new StrengthFeedback();
    private android.media.ToneGenerator tone;
    private final Runnable poll = this::read;
    static final int CAMERA_PERMISSION = 419;
    private FinderWorkspace finder;
    private CameraLocator camera;
    private boolean awaitingCamera;
    private TextView cameraHelp;

    SignalLocator(
            Activity activity,
            RfLedger db,
            Executor worker,
            LongSupplier clock,
            String proof,
            JSONObject selected,
            LiveDetails classification,
            boolean startFind) {
        this.activity = activity;
        this.db = db;
        this.worker = worker;
        this.clock = clock;
        this.proof = proof;
        this.selected = selected;
        this.classification = classification;
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(18), dp(8), dp(18), dp(8));
        String name = selected.optString("name");
        if (name.isEmpty()) name = "Advertised name unavailable";
        text(
                body,
                name + " · " + selected.optString("src") + "\n" + selected.optString("addr"),
                16);
        if (!selected.optBoolean("replay_only")) {
            LinearLayout finderAction = new LinearLayout(activity);
            body.addView(finderAction);
            action(finderAction, "Open Find", this::find);
        }
        identity = text(body, "", 16);
        identity.setVisibility(
                classification == null ? android.view.View.GONE : android.view.View.VISIBLE);
        if (classification != null) {
            if ("verified".equals(selected.optString("registry_confidence")) && !selected.optString("asset_id").isEmpty()) {
                LinearLayout positions = new LinearLayout(activity);
                body.addView(positions);
                action(positions, "Equipment map", () -> EquipmentMapActivity.open(activity, selected.optString("asset_id")));
            }
            LinearLayout actions = new LinearLayout(activity);
            body.addView(actions);
            action(
                    actions,
                    "Classify device",
                    () -> classification.classify(selected, this::refreshIdentity));
            action(
                    actions,
                    "Site baseline",
                    () -> classification.locatorSite(selected, this::refreshIdentity));
        }
        if (classification != null
                && activity instanceof AwarenessActivity
                && RfEvidence.BLE.equals(selected.optString("src"))) {
            LinearLayout cameras = new LinearLayout(activity);
            body.addView(cameras);
            action(cameras, "Camera locator", this::requestCamera);
            cameraHelp = text(body, "Experimental · sampled receiver positions only. Walk between measured spots.", 14);
        }
        meterValue = text(body, activity.getString(R.string.locator_no_fresh), 27);
        meterValue.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
        meter = new SignalMeter(activity, selected.optString("src"));
        body.addView(meter, new LinearLayout.LayoutParams(-1, dp(44)));
        LinearLayout scale = new LinearLayout(activity);
        body.addView(scale);
        TextView weak =
                text(scale, activity.getString(R.string.locator_weak, SignalMeter.WEAK), 14);
        TextView strong =
                text(scale, activity.getString(R.string.locator_strong, SignalMeter.STRONG), 14);
        weak.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        strong.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        strong.setGravity(Gravity.END);
        text(body, activity.getString(R.string.locator_reception), 14);
        haptics = new CheckBox(activity);
        haptics.setText(R.string.locator_vibrate);
        haptics.setMinHeight(dp(48));
        haptics.setOnCheckedChangeListener(
                (button, on) -> {
                    if (!on) feedback.update(false, Double.NaN, 0, 0, 0);
                });
        body.addView(haptics);
        CheckBox audible = new CheckBox(activity);
        audible.setText(R.string.locator_tone);
        audible.setOnCheckedChangeListener(
                (b, on) -> {
                    if (tone != null) {
                        tone.release();
                        tone = null;
                    }
                    if (on)
                        try {
                            tone =
                                    new android.media.ToneGenerator(
                                            android.media.AudioManager.STREAM_MUSIC, 35);
                        } catch (RuntimeException unavailable) {
                            b.setChecked(false);
                        }
                });
        body.addView(audible);
        measurement = text(body, "Reading signal…", 16);
        text(body, "RSSI history", 17);
        chart = new RfPlot(activity, "rssi", null);
        body.addView(chart, new LinearLayout.LayoutParams(-1, dp(90)));
        chart.setContentDescription("RSSI history in dBm for this exact observed identity");
        history = text(body, "", 13);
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
        dialog.setOnDismissListener(
                d -> {
                    awaitingCamera = false;
                    if (finder != null) finder.dismiss();
                    closeCamera();
                    if (tone != null) {
                        tone.release();
                        tone = null;
                    }
                    main.removeCallbacks(poll);
                });
        if (startFind) find();
        else {
            dialog.show();
            refreshIdentity();
            read();
        }
    }

    void find() {
        if (finder != null) finder.dismiss();
        closeCamera();
        main.removeCallbacks(poll);
        finder = new FinderWorkspace(activity, db, worker, selected, null, 0, 0, 0);
        finder.onClosed =
                () -> {
                    if (visible()) {
                        main.removeCallbacks(poll);
                        main.post(poll);
                    }
                };
    }

    private void requestCamera() {
        if (activity.checkSelfPermission(android.Manifest.permission.CAMERA)
                == android.content.pm.PackageManager.PERMISSION_GRANTED) openCamera();
        else {
            awaitingCamera = true;
            activity.requestPermissions(
                    new String[] {android.Manifest.permission.CAMERA}, CAMERA_PERMISSION);
        }
    }

    void cameraPermission(boolean granted) {
        if (!awaitingCamera || !visible()) return;
        awaitingCamera = false;
        if (granted) openCamera();
        else cameraHelp.setText(R.string.camera_denied);
    }

    private void openCamera() {
        if (camera != null || !visible()) return;
        camera =
                new CameraLocator(
                        activity,
                        selected,
                        classification,
                        haptics.isChecked(),
                        () -> {
                            if (camera != null) haptics.setChecked(camera.vibration());
                            camera = null;
                            refreshIdentity();
                        });
    }

    void closeCamera() {
        if (camera != null) camera.dismiss();
    }

    void advertisement(String address, long measuredNanos, long arrivedNanos, int dbm) {
        if (camera != null) camera.sample(address, measuredNanos, arrivedNanos, dbm);
    }

    private void action(LinearLayout row, String label, Runnable open) {
        Button button = new Button(activity);
        button.setText(label);
        button.setAllCaps(false);
        button.setMinWidth(0);
        button.setMinimumHeight(dp(48));
        button.setOnClickListener(v -> open.run());
        row.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
    }

    private void refreshIdentity() {
        if (classification != null && visible())
            classification.locatorStatus(
                    selected,
                    status -> {
                        if (visible()) identity.setText(status);
                    });
    }

    void dismiss() {
        if (finder != null) {
            finder.onClosed = null;
            finder.dismiss();
        }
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
        return dialog.isShowing()
                && (finder == null || !finder.showing())
                && !activity.isFinishing()
                && !activity.isDestroyed();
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
                                if (result == null) {
                                    clearMeter();
                                    measurement.setText("Local history unavailable.");
                                    if (camera != null) camera.noReading();
                                } else render(result, now);
                                main.postDelayed(poll, 1000);
                            });
                });
    }

    private void clearMeter() {
        meter.setReading(Double.NaN);
        meterValue.setText(R.string.locator_no_fresh);
        haptics.setEnabled(false);
    }

    private void render(SignalReading r, long now) {
        if (camera != null) camera.reading(r, now);
        JSONObject latest = r.latest;
        chart.set(r.history, now, false, true, 0);
        history.setText(
                r.history.size()
                        + " samples in chart · 5 min · up to 256 samples\n"
                        + "Smoothing uses up to 5 recent samples. Trend compares two groups of 5 at"
                        + " a 4 dB threshold.");
        if (!r.history.isEmpty())
            history.append(
                    String.format(
                            Locale.ROOT,
                            "\nWindow min %.0f · max %.0f · mean %.1f dBm · spread %.0f dB",
                            r.minimum,
                            r.maximum,
                            r.sum / r.history.size(),
                            r.maximum - r.minimum));
        if (latest != null && SignalTrend.fresh(latest)) {
            SignalTrend trend=new SignalTrend(latest,r.broadcasts,now,
                    SignalReviewActivity.seconds(activity,latest.optString("src")),java.util.Collections.emptyList());
            history.append("\nRolling signal · "+trend.summary(now));
        }
        if (latest == null) {
            measurement.setText("Expired · waiting for another measurement.");
            clearMeter();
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
                            + SignalReading.freshness(selected.optString("src"), t, now)
                            + "\nSmoothed "
                            + (Double.isFinite(r.smooth)
                                    ? String.format(Locale.ROOT, "%.1f dBm", r.smooth)
                                    : "unavailable")
                            + " · "
                            + r.trend());
            boolean fresh =
                    RfEvidence.recent(t, now, RfEvidence.freshFor(selected.optString("src")))
                            && Double.isFinite(r.smooth);
            if (fresh) {
                meter.setReading(r.smooth);
                meterValue.setText(activity.getString(R.string.locator_meter_dbm, r.smooth));
                haptics.setEnabled(true);
                if (soundChange.update(
                                tone != null && camera == null,
                                r.smooth,
                                t,
                                now,
                                SystemClock.elapsedRealtime())
                        && tone != null)
                    tone.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 65);
                if (feedback.update(
                        camera == null && haptics.isChecked(),
                        r.smooth,
                        t,
                        now,
                        SystemClock.elapsedRealtime()))
                    haptics.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            } else clearMeter();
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
