package com.digitaldropkick.pocket;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.hardware.usb.*;
import android.net.wifi.WifiManager;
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
    private Button tech, strength, permission, usbButton;
    private EnrollmentGuide enrollment;
    private boolean bluetoothEnrollment;
    private boolean active, bound, wifiRegistered;
    private volatile int generation;
    private long start;
    private String source = "All",
            bleStatus = "",
            wifiStatus = "",
            radioStatus = "",
            storageStatus = "";
    private final Map<String, Long> lastSeen = new HashMap<>();
    private final Set<String> labelsRead = new HashSet<>();
    private final int[] floors = {-200, -90, -75, -60};
    private final String[] strengths = {
        "All strengths", "At least −90 dBm", "At least −75 dBm", "At least −60 dBm"
    };
    private ScanCallback callback;
    private BluetoothLeScanner scanner;
    private WifiManager wifi;
    private ReceiverService.AwarenessBinder receiver;
    private ReceiverService.AwarenessListener receiverListener;
    private final Runnable tick =
            new Runnable() {
                public void run() {
                    if (!active) return;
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
                                                    at, System.currentTimeMillis()));
                    }
                    health.setText(b.append(storageStatus).toString());
                    if (enrollment != null) enrollment.tick();
                    main.postDelayed(this, 1000);
                }
            };

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        memory = new RfLedger(this, false, true);
        known = new RfLedger(this, false);
        String id = getIntent().getStringExtra("assetId"),
                label = getIntent().getStringExtra("assetName");
        bluetoothEnrollment = id != null && label != null && !label.isEmpty();
        JSONObject target = null;
        if (bluetoothEnrollment) {
            try {
                target = new JSONObject().put("id", id).put("name", label);
            } catch (org.json.JSONException invalid) {
                finish();
                return;
            }
            source = RfEvidence.BLE;
        }
        ui =
                new PocketUi(
                        this,
                        bluetoothEnrollment ? "Bluetooth enrollment" : "Live Awareness",
                        this::finish);
        if (getIntent().getBooleanExtra("enroll", false))
            enrollment =
                    new EnrollmentGuide(this, ui, ui.body, known, worker, this::enrolled, target);
        LinearLayout card = ui.panel(ui.body);
        ui.info(card, "Temporary monitoring · activity held in memory while this screen is open.");
        radar =
                new RadarPane(
                        this, memory, worker, System::currentTimeMillis, source, "", 4096, null);
        card.addView(radar);
        radar.display(false, true, null);
        LinearLayout filters = ui.row();
        card.addView(filters);
        String[] sources = {"All", RfEvidence.BLE, RfEvidence.WIFI, RfEvidence.LORA};
        tech = new Button(this);
        tech.setText("All radios");
        tech.setAllCaps(false);
        tech.setOnClickListener(
                v ->
                        new AlertDialog.Builder(this)
                                .setTitle("Radio technology")
                                .setItems(
                                        sources,
                                        (d, i) -> {
                                            source = sources[i];
                                            tech.setText(i == 0 ? "All radios" : source);
                                            radar.scope(source, "");
                                        })
                                .setNegativeButton("Close", null)
                                .show());
        strength = new Button(this);
        strength.setAllCaps(false);
        strength.setText(strengths[0]);
        strength.setOnClickListener(
                v ->
                        new AlertDialog.Builder(this)
                                .setTitle("Minimum received strength")
                                .setItems(
                                        strengths,
                                        (d, i) -> {
                                            radar.minimum(floors[i]);
                                            strength.setText(strengths[i]);
                                        })
                                .setNegativeButton("Close", null)
                                .show());
        if (!bluetoothEnrollment) filters.addView(tech, new LinearLayout.LayoutParams(0, -2, 1));
        filters.addView(strength, new LinearLayout.LayoutParams(0, -2, 1));
        health = ui.info(ui.body, "Opening passive sources…");
        permission = ui.button(ui.body, "Allow nearby observations", false, this::ask);
        usbButton = ui.button(ui.body, "Authorize attached DDM1", false, this::authorizeUsb);
        if (enrollment == null)
            ui.button(
                    ui.body,
                    "Known equipment and enrollment",
                    false,
                    () -> startActivity(new Intent(this, RegistryActivity.class)));
        ui.info(
                ui.body,
                bluetoothEnrollment
                        ? "Android 13 passive reception depends on another platform scanner. Sparse"
                              + " samples and address changes remain unresolved."
                        : "Android 13 delivers BLE when another system scanner is active. Wi-Fi"
                              + " waits for platform updates. LoRa uses the owned USB receiver.");
        Button stop = ui.action("Stop monitoring", true, this::finish);
        ui.root.addView(stop);
    }

    private boolean granted(String p) {
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    private void ask() {
        ArrayList<String> missing = new ArrayList<>();
        for (String p :
                new String[] {
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.ACCESS_FINE_LOCATION
                }) if (!granted(p)) missing.add(p);
        if (!missing.isEmpty()) requestPermissions(missing.toArray(new String[0]), 71);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] names, int[] grants) {
        super.onRequestPermissionsResult(code, names, grants);
        if (code == 71 && active) {
            stopAndroid();
            startAndroid();
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        start = System.currentTimeMillis();
        active = true;
        generation++;
        lastSeen.clear();
        storageStatus = "";
        startAndroid();
        if (!bluetoothEnrollment) {
            radioStatus = "checking local receiver";
            bound =
                    bindService(
                            new Intent(this, ReceiverService.class),
                            link,
                            Context.BIND_AUTO_CREATE);
            if (!bound) radioStatus = "receiver unavailable";
        }
        main.post(tick);
    }

    private void startAndroid() {
        boolean nearby = granted(Manifest.permission.BLUETOOTH_SCAN),
                fine = granted(Manifest.permission.ACCESS_FINE_LOCATION);
        permission.setVisibility(
                nearby && fine && granted(Manifest.permission.BLUETOOTH_CONNECT)
                        ? android.view.View.GONE
                        : android.view.View.VISIBLE);
        bleStatus = "Nearby devices permission needed";
        wifiStatus = "Precise location permission needed for scan results";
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
                                    try {
                                        JSONObject e =
                                                BleEvents.observation(
                                                        value, "passive", start, false, false);
                                        if (e != null) accept(e, token);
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
                                    .setScanMode(ScanSettings.SCAN_MODE_OPPORTUNISTIC);
                    if (adapter.isLeExtendedAdvertisingSupported())
                        settings.setLegacy(false).setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED);
                    scanner.startScan(null, settings.build(), callback);
                    bleStatus = "listening for Android advertisements";
                }
            } catch (RuntimeException e) {
                bleStatus = "Bluetooth unavailable or permission restricted";
            }
        if (fine && !bluetoothEnrollment)
            try {
                wifi = getApplicationContext().getSystemService(WifiManager.class);
                if (wifi == null || !wifi.isWifiEnabled()) wifiStatus = "adapter unavailable";
                else {
                    registerReceiver(
                            wifiUpdates,
                            new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION));
                    wifiRegistered = true;
                    wifiStatus = "waiting for a platform scan";
                }
            } catch (RuntimeException e) {
                wifiStatus = "Wi-Fi results unavailable";
            }
        updateUsbButton();
    }

    private final BroadcastReceiver wifiUpdates =
            new BroadcastReceiver() {
                public void onReceive(Context c, Intent i) {
                    if (!active || !i.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false))
                        return;
                    try {
                        for (android.net.wifi.ScanResult r : wifi.getScanResults()) {
                            long at = FieldCaptureService.wall(r.timestamp);
                            if (at < start || r.BSSID == null) continue;
                            JSONObject e =
                                    RfEvidence.event(
                                                    RfEvidence.WIFI,
                                                    r.BSSID + "/" + r.frequency + "/" + r.timestamp,
                                                    r.BSSID,
                                                    r.SSID == null ? "" : r.SSID,
                                                    at,
                                                    "platform_update",
                                                    r.level,
                                                    1)
                                            .put("mhz", r.frequency);
                            accept(e, generation);
                        }
                        wifiStatus = "platform updates";
                    } catch (Exception e) {
                        wifiStatus = "Wi-Fi results unavailable";
                    }
                }
            };

    private final ServiceConnection link =
            new ServiceConnection() {
                public void onServiceConnected(ComponentName n, IBinder service) {
                    if (!active) return;
                    receiver = (ReceiverService.AwarenessBinder) service;
                    int token = generation;
                    receiverListener =
                            new ReceiverService.AwarenessListener() {
                                public void receiverState(String state) {
                                    main.post(
                                            () -> {
                                                if (token == generation) {
                                                    radioStatus = state;
                                                    updateUsbButton();
                                                }
                                            });
                                }

                                public void received(JSONObject e) {
                                    try {
                                        // Copy only the RF measurement. GPS, message contents and
                                        // channel data stay outside this mode.
                                        JSONObject local =
                                                RfEvidence.event(
                                                        RfEvidence.LORA,
                                                        e.getString("key"),
                                                        e.getString("addr"),
                                                        "Mesh reception",
                                                        e.getLong("at"),
                                                        "fresh",
                                                        e.getDouble("rssi"),
                                                        1);
                                        if (e.has("snr")) local.put("snr", e.getDouble("snr"));
                                        main.post(
                                                () -> {
                                                    if (active
                                                            && token == generation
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
        if (bluetoothEnrollment) {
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
        PendingIntent receipt =
                PendingIntent.getBroadcast(
                        this, 82, new Intent(this, UsbGrant.class), PendingIntent.FLAG_IMMUTABLE);
        usb.requestPermission(devices.get(0), receipt);
    }

    private long lastPrune;

    private void enrolled() {
        worker.execute(() -> labelsRead.clear());
        RegistryForms.error(this, "Exact identity saved to the personal registry.");
    }

    private void accept(JSONObject e, int token) {
        long at = e.optLong("at");
        String src = e.optString("src");
        if (enrollment != null) {
            try {
                enrollment.sample(e);
            } catch (org.json.JSONException invalid) {
                storageStatus = "\nUnusable identity omitted from enrollment";
            }
        }
        lastSeen.put(src, Math.max(lastSeen.getOrDefault(src, 0L), at));
        worker.execute(
                () -> {
                    if (token != generation) return;
                    try {
                        String id = RfEvidence.addressKey(e);
                        if (labelsRead.add(id)) {
                            String p = AssetRegistry.protocol(src),
                                    addr = AssetRegistry.address(p, e.optString("addr"));
                            try (Cursor c =
                                    known.getReadableDatabase()
                                            .rawQuery(
                                                    "SELECT a.id,a.name,i.confidence,i.hostname"
                                                        + " FROM asset_identity i JOIN asset a ON"
                                                        + " a.id=i.asset_id WHERE i.protocol=? AND"
                                                        + " i.addr=?",
                                                    new String[] {p, addr})) {
                                if (c.moveToFirst()) {
                                    memory.getWritableDatabase()
                                            .execSQL(
                                                    "INSERT OR REPLACE INTO asset VALUES(?,?)",
                                                    new Object[] {c.getString(0), c.getString(1)});
                                    memory.getWritableDatabase()
                                            .execSQL(
                                                    "INSERT OR REPLACE INTO asset_identity"
                                                            + " VALUES(?,?,?,?,?,?)",
                                                    new Object[] {
                                                        p,
                                                        addr,
                                                        c.getString(0),
                                                        c.getString(2),
                                                        c.getString(3),
                                                        "{}"
                                                    });
                                }
                            }
                            try (Cursor c =
                                    known.getReadableDatabase()
                                            .rawQuery(
                                                    "SELECT label FROM identity_note WHERE"
                                                            + " identity=?",
                                                    new String[] {id})) {
                                if (c.moveToFirst())
                                    memory.getWritableDatabase()
                                            .execSQL(
                                                    "INSERT OR REPLACE INTO identity_note"
                                                            + " VALUES(?,?)",
                                                    new Object[] {id, c.getString(0)});
                            }
                        }
                        memory.add(e);
                        long now = System.currentTimeMillis();
                        if (now - lastPrune > 5000) {
                            memory.getWritableDatabase()
                                    .delete(
                                            "observation",
                                            "t<?",
                                            new String[] {Long.toString(now - RfEvidence.WINDOW)});
                            if (labelsRead.size() > 4096) labelsRead.clear();
                            lastPrune = now;
                        }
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

    private void stopAndroid() {
        if (scanner != null && callback != null) {
            try {
                scanner.stopScan(callback);
            } catch (RuntimeException ignored) {
            }
        }
        callback = null;
        scanner = null;
        if (wifiRegistered) {
            unregisterReceiver(wifiUpdates);
            wifiRegistered = false;
        }
    }

    @Override
    protected void onStop() {
        active = false;
        radar.clearTemporaryView();
        if (enrollment != null) enrollment.interrupt();
        generation++;
        main.removeCallbacks(tick);
        stopAndroid();
        if (receiver != null && receiverListener != null) receiver.detach(receiverListener);
        if (bound) unbindService(link);
        bound = false;
        receiver = null;
        receiverListener = null;
        worker.execute(
                () -> {
                    memory.close();
                    labelsRead.clear();
                });
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        worker.execute(
                () -> {
                    memory.close();
                    known.close();
                });
        worker.shutdown();
        super.onDestroy();
    }
}
