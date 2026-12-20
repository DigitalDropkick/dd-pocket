package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public final class SweepRecoveryTest {
    private static final String SID = "a".repeat(32);
    private static final String PROFILE = "custom-60-60-60" + "-0".repeat(9);

    private static JSONObject terminal() throws Exception {
        JSONArray channels = new JSONArray();
        for (int mhz : new int[]{2412, 2427, 2437})
            channels.put(new JSONObject().put("frequency_mhz", mhz).put("state", "complete")
                    .put("requested_seconds", 60).put("listening_ms", 60_050));
        return new JSONObject().put("id", SID).put("state", "complete").put("profile", PROFILE)
                .put("recovery", new JSONObject().put("outcome", "verified"))
                .put("channel_plan", channels);
    }

    @Test public void lateReceiptUsesOriginalSweepReservationEvenAfterStop() throws Exception {
        JSONObject receipt = terminal().put("state", "cancelled");
        assertFalse(RoundNative.owns("", "previous"));
        assertFalse(RoundNative.owns("new", "previous"));
        assertTrue(RoundNative.archiveCandidate(true, "previous", SID, receipt));
        assertFalse(RoundNative.archiveCandidate(false, "previous", SID, receipt));
        assertFalse(RoundNative.archiveCandidate(true, "", SID, receipt));
        assertFalse(RoundNative.archiveCandidate(true, "previous", "b".repeat(32), receipt));
        assertTrue(SweepSessions.receiptProblem(SID, receipt).contains("cancelled"));
        assertFalse(RoundNative.archiveCandidate(true, "previous", SID, receipt.put("state", "listening")));
        assertFalse(RoundNative.archiveCandidate(true, "previous", SID, terminal().put("restored", true)));
    }

    @Test public void aVerifiedRecoveryCanStillHaveAnIncompleteDwell() throws Exception {
        JSONObject receipt = terminal();
        assertTrue(RoundNative.measuredPlan(PROFILE, receipt));
        assertEquals("", SweepSessions.receiptProblem(SID, receipt));
        JSONObject channel = receipt.getJSONArray("channel_plan").getJSONObject(2);
        channel.put("listening_ms", 60_000);
        assertTrue(RoundNative.measuredPlan(PROFILE, receipt));
        channel.put("listening_ms", 59_999);
        assertTrue(RoundNative.verified("start", receipt, SID, 0));
        assertFalse(RoundNative.measuredPlan(PROFILE, receipt));
        assertTrue(SweepSessions.receiptProblem(SID, receipt).contains("short"));
        channel.put("listening_ms", 60_100).put("state", "partial");
        assertFalse(RoundNative.measuredPlan(PROFILE, receipt));
        channel.put("state", "complete").put("requested_seconds", 20);
        assertFalse(RoundNative.measuredPlan(PROFILE, receipt));
    }

    @Test public void silenceWithFullListeningAndAValidGuardIsDifferentFromMissingTiming() throws Exception {
        JSONObject receipt = terminal().put("state", "insufficient_observations");
        assertTrue(RoundNative.completedGroup(receipt.getString("state")));
        assertTrue(RoundNative.measuredPlan(PROFILE, receipt));
        receipt.remove("channel_plan");
        assertFalse(RoundNative.measuredPlan(PROFILE, receipt));
        assertTrue(SweepSessions.receiptProblem(SID, receipt).contains("unverified"));
        assertTrue(SweepSessions.receiptProblem(SID, null).contains("unavailable"));
        assertTrue(SweepSessions.receiptProblem("b".repeat(32), terminal()).contains("unavailable"));
    }

    @Test public void substitutedOrRepeatedFrequenciesCannotFillAPlan() throws Exception {
        for (int replacement : new int[]{2412, 2462, 9999}) {
            JSONObject receipt = terminal();
            receipt.getJSONArray("channel_plan").getJSONObject(1).put("frequency_mhz", replacement);
            assertFalse(RoundNative.measuredPlan(PROFILE, receipt));
        }
        assertFalse(RoundNative.measuredPlan(PROFILE, terminal().put("profile", "dual")));
        assertFalse(RoundNative.measuredPlan(PROFILE, terminal().put("channel_plan", new JSONArray())));
    }

    @Test public void missingOrInconsistentProfileCannotHideUnverifiedDwell() throws Exception {
        JSONObject receipt = terminal();
        receipt.remove("profile");
        assertTrue(SweepSessions.receiptProblem(SID, receipt).contains("unverified"));
        receipt.put("profile", "dual");
        assertTrue(SweepSessions.receiptProblem(SID, receipt).contains("unverified"));
        receipt.remove("channel_plan");
        assertEquals("", SweepSessions.receiptProblem(SID, receipt));
        receipt.put("profile", "unknown");
        assertTrue(SweepSessions.receiptProblem(SID, receipt).contains("unverified"));
    }

    @Test public void renewalUsesTheAcknowledgedDeadlineAndCannotAdoptAnOlderTicket() {
        assertTrue(FieldCaptureService.ReceiverLease.matches("run", "attempt", "run", "attempt"));
        assertFalse(FieldCaptureService.ReceiverLease.matches("run", "attempt", "other", "attempt"));
        assertFalse(FieldCaptureService.ReceiverLease.matches("run", "attempt", "run", "prior"));
        assertFalse(FieldCaptureService.ReceiverLease.matches("run", "attempt", "run", null));
        assertFalse(FieldCaptureService.ReceiverLease.matches("", "attempt", "", "attempt"));
        assertFalse(FieldCaptureService.ReceiverLease.matches("run", "", "run", ""));
        assertEquals(32_500, FieldCaptureService.ReceiverLease.next(500, 60_000, 30_000));
        assertEquals(62_500, FieldCaptureService.ReceiverLease.next(500, 60_000, 0));
        assertTrue(FieldCaptureService.ReceiverLease.ACK_MS
                * FieldCaptureService.ReceiverLease.MAX_TRIES < 60_000);
    }

    @Test public void pendingPreflightDefersThePlatformRequestOnlyWhileChecksRun() {
        assertTrue(FieldCaptureService.nativePreflight("bridge"));
        assertTrue(FieldCaptureService.nativePreflight("inspect"));
        assertFalse(FieldCaptureService.nativePreflight("verify-link"));
        assertFalse(FieldCaptureService.nativePreflight(""));
    }

    @Test public void healthEnrichmentUsesTheActiveSlotAndLeavesLiveUnchanged() throws Exception {
        JSONObject live = new JSONObject().put("state", "collecting").put("session", SID)
                .put("detail", "existing health");
        CaptureMetrics recorder = new CaptureMetrics("Bluetooth LE", SID, 10);
        recorder.transition("paused for Classic", "inquiry", false, 50, 60, 30_060);
        JSONObject m = recorder.snapshot(51, 61);
        JSONObject now = SweepProvider.recorderStatus(live, m, SID, 60);
        assertEquals("paused for Classic", now.getString("state"));
        assertTrue(now.getString("detail").contains("Next check"));
        assertEquals("existing health", live.getString("detail"));
        assertEquals("collecting", live.getString("state"));
        JSONObject pending = SweepProvider.recorderStatus(live, m, "next", 60);
        assertEquals("next", pending.getString("session"));
        assertEquals("awaiting recorder receipt", pending.getString("state"));
        assertFalse(pending.has("at"));
        assertSame(live, SweepProvider.recorderStatus(live, m, "", 60));
        assertFalse(SweepProvider.recorderStatus(null, new JSONObject(), "next", 60)
                .getString("detail").contains("Next check"));
        JSONObject stale = SweepProvider.recorderStatus(live, m, SID, 20_000);
        assertTrue(stale.getString("state").contains("stale"));
        assertFalse(stale.getString("detail").contains("Next check"));
    }
}
