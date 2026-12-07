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
    private android.widget.ProgressBar progress;
    private PocketUi ui;
    private java.nio.file.Path savedReport;
    private Button inspect;
    private final java.util.concurrent.ExecutorService journalWorker =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private RfLedger ledger;
    private SurveyLocation collectionPlace;
    private RadarPane radar;
    private TextView radarHealth;
    private String radarSession = "";
    private long radarStart, lastReceipt, lastMeasurement;
    private int timingExcluded;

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
        ledger = new RfLedger(this, false);
        ui=new PocketUi(this,"Bluetooth",()->{finishScan("stopped_for_dashboard");finish();});
        LinearLayout panel=ui.panel(ui.body);panel.addView(ui.text("Observation duration",17,PocketUi.INK,true));
        collectionPlace=new SurveyLocation(this,panel);
        int selected=Math.min(3,Math.max(0,getPreferences(0).getInt("duration_index",0)));
        duration=ui.options(panel,"BLE observation duration",new String[]{"30 seconds","2 minutes","5 minutes","15 minutes"},selected);
        duration.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onNothingSelected(android.widget.AdapterView<?> v){}
            public void onItemSelected(android.widget.AdapterView<?> v,android.view.View w,int pos,long id){
                getPreferences(0).edit().putInt("duration_index",pos).apply();
            }
        });
        start=ui.button(panel,"Start observation",true,this::requestScan);
        stop=ui.button(panel,"Stop observation",true,()->finishScan("stopped"));
        progress=new android.widget.ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);panel.addView(progress);
        status=ui.info(panel,"Ready · foreground collection");ui.gap(ui.body,8);
        ui.section(ui.body, "Live Bluetooth radar");
        LinearLayout scope = ui.panel(ui.body);
        radar = new RadarPane(this, ledger, journalWorker, System::currentTimeMillis,
                RfEvidence.BLE, "not-started", getSharedPreferences("command-center", 0).getInt("density", 36), null);
        scope.addView(radar);
        radarHealth = ui.info(scope, "");
        ui.info(ui.body,"Keep this screen open during collection. Leaving it saves a partial survey.");
        ui.section(ui.body,"Observations");results=ui.info(ui.body,"No samples in this session.");
        inspect=ui.button(ui.body,"Inspect saved observations",false,()->{if(savedReport!=null)ReportActivity.open(this,savedReport);});
        ui.section(ui.body,"Saved surveys");ui.button(ui.body,"Browse or import BLE reports",false,()->{
            finishScan("interrupted");startActivity(new Intent(this,BleArchiveActivity.class));
        });
        export=ui.button(ui.body,"Export this session",false,this::exportReport);
        Button tracker=ui.button(ui.body,"Android tracker check",false,()->{});
        tracker.setOnClickListener(v -> {
            finishScan("stopped_for_tracker_check");
            new AlertDialog.Builder(this).setTitle("Android tracker safety")
                .setMessage("Open Safety & emergency > Unknown tracker alerts > Scan now, if available. This checks supported trackers separated from their owners. DD Pocket cannot confirm an AirTag, ownership, or another phone's connection from ordinary BLE advertisements. A negative scan is not proof that an area is clear.")
                .setPositiveButton("Open Settings", (d, w) -> startActivity(new Intent(Settings.ACTION_SETTINGS)))
                .setNegativeButton("Close", null).show();
        });
        controls();
    }
    private void controls() {
        duration.setEnabled(!scanning);
        start.setVisibility(scanning?android.view.View.GONE:android.view.View.VISIBLE);
        stop.setVisibility(scanning?android.view.View.VISIBLE:android.view.View.GONE);
        progress.setVisibility(scanning?android.view.View.VISIBLE:android.view.View.GONE);
        inspect.setVisibility(!scanning&&savedReport!=null?android.view.View.VISIBLE:android.view.View.GONE);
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
        if(getSharedPreferences(FieldCaptureService.PREF,0).getLong("androidEnd",0)>android.os.SystemClock.elapsedRealtime()){
            status.setText("Finish the active Android observation session in Radios first.");return;
        }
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
            radarSession = java.util.UUID.randomUUID().toString();
            final String surveyId=radarSession,locationChoice=collectionPlace.token();
            journalWorker.execute(()->{try{SurveyLocation.remember(ledger,surveyId,locationChoice);}catch(Exception failure){radarError(surveyId);}});
            radarStart = Instant.parse(nextStart).toEpochMilli();
            timingExcluded = 0;
            lastReceipt = lastMeasurement = 0;
            radarHealth.setText("");
            radar.scope(RfEvidence.BLE, radarSession);
            radar.display(false, true, null);
            started=nextStart;
            archiveStatus=""; savedReport=null;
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
            if (rows.size() >= MAX_ADDRESSES) {
                truncated = true;
                publish(result);
                return;
            }
            o = new Observation(address, Instant.now().toString());
            rows.put(address, o);
        }
        try {
            o.add(result, Instant.now().toString());
            publish(result);
        }
        catch(SecurityException e){finishScan("permission_lost");}
    }

    private void publish(ScanResult result) {
        String session = radarSession;
        try {
            JSONObject e = BleEvents.observation(result, session, radarStart, !getSystemService(android.os.PowerManager.class).isInteractive(), false);
            if (e == null) {
                radarHealth.setText("Radar excluded " + (++timingExcluded) + " callbacks with unavailable or out-of-session measurement time.");
                return;
            }
            long at = e.getLong("at");
            lastMeasurement = Math.max(lastMeasurement, at);
            boolean updateHealth = at - lastReceipt >= 2000;
            if (updateHealth) lastReceipt = at;
            journalWorker.execute(() -> {
                try {
                    ledger.add(e);
                    if (updateHealth) writeRadarHealth(session, "collecting", at);
                } catch (Exception unavailable) { radarError(session); }
            });
        } catch (org.json.JSONException | RuntimeException unavailable) { radarError(session); }
    }

    private void writeRadarHealth(String session, String state, long last) throws org.json.JSONException {
        ledger.receipt(RfEvidence.BLE, new JSONObject().put("session", session).put("state", state)
                .put("at", System.currentTimeMillis()).put("last_sample", last)
                .put("detail", "Foreground Bluetooth report"));
    }

    private void radarError(String session) {
        main.post(() -> {
            if (!isDestroyed() && session.equals(radarSession))
                radarHealth.setText("Radar journal incomplete. The Bluetooth report has its own local archive.");
        });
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
        radar.display(false, false, null);
        String sid = radarSession, state = "completed".equals(reason) ? "complete" :
                reason.startsWith("stopped") ? "stopped" : "interrupted";
        long last = lastMeasurement;
        final long startedAt=radarStart,endedAt=System.currentTimeMillis();final boolean wasTruncated=truncated;
        journalWorker.execute(() -> {
            try { writeRadarHealth(sid, state, last); ledger.receipt("ble-window/"+sid,new JSONObject().put("state",state).put("start",startedAt).put("end",endedAt).put("truncated",wasTruncated)); SurveyLocation.complete(ledger,sid,"complete".equals(state)&&last>0); }
            catch (Exception failure) { radarError(sid); }
        });
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        try {
            savedReport=archive.save(buildReport());
            final String reportId="archive-"+savedReport.getFileName().toString().replace(".json","");
            journalWorker.execute(()->{try{ledger.receipt("ble-original/"+reportId,new JSONObject().put("survey",sid));}catch(Exception e){radarError(sid);}});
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
        progress.setMax(requestedSeconds);progress.setProgress((int)seconds);
        status.setText(ReportModel.human(outcome)+" · "+seconds+" / "+requestedSeconds+" s"+archiveStatus);
        long samples=0;for(Observation o:rows.values())samples+=o.count;
        StringBuilder summary=new StringBuilder(rows.size()+" addresses · "+samples+" samples");
        if(truncated)summary.append(" · address limit reached");
        if(rows.isEmpty())summary.append("\nInsufficient observations.");
        int shown=0;
        for(Observation o:sorted()){
            if(shown++==4)break;
            summary.append("\n").append(o.name.isEmpty()?o.address:DashboardActivity.safe(o.name)).append("  ·  ")
                .append(o.count).append(" samples  ·  ").append(Math.round(o.average())).append(" dBm");
        }
        if(rows.size()>4)summary.append("\nFour strongest shown. Inspect the saved survey for all observations.");
        results.setText(summary);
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
                if(id.matches("[0-9a-fA-F-]{36}"))labels.add(key+" "+SERVICES.getOrDefault(id.toLowerCase(java.util.Locale.ROOT),id));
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
    @Override protected void onDestroy() {
        journalWorker.execute(ledger::close);
        journalWorker.shutdown();
        super.onDestroy();
    }
}
