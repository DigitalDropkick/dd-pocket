package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.json.*;
import org.junit.Test;

import java.util.*;

public class WifiFamilyTest {
    private JSONObject ap(String mac, String name, int mhz, String caps) throws Exception {
        return new JSONObject()
                .put("addr", mac)
                .put("name", name)
                .put("ssid_state", name.isEmpty() ? "hidden" : "named")
                .put("mhz", mhz)
                .put("capabilities", caps);
    }

    @Test
    public void addressCluesNeedIndependentSupport() throws Exception {
        JSONObject a = ap("00:00:5E:00:53:20", "Bench", 2437, "[ESS]");
        JSONObject b = ap("02:00:5E:00:53:20", "", 5180, "[ESS]");
        assertTrue(
                WifiFamily.compare(a, b, null, null, 0)
                        .clues
                        .toString()
                        .contains("Address pattern only"));
        b.put("mhz", 2437);
        WifiFamily.Match m = WifiFamily.compare(a, b, null, null, 0);
        assertEquals("Possible family", m.level);
        assertTrue(m.clues.toString().contains("local/global"));
        assertEquals("Hidden SSID", WifiFamily.ssid(b));
        b.put("ssid_state", "unavailable");
        assertEquals("SSID unavailable", WifiFamily.ssid(b));
        assertNull(
                WifiFamily.compare(
                        a, ap("02:AA:BB:00:53:22", "Bench", 2437, "[ESS]"), null, null, 6));
        assertNull(WifiFamily.compare(a, a, null, null, 10));
    }

    @Test
    public void relatedSecurityNameAndRegistryConflict() throws Exception {
        JSONObject a = ap("00:00:5E:00:53:10", "Bench", 5180, "[WPA2-PSK-CCMP][ESS]");
        JSONObject b = ap("00:00:5E:00:53:12", "Bench-guest", 5180, "[ESS][WPA2-PSK-CCMP]");
        assertEquals("Probable family", WifiFamily.compare(a, b, null, null, 0).level);
        JSONObject x = new JSONObject().put("id", "A").put("confidence", "verified");
        JSONObject y = new JSONObject().put("id", "B").put("confidence", "verified");
        assertNull(WifiFamily.compare(a, b, x, y, 0));
        a.put("mbssid_profiles", new JSONArray().put(b.getString("addr")));
        assertEquals("Conflicting evidence", WifiFamily.compare(a, b, x, y, 0).level);
        assertEquals("Registry confirmed", WifiFamily.compare(a, b, x, x, 0).level);
        assertEquals("Advertised family", WifiFamily.compare(b, a, null, null, 0).level);
    }

    @Test
    public void parseOnlyCompleteAdvertisedProfilesAndWrapWithinSet() {
        byte[] data = {2, 0, 9, 83, 2, 0, 0, 0, 0, 85, 1, 1};
        String base = "02:00:5E:00:53:13";
        assertEquals(Collections.singleton("02:00:5E:00:53:10"), WifiFamily.profiles(base, data));
        for (int i = 0; i < data.length; i++)
            assertTrue(WifiFamily.profiles(base, Arrays.copyOf(data, i)).isEmpty());
        data[11] = 0;
        assertTrue(WifiFamily.profiles(base, data).isEmpty());
        data[11] = 4;
        assertTrue(WifiFamily.profiles(base, data).isEmpty());
        data[11] = 1;
        data[3] = 0;
        assertTrue(WifiFamily.profiles(base, data).isEmpty());
    }

    @Test
    public void strengthCorrelationRequiresMatchedDynamicScans() {
        Map<Long, Integer> a = new HashMap<>(), b = new HashMap<>();
        for (long n = 1; n <= 4; n++) {
            a.put(n, (int) (-40 - 4 * n));
            b.put(n, (int) (-42 - 4 * n));
        }
        assertEquals(4, WifiFamily.correlated(a, b));
        b.remove(1L);
        assertEquals(0, WifiFamily.correlated(a, b));
        b.put(5L, -50);
        assertEquals(0, WifiFamily.correlated(a, b));
        b.put(1L, -91);
        assertEquals(0, WifiFamily.correlated(a, b));
        for (long n = 1; n <= 4; n++) b.put(n, -60);
        assertEquals(0, WifiFamily.correlated(a, b));
    }
}
