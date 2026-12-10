package com.digitaldropkick.pocket;

import android.Manifest;
import android.app.*;
import android.bluetooth.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.hardware.usb.*;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.view.*;
import android.widget.*;

import org.json.*;

import java.util.*;

final class FieldPanel {
    final CommandActivity a;
    String query = "", source = "";
    int page;
    JSONArray inventory = new JSONArray(), jobs = new JSONArray();
    String census = "";
    final WifiInventory wifiInventory;
    private RecordingPanel recordingPanel;
    private TextView homeCount, homeSite, homeStatus;

    void environment(EnvironmentState s) {
        if (homeCount == null) return;
        if (recordingPanel != null) recordingPanel.update(s);
        if (s == null) {
            homeCount.setText("Waiting for receiver state");
            homeSite.setText("");
            homeStatus.setText(EnvironmentEngine.get(a).diagnosticError());
            return;
        }
        homeCount.setText(
                s.observed.size()
                        + " current identities · "
                        + s.verified.size()
                        + " verified assets"
                        + (s.reviewNew.isEmpty() ? "" : "\n" + s.reviewNew.size() + " new to review"));
        int observed = s.expected - s.missing.size() - s.insufficient.size();
        homeSite.setText(
                s.site
                        + " · "
                        + observed
                        + " / "
                        + s.expected
                        + " expected seen"
                        + " · "
                        + s.insufficient.size()
                        + " lack coverage");
        StringJoiner counts = new StringJoiner("  ·  ");
        for (String src : RfEvidence.SOURCES)
            counts.add(src + " " + s.bySource.getOrDefault(src, 0));
        homeStatus.setText(counts + "\n" + s.gps + " · sequence " + s.sequence);
    }

    FieldPanel(CommandActivity a) {
        this.a = a;
        wifiInventory = new WifiInventory(a);
    }

    private TextView receiverHealth,rootHealth;
    private TextView homeBattery,homeRuntime;
    private HomeRootSurvey homeRoot;
    void refreshHomeSurveys() {
        if(receiverHealth!=null) receiverHealth.setText(HomeReceiver.status(a,a.session()));
        if(homeRoot!=null && rootHealth!=null) rootHealth.setText(homeRoot.update());
    }
    void home() {
        CommandUi u = a.ui;
        if (!a.demo) {
            LinearLayout quick=u.card();
            u.label(quick,"Field surveys",20,RfPlot.TEXT);
            Spinner receiverDuration=spinner(quick,"LoRa + GPS duration",HomeReceiver.LABELS,a.pref.getInt("receiver-duration",2));
            u.actions(quick,"Start LoRa + GPS",()->{HomeReceiver.start(a,receiverDuration.getSelectedItemPosition());refreshHomeSurveys();},
                    "Stop and save LoRa",()->{
                        JSONObject s=a.session();
                        if(s!=null && s.isNull("ended")) a.startService(new Intent(a,ReceiverService.class).setAction("stop").putExtra("sid",s.optString("id")));
                        else {HomeReceiver.finish(a,"No receiver survey running.");refreshHomeSurveys();}
                    });
            receiverHealth=u.label(quick,HomeReceiver.status(a,a.session()),14,RfPlot.DIM);
            Spinner rootDuration=spinner(quick,"Root Wi-Fi listening time",HomeRootSurvey.plans(),a.pref.getInt("home-root-time",0));
            homeRoot=new HomeRootSurvey(a);
            u.label(quick,"Passive beacons · phone-only recovery",14,RfPlot.DIM);
            u.actions(quick,"Start Root Wi-Fi survey",()->homeRoot.begin(rootDuration.getSelectedItemPosition()),
                    "Stop and restore Wi-Fi",homeRoot::stop);
            rootHealth=u.label(quick,homeRoot.update(),14,RfPlot.DIM);
            u.actions(quick,"Root Wi-Fi preflight",a::prepareRootWifi,null,null);
            LinearLayout environment = u.card();
            Runnable openOverview = () -> a.startActivity(new Intent(a, AwarenessActivity.class)
                    .putExtra("overview", true));
            u.clickable(environment, openOverview);
            TextView heading = u.label(environment, "Environmental overview", 20, RfPlot.TEXT);
            u.clickable(heading, openOverview);
            homeCount = u.label(environment, "", 22, RfPlot.TEXT);
            homeSite = u.label(environment, "", 14, RfPlot.DIM);
            homeStatus = u.mono(environment, "", 13, RfPlot.CYAN);

            LinearLayout cycleRow=u.row(environment);
            u.margin(cycleRow,6);
            TextView cycle=u.button(cycleRow,"Start collection cycle",RfPlot.CYAN,
                    ()->RoundControls.openFrom(a,new PocketUi(a,u)));
            RoundControls.labelShortcut(a,cycle);
            u.button(cycleRow,"Operator context",RfPlot.TEXT,()->OperatorContextActivity.open(a));
            u.button(u.row(environment),"Guided Home test",RfPlot.CYAN,
                    ()->a.startActivity(new Intent(a,HomeTrialActivity.class)));
            u.actions(
                    environment,
                    "Open overview",
                    openOverview,
                    "Around me · radar",
                    () -> a.go("Live"));
            u.actions(environment, "Live readings",
                    () -> a.startActivity(new Intent(a, AwarenessActivity.class).putExtra("readings", true)),
                    "Saved results", () -> a.savedResults("all"));
            u.actions(environment,"Locations / Baselines",()->LocationActivity.open(a),"Equipment map",()->EquipmentMapActivity.open(a,""));
            u.actions(environment, "Asset coverage", () -> a.startActivity(new Intent(a, InventoryCoverage.class)),
                    "Export time window", () -> a.startActivity(new Intent(a, AnalysisExportActivity.class)
                    .putExtra("period", true)));
            recordingPanel = new RecordingPanel(a, u.body, false);
            environment(EnvironmentEngine.get(a).latest);
        }
        if (!a.demo)
            u.actions(
                    u.body,
                    "Baseline Manager",
                    () -> BaselineManager.open(a),
                    "Mesh workspace",
                    () -> MeshWorkspace.open(a));
        u.section("Capture");
        LinearLayout capture = u.card();
        u.actions(
                capture,
                "Bluetooth LE",
                () -> android(RfEvidence.BLE),
                "Managed Wi-Fi",
                () -> android(RfEvidence.WIFI));
        u.actions(capture, a.demo ? "Root Wi-Fi preflight" : null, a::prepareRootWifi,
                "LoRa USB", () -> receiver(false));
        u.actions(
                capture,
                "GPS route",
                () -> receiver(true),
                "Bluetooth Classic",
                () -> android(PhoneBluetooth.CLASSIC));
        u.actions(
                capture, "BLE + Wi-Fi", a.controls::androidSession, "BLE report", a::openBleReport);
        if (a.demo) u.actions(u.body, "Saved results", () -> a.savedResults("all"), "Export all", a::exportAll);
        else u.actions(u.body, "Export all", a::exportAll, "Analysis export",
                () -> a.startActivity(new Intent(a, AnalysisExportActivity.class)));
        u.actions(
                u.body,
                "Replay a session",
                () -> SessionReplay.choose(a, a.db, a.worker),
                "Take snapshot",
                a::snapshot);
        LinearLayout c = u.card();
        u.actions(
                c,
                "Start passive monitoring",
                () -> {
                    if (a.demo) {
                        a.notice("Training view · use the field build for passive monitoring.");
                        return;
                    }
                    a.startActivity(
                            new Intent(a, AwarenessActivity.class).putExtra("passive_only", true));
                },
                "Known equipment",
                () -> {
                    if (a.demo) {
                        a.notice("Training view · the personal registry is isolated.");
                        return;
                    }
                    a.startActivity(new Intent(a, RegistryActivity.class));
                });
        if (a.demo) {
            u.mono(c, "FIELD INSTRUMENT", 13, RfPlot.GREEN);
            for (String s : new String[] {RfEvidence.BLE, RfEvidence.WIFI, RfEvidence.LORA}) {
            JSONObject h = a.health.optJSONObject(s);
            String observed = "Awaiting measured observation";
            for (JSONObject row : a.rows)
                if (s.equals(row.optString("src")) && RfEvidence.localRf(row)) {
                    observed = "Last measurement " + a.age(row.optLong("at"));
                    break;
                }
            u.entry(
                    c,
                    s + " · " + a.state(s),
                    observed,
                    RfPlot.color(s),
                    () -> {
                        if (s.equals(RfEvidence.LORA)) a.go("LoRa survey");
                        else scope(s);
                    });
            }
        }
        u.actions(
                u.body,
                "Start / stop surveys",
                () -> a.go("Surveys"),
                "Live signals",
                () -> a.go("Live"));
        u.actions(u.body, "Receiver map", () -> a.go("Map"), "System health", () -> a.go("System"));
        LinearLayout power = u.card();
        homeBattery=u.label(power,"",16,RfPlot.TEXT);
        homeRuntime=u.label(power,"",13,RfPlot.DIM);
        refreshHomePower();
    }

    void refreshHomePower() {
        if(homeBattery==null || homeRuntime==null)return;
        Intent b = a.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int pct = FieldPower.level(b);
        homeBattery.setText((pct < 0 ? "—" : pct + "%")
                        + " handset battery · "
                        + (b != null && b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                                ? "external power"
                                : "on battery"));
        homeBattery.setTextColor(FieldPower.low(b) ? RfPlot.AMBER : RfPlot.TEXT);
        homeRuntime.setText(FieldPower.runtime(b, a.getSystemService(BatteryManager.class))
                        + "\n"
                        + FieldPower.thermal(a.getSystemService(PowerManager.class)));
    }

    void scope(String src) {
        a.filter = src;
        a.go("Live");
    }

    void surveys() {
        CommandUi u = a.ui;
        LinearLayout c = u.card();
        u.entry(
                c,
                "Bluetooth LE",
                sourceLine(RfEvidence.BLE),
                RfPlot.VIOLET,
                () -> android(RfEvidence.BLE));
        u.entry(
                c,
                "Managed Wi-Fi",
                sourceLine(RfEvidence.WIFI),
                RfPlot.CYAN,
                () -> android(RfEvidence.WIFI));
        u.entry(
                c,
                "LoRa / Meshtastic",
                "Android USB · DDM1 · optional receiver GPS",
                RfPlot.GREEN,
                () -> a.go("LoRa survey"));
        u.entry(
                c,
                "GPS route only",
                "Record the handset position independently",
                RfPlot.GREEN,
                () -> receiver(true));
        u.entry(
                c,
                "Bluetooth Classic",
                "Operator-requested discovery · one bounded inquiry",
                RfPlot.VIOLET,
                () -> android(PhoneBluetooth.CLASSIC));
        u.actions(
                u.body,
                "Instrument controls",
                () -> a.go("Radios"),
                "Survey history",
                () -> a.go("Evidence"));
        u.entry(
                u.card(),
                "Root Wi-Fi survey",
                "Check readiness, observe beacons, restore Wi-Fi and open saved results",
                RfPlot.CYAN,
                a::openAdvancedWifi);
        u.entry(
                u.card(),
                "Saved results",
                "All recorded radios and PCAP analysis",
                RfPlot.CYAN,
                () -> a.savedResults("all"));
    }

    String sourceLine(String src) {
        JSONObject h = a.health.optJSONObject(src);
        return a.state(src) + (h == null ? "" : " · " + h.optString("detail"));
    }

    boolean perms(String... permissions) {
        ArrayList<String> missing = new ArrayList<>();
        for (String p : permissions)
            if (a.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) missing.add(p);
        if (missing.isEmpty()) return true;
        a.requestPermissions(missing.toArray(new String[0]), 74);
        a.notice("Review Android permissions, then start the survey.");
        return false;
    }

    void android(String src) {
        if (a.demo) {
            a.notice("Simulated review · hardware controls disabled.");
            return;
        }
        boolean active =
                a.getSharedPreferences(FieldCaptureService.PREF, 0).getLong("end/" + src, 0)
                        > SystemClock.elapsedRealtime();
        if (active) {
            new AlertDialog.Builder(a)
                    .setTitle("Stop and save " + src + "?")
                    .setNegativeButton("Keep collecting", null)
                    .setPositiveButton(
                            "Stop and save",
                            (d, w) ->
                                    a.startService(
                                            new Intent(a, FieldCaptureService.class)
                                                    .setAction("stopSource")
                                                    .putExtra("source", src)))
                    .show();
            return;
        }
        boolean classic = src.equals(PhoneBluetooth.CLASSIC), wifi = src.equals(RfEvidence.WIFI);
        ArrayList<String> ps =
                new ArrayList<>(
                        Arrays.asList(
                                Manifest.permission.ACCESS_COARSE_LOCATION,
                                Manifest.permission.ACCESS_FINE_LOCATION));
        if (!wifi) {
            ps.add(Manifest.permission.BLUETOOTH_SCAN);
            ps.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        if (!perms(ps.toArray(new String[0]))) return;
        SharedPreferences runtime = a.getSharedPreferences(FieldCaptureService.PREF, 0);
        if (!wifi
                && runtime.getLong("end/" + (classic ? RfEvidence.BLE : PhoneBluetooth.CLASSIC), 0)
                        > SystemClock.elapsedRealtime()) {
            a.notice("Finish the current Bluetooth session before changing discovery mode.");
            return;
        }
        if (classic
                && !PhoneBluetooth.panClear(
                        a, a.getSystemService(BluetoothManager.class).getAdapter())) {
            a.notice(
                    "Classic discovery unavailable while a Bluetooth transport or profile is active"
                            + " or unknown.");
            return;
        }
        int[] secs = classic ? new int[] {30} : new int[] {30, 120, 300, 900, 1800, 3600};
        String[] labels =
                classic
                        ? new String[] {"One inquiry · up to 30 seconds"}
                        : new String[] {
                            "30 seconds",
                            "2 minutes",
                            "5 minutes",
                            "15 minutes",
                            "30 minutes",
                            "1 hour"
                        };
        LinearLayout form = form();
        Spinner duration =
                spinner(
                        form,
                        "Duration",
                        labels,
                        classic ? 0 : a.pref.getInt("duration/" + src, 1));
        SurveyLocation location=new SurveyLocation(a,form);
        a.ui.label(
                form,
                classic
                        ? "Confirm that your Bluetooth PAN and other Bluetooth connections are"
                                + " idle. Active discovery can interrupt them."
                        : wifi
                                ? "Listens for Android scan updates. Existing scan cache retains"
                                        + " its original time."
                                : "Logs advertisements and phone pairing events. Screen-off"
                                        + " coverage depends on Android delivering supported"
                                        + " advertising data types.",
                14,
                RfPlot.DIM);
        new AlertDialog.Builder(a)
                .setTitle(src + " survey")
                .setView(RegistryForms.scroll(a, form))
                .setNegativeButton("Cancel", null)
                .setPositiveButton(
                        classic ? "PAN idle · discover" : "Start collection",
                        (d, w) -> {
                            int k = duration.getSelectedItemPosition();
                            a.pref.edit().putInt("duration/" + src, k).apply();
                            try {
                                a.startForegroundService(
                                        new Intent(a, FieldCaptureService.class)
                                                .setAction("observe").putExtra("locationChoice",location.token())
                                                .putExtra("seconds", secs[k])
                                                .putExtra("ble", src.equals(RfEvidence.BLE))
                                                .putExtra("wifi", wifi)
                                                .putExtra("classic", classic));
                                a.notice("Collection requested · waiting for scanner evidence.");
                            } catch (RuntimeException e) {
                                a.notice("Android declined this foreground session.");
                            }
                        })
                .show();
    }

    LinearLayout form() {
        LinearLayout v = new LinearLayout(a);
        v.setOrientation(LinearLayout.VERTICAL);
        a.ui.pad(v, 20, 6, 20, 6);
        return v;
    }

    Spinner spinner(LinearLayout f, String label, String[] options, int selected) {
        a.ui.label(f, label, 14, RfPlot.DIM);
        Spinner s = new Spinner(a);
        s.setContentDescription(label);
        s.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, options));
        s.setSelection(Math.max(0, Math.min(options.length - 1, selected)));
        f.addView(s);
        return s;
    }

    void grant(UsbDevice d) {
        UsbManager usb = a.getSystemService(UsbManager.class);
        if (d == null || usb.hasPermission(d)) return;
        PendingIntent pi =
                PendingIntent.getBroadcast(
                        a,
                        d.getDeviceId(),
                        new Intent(a, UsbGrant.class)
                                .setAction("com.digitaldropkick.pocket.USB_PERMISSION"),
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        usb.requestPermission(d, pi);
    }

    void receiver(boolean gpsOnly) {
        if (a.demo) {
            a.controls.legacyLora();
            return;
        }
        JSONObject current = a.session();
        if (current != null
                && current.isNull("ended")
                && RfEvidence.recent(
                        RfEvidence.ms(current, "heartbeat"), System.currentTimeMillis(), 30000)) {
            a.go("LoRa survey");
            a.notice("A receiver survey is active. Its controls are here.");
            return;
        }
        LinearLayout v = form();
        List<UsbDevice> devices = ReceiverService.radios(a.getSystemService(UsbManager.class));
        String[] names = new String[Math.max(1, devices.size())];
        for (int k = 0; k < devices.size(); k++)
            names[k] = "DDM1 · Android USB device " + devices.get(k).getDeviceId();
        if (devices.isEmpty()) names[0] = "Wait for supported DDM1";
        Spinner radio = gpsOnly ? null : spinner(v, "Receiver", names, 0);
        String[] lengths = {
            "30 seconds", "2 minutes", "5 minutes", "15 minutes", "30 minutes", "1 hour"
        };
        int[] sec = {30, 120, 300, 900, 1800, 3600};
        Spinner duration =
                spinner(v, "Bounded duration", lengths, a.pref.getInt("receiver-duration", 2));
        EditText antenna = new EditText(a);
        antenna.setSingleLine();
        antenna.setContentDescription("Antenna label");
        antenna.setText(a.pref.getString("receiver-antenna", "mobile"));
        if (!gpsOnly) {
            a.ui.label(v, "Antenna / setup label", 14, RfPlot.DIM);
            v.addView(antenna);
        }
        CheckBox gps = new CheckBox(a);
        gps.setText("Record this receiver’s GPS");
        gps.setChecked(gpsOnly);
        gps.setEnabled(!gpsOnly);
        v.addView(gps);
        new AlertDialog.Builder(a)
                .setTitle(gpsOnly ? "Independent GPS survey" : "New LoRa survey")
                .setView(RegistryForms.scroll(a, v))
                .setNegativeButton("Cancel", null)
                .setPositiveButton(
                        "Start survey",
                        (d, w) -> {
                            String label = antenna.getText().toString().trim();
                            if (!label.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,39}")) {
                                a.notice(
                                        "Use a 1–40 character antenna label with letters, digits,"
                                                + " hyphens or underscores.");
                                return;
                            }
                            if (gps.isChecked()
                                    && !perms(
                                            Manifest.permission.ACCESS_COARSE_LOCATION,
                                            Manifest.permission.ACCESS_FINE_LOCATION)) return;
                            UsbDevice selected =
                                    radio == null || devices.isEmpty()
                                            ? null
                                            : devices.get(radio.getSelectedItemPosition());
                            int n = duration.getSelectedItemPosition();
                            a.pref.edit()
                                    .putInt("receiver-duration", n)
                                    .putString("receiver-antenna", label)
                                    .apply();
                            try {
                                grant(selected);
                                a.startForegroundService(
                                        new Intent(a, ReceiverService.class)
                                                .setAction("start")
                                                .putExtra("radio", !gpsOnly)
                                                .putExtra("gps", gps.isChecked())
                                                .putExtra("seconds", sec[n])
                                                .putExtra("antenna", label)
                                                .putExtra(
                                                        "device",
                                                        selected == null
                                                                ? -1
                                                                : selected.getDeviceId()));
                                a.go("LoRa survey");
                                if (!gpsOnly) MeshWorkspace.open(a);
                            } catch (RuntimeException e) {
                                a.notice("Android declined the receiver or USB grant.");
                            }
                        })
                .show();
    }

    void receiverAction(String op, JSONObject s) {
        if (!s.optBoolean("native")) {
            a.controls.command(op, s.optString("id"));
            return;
        }
        new AlertDialog.Builder(a)
                .setTitle(op + " receiver survey?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton(
                        "Confirm",
                        (d, w) -> {
                            Intent i =
                                    new Intent(a, ReceiverService.class)
                                            .setAction(op)
                                            .putExtra("sid", s.optString("id"));
                            if (op.equals("authorize")) {
                                List<UsbDevice> devices =
                                        ReceiverService.radios(
                                                a.getSystemService(UsbManager.class));
                                if (devices.size() != 1) {
                                    a.notice(
                                            "Attach exactly one supported receiver to renew its"
                                                    + " grant.");
                                    return;
                                }
                                grant(devices.get(0));
                                i.putExtra("device", devices.get(0).getDeviceId());
                            }
                            a.startService(i);
                        })
                .show();
    }

    void inventory() {
        if (!a.demo)
            a.ui.actions(a.ui.body, "Baseline Manager", () -> BaselineManager.open(a), null, null);
        CommandUi u = a.ui;
        LinearLayout c = u.card();
        if (!a.demo)
            u.entry(
                    c,
                    "Network evidence",
                    "Compare saved AP clients and Wi-Fi signal reviews",
                    RfPlot.CYAN,
                    () -> a.startActivity(new Intent(a, NetworkReviewActivity.class)));
        u.actions(
                c,
                query.isEmpty() ? "Search inventory" : query,
                () -> {
                    EditText e = new EditText(a);
                    e.setSingleLine();
                    e.setText(query);
                    e.setHint("Name, address or equipment label");
                    new AlertDialog.Builder(a)
                            .setTitle("Search local inventory")
                            .setView(e)
                            .setPositiveButton(
                                    "Search",
                                    (d, w) -> {
                                        query = RfEvidence.bounded(e.getText().toString());
                                        page = 0;
                                        a.refresh();
                                    })
                            .setNegativeButton("Cancel", null)
                            .show();
                },
                source.isEmpty() ? "All sources" : source,
                () -> {
                    String[] names = {
                        "All sources",
                        RfEvidence.BLE,
                        RfEvidence.WIFI,
                        RfEvidence.LORA,
                        RfEvidence.NATIVE,
                        PhoneBluetooth.CLASSIC,
                        PhoneBluetooth.PHONE
                    };
                    new AlertDialog.Builder(a)
                            .setTitle("Inventory source")
                            .setItems(
                                    names,
                                    (d, k) -> {
                                        source = k == 0 ? "" : names[k];
                                        page = 0;
                                        a.refresh();
                                    })
                            .show();
                });
        if (!a.demo && (source.isEmpty() || RfEvidence.WIFI.equals(source))) wifiInventory.mount();
        else wifiInventory.stop();
        int metres = a.pref.getInt("perimeter", 12);
        if (source.isEmpty() || RfEvidence.BLE.equals(source)) u.entry(
                c,
                "Target perimeter · " + metres + " m",
                census.isEmpty()
                        ? "Calibrate each owned advertiser at the measured boundary."
                        : census,
                RfPlot.AMBER,
                () ->
                        new AlertDialog.Builder(a)
                                .setTitle("Reference perimeter")
                                .setItems(
                                        new String[] {
                                            "10 m", "11 m", "12 m", "13 m", "14 m", "15 m"
                                        },
                                        (d, k) -> {
                                            a.pref.edit().putInt("perimeter", 10 + k).apply();
                                            a.refresh();
                                        })
                                .show());
        u.section("Saved observations");
        LinearLayout list = u.card();
        if (inventory.length() == 0)
            u.label(list, "No matching observations in the local journal.", 15, RfPlot.DIM);
        for (int i = 0; i < Math.min(25, inventory.length()); i++) {
            JSONObject e = inventory.optJSONObject(i);
            String label = e.optString("label"),
                    name = !label.isEmpty() ? label : e.optString("name");
            String category =
                    !label.isEmpty()
                            ? "Operator labeled"
                            : e.optBoolean("bonded")
                                    ? "Locally bonded"
                                    : e.optJSONObject("metadata") != null
                                            ? "Advertising evidence"
                                            : "Observed";
            String status =
                    e.optString("src").equals(PhoneBluetooth.PHONE)
                            ? "Local phone event"
                            : category;
            if (e.has("presence")) status += " · " + e.optString("presence");
            u.entry(
                    list,
                    name.isEmpty() ? e.optString("addr") : name,
                    status
                            + " · "
                            + e.optString("src")
                            + " · "
                            + e.optInt("total")
                            + (e.optInt("total") == 1 ? " row\n" : " rows\n")
                            + a.age(e.optLong("last"))
                            + (e.has("rssi") ? " · " + a.num(e.optDouble("rssi"), "dBm") : ""),
                    RfPlot.color(e.optString("src")),
                    () -> detail(e));
            u.rule(list);
        }
        u.actions(
                u.body,
                page == 0 ? null : "Previous",
                () -> {
                    page--;
                    a.refresh();
                },
                inventory.length() > 25 ? "Next 25" : null,
                () -> {
                    page++;
                    a.refresh();
                });
    }

    void detail(JSONObject e) {
        a.worker.execute(
                () -> {
                    try {
                        List<JSONObject> h = a.db.identityHistory(e);
                        long now = a.clock;
                        List<Double> samples = a.db.samples(e, now);
                        a.runOnUiThread(
                                () -> {
                                    if (a.isDestroyed()) return;
                                    LinearLayout body = form();
                                    String src = e.optString("src");
                                    boolean ble = RfEvidence.BLE.equals(src);
                                    a.ui.mono(body, e.optString("addr"), 15, RfPlot.TEXT);
                                    a.ui.label(
                                            body,
                                            src
                                                    + " · first "
                                                    + a.at(e.optLong("first"))
                                                    + " · last "
                                                    + a.at(e.optLong("last"))
                                                    + "\n"
                                                    + e.optInt("total")
                                                    + " journal rows",
                                            14,
                                            RfPlot.DIM);
                                    if (ble) {
                                        String trend = "Trend unavailable";
                                        if (samples.size() >= 6) {
                                            int n = samples.size() / 2;
                                            double diff =
                                                    Advertisement.median(samples.subList(0, n))
                                                            - Advertisement.median(
                                                                    samples.subList(
                                                                            n, samples.size()));
                                            trend =
                                                    diff >= 4
                                                            ? "Signal strengthening"
                                                            : diff <= -4
                                                                    ? "Signal weakening"
                                                                    : "Signal stable";
                                        }
                                        a.ui.label(
                                                body,
                                                trend
                                                        + " · "
                                                        + Advertisement.relative(samples)
                                                        + "\n"
                                                        + e.optString("proximity")
                                                        + " · "
                                                        + a.pref.getInt("perimeter", 12)
                                                        + " m reference · "
                                                        + samples.size()
                                                        + " recent samples · "
                                                        + (e.has("boundary_dbm")
                                                                        && samples.size() >= 5
                                                                ? "limited confidence; environment"
                                                                        + " and orientation affect"
                                                                        + " RSSI"
                                                                : "low confidence; distance"
                                                                        + " unavailable"),
                                                15,
                                                RfPlot.VIOLET);
                                    }
                                    a.plot(
                                            body,
                                            "rssi",
                                            h,
                                            85,
                                            null,
                                            false,
                                            "RSSI history for this exact identity, binned means in"
                                                    + " dBm");
                                    String label = e.optString("label");
                                    a.ui.actions(
                                            body,
                                            label.isEmpty() ? "Label identity" : "Edit label",
                                            () -> label(e),
                                            ble ? "Calibrate boundary" : null,
                                            () -> calibrate(e));
                                    a.ui.entry(
                                            body,
                                            "Technical evidence",
                                            "Raw advertisement, timestamps, units and source"
                                                    + " fields",
                                            RfPlot.TEXT,
                                            () -> ObservationGuide.show(a, e));
                                    ScrollView sc = new ScrollView(a);
                                    sc.addView(body);
                                    new AlertDialog.Builder(a)
                                            .setTitle(e.optString("name", "Observation"))
                                            .setView(sc)
                                            .setPositiveButton("Done", null)
                                            .show();
                                });
                    } catch (Exception ex) {
                        a.runOnUiThread(() -> a.notice("Identity history unavailable."));
                    }
                });
    }

    void label(JSONObject e) {
        EditText input = new EditText(a);
        input.setSingleLine();
        input.setText(e.optString("label"));
        new AlertDialog.Builder(a)
                .setTitle("Label this exact observed identity")
                .setMessage(
                        "Rotating addresses remain separate. An empty label removes the"
                                + " assignment.")
                .setView(input)
                .setPositiveButton(
                        "Save",
                        (d, w) -> {
                            String label = RfEvidence.bounded(input.getText().toString());
                            String key = RfEvidence.addressKey(e);
                            if (label.isEmpty())
                                a.db.getWritableDatabase()
                                        .execSQL(
                                                "DELETE FROM identity_note WHERE identity=?",
                                                new Object[] {key});
                            else
                                a.db.getWritableDatabase()
                                        .execSQL(
                                                "INSERT OR REPLACE INTO identity_note VALUES(?,?)",
                                                new Object[] {key, label});
                            a.refresh();
                        })
                .setNegativeButton("Cancel", null)
                .show();
    }

    void calibrate(JSONObject e) {
        int metres = a.pref.getInt("perimeter", 12);
        if (e.optString("label").isEmpty() || a.demo) {
            a.notice("Label an owned advertiser before calibrating it.");
            return;
        }
        new AlertDialog.Builder(a)
                .setTitle("Save " + metres + " m calibration?")
                .setMessage(
                        "Place this owned advertiser at the measured boundary with the intended"
                            + " orientation. The last 30 seconds must represent that placement.")
                .setPositiveButton(
                        "Save measured boundary",
                        (d, w) -> {
                            long t = System.currentTimeMillis();
                            List<Double> values = a.db.samples(e, t);
                            if (values.size() < 5 || !a.db.calibrationWindow(e, t)) {
                                a.notice(
                                        "Keep the owned advertiser at the measured boundary until"
                                            + " there are five samples spanning at least three"
                                            + " seconds in the active survey.");
                                return;
                            }
                            a.db.getWritableDatabase()
                                    .execSQL(
                                            "INSERT OR REPLACE INTO proximity VALUES(?,?,?,?,?,?)",
                                            new Object[] {
                                                RfEvidence.addressKey(e),
                                                metres,
                                                Advertisement.median(values),
                                                Advertisement.spread(values),
                                                values.size(),
                                                t
                                            });
                            a.refresh();
                        })
                .setNegativeButton("Cancel", null)
                .show();
    }

    void export(String id, String kind) {
        if (a.demo) {
            a.notice("Simulated records stay in the training journal.");
            return;
        }
        SurveyExports.enqueue(a, a.db, id, kind);
        a.notice("Survey queued for verified local export.");
        a.refresh();
    }

    void exports() {
        if (a.demo) return;
        CommandUi u = a.ui;
        u.section("Local export queue");
        LinearLayout c = u.card();
        SharedPreferences prefs = a.getSharedPreferences(SurveyExports.PREF, 0);
        u.entry(
                c,
                "Export folder",
                SurveyExports.target(a).equals(SurveyExports.DOWNLOADS)
                        ? "Downloads/DDK-Surveys"
                        : DocumentsContract.getTreeDocumentId(Uri.parse(SurveyExports.target(a))),
                RfPlot.CYAN,
                () ->
                        new AlertDialog.Builder(a)
                                .setTitle("Local export folder")
                                .setItems(
                                        new String[] {
                                            "Downloads/DDK-Surveys", "Choose a local folder…"
                                        },
                                        (d, k) -> {
                                            if (k == 0) {
                                                destination(SurveyExports.DOWNLOADS);
                                                return;
                                            }
                                            Intent i =
                                                    new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                                                            .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                                                            .addFlags(
                                                                    Intent
                                                                                    .FLAG_GRANT_READ_URI_PERMISSION
                                                                            | Intent
                                                                                    .FLAG_GRANT_WRITE_URI_PERMISSION
                                                                            | Intent
                                                                                    .FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                                            i.putExtra(
                                                    DocumentsContract.EXTRA_INITIAL_URI,
                                                    DocumentsContract.buildDocumentUri(
                                                            SurveyExports.AUTH,
                                                            "primary:Download"));
                                            a.startActivityForResult(i, 86);
                                        })
                                .show());
        u.entry(
                c,
                "Automatic export · " + (prefs.getBoolean("auto", false) ? "on" : "off"),
                "Applies to surveys finished after enabling. Originals stay private.",
                RfPlot.TEXT,
                () -> {
                    if (prefs.getBoolean("auto", false)) {
                        prefs.edit().putBoolean("auto", false).apply();
                        a.draw(true);
                        return;
                    }
                    new AlertDialog.Builder(a)
                            .setTitle("Automatically export completed surveys?")
                            .setMessage(
                                    "Completed bundles include recorded identifiers and any GPS"
                                        + " fixes you enable. Your chosen local folder may be read"
                                        + " by your own sync tool.")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton(
                                    "Enable automatic export",
                                    (d, w) -> {
                                        prefs.edit()
                                                .putBoolean("auto", true)
                                                .putLong("enabled_at", System.currentTimeMillis())
                                                .apply();
                                        a.draw(true);
                                    })
                            .show();
                });
        for (int k = 0; k < Math.min(20, jobs.length()); k++) {
            JSONObject x = jobs.optJSONObject(k);
            u.entry(
                    c,
                    x.optString("state") + " · " + x.optString("id").substring(0, 8),
                    x.optString("detail").isEmpty()
                            ? (x.optString("state").equals("synchronized")
                                    ? "Acknowledged by " + x.optString("remote")
                                    : "Remote synchronization unconfirmed")
                            : x.optString("detail"),
                    RfPlot.TEXT,
                    () -> a.dialog("Export receipt", x.toString()));
        }
        u.entry(
                c,
                "Remote synchronization receipts",
                "Optional · verify a signed receipt from your private receiver",
                RfPlot.DIM,
                this::receiptSettings);
        u.actions(
                c,
                "Retry pending",
                () -> {
                    SurveyExports.schedule(a);
                    a.notice("Queued local retries.");
                },
                null,
                null);
    }

    void receiptSettings() {
        if (a.demo) {
            a.notice("Remote receipts are available in the field application.");
            return;
        }
        SharedPreferences p = a.getSharedPreferences(SurveyExports.PREF, 0);
        new AlertDialog.Builder(a)
                .setTitle("Offline remote receipts")
                .setMessage(
                        "A signed receipt can confirm a verified local bundle reached your private"
                                + " receiver. Verification key: "
                                + p.getString("key_fp", "none"))
                .setPositiveButton("Import receipt", (d, w) -> document(88))
                .setNeutralButton("Trust public key", (d, w) -> document(87))
                .setNegativeButton("Close", null)
                .show();
    }

    private void document(int code) {
        a.startActivityForResult(
                new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                        .setType("*/*"),
                code);
    }

    void readReceipt(int code, Uri uri) {
        if (!"content".equals(uri.getScheme())
                || !Arrays.asList(SurveyExports.AUTH, "com.android.providers.downloads.documents")
                        .contains(uri.getAuthority())) {
            a.notice("Choose a file from local storage.");
            return;
        }
        a.worker.execute(
                () -> {
                    try (java.io.InputStream in = a.getContentResolver().openInputStream(uri)) {
                        if (in == null) throw new java.io.IOException();
                        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                        byte[] chunk = new byte[1024];
                        int n;
                        while ((n = in.read(chunk)) != -1) {
                            if (bytes.size() + n > 8192) throw new java.io.IOException();
                            bytes.write(chunk, 0, n);
                        }
                        String value = bytes.toString("UTF-8");
                        SharedPreferences p = a.getSharedPreferences(SurveyExports.PREF, 0);
                        if (code == 87) {
                            java.security.PublicKey key = SyncReceipt.publicKey(value);
                            String fp = SyncReceipt.fingerprint(key);
                            a.runOnUiThread(
                                    () -> {
                                        if (!a.isDestroyed())
                                            new AlertDialog.Builder(a)
                                                    .setTitle("Trust receiver verification key?")
                                                    .setMessage(
                                                            "Compare this public SHA-256 with your"
                                                                + " independently obtained receiver"
                                                                + " fingerprint.\n\n"
                                                                    + fp)
                                                    .setPositiveButton(
                                                            "Fingerprint matches",
                                                            (d, w) -> {
                                                                p.edit()
                                                                        .putString("key_fp", fp)
                                                                        .putString("key_pem", value)
                                                                        .apply();
                                                                a.notice(
                                                                        "Receiver public key"
                                                                                + " saved.");
                                                            })
                                                    .setNegativeButton("Cancel", null)
                                                    .show();
                                    });
                        } else {
                            a.db.acceptAck(
                                    new JSONObject(value),
                                    SyncReceipt.publicKey(p.getString("key_pem", "")));
                            a.runOnUiThread(
                                    () -> {
                                        if (!a.isDestroyed())
                                            a.notice("Signed receipt verified · synchronized.");
                                    });
                        }
                    } catch (Exception ex) {
                        a.runOnUiThread(
                                () -> {
                                    if (!a.isDestroyed())
                                        a.notice(
                                                "Verification failed · check the public key, local"
                                                        + " export hash and receipt.");
                                });
                    }
                });
    }

    void destination(String target) {
        a.getSharedPreferences(SurveyExports.PREF, 0).edit().putString("target", target).apply();
        a.db.getWritableDatabase()
                .execSQL(
                        "UPDATE export_job SET target=?,detail='' WHERE state='pending' AND"
                                + " staging='' ",
                        new Object[] {target});
        SurveyExports.schedule(a);
        a.draw(true);
    }
}
