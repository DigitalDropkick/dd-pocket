package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.Test;

public final class SweepTimingTest {
  @Test
  public void lowBatteryStopCanRecoverFromTheExactInterruptedSession() throws Exception {
    String id = "a".repeat(32);
    JSONObject receipt = new JSONObject().put("id", id).put("state", "stop_requested");
    assertFalse(RoundNative.verified("stop", receipt, id, 1));
    JSONObject proof = new JSONObject().put("outcome", "unverified");
    receipt.put("state", "interrupted").put("recovery", proof);
    assertFalse(RoundNative.verified("session", receipt, id, 1));
    proof.put("outcome", "verified");
    for (String op : new String[] {"start", "stop", "session"}) {
      assertTrue(RoundNative.verified(op, receipt, id, 1));
      assertFalse(RoundNative.verified(op, receipt, "b".repeat(32), 1));
      assertFalse(RoundNative.verified(op, receipt, "", 1));
    }
    assertFalse(RoundNative.verified("inspect", receipt.put("ready", true), id, 1));
    assertFalse(RoundNative.verified("restore", receipt, id, 1));
    assertFalse(RoundNative.verified("session", receipt.put("state", "listening"), id, 1));
  }

  @Test
  public void manualRecoveryMustBeVerifiedAndNewerThanTheReservation() throws Exception {
    JSONObject proof = new JSONObject().put("outcome", "verified");
    JSONObject receipt = new JSONObject().put("restored", true).put("recovery", proof);
    assertFalse(RoundNative.verified("restore", receipt, "prior", 1000));
    proof.put("ended_utc", "1970-01-01T00:00:02Z");
    assertFalse(RoundNative.verified("restore", receipt, "prior", 3000));
    assertFalse(RoundNative.verified("restore", receipt, "prior", 0));
    assertTrue(RoundNative.verified("restore", receipt, "prior", 1000));
    assertFalse(RoundNative.verified("restore", receipt.put("restored", false), "prior", 1000));
  }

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
