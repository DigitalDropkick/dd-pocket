package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import java.util.*;
import org.json.JSONObject;
import org.junit.Test;

public class SignalTapTest {
    private static final long AT = 1_800_000_000_000L;

    private static JSONObject observation(String key, long time) throws Exception {
        return RfEvidence.event(RfEvidence.BLE, key, "02:00:5E:00:53:01", key,
                time, "advertisement", -58, 1);
    }

    @Test
    public void redrawCannotReplaceHeldTargetsOrChangeTheirOrder() throws Exception {
        JSONObject first = observation("first", AT);
        JSONObject next = observation("another", AT).put("addr", "02:00:5E:00:53:02");
        JSONObject third = observation("edge", AT).put("addr", "02:00:5E:00:53:03");
        List<JSONObject> drawn = new ArrayList<>(Arrays.asList(first, next, third));
        double[] distances = {12, 3, 30};
        RfPlot.HeldTap<List<JSONObject>> tap = new RfPlot.HeldTap<>();
        tap.down(10, 20, RfPlot.nearby(drawn, 24, i -> distances[i]));
        assertEquals(Arrays.asList(next, first, third), RfPlot.nearby(drawn, 30, i -> distances[i]));
        drawn.clear();
        drawn.add(observation("later format", AT + 1));
        tap.move(13, 24, 5);
        assertEquals(Arrays.asList(next, first), tap.take(null));
        assertNull(tap.take(null));
        tap.down(10, 20, RfPlot.nearby(drawn, 24, i -> 25));
        assertTrue(tap.take(drawn).isEmpty());
    }

    @Test
    public void panPinchAndCancelledGesturesNeverInspectAReplacement() {
        RfPlot.HeldTap<String> tap = new RfPlot.HeldTap<>();
        tap.down(0, 0, "selected");
        tap.move(3, 5, 5);
        tap.move(0, 0, 5);
        assertNull(tap.take("updated"));
        tap.down(0, 0, "selected");
        tap.discard();
        assertNull(tap.take("updated"));
        tap.down(0, 0, "selected");
        tap.clear();
        assertNull(tap.take(null));
        assertEquals("keyboard", tap.take("keyboard"));
    }

    private static SignalDisplay.Entry lane(SignalHistory history, long at) throws Exception {
        SignalHistory.Lane lane = history.snapshot(at, null).lanes.get(0);
        return new SignalDisplay.Entry(new SignalHistory.Reading(lane, at, 30_000), null);
    }

    @Test
    public void sameLaneRefreshKeepsPressedFrameAndKeyboardUsesCurrentFrame() throws Exception {
        SignalHistory history = new SignalHistory();
        history.accept(observation("first", AT), AT);
        SignalDisplay.Entry original = lane(history, AT);
        RfPlot.HeldTap<SignalDisplay.Entry> tap = new RfPlot.HeldTap<>();
        tap.down(0, 0, original);
        history.accept(observation("later", AT + 1000), AT + 1000);
        SignalDisplay.Entry current = lane(history, AT + 1000);
        assertEquals(original.reading.lane.key, current.reading.lane.key);
        assertEquals("first", tap.take(current).reading.lane.row.getString("key"));
        assertEquals("later", tap.take(current).reading.lane.row.getString("key"));
    }

    @Test
    public void saveMarkerDescribesLatestRowAndMedianCountsOnlyMeasuredSignals() throws Exception {
        JSONObject row = observation("latest", AT).put("saved_frame", true)
                .put("window_samples", 12).put("window_median", -59.5).put("window_rssi_samples", 8);
        String label = LiveReadings.sampleInfo(row);
        assertTrue(label.contains("Latest · Saved reading"));
        assertTrue(label.contains("Live window median -59.5 dBm · n=8"));
        assertFalse(label.contains("n=12"));
        row.put("saved_frame", false);
        assertTrue(LiveReadings.sampleInfo(row).contains("Latest · Temporary"));
        row.remove("window_median");
        assertFalse(LiveReadings.sampleInfo(row).contains("median"));
    }
}
