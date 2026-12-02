package com.digitaldropkick.pocket;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothDevice;
import android.provider.Settings;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.util.SparseArray;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

public final class MainActivity extends Activity {
    private static final int PERMISSIONS = 10, EXPORT = 11;
    static final int[] DURATIONS = {30,120,300,900};
    private android.widget.Spinner duration;
    private int requestedSeconds;
    private long startElapsed, elapsed;
    private BleArchive archive;
    private java.nio.file.Path pending;
    private String archiveStatus = "";
    private boolean foreground;
    private static final int MAX_ADDRESSES = 4096;
    private static final String[] REQUIRED = {
        Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION
    };
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Observation> rows = new HashMap<>();
    private BluetoothLeScanner scanner;
    private ScanCallback callback;
    private boolean scanning, truncated;
    private String started = "", ended = "", outcome = "idle", pendingExport;
    private Button start, stop, export;
    private TextView status, results;

    private static final Map<Integer,String> COMPANIES = AssignedNumbers.COMPANIES;
    private static final Map<String,String> SERVICES = AssignedNumbers.SERVICES;
    private static final String SIG = AssignedNumbers.SOURCE;
    private static final String MESH = "https://python.meshtastic.org/ble_interface.html";
    private static final class Observation {
        final String address, firstSeen;
        String lastSeen, name = "";
        int count, min = 127, max = -127, latest;
        long sum;
        final TreeSet<Integer> manufacturers = new TreeSet<>();
        final TreeSet<String> services = new TreeSet<>();
        final TreeSet<String> serviceDataIds = new TreeSet<>();
        final TreeSet<Integer> primaryPhys = new TreeSet<>(), secondaryPhys = new TreeSet<>();
        final TreeSet<Integer> txPowers = new TreeSet<>(), flags = new TreeSet<>();
        int connectableCount, legacyCount, incompleteCount;
        boolean metadataLimited;
        int localBondState = -1;
        String companySummary() {
            List<String> out = new ArrayList<>();
            for (int id : manufacturers)
                out.add(COMPANIES.getOrDefault(id, "Unmapped ID " + id));
            return out.toString();
        }
        String serviceSummary() {
            List<String> out = new ArrayList<>();
            for (String id : services)
                out.add(SERVICES.getOrDefault(id, id));
            return out.toString();
        }
        JSONArray evidence() throws Exception {
            JSONArray out = new JSONArray();
            for (int id : manufacturers) {
                if (!COMPANIES.containsKey(id)) continue;
                out.put(new JSONObject().put("kind", "company_assignment")
                    .put("identifier", id).put("label", COMPANIES.get(id)).put("source", SIG));
            }
            for (String id : services) {
                if (!SERVICES.containsKey(id)) continue;
                out.put(new JSONObject().put("kind", "advertised_service")
                    .put("identifier", id).put("label", SERVICES.get(id))
                    .put("source", id.startsWith("6ba1b218") ? MESH : SIG));
            }
            for (String id : serviceDataIds) {
                if (SERVICES.containsKey(id)) out.put(new JSONObject().put("kind","service_data_uuid")
                    .put("identifier",id).put("label",SERVICES.get(id)).put("source",id.equals(AssignedNumbers.MESH)?MESH:SIG));
            }
            return out;
        }
        Observation(String address, String now) { this.address = address; firstSeen = now; }
        void add(ScanResult result, String now) {
            lastSeen = now;
            int rssi = result.getRssi();
            latest = rssi;
            count++;
            sum += rssi;
            min = Math.min(min, rssi);
            max = Math.max(max, rssi);
            if (result.isConnectable()) connectableCount++;
            if (result.isLegacy()) legacyCount++;
            if (result.getDataStatus() != ScanResult.DATA_COMPLETE) incompleteCount++;
            primaryPhys.add(result.getPrimaryPhy());
            secondaryPhys.add(result.getSecondaryPhy());
            int tx = result.getTxPower();
            if (tx != ScanResult.TX_POWER_NOT_PRESENT) txPowers.add(tx);
            try { localBondState = result.getDevice().getBondState(); }
            catch (SecurityException ignored) { localBondState = -1; }
            ScanRecord record = result.getScanRecord();
            if (record == null) return;
            if (record.getDeviceName() != null) name = record.getDeviceName();
            if (record.getAdvertiseFlags() >= 0) flags.add(record.getAdvertiseFlags());
            Map<ParcelUuid, byte[]> serviceData = record.getServiceData();
            if (serviceData != null)
                for (ParcelUuid uuid : serviceData.keySet()) retain(serviceDataIds,uuid.toString());
            SparseArray<byte[]> ids = record.getManufacturerSpecificData();
            if (ids != null) for (int i = 0; i < ids.size(); i++) retain(manufacturers,ids.keyAt(i));
            List<ParcelUuid> uuids = record.getServiceUuids();
            if (uuids != null) for (ParcelUuid uuid : uuids) retain(services,uuid.toString());
        }
        <T> void retain(TreeSet<T> ids,T id) {
            if(ids.size()<32 || ids.contains(id)) ids.add(id); else metadataLimited=true;
        }
        double average() { return (double) sum / count; }
        JSONObject json() throws Exception {
            JSONObject o = new JSONObject();
            o.put("address", address);
            o.put("identifier_lists_limited",metadataLimited);
            o.put("name", name);
            o.put("first_seen_utc", firstSeen);
            o.put("last_seen_utc", lastSeen);
            o.put("samples", count);
            o.put("rssi_min", min);
            o.put("rssi_max", max);
            o.put("rssi_avg", Math.round(average() * 10.0) / 10.0);
            o.put("rssi_latest", latest);
            o.put("manufacturer_ids", new JSONArray(manufacturers));
            o.put("service_uuids", new JSONArray(services));
            o.put("service_data_uuids", new JSONArray(serviceDataIds));
            o.put("primary_phys", new JSONArray(primaryPhys));
            o.put("secondary_phys", new JSONArray(secondaryPhys));
            o.put("reported_tx_power_dbm", new JSONArray(txPowers));
            o.put("advertising_flags", new JSONArray(flags));
            o.put("connectable_samples", connectableCount);
            o.put("legacy_samples", legacyCount);
            o.put("incomplete_data_samples", incompleteCount);
            o.put("local_bond_state", localBondState == -1 ? JSONObject.NULL : localBondState);
            o.put("identification_evidence", evidence());
            return o;
        }
    }

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        archive = new BleArchive(getFilesDir().toPath().resolve("ble-surveys"));
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);
        TextView title = new TextView(this);
        title.setText("DD POCKET / BLE SWEEPER PREVIEW");
        title.setTextSize(22);
        layout.addView(title);
        Button back = new Button(this);
        back.setText("Return to Dashboard");
        layout.addView(back);
        back.setOnClickListener(v -> { finishScan("stopped_for_dashboard"); finish(); });
        status = new TextView(this);
        status.setText("Scan only at an authorized site. Location permission is used for BLE discovery; no GPS coordinates are collected.");
        layout.addView(status);
        duration=new android.widget.Spinner(this);
        duration.setContentDescription("BLE observation duration");
        duration.setAdapter(new android.widget.ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,
            new String[]{"30 seconds","2 minutes","5 minutes","15 minutes"}));
        layout.addView(duration);
        start = new Button(this); start.setText("Start BLE observation");
        stop = new Button(this); stop.setText("Stop scan");
        export = new Button(this); export.setText("Export local JSON");
        layout.addView(start); layout.addView(stop); layout.addView(export);
        Button tracker = new Button(this);
        tracker.setText("Unwanted tracker check");
        layout.addView(tracker);
        tracker.setOnClickListener(v -> {
            finishScan("stopped_for_tracker_check");
            new AlertDialog.Builder(this).setTitle("Android tracker safety")
                .setMessage("Open Safety & emergency > Unknown tracker alerts > Scan now, if available. This checks supported trackers separated from their owners. DD Pocket cannot confirm an AirTag, ownership, or another phone's connection from ordinary BLE advertisements. A negative scan is not proof that an area is clear.")
                .setPositiveButton("Open Settings", (d, w) -> startActivity(new Intent(Settings.ACTION_SETTINGS)))
                .setNegativeButton("Close", null).show();
        });
        ScrollView scroll = new ScrollView(this);
        results = new TextView(this);
        results.setTextIsSelectable(true);
        scroll.addView(results);
        layout.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(layout);
        start.setOnClickListener(v -> requestScan());
        stop.setOnClickListener(v -> finishScan("stopped"));
        export.setOnClickListener(v -> exportReport());
        controls();
    }
    private void controls() {
        duration.setEnabled(!scanning);
        start.setEnabled(!scanning);
        stop.setEnabled(scanning);
        export.setEnabled(!scanning && !started.isEmpty());
    }
    private boolean hasPermissions() {
        for (String p : REQUIRED)
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }
    private void requestScan() {
        if (scanning) return;
        if (!hasPermissions()) {
            requestPermissions(REQUIRED, PERMISSIONS);
            return;
        }
        beginScan();
    }
    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(code, permissions, grants);
        if (code == PERMISSIONS) {
            if (hasPermissions() && foreground) beginScan();
            else showMissingPermissions();
        }
    }
    private void showMissingPermissions() {
        status.setText("Nearby devices and precise location permissions are required. Check app settings.");
    }
    private final Runnable deadline = () -> finishScan("completed");
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            render();
            if (scanning) main.postDelayed(this, 1500);
        }
    };
    private void beginScan() {
        if (scanning) return;
        try {
            BluetoothManager manager = getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            if (adapter == null || !adapter.isEnabled()) {
                status.setText("Bluetooth is disabled or unavailable. Enable it in Android settings.");
                return;
            }
            scanner = adapter.getBluetoothLeScanner();
            if (scanner == null) { status.setText("BLE scanner unavailable."); return; }
            requestedSeconds = DURATIONS[duration.getSelectedItemPosition()];
            String nextStart=Instant.now().toString();
            try { pending=archive.begin(nextStart,requestedSeconds); }
            catch(Exception e){status.setText("Cannot record session start. Check private storage.");return;}
            rows.clear();
            started=nextStart;
            archiveStatus="";
            startElapsed=android.os.SystemClock.elapsedRealtime();
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            ended = "";
            outcome = "scanning";
            truncated = false;
            scanning = true;
            callback = new ScanCallback() {
                @Override public void onScanResult(int type, ScanResult result) {
                    main.post(() -> { if (callback == this && scanning) accept(result); });
                }
                @Override public void onBatchScanResults(List<ScanResult> list) {
                    main.post(() -> {
                        if (callback == this && scanning)
                            for (ScanResult result : list) accept(result);
                    });
                }
                @Override public void onScanFailed(int code) {
                    main.post(() -> { if (callback == this && scanning) finishScan("scan_failed_" + code); });
                }
            };
            ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .setReportDelay(0)
                .setLegacy(!adapter.isLeExtendedAdvertisingSupported()).build();
            scanner.startScan(null, settings, callback);
            main.postDelayed(deadline, requestedSeconds*1000L);
            main.post(refresh);
            controls();
        } catch (SecurityException e) {
            if (scanning) finishScan("start_permission_denied");
            else showMissingPermissions();
        } catch (RuntimeException e) {
            if (scanning) finishScan("start_failed");
            else status.setText("Cannot start scan: " + e.getClass().getSimpleName());
        }
    }
    private void accept(ScanResult result) {
        if (result == null || result.getDevice() == null) return;
        if (result.getRssi() < -127 || result.getRssi() > 20 || result.getRssi() == 127) return;
        if (!scanning) return;
        String address;
        try {address=result.getDevice().getAddress();}
        catch(SecurityException e){finishScan("permission_lost");return;}
        Observation o = rows.get(address);
        if (o == null) {
            if (rows.size() >= MAX_ADDRESSES) { truncated = true; return; }
            o = new Observation(address, Instant.now().toString());
            rows.put(address, o);
        }
        try { o.add(result, Instant.now().toString()); }
        catch(SecurityException e){finishScan("permission_lost");}
    }
    private void finishScan(String reason) {
        if (!scanning) return;
        scanning = false;
        main.removeCallbacks(deadline);
        main.removeCallbacks(refresh);
        ScanCallback old = callback;
        callback = null;
        try { if (scanner != null && old != null) scanner.stopScan(old); }
        catch (SecurityException e) { reason += "_stop_permission_denied"; }
        catch (RuntimeException e) { reason += "_stop_error"; }
        scanner = null;
        ended = Instant.now().toString();
        outcome = reason;
        elapsed=android.os.SystemClock.elapsedRealtime()-startElapsed;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        try {
            archive.save(buildReport());
            archiveStatus=" | saved locally";
            java.nio.file.Files.deleteIfExists(pending);
        } catch(Exception e){archiveStatus=" | archive write incomplete; use Export to retain this report";}
        controls();
        render();
    }
    private List<Observation> sorted() {
        List<Observation> list = new ArrayList<>(rows.values());
        list.sort(Comparator.comparingDouble(Observation::average).reversed().thenComparing(o -> o.address));
        return list;
    }
    private void render() {
        long seconds=(scanning?android.os.SystemClock.elapsedRealtime()-startElapsed:elapsed)/1000;
        status.setText(outcome + " | "+seconds+"/"+requestedSeconds+" s"+archiveStatus+" | " + rows.size() + " observed addresses" + (truncated ? " | address limit reached" : ""));
        StringBuilder text = new StringBuilder();
        int shown = 0;
        for (Observation o : sorted()) {
            if (++shown > 200) { text.append("More observations in JSON export.\n"); break; }
            String name = o.name.isEmpty() ? "[No advertised name]" : o.name.replaceAll("[\\p{Cc}\\p{Cf}]", "?");
            text.append(String.format(java.util.Locale.US, "%.1f dBm avg | %d samples\n%s\n%s\nCompany assignments: %s\nServices: %s\nConnectable samples: %d/%d | Local bond: %s\n\n",
                o.average(), o.count, name, o.address, o.companySummary(), o.serviceSummary(),
                o.connectableCount, o.count, o.localBondState == BluetoothDevice.BOND_BONDED ? "bonded" : o.localBondState == BluetoothDevice.BOND_NONE ? "not bonded" : "unknown or bonding"));
        }
        results.setText(text);
    }
    private JSONObject buildReport() throws Exception {
            JSONArray data = new JSONArray();
            for (Observation o : sorted()) data.put(o.json());
            JSONObject report = new JSONObject();
            report.put("schema", "dd-pocket-ble-v2");
            report.put("reference_set",AssignedNumbers.REVISION);
            report.put("requested_seconds",requestedSeconds);
            report.put("elapsed_ms",elapsed);
            report.put("limitations", "Company and service matches are protocol clues, not proof of model, ownership, connection to another device, or tracking. No raw proprietary payloads or GPS coordinates collected.");
            report.put("started_utc", started);
            report.put("ended_utc", ended);
            report.put("outcome", outcome);
            report.put("truncated", truncated);
            report.put("observations", data);
            return report;
    }
    static String referenceLabels(JSONObject row) {
        List<String> labels=new ArrayList<>();
        JSONArray ids=row.optJSONArray("manufacturer_ids");
        if(ids!=null) for(int i=0;i<Math.min(32,ids.length());i++){
            int id=ids.optInt(i,-1);
            labels.add("Company "+id+": "+COMPANIES.getOrDefault(id,"unmapped"));
        }
        for(String key:new String[]{"service_uuids","service_data_uuids"}){
            JSONArray services=row.optJSONArray(key);
            if(services!=null)for(int i=0;i<Math.min(32,services.length());i++){
                String id=services.optString(i);
                if(id.matches("[0-9a-fA-F-]{36}"))labels.add(key+" "+SERVICES.getOrDefault(id,id));
            }
        }
        return labels.isEmpty()?"No public assignment recorded":String.join(" | ",labels);
    }
    private void exportReport() {
        if (scanning || started.isEmpty()) return;
        try {
            pendingExport = buildReport().toString(2);
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.putExtra(Intent.EXTRA_LOCAL_ONLY,true);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/json");
            intent.putExtra(Intent.EXTRA_TITLE, "dd-pocket-ble-" + System.currentTimeMillis() + ".json");
            startActivityForResult(intent, EXPORT);
        } catch (Exception e) { status.setText("Export preparation failed."); }
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != EXPORT) return;
        if (result == RESULT_OK && data != null && data.getData() != null && pendingExport != null) {
            try (OutputStream out = getContentResolver().openOutputStream(data.getData(), "w")) {
                if (out == null) throw new IllegalStateException("No output stream");
                out.write(pendingExport.getBytes(StandardCharsets.UTF_8));
                status.setText("JSON exported to selected document.");
            } catch (Exception e) { status.setText("Export failed. Retry with a local destination."); }
        }
        pendingExport = null;
    }
    @Override protected void onStart() {super.onStart();foreground=true;}
    @Override protected void onStop() {
        foreground=false;
        finishScan("interrupted");
        super.onStop();
    }
}
