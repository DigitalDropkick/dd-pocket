package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.json.*;
import org.junit.Test;

import java.util.*;

public final class OperationalStateTest {
    private JSONObject wifi(String src, long at, int power) throws Exception {
        return new JSONObject()
                .put("src", src)
                .put("addr", "02:00:5E:00:53:11")
                .put("at", at)
                .put("rssi", power)
                .put("registry_confidence", "verified");
    }

    @Test
    public void sourceFiltersUseSameSnapshotAndExactInterface() throws Exception {
        EnvironmentState state = new EnvironmentState(37, 100000, new JSONObject());
        state.allRows = 4;
        JSONObject a = wifi(RfEvidence.WIFI, 99000, -65), b = wifi(RfEvidence.NATIVE, 97000, -43);
        String key = ObservationWindow.identity(a);
        state.observed.add(key);
        state.sourcesByIdentity.put(key, Arrays.asList(a, b));
        RadarFrame all = state.radar("All", "All", -200, 300000, 4096),
                filtered = state.radar("|Native Wi-Fi|", "verified", -55, 30000, 4096);
        assertEquals(37, all.sequence);
        assertEquals(all.sequence, filtered.sequence);
        assertEquals(1, all.unfiltered);
        assertEquals(1, all.eligible);
        assertEquals(1, filtered.eligible);
        assertEquals(RfEvidence.NATIVE, filtered.points.get(0).getString("src"));
        assertEquals(0, state.radar("All", "familiar", -200, 300000, 4096).eligible);
        assertEquals(0, state.radar("All", IdentityReview.HIDE_VERIFIED, -200, 300000, 4096).eligible);
        a.put("registry_confidence", "probable");
        assertEquals(1, state.radar("All", IdentityReview.HIDE_VERIFIED, -200, 300000, 4096).eligible);
        filtered.points.get(0).put("plot_rssi", -120);
        assertFalse(b.has("plot_rssi"));
    }

    @Test
    public void registryAndMembershipAreSeparateWhenStaging() throws Exception {
        Map<String, Long> members = new LinkedHashMap<>(), added = new LinkedHashMap<>();
        String id = "wifi|02:00:5E:00:53:12";
        added.put(id, 22L);
        members.put("ble|C2:00:5E:00:53:12", 10L);
        JSONArray changes = SiteChanges.diff(members, added, members.keySet());
        assertEquals(2, changes.length());
        assertFalse(changes.getJSONObject(0).getBoolean("before"));
        assertTrue(changes.getJSONObject(1).getBoolean("before"));
        assertEquals(1, members.size());
        assertEquals(10, changes.getJSONObject(1).getLong("observed"));
    }

    @Test
    public void cacheAndRelayHintsAreIndependentOfRfReception() throws Exception {
        byte[] node = {
            0x22, 0x0E, 0x08, 0x2A, 0x12, 0x0a, 0x12, 0x04, 0x54, 0x45, 0x53, 0x54, 0x1a, 0x02,
            0x54, 0x31
        };
        MeshWire.Frame frame = MeshWire.parse(node);
        assertEquals("!0000002a", frame.cachedNode.getString("node"));
        assertEquals("TEST", frame.cachedNode.getString("long_name"));
        assertNull(frame.packet);
        JSONObject pkt =
                new JSONObject()
                        .put("class", "fresh")
                        .put("source", "!00000042")
                        .put("seq", 1)
                        .put("time", 1000)
                        .put("rx_time", 1000)
                        .put("rssi", -88)
                        .put("snr", 2.5)
                        .put("hop_start", 3)
                        .put("hop_limit", 1)
                        .put("path", "relayed")
                        .put("relay_node", 4)
                        .put("receiver_node", "!0000002a");
        JSONObject row = RfEvidence.packet(pkt, "aaaa0000aaaa0000aaaa0000aaaa0000");
        assertEquals("Relayed", MeshHistory.path(row));
        assertEquals(4, row.getInt("relay_node"));
        assertEquals("receiving radio link", row.getString("measurement_scope"));
        assertFalse(row.has("final_transmitter"));
        assertFalse(row.has("fix"));
    }
}
