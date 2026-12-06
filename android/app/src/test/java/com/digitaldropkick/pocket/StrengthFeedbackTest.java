package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.junit.Test;

public class StrengthFeedbackTest {
    @Test
    public void fullScaleNeedsOnlyRssiAndSaturatesAtBothEnds() {
        assertEquals(-1, SignalMeter.level(Double.NaN));
        assertEquals(0, SignalMeter.level(-150));
        assertEquals(0, SignalMeter.level(-120));
        assertEquals(50, SignalMeter.level(-80));
        assertEquals(100, SignalMeter.level(-40));
        assertEquals(100, SignalMeter.level(-20));
    }

    @Test
    public void movementUsesFreshAbsoluteTimeAndNovelSample() {
        StrengthFeedback policy = new StrengthFeedback();
        long t = 1_800_000_000_000L;
        assertFalse(policy.update(true, -82, t, t, 1500));
        assertFalse(policy.update(true, -70, t, t + 500, 2000));
        assertTrue(policy.update(true, -77, t + 1000, t + 1000, 2500));
        assertFalse(policy.update(true, -76, t + 2000, t + 2000, 3500));
        assertFalse(policy.update(true, -71, t + 2500, t + 2500, 4000));
        assertTrue(policy.update(true, -70, t + 4000, t + 4000, 5500));
        assertFalse(policy.update(true, -62, t + 4500, t + 36000, 37000));
        assertFalse(policy.update(true, -55, t + 39000, t + 38000, 39000));
        // A long radio gap establishes a new starting level; no catch-up buzz.
        assertFalse(policy.update(true, -45, t + 180000, t + 180000, 181000));
    }

    @Test
    public void weakeningAndReenableDoNotPulseAndGapsSupportSlowWifi() {
        StrengthFeedback p = new StrengthFeedback();
        long t = 1_800_000_000_000L;
        assertFalse(p.update(false, -90, t, t, 1000));
        assertFalse(p.update(true, -55, t + 1000, t + 1000, 2000));
        assertFalse(p.update(true, -70, t + 2000, t + 2000, 3000));
        assertFalse(p.update(true, Double.NaN, t + 2000, t + 40000, 41000));
        assertTrue(p.update(true, -63, t + 60000, t + 60000, 61000));
        assertFalse(p.update(false, -50, t + 61000, t + 61000, 62000));
        assertFalse(p.update(true, -45, t + 62000, t + 62000, 63000));
    }
}
