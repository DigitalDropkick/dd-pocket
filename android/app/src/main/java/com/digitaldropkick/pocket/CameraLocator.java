package com.digitaldropkick.pocket;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.opengl.GLSurfaceView;
import android.os.SystemClock;
import android.text.method.LinkMovementMethod;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.ar.core.ArCoreApk;
import com.google.ar.core.Config;
import com.google.ar.core.Session;
import com.google.ar.core.exceptions.CameraNotAvailableException;
import com.google.ar.core.exceptions.UnavailableException;

import org.json.JSONObject;

import java.util.Collections;
import java.util.List;

/**
 * Foreground dialog on the collecting Activity; changing view never creates a second BLE scanner.
 */
final class CameraLocator implements CameraRenderer.Display {
    private final Activity owner;
    private final JSONObject selected;
    private final LiveDetails editor;
    private final String address;
    private final android.os.Handler main =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private final StrengthFeedback feedback = new StrengthFeedback();
    private final Runnable closed;
    private final Dialog dialog;
    private final FrameLayout cameraArea;
    private final CameraMap map;
    private final TextView identity, value, age, guidance;
    private final CheckBox haptics;
    private final Button places, retry;
    private Session session;
    private GLSurfaceView surface;
    private CameraRenderer renderer;
    private boolean resumed, closing;
    private final boolean mesh;
    private MeshSignalChart overlayChart;
    private Button graphField;
    private MeshSweep sweep;
    private String field = "rssi", segment = "";
    private LinearLayout hud;
    private TextView hudReading;
    private PhonePreview preview;
    private boolean usePreview;
    private volatile int attempt;

    CameraLocator(
            Activity owner,
            JSONObject selected,
            LiveDetails editor,
            boolean vibrate,
            Runnable closed) {
        this(owner, selected, editor, vibrate, closed, false);
    }

    static CameraLocator mesh(Activity owner, Runnable closed) {
        return new CameraLocator(owner, new JSONObject(), null, false, closed, true);
    }

    private CameraLocator(
            Activity owner,
            JSONObject selected,
            LiveDetails editor,
            boolean vibrate,
            Runnable closed,
            boolean mesh) {
        this.mesh = mesh;
        this.owner = owner;
        this.selected = selected;
        this.editor = editor;
        this.closed = closed;
        address = mesh ? "receiver-link" : selected.optString("addr");
        dialog = new Dialog(owner, android.R.style.Theme_Material_NoActionBar);
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout page = new LinearLayout(owner);
        boolean wide =
                owner.getResources().getConfiguration().orientation
                        == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        page.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        page.setBackgroundColor(0xff0d1520);
        cameraArea = new FrameLayout(owner);
        cameraArea.setBackgroundColor(0xff091019);
        page.addView(
                cameraArea,
                wide
                        ? new LinearLayout.LayoutParams(0, -1, 1.3f)
                        : new LinearLayout.LayoutParams(-1, 0, 1.05f));
        map = new CameraMap(owner, this::marker);
        cameraArea.addView(map);
        TextView heading = new TextView(owner);
        if (mesh) heading.setText("LoRa · receiver trail");
        else heading.setText(R.string.camera_title);
        heading.setTextColor(Color.WHITE);
        heading.setTextSize(17);
        heading.setPadding(dp(12), dp(7), dp(12), dp(7));
        heading.setBackgroundColor(0xe5131c27);
        cameraArea.addView(
                heading, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));
        guidance = new TextView(owner);
        guidance.setTextColor(0xffc8f7e5);
        guidance.setTextSize(19);
        guidance.setPadding(dp(12), dp(7), dp(12), dp(7));
        guidance.setGravity(Gravity.CENTER);
        guidance.setBackgroundColor(0xe5192530);
        cameraArea.addView(guidance, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        if (mesh) {
            // Keep the measurement on the camera image in portrait and landscape.
            hud = new LinearLayout(owner);
            hud.setOrientation(LinearLayout.VERTICAL);
            hud.setBackgroundColor(0xd2111c26);
            hud.setPadding(dp(8), dp(2), dp(8), dp(2));
            hudReading = line(hud, "Waiting for incoming RF", 14);
            overlayChart = new MeshSignalChart(owner, field);
            hud.addView(overlayChart, -1, dp(54));
            line(hud, "5 min ago                                      now", 12);
            FrameLayout.LayoutParams inset = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
            inset.topMargin = dp(45);
            cameraArea.addView(hud, inset);
        }
        ScrollView scroll = new ScrollView(owner);
        LinearLayout panel = new LinearLayout(owner);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(12), dp(4), dp(12), dp(8));
        scroll.addView(panel);
        page.addView(
                scroll,
                wide
                        ? new LinearLayout.LayoutParams(0, -1, 1)
                        : new LinearLayout.LayoutParams(-1, 0, 1));
        page.addOnLayoutChangeListener(
                (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                    boolean landscape = right - left > bottom - top;
                    int orientation = landscape ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL;
                    if (page.getOrientation() == orientation || right <= left || bottom <= top)
                        return;
                    page.setOrientation(orientation);
                    cameraArea.setLayoutParams(
                            landscape
                                    ? new LinearLayout.LayoutParams(0, -1, 1.3f)
                                    : new LinearLayout.LayoutParams(-1, 0, 1.05f));
                    scroll.setLayoutParams(
                            landscape
                                    ? new LinearLayout.LayoutParams(0, -1, 1)
                                    : new LinearLayout.LayoutParams(-1, 0, 1));
                });
        String name = selected.optString("name");
        identity = line(panel, name.isEmpty() ? address : name + " · " + address, 16);
        value = line(panel, "Waiting for signal", 30);
        value.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        age = line(panel, "Waiting for a fresh advertisement", 16);
        LinearLayout actions = row(panel);
        if (mesh) {
            graphField =
                    button(
                            actions,
                            "Graph SNR",
                            () -> {
                                field = "rssi".equals(field) ? "snr" : "rssi";
                                hud.removeView(overlayChart);
                                overlayChart = new MeshSignalChart(owner, field);
                                hud.addView(
                                        overlayChart, 1, new LinearLayout.LayoutParams(-1, dp(54)));
                                graphField.setText(
                                        "rssi".equals(field) ? "Graph SNR" : "Graph RSSI");
                                meshReading(sweep);
                            });
        } else {
            button(
                    actions,
                    "Classify device",
                    () -> editor.classify(selected, this::refreshIdentity));
            button(
                    actions,
                    "Site baseline",
                    () -> editor.locatorSite(selected, this::refreshIdentity));
        }
        LinearLayout nav = row(panel);
        places = button(nav, "Sampled spots", this::chooseSpot);
        places.setEnabled(false);
        button(nav, "Done", this::dismiss);
        haptics = new CheckBox(owner);
        haptics.setText(R.string.locator_vibrate);
        haptics.setMinHeight(dp(48));
        haptics.setChecked(vibrate);
        haptics.setEnabled(false);
        if (!mesh) panel.addView(haptics);
        haptics.setOnCheckedChangeListener(
                (b, on) -> {
                    if (!on) feedback.update(false, Double.NaN, 0, 0, 0);
                });
        retry = button(row(panel), "Retry camera", this::start);
        retry.setVisibility(View.GONE);
        TextView notice = line(panel, "", 13);
        notice.setText(
                android.text.Html.fromHtml(
                        "Local camera tracking uses Google Play Services for AR. <a"
                                + " href=\"https://policies.google.com/privacy\">Google Privacy"
                                + " Policy</a>.",
                        android.text.Html.FROM_HTML_MODE_COMPACT));
        notice.setMovementMethod(LinkMovementMethod.getInstance());
        dialog.setContentView(page);
        dialog.setOnDismissListener(
                d -> {
                    closing = true;
                    stop();
                    closed.run();
                });
        dialog.show();
        Window win = dialog.getWindow();
        if (win != null) win.setLayout(-1, -1);
        if (mesh) meshReading(null);
        else refreshIdentity();
        start();
    }

    private int dp(int n) {
        return Math.round(n * owner.getResources().getDisplayMetrics().density);
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout r = new LinearLayout(owner);
        parent.addView(r);
        return r;
    }

    private Button button(LinearLayout r, String name, Runnable action) {
        Button b = new Button(owner);
        b.setAllCaps(false);
        b.setText(name);
        b.setMinWidth(0);
        b.setMinHeight(dp(48));
        b.setOnClickListener(v -> action.run());
        r.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
        return b;
    }

    private TextView line(LinearLayout parent, String s, int sp) {
        TextView v = new TextView(owner);
        v.setText(s);
        v.setTextSize(sp);
        v.setTextColor(0xffe3eff5);
        parent.addView(v);
        return v;
    }

    void meshReading(MeshSweep next) {
        if (!mesh || closing) return;
        sweep = next;
        String scope =
                next == null
                        ? ""
                        : next.session.optString("id")
                                + "/"
                                + next.session.optString("node")
                                + "/"
                                + next.session.optInt("segments");
        if (!scope.equals(segment)) {
            segment = scope;
            if (renderer != null && surface != null) {
                CameraRenderer target = renderer;
                surface.queueEvent(target::clearTrail);
                map.update(Collections.emptyList(), Float.NaN);
                places.setEnabled(false);
            }
        }
        String meter = next == null ? "Start a LoRa USB survey" : next.lastReading();
        identity.setText(next == null ? "No active radio sweep" : next.status());
        value.setText(meter);
        value.setTextSize(20);
        age.setText(
                "Markers show where this phone received USB deliveries. Each dot is a measured"
                    + " final-link reading.");
        String units = field.equals("rssi") ? "RSSI (dBm)" : "SNR (dB)";
        hudReading.setText(units + " · " + meter.split("\n")[0]);
        overlayChart.window(
                next == null ? Collections.emptyList() : next.plot, System.currentTimeMillis());
    }

    void delivery(MeshPulse.Delivery delivery) {
        if (!mesh
                || sweep == null
                || !sweep.session.optString("id").equals(delivery.row.optString("session"))
                || delivery.elapsedNs <= 0
                || !MeshSweep.cameraEligible(delivery.row)) return;
        sample(
                address,
                delivery.elapsedNs,
                SystemClock.elapsedRealtimeNanos(),
                delivery.row.optInt("rssi"));
    }

    private void refreshIdentity() {
        editor.locatorStatus(
                selected,
                status -> {
                    if (!closing) {
                        String name = selected.optString("name");
                        identity.setText(
                                owner.getString(
                                        R.string.camera_identity,
                                        name.isEmpty() ? "Bluetooth LE" : name,
                                        address,
                                        status));
                    }
                });
    }

    void reading(SignalReading r, long now) {
        if (closing) return;
        JSONObject latest = r.latest;
        boolean fresh = latest != null && Double.isFinite(r.smooth);
        value.setText(
                fresh ? owner.getString(R.string.locator_meter_dbm, r.smooth) : "No fresh reading");
        age.setText(
                latest == null
                        ? "Waiting for a fresh advertisement"
                        : SignalReading.freshness(latest.optLong("at"), now) + " · " + r.trend());
        haptics.setEnabled(fresh);
        if (fresh
                && feedback.update(
                        haptics.isChecked(),
                        r.smooth,
                        latest.optLong("at"),
                        now,
                        SystemClock.elapsedRealtime()))
            haptics.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
    }

    void noReading() {
        value.setText(R.string.locator_no_fresh);
        age.setText(R.string.camera_history_unavailable);
        haptics.setEnabled(false);
    }

    void sample(String addr, long time, long arrival, int dbm) {
        if (renderer == null || !resumed || !address.equalsIgnoreCase(addr)) return;
        CameraRenderer target = renderer;
        surface.queueEvent(() -> target.sample(addr, time, arrival, dbm));
    }

    boolean vibration() {
        return haptics.isChecked();
    }

    void dismiss() {
        dialog.dismiss();
    }

    private void start() {
        if (closing || renderer != null) return;
        closePreview();
        usePreview = mesh;
        int check = ++attempt;
        retry.setVisibility(View.GONE);
        guidance.setText(R.string.camera_checking);
        ArCoreApk.getInstance()
                .checkAvailabilityAsync(
                        owner,
                        availability ->
                                main.post(
                                        () -> {
                                            if (closing || check != attempt) return;
                                            if (availability
                                                    != ArCoreApk.Availability.SUPPORTED_INSTALLED) {
                                                unavailable(
                                                        availability
                                                                        == ArCoreApk.Availability
                                                                                .SUPPORTED_APK_TOO_OLD
                                                                ? "Update Google Play Services for"
                                                                        + " AR, then retry."
                                                                : availability
                                                                                == ArCoreApk
                                                                                        .Availability
                                                                                        .SUPPORTED_NOT_INSTALLED
                                                                        ? "Google Play Services for"
                                                                                + " AR is missing."
                                                                                + " Install it to"
                                                                                + " enable camera"
                                                                                + " tracking."
                                                                        : "AR tracking is"
                                                                              + " unavailable on"
                                                                              + " this device. The"
                                                                              + " signal meter is"
                                                                              + " available.");
                                                return;
                                            }
                                            open();
                                        }));
    }

    private void open() {
        if (owner.checkSelfPermission(Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            unavailable("Camera permission is required. The signal meter is available.");
            return;
        }
        try {
            session = new Session(owner);
            Config config = new Config(session);
            config.setPlaneFindingMode(Config.PlaneFindingMode.DISABLED);
            config.setLightEstimationMode(Config.LightEstimationMode.DISABLED);
            config.setCloudAnchorMode(Config.CloudAnchorMode.DISABLED);
            config.setGeospatialMode(Config.GeospatialMode.DISABLED);
            session.configure(config);
            CameraManager cm = owner.getSystemService(CameraManager.class);
            Integer clock =
                    cm.getCameraCharacteristics(session.getCameraConfig().getCameraId())
                            .get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE);
            boolean verified =
                    clock != null
                            && clock == CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME;
            session.resume();
            resumed = true;
            renderer =
                    new CameraRenderer(
                            session,
                            verified,
                            () -> owner.getWindowManager().getDefaultDisplay().getRotation(),
                            address,
                            mesh,
                            this);
            surface = new GLSurfaceView(owner);
            surface.setEGLContextClientVersion(2);
            surface.setRenderer(renderer);
            cameraArea.addView(surface, 0, new FrameLayout.LayoutParams(-1, -1));
            surface.onResume();
            guidance.setText(R.string.camera_waiting);
        } catch (UnavailableException
                | CameraNotAvailableException
                | android.hardware.camera2.CameraAccessException
                | RuntimeException
                | UnsatisfiedLinkError ex) {
            stop();
            unavailable(
                    "Camera tracking could not open ("
                            + ex.getClass().getSimpleName()
                            + "). Use the meter or retry.");
        }
    }

    private void unavailable(String reason) {
        map.update(Collections.emptyList(), Float.NaN);
        places.setEnabled(false);
        if (mesh
                && usePreview
                && preview == null
                && !closing
                && owner.checkSelfPermission(Manifest.permission.CAMERA)
                        == PackageManager.PERMISSION_GRANTED) {
            usePreview = false;
            preview = new PhonePreview(owner, guidance::setText);
            cameraArea.addView(preview, 0, new FrameLayout.LayoutParams(-1, -1));
            guidance.setText("Camera preview · spatial tracking unavailable");
        } else guidance.setText(reason);
        retry.setVisibility(View.VISIBLE);
    }

    @Override
    public void frame(List<CameraMap.Marker> markers, String text, float turn) {
        int id = attempt;
        main.post(
                () -> {
                    if (closing || id != attempt || !resumed) return;
                    map.update(markers, turn);
                    if (!text.contentEquals(guidance.getText())) guidance.setText(text);
                    places.setEnabled(!markers.isEmpty());
                });
    }

    @Override
    public void failed(String reason) {
        main.post(
                () -> {
                    if (closing || !resumed) return;
                    stop();
                    unavailable(reason);
                });
    }

    private void closePreview() {
        if (preview != null) {
            preview.close();
            cameraArea.removeView(preview);
            preview = null;
        }
    }

    private void stop() {
        closePreview();
        attempt++;
        if (surface != null) {
            surface.onPause();
            cameraArea.removeView(surface);
            surface = null;
        }
        renderer = null;
        if (session != null) {
            if (resumed) session.pause();
            Session previous = session;
            // ARCore can block while closing the camera, so release native resources off the UI
            // thread.
            new Thread(previous::close, "ddp-camera-close").start();
            session = null;
        }
        resumed = false;
    }

    private void marker(CameraMap.Marker m) {
        new AlertDialog.Builder(owner)
                .setTitle("Measured reception")
                .setMessage(m.details() + "\nMedian of up to 31 readings on the latest visit.")
                .setPositiveButton("Done", null)
                .show();
    }

    private void chooseSpot() {
        List<CameraMap.Marker> snapshot = map.markers();
        String[] names = new String[snapshot.size()];
        for (int n = 0; n < names.length; n++)
            names[n] = snapshot.get(n).details().replace('\n', ' ');
        new AlertDialog.Builder(owner)
                .setTitle("Sampled spots")
                .setItems(names, (d, i) -> marker(snapshot.get(i)))
                .setNegativeButton("Close", null)
                .show();
    }
}
