package com.digitaldropkick.pocket;

import static org.junit.Assert.*;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.junit.Test;

public final class SweepLimitTest {
    private final ZoneId zone = ZoneId.of("America/New_York");

    private long time(String stamp) {
        return ZonedDateTime.parse(stamp).toInstant().toEpochMilli();
    }

    @Test public void overnightClockAndDurationsAreIndependentOfCycleLength() {
        long start=time("2026-12-20T23:45:15-05:00");
        assertEquals(26_085_000L,SweepLimit.length(-1,420,start,zone));
        assertEquals(0,SweepLimit.length(0,-1,start,zone));
        assertEquals(SweepLimit.MINUTES.length,SweepLimit.LABELS.length);
        for (int choice : SweepLimit.MINUTES) {
            if (choice>0) assertEquals(choice*60_000L,SweepLimit.length(choice,0,start,zone));
        }
        assertThrows(IllegalArgumentException.class,()->SweepLimit.length(-1,1425,start,zone));
        assertThrows(IllegalArgumentException.class,()->SweepLimit.length(-1,1426,start,zone));
        assertThrows(IllegalArgumentException.class,()->SweepLimit.length(-1,1440,start,zone));
        assertThrows(IllegalArgumentException.class,()->SweepLimit.length(999,0,start,zone));
    }

    @Test public void localClockGapsAndRepeatedHoursRequireExplicitDuration() {
        long spring=time("2026-03-08T00:00:00-05:00");
        long fall=time("2026-11-01T00:00:00-04:00");
        assertThrows(IllegalArgumentException.class,()->SweepLimit.length(-1,150,spring,zone));
        assertThrows(IllegalArgumentException.class,()->SweepLimit.length(-1,90,fall,zone));
        assertEquals(6*3_600_000L,SweepLimit.length(-1,420,spring,zone));
        assertEquals(8*3_600_000L,SweepLimit.length(-1,420,fall,zone));
    }

    @Test public void finalCycleCannotBorrowTimeFromAfterTheStop() {
        long budget=40*60_000L, deadline=45*60_000L;
        assertEquals(budget,SweepLimit.cap(budget,0));
        assertEquals(budget,SweepLimit.cap(budget,deadline));
        assertEquals(deadline,SweepLimit.cap(2*budget,deadline));
        long lease=SweepLimit.available(2*budget,budget,deadline);
        assertEquals(300_000,lease);
        assertFalse(Rotation.leaseFits(budget+10_000,budget,1,0,lease,RoundNative.RESERVED_MS));
        assertEquals(0,SweepLimit.available(budget,deadline+1,deadline));
        assertEquals(2*budget,SweepLimit.available(2*budget,budget,0));
    }

    @Test public void timedPlanDistinguishesImpossibleFromBelowReserve() {
        SweepBudget plan = SweepBudget.estimate("dual-15", 0);
        assertTrue(plan.budget > plan.floor);
        assertEquals("", SweepBudget.timedWarning("dual-15", 0, 0));
        assertTrue(SweepBudget.timedWarning("dual-15", 0, plan.floor * 1000L - 1)
                .contains("Too little time"));
        assertTrue(SweepBudget.timedWarning("dual-15", 0, plan.floor * 1000L)
                .contains("recovery"));
        assertEquals("", SweepBudget.timedWarning("dual-15", 0, plan.budget * 1000L));
    }

    @Test public void protectedRepeatsStopOnHeatPowerOrUnavailableTelemetry() {
        assertEquals("",SweepLimit.guard(true,389,0));
        assertEquals(SweepLimit.HOT,SweepLimit.guard(true,390,0));
        assertFalse(SweepLimit.guard(false,320,0).isEmpty());
        assertFalse(SweepLimit.guard(true,320,1).isEmpty());
        assertFalse(SweepLimit.guard(true,320,-1).isEmpty());
        assertFalse(SweepLimit.guard(true,Integer.MIN_VALUE,0).isEmpty());
    }

    @Test public void firstCycleConsentIsNeverRenewedOrPersisted() {
        long start=10000, deadline=start+1800000;
        long until=SweepLimit.supervisedEnd(true,start,1200000,deadline);
        assertEquals(start+1200000,until);
        assertTrue(SweepLimit.supervised(start,until,deadline,until-1));
        assertFalse(SweepLimit.supervised(start,until,deadline,until));
        assertFalse(SweepLimit.supervised(start,until,deadline,start-1));
        assertEquals(0,SweepLimit.supervisedEnd(false,start,1200000,deadline));
        assertEquals(0,SweepLimit.supervisedEnd(true,start,1200000,0));
        assertEquals(deadline,SweepLimit.supervisedEnd(true,start,3600000,deadline));
        assertEquals(start+3600000,SweepLimit.supervisedEnd(true,start,7200000,start+8000000));
        assertFalse(SweepLimit.supervised(start,start+7200000,start+8000000,start+5000));
    }

    @Test public void supervisedStillNeedsAndroidAndBatteryHealth() {
        assertEquals("",SweepLimit.policy(true,394,0,2,true));
        assertEquals("",SweepLimit.policy(true,399,0,2,true));
        assertEquals(SweepLimit.ATTENDED_HOT,SweepLimit.policy(true,400,0,2,true));
        assertEquals(SweepLimit.ATTENDED_HOT,SweepLimit.policy(true,440,0,2,true));
        assertEquals("Android thermal warning",SweepLimit.policy(true,400,1,2,true));
        assertEquals(SweepLimit.HOT,SweepLimit.policy(true,394,0,2,false));
        for (boolean active : new boolean[]{false,true}) {
            assertEquals("Android thermal warning",SweepLimit.policy(true,391,1,2,active));
            assertEquals("External power lost",SweepLimit.policy(false,350,0,2,active));
            assertEquals(SweepLimit.HEALTH,SweepLimit.policy(true,350,0,3,active));
            assertFalse(SweepLimit.policy(true,Integer.MIN_VALUE,0,2,active).isEmpty());
            assertFalse(SweepLimit.policy(true,320,-1,2,active).isEmpty());
        }
        assertFalse(SweepLimit.policy(true,390,0,1,true).isEmpty());
        assertFalse(SweepLimit.policy(true,390,0,-1,true).isEmpty());
    }
}
