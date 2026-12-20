package com.digitaldropkick.pocket;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.hardware.usb.*;
import android.os.*;
import android.widget.*;

import org.json.JSONObject;

import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Foreground passive listening. All measurements in this mode live in an unnamed in-memory DB. */
@SuppressLint("MissingPermission")
public final class AwarenessActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private RfLedger memory, known;
    private PocketUi ui;
    private RadarPane radar;
    private TextView health;
    private Button permission, usbButton;
    private boolean bleOn, wifiOn, loraOn, listenOnly, periodicWifi, paused;
    private TextView discoveryNote;
    private Button reviewButton;
    private int interval;
    private android.content.SharedPreferences preferences;
    private LiveDetails details;
    private CheckBox bleToggle, wifiToggle, loraToggle;
    private long wifiEpoch;
    private Button wifiAction;
    private EnrollmentGuide enrollment;
    private boolean bluetoothEnrollment;
    private boolean active, bound, requestWhenReady, repeatWifi;
    private long nextWifiScan;
    private volatile int generation;
    private long start;
    private String source = "All",
            bleStatus = "",
            wifiStatus = "",
            radioStatus = "",
            storageStatus = "";
    private final Map<String, Long> lastSeen = new HashMap<>();
    private ObservationWindow window;
    private EnvironmentEngine engine;
    private final EnvironmentEngine.BleSample cameraSample =
            (addr, t, arrival, dbm) -> {
                if (active && radar != null) radar.liveAdvertisement(addr, t, arrival, dbm);
            };
    private final java.util.function.Consumer<EnvironmentState> stateListener =
            this::environmentChanged;
    private EnvironmentOverview overview;
    private NearbyPanel nearby;
    private CommandUi shell;
    private LinearLayout liveWorkspaces;
    private DeviceIdPane deviceIds;
    private boolean identifying;
    private LinearLayout livePage, overviewPage, readingPage;
    private LiveReadings readings;
    private RecordingPanel recordingPanel;
    private boolean overviewShown;
    private EnvironmentEngine.Held held;
    private boolean freezing;
    private Button holdButton, saveReading;
    private long lastFeedPoll;
    private JSONObject receiverHealth = new JSONObject();
    private final int[] floors = {-200, -90, -75, -60};
    private final String[] strengths = {
        "All strengths", "At least −90 dBm", "At least −75 dBm", "At least −60 dBm"
    };
    private ScanCallback callback;
    private BluetoothLeScanner scanner;
    private ManagedWifi wifi;
    private ReceiverService.AwarenessBinder receiver;
    private ReceiverService.AwarenessListener receiverListener;
    private final Runnable tick =
            new Runnable() {
                public void run() {
                    if (!active) return;
                    if (!bluetoothEnrollment && engine != null) {
                        engine.temporaryStatus(RfEvidence.BLE, bleStatus, bleOn);
                        engine.temporaryStatus(RfEvidence.WIFI, wifiStatus, wifiOn);
                        engine.temporaryStatus(RfEvidence.LORA, radioStatus, loraOn);
                    }
                    if (wifi != null) {
                        if (repeatWifi && SystemClock.elapsedRealtime() >= nextWifiScan) scanWifi();
                        wifiStatus = wifi.health();
                    }
                    StringBuilder b = new StringBuilder();
                    for (String src :
                            bluetoothEnrollment
                                    ? new String[] {RfEvidence.BLE}
                                    : new String[] {
                                        RfEvidence.BLE, RfEvidence.WIFI, RfEvidence.LORA
                                    }) {
                        String status =
                                src.equals(RfEvidence.BLE)
                                        ? bleStatus
                                        : src.equals(RfEvidence.WIFI) ? wifiStatus : radioStatus;
                        Long at = lastSeen.get(src);
                        if (b.length() > 0) b.append('\n');
                        b.append(src).append(" · ").append(status);
                        if (at != null)
                            b.append(" · ")
                                    .append(
                                            SignalReading.freshness(
                                                    src, at, System.currentTimeMillis()));
                    }
                    health.setText(b.append(storageStatus).toString());
                    if (enrollment != null) enrollment.tick();
                    main.postDelayed(this, 500);
                }
            };

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        String id = getIntent().getStringExtra("assetId"),
                label = getIntent().getStringExtra("assetName");
        boolean hasAsset = id != null && label != null && !label.isEmpty();
        bluetoothEnrollment = hasAsset || getIntent().getBooleanExtra("controlled_ble", false);
        engine = EnvironmentEngine.get(this);
        if (bluetoothEnrollment) {
            known = new RfLedger(this, false);
            memory = new RfLedger(this, false, true);
            window = new ObservationWindow(known, memory);
        } else {
            known = engine.disk;
            memory = engine.memory;
            window = engine.window;
        }
        preferences = getSharedPreferences("live-awareness", 0);
        bleOn = bluetoothEnrollment || preferences.getBoolean("ble", true);
        wifiOn =
                !bluetoothEnrollment
                        && (getIntent().getBooleanExtra("wifi_discovery", false)
                                || preferences.getBoolean("wifi", true));
        loraOn = !bluetoothEnrollment && preferences.getBoolean("lora", true);
        boolean passiveEntry = getIntent().getBooleanExtra("passive_only", false);
        listenOnly =
                bluetoothEnrollment || passiveEntry || preferences.getBoolean("listen_only", false);
        periodicWifi = !passiveEntry && preferences.getBoolean("periodic_wifi", true);
        interval = preferences.getInt("wifi_seconds", 60);
        requestWhenReady = wifiOn && periodicWifi;
        JSONObject target = null;
        if (hasAsset) {
            try {
                target = new JSONObject().put("id", id).put("name", label);
            } catch (org.json.JSONException invalid) {
                finish();
                return;
            }
            source = RfEvidence.BLE;
        }
        if (bluetoothEnrollment) source = RfEvidence.BLE;
        if (bluetoothEnrollment || getIntent().getBooleanExtra("enroll", false)) {
            ui = new PocketUi(this, "Bluetooth enrollment", this::finish);
            enrollment =
                    new EnrollmentGuide(this, ui, ui.body, known, worker, this::enrolled, target);
        } else {
            shell =
                    new CommandUi(
                            this,
                            "Live",
                            "Local receivers · radar, site coverage and measured readings",
                            false,
                            this::navigate);
            ui = new PocketUi(this, shell);
        }
        LinearLayout host = ui.body;
        if (enrollment == null) {
            nearby = new NearbyPanel(this, ui, e -> details.show(e), () -> engine.invalidate());
            ui.pair(
                    ui.body,
                    "Environmental overview",
                    () -> selectOverview(true),
                    "Signal radar",
                    () -> selectOverview(false));
            reviewButton = ui.button(ui.body, "Checking new identities…", false, () -> {
                EnvironmentState s = held == null ? engine.latest : held.state;
                if (s == null || s.reviewNew.isEmpty()) return;
                String[] names = new String[s.reviewNew.size()];
                for (int i = 0; i < names.length; i++) {
                    JSONObject row = s.reviewNew.get(i);
                    String name = row.optString("name");
                    names[i] = row.optString("src") + " · " + row.optString("addr")
                            + (name.isEmpty() ? "" : "\n" + name);
                }
                new AlertDialog.Builder(this).setTitle("New to saved history")
                        .setItems(names, (dialog, i) -> details.show(s.reviewNew.get(i)))
                        .setNegativeButton("Close", null).show();
            });
            reviewButton.setEnabled(false);
            ui.button(ui.body, "Live readings", false, this::selectReadings);
            LinearLayout readingActions = ui.row();
            ui.body.addView(readingActions);
            holdButton = ui.action("Hold reading", false, this::toggleHold);
            saveReading = ui.action("Take snapshot", false, this::snapshot);
            readingActions.addView(holdButton, new LinearLayout.LayoutParams(0, -2, 1));
            readingActions.addView(saveReading, new LinearLayout.LayoutParams(0, -2, 1));
            recordingPanel = new RecordingPanel(this, ui.body, true);
            ui.button(ui.body, "Receiver coverage", false, () -> ReceiverCoverage.show(this));
            ui.button(ui.body,"BLE isolation and saved comparisons",false,()->new IsolationPanel(this,known,worker).open());
            overviewPage = ui.column();
            ui.body.addView(overviewPage);
            livePage = ui.column();
            ui.body.addView(livePage);
            readingPage = ui.column();
            ui.body.addView(readingPage);
            host = livePage;
        }
        LinearLayout card = ui.panel(host);
        permission = ui.button(card, "Allow nearby observations", false, this::ask);
        if (enrollment == null) {
            LinearLayout switches = ui.row();
            card.addView(switches);
            bleToggle =
                    toggle(
                            switches,
                            "Bluetooth",
                            bleOn,
                            on -> {
                                bleOn = on;
                                preferences.edit().putBoolean("ble", on).apply();
                                if (on) startBle();
                                else stopBle();
                            });
            wifiToggle =
                    toggle(
                            switches,
                            "Wi-Fi",
                            wifiOn,
                            on -> {
                                wifiOn = on;
                                preferences.edit().putBoolean("wifi", on).apply();
                                if (on) {
                                    requestWhenReady = periodicWifi;
                                    startWifi();
                                } else stopWifi();
                                wifiAction.setEnabled(on);
                            });
            loraToggle =
                    toggle(
                            switches,
                            "LoRa",
                            loraOn,
                            on -> {
                                loraOn = on;
                                preferences.edit().putBoolean("lora", on).apply();
                                if (on) startRadio();
                                else stopRadio();
                                updateUsbButton();
                            });
        }
        radar =
                new RadarPane(
                        this, memory, worker, System::currentTimeMillis, scope(), "", 4096, null);
        details =
                new LiveDetails(
                        this,
                        known,
                        memory,
                        worker,
                        preferences,
                        this::refreshPoint,
                        radar::locate,
                        radar::expectations);
        radar.pointDetails = details::show;
        radar.identityTools = details;
        radar.requestWifi = this::scanWifi;
        card.addView(radar);
        radar.display(false, true, null);
        if (enrollment == null) {
            discoveryNote = ui.info(card, "");
            describeDiscovery();
        }
        radar.labels(preferences.getBoolean("labels", true));
        radar.lookback(preferences.getLong("lookback_ms", RfEvidence.WINDOW));
        if (enrollment == null) {
            ui.pair(
                    host,
                    "View options",
                    this::options,
                    "Site baseline",
                    () -> BaselineManager.open(this));
            wifiAction = ui.button(host, "Scan nearby Wi-Fi", false, this::scanWifi);
            wifiAction.setEnabled(wifiOn);
            ui.button(host, "Collection controls", false, () -> navigate("Radios"));
        }
        health = ui.info(ui.body, "Opening enabled sources…");

        usbButton = ui.button(ui.body, "Authorize attached DDM1", false, this::authorizeUsb);
        ui.button(ui.body, "Stop monitoring", false, this::finish);
        if (enrollment == null) {
            radar.enableSignalHistory();
            if(state!=null)radar.restoreGraphics(state.getBundle("graphics"));
            // Surface current radio changes before recording and review tools on a phone-sized display.
            ui.body.removeView(livePage);
            ui.body.addView(livePage, 2);

            overview =
                    new EnvironmentOverview(
                            this,
                            ui,
                            overviewPage,
                            known,
                            worker,
                            preferences,
                            details,
                            () -> BaselineManager.open(this),
                            this::recordControls,
                            () -> SavedResultsActivity.open(this, "all"),
                            this::diagnostics);
            ui.pair(
                    host,
                    "Baseline Manager",
                    () -> BaselineManager.open(this),
                    "Receiver diagnostics",
                    this::diagnostics);
            ui.button(host, "Persistent recording", false, this::recordControls);
            readings = new LiveReadings(this, ui, readingPage, details);
            liveWorkspaces = ui.column();
            while (ui.body.getChildCount() > 2) {
                android.view.View child = ui.body.getChildAt(2);
                ui.body.removeViewAt(2);
                liveWorkspaces.addView(child);
            }
            ui.body.addView(liveWorkspaces);
            deviceIds =
                    new DeviceIdPane(
                            this,
                            ui,
                            known,
                            worker,
                            details::show,
                            details::compareRecord,
                            radar::find,
                            this::findEnrolled,
                            () ->
                                    RegistryForms.chooseAsset(
                                            this,
                                            known,
                                            worker,
                                            "Select owned equipment for the test",
                                            asset -> {
                                                Intent flow =
                                                        new Intent(this, AwarenessActivity.class)
                                                                .putExtra("enroll", true)
                                                                .putExtra("controlled_ble", true);
                                                if (asset != null)
                                                    flow.putExtra("assetId", asset.optString("id"))
                                                            .putExtra(
                                                                    "assetName",
                                                                    asset.optString("name"));
                                                startActivity(flow);
                                            }),
                            () -> {
                                selectIdentity(false);
                                selectOverview(false);
                                ask();
                            });
            ui.body.addView(deviceIds);
            deviceIds.setVisibility(android.view.View.GONE);
            if (state != null) deviceIds.restore(state);
            String page = state == null ? "" : state.getString("page", "");
            if (page.equals("readings")
                    || (page.isEmpty() && getIntent().getBooleanExtra("readings", false)))
                selectReadings();
            else
                selectOverview(
                        page.isEmpty()
                                ? getIntent().getBooleanExtra("overview", false)
                                : page.equals("overview"));
            if (page.equals("id")
                    || (page.isEmpty() && getIntent().getBooleanExtra("device_id", false)))
                selectIdentity(true);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        if(radar!=null)out.putBundle("graphics",radar.graphicsControls());
        super.onSaveInstanceState(out);
        if (deviceIds != null) deviceIds.save(out);
        if (readingPage != null)
            out.putString(
                    "page",
                    identifying
                            ? "id"
                            : readingPage.getVisibility() == android.view.View.VISIBLE
                                    ? "readings"
                                    : overviewShown ? "overview" : "radar");
    }

    private void findEnrolled() {
        RegistryForms.chooseExisting(
                this,
                known,
                worker,
                asset ->
                        worker.execute(
                                () -> {
                                    try {
                                        org.json.JSONArray members =
                                                AssetRegistry.members(
                                                        known.getReadableDatabase(),
                                                        asset.getString("id"));
                                        List<JSONObject> rows = new ArrayList<>();
                                        List<String> labels = new ArrayList<>();
                                        for (int i = 0; i < members.length(); i++) {
                                            JSONObject m = members.getJSONObject(i);
                                            String role = m.getString("protocol"),
                                                    addr = m.getString("address");
                                            if (!"verified".equals(m.optString("confidence"))
                                                    || InventoryBatch.read(
                                                                    known.getReadableDatabase(),
                                                                    InventoryBatch.DISPUTE
                                                                            + role
                                                                            + "/"
                                                                            + addr
                                                                            + "/"
                                                                            + asset.getString("id"))
                                                            != null) continue;
                                            for (String src : RfEvidence.SOURCES)
                                                if (role.equals(AssetRegistry.protocol(src))) {
                                                    JSONObject row =
                                                            new JSONObject()
                                                                    .put("src", src)
                                                                    .put("addr", addr)
                                                                    .put(
                                                                            "asset_name",
                                                                            asset.getString("name"))
                                                                    .put(
                                                                            "asset_id",
                                                                            asset.getString("id"))
                                                                    .put(
                                                                            "registry_confidence",
                                                                            "verified");
                                                    rows.add(row);
                                                    labels.add(src + " · " + addr);
                                                }
                                        }
                                        runOnUiThread(
                                                () -> {
                                                    if (isDestroyed() || isFinishing()) return;
                                                    if (rows.isEmpty()) {
                                                        RegistryForms.error(
                                                                this,
                                                                "This asset has no verified"
                                                                    + " observable radio interface."
                                                                    + " Use To review to compare a"
                                                                    + " device record.");
                                                        return;
                                                    }
                                                    if (rows.size() == 1) {
                                                        radar.find(rows.get(0));
                                                        return;
                                                    }
                                                    new AlertDialog.Builder(this)
                                                            .setTitle("Choose radio to find")
                                                            .setItems(
                                                                    labels.toArray(new String[0]),
                                                                    (d, i) ->
                                                                            radar.find(rows.get(i)))
                                                            .setNegativeButton("Cancel", null)
                                                            .show();
                                                });
                                    } catch (Exception e) {
                                        RegistryForms.error(
                                                this,
                                                "Could not read the local equipment registry.");
                                    }
                                }));
    }

    private void selectIdentity(boolean show) {
        if (deviceIds == null) return;
        identifying = show;
        shell.selectTab(show ? "Device ID" : "Live");
        liveWorkspaces.setVisibility(show ? android.view.View.GONE : android.view.View.VISIBLE);
        deviceIds.setVisibility(show ? android.view.View.VISIBLE : android.view.View.GONE);
        shell.subtitleView.setText(
                show
                        ? "Identify equipment from fresh radio observations"
                        : "Local receivers · radar, site coverage and measured readings");
        ui.title.setText(show ? "Device ID" : "Live");
        ui.scroll.scrollTo(0, 0);
        if (show) deviceIds.show(engine.latest, scope(), engine.diagnosticError());
    }

    private void selectReadings() {
        overviewShown = false;
        livePage.setVisibility(android.view.View.GONE);
        overviewPage.setVisibility(android.view.View.GONE);
        readingPage.setVisibility(android.view.View.VISIBLE);
        ui.title.setText("Live readings");
        ui.scroll.scrollTo(0, 0);
        if (engine.latest != null) environmentChanged(engine.latest);
    }

    private void selectOverview(boolean show) {
        readingPage.setVisibility(android.view.View.GONE);
        overviewShown = show;
        livePage.setVisibility(show ? android.view.View.GONE : android.view.View.VISIBLE);
        overviewPage.setVisibility(show ? android.view.View.VISIBLE : android.view.View.GONE);
        ui.title.setText(show ? "Environmental overview" : "Live");
        ui.scroll.scrollTo(0, 0);
        if (engine.latest != null && overview != null) environmentChanged(engine.latest);
        if (!show) radar.registryChanged();
    }

    private void recordControls() {
        startActivity(new Intent(this, CommandActivity.class).putExtra("record_controls", true));
    }

    private void diagnostics() {
        EnvironmentDiagnostics.show(this, engine, radar);
    }

    private void environmentChanged(EnvironmentState state) {
        if (!active || bluetoothEnrollment || overview == null) return;
        if (identifying) deviceIds.show(state, scope(), engine.diagnosticError());
        if (recordingPanel != null) {
            recordingPanel.update(state);
            if(!identifying) shell.subtitleView.setText(state==null ? "Recorder status unavailable" :
                    recordingPanel.summary(System.currentTimeMillis()));
        }
        if (state == null) {
            nearby.show(null,false);
            storageStatus = "\n" + engine.diagnosticError();
            reviewButton.setEnabled(false);
            reviewButton.setText("Identity review unavailable");
            overview.unavailable(storageStatus);
            if (readings != null) readings.unavailable(storageStatus);
            return;
        }
        receiverHealth = state.health;
        EnvironmentState shown = held == null ? state : held.state;
        nearby.show(shown,held!=null);
        int newcomers = shown.reviewNew.size();
        reviewButton.setEnabled(newcomers > 0);
        reviewButton.setText(newcomers == 0 ? "No new identities to review" : "Review new identities · " + newcomers);
        reviewButton.setTextColor(newcomers == 0 ? PocketUi.MUTED : PocketUi.AMBER);
        radar.environment(shown);
        overview.show(shown);
        if (readingPage.getVisibility() == android.view.View.VISIBLE) readings.show(shown);
        JSONObject h = state.health.optJSONObject("beacon-stream");
        boolean monitor = RoundNative.busy(this) ||
                h != null
                        && Arrays.asList("listening", "restoring").contains(h.optString("state"))
                        && RfEvidence.recent(h.optLong("heartbeat"), state.generated, 10000);
        if (bleOn && (recordingSource(RfEvidence.BLE) || Rounds.active(this)) && callback != null) {
            stopBle();
            bleStatus = "Using the persistent recorder";
        }
        if (bleOn
                && !recordingSource(RfEvidence.BLE)
                && !Rounds.active(this)
                && callback == null
                && bleStatus.equals("Using the persistent recorder")) startBle();
        if (wifiOn && recordingSource(RfEvidence.WIFI) && wifi != null) {
            stopWifi();
            wifiStatus = "Using the persistent recorder";
        }
        if (monitor && wifi != null) {
            stopWifi();
            wifiStatus = "Paused during native Wi-Fi capture";
        }
        if (!monitor && wifiOn && wifi == null) startWifi();
    }
    private void navigate(String tab) {
        if ("Device ID".equals(tab)) {
            selectIdentity(true);
            return;
        }
        if ("Live".equals(tab)) {
            if (identifying) selectIdentity(false);
            if (overview != null) selectOverview(false);
            return;
        }
        startActivity(
                new Intent(this, CommandActivity.class)
                        .putExtra("section", tab)
                        .addFlags(
                                Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        finish();
    }

    private CheckBox toggle(
            LinearLayout parent,
            String title,
            boolean selected,
            java.util.function.Consumer<Boolean> action) {
        CheckBox box = new CheckBox(this);
        box.setText(title);
        box.setChecked(selected);
        box.setMinHeight(ui.dp(48));
        parent.addView(box, new LinearLayout.LayoutParams(0, -2, 1));
        box.setOnCheckedChangeListener(
                (v, on) -> {
                    action.accept(on);
                    radar.scope(scope(), "");
                    permissionsButton();
                });
        return box;
    }

    private String scope() {
        List<String> sources = new ArrayList<>();
        if (bleOn) sources.add(RfEvidence.BLE);
        if (wifiOn) sources.add(RfEvidence.WIFI);
        if (loraOn) sources.add(RfEvidence.LORA);
        if (!bluetoothEnrollment) {
            sources.add(RfEvidence.NATIVE);
            sources.add(PhoneBluetooth.CLASSIC);
        }
        return sources.size() == 5 ? "All" : "|" + String.join("|", sources) + "|";
    }

    private void describeDiscovery() {
        if (discoveryNote != null)
            discoveryNote.setText(
                    periodicWifi
                            ? "Managed Wi-Fi requests discovery every "
                                    + interval
                                    + " s when enabled. Android may delay scans."
                            : "Wi-Fi listens for platform observations. Scan nearby Wi-Fi requests"
                                  + " discovery on demand.");
    }

    private void options() {
        LinearLayout form = RegistryForms.form(this);
        CheckBox names =
                toggleOption(form, "Show friendly names", preferences.getBoolean("labels", true));
        CheckBox freeze = toggleOption(form, "Pause radar movement", paused);
        CheckBox passive =
                toggleOption(
                        form,
                        "Bluetooth listen only (another Android scanner must be active)",
                        listenOnly);
        CheckBox scheduled =
                toggleOption(form, "Request periodic Android Wi-Fi discovery", periodicWifi);
        Spinner times =
                RegistryForms.options(
                        form,
                        "Requested Wi-Fi interval",
                        "35 seconds",
                        "60 seconds",
                        "120 seconds",
                        "300 seconds");
        int[] seconds = {35, 60, 120, 300};
        for (int i = 0; i < seconds.length; i++) if (interval == seconds[i]) times.setSelection(i);
        Spinner floor = RegistryForms.options(form, "Minimum signal strength", strengths);
        long[] ages = {30000, 90000, RfEvidence.WINDOW};
        Spinner age =
                RegistryForms.options(
                        form,
                        "Recent measurements",
                        "Last 30 seconds",
                        "Last 90 seconds",
                        "Last 5 minutes");
        age.setSelection(2);
        for (int i = 0; i < ages.length; i++)
            if (ages[i] == preferences.getLong("lookback_ms", RfEvidence.WINDOW))
                age.setSelection(i);
        floor.setSelection(preferences.getInt("strength", 0));
        RegistryForms.text(
                form,
                "Android controls scan timing. Managed Wi-Fi discovery can send ordinary probe"
                    + " requests.");
        new AlertDialog.Builder(this)
                .setTitle("Live view options")
                .setView(RegistryForms.scroll(this, form))
                .setPositiveButton(
                        "Apply",
                        (dialog, btn) -> {
                            interval = seconds[times.getSelectedItemPosition()];
                            paused = freeze.isChecked();
                            boolean startRequests = !periodicWifi && scheduled.isChecked();
                            periodicWifi = scheduled.isChecked();
                            repeatWifi = wifiOn && periodicWifi;
                            int strength = floor.getSelectedItemPosition();
                            long span = ages[age.getSelectedItemPosition()];
                            radar.lookback(span);
                            preferences
                                    .edit()
                                    .putLong("lookback_ms", span)
                                    .putInt("wifi_seconds", interval)
                                    .putInt("strength", strength)
                                    .putBoolean("periodic_wifi", periodicWifi)
                                    .putBoolean("labels", names.isChecked())
                                    .putBoolean("listen_only", passive.isChecked())
                                    .apply();
                            radar.minimum(floors[strength]);
                            radar.labels(names.isChecked());
                            radar.display(paused, true, null);
                            nextWifiScan = SystemClock.elapsedRealtime() + interval * 1000L;
                            describeDiscovery();
                            if (startRequests && wifiOn) scanWifi();
                            if (listenOnly != passive.isChecked()) {
                                listenOnly = passive.isChecked();
                                stopBle();
                                if (bleOn) startBle();
                            }
                        })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private CheckBox toggleOption(LinearLayout box, String label, boolean checked) {
        CheckBox option = new CheckBox(this);
        option.setText(label);
        option.setChecked(checked);
        box.addView(option);
        return option;
    }

    private void toggleHold() {
        if (held != null) {
            held = null;
            holdButton.setText("Hold reading");
            saveReading.setText("Take snapshot");
            if (engine.latest != null) environmentChanged(engine.latest);
            return;
        }
        if (freezing) return;
        freezing = true;
        int token = generation;
        holdButton.setEnabled(false);
        saveReading.setEnabled(false);
        engine.freeze(result -> {
            if (!active || generation != token) return;
            freezing = false;
            holdButton.setEnabled(true);
            saveReading.setEnabled(true);
            if (result == null) {
                RegistryForms.error(this, "Could not hold this reading. Try again.");
                return;
            }
            held = result;
            holdButton.setText("Resume readings");
            saveReading.setText("Save held reading");
            environmentChanged(held.state);
        });
    }

    private void snapshot() {
        if (freezing) return;
        if (held != null) persist(held);
        else {
            int token = generation;
            engine.freeze(result -> {
                if (!active || generation != token) return;
                if (result == null) RegistryForms.error(this, "Could not read the live window.");
                else persist(result);
            });
        }
    }

    private void persist(EnvironmentEngine.Held chosen) {
        worker.execute(() -> {
            try {
                chosen.evidence.persist(known);
                RegistryForms.error(this, "Snapshot saved in Evidence · sequence " + chosen.state.sequence);
            } catch (Exception e) {
                RegistryForms.error(this, "Snapshot could not be saved.");
            }
        });
    }

    private void refreshPoint(JSONObject row) {
        if (!active) return;
        int token = generation;
        worker.execute(
                () -> {
                    if (token != generation) return;
                    try {
                        LiveRegistry.refresh(
                                known.getReadableDatabase(), memory.getWritableDatabase(), row);
                        main.post(
                                () -> {
                                    if (token == generation) {
                                        engine.invalidate();
                                        radar.registryChanged();
                                    }
                                });
                    } catch (Exception ex) {
                        RegistryForms.error(this, "Could not refresh the selected identity.");
                    }
                });
    }

    private boolean granted(String p) {
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    private void ask() {
        ArrayList<String> missing = new ArrayList<>();
        if (bleOn) {
            if (!granted(Manifest.permission.BLUETOOTH_SCAN))
                missing.add(Manifest.permission.BLUETOOTH_SCAN);
            if (!granted(Manifest.permission.BLUETOOTH_CONNECT))
                missing.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        if (wifiOn && !granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            missing.add(Manifest.permission.ACCESS_COARSE_LOCATION);
            missing.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (!missing.isEmpty()) requestPermissions(missing.toArray(new String[0]), 71);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] names, int[] grants) {
        super.onRequestPermissionsResult(code, names, grants);
        if(code==ReceiverCamera.PERMISSION && nearby!=null){nearby.camera.permission(granted(Manifest.permission.CAMERA));return;}
        if (code == SignalLocator.CAMERA_PERMISSION && radar != null) {
            radar.cameraPermission(granted(Manifest.permission.CAMERA));
            return;
        }
        if (code == 71 && active) {
            if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) requestWhenReady = false;
            if (bleOn && callback == null) startBle();
            if (wifi != null
                    && requestWhenReady
                    && granted(Manifest.permission.ACCESS_FINE_LOCATION)) scanWifi();
            permissionsButton();
        }
    }

    @Override
    protected void onStart() {
        if(!bluetoothEnrollment)EnvironmentEngine.get(this).signalDisplay(this,true);
        super.onStart();
        start = System.currentTimeMillis();
        // attach() can synchronously replay Home's state and start a Wi-Fi receiver.
        // Its callback belongs to this visit, including the first scan after navigation.
        generation++;
        active = true;
        lastSeen.clear();
        storageStatus = "";
        if (!bluetoothEnrollment) {
            engine.sampleListener(cameraSample, true);
            engine.attach(this, stateListener);
        }
        details.reloadExpected();
        permissionsButton();
        if (bleOn) startBle();
        else bleStatus = "Off";
        if (wifiOn) {
            requestWhenReady = periodicWifi;
            startWifi();
        } else wifiStatus = "Off";
        if (loraOn) startRadio();
        else radioStatus = "Off";
        updateUsbButton();
        radar.minimum(floors[preferences.getInt("strength", 0)]);
        main.post(tick);
    }

    private void startRadio() {
        if (!active || bound) return;
        radioStatus = "Checking local receiver";
        bound =
                bindService(
                        new Intent(this, ReceiverService.class), link, Context.BIND_AUTO_CREATE);
        if (!bound) radioStatus = "Receiver unavailable";
    }

    private void permissionsButton() {
        boolean missing =
                (wifiOn && !granted(Manifest.permission.ACCESS_FINE_LOCATION))
                        || (bleOn
                                && (!granted(Manifest.permission.BLUETOOTH_SCAN)
                                        || !granted(Manifest.permission.BLUETOOTH_CONNECT)));
        permission.setVisibility(missing ? android.view.View.VISIBLE : android.view.View.GONE);
    }

    private boolean recordingSource(String src) {
        android.content.SharedPreferences p = getSharedPreferences(FieldCaptureService.PREF, 0);
        return !bluetoothEnrollment
                && FieldCaptureService.observing
                && p.getLong("end/" + src, 0) > SystemClock.elapsedRealtime();
    }

    private void startBle() {
        if (!bluetoothEnrollment && (recordingSource(RfEvidence.BLE) || Rounds.active(this))) {
            bleStatus = "Using the persistent recorder";
            return;
        }
        if (!active || callback != null) return;
        boolean nearby = granted(Manifest.permission.BLUETOOTH_SCAN);
        bleStatus = "Nearby devices permission needed";
        int token = generation;
        if (nearby)
            try {
                BluetoothManager manager = getSystemService(BluetoothManager.class);
                BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
                scanner = adapter == null ? null : adapter.getBluetoothLeScanner();
                if (scanner == null) bleStatus = "adapter unavailable";
                else {
                    callback =
                            new ScanCallback() {
                                @Override
                                public void onScanResult(int type, ScanResult value) {
                                    if (token != generation || this != callback) return;
                                    // A service lease can start before the next UI refresh.
                                    if (!bluetoothEnrollment && (recordingSource(RfEvidence.BLE)
                                            || Rounds.active(AwarenessActivity.this))) return;
                                    try {
                                        JSONObject e =
                                                BleEvents.observation(
                                                        value, "passive", start, !getSystemService(android.os.PowerManager.class).isInteractive(), false);
                                        if (e != null) {
                                            radar.liveAdvertisement(
                                                    e.getString("addr"),
                                                    value.getTimestampNanos(),
                                                    SystemClock.elapsedRealtimeNanos(),
                                                    value.getRssi());
                                            accept(e, token);
                                        }
                                    } catch (Exception error) {
                                        bleStatus = "advertisement metadata unavailable";
                                    }
                                }

                                @Override
                                public void onBatchScanResults(List<ScanResult> batch) {
                                    for (ScanResult r : batch) onScanResult(0, r);
                                }

                                @Override
                                public void onScanFailed(int code) {
                                    if (token == generation && this == callback)
                                        bleStatus = "scanner error " + code;
                                }
                            };
                    ScanSettings.Builder settings =
                            new ScanSettings.Builder()
                                    .setScanMode(
                                            listenOnly
                                                    ? ScanSettings.SCAN_MODE_OPPORTUNISTIC
                                                    : ScanSettings.SCAN_MODE_BALANCED);
                    if (adapter.isLeExtendedAdvertisingSupported())
                        settings.setLegacy(false).setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED);
                    scanner.startScan(null, settings.build(), callback);
                    bleStatus =
                            listenOnly
                                    ? "Listening with Android system scanners"
                                    : "Android BLE scan active";
                }
            } catch (RuntimeException e) {
                bleStatus = "Bluetooth unavailable or permission restricted";
            }
    }

    private void startWifi() {
        if (RoundNative.busy(this)) { wifiStatus="Paused during native Wi-Fi and recovery";return; }
        if (recordingSource(RfEvidence.WIFI)) {
            wifiStatus = "Using the persistent recorder";
            return;
        }
        if (!active || wifi != null) return;
        int token = generation;
        long epoch = ++wifiEpoch;
        wifi =
                new ManagedWifi(
                        this,
                        "awareness-" + start,
                        e -> {
                            if (active && token == generation && epoch == wifiEpoch)
                                accept(e, token);
                        });
        wifi.open();
        if (requestWhenReady && granted(Manifest.permission.ACCESS_FINE_LOCATION)) scanWifi();
        else wifiStatus = wifi.health();
    }

    void scanWifi() {
        if (wifi == null || !active) return;
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            requestWhenReady = true;
            ask();
            return;
        }
        requestWhenReady = false;
        repeatWifi = periodicWifi;
        nextWifiScan = SystemClock.elapsedRealtime() + interval * 1000L;
        wifi.request();
        wifiStatus = wifi.health();
    }

    private final ServiceConnection link =
            new ServiceConnection() {
                public void onServiceConnected(ComponentName n, IBinder service) {
                    if (!active || !loraOn || !bound) return;
                    receiver = (ReceiverService.AwarenessBinder) service;
                    int token = generation;
                    receiverListener =
                            new ReceiverService.AwarenessListener() {
                                public void receiverState(String state) {
                                    main.post(
                                            () -> {
                                                if (token == generation
                                                        && this == receiverListener) {
                                                    radioStatus = state;
                                                    updateUsbButton();
                                                }
                                            });
                                }

                                public void received(JSONObject e) {
                                    try {
                                        // Copy only the RF measurement. GPS, message contents and
                                        // channel data stay outside this mode.
                                        JSONObject local = new JSONObject(e.toString());
                                        local.remove(
                                                "fix"); // Volatile awareness never opts the user
                                                        // into GPS recording.
                                        main.post(
                                                () -> {
                                                    if (active
                                                            && token == generation
                                                            && this == receiverListener
                                                            && local.optLong("at") >= start)
                                                        accept(local, token);
                                                });
                                    } catch (org.json.JSONException ignored) {
                                    }
                                }
                            };
                    receiver.listen(receiverListener);
                }

                public void onServiceDisconnected(ComponentName n) {
                    radioStatus = "receiver disconnected";
                    receiver = null;
                }
            };

    private void updateUsbButton() {
        if (!loraOn || bluetoothEnrollment) {
            usbButton.setVisibility(android.view.View.GONE);
            return;
        }
        UsbManager usb = getSystemService(UsbManager.class);
        List<UsbDevice> devices = ReceiverService.radios(usb);
        usbButton.setVisibility(
                devices.size() == 1 && !usb.hasPermission(devices.get(0))
                        ? android.view.View.VISIBLE
                        : android.view.View.GONE);
    }

    private void authorizeUsb() {
        UsbManager usb = getSystemService(UsbManager.class);
        List<UsbDevice> devices = ReceiverService.radios(usb);
        if (devices.size() != 1 || usb.hasPermission(devices.get(0))) return;
        UsbGrant.request(this,usb,devices.get(0));
    }



    private void enrolled() {
        worker.execute(() -> window.forgetLabels());
        RegistryForms.error(this, "Exact identity saved to the personal registry.");
    }

    private void accept(JSONObject e, int token) {
        long at = e.optLong("at");
        String src = e.optString("src");
        if (enrollment != null && RfEvidence.localRf(e)) {
            try {
                enrollment.sample(e);
            } catch (org.json.JSONException invalid) {
                storageStatus = "\nUnusable identity omitted from enrollment";
            }
        }
        if (!bluetoothEnrollment) {
            engine.offer(e);
            if (RfEvidence.localRf(e)) lastSeen.merge(src, at, Math::max);
            return;
        }
        if (RfEvidence.localRf(e)) lastSeen.put(src, Math.max(lastSeen.getOrDefault(src, 0L), at));
        worker.execute(
                () -> {
                    if (token != generation) return;
                    try {
                        window.accept(e);
                    } catch (Exception failure) {
                        main.post(
                                () -> {
                                    if (token == generation)
                                        storageStatus =
                                                "\nTemporary observation buffer unavailable";
                                });
                    }
                });
    }

    private void stopBle() {
        bleStatus = "Off";
        lastSeen.remove(RfEvidence.BLE);
        if (scanner != null && callback != null) {
            try {
                scanner.stopScan(callback);
            } catch (RuntimeException ignored) {
            }
        }
        callback = null;
        scanner = null;
    }

    private void stopWifi() {
        wifiEpoch++;
        repeatWifi = false;
        wifiStatus = "Off";
        lastSeen.remove(RfEvidence.WIFI);
        if (wifi != null) {
            wifi.close();
            wifi = null;
        }
    }

    private void stopRadio() {
        if (receiver != null && receiverListener != null) receiver.detach(receiverListener);
        if (bound) unbindService(link);
        bound = false;
        receiver = null;
        receiverListener = null;
        radioStatus = "Off";
        lastSeen.remove(RfEvidence.LORA);
    }

    @Override
    protected void onPause() {
        if (radar != null) radar.closeCamera();
        super.onPause();
    }

    @Override
    protected void onStop() {
        EnvironmentEngine.get(this).signalDisplay(this,false);
        active = false;
        freezing = false;
        if (holdButton != null) {
            holdButton.setEnabled(true);
            saveReading.setEnabled(true);
        }
        radar.clearTemporaryView();
        if (enrollment != null) enrollment.interrupt();
        generation++;
        main.removeCallbacks(tick);
        stopBle();
        stopWifi();
        stopRadio();
        if (nearby != null) nearby.background();
        details.close();
        if (!bluetoothEnrollment) {
            engine.sampleListener(cameraSample, false);
            engine.detach(this, stateListener);
            for (String src : new String[] {RfEvidence.BLE, RfEvidence.WIFI, RfEvidence.LORA})
                engine.temporaryStatus(src, "", false);
        } else
            worker.execute(
                    () -> {
                        memory.close();
                        window.reset();
                    });
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (nearby != null) nearby.close();
        if (bluetoothEnrollment)
            worker.execute(
                    () -> {
                        memory.close();
                        known.close();
                    });
        worker.shutdown();
        super.onDestroy();
    }
}
