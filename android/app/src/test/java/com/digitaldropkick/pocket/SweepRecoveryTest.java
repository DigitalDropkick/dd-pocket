package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public final class SweepRecoveryTest {
    @Test public void recoveryAdvisoryCannotVerifyRecoveryOrChangeOwner() throws Exception {
        JSONObject stages = new JSONObject().put("driver", "verified").put("android_wifi", "verified")
                .put("association", "unverified").put("global_ip", "unverified");
        JSONObject report = new JSONObject().put("restoring_sweep", SID).put("recovery_mode", "handset")
                .put("guard_present", true).put("ready", false).put("managed", stages);
        assertTrue(SweepReconnect.managed(report, SID));
        assertFalse(RoundNative.verified("inspect", report, SID, 0));
        assertFalse(SweepReconnect.managed(report, "different"));
        assertFalse(SweepReconnect.managed(report, ""));
        for (String key : new String[]{"driver", "android_wifi", "association", "global_ip"}) {
            String value = stages.getString(key);
            for (String invalid : new String[]{"unknown", value.equals("verified") ? "unverified" : "verified"})
                assertFalse(SweepReconnect.managed(report.put("managed", stages.put(key, invalid)), SID));
            stages.put(key, value);
        }
        for (String key : new String[]{"restoring_sweep", "recovery_mode", "guard_present", "ready", "managed"}) {
            Object value = report.remove(key);
            assertFalse(SweepReconnect.managed(report, SID));
            report.put(key, value);
        }
        assertFalse(SweepReconnect.managed(report.put("error", "expired"), SID));
        JSONObject session = new JSONObject().put("id", SID).put("state", "restoring");
        assertFalse(SweepReconnect.superseded(4000, 1, 2, SID, session));
        assertTrue(SweepReconnect.superseded(4000, 4100, 2, SID, session));
        assertTrue(SweepReconnect.superseded(4000, 1, 4000, SID, session));
        for (String state : new String[]{"complete", "stop_requested", "recovery_unverified", "unknown"}) {
            session.put("state", state);
            assertTrue(SweepReconnect.superseded(4000, 1, 2, SID, session));
            assertFalse(SweepReconnect.superseded(4000, 1, 2, "other", session));
        }
    }

    @Test public void moveOnlyOneDueRequestAfterDisableEnableAndMatchingFreshCheck() throws Exception {
        int on = android.net.wifi.WifiManager.WIFI_STATE_ENABLED;
        int off = android.net.wifi.WifiManager.WIFI_STATE_DISABLED;
        SweepReconnect r = new SweepReconnect();
        JSONObject proof = new JSONObject("{restoring_sweep:'" + SID + "',recovery_mode:'handset',"
                + "guard_present:true,ready:false,managed:{driver:'verified',android_wifi:'verified',"
                + "association:'unverified',global_ip:'unverified'}}");
        assertFalse(r.inspect(SID, on, true, 10));
        assertFalse(r.inspect(SID, off, true, 200));
        assertFalse(r.inspect(SID, on, false, 4000));
        assertTrue(r.inspect(SID, on, true, 5000));
        r.submitted("first", 5000);
        assertFalse(r.inspect(SID, on, true, 5001));
        assertFalse(r.consume("other", 5100, 5100, proof));
        assertTrue(r.consume("first", 6000, 5100, proof));
        assertFalse(r.consume("first", 6010, 5100, proof));
        assertFalse(r.inspect(SID, on, true, 6011));
        assertFalse(r.inspect("next", on, true, 6012));
        assertFalse(r.consume("first", 6020, 5100, proof));
        for (long[] times : new long[][]{{4999,5000}, {17001,16000}, {11100,5000}, {6100,4999}}) {
            r = new SweepReconnect();
            r.inspect(SID, off, false, 200);
            assertTrue(r.inspect(SID, on, true, 5000));
            r.submitted("expired", 5000);
            assertFalse(r.consume("expired", times[0], times[1], proof));
            assertFalse(r.consume("expired", 7000, 5200, proof));
        }
        r = new SweepReconnect();
        r.inspect(SID, off, false, 100);
        assertTrue(r.inspect(SID, on, true, 2000));
        r.submitted("cancelled", 2000);
        r.inspect(SID, off, true, 5000);
        assertFalse(r.consume("cancelled", 6000, 5500, proof));
        assertFalse(r.inspect(SID, on, true, 7000));
        r = new SweepReconnect();
        r.inspect(SID, off, true, 0);
        r.inspect(SID, on, false, 200);
        assertFalse(r.inspect(SID, on, true, 12201));
        assertTrue(ManagedWifi.afterRecovery(1, 0));
        assertFalse(ManagedWifi.afterRecovery(999, 1000));
        assertTrue(ManagedWifi.afterRecovery(1000, 1000));
        assertEquals(60000L, ManagedWifi.surveyDue(18000, 60000));
        assertEquals(65000L, ManagedWifi.surveyDue(65000, 60000));
    }

    private static final String SID = "a".repeat(32);

    @Test public void explainOnlyMatchingTerminalFailuresAndNeverGrantRecovery() throws Exception {
        JSONObject stages = new JSONObject().put("driver", "verified").put("android_wifi", "verified")
                .put("association", "unverified").put("global_ip", "unverified")
                .put("outcome", "unverified");
        JSONObject receipt = new JSONObject().put("id", SID).put("recovery", stages)
                .put("state", "recovery_unverified");
        assertTrue(RoundNative.recoverySummary(SID, receipt).contains("verify association"));
        assertTrue(RoundNative.recoverySummary("b".repeat(32), receipt).isEmpty());
        assertFalse(RoundNative.verified("session", receipt, SID, 1));
        stages.put("association", "verified");
        assertTrue(RoundNative.recoverySummary(SID, receipt).contains("IP address"));
        assertTrue(RoundNative.recoverySummary(SID, receipt.put("state","listening")).isEmpty());
    }
    private static final String PROFILE = "custom-60-60-60" + "-0".repeat(9);

    @Test public void classifyFinalWriterIndependentlyOfParentStop() {
        for (String ok : new String[]{"stopped", "complete"})
            assertEquals("", SweepSessions.fieldProblem(ok, 7, 12, 10, 2, 0));
        for (String state : new String[]{"interrupted", "failed", "partial", "collecting"})
            assertTrue(SweepSessions.fieldProblem(state, 7, 8, 7, 1, 0).contains(state));
        assertTrue(SweepSessions.fieldProblem("stopped", 0, 9, 9, 0, 0).contains("no fresh"));
        assertTrue(SweepSessions.fieldProblem("insufficient", 0, -1, 0, 0, 0).contains("no fresh"));
        assertTrue(SweepSessions.fieldProblem("stopped", 1, -1, 0, 0, 0).contains("missing"));
        assertTrue(SweepSessions.fieldProblem("complete", 1, 3, 1, 1, 1).contains("failures"));
        assertTrue(SweepSessions.fieldProblem("complete", 1, 3, 1, 1, 0).contains("disagree"));
        assertTrue(SweepSessions.fieldProblem("complete", 2, 2, 1, 1, 0).contains("disagree"));
    }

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

    @Test public void failedRecoveryIsEvidenceButCannotUnlockTheNextLease() throws Exception {
        JSONObject blocked = terminal().put("state", "recovery_unverified")
                .put("recovery", new JSONObject().put("outcome", "unverified"))
                .put("originals", "available");
        assertTrue(RoundNative.archiveCandidate(true, "owner", SID, blocked));
        assertTrue(SweepSessions.published("owner", SID, blocked));
        assertTrue(SweepSessions.receiptProblem(SID, blocked).contains("unverified"));
        for (String action : new String[]{"start", "stop", "session", "restore"})
            assertFalse(RoundNative.verified(action, blocked, SID, 1));
        assertFalse(SweepSessions.published("owner", "b".repeat(32), blocked));
        assertFalse(SweepSessions.published("", SID, blocked));
        blocked.remove("recovery");
        assertFalse(SweepSessions.published("owner", SID, blocked));
    }

    private static byte[] archive(String name, byte[] data) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(out)) {
            z.putNextEntry(new ZipEntry(name));
            z.write(data);
            z.closeEntry();
        }
        return out.toByteArray();
    }

    @Test public void bothPublicationAndExactInnerSessionAreRequired() throws Exception {
        JSONObject t = terminal().put("survey", "example");
        byte[] raw = archive("session.json", t.toString().getBytes(StandardCharsets.UTF_8));
        assertFalse(SweepSessions.published("owner", SID, null));
        assertFalse(SweepSessions.published("owner", SID, t));
        assertFalse(SweepSessions.published("owner", SID, t.put("originals", "unavailable")));
        assertTrue(SweepSessions.published("owner", SID, t.put("originals", "available")));
        BufferedInputStream in = new BufferedInputStream(new ByteArrayInputStream(raw));
        assertTrue(SweepSessions.matchesOriginal(in, t));
        assertArrayEquals(raw, in.readAllBytes());
        for (String field : new String[]{"id", "state", "profile", "survey"}) {
            JSONObject swapped = new JSONObject(t.toString()).put(field, "substitute");
            assertFalse(SweepSessions.matchesOriginal(new BufferedInputStream(
                    new ByteArrayInputStream(raw)), swapped));
        }
        for (byte[] invalid : new byte[][]{new byte[4], archive("wrong.json", new byte[1]),
                archive("session.json", new byte[65537])}) {
            assertFalse(SweepSessions.matchesOriginal(
                    new BufferedInputStream(new ByteArrayInputStream(invalid)), t));
        }
        assertTrue(SweepSessions.published("owner", SID, t.put("state", "cancelled")));
        assertFalse(SweepSessions.published("owner", SID, t.put("state", "listening")));
    }

    @Test public void rebuildCannotReplaceAnOriginalWithALesserArchive() throws Exception {
        String file = "native/" + SID + ".zip";
        byte[] raw = archive("session.json", new byte[8]);
        byte[] bytes = archive(file, raw);
        File previous = File.createTempFile("previous", ".zip");
        try {
            Files.write(previous.toPath(), bytes);
            String hash = SurveyExports.digest(new ByteArrayInputStream(bytes));
            String inner = SurveyExports.digest(new ByteArrayInputStream(raw));
            SweepSessions.preserveOriginals(previous, hash, Collections.singletonMap(file, inner));
            assertThrows(IOException.class, () -> SweepSessions.preserveOriginals(
                    previous, "unverified", Collections.singletonMap(file, inner)));
            assertThrows(IOException.class, () -> SweepSessions.preserveOriginals(
                    previous, hash, Collections.emptyMap()));
            assertThrows(IOException.class, () -> SweepSessions.preserveOriginals(
                    previous, hash, Collections.singletonMap(file, "wrong")));
            assertArrayEquals(bytes, Files.readAllBytes(previous.toPath()));
        } finally {
            Files.delete(previous.toPath());
        }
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
