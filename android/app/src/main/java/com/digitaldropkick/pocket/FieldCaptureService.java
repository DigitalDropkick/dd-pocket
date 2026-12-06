package com.digitaldropkick.pocket;

import android.annotation.SuppressLint;
import android.app.*;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.*;
import android.os.*;

import org.json.*;

import java.util.*;

@SuppressLint("MissingPermission")
public final class FieldCaptureService extends Service {
    static final String PREF = "rf-runtime", CHANNEL = "rf-observation";
    static volatile boolean observing;
    final Handler main = new Handler(Looper.getMainLooper());
    HandlerThread thread;
    Handler io;
    RfLedger db;
    PowerManager.WakeLock wake;
    SharedPreferences prefs;
    final Map<String, Slot> runs = new LinkedHashMap<>();
    BluetoothLeScanner scanner;
    ScanCallback full, filtered;
    ManagedWifi wifiDiscovery;
    long nextWifiScan;
    PhoneBluetooth phone;
    long loraEnd, lease;
    String loraId = "";
    boolean restored, closing, locationForeground;
    // Android scanner callbacks run on the main looper. A completion enqueues its final batch
    // first.
    private final ArrayList<JSONObject> pendingRows = new ArrayList<>();
    private final Runnable flushRows = this::flush;
    private static final int BATCH_SIZE = 64, MAX_QUEUED_BATCHES = 8;
    private final java.util.concurrent.atomic.AtomicInteger queuedBatches =
            new java.util.concurrent.atomic.AtomicInteger();
    static final String[] TYPES = {RfEvidence.BLE, RfEvidence.WIFI, PhoneBluetooth.CLASSIC};

    static final class Slot {
        String source, id, detail = "Awaiting scanner";
        long start, end, last, boot;
        int seconds, retries;
        boolean ready;

        Slot(String source, String id, long start, long end, int seconds, long boot) {
            this.source = source;
            this.id = id;
            this.start = start;
            this.end = end;
            this.seconds = seconds;
            this.boot = boot;
        }
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences(PREF, 0);
        thread = new HandlerThread("rf-journal");
        thread.start();
        io = new Handler(thread.getLooper());
        db = new RfLedger(this, false);
        EnvironmentEngine.get(this).attach(this, null);
        wake =
                getSystemService(PowerManager.class)
                        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ddpocket:field-survey");
        wake.setReferenceCounted(false);
        getSystemService(NotificationManager.class)
                .createNotificationChannel(
                        new NotificationChannel(
                                CHANNEL, "Field observations", NotificationManager.IMPORTANCE_LOW));
    }

    void notification(String msg) {
        PendingIntent open =
                PendingIntent.getActivity(
                        this,
                        0,
                        new Intent(this, CommandActivity.class),
                        PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b =
                new Notification.Builder(this, CHANNEL)
                        .setSmallIcon(R.drawable.pocket_mark)
                        .setContentTitle("DD Pocket observations")
                        .setContentText(msg)
                        .setOnlyAlertOnce(true)
                        .setOngoing(true)
                        .setContentIntent(open);
        if (!runs.isEmpty())
            b.addAction(
                    0,
                    "Stop and save",
                    PendingIntent.getService(
                            this,
                            1,
                            new Intent(this, FieldCaptureService.class).setAction("stopAndroid"),
                            PendingIntent.FLAG_IMMUTABLE));
        int type = Build.VERSION.SDK_INT >= 34 ? android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0;
        if (locationForeground && checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            try {
                startForeground(33, b.build(), type | android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
                return;
            } catch (SecurityException restricted) { /* A background restart can lose while-in-use access. */ }
        }
        startForeground(33, b.build(), type);
    }

    long boot() {
        return android.provider.Settings.Global.getInt(getContentResolver(), "boot_count", -1);
    }

    @Override
    public int onStartCommand(Intent i, int flags, int start) {
        locationForeground =
                runs.containsKey(RfEvidence.WIFI)
                        || !prefs.getString("id/" + RfEvidence.WIFI, "").isEmpty()
                        || (i != null
                                && "observe".equals(i.getAction())
                                && i.getBooleanExtra("wifi", false));
        notification("Checking collector state");
        if (!restored) {
            restored = true;
            for (String key : prefs.getAll().keySet()) {
                if (key.startsWith("finish/")) io.post(() -> finishRecorded(key));
            }
            for (String src : TYPES) {
                String saved = prefs.getString("id/" + src, "");
                if (saved.isEmpty()) continue;
                Slot slot =
                        new Slot(
                                src,
                                saved,
                                prefs.getLong("start/" + src, 0),
                                prefs.getLong("end/" + src, 0),
                                prefs.getInt("seconds/" + src, 0),
                                prefs.getLong("boot/" + src, -1));
                runs.put(src, slot);
                if (slot.boot != boot()
                        || slot.end <= SystemClock.elapsedRealtime()
                        || src.equals(PhoneBluetooth.CLASSIC)) end(src, "interrupted");
                else {
                    begin(slot, true);
                }
            }
        }
        String op = i == null ? "" : i.getAction();
        int seconds = i == null ? 0 : i.getIntExtra("seconds", 0);
        if ("stopAndroid".equals(op)) {
            for (String src : new ArrayList<>(runs.keySet())) end(src, "stopped");
        }
        if ("stopSource".equals(op)) {
            Slot selected = runs.get(i.getStringExtra("source"));
            if (selected != null && (!i.hasExtra("sid") || selected.id.equals(i.getStringExtra("sid"))))
                end(selected.source, "stopped");
        }
        if ("observe".equals(op)
                && Arrays.asList(30, 120, 300, 900, 1800, 3600).contains(seconds)) {
            if (i.getBooleanExtra("ble", false) && !runs.containsKey(PhoneBluetooth.CLASSIC))
                add(RfEvidence.BLE, seconds);
            if (i.getBooleanExtra("wifi", false)) add(RfEvidence.WIFI, seconds);
            if (i.getBooleanExtra("classic", false) && !runs.containsKey(RfEvidence.BLE))
                add(PhoneBluetooth.CLASSIC, 30);
        }
        if ("lora".equals(op) && seconds >= 15 && seconds <= 3600) {
            loraId = i.getStringExtra("sid");
            loraEnd = SystemClock.elapsedRealtime() + seconds * 1000L;
        }
        if ("releaseLoRa".equals(op)) loraEnd = 0;
        main.removeCallbacks(tick);
        tick.run();
        return START_STICKY;
    }

    void add(String src, int seconds) {
        if (runs.containsKey(src)) return;
        Slot slot =
                new Slot(
                        src,
                        UUID.randomUUID().toString(),
                        System.currentTimeMillis(),
                        SystemClock.elapsedRealtime() + seconds * 1000L,
                        seconds,
                        boot());
        runs.put(src, slot);
        prefs.edit()
                .putString("id/" + src, slot.id)
                .putLong("start/" + src, slot.start)
                .putLong("end/" + src, slot.end)
                .putInt("seconds/" + src, seconds)
                .putLong("boot/" + src, slot.boot)
                .apply();
        begin(slot, false);
    }

    void begin(Slot slot, boolean restored) {
        if (restored) prefs.edit().putBoolean("gap/" + slot.id, true).apply();
        io.post(
                () -> {
                    try {
                        db.startRun(slot.id, slot.start, slot.seconds, slot.source);
                    } catch (RuntimeException failed) {
                        fault();
                        main.post(
                                () -> {
                                    if (runs.get(slot.source) == slot) end(slot.source, "failed");
                                });
                    }
                });
        journal(
                slot,
                restored ? "interruption" : "start",
                restored
                        ? "Service restored within original deadline"
                        : "Operator started collection");
        try {
            if (slot.source.equals(RfEvidence.WIFI)) startWifi(slot);
            else {
                if (phone == null) {
                    phone = new PhoneBluetooth(this, slot.id);
                    phone.start(slot.source.equals(PhoneBluetooth.CLASSIC));
                }
                if (slot.source.equals(RfEvidence.BLE)) startBle(slot);
                else {
                    slot.ready = true;
                    slot.detail = "Operator-requested Classic inquiry";
                }
            }
        } catch (Exception e) {
            slot.detail = "Android scanner unavailable or connection in use";
            journal(slot, "failed", slot.detail);
            end(slot.source, "failed");
        }
    }

    void journal(Slot s, String state, String detail) {
        long t = System.currentTimeMillis();
        io.post(
                () -> {
                    try {
                        db.journal(
                                s.id,
                                "receipt",
                                t,
                                new JSONObject()
                                        .put("state", state)
                                        .put("detail", detail)
                                        .put("at", t));
                    } catch (Exception e) {
                        fault();
                    }
                });
    }

    void fault() {
        try {
            db.receipt(
                    "journal_fault",
                    new JSONObject()
                            .put("at", System.currentTimeMillis())
                            .put("detail", "Local observation journal write failed"));
        } catch (Exception ignored) {
        }
    }

    void mark(String src, String state, String detail) {
        Slot s = runs.get(src);
        if (s == null) return;
        long at = System.currentTimeMillis(), latest = s.last;
        io.post(
                () -> {
                    try {
                        db.receipt(
                                src,
                                new JSONObject()
                                        .put("at", at)
                                        .put("session", s.id)
                                        .put("state", state)
                                        .put("last_sample", latest)
                                        .put("detail", detail));
                    } catch (Exception e) {
                        fault();
                    }
                });
    }

    final Runnable tick =
            new Runnable() {
                public void run() {
                    long now = SystemClock.elapsedRealtime(), end = 0;
                    Intent power =
                            registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                    for (Slot s : new ArrayList<>(runs.values())) {
                        if (now >= s.end || FieldPower.critical(power)) {
                            end(s.source, now >= s.end ? "complete" : "low_battery");
                            continue;
                        }
                        end = Math.max(end, s.end);
                        if (s.source.equals(RfEvidence.WIFI) && wifiDiscovery != null) updateWifi(s, now, false);
                        String detail = s.detail;
                        boolean screenOff =
                                s.source.equals(RfEvidence.BLE)
                                        && !getSystemService(PowerManager.class).isInteractive();
                        if (screenOff)
                            detail =
                                    filtered != null
                                            ? "Screen off · selected AD types; verify recent"
                                                  + " callbacks"
                                            : "Screen off · Android may suspend this scan";
                        mark(s.source, s.ready ? "collecting" : "unavailable", detail);
                    }
                    if (loraEnd > now) {
                        end = Math.max(end, loraEnd);
                    }
                    observing = !runs.isEmpty();
                    long androidEnd = 0;
                    for (Slot s : runs.values()) androidEnd = Math.max(androidEnd, s.end);
                    prefs.edit()
                            .putLong("androidEnd", androidEnd)
                            .putBoolean("managedSelected", runs.containsKey(RfEvidence.WIFI))
                            .putLong("loraEnd", loraEnd)
                            .apply();
                    if (end <= now) {
                        if (wake.isHeld()) wake.release();
                        stopForeground(STOP_FOREGROUND_REMOVE);
                        stopSelf();
                        return;
                    }
                    if (!wake.isHeld() || lease != end) {
                        lease = end;
                        wake.acquire(end - now + 2000);
                    }
                    notification(
                            (FieldPower.low(power) ? "Low battery · " : "")
                                    + (runs.isEmpty()
                                            ? "USB survey"
                                            : String.join(" · ", runs.keySet())));
                    main.postDelayed(this, Math.min(4000, end - now));
                }
            };

    void startBle(Slot slot) {
        BluetoothAdapter adapter = getSystemService(BluetoothManager.class).getAdapter();
        scanner = adapter == null ? null : adapter.getBluetoothLeScanner();
        if (scanner == null) throw new IllegalStateException();
        full = callback(slot, false);
        ScanSettings.Builder settings =
                new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER);
        if (adapter.isLeExtendedAdvertisingSupported())
            settings.setLegacy(false).setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED);
        scanner.startScan(null, settings.build(), full);
        if (Build.VERSION.SDK_INT >= 33) {
            List<ScanFilter> filters = new ArrayList<>();
            for (int ad : new int[] {1, 2, 3, 6, 7, 8, 9, 0x16, 0x20, 0x21, 0xff})
                filters.add(new ScanFilter.Builder().setAdvertisingDataType(ad).build());
            filtered = callback(slot, true);
            try {
                scanner.startScan(filters, settings.build(), filtered);
            } catch (RuntimeException e) {
                filtered = null;
                journal(slot, "coverage", "Screen-off filter registration unavailable");
            }
        }
        slot.ready = true;
        slot.detail = "All advertisements requested · Android callback timestamps";
    }

    ScanCallback callback(Slot slot, boolean background) {
        return new ScanCallback() {
            boolean valid() {
                return runs.get(slot.source) == slot && (background ? filtered : full) == this;
            }

            @Override
            public void onScanResult(int type, ScanResult r) {
                if (!valid()) return;
                boolean screen = getSystemService(PowerManager.class).isInteractive();
                if (background && screen || !background && !screen && filtered != null) return;
                try {
                    JSONObject e = BleEvents.observation(r, slot.id, slot.start, !screen, true);
                    if (e == null) return;
                    EnvironmentEngine.get(FieldCaptureService.this)
                            .bleSample(
                                    e.getString("addr"),
                                    r.getTimestampNanos(),
                                    SystemClock.elapsedRealtimeNanos(),
                                    r.getRssi());
                    slot.last = Math.max(slot.last, e.getLong("at"));
                    record(e);
                } catch (Exception failure) {
                    journal(slot, "decode_error", "Android advertisement metadata unavailable");
                }
            }

            @Override
            public void onBatchScanResults(List<ScanResult> batch) {
                for (ScanResult r : batch) onScanResult(0, r);
            }

            @Override
            public void onScanFailed(int error) {
                if (!valid()) return;
                journal(
                        slot,
                        "scan_failure",
                        (background ? "Screen-off" : "All-advertisement")
                                + " scanner error "
                                + error);
                if (background) {
                    filtered = null;
                    return;
                }
                stopBle();
                slot.ready = false;
                slot.detail = "Scanner error " + error;
                if (++slot.retries <= 2 && slot.end - SystemClock.elapsedRealtime() > 32000) {
                    main.postDelayed(
                            () -> {
                                if (runs.get(slot.source) != slot) return;
                                try {
                                    startBle(slot);
                                } catch (RuntimeException e) {
                                    end(slot.source, "failed");
                                }
                            },
                            31000);
                } else end(slot.source, "failed");
            }
        };
    }

    void stopBle() {
        if (scanner != null)
            for (ScanCallback cb : new ScanCallback[] {full, filtered})
                if (cb != null)
                    try {
                        scanner.stopScan(cb);
                    } catch (RuntimeException ignored) {
                    }
        full = null;
        filtered = null;
        scanner = null;
    }

    void startWifi(Slot slot) {
        wifiDiscovery = new ManagedWifi(this, slot.id, row -> {
            if (runs.get(slot.source) != slot) return;
            if (RfEvidence.localRf(row)) slot.last = Math.max(slot.last, row.optLong("at"));
            record(row);
        });
        wifiDiscovery.open();
        updateWifi(slot, SystemClock.elapsedRealtime(), true);
    }

    void updateWifi(Slot slot, long now, boolean first) {
        slot.ready = wifiDiscovery.prerequisite().isEmpty();
        if (slot.ready && (first || now >= nextWifiScan)) {
            nextWifiScan = now + ManagedWifi.SURVEY_INTERVAL;
            wifiDiscovery.request();
        }
        slot.detail = wifiDiscovery.health();
    }

    void record(JSONObject e) {
        pendingRows.add(e);
        if (pendingRows.size() >= BATCH_SIZE) flush();
        else if (pendingRows.size() == 1) main.postDelayed(flushRows, 200);
    }

    private void flush() {
        main.removeCallbacks(flushRows);
        if (pendingRows.isEmpty()) return;
        ArrayList<JSONObject> batch = new ArrayList<>(pendingRows);
        pendingRows.clear();
        int depth = queuedBatches.incrementAndGet();
        io.post(
                () -> {
                    try {
                        writeBatch(batch);
                    } finally {
                        queuedBatches.decrementAndGet();
                    }
                });
        // Close reception before accepting another batch. Everything accepted so far still drains.
        if (depth >= MAX_QUEUED_BATCHES) {
            for (Slot slot : new ArrayList<>(runs.values())) {
                slot.detail =
                        "Local writer backlog reached its limit; accepted batches are draining";
                end(slot.source, "partial");
            }
        }
    }

    private void writeBatch(List<JSONObject> batch) {
        try {
            android.database.sqlite.SQLiteDatabase sql = db.getWritableDatabase();
            sql.beginTransactionNonExclusive();
            try {
                Map<String, int[]> stats = new HashMap<>();
                for (JSONObject event : batch) {
                    int[] counts =
                            stats.computeIfAbsent(event.getString("session"), k -> new int[2]);
                    counts[0]++;
                    if (db.add(event)) counts[1]++;
                }
                for (Map.Entry<String, int[]> entry : stats.entrySet()) {
                    int[] c = entry.getValue();
                    sql.execSQL(
                            "INSERT INTO write_health VALUES(?,?,?,?,0) ON CONFLICT(sid) DO UPDATE"
                                + " SET received=received+excluded.received,inserted=inserted+excluded.inserted,duplicates=duplicates+excluded.duplicates",
                            new Object[] {entry.getKey(), c[0], c[1], c[0] - c[1]});
                }
                sql.setTransactionSuccessful();
            } finally {
                sql.endTransaction();
            }
        } catch (Exception failed) {
            fault();
            Map<String, Integer> lost = new HashMap<>();
            for (JSONObject row : batch) lost.merge(row.optString("session"), 1, Integer::sum);
            SharedPreferences.Editor saved = prefs.edit();
            for (Map.Entry<String, Integer> entry : lost.entrySet()) {
                String key = "lost/" + entry.getKey();
                saved.putLong(key, prefs.getLong(key, 0) + entry.getValue());
            }
            saved.commit();
            main.post(
                    () -> {
                        for (Slot slot : new ArrayList<>(runs.values()))
                            if (lost.containsKey(slot.id)) end(slot.source, "partial");
                    });
        }
    }

    void classicEnded() {
        end(PhoneBluetooth.CLASSIC, "complete");
    }

    void end(String src, String state) {
        Slot s = runs.get(src);
        if (s == null) return;
        runs.remove(src);
        flush();
        if (src.equals(RfEvidence.BLE)) stopBle();
        if (src.equals(RfEvidence.BLE) || src.equals(PhoneBluetooth.CLASSIC)) {
            if (phone != null) phone.close();
            phone = null;
        }
        if (src.equals(RfEvidence.WIFI) && wifiDiscovery != null) {
            if (!state.equals("partial")) s.detail = wifiDiscovery.health();
            wifiDiscovery.close();
            wifiDiscovery = null;
        }
        journal(s, state, s.detail);
        String key = "finish/" + s.id;
        try {
            JSONObject done =
                    new JSONObject()
                            .put("source", src)
                            .put("id", s.id)
                            .put("state", state)
                            .put("detail", s.detail)
                            .put("ended", System.currentTimeMillis());
            prefs.edit()
                    .putString(key, done.toString())
                    .remove("id/" + src)
                    .remove("end/" + src)
                    .apply();
            io.post(() -> finishRecorded(key));
        } catch (JSONException invalid) {
            fault();
        }
    }

    // Runs on the single journal worker, after the last batch, including after an interrupted
    // close.
    private void finishRecorded(String key) {
        try {
            String encoded = prefs.getString(key, "");
            if (encoded.isEmpty()) return;
            JSONObject done = new JSONObject(encoded);
            String id = done.getString("id");
            long lost = prefs.getLong("lost/" + id, 0);
            String state = done.getString("state"), detail = done.getString("detail");
            if (lost > 0) {
                state = "partial";
                detail = lost + " accepted observations could not be committed. " + detail;
            } else if (prefs.getBoolean("gap/" + id, false) && state.equals("complete")) {
                state = "partial";
                detail = "A service interruption left a coverage gap. " + detail;
            }
            boolean queued;
            android.database.sqlite.SQLiteDatabase sql = db.getWritableDatabase();
            sql.beginTransactionNonExclusive();
            try {
                if (lost > 0)
                    sql.execSQL(
                            "INSERT INTO write_health VALUES(?,?,0,0,?) ON CONFLICT(sid) DO UPDATE"
                                + " SET received=inserted+duplicates+excluded.failed,failed=excluded.failed",
                            new Object[] {id, lost, lost});
                db.finishSource(id, done.getString("source"), done.getLong("ended"), state, detail);
                queued = SurveyExports.recordCompletion(this, db, id, "android");
                sql.setTransactionSuccessful();
            } finally {
                sql.endTransaction();
            }
            prefs.edit().remove(key).remove("lost/" + id).remove("gap/" + id).apply();
            if (queued) SurveyExports.schedule(this);
        } catch (Exception failed) {
            fault(); // Leave the pending close intact for the next service start.
        }
    }

    @Override
    public void onDestroy() {
        main.removeCallbacks(tick);
        closing = true;
        EnvironmentEngine.get(this).detach(this, null);
        for (String src : new ArrayList<>(runs.keySet())) end(src, "interrupted");
        observing = false;
        if (wake.isHeld()) wake.release();
        io.post(() -> db.close());
        thread.quitSafely();
        super.onDestroy();
    }
}
