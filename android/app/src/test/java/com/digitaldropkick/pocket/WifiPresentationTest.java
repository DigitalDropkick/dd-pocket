package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.json.*;
import org.junit.Test;

/** Synthetic display fixtures. Every view is derived from the tapped row only. */
public class WifiPresentationTest {
    private static final String BSSID = "02:00:5E:00:53:0A";

    private JSONObject row(String source, String type) throws Exception {
        return RfEvidence.event(source, "fixture", BSSID, "Bench", 1800000000000L, type, -66, 1)
                .put("mhz", 5180)
                .put("address_role", "access point BSSID")
                .put("ssid_state", "named")
                .put("fix", new JSONObject().put("note", "excluded fixture"))
                .put("future_field", "excluded fixture");
    }

    private JSONObject display(JSONObject row) throws Exception {
        String before = row.toString();
        JSONObject out = new JSONObject();
        SweepProvider.present(row, out);
        assertEquals(before, row.toString());
        assertFalse(out.toString().contains("excluded fixture"));
        assertFalse(out.has("fix"));
        return out;
    }

    @Test
    public void sameManagedReadingHasSeparateCacheAndUpdateMeaning() throws Exception {
        JSONObject r =
                row(RfEvidence.WIFI, "platform_cache")
                        .put("channel", 36)
                        .put("channel_width", 2)
                        .put("center_freq0_mhz", 5210)
                        .put("timestamp_source", "Android ScanResult.timestamp")
                        .put("channel_evidence", new JSONObject().put("HT Operation", 40))
                        .put("capabilities", "[WPA2-PSK-CCMP][ESS]")
                        .put("wifi_standard", 6);
        JSONObject cached = display(r);
        assertTrue(cached.getString("wifi_class").contains("cache"));
        assertTrue(cached.getBoolean("wifi_ap"));
        String details = cached.getString("wifi_details");
        for (String value :
                new String[] {
                    "5180 MHz",
                    "5 GHz",
                    "ch 36",
                    "80 MHz",
                    "5210 MHz",
                    "Android ScanResult.timestamp",
                    "HT Operation",
                    "40",
                    "WPA2",
                    "802.11ax",
                    BSSID
                }) assertTrue(value, details.contains(value));
        assertTrue(details.contains("differs from Android scan frequency"));
        assertFalse(RfEvidence.localRf(r));
        r.put("class", "platform_update");
        assertTrue(RfEvidence.localRf(r));
        assertTrue(display(r).getString("wifi_class").contains("scan update"));
        assertTrue(cached.getString("wifi_class").contains("cache"));
    }

    @Test
    public void hiddenAndUnavailableNeverBorrowPriorAdvertisedNameOrInventWidth() throws Exception {
        JSONObject r = row(RfEvidence.WIFI, "platform_update").put("ssid_state", "hidden");
        JSONObject shown = display(r);
        assertEquals("Hidden SSID", shown.getString("wifi_network"));
        assertFalse(shown.getString("wifi_details").contains("Bench"));
        assertTrue(shown.getString("wifi_details").contains("Width unavailable"));
        assertTrue(shown.getString("wifi_details").contains("Timestamp source unavailable"));
        r.put("ssid_state", "unavailable").put("channel_width", 99).put("mhz", 5955);
        shown = display(r);
        assertEquals("SSID unavailable", shown.getString("wifi_network"));
        assertTrue(shown.getString("wifi_frequency").contains("6 GHz"));
        assertTrue(shown.getString("wifi_details").contains("Width unavailable"));
    }

    @Test
    public void nativeFrameAndAggregateHaveDifferentTimestampAndDwellEvidence() throws Exception {
        JSONObject r =
                row(RfEvidence.NATIVE, "beacon")
                        .put("mhz", 2412)
                        .put("raw_ref", "bench/2412.beacons.pcap@24")
                        .put(
                                "advertisement",
                                new JSONObject()
                                        .put("advertised_primary_channel", 6)
                                        .put("ssid", "Bench")
                                        .put(
                                                "wps_product",
                                                new JSONObject().put("model_name", "Fixture")));
        String frame = display(r).getString("beacon_details");
        assertTrue(frame.contains("Native beacon"));
        assertTrue(frame.contains("PCAP frame time"));
        assertTrue(frame.contains("2.4 GHz") && frame.contains("2412 MHz"));
        assertTrue(frame.contains("Advertised primary channel · 6"));
        assertTrue(frame.contains("WPS Model · Fixture"));
        r.remove("raw_ref");
        r.put("class", "dwell_summary")
                .put("dwell_state", "cancelled")
                .put("requested_seconds", 60)
                .put("listening_ms", 32500);
        String aggregate = display(r).getString("beacon_details");
        assertTrue(aggregate.contains("individual frame times unavailable"));
        assertTrue(aggregate.contains("32.5 s measured") && aggregate.contains("60 s requested"));
        assertTrue(aggregate.contains("cancelled"));
        r.put("class", "historical_import");
        assertEquals("Historical import", display(r).getString("wifi_class"));
    }

    @Test
    public void clientEvidenceCannotInheritApNameOrHistoryActions() throws Exception {
        JSONObject r =
                row(RfEvidence.NATIVE, "channel_hold")
                        .put("role", "client_heard")
                        .put(
                                "advertisement",
                                new JSONObject().put("ssid", "Contradictory AP name"));
        JSONObject shown = display(r);
        assertFalse(shown.getBoolean("wifi_ap"));
        assertFalse(shown.has("interpretation"));
        assertTrue(shown.getString("wifi_class").contains("client heard"));
        assertFalse(shown.toString().contains("Bench"));
        assertFalse(shown.toString().contains("Contradictory AP name"));
        assertTrue(shown.getString("beacon_details").contains("association"));
        r.remove("role");
        r.put("address_role", "network_client");
        assertFalse(display(r).getBoolean("wifi_ap"));
    }

    @Test
    public void unknownRoleAndUnrelatedSourceStayUnclassified() throws Exception {
        JSONObject r = row(RfEvidence.NATIVE, "unrecognized");
        r.remove("address_role");
        assertFalse(display(r).optBoolean("wifi_ap"));
        assertFalse(display(r.put("addr", "00:00:00:00:00:00")).optBoolean("wifi_ap"));
        JSONObject foreign = new JSONObject();
        WifiRoles.project(row(RfEvidence.BLE, "advertisement"), foreign);
        assertEquals(0, foreign.length());
    }

    private static final String SID = "a".repeat(32);

    private JSONObject segment(long start, long duration) throws Exception {
        return new JSONObject()
                .put("frequency_mhz", 5180)
                .put("requested_seconds", 60)
                .put("started_ms", start)
                .put("listening_ms", duration)
                .put("state", "complete");
    }

    private JSONObject receipt(JSONArray planned) throws Exception {
        return new JSONObject()
                .put("id", SID)
                .put("survey", "bench")
                .put("state", "complete")
                .put("recovery", new JSONObject().put("outcome", "verified"))
                .put("operator_note", "excluded fixture")
                .put("channel_plan", planned);
    }

    private JSONObject frame() throws Exception {
        return row(RfEvidence.NATIVE, "beacon")
                .put("session", SID)
                .put("survey", "bench")
                .put("at", 100000);
    }

    @Test
    public void repeatedChannelsRequireUniqueContainingInterval() throws Exception {
        JSONObject f = frame();
        JSONArray plan = new JSONArray().put(segment(40000, 60000)).put(segment(100000, 59000));
        JSONObject proof = receipt(plan);
        String matched = WifiRoles.dwell(f, proof);
        assertTrue(matched.contains("Selected 5180 MHz"));
        assertTrue(matched.contains("59.000 s measured"));
        assertTrue(matched.contains("1.000 s short"));
        assertTrue(matched.contains("recovery verified"));
        assertFalse(matched.contains("excluded fixture"));
        assertFalse(matched.contains("60.000 s measured"));
        assertTrue(WifiRoles.dwell(f.put("at", 159000), proof).contains("outside"));
        f.put("at", 100000);
        plan.put(segment(99999, 58000));
        assertTrue(WifiRoles.dwell(f, proof).contains("ambiguous"));
        plan.getJSONObject(2).remove("started_ms");
        assertTrue(WifiRoles.dwell(f, proof).contains("ambiguous"));
    }

    @Test
    public void mismatchedReceiptsAndMissingTimingDoNotInventAConfirmedDwell() throws Exception {
        JSONObject f = frame(), ch = segment(90000, 60000);
        JSONObject proof = receipt(new JSONArray().put(ch));
        assertTrue(WifiRoles.dwell(f, null).contains("No matching"));
        assertTrue(WifiRoles.dwell(f, proof.put("id", "b".repeat(32))).contains("No matching"));
        assertTrue(
                WifiRoles.dwell(f, proof.put("id", SID).put("survey", "other"))
                        .contains("No matching"));
        proof.put("survey", "bench");
        ch.put("frequency_mhz", 2412);
        assertTrue(WifiRoles.dwell(f, proof).contains("absent"));
        ch.put("frequency_mhz", 5180);
        ch.remove("listening_ms");
        ch.remove("state");
        String missing = WifiRoles.dwell(f, proof);
        assertTrue(missing.contains("timing unavailable"));
        assertFalse(missing.contains("s measured"));
        proof.remove("recovery");
        proof.remove("channel_plan");
        ch.remove("started_ms");
        proof.put(
                "channels",
                new JSONArray().put(ch.put("listening_ms", 31000).put("dwell_state", "partial")));
        String legacy = WifiRoles.dwell(f, proof);
        assertTrue(legacy.contains("channel total only"));
        assertTrue(legacy.contains("partial") && legacy.contains("recovery unverified"));
        assertEquals("", WifiRoles.dwell(f.put("class", "dwell_summary"), proof));
    }

    @Test
    public void contradictorySourceAndRoleDoNotShowRegistryIdentity() throws Exception {
        JSONObject f = row(RfEvidence.WIFI, "beacon");
        JSONObject display =
                new JSONObject().put("registry_confidence", "verified").put("asset_name", "Other");
        SweepProvider.present(f, display);
        assertTrue(display.getString("wifi_class").contains("Conflicting"));
        assertFalse(display.has("registry_confidence"));
        assertFalse(display.has("asset_name"));
        assertFalse(display.has("interpretation"));
    }
}
