package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import java.util.*;
import org.json.*;
import org.junit.Test;

public class SignalHistoryTest {
  static final long START = 1_800_000_000_000L;
  static final String ID = "02:00:5E:00:00:11";

  JSONObject row(long t, int v) throws Exception {
    return RfEvidence.event(RfEvidence.BLE, "k" + t, ID, "Bench", t, "advertisement", v, 1);
  }

  SignalHistory.Frame series(int... strength) throws Exception {
    SignalHistory history = new SignalHistory();
    long now = START + 3000L * (strength.length - 1);
    for (int i = 0; i < strength.length; i++)
      history.accept(row(START + i * 3000L, strength[i]), now);
    return history.snapshot(now, null);
  }

  SignalDisplay display(SignalHistory.Frame f) {
    return new SignalDisplay(
        f, null, 900000, "All radios", "All identities", "All", -200, 900000, "All");
  }

  @Test
  public void repeatedSpikesDoNotEstablishMovement() throws Exception {
    SignalDisplay.Entry a = display(series(-65, -65, -64, -47, -65, -64, -65, -66)).lanes.get(0);
    assertFalse(a.reading.changing);
    assertEquals("Fluctuating", a.reading.pattern);
    assertFalse(a.personal);
  }

  @Test
  public void risingFallingAndPassPatternsUseDatedIndependentBins() throws Exception {
    assertEquals(
        "Strengthening",
        display(series(-84, -83, -82, -76, -72, -66, -62, -59)).lanes.get(0).reading.pattern);
    assertEquals(
        "Weakening",
        display(series(-59, -62, -66, -72, -76, -82, -83, -84)).lanes.get(0).reading.pattern);
    SignalDisplay.Entry e =
        display(series(-81, -82, -80, -68, -59, -58, -60, -68, -80, -81, -82)).lanes.get(0);
    assertTrue(e.reading.pass);
    assertEquals(SignalDisplay.Group.TRANSIENT, e.group);
    assertFalse(e.personal);
  }

  @Test
  public void shortViewPreservesEpisodeContinuityAndLateArrival() throws Exception {
    SignalHistory s = new SignalHistory();
    for (int i = 0; i < 61; i++) s.accept(row(START + i * 3000, -68), START + i * 3000);
    long end = START + 180000;
    SignalHistory.Reading r =
        new SignalHistory.Reading(s.snapshot(end, null).lanes.get(0), end, 30000);
    assertTrue(r.persistent);
    assertFalse(r.arrived);
    assertEquals(10, r.count);
    s.accept(row(end + 60000, -55), end + 60000);
    assertTrue(display(s.snapshot(end + 60000, null)).lanes.get(0).reading.arrived);
  }

  @Test
  public void emptyCoverageAndPriorSightingsNeverConferOwnership() throws Exception {
    SignalHistory.Frame f = series(-60, -60, -60);
    SignalSite site = new SignalSite("home", "");
    SignalHistory.Lane l = f.lanes.get(0);
    SignalHistory.Reading r = new SignalHistory.Reading(l, f.at, 30000);
    assertFalse(new SignalDisplay.Entry(r, site).delta);
    site.methods.add(l.src);
    assertTrue(new SignalDisplay.Entry(r, site).delta);
    site.seen.put(l.src, Collections.singleton(l.id));
    assertFalse(new SignalDisplay.Entry(r, site).delta);
    l.row.put("registry_confidence", "verified").put("asset_id", "a");
    assertFalse(new SignalDisplay.Entry(r, site).personal);
    l.row.put("relationship", "My device");
    assertTrue(new SignalDisplay.Entry(r, site).personal);
    l.row.put("registry_confidence", "disputed");
    assertFalse(new SignalDisplay.Entry(r, site).personal);
  }

  @Test
  public void unavailableOrFutureDataAndOtherReceiversDoNotMix() throws Exception {
    SignalHistory s = new SignalHistory();
    s.accept(row(START, -50).put("class", "cached"), START);
    s.accept(row(START, -50).put("via_mqtt", true), START);
    s.accept(row(START + 500, -50), START);
    assertTrue(s.snapshot(START, null).lanes.isEmpty());
    for (String r : new String[] {"A", "B"}) s.accept(row(START, -52).put("receiver_id", r), START);
    SignalHistory.Frame f = s.snapshot(START, null);
    assertEquals(2, f.lanes.size());
    assertEquals(1, display(f).current.size());
    assertEquals(1, display(s.snapshot(START + 35000, null)).earlier.size());
    assertEquals(0, s.snapshot(START + 901000, null).lanes.size());
  }

  @Test
  public void denseInputPreservesLongSparseHistoryAndRange() throws Exception {
    SignalHistory h = new SignalHistory();
    long start = START;
    long end = START + 899000;
    for (int i = 0; i < 60000; i++) {
      long t = start + i * 14;
      h.accept(row(t, i % 2 == 0 ? -80 : -60), t);
    }
    JSONObject nativeRow =
        row(start + 100, -82).put("src", RfEvidence.NATIVE).put("class", "beacon");
    h.accept(nativeRow, end);
    SignalHistory.Frame f = h.snapshot(end, null);
    assertEquals(2, f.lanes.size());
    assertEquals(0, f.evicted);
    SignalHistory.Lane ble =
        f.lanes.stream().filter(l -> l.src.equals(RfEvidence.BLE)).findFirst().get();
    SignalHistory.Reading r = new SignalHistory.Reading(ble, end, 900000);
    assertEquals(60000, r.count);
    assertEquals(20, r.spread, 0.1);
    assertTrue(ble.points.length <= 301);
    assertFalse(r.fresh);
  }

  @Test
  public void thirtyMinutesOfMixedReceiversKeepExactlyTheRollingHistory() throws Exception {
    SignalHistory history = new SignalHistory();
    long end = START + 30 * 60_000L;
    for (long at = START; at <= end; at += 100L) {
      history.accept(row(at, -70), at);
      if ((at - START) % 30_000L == 0) {
        history.accept(
            row(at, -61)
                .put("src", RfEvidence.WIFI)
                .put("class", "platform_update")
                .put("receiver_id", "Test station"),
            at);
      }
      if ((at - START) % 120_000L == 0) {
        history.accept(
            row(at, -99)
                .put("src", RfEvidence.LORA)
                .put("addr", "!00000001")
                .put("class", "fresh")
                .put("receiver_node", "!00000002"),
            at);
      }
      if ((at - START) % 30_000L == 0) {
        SignalHistory.Frame current = history.snapshot(at, null);
        assertEquals(0, current.evicted);
        assertEquals(3, current.lanes.size());
        for (SignalHistory.Lane lane : current.lanes) assertTrue(lane.points.length <= 301);
      }
    }
    SignalDisplay state = display(history.snapshot(end, null));
    Map<String, Long> counts = new HashMap<>();
    for (SignalDisplay.Entry entry : state.lanes)
      counts.put(entry.reading.lane.src, entry.reading.count);
    // The oldest partially eligible three-second BLE bin is excluded. Sparse lanes retain exact
    // dates.
    assertEquals(Long.valueOf(8971), counts.get(RfEvidence.BLE));
    assertEquals(Long.valueOf(30), counts.get(RfEvidence.WIFI));
    assertEquals(Long.valueOf(8), counts.get(RfEvidence.LORA));
  }

  @Test
  public void boundaryBinsNeverOvercountAndAggregatesStaySeparate() throws Exception {
    SignalHistory h = new SignalHistory();
    long now = START + 900000 + 1500;
    h.accept(row(START + 200, -66), START + 200);
    h.accept(row(START + 2500, -64), START + 2500);
    h.accept(row(START + 3200, -65), START + 3200);
    h.accept(row(now, -64), now);
    h.accept(row(now, -65).put("class", "historical_import"), now, true);
    SignalHistory.Frame f = h.snapshot(now, null);
    assertEquals(2, f.lanes.size());
    long n = 0;
    for (SignalHistory.Lane l : f.lanes) n += new SignalHistory.Reading(l, now, 900000).count;
    assertEquals(3, n);
    SurveyTimeline.Summary summary = new SurveyTimeline.Summary(START, START + 71000);
    summary.add("a", 5, 20, 4);
    summary.add("b", 5, 5, 2);
    summary.add("a", 20, 20, 5);
    assertEquals(45, summary.total);
    assertEquals(11, summary.measured);
    assertEquals(5, summary.column(summary.peakTime()));
  }

  @Test
  public void mapRequiresDatedReceiverFixAndHonorsWithdrawals() throws Exception {
    JSONObject a =
        new JSONObject()
            .put("lat", 1d)
            .put("lon", 1d)
            .put("accuracy_m", 8d)
            .put("provider", "gps")
            .put("time", START / 1000d)
            .put("mock", false);
    assertTrue(EquipmentPositions.validPoint(a, START));
    assertFalse(EquipmentPositions.validPoint(a, START + 1));
    JSONObject b = new JSONObject(a.toString()).put("lon", 1.000001);
    assertTrue(EquipmentPositions.shift(a, b).contains("overlap"));
    assertFalse(EquipmentPositions.validPoint(b.put("mock", true), START));
    JSONObject stop = new JSONObject().put("kind", "rest").put("id", "a"),
        withdrawal = new JSONObject().put("kind", "withdraw").put("target", "a");
    assertTrue(EquipmentPositions.activeEntries(Arrays.asList(stop, withdrawal)).isEmpty());
    assertFalse(RfPlot.routeSegment(new JSONObject(a.toString()).put("operator_spot", true), b));
  }
}
