package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public final class ReceiverCoverageTest {
    @Test public void ownerAndCurrentReceiptMustAgreeBeforeShowingFreshDurability() throws Exception {
        CaptureMetrics m = new CaptureMetrics("Bluetooth LE", "old", 1_000);
        m.transition("collecting", "", true, 1_010, 10, 60_000);
        m.callback(1_015, false);
        m.accept(1_013, false);
        JSONObject before = m.snapshot(1_020, 20);
        ReceiverEvidence.Card pending = ReceiverEvidence.android("Bluetooth LE", "ok", "Sweep",
                "old", null, before, 0, 1_021);
        assertTrue(pending.summary.contains("no fresh save yet"));
        assertTrue(pending.detail.contains("Latest measurement fresh"));
        m.committed(1_013, 1_025, 25, 15);
        JSONObject saved = m.snapshot(1_026, 26);
        ReceiverEvidence.Card same = ReceiverEvidence.android("Bluetooth LE", "ok", "Sweep",
                "old", null, saved, 0, 1_027);
        assertTrue(same.summary.contains("Sweep · collecting · saved"));
        assertTrue(same.detail.contains("Next check"));
        ReceiverEvidence.Card previous = ReceiverEvidence.android("Bluetooth LE", "ok", "Sweep",
                "new", null, saved, 0, 1_028);
        assertTrue(previous.summary.contains("awaiting receipt"));
        assertFalse(previous.summary.contains("saved"));
        assertFalse(previous.detail.contains("Next check"));
        ReceiverEvidence.Card stale = ReceiverEvidence.android("Bluetooth LE", "ok", "Sweep",
                "old", null, saved, 0, 35_000);
        assertTrue(stale.summary.contains("stale receipt"));
        assertTrue(stale.detail.contains("Latest measurement stale"));
        assertFalse(stale.detail.contains("Next check"));
    }

    @Test public void onlyRecentEphemeralHealthCanIndicateTemporaryLive() throws Exception {
        JSONObject live = new JSONObject().put("state", "scan active").put("at", 3_000);
        assertTrue(ReceiverEvidence.temporary(live, 3_050).contains("Temporary Live"));
        assertEquals("", ReceiverEvidence.temporary(live, 20_000));
        assertEquals("", ReceiverEvidence.temporary(live, 2_900));
        assertEquals("", ReceiverEvidence.temporary(live.put("session", "saved"), 3_050));
        live.remove("session");
        assertEquals("", ReceiverEvidence.temporary(live.put("state", "Using the persistent recorder"), 3_050));
        ReceiverEvidence.Card legacy = ReceiverEvidence.android("Bluetooth LE", "permission denied",
                "Android recorder", "", null, new JSONObject(), 1_000, 3_000);
        assertTrue(legacy.detail.contains("permission denied"));
        assertTrue(legacy.detail.contains("timing unavailable"));
        assertTrue(legacy.detail.contains("2 s ago"));
        assertFalse(legacy.summary.contains("recording"));
    }

    @Test public void intervalDisplayBoundsRespectEarlierOmissions() throws Exception {
        JSONArray intervals = new JSONArray();
        for (int i = 0; i < 10; i++) intervals.put(new JSONArray().put(10).put(20).put(10));
        intervals.put(new JSONArray().put(100).put(JSONObject.NULL).put(2000));
        String text = ReceiverEvidence.intervals(new JSONObject().put("intervals", intervals)
                .put("omitted_intervals", 3));
        assertTrue(text.contains("8 earlier"));
        assertTrue(text.contains("open at snapshot · 2 s"));
        assertEquals(7, text.split("\n").length);
    }

    @Test public void aRequestedDwellAndReportedDropAreNotEvidenceOfCompleteReception() throws Exception {
        JSONObject stream = new JSONObject().put("state", "listening").put("frequency_mhz", 5180)
                .put("at", 1_000).put("ingested", 12).put("backlog", 2);
        JSONObject saved = new JSONObject().put("at", 650).put("mhz", 2462)
                .put("ssid", "private-fixture-name").put("addr", "private-fixture-address");
        String unknown = ReceiverEvidence.nativeMeasurements(stream, saved, 1_500);
        assertTrue(unknown.contains("Backend frequency 5180 MHz"));
        assertTrue(unknown.contains("2462 MHz"));
        assertTrue(unknown.contains("12 journal rows · 2 pending"));
        assertTrue(unknown.contains("capture drops unknown"));
        assertFalse(unknown.contains("private-fixture"));
        stream.put("drops_by_mhz", new JSONObject().put("5180", 0).put("2462", 3));
        String counted = ReceiverEvidence.nativeMeasurements(stream, saved, 1_500);
        assertTrue(counted.contains("capture drops 3 across 2"));
        assertTrue(counted.contains("RF loss and callback delay unknown"));
        JSONObject channel = new JSONObject().put("frequency_mhz", 5180).put("requested_seconds", 60);
        JSONObject proof = new JSONObject().put("channels", new JSONArray().put(channel));
        assertTrue(ReceiverEvidence.dwells(proof).contains("timing unavailable"));
        channel.put("listening_ms", 44_800).put("dwell_state", "partial");
        assertTrue(ReceiverEvidence.dwells(proof).contains("44.8 s measured / 60 s requested · partial"));
    }

    @Test public void usbHeartbeatAloneDoesNotEstablishGpsOrFreshRf() throws Exception {
        JSONObject s = new JSONObject().put("gps", 1).put("state", "listening").put("heartbeat", 100)
                .put("round_owner", "cycle");
        assertEquals("Sweep · listening", ReceiverEvidence.owner(s, "cycle", "Sweep", 101_000));
        assertTrue(ReceiverEvidence.owner(s, "other", "Sweep", 101_000).startsWith("Prior cycle"));
        assertTrue(ReceiverEvidence.gnss(s, new JSONObject(), 101_000).contains("no verified fix"));
        JSONObject fix = new JSONObject().put("lat", 0).put("lon", 0).put("mock", true)
                .put("accuracy_m", 7.2).put("time", 98);
        assertEquals("Mock fix · 3 s ago", ReceiverEvidence.gnss(s, fix, 101_000));
        assertEquals("Previous GNSS session", ReceiverEvidence.gnss(s, fix, 119_000));
        s.put("usb_health", new JSONObject().put("counts", new JSONObject()
                .put("packet_mqtt", 5).put("packet_historical", 7).put("packet_local", 3))
                .put("last", new JSONObject().put("packet", 99)));
        String usb = ReceiverEvidence.usb(s, 101_000);
        assertTrue(usb.contains("Fresh RF arrivals 0 · last received unavailable"));
        assertTrue(usb.contains("Historical 7 · MQTT 5 · local 3"));
        s.put("ended", 100.1);
        assertEquals("Previous GNSS session", ReceiverEvidence.gnss(s, fix, 101_000));
        assertTrue(ReceiverEvidence.owner(s, "cycle", "Sweep", 101_000).startsWith("Previous session"));
    }

    @Test public void cellCacheShowsOnlyCountsAndMonotonicAge() {
        assertTrue(ReceiverEvidence.cells(1, 2, 2_000, 9_000).contains("entry 7 s ago"));
        assertTrue(ReceiverEvidence.cells(0, 0, 2_000, 1_000).contains("entry unavailable"));
        assertTrue(ReceiverEvidence.cells(0, 0, 0, 1_000).contains("entry unavailable"));
    }

    @Test public void fullPassAdviceIncludesManagedGapsAndReservesSeparately() {
        String profile = "custom" + "-60".repeat(12);
        SweepBudget grouped = SweepBudget.estimate(profile, 3);
        assertEquals(4, grouped.groups);
        assertEquals(720, grouped.dwell);
        assertEquals(180, grouped.pauses);
        assertEquals(48, grouped.fixedWait);
        assertEquals(958, grouped.floor);
        assertEquals(1_690, grouped.budget);
        assertTrue(grouped.floor > Rotation.cycleMinutes(profile, 3) * 60);
        SweepBudget whole = SweepBudget.estimate(profile, 0);
        assertEquals(30, whole.fixedWait);
        assertEquals(760, whole.floor);
        assertEquals(0, whole.pauses);
        assertTrue(whole.budget > whole.floor);
        assertEquals(1, SweepBudget.estimate("dual", 3).groups);
        assertEquals(180, SweepBudget.estimate("dual-15", 0).dwell);
        assertEquals(10, SweepBudget.estimate("quick", 0).dwell);
        assertTrue(SweepBudget.describe(profile, 2).contains("unavailable"));
        assertTrue(SweepBudget.describe("", 0).contains("unavailable"));
    }
}
