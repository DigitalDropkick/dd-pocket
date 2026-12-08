package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import java.util.*;
import org.json.*;
import org.junit.Test;

public class HomeTrialTest {
  @Test
  public void everyStageWaitsForASeparateConfirmationAndFullDuration() throws Exception {
    JSONObject t = HomeTrial.create(1000, new JSONArray());
    long elapsed = 500, wall = 10000;
    Set<String> owners = new HashSet<>();
    int[] durations = {600, 300, 300, 300, 300, 600};
    for (int i = 0; i < 6; i++) {
      assertEquals("waiting", t.getString("state"));
      assertEquals(i, t.getInt("stage"));
      assertEquals(durations[i] * 1000L, HomeTrial.remaining(t, elapsed));
      JSONObject s = HomeTrial.confirm(t, wall, elapsed, 12);
      assertTrue(owners.add(s.getString("owner")));
      assertThrows(JSONException.class, () -> HomeTrial.confirm(t, 1, 1, 12));
      elapsed += durations[i] * 1000L;
      wall += durations[i] * 1000L;
      HomeTrial.end(t, "Completed", wall, elapsed, true);
      elapsed += 900123;
      wall += 900123;
    }
    assertEquals("complete", t.getString("state"));
    assertEquals(6, t.getJSONArray("segments").length());
    assertEquals(0, HomeTrial.remaining(t, elapsed));
    assertThrows(JSONException.class, () -> HomeTrial.confirm(t, 1, 1, 12));
  }

  @Test
  public void pausedTimeAndDuplicateClosuresDoNotConsumeSamplingTime() throws Exception {
    JSONObject t = HomeTrial.create(1, new JSONArray());
    HomeTrial.confirm(t, 8000, 1000, 4);
    HomeTrial.end(t, "paused", 10000, 3000, false);
    assertEquals(598000, HomeTrial.remaining(t, 99999999));
    HomeTrial.end(t, "duplicate", 47, 77, true);
    HomeTrial.confirm(t, 70000, 94000, 4);
    assertEquals(598000, HomeTrial.segment(t).getLong("planned_ms"));
    HomeTrial.end(t, "completed", 668000, 692000, true);
    assertEquals(1, t.getInt("stage"));
    assertEquals(2, new JSONObject(t.toString()).getJSONArray("segments").length());
  }

  @Test
  public void interruptedAtDeadlineDoesNotInventCompletionOrDiscardOriginalDuration()
      throws Exception {
    JSONObject t = HomeTrial.create(1, new JSONArray());
    HomeTrial.confirm(t, 5, 10, 1);
    HomeTrial.end(t, "process gap", 800000, 700000, false);
    assertEquals(0, t.getInt("stage"));
    assertEquals("paused", t.getString("state"));
    assertTrue(HomeTrial.segment(t).getBoolean("repeat_required"));
    assertEquals(600000, HomeTrial.segment(t).getLong("active_ms"));
    assertEquals(600000, HomeTrial.remaining(t, 900000));
    HomeTrial.abort(t, 900001);
    assertEquals("aborted", t.getString("state"));
  }

  @Test
  public void exactAddressesAndMethodSpecificStatistics() throws Exception {
    assertEquals(1, HomeTrial.priorities("02:00:00:00:00:01, 02:00:00:00:00:01").length());
    assertThrows(JSONException.class, () -> HomeTrial.priorities("invalid"));
    HomeTrialReport.Stage stage = new HomeTrialReport.Stage();
    String addr = "02:00:00:00:00:01";
    for (int i = 0; i < 4; i++)
      stage.accept(
          RfEvidence.event(
              RfEvidence.BLE, "b" + i, addr, "", 5 + i, "advertisement", -80 + i * 5, 1));
    stage.accept(
        RfEvidence.event(PhoneBluetooth.CLASSIC, "c", addr, "", 10, "classic_response", -33, 1));
    stage.accept(RfEvidence.event(RfEvidence.WIFI, "w", addr, "", 10, "cached", -22, 1));
    stage.accept(
        RfEvidence.event(PhoneBluetooth.PHONE, "p", addr, "", 10, "local_event", Double.NaN, 1));
    assertEquals(2, stage.identities.size());
    assertEquals(1, stage.local);
    assertEquals(Long.valueOf(1), stage.other.get(RfEvidence.WIFI + " / cached"));
    JSONObject b = stage.identities.get("ble|" + addr).json(2000, true);
    assertEquals(-72.5, b.getDouble("median_dbm"), 0);
    assertEquals(2, b.getDouble("ble_ads_per_recording_second"), 0);
    assertEquals(-80, b.getInt("min_dbm"));
    assertEquals(-65, b.getInt("max_dbm"));
    assertFalse(stage.usable(RfEvidence.BLE));
    stage.sealed = true;
    stage.coverage.put(RfEvidence.BLE, 2000L);
    assertTrue(stage.usable(RfEvidence.BLE));
    stage.gaps.add(RfEvidence.BLE);
    assertFalse(stage.usable(RfEvidence.BLE));
    assertFalse(stage.usable(RfEvidence.WIFI));
  }
}
