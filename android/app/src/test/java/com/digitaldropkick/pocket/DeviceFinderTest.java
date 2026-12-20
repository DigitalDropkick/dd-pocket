package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import java.util.*;
import org.json.*;
import org.junit.Test;

public class DeviceFinderTest {
  static final long T = 1_800_000_000_000L;
  static final String A = "02:00:5E:00:23:01", B = "02:00:5E:00:23:02";

  JSONObject row(String src, String addr, long age, String kind) throws Exception {
    return RfEvidence.event(src, addr + age, addr, "", T - age, kind, -64, 1);
  }

  EnvironmentState state() {
    return new EnvironmentState(13, T, new JSONObject());
  }

  @Test
  public void countsEquipmentOnlyForVerifiedTypedClaims() throws Exception {
    EnvironmentState s = state();
    for (String src : new String[] {RfEvidence.BLE, RfEvidence.WIFI, RfEvidence.NATIVE}) {
      s.measurements.add(
          row(src, A, 1, src.equals(RfEvidence.BLE) ? "advertisement"
              : src.equals(RfEvidence.WIFI) ? "platform_update" : "beacon")
              .put("asset_id", "bench")
              .put("asset_name", "Desk")
              .put("registry_confidence", "verified"));
    }
    s.measurements.add(
        row(RfEvidence.BLE, B, 2, "advertisement")
            .put("registry_confidence", "probable")
            .put("asset_id", "bench")
            .put("asset_name", "Desk"));
    DeviceRecognition d = new DeviceRecognition(s, "All");
    assertEquals(3, d.identities);
    DeviceRecognition.Card c = d.cards.get(DeviceRecognition.Group.VERIFIED).get(0);
    assertEquals(2, c.interfaces.size());
    assertEquals(3, c.readings.size());
    assertFalse(c.personal);
    assertEquals("Possible · Desk", d.cards.get(DeviceRecognition.Group.REVIEW).get(0).title);
    assertEquals(2, new DeviceRecognition(s, "|Bluetooth LE|").identities);
  }

  @Test
  public void clientAndMismatchedSourceCannotInheritAnAccessPointClaim() throws Exception {
    EnvironmentState s = state();
    for (JSONObject frame : new JSONObject[] {
        row(RfEvidence.WIFI, A, 1, "beacon"),
        row(RfEvidence.NATIVE, A, 2, "beacon").put("role", "client_heard"),
        row(RfEvidence.NATIVE, B, 3, "platform_update")
    }) {
      JSONObject label = new JSONObject().put("registry_confidence", "verified")
          .put("asset_id", "lab").put("asset_name", "Synthetic AP");
      SessionReplay.annotate(frame, label, null);
      assertFalse(frame.has("asset_name"));
      s.measurements.add(frame.put("registry_confidence", "verified")
          .put("asset_id", "lab").put("asset_name", "Synthetic AP"));
      assertFalse(RadioLabel.display(frame).contains("Synthetic AP"));
    }
    assertTrue(new DeviceRecognition(s, "All").cards.get(DeviceRecognition.Group.VERIFIED).isEmpty());
  }

  @Test
  public void ignoresHistoricalMqttStaleAndAggregateButKeepsMissingRssi() throws Exception {
    EnvironmentState s = state();
    JSONObject heard = row(RfEvidence.BLE, A, 20, "advertisement");
    heard.remove("rssi");
    s.measurements.add(heard);
    s.measurements.add(row(RfEvidence.BLE, B, 30_001, "advertisement"));
    s.measurements.add(row(RfEvidence.WIFI, B, 85_000, "platform_update"));
    s.measurements.add(row(RfEvidence.WIFI, A, 3, "cached"));
    s.measurements.add(row(RfEvidence.NATIVE, A, 1, "dwell"));
    s.measurements.add(row(RfEvidence.LORA, "!01234567", 1, "fresh").put("via_mqtt", true));
    assertEquals(2, new DeviceRecognition(s, "All").identities);
  }

  @Test
  public void fullRecordCanBeNormalizedButPartialOrWrongRoleFails() {
    for (String value :
        new String[] {A, A.replace(':', '-'), A.replace(":", "").toLowerCase(Locale.ROOT)})
      assertTrue(value, ExactRecord.matches("ble", A, value));
    assertFalse(ExactRecord.matches("ble", A, B));
    assertFalse(ExactRecord.matches("wifi", A, "23:01"));
    assertFalse(ExactRecord.matches("network_client", A, A));
    assertTrue(ExactRecord.matches("lora", "!abcdef12", "!ABCDEF12"));
    assertFalse(ExactRecord.matches("ble", A, "!ABCDEF12"));
  }

  @Test
  public void knownAndEnvironmentalAreIndependent() throws Exception {
    EnvironmentState s = state();
    s.signalSite = new SignalSite("Home", "");
    s.signalSite.seen.put(RfEvidence.BLE, Collections.singleton("ble|" + A));
    s.measurements.add(row(RfEvidence.BLE, A, 4, "advertisement").put("bonded", true));
    s.measurements.add(
        row(RfEvidence.BLE, B, 2, "advertisement").put("relationship", "Family device"));
    DeviceRecognition d = new DeviceRecognition(s, "All");
    assertTrue(d.cards.get(DeviceRecognition.Group.VERIFIED).isEmpty());
    assertEquals(1, d.cards.get(DeviceRecognition.Group.FAMILIAR).size());
    assertTrue(
        d.cards
            .get(DeviceRecognition.Group.REVIEW)
            .get(0)
            .basis()
            .contains("ownership unconfirmed"));
  }

  @Test
  public void checkActualAdvertisedFieldsAndOmitMissing() throws Exception {
    JSONObject r = row(RfEvidence.BLE, A, 0, "advertisement").put("name", "Bench");
    JSONObject m =
        new JSONObject().put("companies", new JSONArray().put(new JSONObject().put("id", "004C")));
    r.put("metadata", m);
    JSONObject reference = IdentityReconciliation.profile(r);
    r.put("name", "Desk");
    m.put("companies", new JSONArray().put(new JSONObject().put("id", "0006")));
    assertEquals(2, IdentityReconciliation.differences(reference, r).size());
    r.remove("name");
    r.remove("metadata");
    assertTrue(IdentityReconciliation.differences(reference, r).isEmpty());
    JSONObject ap =
        row(RfEvidence.WIFI, B, 1, "platform_update").put("ssid_state", "named").put("name", "Lab");
    JSONObject original = IdentityReconciliation.profile(ap);
    ap.put("name", "Workshop");
    assertEquals(1, IdentityReconciliation.differences(original, ap).size());
    ap.put("ssid_state", "hidden");
    assertTrue(IdentityReconciliation.differences(original, ap).isEmpty());
  }

  @Test
  public void reviewPriorityNeedsSeveralMeasurementsAndKeepsSharedCompanySeparate()
      throws Exception {
    JSONObject one =
        row(RfEvidence.BLE, A, 0, "advertisement").put("average", -35).put("window_samples", 1);
    JSONObject many =
        row(RfEvidence.BLE, B, 0, "advertisement")
            .put("average", -55)
            .put("window_samples", 20)
            .put("first", T - 40_000);
    JSONObject meta =
        new JSONObject()
            .put("companies", new JSONArray().put(new JSONObject().put("id", 6)))
            .put("ad_fields", new JSONArray().put(new JSONObject().put("type", 255)));
    one.put("metadata", meta);
    many.put("metadata", meta);
    EnvironmentState s = state();
    s.measurements.add(one);
    s.measurements.add(many);
    DeviceRecognition d = new DeviceRecognition(s, "All");
    assertEquals(2, d.cards.get(DeviceRecognition.Group.REVIEW).size());
    assertEquals(
        B, d.cards.get(DeviceRecognition.Group.REVIEW).get(0).readings.get(0).getString("addr"));
    assertEquals(Integer.valueOf(2), d.publicClues.get(IdentityReconciliation.publicGroup(many)));
    assertTrue(d.cards.get(DeviceRecognition.Group.VERIFIED).isEmpty());
  }

  static List<FinderSignal.Sample> series(int... values) {
    List<FinderSignal.Sample> s = new ArrayList<>();
    for (int i = 0; i < values.length; i++) s.add(new FinderSignal.Sample(T + i * 1000, values[i]));
    return s;
  }

  @Test
  public void burstsDoNotSubstituteForIndependentTimeIntervals() {
    List<FinderSignal.Sample> s = new ArrayList<>();
    for (int i = 0; i < 80; i++) s.add(new FinderSignal.Sample(T + i, -50 + i % 18));
    assertEquals(
        FinderSignal.State.INSUFFICIENT, FinderSignal.at(RfEvidence.BLE, s, T + 100, T - 1).state);
    assertEquals(
        FinderSignal.State.LOST, FinderSignal.at(RfEvidence.BLE, s, T + 31_000, T - 1).state);
  }

  @Test
  public void suppressesIsolatedSpikesAndRespondsToASustainedChange() {
    int[] vals = new int[45];
    Arrays.fill(vals, -78);
    vals[12] = -41;
    List<FinderSignal.Sample> s = series(vals);
    assertEquals(
        FinderSignal.State.STABLE, FinderSignal.at(RfEvidence.BLE, s, T + 15_000, T).state);
    for (int i = 20; i < vals.length; i++) vals[i] = -52;
    s = series(vals);
    assertEquals(
        FinderSignal.State.STRONGER, FinderSignal.at(RfEvidence.BLE, s, T + 28_000, T).state);
    for (int i = 30; i < vals.length; i++) vals[i] = -86;
    s = series(vals);
    FinderSignal.Result r = FinderSignal.at(RfEvidence.BLE, s, T + 42_000, T);
    assertEquals(FinderSignal.State.WEAKER, r.state);
    assertTrue(r.high > r.low);
    assertEquals(-78, r.baseline, .01);
    assertEquals(-52, r.best, .01);
  }

  @Test
  public void reacquisitionAndReplayUseTheMeasurementClock() {
    List<FinderSignal.Sample> s = series(-61, -62, -62, -61);
    s.add(new FinderSignal.Sample(T + 45_000, -51));
    assertEquals(FinderSignal.State.LOST, FinderSignal.at(RfEvidence.BLE, s, T + 40_000, T).state);
    assertEquals(
        FinderSignal.State.INSUFFICIENT, FinderSignal.at(RfEvidence.BLE, s, T + 45_000, T).state);
    FinderSignal.Result replay = FinderSignal.at(RfEvidence.BLE, s, T + 3000, T);
    assertEquals(-61, replay.raw, 0);
    assertEquals(4, replay.samples);
    assertEquals(
        FinderSignal.State.INSUFFICIENT, FinderSignal.at(RfEvidence.WIFI, s, T + 3000, T).state);
  }
}
