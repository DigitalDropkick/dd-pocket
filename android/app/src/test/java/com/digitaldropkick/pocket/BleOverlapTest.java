package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public final class BleOverlapTest {
    private static final long MS = 1_000_000L;

    private static JSONObject reading() throws Exception {
        return new JSONObject().put("record_available", true).put("truncated", false)
                .put("data_status", 0).put("platform_rssi", -62).put("legacy", true)
                .put("connectable", false).put("primary_phy", 1).put("secondary_phy", 0)
                .put("ad_fields", new JSONArray().put(new JSONObject().put("type", 1).put("bytes", 1)))
                .put("raw_hex", "020106").put("raw_bytes", 3);
    }

    @Test public void oneToOneAcrossRegistrationsAndCrossedCallbacks() throws Exception {
        for (boolean direction : new boolean[]{true, false}) {
            BleOverlap gate = new BleOverlap();
            assertEquals(-1, gate.pair("a", 110 * MS, 112 * MS, direction, reading()));
            // A delayed opposite registration delivered after a screen transition.
            assertEquals(2 * MS, gate.pair("a", 108 * MS, 128 * MS, !direction, reading()));
            assertEquals(-1, gate.pair("a", 111 * MS, 129 * MS, !direction, reading()));
            assertEquals(-1, gate.pair("a", 112 * MS, 130 * MS, !direction, reading()));
            // Two plausible mates. Retain the observation.
            assertEquals(-1, gate.pair("a", 113 * MS, 131 * MS, direction, reading()));
        }
    }

    @Test public void onlyEqualCompletePublicScanResultsInsideBothWindows() throws Exception {
        BleOverlap gate = new BleOverlap();
        assertEquals(-1, gate.pair("a", MS, MS, true, reading()));
        assertEquals(-1, gate.pair("b", MS, MS, false, reading()));
        assertEquals(-1, gate.pair("a", MS, MS, false, null));
        for (JSONObject v : new JSONObject[]{
                reading().put("sid", 4), reading().put("legacy", false),
                reading().put("tx_dbm", -8), reading().put("primary_phy", 2),
                reading().put("secondary_phy", 2), reading().put("connectable", true),
                reading().put("periodic_interval_1_25ms", 8), reading().put("data_status", 2),
                reading().put("platform_rssi", -63), reading().put("malformed_ad", true),
                reading().put("truncated", true), reading().put("record_available", false),
                reading().put("raw_hex", "020104"), reading().put("raw_bytes", 7),
                reading().put("raw_hex", ""), reading().put("ad_fields", new JSONArray())}) {
            assertEquals(-1, gate.pair("a", MS + 100, MS + 200, false, v));
        }
        assertEquals(BleOverlap.MAX_SKEW_NS, gate.pair("a", MS + BleOverlap.MAX_SKEW_NS,
                MS + BleOverlap.MAX_DELIVERY_NS, false, reading()));
        gate = new BleOverlap();
        assertEquals(-1, gate.pair("a", MS, MS, false, reading()));
        assertEquals(-1, gate.pair("a", MS + BleOverlap.MAX_SKEW_NS + 1, 10 * MS, true, reading()));
        assertEquals(-1, gate.pair("a", MS + 1, MS + BleOverlap.MAX_DELIVERY_NS + 1, true, reading()));
    }

    @Test public void sameSubscriptionAndExactReplayCannotConsumeExtraSamples() throws Exception {
        BleWindow window = new BleWindow(MS, 100);
        BleOverlap gate = window.overlap;
        assertEquals(-1, gate.pair("a", 2 * MS, 3 * MS, false, reading()));
        window.remember("a", 2 * MS);
        assertEquals(BleWindow.Decision.DUPLICATE, window.check("a", 2 * MS, 4 * MS, 100));
        gate.exact("a", 2 * MS, true);
        assertEquals(-1, gate.pair("a", 3 * MS, 4 * MS, true, reading()));
        assertEquals(MS, gate.pair("a", 4 * MS, 5 * MS, false, reading()));
        window.remember("a", 4 * MS);
        assertEquals(BleWindow.Decision.DUPLICATE, window.check("a", 4 * MS, 7 * MS, 100));
        assertEquals(-1, gate.pair("a", 5 * MS, 6 * MS, false, reading()));
        assertEquals(-1, gate.pair("a", 5 * MS + 1, 7 * MS, false, reading()));
    }

    @Test public void historyWarnsWithoutRetroactivelyChangingCounts() throws Exception {
        CaptureMetrics metrics = new CaptureMetrics("Bluetooth LE", "bench", 100);
        metrics.callback(101, true);
        metrics.callback(102, false);
        metrics.overlap(150_000);
        metrics.accept(100, false);
        metrics.committed(100, 105, 105, 101);
        JSONObject row = metrics.snapshot(105, 105);
        assertEquals(2, row.getInt("callbacks"));
        assertEquals(1, row.getInt("ble_overlap_callbacks"));
        assertEquals(150_000, row.getInt("ble_overlap_max_skew_ns"));
        assertEquals(0, row.getInt("duplicates"));
        assertEquals(1, row.getInt("inserted"));
        assertTrue(CaptureMetrics.deliveries(row).contains("1 probable overlap"));
        row.remove("ble_overlap_version");
        assertTrue(CaptureMetrics.deliveries(row).contains("may include overlapping"));
        assertEquals("", CaptureMetrics.deliveries(row.put("filtered_callbacks", 2)));
        assertEquals("", CaptureMetrics.deliveries(row.put("source", "Android Wi-Fi")));
    }
}
