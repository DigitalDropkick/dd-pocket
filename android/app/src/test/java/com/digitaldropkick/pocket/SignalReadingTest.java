package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class SignalReadingTest {
    @Test
    public void rssiOnlyHasTrendWithoutDistanceOrFix() throws Exception {
        long now = 1_800_000_000_000L;
        List<JSONObject> rows = new ArrayList<>();
        for (int i = 0; i < 10; i++)
            rows.add(
                    RfEvidence.event(
                            RfEvidence.BLE,
                            "s" + i,
                            "synthetic",
                            "",
                            now - 200L * i,
                            "advertisement",
                            i < 5 ? -57 : -69,
                            1));
        SignalReading r = SignalReading.from(rows, now);
        assertEquals(10, r.history.size());
        assertEquals(-57, r.smooth, .001);
        assertEquals("Stronger", r.trend());
        assertEquals("Unclassified", SignalReading.evidence(r.latest));
        assertNull(SignalReading.from(rows, now + 301000).latest);
        assertTrue(Double.isNaN(SignalReading.from(rows, now + 40000).smooth));
    }

    @Test
    public void androidBootClockIsConvertedOnce() {
        assertEquals(999_250, BleEvents.wallMillis(9_250_000_000L, 10_000_000_000L, 1_000_000L));
        assertEquals(0, BleEvents.wallMillis(11, 10, 1_000_000L));
        assertEquals(0, BleEvents.wallMillis(0, 10, 1_000_000L));
    }

    @Test
    public void callbackDelayAndMeasurementUseTheSameMillisecondBoundary() {
        long received = 1_800_000_000_000L, nanos = 20_000_000_009L;
        for (long lag : new long[] {0, 1, 999_999, 1_000_000, 1_000_001, 3_299_999_999L}) {
            long at = BleEvents.wallMillis(nanos - lag, nanos, received);
            assertEquals(received - lag / 1_000_000L, at);
            assertTrue(at <= received);
        }
    }
}
