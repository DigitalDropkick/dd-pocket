package com.digitaldropkick.pocket;

import static com.digitaldropkick.pocket.ReceiverEvidence.*;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.location.LocationManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;
import android.telephony.CellInfo;
import android.telephony.TelephonyManager;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import org.json.JSONException;
import org.json.JSONObject;

/** One read-only snapshot. No collection registrations, radio commands, link tests or location requests. */
final class ReceiverRuntime {
    final List<Card> cards = new ArrayList<>();
    final long now = System.currentTimeMillis();
    private final long tick = SystemClock.elapsedRealtime();
    private final Context app;
    private final EnvironmentState live;
    private final SharedPreferences round, runtime;
    private final boolean active;
    private final String run, roundName;
    private final int boot;
    private SQLiteDatabase db;
    String overview;
    boolean allowCells;

    ReceiverRuntime(Context app, EnvironmentState live, boolean demo) {
        this.app = app;
        this.live = demo ? null : live;
        round = Rounds.prefs(app);
        runtime = app.getSharedPreferences(FieldCaptureService.PREF, 0);
        boot = android.provider.Settings.Global.getInt(app.getContentResolver(), "boot_count", -1);
        active = !demo && Rounds.active(app);
        run = active ? round.getString("id", "") : "";
        roundName = round.getBoolean("sweep", false) ? "Sweep"
                : round.getBoolean("guided", false) ? "Guided trial" : "Coverage cycle";
        PowerManager power = app.getSystemService(PowerManager.class);
        overview = "Snapshot " + instant(now) + " · Android " + Build.VERSION.RELEASE
                + " · interactive " + supported(() -> power.isInteractive()) + "\n" + FieldPower.thermal(power);
        if (demo) {
            overview += "\nTraining mode · field receipts and hardware checks hidden";
            return;
        }
        String hold = FieldPower.nativeHold(app);
        if (!hold.isEmpty()) overview += "\nNative hold · " + hold;
        if (active) overview += "\n" + roundName + " · " + Rounds.status(app);
        File path = app.getDatabasePath("rf-field-v1.db");
        if (path.isFile()) {
            try {
                // Opening via SQLiteOpenHelper would also run normal startup maintenance.
                db = SQLiteDatabase.openDatabase(path.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
            } catch (RuntimeException unavailable) {
                overview += "\nLocal receipts unavailable";
            }
        } else overview += "\nNo local field journal yet";
        try {
            JSONObject fault = receipt("journal_fault");
            if (fault.optLong("at") > 0) overview += "\nLast journal error " + age(fault.optLong("at"), now);
            androidSource(RfEvidence.BLE, bluetooth(false));
            androidSource(RfEvidence.WIFI, wifi());
            androidSource(PhoneBluetooth.CLASSIC, bluetooth(true));
            nativeWifi(hold);
            receivers();
            otherHardware();
        } finally {
            if (db != null) db.close();
        }
    }

    private static String state(BooleanSupplier read) {
        try { return read.getAsBoolean() ? "on" : "off"; }
        catch (RuntimeException unavailable) { return "unknown"; }
    }

    private static String supported(BooleanSupplier read) {
        try { return read.getAsBoolean() ? "yes" : "no"; }
        catch (RuntimeException unavailable) { return "unknown"; }
    }

    private boolean granted(String permission) {
        return app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private String permission(String permission) {
        return granted(permission) ? "granted" : "not granted";
    }

    private boolean has(String name) {
        return app.getPackageManager().hasSystemFeature(name);
    }

    private String feature(String name) {
        return has(name) ? "supported" : "not advertised";
    }

    private boolean location() {
        return app.getSystemService(LocationManager.class).isLocationEnabled();
    }

    private JSONObject row(String sql, String... args) {
        if (db != null) try (Cursor c = db.rawQuery(sql, args)) {
            if (c.moveToFirst()) return new JSONObject(c.getString(0));
        } catch (RuntimeException | JSONException unavailable) {
            if (!overview.contains("Incomplete receipts")) overview += "\nIncomplete receipts";
        }
        return new JSONObject();
    }

    private JSONObject receipt(String name) {
        return row("SELECT row FROM receipt WHERE name=?", name);
    }

    private long last(String sid, String src, String category) {
        if (db == null || sid.isEmpty()) return 0;
        try (Cursor c = db.rawQuery("SELECT t FROM observation WHERE sid=? AND src=? AND category=?"
                + " ORDER BY t DESC LIMIT 1", new String[]{sid, src, category})) {
            if (c.moveToFirst()) return c.getLong(0);
        } catch (RuntimeException unavailable) { /* Absent timing stays unknown. */ }
        return 0;
    }

    private JSONObject temporaryHealth(String src) {
        return live == null || live.health == null ? null : live.health.optJSONObject(src);
    }

    private String next(String key) {
        long when = round.getLong(key, 0);
        if (!active || when <= 0) return "";
        return when <= tick ? " · due when free" : " · next check in " + ((when - tick + 999) / 1000) + " s";
    }

    private void androidSource(String src, String hardware) {
        String lease = runtime.getString("id/" + src, "");
        boolean expired = !lease.isEmpty() && (boot < 0 || runtime.getLong("boot/" + src, -2) != boot
                || tick >= runtime.getLong("end/" + src, 0));
        if (expired) {
            lease = "";
            hardware += "\nExpired or unverifiable reservation · check save";
        }
        if (live != null && RfEvidence.recent(live.generated, now, HEARTBEAT)) {
            long[] stages = live.stages.get(src);
            if (stages != null && stages.length >= 6)
                hardware += "\nLive window · " + stages[4] + " rejected · " + stages[5] + " evicted";
        }
        if (PhoneBluetooth.CLASSIC.equals(src) && active) {
            boolean selected = round.getBoolean("classic", false);
            hardware += selected ? "\nInquiry selected" + (round.getInt("classicMinutes", 0) > 0
                    ? next("nextInquiry") : " · last 30 s if free") : "\nInquiry off in this cycle";
        }
        JSONObject m = db == null ? new JSONObject() : CaptureMetrics.latest(db, src);
        long legacy = m.length() == 0 ? last(receipt(src).optString("session"), src,
                RfEvidence.BLE.equals(src) ? "advertisement" : RfEvidence.WIFI.equals(src)
                        ? "platform_update" : "classic_response") : 0;
        cards.add(android(src, hardware, active ? roundName : "Android recorder", lease,
                temporaryHealth(src), m, legacy, now));
    }

    @SuppressLint("MissingPermission")
    private String bluetooth(boolean classic) {
        String role = classic ? "Active inquiry · requires operator selection and a free Bluetooth link"
                : "Advertisements · Bluetooth Mesh is distinct from Meshtastic";
        String text = role + "\n" + feature(classic ? PackageManager.FEATURE_BLUETOOTH
                : PackageManager.FEATURE_BLUETOOTH_LE)
                + " · scan " + permission(Manifest.permission.BLUETOOTH_SCAN)
                + " · connect " + permission(Manifest.permission.BLUETOOTH_CONNECT);
        try {
            BluetoothAdapter a = app.getSystemService(BluetoothManager.class).getAdapter();
            if (a == null) return text + "\nNo Android adapter available";
            text += "\nAdapter " + state(a::isEnabled);
            if (!granted(Manifest.permission.BLUETOOTH_CONNECT) || !a.isEnabled()) return text;
            if (classic) return text + " · system discovery " + state(a::isDiscovering)
                    + "\nAn owned inquiry pauses BLE. Other discovery may belong to another app.";
            return text + " · extended " + supported(a::isLeExtendedAdvertisingSupported)
                    + " · coded PHY " + supported(a::isLeCodedPhySupported)
                    + " · 2M PHY " + supported(a::isLe2MPhySupported)
                    + " · periodic " + supported(a::isLePeriodicAdvertisingSupported)
                    + "\nFilter offload " + supported(a::isOffloadedFilteringSupported)
                    + " · batch offload " + supported(a::isOffloadedScanBatchingSupported)
                    + "\nUnfiltered scans can suspend with the screen off. AD type filters can miss mesh-only fields.";
        } catch (RuntimeException unavailable) { return text + "\nBluetooth state unavailable"; }
    }

    private String wifi() {
        WifiManager wifi = app.getSystemService(WifiManager.class);
        String text = "Android managed scans · " + feature(PackageManager.FEATURE_WIFI)
                + "\nPrecise location " + permission(Manifest.permission.ACCESS_FINE_LOCATION)
                + " · Location " + state(this::location)
                + "\nRead " + permission(Manifest.permission.ACCESS_WIFI_STATE)
                + " · request " + permission(Manifest.permission.CHANGE_WIFI_STATE);
        if (wifi == null) return text + "\nWi-Fi service unavailable";
        return text + "\nWi-Fi " + state(wifi::isWifiEnabled)
                + " · throttling " + state(wifi::isScanThrottleEnabled)
                + "\n5 GHz " + supported(wifi::is5GHzBandSupported)
                + " · 6 GHz " + supported(wifi::is6GHzBandSupported)
                + "\nAndroid may return cached readings or decline a request.";
    }

    private void nativeWifi(String hold) {
        SharedPreferences bridge = MonitorBridge.prefs(app);
        String id = round.getString("nativeId", "");
        boolean own = RoundNative.owns(run, round.getString("nativeOwner", ""));
        boolean requested = active && round.getBoolean("root", false);
        JSONObject stream = receipt("beacon-stream");
        String sid = stream.optString("session");
        boolean matching = !sid.isEmpty() && (id.isEmpty() || id.equals(sid));
        boolean current = matching && RfEvidence.recent(stream.optLong("at"), now, HEARTBEAT)
                && "listening".equals(stream.optString("state"));
        String summary = !id.isEmpty() ? (own ? roundName : "Prior owner") + " · recovery guard held"
                : current ? "Recent listening receipt" : requested ? "Scheduled · awaiting slot"
                : MonitorBridge.pending(bridge, "start") ? "Backend request pending" : "No active slot confirmed";
        String detail = "Passive beacon monitor · Termux command permission " + permission(MonitorBridge.PERMISSION)
                + "\nLast backend match " + (MonitorBridge.result(bridge, "bridge").optBoolean("matched")
                        ? "reported" : "unverified") + " · current root access untested";
        if (requested) {
            int groupSize = round.getInt("groupSize", 0);
            detail += "\n" + SweepBudget.describe(round.getString("rootProfile", ""), groupSize);
            if (groupSize > 0) detail += "\nGroups completed " + round.getInt("nextGroup", 0);
            if (round.getLong("managedUntil", 0) > tick) detail += "\nManaged window" + next("managedUntil");
            if (round.getLong("nativeRetryAt", 0) > tick) detail += "\nPreflight" + next("nativeRetryAt");
            if (!hold.isEmpty()) detail += "\n" + hold;
        }
        if (!id.isEmpty()) {
            detail += "\nManaged Wi-Fi blocked until verified recovery" + next("recoveryRetryAt");
            if (!own) detail += "\nPrior reservation · status checks only";
        }
        JSONObject beacon = sid.isEmpty() ? new JSONObject() : row(
                "SELECT row FROM observation WHERE sid=? AND src=? AND category='beacon' ORDER BY t DESC LIMIT 1",
                sid, RfEvidence.NATIVE);
        detail += "\n\n" + (current ? "" : "Previous evidence · ")
                + nativeMeasurements(stream, beacon, now);
        String target = !id.isEmpty() ? id : bridge.getString("selected", sid);
        JSONObject result = new JSONObject();
        for (String action : new String[]{"session", "start", "stop"}) {
            JSONObject r = MonitorBridge.result(bridge, action);
            if (!target.isEmpty() && target.equals(r.optString("id"))) {
                if (result.length() == 0) result = r;
                if (RoundNative.verified(action, r, target, 0)) { result = r; break; }
            }
        }
        if (!sid.isEmpty() && !target.equals(sid)) detail += "\nSeparate selected session follows";
        cards.add(new Card("Native Wi-Fi", summary, detail + "\n" + dwells(result)));
    }

    private String usbStatus() {
        try {
            UsbManager manager = app.getSystemService(UsbManager.class);
            if (manager == null) return "USB host service unavailable";
            List<UsbDevice> radios = ReceiverService.radios(manager);
            int access = 0;
            for (UsbDevice device : radios) if (manager.hasPermission(device)) access++;
            return radios.size() + " supported attachments · " + access + " Android grants";
        } catch (RuntimeException unavailable) { return "USB enumeration unavailable"; }
    }

    private void receivers() {
        JSONObject s = row("SELECT body FROM receiver_run ORDER BY started DESC LIMIT 1");
        String holder = owner(s, run, roundName, now);
        String temp = temporary(temporaryHealth(RfEvidence.LORA), now);
        boolean radio = s.length() != 0 && s.optBoolean("radio", true);
        String radioState = !temp.isEmpty() ? "Temporary Live" : radio ? holder : "No USB session indicated";
        String detail = "External DDM1 · USB host " + feature(PackageManager.FEATURE_USB_HOST)
                + "\n" + usbStatus()
                + "\nHandset receiver only · station observations stay separate";
        if (!temp.isEmpty()) detail += "\n" + temp;
        if (radio) detail += "\n\n" + holder + "\n" + usb(s, now)
                + "\nLatest saved fresh RF measurement "
                + age(last(s.optString("id"), RfEvidence.LORA, "fresh"), now)
                + "\nRSSI and SNR describe the last link. A relay byte cannot identify a unique node.";
        if (active && round.getBoolean("wantCycleUsb", false)) detail += "\nReceiver lease" + next("usbNext");
        cards.add(new Card("USB LoRa · Meshtastic", radioState, detail));

        boolean gps = s.optInt("gps") == 1;
        JSONObject v = gps ? row("SELECT row FROM session_event WHERE sid=? AND kind='fix' ORDER BY seq DESC LIMIT 1",
                s.optString("id")) : new JSONObject();
        String fix = "Receiver position context · " + feature(PackageManager.FEATURE_LOCATION_GPS)
                + "\nPrecise location " + permission(Manifest.permission.ACCESS_FINE_LOCATION)
                + " · Location " + state(this::location) + " · GPS " + state(() ->
                        app.getSystemService(LocationManager.class).isProviderEnabled(LocationManager.GPS_PROVIDER));
        if (gps) {
            fix += "\nService · " + holder + "\nLatest saved fix " + age(RfEvidence.ms(v, "time"), now);
            if (RfEvidence.validFix(v)) fix += String.format(Locale.ROOT, " · accuracy ±%.1f m", v.optDouble("accuracy_m"))
                    + (v.optBoolean("mock") ? " · marked mock" : "");
            fix += "\nThe service heartbeat cannot verify GNSS reception. Callback time unavailable.";
        }
        cards.add(new Card("GNSS · GPS", gnss(s, v, now), fix));
    }

    private void otherHardware() {
        boolean cellular = has(Build.VERSION.SDK_INT >= 33
                ? PackageManager.FEATURE_TELEPHONY_RADIO_ACCESS : PackageManager.FEATURE_TELEPHONY);
        allowCells = cellular && granted(Manifest.permission.ACCESS_FINE_LOCATION)
                && "on".equals(state(this::location)) && app.getApplicationInfo().targetSdkVersion >= 29;
        cards.add(new Card("Cell infrastructure", cellular ? "Modem feature advertised" : "Radio access unverified",
                "Precise location " + permission(Manifest.permission.ACCESS_FINE_LOCATION)
                        + " · Location " + state(this::location)
                        + "\nOnly cached serving and neighbor infrastructure counts are available here."
                        + " No handset detection, cell identifiers or saved records."));
        cards.add(new Card("Other interfaces", "System features only",
                "NFC " + feature(PackageManager.FEATURE_NFC)
                        + " · permission " + permission(Manifest.permission.NFC) + " · no tag read"
                        + "\nWi-Fi Aware " + feature(PackageManager.FEATURE_WIFI_AWARE)
                        + " · Direct " + feature(PackageManager.FEATURE_WIFI_DIRECT)
                        + "\nWi-Fi RTT " + feature(PackageManager.FEATURE_WIFI_RTT)
                        + " · UWB " + feature(PackageManager.FEATURE_UWB)
                        + "\nRanging permission " + permission(Manifest.permission.UWB_RANGING)
                        + (Build.VERSION.SDK_INT >= 33 ? " · nearby Wi-Fi " + permission(Manifest.permission.NEARBY_WIFI_DEVICES) : "")
                        + "\nNo discovery, ranging or spectrum scan. Runtime support untested."));
    }

    // On Android Q+ targets this API returns existing cache only. Never request a radio refresh.
    @SuppressLint("MissingPermission")
    static String cachedCells(Context app) {
        try {
            if (Build.VERSION.SDK_INT < 29 || app.getApplicationInfo().targetSdkVersion < 29
                    || app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                    || !app.getSystemService(LocationManager.class).isLocationEnabled())
                return "Cell cache unavailable under current permissions";
            List<CellInfo> cache = app.getSystemService(TelephonyManager.class).getAllCellInfo();
            if (cache == null || cache.isEmpty()) return "Android supplied no cached cell information";
            int serving = 0, other = 0;
            long latest = 0, elapsed = SystemClock.elapsedRealtime();
            for (CellInfo row : cache) {
                if (row == null) continue;
                if (row.isRegistered()) serving++; else other++;
                long t = row.getTimestampMillis();
                if (t > 0 && t <= elapsed) latest = Math.max(latest, t);
            }
            return cells(serving, other, latest, elapsed);
        } catch (RuntimeException blocked) { return "Android blocked or could not provide the cell cache"; }
    }
}
