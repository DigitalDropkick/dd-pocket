package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.json.*;
import org.junit.Test;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class CommandCenterTest {
    static final String SID = "ab".repeat(16);

    JSONObject resource(String name) throws Exception {
        try (InputStream input = getClass().getResourceAsStream("/" + name)) {
            assertNotNull(input);
            return new JSONObject(new String(input.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test
    public void optionalPositionsRequireFreshFixAndReceiverConsent() throws Exception {
        JSONObject p = resource("packet.json"),
                s =
                        new JSONObject()
                                .put("id", SID)
                                .put("antenna", "Fixture-whip")
                                .put("gps", 1)
                                .put("node", "!f0000001");
        assertNull(RfEvidence.receiverPosition(p, s, false));
        sameObject(resource("receiver.jsonl"), RfEvidence.receiverPosition(p, s, true));
        assertNull(RfEvidence.receiverPosition(p, s.put("gps", 0), true));
        s.put("gps", 1);
        p.getJSONObject("observer_gps").put("time", 1734008000);
        assertNull(RfEvidence.receiverPosition(p, s, true));
    }

    private void sameObject(JSONObject expected, JSONObject actual) throws Exception {
        assertEquals(expected.length(), actual.length());
        for (Iterator<String> it = expected.keys(); it.hasNext(); ) {
            String key = it.next();
            Object value = expected.get(key);
            if (value instanceof JSONObject)
                sameObject((JSONObject) value, actual.getJSONObject(key));
            else if (value instanceof Number)
                assertEquals(expected.getDouble(key), actual.getDouble(key), 0);
            else assertEquals(value, actual.get(key));
        }
    }

    @Test
    public void stationExportMatchesPinnedImporterFixture() throws Exception {
        JSONObject p = resource("packet.json"), expected = resource("station.jsonl");
        p.put("text", "forbidden");
        JSONObject actual = RfEvidence.stationRecord(p, SID, "Fixture-whip");
        sameObject(expected, actual);
        assertFalse(actual.toString().contains("forbidden"));
        assertFalse(actual.toString().contains("lat"));
        p.remove("snr");
        assertFalse(RfEvidence.stationRecord(p, SID, "A").getJSONObject("measurements").has("snr"));
        for (String kind :
                new String[] {
                    "historical", "mqtt", "undated", "local", "clock_uncertain", "unverified"
                }) assertNull(RfEvidence.stationRecord(p.put("class", kind), SID, "A"));
        assertNull(RfEvidence.stationRecord(p.put("class", "fresh").put("transport", 5), SID, "A"));
    }

    @Test
    public void liveRequiresMeasuredTimeSameSessionAndReadableSource() throws Exception {
        JSONObject p = resource("packet.json"), e = RfEvidence.packet(p, SID);
        long now = e.getLong("at") + 1000;
        JSONObject h = new JSONObject(),
                receipt =
                        new JSONObject()
                                .put("state", "listening")
                                .put("at", now)
                                .put("session", SID);
        h.put(RfEvidence.LORA, receipt);
        List<JSONObject> rows = Arrays.asList(e);
        assertEquals("Live", RfEvidence.state(RfEvidence.LORA, h, rows, now, false, true));
        assertNotEquals(
                "Live", RfEvidence.state(RfEvidence.LORA, h, rows, now - 2000, false, true));
        receipt.put("session", "other");
        assertEquals("Listening", RfEvidence.state(RfEvidence.LORA, h, rows, now, false, true));
        receipt.put("session", SID);
        assertEquals(
                "Historical", RfEvidence.state(RfEvidence.LORA, h, rows, now + 31000, false, true));
        receipt.put("state", "disconnected");
        assertEquals("Disconnected", RfEvidence.state(RfEvidence.LORA, h, rows, now, false, true));
        h.put("lora_readable", false);
        assertEquals("Cached", RfEvidence.state(RfEvidence.LORA, h, rows, now, false, true));
        assertEquals("Simulated", RfEvidence.state(RfEvidence.LORA, h, rows, now, true, true));
        assertFalse(RfEvidence.localRf(e.put("class", "mqtt")));
        assertTrue(RfEvidence.recent(now, now, 0));
    }

    @Test
    public void snapshotReferenceAndPrivacyAreScoped() throws Exception {
        JSONObject e = RfEvidence.packet(resource("packet.json"), SID),
                fix = e.getJSONObject("fix");
        long now = e.getLong("at") + 1000;
        JSONObject ref =
                new JSONObject()
                        .put("through", "20241210-100000")
                        .put("frequencies", new JSONArray("[2412]"))
                        .put("pairs", new JSONArray())
                        .put("complete", true);
        JSONObject site =
                new JSONObject()
                        .put("site", "fixture")
                        .put(
                                "comparison",
                                new JSONObject()
                                        .put("site", "fixture")
                                        .put("name", "approved")
                                        .put("rf_reference", ref));
        JSONObject wifi =
                RfEvidence.event(
                                RfEvidence.NATIVE,
                                "test",
                                "02:00:00:00:00:01",
                                "Fixture",
                                now,
                                "dwell",
                                -50,
                                5)
                        .put("mhz", 2412)
                        .put("site", "fixture")
                        .put("survey", "20241212-090000-test");
        assertEquals("New to frozen reference", RfEvidence.baseline(wifi, site));
        ref.put("complete", false);
        assertEquals("Reference list incomplete", RfEvidence.baseline(wifi, site));
        wifi.put("mhz", 5200);
        assertEquals("Limited reference coverage", RfEvidence.baseline(wifi, site));
        wifi.put("site", "elsewhere");
        assertEquals("Outside reference scope", RfEvidence.baseline(wifi, site));
        assertTrue(RfEvidence.provenance(wifi, site).startsWith("Unfamiliar"));
        JSONObject health =
                new JSONObject()
                        .put("site", site)
                        .put("lora-feed", new JSONObject().put("fixes", new JSONArray().put(fix)));
        List<JSONObject> rows =
                Arrays.asList(e, wifi, new JSONObject(e.toString()).put("at", now - 400000));
        e.put("first", now - 1000);
        JSONObject snap = RfLedger.snapshot(rows, health, now, false, false, false, false);
        assertEquals(2, snap.getJSONArray("observations").length());
        assertEquals(1, snap.getJSONArray("first_seen_ids").length());
        assertFalse(snap.toString().contains("accuracy_m"));
        assertEquals(1, snap.getJSONObject("signal_bins").getJSONArray(RfEvidence.LORA).getInt(1));
        assertEquals(2, RfLedger.members(snap).size());
        assertTrue(
                RfLedger.snapshot(rows, health, now, false, false, true, false)
                        .has("receiver_fix"));
        assertFalse(
                RfLedger.snapshot(rows, health, now + 17000, false, false, true, true)
                        .has("receiver_fix"));
        assertTrue(
                RfLedger.snapshot(rows, health, now, true, false, false, true)
                        .getBoolean("clipped"));
    }
}
