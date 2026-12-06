package com.digitaldropkick.pocket;

import android.os.SystemClock;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.*;

/** A foreground, read-only inventory of managed Wi-Fi BSSIDs; saved surveys stay in the ledger. */
final class WifiInventory {
    private final CommandActivity app;
    private final Map<String, JSONObject> accessPoints = new HashMap<>();
    private ManagedWifi scanner;
    private TextView status;
    private LinearLayout list;
    private String lastList = "";
    private long nextRequest;
    private int page;
    private String signature = "", message = "";
    private boolean visible;

    WifiInventory(CommandActivity app) {
        this.app = app;
    }

    void mount() {
        visible = true;
        app.ui.section("Nearby Wi-Fi access points");
        LinearLayout box = app.ui.card();
        status = app.ui.label(box, "Checking managed Wi-Fi", 14, RfPlot.DIM);
        app.ui.actions(
                box,
                "Refresh Wi-Fi",
                () -> {
                    if (scanner != null) scanner.request();
                    update(EnvironmentEngine.get(app).latest);
                },
                "Wi-Fi permissions",
                () -> {
                    if (app.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                            != android.content.pm.PackageManager.PERMISSION_GRANTED)
                        app.requestPermissions(
                                new String[] {
                                    android.Manifest.permission.ACCESS_COARSE_LOCATION,
                                    android.Manifest.permission.ACCESS_FINE_LOCATION
                                },
                                423);
                    else
                        app.startActivity(
                                new android.content.Intent(
                                        android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS));
                });
        list = new LinearLayout(app);
        list.setOrientation(LinearLayout.VERTICAL);
        box.addView(list);
        lastList = "";
        update(EnvironmentEngine.get(app).latest);
    }

    void stop() {
        visible = false;
        closeScanner();
        status = null;
        list = null;
        accessPoints.clear();
        page = 0;
    }

    void update(EnvironmentState state) {
        if (!visible || !app.visible || status == null) return;
        long now = System.currentTimeMillis();
        JSONObject monitor = state == null ? null : state.health.optJSONObject("beacon-stream");
        boolean nativeCapture =
                monitor != null
                        && Arrays.asList("listening", "restoring")
                                .contains(monitor.optString("state"))
                        && RfEvidence.recent(monitor.optLong("heartbeat"), now, 10000);
        boolean recording =
                FieldCaptureService.observing
                        && app.getSharedPreferences(FieldCaptureService.PREF, 0)
                                        .getLong("end/" + RfEvidence.WIFI, 0)
                                > SystemClock.elapsedRealtime();
        if (nativeCapture || recording || state == null) {
            closeScanner();
            message =
                    nativeCapture
                            ? "Managed discovery paused during native capture"
                            : recording
                                    ? "Following the managed Wi-Fi recorder"
                                    : "Checking receiver state";
        } else if (scanner == null) {
            scanner =
                    new ManagedWifi(
                            app,
                            "inventory-" + UUID.randomUUID(),
                            row -> {
                                observe(row);
                                EnvironmentEngine.get(app).offer(row);
                            });
            scanner.open();
            nextRequest = 0;
        }
        if (scanner != null) {
            long elapsed = SystemClock.elapsedRealtime();
            if (elapsed >= nextRequest && scanner.prerequisite().isEmpty()) {
                nextRequest = elapsed + ManagedWifi.SURVEY_INTERVAL;
                scanner.request();
            }
            message = scanner.health();
        }
        if (state != null)
            for (JSONObject r : state.measurements)
                if (RfEvidence.WIFI.equals(r.optString("src"))) observe(r);
        accessPoints
                .values()
                .removeIf(r -> !RfEvidence.recent(r.optLong("at"), now, RfEvidence.WINDOW));
        List<JSONObject> shown = new ArrayList<>();
        String term = app.panel.query.toLowerCase(Locale.ROOT);
        for (JSONObject r : accessPoints.values())
            if ((r.optString("addr") + " " + r.optString("name") + " " + r.optString("asset_name"))
                    .toLowerCase(Locale.ROOT)
                    .contains(term)) shown.add(r);
        shown.sort(
                Comparator.<JSONObject>comparingLong(r -> r.optLong("at"))
                        .reversed()
                        .thenComparing(r -> r.optString("addr")));
        if (!signature.equals(term)) {
            page = 0;
            signature = term;
        }
        int pages = Math.max(1, (shown.size() + 9) / 10);
        page = Math.min(page, pages - 1);
        String health = shown.size() + " nearby BSSIDs · latest 5 minutes · " + message;
        if (!health.contentEquals(status.getText())) status.setText(health);
        List<JSONObject> chunk = shown.subList(page * 10, Math.min(shown.size(), (page + 1) * 10));
        String key = page + "/" + pages + "/" + now / 5000;
        for (JSONObject row : chunk)
            key +=
                    "|"
                            + row.optString("addr")
                            + row.optLong("at")
                            + row.optString("class")
                            + row.optString("asset_name")
                            + row.optString("name");
        if (key.equals(lastList)) return;
        lastList = key;
        list.removeAllViews();
        for (JSONObject r : chunk) {
            long time = r.optLong("at");
            String name = r.optString("asset_name", r.optString("name"));
            String stateLabel =
                    !"platform_update".equals(r.optString("class"))
                            ? "Android cached"
                            : RfEvidence.recent(time, now, RfEvidence.freshFor(RfEvidence.WIFI))
                                    ? "Measured"
                                    : "Aged measurement";
            String frequency = r.has("mhz") ? r.optInt("mhz") + " MHz" : "Frequency unavailable";
            String strength = r.has("rssi") ? r.optInt("rssi") + " dBm" : "RSSI unavailable";
            String details =
                    stateLabel
                            + " · "
                            + r.optString("addr").toUpperCase(Locale.ROOT)
                            + "\n"
                            + frequency
                            + " · "
                            + strength
                            + " · "
                            + (now - time) / 1000
                            + " s ago";
            app.ui.entry(
                    list,
                    name.isEmpty() ? "SSID unavailable" : name,
                    details,
                    RfPlot.CYAN,
                    () ->
                            app.dialog(
                                    "Wi-Fi observation",
                                    details
                                            + "\nMeasured "
                                            + app.at(time)
                                            + "\n"
                                            + r.optString(
                                                    "capabilities", "Capabilities unavailable")));
        }
        if (shown.isEmpty())
            app.ui.label(
                    list,
                    "Waiting for a matching access point or a platform scan.",
                    14,
                    RfPlot.DIM);
        if (pages > 1)
            app.ui.actions(
                    list,
                    page == 0 ? null : "Previous APs",
                    () -> {
                        page--;
                        update(EnvironmentEngine.get(app).latest);
                    },
                    page + 1 >= pages ? null : "More APs",
                    () -> {
                        page++;
                        update(EnvironmentEngine.get(app).latest);
                    });
    }

    private void observe(JSONObject row) {
        String key = row.optString("addr").toUpperCase(Locale.ROOT);
        if (key.isEmpty()) return;
        JSONObject old = accessPoints.get(key);
        if (old == null
                || row.optLong("at") > old.optLong("at")
                || (row.optLong("at") == old.optLong("at")
                        && "platform_update".equals(row.optString("class"))))
            accessPoints.put(key, row);
    }

    private void closeScanner() {
        if (scanner != null) {
            scanner.close();
            scanner = null;
        }
    }
}
