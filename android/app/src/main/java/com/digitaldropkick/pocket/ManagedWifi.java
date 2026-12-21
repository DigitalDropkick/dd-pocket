package com.digitaldropkick.pocket;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.*;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiManager;
import android.os.*;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Android framework scans on the associated interface. No Termux or root dependency. */
final class ManagedWifi {
    interface Sink {
        void observation(JSONObject row);
    }

    static final long SURVEY_INTERVAL = 60_000;
    private static final Pattern BSSID = Pattern.compile("(?i)(?:[0-9a-f]{2}:){5}[0-9a-f]{2}");
    static final long REQUEST_INTERVAL = 35_000;
    static final long REPLY_TIMEOUT = 16_000;
    private static long nextRequest; // Shared by both foreground entry points in this app process.
    private final Context app;
    private final WifiManager wifi;
    private final String session;
    private final Sink sink;
    private String throttle = "Throttle status unavailable";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, Long> latest = new HashMap<>();
    private boolean registered, cooling, paused;
    private Runnable completion;
    boolean registered() { return registered; }
    void onCompletion(Runnable listener) { completion = listener; }
    private long openedUs, requestUs, lastBroadcastWall, lastMeasurement, latestCache, resumedUs;
    private int cached, delivered;
    private String status = "Waiting for Android Wi-Fi";
    private final Runnable timeout =
            () -> {
                if (requestUs != 0) {
                    requestUs = 0;
                    status =
                            "No scan-completion broadcast within 16 s. Try again or wait for a"
                                + " platform scan.";
                }
            };

    ManagedWifi(Context c, String session, Sink sink) {
        app = c.getApplicationContext();
        wifi = app.getSystemService(WifiManager.class);
        this.session = session;
        this.sink = sink;
    }

    static long wall(long measurementUs, long elapsedUs, long wallMs) {
        if (measurementUs <= 0 || measurementUs > elapsedUs) return 0;
        long age = (elapsedUs - measurementUs) / 1000L;
        return age < wallMs ? wallMs - age : 0;
    }

    static boolean fresh(boolean successfulUpdate, long measurementUs, long openedUs, long nowUs) {
        return successfulUpdate
                && measurementUs > 0
                && measurementUs >= openedUs
                && measurementUs <= nowUs
                && nowUs - measurementUs <= RfEvidence.FRESH * 1000L;
    }

    String prerequisite() {
        if (wifi == null) return "Android Wi-Fi adapter unavailable.";
        if (app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED)
            return "Precise Location permission required. Open DD Pocket app permissions.";
        LocationManager location = app.getSystemService(LocationManager.class);
        if (location == null || !location.isLocationEnabled())
            return "Turn on Android Location to read nearby Wi-Fi.";
        return wifi.isWifiEnabled() ? "" : "Wi-Fi is off. Enable it in Android settings.";
    }

    int state() {
        return wifi == null ? WifiManager.WIFI_STATE_UNKNOWN : wifi.getWifiState();
    }

    static long surveyDue(long scheduled, long cooldown) {
        return Math.max(scheduled, cooldown);
    }

    long due(long scheduled) {
        return surveyDue(scheduled, nextRequest);
    }

    static boolean afterRecovery(long timestampUs, long resumedUs) {
        return resumedUs == 0 || timestampUs >= resumedUs;
    }

    // Only SweepReconnect can move an already-due request. Callbacks stay paused until recovery.
    @SuppressLint("MissingPermission")
    String recoveryRequest() {
        long now = SystemClock.elapsedRealtime();
        if (!paused || !registered || requestUs != 0 || now < nextRequest || !prerequisite().isEmpty())
            return "";
        nextRequest = now + SURVEY_INTERVAL;
        try {
            return wifi.startScan() ? "accepted" : "declined";
        } catch (RuntimeException unavailable) {
            return "unavailable";
        }
    }

    // Leave broadcasts registered, with no reads or measurements during a native lease.
    boolean pause(boolean value) {
        if (paused == value) return false;
        paused = value;
        requestUs = 0;
        cooling = false;
        handler.removeCallbacks(timeout);
        if (!paused) {
            openedUs = SystemClock.elapsedRealtimeNanos() / 1000;
            resumedUs = openedUs;
            status = "Managed Wi-Fi resumed. Waiting for a fresh result.";
        }
        return true;
    }

    void open() {
        if (registered) return;
        openedUs = SystemClock.elapsedRealtimeNanos() / 1000;
        IntentFilter filter = new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION);
        filter.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
        try {
            app.registerReceiver(receiver, filter);
            registered = true;
        } catch (RuntimeException unavailable) {
            status = "Android Wi-Fi callback registration failed. Reopen the scope to retry.";
            return;
        }
        try {
            if (wifi != null)
                throttle =
                        "Android scan throttling " + (wifi.isScanThrottleEnabled() ? "on" : "off");
        } catch (RuntimeException ignored) {
            /* Android can restrict this diagnostic. */
        }
        status = "Listening for platform scans.";
        if (!paused) read(false);
    }

    @SuppressLint("MissingPermission")
    void request() {
        String why = prerequisite();
        if (paused || !registered || !why.isEmpty()) {
            if (!why.isEmpty()) status = why;
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (requestUs != 0) return;
        cooling = now < nextRequest;
        if (cooling) {
            status = "Scan cooldown. Try again in " + ((nextRequest - now + 999) / 1000) + " s.";
            return;
        }
        nextRequest = now + REQUEST_INTERVAL;
        try {
            if (!wifi.startScan()) {
                status =
                        "Android declined the scan. Throttling, idle state or hardware can cause"
                            + " this.";
                read(false);
                return;
            }
            requestUs = SystemClock.elapsedRealtimeNanos() / 1000;
            status = "Scan requested. Waiting for Android results.";
            handler.postDelayed(timeout, REPLY_TIMEOUT);
        } catch (SecurityException denied) {
            status =
                    "Android denied this scan. Check precise Location permission and Android"
                        + " Location.";
        } catch (RuntimeException unavailable) {
            status = "Android scanner unavailable.";
        }
    }

    private final BroadcastReceiver receiver =
            new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    if (paused || !registered) return;
                    if (WifiManager.WIFI_STATE_CHANGED_ACTION.equals(intent.getAction())) {
                        status = prerequisite();
                        if (status.isEmpty())
                            status = "Wi-Fi enabled. Waiting for a platform scan.";
                        return;
                    }
                    if (!WifiManager.SCAN_RESULTS_AVAILABLE_ACTION.equals(intent.getAction()))
                        return;
                    boolean updated =
                            intent.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false);
                    if (completion != null) completion.run();
                    requestUs = 0;
                    cooling = false;
                    handler.removeCallbacks(timeout);
                    if (updated) lastBroadcastWall = System.currentTimeMillis();
                    status =
                            updated
                                    ? "Android reported a completed scan."
                                    : "Android reported no updated results. Previous readings"
                                          + " retain their timestamps.";
                    read(updated);
                }
            };

    @SuppressLint("MissingPermission")
    private void read(boolean updated) {
        String why = prerequisite();
        if (!why.isEmpty()) {
            status = why;
            return;
        }
        try {
            List<ScanResult> results = wifi.getScanResults();
            long elapsed = SystemClock.elapsedRealtimeNanos() / 1000,
                    now = System.currentTimeMillis();
            int cacheRows = 0, newRows = 0;
            long newest = 0;
            // Retain at most one prior timestamp per visible radio/frequency.
            Set<String> current = new HashSet<>();
            for (ScanResult r : results) {
                // A delayed broadcast must not reintroduce samples from the paused window as cache.
                if (!afterRecovery(r.timestamp, resumedUs)) continue;
                long when = wall(r.timestamp, elapsed, now);
                if (when == 0
                        || r.BSSID == null
                        || !BSSID.matcher(r.BSSID).matches()
                        || r.BSSID.equalsIgnoreCase("02:00:00:00:00:00")
                        || r.frequency <= 0
                        || r.level >= 0
                        || r.level < -127) continue;
                boolean live = fresh(updated, r.timestamp, openedUs, elapsed);
                if (!live) {
                    cacheRows++;
                    newest = Math.max(newest, when);
                }
                String key = r.BSSID.toUpperCase(Locale.ROOT) + "/" + r.frequency;
                // The same sample can first be read from cache, then confirmed by the framework.
                long tag = r.timestamp * 2 + (live ? 1 : 0);
                current.add(key);
                if (tag <= latest.getOrDefault(key, 0L)) continue;
                latest.put(key, tag);
                String kind = live ? "platform_update" : "platform_cache";
                JSONObject row =
                        RfEvidence.event(
                                        RfEvidence.WIFI,
                                        session + "/" + key + "/" + r.timestamp + "/" + kind,
                                        r.BSSID,
                                        r.SSID == null ? "" : r.SSID,
                                        when,
                                        kind,
                                        r.level,
                                        1)
                                .put("timestamp_source", "Android ScanResult.timestamp")
                                .put("read_ms", now)
                                .put("callback_ms", updated ? lastBroadcastWall : null)
                                .put("mhz", r.frequency)
                                .put("channel_width", r.channelWidth)
                                .put("center_freq0_mhz", r.centerFreq0)
                                .put("center_freq1_mhz", r.centerFreq1)
                                .put("timestamp_us", r.timestamp)
                                .put("read_elapsed_us", elapsed)
                                .put("platform_capabilities", r.capabilities)
                                .put("platform_ssid", r.SSID)
                                .put("passpoint", r.isPasspointNetwork())
                                .put("rtt_responder", r.is80211mcResponder())
                                .put("session", session)
                                .put(
                                        "capabilities",
                                        RfEvidence.bounded(
                                                r.capabilities == null ? "" : r.capabilities));
                try {
                    if (Build.VERSION.SDK_INT >= 33 && r.getWifiSsid() != null)
                        row.put("ssid_hex", SurveyExports.hex(r.getWifiSsid().getBytes()));
                    if (Build.VERSION.SDK_INT >= 33) row.put("security_types", new org.json.JSONArray(r.getSecurityTypes()));
                } catch (RuntimeException missing) {
                    row.put("platform_details_incomplete", true);
                }
                try { WifiMetadata.add(row, r, now); }
                catch (RuntimeException | JSONException malformed) {
                    row.put("wifi_decode_incomplete", true);
                }
                sink.observation(row);
                if (live) {
                    newRows++;
                    lastMeasurement = Math.max(lastMeasurement, when);
                }
            }
            latest.keySet().retainAll(current);
            cached = cacheRows;
            latestCache = newest;
            delivered += newRows;
            if (updated && newRows == 0)
                status = "Scan completed. No new, timestamp-verified AP measurements.";
        } catch (SecurityException blocked) {
            status =
                    "Android blocked scan results. Verify precise Location permission and the"
                        + " system Location switch.";
        } catch (RuntimeException | JSONException failure) {
            status = "Could not read Android scan results.";
        }
    }

    String health() {
        if (paused) return "Managed scans paused for native capture and restoration";
        String why = prerequisite();
        if (cooling) {
            long remaining = nextRequest - SystemClock.elapsedRealtime();
            status =
                    remaining > 0
                            ? "Scan cooldown · " + ((remaining + 999) / 1000) + " s."
                            : "Ready for another managed scan.";
            cooling = remaining > 0;
        }
        return (why.isEmpty() ? status : why)
                + "\nLast successful scan "
                + age(lastBroadcastWall)
                + " · newest measurement "
                + age(lastMeasurement)
                + " · "
                + delivered
                + " fresh measurements"
                + "\nCached rows "
                + cached
                + (cached == 0 ? "" : " · newest " + age(latestCache))
                + " · "
                + throttle;
    }

    private static String age(long t) {
        if (t == 0) return "unobserved";
        long seconds = Math.max(0, (System.currentTimeMillis() - t) / 1000);
        return android.text.format.DateFormat.format("HH:mm:ss", t) + " (" + seconds + " s ago)";
    }

    void close() {
        if (registered) app.unregisterReceiver(receiver);
        registered = false;
        completion = null;
        handler.removeCallbacks(timeout);
        requestUs = 0;
    }
}
