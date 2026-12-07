package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import java.util.*;
import org.json.*;
import org.junit.Test;

public class CumulativeSiteTest {
  @Test
  public void groupingHomeContributesOriginalSurveysAndProtectsCar() throws Exception {
    LocationBook.State s = new LocationBook.State();
    for (String place : Arrays.asList("home", "car", "acceptance", "room"))
      s.labels.put(place, place);
    s.inherited.put("survey/car", Collections.singleton("car"));
    s.inherited.put("survey/acceptance", Collections.singleton("acceptance"));
    s.inherited.put("survey/both", new HashSet<>(Arrays.asList("home", "acceptance")));
    s.inherited.put("survey/disputed", new HashSet<>(Arrays.asList("car", "acceptance")));
    s.inherited.put("survey/disputed-override", Collections.singleton("car"));
    s.assign.put("survey/disputed-override", "acceptance");
    s.assign.put("snapshot/one", "room");
    s.expected.put("acceptance", Collections.singleton("ble|fixture"));
    HistoricalSurveys catalog = new HistoricalSurveys();
    for (String sid : Arrays.asList("acceptance", "car", "both", "disputed", "unassigned"))
      survey(catalog, sid, BLE, 1000, ID, -52);
    JSONArray edits = LocationBook.consolidateHome(s, Arrays.asList("acceptance", "room", "room"));
    assertEquals(2, edits.length());
    for (int i = 0; i < edits.length(); i++) LocationBook.checkGroup(s, edits.getJSONObject(i));
    JSONObject revision = new JSONObject().put("changes", edits);
    LocationBook.apply(s, revision);
    s.revisions.add(revision);
    assertEquals(new TreeSet<>(Arrays.asList("home", "car")), s.labels.keySet());
    assertEquals(
        2, new CumulativeSite(catalog, s, "home", CumulativeSite.members(catalog, s, "home")).rows);
    assertEquals(1, CumulativeSite.members(catalog, s, "car").size());
    assertEquals("(conflicting legacy assignments)", s.location("survey/disputed-override"));
    assertEquals("(conflicting legacy assignments)", s.location("survey/disputed"));
    assertEquals("", s.location("survey/unassigned"));
    assertEquals("home", s.location("snapshot/one"));
    assertEquals("room", s.originalLocation("snapshot/one"));
    assertTrue(CumulativeSite.expected(s, "home").isEmpty());
    assertEquals(0, LocationBook.consolidateHome(s, Collections.singleton("room")).length());
    assertThrows(
        JSONException.class, () -> LocationBook.consolidateHome(s, Collections.singleton("car")));
    JSONArray undo = LocationBook.inverse(s);
    LocationBook.apply(s, new JSONObject().put("changes", undo));
    assertEquals("acceptance", s.location("survey/acceptance"));
    assertEquals("room", s.location("snapshot/one"));
    assertEquals(4, s.labels.size());
    assertTrue(s.groups.isEmpty());
  }

  private static final String BLE = RfEvidence.BLE,
      WIFI = RfEvidence.WIFI,
      ROOT = RfEvidence.NATIVE;
  private static final String ID = "ble|02:00:5E:00:00:01", AP = "wifi|02:00:5E:00:00:02";

  private HistoricalSurveys.Survey survey(
      HistoricalSurveys b, String sid, String src, long start, String id, int... values) {
    HistoricalSurveys.Survey s = new HistoricalSurveys.Survey("survey/" + sid);
    b.surveys.put(s.id, s);
    s.methods.add(src);
    s.completeMethods.add(src);
    s.first = s.declaredStart = start;
    s.last = s.declaredEnd = start + 30000;
    HistoricalSurveys.Stat x = new HistoricalSurveys.Stat(id);
    x.methods.add(src);
    if (id.equals(AP)) {
      s.coverage.add(2412);
      x.frequencies.add(2412);
    }
    for (int n : values) {
      x.add(start, (double) n, "2026-01-01", 1);
      x.samples++;
    }
    s.identities.put(id, x);
    s.idsBySource.put(src, Collections.singleton(id));
    s.countsBySource.put(src, Collections.singletonMap(id, x.rows));
    s.rowsBySource.put(src, x.rows);
    s.rows = s.samples = x.rows;
    return s;
  }

  @Test
  public void visitsSurveyBalanceAndTypedIdentity() {
    HistoricalSurveys b = new HistoricalSurveys();
    LocationBook.State state = new LocationBook.State();
    survey(b, "a", BLE, 1000, ID, -53, -52);
    survey(b, "b", ROOT, 1200, AP, -70);
    survey(b, "c", BLE, 90000, ID, -59);
    CumulativeSite s = new CumulativeSite(b, state, "home", b.surveys.values());
    assertEquals(2, s.visits);
    assertEquals(4, s.rows);
    assertEquals(1, s.sources.get(ROOT).longValue());
    assertEquals(-55.75, s.identities.get(ID).median(), 0);
    assertEquals(3.25, s.identities.get(ID).deviation(), 0);
    assertArrayEquals(new int[] {2, 2}, s.identities.get(ID).presence.get(BLE));
    assertTrue(s.verifiedAssets.isEmpty());
  }

  @Test
  public void partialAndWrongChannelsCannotEstablishAbsence() {
    HistoricalSurveys b = new HistoricalSurveys();
    LocationBook.State state = new LocationBook.State();
    state.expected.put("home", Collections.singleton(AP));
    HistoricalSurveys.Survey original = survey(b, "old", ROOT, 1000, AP, -60);
    HistoricalSurveys.Survey other = survey(b, "other", ROOT, 90000, "wifi|02:00:5E:00:00:03", -80);
    other.coverage.add(5200);
    assertTrue(
        new CumulativeSite(b, state, "home", Collections.singleton(other))
            .insufficient.contains(AP));
    other.coverage.addAll(original.coverage);
    assertTrue(
        new CumulativeSite(b, state, "home", Collections.singleton(other)).missing.contains(AP));
    other.completeMethods.clear();
    assertTrue(
        new CumulativeSite(b, state, "home", Collections.singleton(other))
            .insufficient.contains(AP));
  }

  @Test
  public void onePortableIdentityDoesNotProveSiteAndFootprintCrossingIsUncertain() {
    HistoricalSurveys b = new HistoricalSurveys();
    LocationBook.State state = new LocationBook.State();
    HistoricalSurveys.Survey s = survey(b, "test", BLE, 10, ID, -50);
    assertEquals("Insufficient evidence", CumulativeSite.suggest(s, b, state, "home").level);
    state.anchors.put("home", Collections.singleton(ID));
    assertEquals("Uncertain", CumulativeSite.suggest(s, b, state, "home").level);
    s.gpsEdges.add("home");
    s.gpsPlaces.add("home");
    assertEquals("Uncertain", CumulativeSite.suggest(s, b, state, "home").level);
    assertTrue(state.assign.isEmpty());
  }

  @Test
  public void ownershipFamiliarityExpectednessAndRandomizedAddressesAreIndependent() {
    HistoricalSurveys b = new HistoricalSurveys();
    LocationBook.State state = new LocationBook.State();
    String other = "ble|42:00:5E:00:00:04";
    survey(b, "a", BLE, 20, ID, -60);
    survey(b, "b", BLE, 32000, other, -60);
    b.equipment.put(ID, "Owned bench sensor");
    b.asset.put(ID, "asset-a");
    state.expected.put("home", Collections.singleton(ID));
    b.familiar.put(other, "Familiar");
    CumulativeSite before = new CumulativeSite(b, state, "home", b.surveys.values());
    assertEquals(2, before.identities.size());
    assertEquals(1, before.verifiedAssets.size());
    assertTrue(before.ownedAssets.isEmpty());
    b.familiar.put(ID, "My device");
    state.classification.put("home\n" + other, "Excluded");
    CumulativeSite after = new CumulativeSite(b, state, "home", b.surveys.values());
    assertEquals(1, after.ownedAssets.size());
    assertEquals(1, after.rows);
    assertEquals(1, after.excludedRows);
    assertEquals(2, b.surveys.size());
    assertTrue(CumulativeSite.expected(state, "home").contains(ID));
  }

  @Test
  public void localHistoryTimeRequiresUsableCaptureEvidence() {
    assertTrue(LegacySiteSurveys.time("20260101-001200") > 0);
    assertEquals(0, LegacySiteSurveys.time("unknown"));
  }
}
