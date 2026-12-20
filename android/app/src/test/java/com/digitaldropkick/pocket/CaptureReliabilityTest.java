package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public final class CaptureReliabilityTest {
    @Test public void balancedListeningIsExplicitAndRequiresKnownPowerAndThermalHeadroom() throws Exception {
        assertTrue(BleWindow.balanced(true, true, 90, 0, 0));
        assertTrue(BleWindow.balanced(true, true, 21, 1, 0));
        assertFalse(BleWindow.balanced(false, true, 90, 0, 0));
        assertFalse(BleWindow.balanced(true, false, 90, 0, 0));
        assertFalse(BleWindow.balanced(true, true, 90, 0, 1));
        for (int power : new int[]{-1, 0, 5, 20, 101})
            assertFalse(BleWindow.balanced(true, true, power, 0, 0));
        for (int heat : new int[]{-1, 2, 3, 6})
            assertFalse(BleWindow.balanced(true, true, 90, heat, 0));
        CaptureMetrics m = new CaptureMetrics("Bluetooth LE","slot",1);
        m.bleRequest(true);
        m.bleRequest(false);
        JSONObject snapshot = m.snapshot(2, 2);
        assertEquals(1, snapshot.getInt("ble_balanced_requests"));
        assertEquals(1, snapshot.getInt("ble_low_power_requests"));
    }
    private static final long MS = 1_000_000L;

    @Test public void onlyTransientPrimaryFailuresHaveABoundedRetryWindow() {
        assertTrue(BleWindow.transientStart(new IllegalStateException()));
        assertFalse(BleWindow.transientStart(new IllegalArgumentException()));
        assertFalse(BleWindow.transientStart(new SecurityException()));
        assertFalse(BleWindow.transientStart(new IllegalStateException(new SecurityException())));
        assertFalse(BleWindow.transientStart(new UnsupportedOperationException()));
        for (int code : new int[]{2, 3, 5, 6}) assertTrue(BleWindow.transientFailure(code));
        for (int code : new int[]{-1, 0, 1, 4, 7}) assertFalse(BleWindow.transientFailure(code));
        assertFalse(BleWindow.canRetry(false, 0, 1, 90_000));
        assertFalse(BleWindow.canRetry(true, 0, 1, 32_001));
        assertTrue(BleWindow.canRetry(true, 0, 1, 32_002));
        assertTrue(BleWindow.canRetry(true, 1, 1, 32_002));
        assertFalse(BleWindow.canRetry(true, 2, 1, 90_000));
        assertFalse(BleWindow.balanced(true, true, 80, 0, 2));
    }

    @Test public void recoveredScanStillMarksPartialAndCoalescesRetriesUntilFreshData() throws Exception {
        CaptureMetrics m = new CaptureMetrics("Bluetooth LE", "run", 1);
        assertEquals("complete", m.closingState("complete"));
        m.bleRequest(true);
        m.bleGap();
        m.transition("retry pending", "", false, 3, 3, 31_003);
        m.bleRequest(false);
        m.bleGap();
        m.accept(4, true);
        m.bleGap();
        assertEquals(1, m.bleGaps());
        assertEquals(0, m.snapshot(5, 5).getJSONArray("interval_modes").length());
        m.transition("collecting", "", true, 62_003, 62_003, 0);
        m.accept(62_004, false);
        assertEquals("partial", m.closingState("complete"));
        for (String state : new String[]{"failed", "stopped", "interrupted", "low_battery"})
            assertEquals(state, m.closingState(state));
        m.bleGap();
        JSONObject summary = m.snapshot(63_000, 63_000);
        assertEquals(2, summary.getInt("ble_scan_gaps"));
        assertTrue(CaptureMetrics.describe(summary, 63_000).contains("BLE scan gaps 2"));
    }

    @Test public void intervalModesAlignAcrossClassicPausesClockChangesAndTruncation() throws Exception {
        CaptureMetrics m = new CaptureMetrics("Bluetooth LE", "run", 0);
        for (int n = 0; n < 70; n++) {
            m.bleRequest(n % 2 == 0);
            m.transition("open", "", true, 1_000 - n, n * 10, 0);
            if (n < 69) m.transition("Classic", "", false, 1_005 - n, n * 10 + 5, 0);
        }
        JSONObject snapshot = m.snapshot(999, 695);
        JSONArray modes = snapshot.getJSONArray("interval_modes"), spans = snapshot.getJSONArray("intervals");
        assertEquals(65, modes.length());
        assertEquals(modes.length(), spans.length());
        for (int index = 0; index < modes.length(); index++) {
            JSONArray interval = spans.getJSONArray(index);
            assertEquals(3, interval.length());
            int n = 1_000 - interval.getInt(0);
            assertEquals(n % 2 == 0 ? "balanced" : "low_power", modes.getString(index));
            assertEquals(5, interval.getLong(2));
        }
        assertTrue(spans.getJSONArray(64).isNull(1));
        assertEquals(0, snapshot.getInt("ble_scan_gaps"));
        CaptureMetrics other = new CaptureMetrics("other", "run", 0);
        other.mode("arbitrary descriptive detail", "");
        other.transition("open", "", true, 1, 1, 0);
        assertEquals("unknown", other.snapshot(2, 2).getJSONArray("interval_modes").getString(0));
    }

    @Test public void eitherSubscriptionMayDeliverFirstAcrossDisplayChanges() {
        BleWindow window = new BleWindow(5 * MS, 1_000);
        long measured = 7 * MS + 101;
        // The display changed during delivery. Only the exact measurement key is deduplicated.
        for (String address : new String[]{"a", "b"}) {
            assertEquals(BleWindow.Decision.ACCEPT, window.check(address, measured, 30 * MS, 80));
            window.remember(address, measured);
            assertEquals(BleWindow.Decision.DUPLICATE, window.check(address, measured, 60 * MS, 80));
            assertEquals(BleWindow.Decision.ACCEPT, window.check(address, measured + 1, 60 * MS, 80));
        }
        assertEquals(BleWindow.Decision.ACCEPT, window.check("a", 6 * MS, 60 * MS, 80));
        assertEquals(0, window.wallChange(60 * MS, 1_055));
        assertEquals(-3_000, window.wallChange(60 * MS, -1_945));
        assertEquals(2_000, window.wallChange(60 * MS, 3_055));
    }

    @Test public void rejectInvalidTimeOldRegistrationsAndExclusiveDeadline() {
        BleWindow window = new BleWindow(100 * MS, 20_000);
        assertEquals(BleWindow.Decision.ACCEPT, window.check("a", 100 * MS, 101 * MS, 200));
        assertEquals(BleWindow.Decision.ACCEPT, window.check("a", 200 * MS - 1, 210 * MS, 200));
        for (long tick : new long[]{-1, 0, 100 * MS - 1, 200 * MS, 211 * MS})
            assertEquals(BleWindow.Decision.OUTSIDE, window.check("a", tick, 210 * MS, 200));
        assertEquals(BleWindow.Decision.OUTSIDE, window.check(null, 110 * MS, 112 * MS, 200));
        assertEquals(BleWindow.Decision.OUTSIDE, window.check("a", 109 * MS, 108 * MS, 200));
        BleWindow resumed = new BleWindow(120 * MS, 20_020);
        assertEquals(BleWindow.Decision.OUTSIDE, resumed.check("a", 110 * MS, 150 * MS, 200));
    }

    @Test public void recentKeyMemoryIsBoundedAndFilterSelectionDoesNotExpand() {
        BleWindow window = new BleWindow(1, 0);
        for (int i = 1; i <= BleWindow.MAX_KEYS + 1; i++) window.remember("a", i);
        assertEquals(BleWindow.Decision.ACCEPT, window.check("a", 1, MS, 2));
        assertEquals(BleWindow.Decision.DUPLICATE, window.check("a", 2, MS, 2));
        assertArrayEquals(new int[]{1, 2, 3, 6, 7, 8, 9, 0x16, 0x20, 0x21, 0xff},
                BleWindow.FILTER_TYPES);
    }

    @Test public void registrationAndCommitAreIndependentOfPlatformCacheAndErrors() throws Exception {
        CaptureMetrics m = new CaptureMetrics("receiver", "run", 1000);
        m.mode("requested", "filter requested");
        m.transition("collecting", "waiting", true, 1_000, 5_000, 0);
        m.callback(1_050, true);
        m.accept(800, true);
        JSONObject first = m.snapshot(1_050, 5_050);
        assertEquals(1, first.getLong("cached"));
        assertEquals(0, first.getLong("accepted"));
        assertEquals(0, first.getLong("committed_measurement_ms"));
        assertEquals(0, first.getLong("last_commit_ms"));
        assertEquals(-1, first.getLong("last_commit_lag_ms"));
        m.filter("failed");
        m.callback(1_080, false);
        m.accept(1_065, false);
        assertEquals(1_065, m.snapshot(1_081, 5_081).getLong("last_measured_ms"));
        assertEquals(0, m.snapshot(1_081, 5_081).getLong("last_commit_ms"));
        m.committed(1_065, 1_300, 5_300, 5_080);
        m.accept(1_035, false);
        m.committed(1_035, 1_310, 5_310, 5_200);
        m.queue(3);
        m.queue(1);
        m.reject(true);
        m.reject(false);
        m.accept(1_400, false);
        m.fail();
        JSONObject row = m.snapshot(1_420, 5_420);
        assertEquals("failed", row.getString("filter_status"));
        assertEquals(2, row.getLong("callbacks"));
        assertEquals(1, row.getLong("filtered_callbacks"));
        assertEquals(3, row.getLong("accepted"));
        assertEquals(2, row.getLong("inserted"));
        assertEquals(1_400, row.getLong("last_measured_ms"));
        assertEquals(1_065, row.getLong("committed_measurement_ms"));
        assertEquals(1_310, row.getLong("last_commit_ms"));
        assertEquals(110, row.getLong("last_commit_lag_ms"));
        assertEquals(220, row.getLong("max_commit_lag_ms"));
        assertEquals(330, row.getLong("commit_lag_total_ms"));
        assertEquals(2, row.getLong("commit_lag_count"));
        assertEquals(3, row.getLong("queue_peak"));
        for (String field : new String[]{"failed", "duplicates", "rejected"})
            assertEquals(1, row.getLong(field));
        assertEquals("unknown", row.getString("rf_loss"));
    }

    @Test public void pausesAndRestartsCannotInflateRegisteredTimeOrFutureOpportunities() throws Exception {
        CaptureMetrics m = new CaptureMetrics("receiver", "run", 1_000);
        m.interrupted();
        m.transition("collecting", "", true, 1_010, 5_010, 0);
        m.transition("collecting", "", true, 1_100, 5_100, 0);
        m.transition("paused", "Classic inquiry", false, 1_160, 5_160, 35_160);
        JSONObject pause = m.snapshot(2_500, 6_500);
        assertTrue(pause.getBoolean("interrupted"));
        assertFalse(pause.getBoolean("listener_registered"));
        assertEquals(150, pause.getLong("active_ms"));
        assertEquals(31_160, pause.getLong("next_ms"));
        assertTrue(CaptureMetrics.describe(pause, 2_600).contains("Next check"));
        assertFalse(CaptureMetrics.describe(pause, 19_000).contains("Next check"));
        assertTrue(CaptureMetrics.describe(pause, 19_000).contains("Previous receipt"));
        m.transition("collecting", "", true, 4_000, 8_000, 0);
        JSONObject resumed = m.snapshot(4_020, 8_020);
        JSONArray spans = resumed.getJSONArray("intervals");
        assertEquals(2, spans.length());
        assertEquals(150, spans.getJSONArray(0).getLong(2));
        assertTrue(spans.getJSONArray(1).isNull(1));
        assertEquals(170, resumed.getLong("active_ms"));
        // A wall-clock correction during reception cannot change monotonic duration.
        m.transition("complete", "", false, 3_500, 8_060, 0);
        assertEquals(210, m.snapshot(8_888, 9_000).getLong("active_ms"));
    }

    @Test public void compactIntervalsPreserveTotalTimeAndReportTruncation() throws Exception {
        CaptureMetrics m = new CaptureMetrics("receiver", "run", 1_000);
        for (int n = 0; n < 70; n++) {
            m.transition("open", "", true, 1_000 + n * 10, n * 10, 0);
            m.transition("pause", "", false, 1_005 + n * 10, n * 10 + 5, 0);
        }
        JSONObject row = m.snapshot(2_000, 900);
        assertEquals(64, row.getJSONArray("intervals").length());
        assertEquals(6, row.getInt("omitted_intervals"));
        assertEquals(350, row.getLong("active_ms"));
    }

    @Test public void sparseCoverageEventsSurviveSerializationWithDistinctStableIds() throws Exception {
        JSONObject first = CoverageOutbox.event("receiver", "pause", 10, 1);
        JSONObject copy = new JSONObject(first.toString());
        JSONObject second = CoverageOutbox.event("receiver", "resume", 10, 2);
        assertEquals(first.getString("receipt_id"), copy.getString("receipt_id"));
        assertNotEquals(copy.getString("receipt_id"), second.getString("receipt_id"));
        assertEquals(1, copy.getLong("elapsed_ms"));
        assertEquals("coverage", copy.getString("state"));
    }

    @Test public void terminalReceiptAndOwnerAreSeparateFromAdvancePermission() throws Exception {
        JSONObject proof = new JSONObject().put("outcome", "verified");
        JSONObject row = new JSONObject().put("id", "owned").put("recovery", proof);
        assertFalse(RoundNative.verified("start", row, "owned", 1));
        for (String state : new String[]{"", "unknown", "checking", "starting", "listening",
                "restoring", "stop_requested", "recovery_unverified", "stopped_without_recovery_receipt"})
            assertFalse(RoundNative.verified("session", row.put("state", state), "owned", 1));
        for (String state : new String[]{"cancelled", "partial", "interrupted", "complete",
                "insufficient_observations"}) {
            for (String action : new String[]{"start", "session", "stop"}) {
                assertTrue(RoundNative.verified(action, row.put("state", state), "owned", 1));
                assertFalse(RoundNative.verified(action, row, "other", 1));
            }
            assertEquals(state.equals("complete") || state.equals("insufficient_observations"),
                    RoundNative.completedGroup(state));
        }
        assertFalse(RoundNative.owns("", ""));
        assertFalse(RoundNative.owns("current", ""));
        assertFalse(RoundNative.owns("current", "previous"));
        assertTrue(RoundNative.owns("current", "current"));
        proof.put("ended_utc", "2999-01-01T00:00:00Z");
        assertFalse(RoundNative.verified("restore", row.put("restored", true), "owned", 1));
    }

    @Test public void panReleaseRequiresTheOriginalPeerHoldAndAnExactTerminalReply() throws Exception {
        String sid = "a".repeat(32), other = "b".repeat(32);
        Object original = new Object(), replacement = new Object();
        JSONObject ready = new JSONObject().put("peer_verified", true)
                .put("configured", new JSONArray().put("bt-pan").put("synthetic-peer"));
        MonitorBridge.PanReservation pan = new MonitorBridge.PanReservation(
                new String[]{sid, "dual"}, ready, original);
        JSONObject result = new JSONObject().put("id", sid).put("recovery_mode", "peer")
                .put("recovery", new JSONObject().put("outcome", "verified"));
        for (String state : new String[]{"listening", "restoring", "stop_requested", "unknown"})
            assertFalse(pan.releases("start", sid, result.put("state", state), original));
        result.put("state", "interrupted");
        for (String action : new String[]{"start", "session", "stop"}) {
            assertTrue(pan.releases(action, sid, result, original));
            assertFalse(pan.releases(action, other, result, original));
            assertFalse(pan.releases(action, sid, result, replacement));
            assertFalse(pan.releases(action, sid, result, null));
        }
        assertFalse(pan.releases("restore", sid, result, original));
        assertFalse(pan.releases("start", sid, result.put("id", other), original));
        assertFalse(pan.releases("start", sid, result.put("id", sid).put("recovery_mode", "handset"), original));
        result.put("recovery_mode", "peer").getJSONObject("recovery").put("outcome", "unverified");
        assertFalse(pan.releases("start", sid, result, original));
    }

    @Test public void localSurveysAndOtherRecoveryLinksCannotReleaseAnIndependentPanHold() throws Exception {
        String sid = "a".repeat(32);
        Object held = new Object();
        JSONObject ready = new JSONObject().put("peer_verified", true)
                .put("configured", new JSONArray().put("bnep0").put("synthetic-peer"));
        JSONObject proof = new JSONObject().put("id", sid).put("state", "complete").put("recovery_mode", "peer")
                .put("recovery", new JSONObject().put("outcome", "verified"));
        for (String profile : new String[]{"handset@quick", "listen@hold@fixture", "sweep@dual"}) {
            MonitorBridge.PanReservation local = new MonitorBridge.PanReservation(
                    new String[]{sid, profile}, ready, held);
            assertFalse(local.releases("start", sid, proof, held));
        }
        String[] args = {sid, "quick"};
        assertFalse(new MonitorBridge.PanReservation(args, ready, null)
                .releases("start", sid, proof, null));
        assertTrue(new MonitorBridge.PanReservation(args, ready, held)
                .releases("start", sid, proof, held));
        ready.put("configured", new JSONArray().put("usb0").put("other"));
        assertFalse(new MonitorBridge.PanReservation(args, ready, held)
                .releases("start", sid, proof, held));
    }
}
