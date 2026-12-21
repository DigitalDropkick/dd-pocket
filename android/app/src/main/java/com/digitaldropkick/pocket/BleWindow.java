package com.digitaldropkick.pocket;

import android.bluetooth.le.ScanCallback;
import java.util.LinkedHashMap;
import java.util.Map;

/** One scanner generation. Callback order and display state are independent of measurement time. */
final class BleWindow {
    // Preserve the verified request until the controller's filtering limits have been exercised.
    static final int[] FILTER_TYPES = {1, 2, 3, 6, 7, 8, 9, 0x16, 0x20, 0x21, 0xff};
    static final String MESH = "meshFilter";
    static final String MESH_LABEL = "Request Mesh message and beacon filters";
    static final String MESH_NOTE = "Experimental screen-off BLE request for AD 2A and 2B. "
            + "Android may decline extra filters. A relay cannot identify a sender.";

    static int[] filters(boolean mesh) {
        if (!mesh) return FILTER_TYPES;
        int[] types = java.util.Arrays.copyOf(FILTER_TYPES, FILTER_TYPES.length + 2);
        types[FILTER_TYPES.length] = 0x2a;
        types[FILTER_TYPES.length + 1] = 0x2b;
        return types;
    }

    static final int MAX_KEYS = 2048;
    static final long RETRY_MS = 31_000;
    static final String BALANCED = "balancedBle";
    static final String OPTION = "Request balanced BLE on powered starts";
    static final String EXPLAIN = "More listening can use more power. At each scanner start, "
            + "Pocket checks external power, battery above 20% and Android thermal status. "
            + "It otherwise requests low power. Android can limit either mode, especially with the screen off.";

    static boolean balanced(boolean selected, boolean powered, int percent, int thermal, int retries) {
        return selected && powered && percent > 20 && percent <= 100 && retries == 0
                && thermal >= 0 && thermal <= android.os.PowerManager.THERMAL_STATUS_LIGHT;
    }

    static boolean transientStart(RuntimeException failure) {
        // Only the primary startScan call is eligible. Never retry policy or argument failures.
        return failure instanceof IllegalStateException && failure.getCause() == null;
    }

    static boolean transientFailure(int error) {
        return error == ScanCallback.SCAN_FAILED_APPLICATION_REGISTRATION_FAILED
                || error == ScanCallback.SCAN_FAILED_INTERNAL_ERROR
                || error == ScanCallback.SCAN_FAILED_OUT_OF_HARDWARE_RESOURCES
                || error == ScanCallback.SCAN_FAILED_SCANNING_TOO_FREQUENTLY;
    }

    static boolean canRetry(boolean transientFailure, int retries, long now, long end) {
        return transientFailure && retries >= 0 && retries < 2 && end - now > RETRY_MS + 1000;
    }
    enum Decision { ACCEPT, DUPLICATE, OUTSIDE }

    final BleOverlap overlap = new BleOverlap();
    private final long openedNanos;
    private final long wallOrigin;
    private final LinkedHashMap<String, Boolean> recent = new LinkedHashMap<>() {
        protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
            return size() > MAX_KEYS;
        }
    };

    BleWindow(long openedNanos, long wallOrigin) {
        this.openedNanos = openedNanos;
        this.wallOrigin = wallOrigin;
    }

    Decision check(String address, long measuredNanos, long nowNanos, long endMillis) {
        if (address == null || address.isEmpty() || measuredNanos <= 0
                || measuredNanos < openedNanos || measuredNanos > nowNanos
                || measuredNanos / 1_000_000L >= endMillis) return Decision.OUTSIDE;
        return recent.containsKey(address + "/" + measuredNanos)
                ? Decision.DUPLICATE : Decision.ACCEPT;
    }

    // Mark only decoded observations. A failed projection must not suppress a usable second callback.
    void remember(String address, long measuredNanos) {
        recent.put(address + "/" + measuredNanos, true);
    }

    long wallChange(long nowNanos, long nowMillis) {
        return nowMillis - wallOrigin - (nowNanos - openedNanos) / 1_000_000L;
    }
}
