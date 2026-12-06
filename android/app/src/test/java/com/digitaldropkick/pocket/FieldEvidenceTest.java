package com.digitaldropkick.pocket;

import static org.junit.Assert.*;
import org.json.JSONObject;
import org.junit.Test;
import java.util.*;

public final class FieldEvidenceTest {
    private JSONObject fix(double time) throws Exception {
        return new JSONObject()
                .put("time", time)
                .put("accuracy_m", 7)
                .put("lat", 0.02)
                .put("lon", 0.01);
    }

    @Test
    public void routeContinuityUsesMeasuredSessionSegments() throws Exception {
        JSONObject recent = fix(100), older = fix(97);
        assertTrue(RfPlot.routeSegment(recent, older));
        assertFalse(RfPlot.routeSegment(older, recent));
        older.put("time", 30);
        assertFalse(RfPlot.routeSegment(recent, older));
        recent.put("session", "a").put("route_segment", 2);
        older.put("session", "a").put("route_segment", 2);
        assertTrue(
                RfPlot.routeSegment(
                        recent, older)); // Thinning between two fixes in a continuous segment.
        older.put("route_segment", 3);
        assertFalse(RfPlot.routeSegment(recent, older));
        older.put("route_segment", 2).put("session", "b");
        assertFalse(RfPlot.routeSegment(recent, older));
        older.put("session", "a").put("rf_reception", true);
        assertFalse(RfPlot.routeSegment(recent, older));
    }

    @Test
    public void receptionMarkerCarriesEvidenceWithoutMutatingReceiverFix() throws Exception {
        JSONObject rawFix = fix(96);
        JSONObject row =
                new JSONObject()
                        .put("class", "fresh")
                        .put("at", 96000)
                        .put("fix", rawFix)
                        .put("path", "relayed")
                        .put("session", "alpha")
                        .put("addr", "!00000001")
                        .put("snr", 2.5);
        JSONObject marker = MeshHistory.marker(row);
        assertTrue(marker.getBoolean("rf_reception"));
        assertFalse(marker.has("signal"));
        assertFalse(rawFix.has("origin"));
        assertEquals("receiver", marker.getString("coordinate_role"));
        assertEquals("receiving radio link", marker.getString("measurement_scope"));
        assertEquals(2.5, marker.getDouble("snr"), 0.0);
        row.put("rssi", -92);
        assertEquals(-92, MeshHistory.marker(row).getInt("signal"));
        row.put("class", "local");
        assertNull(MeshHistory.marker(row));
    }

    @Test
    public void windowEventsRetainOriginalMeasurementTime() throws Exception {
        JSONObject raw = new JSONObject().put("at", 1200);
        EnvironmentState s = new EnvironmentState(12, 12300, new JSONObject());
        s.event(raw, 12300, "Expected identity without recent reception");
        assertEquals(12300, s.events.get(0).getLong("at"));
        assertEquals(1200, s.events.get(0).getLong("measured_at"));
        assertEquals(1200, raw.getLong("at"));
    }

    @Test
    public void boundedPlotSamplesOnlyEligiblePackets() throws Exception {
        List<JSONObject> samples = new ArrayList<>();
        Random seed = new Random(41);
        for (int i = 1; i <= 2000; i++)
            MeshHistory.sample(samples, new JSONObject().put("index", i), i, seed);
        assertEquals(MeshHistory.PLOT, samples.size());
        Set<Integer> distinct = new HashSet<>();
        for (JSONObject row : samples) distinct.add(row.getInt("index"));
        assertEquals(samples.size(), distinct.size());
        assertTrue(Collections.min(distinct) < 15);
        assertTrue(Collections.max(distinct) > 1950);
    }
}
