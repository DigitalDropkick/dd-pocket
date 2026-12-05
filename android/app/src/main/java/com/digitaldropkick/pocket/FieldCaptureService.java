package com.digitaldropkick.pocket;

import android.annotation.SuppressLint;
import android.app.*;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.*;
import android.net.wifi.WifiManager;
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
    RfFeed feeds;
    PowerManager.WakeLock wake;
    SharedPreferences prefs;
    final Map<String, Slot> runs = new LinkedHashMap<>();
    BluetoothLeScanner scanner;
    ScanCallback full, filtered;
    BroadcastReceiver wifiReceiver;
    PhoneBluetooth phone;
    long loraEnd, lease;
    String loraId = "";
    boolean refreshing, restored, closing;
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
        feeds = new RfFeed(this, db);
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
        startForeground(33, b.build());
    }

    long boot() {
        return android.provider.Settings.Global.getInt(getContentResolver(), "boot_count", -1);
    }

    @Override
    public int onStartCommand(Intent i, int flags, int start) {
        notification("Checking collector state");
        if (!restored) {
            restored = true;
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
        if ("stopSource".equals(op)) end(i.getStringExtra("source"), "stopped");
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
        io.post(() -> db.startRun(slot.id, slot.start, slot.seconds, slot.source));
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
                        if (!refreshing) {
                            refreshing = true;
                            io.post(
                                    () -> {
                                        try {
                                            feeds.refresh();
                                        } catch (Exception ignored) {
                                        }
                                        main.post(() -> refreshing = false);
                                    });
                        }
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
                long stamp = r.getTimestampNanos() / 1000, at = wall(stamp);
                if (at < slot.start) return;
                try {
                    String addr = r.getDevice().getAddress();
                    ScanRecord adv = r.getScanRecord();
                    JSONObject e =
                            RfEvidence.event(
                                            RfEvidence.BLE,
                                            slot.id + "/" + addr + "/" + stamp,
                                            addr,
                                            adv == null || adv.getDeviceName() == null
                                                    ? "BLE advertisement"
                                                    : adv.getDeviceName(),
                                            at,
                                            "advertisement",
                                            r.getRssi(),
                                            1)
                                    .put("session", slot.id)
                                    .put(
                                            "bonded",
                                            r.getDevice().getBondState()
                                                    == BluetoothDevice.BOND_BONDED)
                                    .put("screen_off", !screen)
                                    .put("metadata", Advertisement.metadata(r));
                    slot.last = Math.max(slot.last, at);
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

    static long wall(long us) {
        long age = SystemClock.elapsedRealtime() - us / 1000;
        return us > 0 && age >= 0 ? System.currentTimeMillis() - age : 0;
    }

    void startWifi(Slot slot) {
        WifiManager w = getApplicationContext().getSystemService(WifiManager.class);
        wifiReceiver =
                new BroadcastReceiver() {
                    public void onReceive(Context c, Intent i) {
                        if (runs.get(slot.source) != slot) return;
                        slot.ready = w.isWifiEnabled();
                        slot.detail =
                                slot.ready
                                        ? "Passive Android scan broadcasts"
                                        : "Managed Wi-Fi disabled";
                        if (WifiManager.SCAN_RESULTS_AVAILABLE_ACTION.equals(i.getAction())
                                && i.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false))
                            wifi(slot, w, true);
                    }
                };
        IntentFilter f = new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION);
        f.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
        registerReceiver(wifiReceiver, f);
        slot.ready = w.isWifiEnabled();
        slot.detail = slot.ready ? "Passive Android scan broadcasts" : "Managed Wi-Fi disabled";
        if (slot.ready) wifi(slot, w, false);
    }

    void wifi(Slot slot, WifiManager w, boolean update) {
        try {
            for (android.net.wifi.ScanResult r : w.getScanResults()) {
                long at = wall(r.timestamp);
                if (at <= 0 || r.BSSID == null) continue;
                boolean fresh = update && at >= slot.start;
                if (fresh) slot.last = Math.max(slot.last, at);
                record(
                        RfEvidence.event(
                                        RfEvidence.WIFI,
                                        slot.id
                                                + "/"
                                                + r.BSSID
                                                + "/"
                                                + r.timestamp
                                                + "/"
                                                + r.frequency,
                                        r.BSSID,
                                        r.SSID == null ? "" : r.SSID,
                                        at,
                                        fresh ? "platform_update" : "platform_cache",
                                        r.level,
                                        1)
                                .put("mhz", r.frequency)
                                .put("channel_width", r.channelWidth)
                                .put(
                                        "capabilities",
                                        RfEvidence.bounded(
                                                r.capabilities == null ? "" : r.capabilities))
                                .put("session", slot.id));
            }
        } catch (Exception e) {
            slot.ready = false;
            slot.detail = "Android scan results unavailable";
            journal(slot, "unavailable", slot.detail);
        }
    }

    void record(JSONObject e) {
        io.post(
                () -> {
                    try {
                        db.add(e);
                    } catch (Exception failure) {
                        fault();
                    }
                });
    }

    void classicEnded() {
        end(PhoneBluetooth.CLASSIC, "complete");
    }

    void end(String src, String state) {
        Slot s = runs.get(src);
        if (s == null) return;
        if (src.equals(RfEvidence.BLE)) stopBle();
        if (src.equals(RfEvidence.BLE) || src.equals(PhoneBluetooth.CLASSIC)) {
            if (phone != null) phone.close();
            phone = null;
        }
        if (src.equals(RfEvidence.WIFI) && wifiReceiver != null) {
            unregisterReceiver(wifiReceiver);
            wifiReceiver = null;
        }
        journal(s, state, s.detail);
        runs.remove(src);
        prefs.edit().remove("id/" + src).remove("end/" + src).apply();
        long t = System.currentTimeMillis();
        io.post(
                () -> {
                    android.database.sqlite.SQLiteDatabase sql = db.getWritableDatabase();
                    boolean queued;
                    sql.beginTransaction();
                    try {
                        db.finishSource(s.id, src, t, state, s.detail);
                        queued = SurveyExports.recordCompletion(this, db, s.id, "android");
                        sql.setTransactionSuccessful();
                    } catch (Exception e) {
                        fault();
                        return;
                    } finally {
                        sql.endTransaction();
                    }
                    if (queued) SurveyExports.schedule(this);
                });
    }

    @Override
    public void onDestroy() {
        main.removeCallbacks(tick);
        closing = true;
        for (String src : new ArrayList<>(runs.keySet())) end(src, "interrupted");
        observing = false;
        if (wake.isHeld()) wake.release();
        io.post(() -> db.close());
        thread.quitSafely();
        super.onDestroy();
    }
}
