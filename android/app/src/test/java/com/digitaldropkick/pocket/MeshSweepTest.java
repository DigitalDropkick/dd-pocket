package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.json.*;
import org.junit.Test;

import java.util.*;

public class MeshSweepTest {
    private static final String ID = "a0000000000000000000000000000001";
    private static final long NOW = 2000000000000L;

    private JSONObject row(String classification, long at, long sequence) throws JSONException {
        JSONObject wire =
                new JSONObject()
                        .put("source", "!7f000003")
                        .put("class", classification)
                        .put("time", (at + 200) / 1000.)
                        .put("rx_time", at / 1000.)
                        .put("transport", 1)
                        .put("rssi", -115)
                        .put("snr", -9)
                        .put("path", "relayed")
                        .put("arrival_phase", "listening")
                        .put("seq", sequence);
        return RfEvidence.packet(wire, ID);
    }

    @Test
    public void deliveriesAndFixedWindowGraphUseDifferentClocks() throws Exception {
        JSONObject a = row("fresh", NOW - 7000, 1);
        JSONObject b = row("historical", NOW - 1800000, 2).put("received", NOW - 300);
        JSONObject c = row("local", NOW - 2000, 3);
        JSONObject d = row("mqtt", NOW - 4000, 4);
        JSONObject e = row("fresh", NOW - 400000, 5);
        JSONObject f = row("fresh", NOW - 700, 6).put("via_mqtt", true);
        JSONObject run =
                new JSONObject()
                        .put("id", ID)
                        .put("heartbeat", NOW / 1000.)
                        .put("state", "listening");
        MeshSweep s = new MeshSweep("Native USB", run, Arrays.asList(a, b, c, d, e, f), 620, NOW);
        assertEquals(1, s.plot.size());
        assertSame(a, s.latestRf);
        assertSame(b, s.latestDelivery);
        assertEquals(620, s.packets);
        assertTrue(s.status().contains("listening"));
        assertTrue(s.lastReading().contains("Relayed"));
        assertTrue(s.deliverySummary().contains("1 historical"));
    }

    @Test
    public void cameraUsesOnlyPromptNativeMeasurementsAfterHandshake() throws Exception {
        JSONObject live = row("fresh", NOW, 1);
        assertTrue(MeshSweep.cameraEligible(live));
        for (String kind :
                Arrays.asList(
                        "local",
                        "mqtt",
                        "unverified",
                        "historical",
                        "undated",
                        "clock_uncertain",
                        "historical_import"))
            assertFalse(MeshSweep.cameraEligible(row(kind, NOW, 2)));
        assertFalse(MeshSweep.cameraEligible(row("fresh", NOW, 2).put("transport", 5)));
        assertFalse(MeshSweep.cameraEligible(row("fresh", NOW, 2).put("received", NOW - 1)));
        assertFalse(MeshSweep.cameraEligible(row("fresh", NOW, 2).put("received", NOW + 4000)));
        assertFalse(
                MeshSweep.cameraEligible(row("fresh", NOW, 2).put("arrival_phase", "handshake")));
        assertFalse(MeshSweep.cameraEligible(row("fresh", NOW, 2).put("via_mqtt", true)));
        assertFalse(MeshSweep.cameraEligible(row("fresh", NOW, 2).put("rssi", 42)));
    }

    @Test
    public void staleReceiptQuietSessionAndStaleRfAreVisible() throws Exception {
        JSONObject run =
                new JSONObject()
                        .put("id", ID)
                        .put("state", "listening")
                        .put("heartbeat", (NOW - 31000) / 1000.);
        MeshSweep s =
                new MeshSweep(
                        "Native USB",
                        run,
                        Collections.singletonList(row("fresh", NOW - 135000, 1)),
                        1,
                        NOW);
        assertTrue(s.status().contains("heartbeat stale"));
        assertTrue(s.lastReading().contains("stale"));
        MeshSweep quiet =
                new MeshSweep(
                        "Native USB", run, Collections.singletonList(row("local", NOW, 2)), 1, NOW);
        assertTrue(quiet.plot.isEmpty());
        assertTrue(quiet.lastReading().contains("Waiting"));
        assertTrue(quiet.deliverySummary().contains("1 local"));
    }

    @Test
    public void oneMeshPacketCreatesReceiverSpotWithNoTransmitterDirection() {
        CameraTrail trail = new CameraTrail("receiver-link", true);
        long t = 1000 * CameraTrail.MS;
        trail.frame(new CameraTrail.Position(t, 0, 0, 0), t);
        trail.sample("receiver-link", t + 20 * CameraTrail.MS, t + 24 * CameraTrail.MS, -138);
        trail.frame(
                new CameraTrail.Position(t + 40 * CameraTrail.MS, .2f, 0, 0),
                t + 40 * CameraTrail.MS);
        assertEquals(1, trail.spots.size());
        assertEquals(.1f, trail.spots.get(0).position.x, .001);
        assertNull(trail.guidance(t + 40 * CameraTrail.MS).target);
        trail.clear();
        assertTrue(trail.spots.isEmpty());
    }
}
