package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.Test;

public final class SweepHealthTest {
    @Test public void CPUUsesRealIntervalsAndStartsOverWithTheOwner() throws Exception {
        SweepHealth h = new SweepHealth();
        assertFalse(h.due("", 15));
        assertTrue(h.due("a", 100));
        assertFalse(h.frame("a", 1000, 100, 10).has("app_cpu_ms"));
        assertFalse(h.due("a", 30099));
        assertTrue(h.due("a", 30100));
        JSONObject r = h.frame("a", 300, 32100, 4010).put("run", "a");
        assertEquals(32000, r.getLong("interval_ms"));
        assertEquals(4000, r.getLong("app_cpu_ms"));
        assertTrue(SweepHealth.display(r, "a", 35100).getString("detail").contains("12.5%"));
        assertTrue(h.due("b", 32101));
        assertFalse(h.frame("b", 301, 32101, 4020).has("app_cpu_ms"));
        assertFalse(h.frame("b", 90000, 65000, 15).has("app_cpu_ms"));
        assertFalse(h.frame("b", 90500, 90, 20).has("app_cpu_ms"));
    }

    @Test public void staleOrCrossRunVitalsAreNotShownAsLive() throws Exception {
        JSONObject r = new SweepHealth().frame("a", 1000, 1500, 5).put("run", "a")
                .put("battery_deci_c", 342).put("battery_pct", 78).put("plugged", 2);
        assertNull(SweepHealth.display(r, "b", 1600));
        assertEquals("stale", SweepHealth.display(r, "a", 62000).getString("state"));
        assertEquals("stale", SweepHealth.display(r, "a", 100).getString("state"));
        String detail = SweepHealth.display(r, "a", 1600).getString("detail");
        assertTrue(detail.contains("34.2 °C") && detail.contains("external power"));
        assertFalse(detail.contains("CPU"));
    }

    @Test public void countersOnlyNoNamesIdsOrNegativeAges() throws Exception {
        JSONObject m = new JSONObject().put("session", "private").put("detail", "private")
                .put("inserted", 7).put("failed", 2).put("committed_measurement_ms", 4000);
        JSONObject a = SweepHealth.counters(m, 4900);
        assertEquals(3, a.length());
        assertEquals(900, a.getLong("last_measurement_age_ms"));
        assertFalse(a.toString().contains("private"));
        assertFalse(SweepHealth.counters(m, 3999).has("last_measurement_age_ms"));
    }
}
