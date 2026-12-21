package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import com.digitaldropkick.radio.StationEndpoint;

import org.json.*;
import org.junit.Test;

import java.util.*;

public class StationModeTest {
    @Test
    public void onlyAuthorizedElapsedSeriesCanStopAcrossRollover() {
        assertTrue(StationMode.stopMatches("b", true, "series", "a", "series"));
        assertFalse(StationMode.stopMatches("b", true, "series", "a", "different"));
        assertFalse(StationMode.stopMatches("b", false, "series", "a", "series"));
        assertFalse(StationMode.stopMatches("b", true, "", "a", ""));
        assertFalse(StationMode.stopMatches("", true, "series", "", "series"));
        assertTrue(StationMode.stopMatches("b", false, "", "b", null));
        assertEquals(900000L, StationMode.PERIOD);
    }

    @Test
    public void enforceGuardsEvenWithoutDeadline() {
        long free = StationMode.RESERVE;
        assertEquals("", StationMode.check(6, 389, 0, 2, free));
        for (int[] s :
                new int[][] {
                    {-1, 380, 0, 2},
                    {5, 380, 0, 2},
                    {100, 390, 0, 2},
                    {99, 100, 1, 2},
                    {40, 0, 0, 2},
                    {100, 100, 0, 1},
                    {70, 100, 0, 3}
                }) assertFalse(StationMode.check(s[0], s[1], s[2], s[3], free).isEmpty());
        assertFalse(StationMode.check(100, 200, 0, 2, free - 1).isEmpty());
    }

    @Test
    public void privateEndpointAndTwoArchiveReceipt() throws Exception {
        for (String candidate :
                new String[] {
                    "0.0.0.0",
                    "127.0.0.1",
                    "10.0.2.2",
                    "100.128.0.0",
                    "100.63.0.1",
                    "100.064.1.1",
                    "100.65.1.1/",
                    "100.80.0.256",
                    "test.invalid"
                }) assertFalse(StationEndpoint.allowed(candidate, false));
        assertTrue(StationEndpoint.allowed("100.64.0.1", false));
        assertTrue(StationEndpoint.allowed("100.127.255.254", false));
        JSONObject r =
                new JSONObject()
                        .put("version", 1)
                        .put("run", "a")
                        .put("digest", "d")
                        .put("sealed", "s")
                        .put("received", 1797878400000L)
                        .put("receiver", "spare")
                        .put("rows", 27)
                        .put("added", 27);
        assertTrue(StationOutbox.matches(r, "a", "d", "s", 27, "spare"));
        assertTrue(StationOutbox.matches(r.put("added", 0), "a", "d", "s", 27, "spare"));
        assertFalse(StationOutbox.matches(r, "a", "d", "s", 27, "other"));
        assertFalse(StationOutbox.matches(r, "a", "d", "other", 27, "spare"));
        assertFalse(StationOutbox.matches(r.put("added", 1), "a", "d", "s", 27, "spare"));
    }

    @Test
    public void quietRegistrationAndBoundedCompanyList() throws Exception {
        CaptureMetrics metrics = new CaptureMetrics(RfEvidence.BLE, "a", 1000);
        metrics.callback(1500, false);
        metrics.callback(121500, true);
        assertEquals(120000, metrics.snapshot(121900, 121900).getLong("max_callback_silence_ms"));
        Map<Integer, Integer> counts = new HashMap<>();
        StationFilters.companies(
                counts,
                new JSONObject(
                        "{class:advertisement,metadata:{companies:[{id:20},{id:20},{id:65535}]}}"));
        assertEquals(Map.of(20, 1), counts);
        for (int n = 301; n < 321; n++) counts.put(n, n);
        assertEquals(
                Arrays.asList(76, 6, 117, 320, 319, 318, 317, 316), StationFilters.select(counts));
    }
}
