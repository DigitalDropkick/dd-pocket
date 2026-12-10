package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.junit.Test;

public final class SweepTimingTest {
  @Test
  public void localLongPassIsNeverStartedWithoutEnoughTimeToRestore() {
    String profile = CustomBeaconPlan.DEFAULT;
    assertEquals(2160, CustomBeaconPlan.parse(profile).total);
    assertEquals(43, RoundNative.cycleMinutes(10, profile));
    long reserve = RoundNative.reserve(profile), period = 43 * Rounds.MINUTE;
    assertTrue(RoundNative.fits(10000, period, 0, -1, period - 10000, 10000, reserve));
    assertFalse(RoundNative.fits(10000, period, 0, -1, reserve - 1, 10000, reserve));
    assertFalse(RoundNative.fits(10000, period, 0, 0, period, 10000, reserve));
    assertFalse(RoundNative.fits(9000, period, 0, -1, period, 10000, reserve));
    assertEquals(
        MonitorBridge.startTimeout("handset@" + profile),
        MonitorBridge.startTimeout("sweep@" + profile));
    assertTrue(MonitorBridge.startTimeout("sweep@" + profile) > reserve);
  }

  @Test
  public void fixedOfflineSweepLeavesTimeForOtherRadios() {
    assertEquals(10, RoundNative.cycleMinutes(10, "dual"));
    assertEquals(15, RoundNative.cycleMinutes(15, "dual-15"));
    assertFalse(RoundNative.mayPreflight(10000, 10 * Rounds.MINUTE, 0, -1, 10 * Rounds.MINUTE));
  }
}
