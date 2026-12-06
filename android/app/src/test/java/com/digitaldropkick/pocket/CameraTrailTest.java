package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.junit.Test;

public class CameraTrailTest {
    static final String ADDR = "C2:00:5E:00:53:11";
    static final long MS = CameraTrail.MS;
    CameraTrail trail = new CameraTrail(ADDR);
    long now = 1000 * MS;

    private void frame(float x) {
        now += 40 * MS;
        trail.frame(new CameraTrail.Position(now, x, 0, 0), now + 10 * MS);
    }

    private void visit(float x, int rssi, int samples) {
        frame(x);
        for (int i = 0; i < samples; i++) {
            frame(x);
            trail.sample(ADDR, now, now + 12 * MS, rssi);
        }
    }

    @Test
    public void placementUsesMeasurementTime() {
        frame(0);
        long start = now;
        frame(.8f);
        trail.sample(ADDR, start + 20 * MS, now + 2 * MS, -61);
        assertEquals(.4f, trail.spots.get(0).position.x, .001);
        trail.sample(ADDR, start + 20 * MS, now + 5 * MS, -32);
        trail.sample("C2:00:5E:00:53:12", now, now + 5 * MS, -50);
        assertEquals(1, trail.spots.get(0).samples);
    }

    @Test
    public void sampleAheadOfCameraIsBoundedAndMatchedWhenBracketed() {
        frame(0);
        long at = now + 12 * MS;
        trail.sample(ADDR, at, at + 5 * MS, -40);
        assertTrue(trail.spots.isEmpty());
        frame(1);
        assertEquals(.3f, trail.spots.get(0).position.x, .001);
    }

    @Test
    public void delayedFutureInvalidAndPreSessionReadingsCannotPlaceMarkers() {
        frame(0);
        frame(0);
        trail.sample(ADDR, now, now + CameraTrail.MAX_CALLBACK_AGE + 1, -70);
        trail.sample(ADDR, now + MS, now, -70);
        trail.sample(ADDR, now, now, 127);
        trail.sample(ADDR, now - 90 * MS, now, -70);
        assertTrue(trail.spots.isEmpty());
        assertFalse(CameraTrail.clockValid(0, now));
        assertFalse(CameraTrail.clockValid(now + MS, now));
    }

    @Test
    public void rotationOrNearbyJitterCannotConfirmDirection() {
        for (int i = 0; i < 24; i++) visit((i % 2) * .18f, -70 + i % 3, 1);
        assertEquals(1, trail.spots.size());
        assertNull(trail.guidance(now).target);
        visit(.75f, -40, 20);
        assertEquals(1, trail.spots.size());
        assertNull(trail.guidance(now).target);
    }

    @Test
    public void arrowNeedsTwoQualifiedSpotsAndARepeatedAdvantage() {
        visit(0, -54, 5);
        visit(1, -60, 4);
        assertNull(trail.guidance(now).target);
        visit(1, -60, 1);
        assertTrue(trail.guidance(now).text.contains("Revisit"));
        visit(0, -54, 4);
        assertNull(trail.guidance(now).target);
        visit(0, -54, 1);
        assertEquals(1, trail.guidance(now).target.id);
        assertEquals(10, trail.spots.get(0).samples);
        assertNull(trail.guidance(now + CameraTrail.FRESH + 1).target);
        visit(1, -48, 5);
        assertNull(trail.guidance(now).target);
    }

    @Test
    public void conflictingRevisitCannotBorrowTheFirstMedian() {
        visit(0, -42, 5);
        visit(1, -62, 5);
        visit(0, -61, 5);
        assertEquals("No clear difference", trail.guidance(now).text);
        assertNull(trail.guidance(now).target);
    }

    @Test
    public void equalityAndSingleSpikesCannotCreateAnArrow() {
        visit(0, -60, 4);
        visit(0, -35, 1);
        visit(2, -60, 5);
        visit(0, -60, 5);
        assertEquals(-60, trail.spots.get(0).median(), 0);
        assertNull(trail.guidance(now).target);
    }

    @Test
    public void frameGapAndClockRewindClearAllEvidence() {
        visit(0, -43, 5);
        visit(1, -65, 5);
        visit(0, -42, 5);
        assertNotNull(trail.guidance(now).target);
        long old = now;
        now += CameraTrail.MAX_FRAME_GAP + 1;
        frame(0);
        trail.sample(ADDR, old, now, -42);
        assertTrue(trail.spots.isEmpty());
        visit(0, -42, 5);
        trail.frame(new CameraTrail.Position(now - 20 * MS, 0, 0, 0), now);
        assertTrue(trail.spots.isEmpty());
        visit(0, -42, 5);
        trail.clear();
        assertTrue(trail.spots.isEmpty());
        assertNull(trail.guidance(now).target);
    }

    @Test
    public void suspectCameraClockDiscardsTheTrail() {
        visit(0, -45, 5);
        trail.frame(new CameraTrail.Position(now + 1000 * MS, 0, 0, 0), now);
        assertTrue(trail.spots.isEmpty());
    }

    @Test
    public void arrowTurnsInDisplayCoordinatesOnlyForAUsableHorizontalVector() {
        assertEquals(0, CameraTrail.turnDegrees(0, -1, 0, -2), .001);
        assertEquals(90, CameraTrail.turnDegrees(0, -1, 2, 0), .001);
        assertEquals(-90, CameraTrail.turnDegrees(0, -1, -2, 0), .001);
        assertEquals(180, Math.abs(CameraTrail.turnDegrees(1, 0, -2, 0)), .001);
        assertTrue(Float.isNaN(CameraTrail.turnDegrees(0, .12f, 1, 0)));
        assertTrue(Float.isNaN(CameraTrail.turnDegrees(0, -1, 0, .2f)));
    }
}
