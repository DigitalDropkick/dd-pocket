package com.digitaldropkick.pocket;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.os.SystemClock;

import org.json.JSONException;
import org.json.JSONObject;

/** Projects one Android callback into the shared, private RF journal. */
final class BleEvents {
    static long wallMillis(long measuredNanos, long elapsedNanos, long wallNow) {
        if (measuredNanos <= 0 || measuredNanos > elapsedNanos) return 0;
        return wallNow - (elapsedNanos - measuredNanos) / 1_000_000L;
    }

    static JSONObject observation(
            ScanResult result,
            String session,
            long start,
            boolean screenOff,
            boolean includePayload)
            throws JSONException {
        return observation(result, session, start, screenOff, includePayload,
                SystemClock.elapsedRealtimeNanos(), System.currentTimeMillis());
    }

    // A recorder that already sampled the clocks must reuse that pair. Even a
    // second read in this method can cross the callback's millisecond boundary.
    static JSONObject observation(
            ScanResult result,
            String session,
            long start,
            boolean screenOff,
            boolean includePayload,
            long callbackNanos,
            long callbackMillis)
            throws JSONException {
        if (result == null || result.getDevice() == null) return null;
        long tick = result.getTimestampNanos();
        long at = wallMillis(tick, callbackNanos, callbackMillis);
        if (at <= 0 || at < start) return null;
        String address = result.getDevice().getAddress();
        ScanRecord record = result.getScanRecord();
        String name = null;
        try { if (record != null) name = record.getDeviceName(); }
        catch (RuntimeException ignored) { /* Preserve the buffer even without a name. */ }
        JSONObject event =
                RfEvidence.event(
                                RfEvidence.BLE,
                                session + "/" + address + "/" + tick,
                                address,
                                name == null ? "BLE advertisement" : name,
                                at,
                                "advertisement",
                                result.getRssi(),
                                1)
                        .put("session", session)
                        .put("timestamp_ns", tick)
                        .put("callback_elapsed_ns", callbackNanos)
                        .put("screen_off", screenOff);
        try {
            if (android.os.Build.VERSION.SDK_INT >= 35) {
                int type = result.getDevice().getAddressType();
                event.put(
                        "address_type",
                        type == BluetoothDevice.ADDRESS_TYPE_PUBLIC
                                ? "public"
                                : type == BluetoothDevice.ADDRESS_TYPE_RANDOM
                                        ? "random"
                                        : type == BluetoothDevice.ADDRESS_TYPE_ANONYMOUS
                                                ? "anonymous"
                                                : "unknown");
            }
            event.put("bonded", result.getDevice().getBondState() == BluetoothDevice.BOND_BONDED);
        } catch (SecurityException unavailable) {
            // RSSI remains a measurement when Android withholds the local bond table.
        }
        try {
            event.put("metadata", Advertisement.metadata(result, includePayload, "passive".equals(session)));
        } catch (RuntimeException | JSONException unavailable) {
            JSONObject fallback = new JSONObject().put("record_available", record != null)
                    .put("decode_incomplete", true);
            if (record != null) {
                try { BroadcastFields.advertisement(fallback, record.getBytes(), includePayload); }
                catch (RuntimeException missing) { fallback.put("byte_state", "unavailable"); }
            }
            event.put("metadata", fallback);
        }
        return event;
    }
}
