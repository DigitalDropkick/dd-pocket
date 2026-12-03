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
    private final Handler main = new Handler(Looper.getMainLooper());
    private HandlerThread ioThread;
    private Handler io;
    private RfLedger db;
    private RfFeed feeds;
    private BluetoothLeScanner scanner;
    private ScanCallback callback;
    private BroadcastReceiver wifiReceiver;
    private PowerManager.WakeLock wake;
    private long androidEnd, loraEnd, androidStart, leaseDeadline, loraStarted;
    private String androidId = "", loraId = "";
    private boolean foreground, destroyed;
    static volatile boolean observing;
    private final Map<String, Integer> samples =
            new HashMap<>(); // Access only on the journal thread.
    private final Set<String> active = new HashSet<>();

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        db = new RfLedger(this, false);
        feeds = new RfFeed(this, db);
        ioThread = new HandlerThread("rf-journal");
        ioThread.start();
        io = new Handler(ioThread.getLooper());
        wake =
                getSystemService(PowerManager.class)
                        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ddpocket:field-survey");
        wake.setReferenceCounted(false);
        getSystemService(NotificationManager.class)
                .createNotificationChannel(
                        new NotificationChannel(
                                CHANNEL, "Field observations", NotificationManager.IMPORTANCE_LOW));
        getSharedPreferences(PREF, 0).edit().remove("androidEnd").remove("loraEnd").apply();
    }

    private void notification() {
        PendingIntent open =
                PendingIntent.getActivity(
                        this,
                        0,
                        new Intent(this, CommandActivity.class),
                        PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, FieldCaptureService.class).setAction("stopAndroid");
        Notification.Builder b =
                new Notification.Builder(this, CHANNEL)
                        .setSmallIcon(R.drawable.pocket_mark)
                        .setContentTitle("DD Pocket field session")
                        .setContentText(
                                androidEnd > 0
                                        ? "Android observation session"
                                        : "Monitoring bounded USB survey")
                        .setContentIntent(open)
                        .setOnlyAlertOnce(true)
                        .setOngoing(true);
        if (androidEnd > 0)
            b.addAction(
                    0,
                    "Stop Android session",
                    PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_IMMUTABLE));
        startForeground(33, b.build());
        foreground = true;
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        String op = i == null ? "" : i.getAction();
        int seconds = i == null ? 0 : i.getIntExtra("seconds", 0);
        if ("stopAndroid".equals(op)) {
            endAndroid("stopped");
        } else if ("releaseLoRa".equals(op)) {
            loraEnd = 0;
            loraId = "";
        } else if ("observe".equals(op)
                && androidEnd == 0
                && Arrays.asList(30, 120, 300, 900).contains(seconds)) {
            androidStart = System.currentTimeMillis();
            androidEnd = SystemClock.elapsedRealtime() + seconds * 1000L;
            androidId = UUID.randomUUID().toString();
            notification();
            boolean ble = i.getBooleanExtra("ble", false), wifi = i.getBooleanExtra("wifi", false);
            String sid = androidId;
            long start = androidStart;
            io.post(
                    () -> {
                        samples.clear();
                        db.startRun(
                                sid,
                                start,
                                seconds,
                                (ble ? "BLE" : "")
                                        + (ble && wifi ? " + " : "")
                                        + (wifi ? "Android Wi-Fi" : ""));
                    });
            if (ble) startBle();
            if (i.getBooleanExtra("wifi", false)) startWifi();
            if (active.isEmpty()) endAndroid("failed");
        } else if ("lora".equals(op)
                && seconds >= 15
                && seconds <= 3600
                && i.getStringExtra("sid") != null
                && i.getStringExtra("sid").matches("[0-9a-f]{32}")) {
            loraId = i.getStringExtra("sid");
            loraStarted = SystemClock.elapsedRealtime();
            loraEnd = SystemClock.elapsedRealtime() + seconds * 1000L;
            notification();
        }
        update();
        return START_NOT_STICKY;
    }

    private void update() {
        main.removeCallbacks(tick);
        long now = SystemClock.elapsedRealtime();
        if (androidEnd > 0 && androidEnd <= now) endAndroid("complete");
        if (loraEnd <= now) {
            loraEnd = 0;
            loraId = "";
        }
        observing = androidEnd > 0;
        getSharedPreferences(PREF, 0)
                .edit()
                .putLong("androidEnd", androidEnd)
                .putLong("loraEnd", loraEnd)
                .putBoolean("managedSelected", wifiReceiver != null)
                .apply();
        long left = Math.max(androidEnd, loraEnd) - now;
        if (left <= 0) {
            if (wake.isHeld()) wake.release();
            if (foreground) stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return;
        }
        if (!wake.isHeld() || leaseDeadline != Math.max(androidEnd, loraEnd)) {
            leaseDeadline = Math.max(androidEnd, loraEnd);
            wake.acquire(left + 2000);
        }
        notification();
        main.postDelayed(tick, Math.min(5000, left));
    }

    private boolean refreshing;
    private final Runnable tick =
            new Runnable() {
                public void run() {
                    for (String src : active) {
                        boolean suspended =
                                src.equals(RfEvidence.BLE)
                                        && !getSystemService(PowerManager.class).isInteractive();
                        mark(
                                src,
                                suspended ? "screen_off" : "collecting",
                                suspended
                                        ? "Android suspends unfiltered BLE with the screen off"
                                        : "");
                    }
                    if (!refreshing) {
                        refreshing = true;
                        final String watch = loraId;
                        io.post(
                                () -> {
                                    boolean terminal = false;
                                    try {
                                        feeds.refresh();
                                        JSONObject h = db.receipts().optJSONObject("lora-feed"),
                                                s = h == null ? null : h.optJSONObject("session");
                                        boolean match =
                                                s != null && watch.equals(s.optString("id"));
                                        terminal =
                                                match
                                                        ? (!s.isNull("ended")
                                                                || "paused"
                                                                        .equals(
                                                                                s.optString(
                                                                                        "state"))
                                                                || !RfEvidence.recent(
                                                                        RfEvidence.ms(
                                                                                s, "heartbeat"),
                                                                        System.currentTimeMillis(),
                                                                        30000))
                                                        : SystemClock.elapsedRealtime()
                                                                        - loraStarted
                                                                > 30000;
                                    } catch (Exception ignored) {
                                    }
                                    final boolean release = terminal;
                                    main.post(
                                            () -> {
                                                refreshing = false;
                                                if (!destroyed && release && watch.equals(loraId)) {
                                                    loraEnd = 0;
                                                    loraId = "";
                                                    update();
                                                }
                                            });
                                });
                    }
                    update();
                }
            };

    private void mark(String src, String state, String detail) {
        String sid = androidId;
        long t = System.currentTimeMillis();
        io.post(
                () -> {
                    try {
                        db.receipt(
                                src,
                                new JSONObject()
                                        .put("state", state)
                                        .put("at", t)
                                        .put("session", sid)
                                        .put("detail", detail));
                    } catch (Exception ignored) {
                    }
                });
    }

    private void startBle() {
        try {
            BluetoothAdapter a = getSystemService(BluetoothManager.class).getAdapter();
            scanner = a == null ? null : a.getBluetoothLeScanner();
            if (scanner == null) throw new IllegalStateException();
            final String sid = androidId;
            callback =
                    new ScanCallback() {
                        @Override
                        public void onScanResult(int type, ScanResult r) {
                            if (callback != this) return;
                            persistBle(r, sid);
                        }

                        @Override
                        public void onBatchScanResults(List<ScanResult> batch) {
                            if (callback == this) for (ScanResult r : batch) persistBle(r, sid);
                        }

                        @Override
                        public void onScanFailed(int code) {
                            if (callback != this) return;
                            active.remove(RfEvidence.BLE);
                            callback = null;
                            mark(RfEvidence.BLE, "failed", "Android scan error " + code);
                            if (active.isEmpty()) endAndroid("failed");
                            update();
                        }
                    };
            scanner.startScan(
                    null,
                    new ScanSettings.Builder()
                            .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
                            .build(),
                    callback);
            active.add(RfEvidence.BLE);
            mark(RfEvidence.BLE, "collecting", "");
        } catch (RuntimeException e) {
            callback = null;
            mark(RfEvidence.BLE, "failed", "Adapter, location or scan permission unavailable");
        }
    }

    private static long wall(long elapsedMicros) {
        long age = SystemClock.elapsedRealtime() - elapsedMicros / 1000;
        return elapsedMicros > 0 && age >= 0 ? System.currentTimeMillis() - age : 0;
    }

    private void persistBle(ScanResult r, String sid) {
        final long stamp = r.getTimestampNanos() / 1000, at = wall(stamp);
        try {
            String addr = r.getDevice().getAddress();
            ScanRecord rec = r.getScanRecord();
            JSONObject e =
                    RfEvidence.event(
                                    RfEvidence.BLE,
                                    sid + "/" + addr + "/" + stamp,
                                    addr,
                                    rec == null || rec.getDeviceName() == null
                                            ? "BLE advertisement"
                                            : rec.getDeviceName(),
                                    at,
                                    "advertisement",
                                    r.getRssi(),
                                    1)
                            .put("session", sid)
                            .put(
                                    "bonded",
                                    r.getDevice().getBondState() == BluetoothDevice.BOND_BONDED);
            record(e);
        } catch (RuntimeException | JSONException ignored) {
        }
    }

    private void startWifi() {
        WifiManager w = getApplicationContext().getSystemService(WifiManager.class);
        try {
            if (!w.isWifiEnabled()) throw new IllegalStateException();
            wifiReceiver =
                    new BroadcastReceiver() {
                        @Override
                        public void onReceive(Context c, Intent i) {
                            if (WifiManager.WIFI_STATE_CHANGED_ACTION.equals(i.getAction())) {
                                if (w.isWifiEnabled()) {
                                    active.add(RfEvidence.WIFI);
                                    mark(RfEvidence.WIFI, "collecting", "Managed Wi-Fi restored");
                                } else {
                                    active.remove(RfEvidence.WIFI);
                                    mark(RfEvidence.WIFI, "unavailable", "Managed Wi-Fi disabled");
                                }
                                return;
                            }
                            if (WifiManager.SCAN_RESULTS_AVAILABLE_ACTION.equals(i.getAction())
                                    && i.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false))
                                sampleWifi(w, true);
                        }
                    };
            IntentFilter changes = new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION);
            changes.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
            registerReceiver(wifiReceiver, changes);
            active.add(RfEvidence.WIFI);
            mark(RfEvidence.WIFI, "collecting", "Passive Android scan broadcasts");
            sampleWifi(w, false);
        } catch (RuntimeException e) {
            active.remove(RfEvidence.WIFI);
            mark(RfEvidence.WIFI, "failed", "Managed Wi-Fi or location permission unavailable");
        }
    }

    private void sampleWifi(WifiManager w, boolean update) {
        String sid = androidId;
        try {
            List<android.net.wifi.ScanResult> results = w.getScanResults();
            for (android.net.wifi.ScanResult r : results) {
                long at = wall(r.timestamp);
                if (at <= 0 || r.BSSID == null) continue;
                JSONObject e =
                        RfEvidence.event(
                                        RfEvidence.WIFI,
                                        r.BSSID
                                                + "/"
                                                + android.provider.Settings.Global.getInt(
                                                        getContentResolver(), "boot_count", 0)
                                                + "/"
                                                + r.timestamp
                                                + "/"
                                                + r.frequency,
                                        r.BSSID,
                                        r.SSID == null ? "" : r.SSID,
                                        at,
                                        update && at >= androidStart
                                                ? "platform_update"
                                                : "platform_cache",
                                        r.level,
                                        1)
                                .put("mhz", r.frequency)
                                .put("session", sid);
                record(e);
            }
        } catch (SecurityException | JSONException e) {
            active.remove(RfEvidence.WIFI);
            mark(RfEvidence.WIFI, "failed", "Android scan results unavailable");
        }
    }

    private void record(JSONObject e) {
        io.post(
                () -> {
                    try {
                        String src = e.getString("src");
                        if (db.add(e) && RfEvidence.localRf(e))
                            samples.put(src, samples.getOrDefault(src, 0) + 1);
                    } catch (Exception failure) {
                        try {
                            db.receipt(
                                    "journal_fault",
                                    new JSONObject()
                                            .put("at", System.currentTimeMillis())
                                            .put("detail", "Observation write failed"));
                        } catch (Exception ignored) {
                        }
                    }
                });
    }

    private void endAndroid(String state) {
        if (callback != null && scanner != null)
            try {
                scanner.stopScan(callback);
            } catch (RuntimeException ignored) {
            }
        callback = null;
        if (wifiReceiver != null)
            try {
                unregisterReceiver(wifiReceiver);
            } catch (RuntimeException ignored) {
            }
        wifiReceiver = null;
        String sid = androidId;
        long now = System.currentTimeMillis();
        Set<String> ended = new HashSet<>(active);
        if (!sid.isEmpty())
            io.post(
                    () -> {
                        try {
                            int total = 0;
                            for (int n : samples.values()) total += n;
                            db.endRun(
                                    sid,
                                    state.equals("complete") && total == 0 ? "insufficient" : state,
                                    total,
                                    now);
                            for (String src : ended) {
                                int n = samples.getOrDefault(src, 0);
                                db.receipt(
                                        src,
                                        new JSONObject()
                                                .put("session", sid)
                                                .put("at", now)
                                                .put(
                                                        "state",
                                                        state.equals("complete") && n == 0
                                                                ? "insufficient"
                                                                : state)
                                                .put(
                                                        "detail",
                                                        n
                                                                + " verified RF rows · Android"
                                                                + " session ended"));
                            }
                        } catch (Exception ignored) {
                        }
                    });
        androidId = "";
        active.clear();
        androidEnd = 0;
        observing = false;
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        main.removeCallbacks(tick);
        endAndroid("interrupted");
        loraEnd = 0;
        loraId = "";
        getSharedPreferences(PREF, 0).edit().remove("androidEnd").remove("loraEnd").apply();
        if (wake.isHeld()) wake.release();
        io.post(() -> db.close());
        ioThread.quitSafely();
        super.onDestroy();
    }
}
