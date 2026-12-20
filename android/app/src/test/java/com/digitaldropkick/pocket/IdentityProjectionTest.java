package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import java.util.*;
import org.json.*;
import org.junit.Test;

/** Synthetic registry projections must stay attached to their own receiver, frame and evidence. */
public class IdentityProjectionTest {
    private static final long AT = 1_800_000_000_000L;
    private static final String ADDRESS = "02:00:5E:00:53:21";

    private static JSONObject wifi(String src, String name) throws Exception {
        return RfEvidence.event(src, "sample", ADDRESS, name, AT,
                RfEvidence.NATIVE.equals(src) ? "beacon" : "platform_update", -65, 1)
                .put("ssid_state", "named").put("mhz", 2412);
    }

    private static JSONObject ble(String key, long at, double level) throws Exception {
        return RfEvidence.event(RfEvidence.BLE, key, ADDRESS, "", at, "advertisement", level, 1);
    }

    private static JSONObject metadata() throws Exception {
        return new JSONObject().put("asset_id", "asset-1").put("asset_name", "Test router")
                .put("registry_confidence", "verified").put("relationship", "My device")
                .put("label", "Saved nickname");
    }

    private static JSONObject claim() throws Exception {
        JSONObject old = new JSONObject().put("ssid", "Earlier");
        JSONObject latest = new JSONObject().put("ssid", "Bench");
        JSONObject evidence = new JSONObject()
                .put("exact_record", new JSONObject().put("advertised_profile", old))
                .put("reviews", new JSONArray().put(new JSONObject()
                        .put("exact_record", new JSONObject().put("advertised_profile", latest))));
        return new JSONObject().put("id", "asset-1").put("confidence", "verified")
                .put("name", "Test router").put("evidence", evidence.toString());
    }

    @Test public void countsKeepSimultaneousModelCandidatesAndReviewsSeparate() throws Exception {
        EnvironmentState state = new EnvironmentState(1, AT, new JSONObject());
        for (int i = 0; i < 2; i++) {
            JSONObject candidate = ble("same-model-" + i, AT, -52)
                    .put("addr", "02:00:5E:00:53:2" + i)
                    .put("metadata", new JSONObject().put("raw_hex",
                            "1eff4c000719011020" + "00".repeat(22)));
            if (i == 0) candidate.put("registry_confidence", "review")
                    .put("asset_name","Disputed headset").put("relationship", "My device");
            state.measurements.add(candidate);
        }
        state.measurements.add(state.measurements.get(0));
        DeviceRecognition groups = new DeviceRecognition(state, "All");
        assertEquals(2, groups.latestRows);
        assertEquals(2, groups.identities);
        assertEquals(1, groups.models.size());
        assertEquals(1, groups.formats.size());
        assertEquals(0, groups.types.size());
        assertEquals(2, groups.cards.get(DeviceRecognition.Group.REVIEW).size());
        assertFalse(groups.cards.get(DeviceRecognition.Group.REVIEW).get(0).title.contains("Disputed headset"));
        assertTrue(groups.cards.get(DeviceRecognition.Group.VERIFIED).isEmpty());
        assertTrue(groups.cards.get(DeviceRecognition.Group.FAMILIAR).isEmpty());
    }

    @Test public void evenOptInLabelsRequireAnUncontestedSameRoleAndProfile() throws Exception {
        JSONObject current = wifi(RfEvidence.WIFI, "Bench"), claim = claim();
        assertEquals("Test router", ShareableExport.reviewedName(current, claim, false));
        assertEquals("", ShareableExport.reviewedName(current, claim, true));
        assertEquals("", ShareableExport.reviewedName(wifi(RfEvidence.NATIVE,"Changed"), claim, false));
        assertEquals("", ShareableExport.reviewedName(new JSONObject(current.toString())
                .put("role", "client_heard"), claim, false));
        assertEquals("", ShareableExport.reviewedName(new JSONObject(current.toString())
                .put("registry_confidence","review"), claim, false));
        assertEquals("", ShareableExport.reviewedName(current, claim().put("confidence","probable"), false));
        assertEquals("", ShareableExport.reviewedName(current, claim().put("evidence","{"), false));
    }

    @Test
    public void sharedBssidNeverTransfersConfidenceToAnotherSource() throws Exception {
        SignalHistory history = new SignalHistory();
        JSONObject managed = wifi(RfEvidence.WIFI, "Bench"), nativeRow = wifi(RfEvidence.NATIVE, "Other");
        history.accept(managed, AT);
        history.accept(nativeRow, AT);
        EnvironmentState state = new EnvironmentState(1, AT, new JSONObject());
        JSONObject recognized = new JSONObject(managed.toString());
        SessionReplay.annotate(recognized, metadata(), new JSONObject().put("ssid", "Bench"));
        state.current.put(ObservationWindow.identity(managed), recognized);
        state.measurements.add(recognized);
        state.measurements.add(new JSONObject(nativeRow.toString())
                .put("registry_confidence", "review").put("asset_name", "Test router")
                .put("enrollment_change", new JSONArray().put("SSID changed"))
                .put("label", "Saved nickname").put("relationship", "My device"));
        SignalSite site = new SignalSite("Test", "");
        site.owned.add(ObservationWindow.identity(managed));
        site.familiar.add(ObservationWindow.identity(managed));
        SignalHistory.Frame frame = history.snapshot(AT, state);
        assertEquals(2, frame.lanes.size());
        for (SignalHistory.Lane lane : frame.lanes) {
            SignalDisplay.Entry entry =
                    new SignalDisplay.Entry(new SignalHistory.Reading(lane, AT, 30000), site);
            if (RfEvidence.WIFI.equals(lane.src)) {
                assertEquals("Test router", entry.label());
                assertTrue(entry.personal);
            } else {
                assertEquals("Changed evidence", entry.caption());
                assertFalse(entry.known);
                assertFalse(lane.row.has("label"));
                assertFalse(lane.row.has("asset_name"));
                assertFalse(entry.label().contains("Test router"));
                assertFalse(entry.label().contains("Saved nickname"));
                assertTrue(entry.filter("Unknown only"));
            }
        }
        assertFalse(managed.has("registry_confidence"));
        assertFalse(nativeRow.has("enrollment_change"));
    }

    @Test
    public void refreshRebuildsLabelsEvenWhenAnAddressIsReused() throws Exception {
        SignalHistory history = new SignalHistory();
        history.accept(ble("first", AT, -51).put("name", "First sample"), AT);
        SignalHistory.Frame first = history.snapshot(AT, null);
        SignalDisplay.Entry held = new SignalDisplay.Entry(
                new SignalHistory.Reading(first.lanes.get(0), AT, 30000), null);
        assertTrue(held.label().contains("First sample"));
        history.accept(ble("next", AT + 1, -51).put("name", "Second sample"), AT + 1);
        SignalHistory.Frame second = history.snapshot(AT + 1, null);
        SignalDisplay.Entry updated = new SignalDisplay.Entry(
                new SignalHistory.Reading(second.lanes.get(0), AT + 1, 30000), null);
        assertTrue(updated.label().contains("Second sample"));
        assertTrue(held.label().contains("First sample"));
    }

    @Test
    public void receiverKeyAndTimestampMustAllAgree() throws Exception {
        SignalHistory history = new SignalHistory();
        JSONObject row = ble("held", AT, -51);
        history.accept(row, AT);
        for (JSONObject unrelated : Arrays.asList(
                ble("held", AT, -51).put("receiver_id", "another"),
                ble("new", AT, Double.NaN), ble("held", AT + 1, Double.NaN))) {
            EnvironmentState state = new EnvironmentState(1, AT + 1, new JSONObject());
            unrelated.put("registry_confidence", "verified").put("asset_name", "Other");
            state.current.put(ObservationWindow.identity(row), unrelated);
            state.measurements.add(unrelated);
            JSONObject snapshot = history.snapshot(AT + 1, state).lanes.get(0).row;
            assertFalse(snapshot.has("asset_name"));
            assertFalse(snapshot.has("registry_confidence"));
        }
    }

    @Test
    public void replayUsesPresentRegistryWithoutCertifyingContradictoryHistory() throws Exception {
        JSONObject profile = SignalReading.remembered(claim().getString("evidence"));
        assertEquals("Bench", profile.getString("ssid"));
        assertNull(SignalReading.remembered("plain note"));
        assertNull(SignalReading.remembered("{\"advertised_profile\":oops"));
        JSONObject row = wifi(RfEvidence.NATIVE, "Earlier");
        SessionReplay.annotate(row, metadata(), profile);
        assertEquals("review", row.getString("registry_confidence"));
        assertTrue(row.has("enrollment_change"));
        assertFalse(row.has("asset_name"));
        assertFalse(row.has("label"));
        assertTrue(SessionReplay.registryContext(row).contains("Review"));
        assertTrue(SessionReplay.registryContext(row).contains("SSID changed"));
        JSONObject matched = wifi(RfEvidence.NATIVE, "Bench");
        SessionReplay.annotate(matched, metadata(), profile);
        assertTrue(SessionReplay.registryContext(matched).contains("Registry at replay open"));
        assertEquals("Test router", DeviceRecognition.assetLabel(matched));
        assertFalse(matched.has("evidence"));
        JSONObject disputed = new JSONObject(matched.toString());
        SessionReplay.annotate(disputed, metadata().put("registry_confidence", "disputed"), null);
        assertTrue(SessionReplay.registryContext(disputed).contains("Disputed"));
        assertFalse(disputed.has("asset_name"));
        assertFalse(disputed.has("label"));
    }

    @Test
    public void disputeAndConflictCannotConfirmFamilyOrCarryAStaleLocatorClaim() throws Exception {
        JSONObject raw = claim();
        String original = raw.toString();
        JSONObject first = wifi(RfEvidence.WIFI, "Bench");
        JSONObject peer = wifi(RfEvidence.WIFI, "Bench").put("addr", "02:00:5E:00:53:22");
        JSONObject accepted = LiveDetails.displayClaim(first, raw, false);
        JSONObject disputed = LiveDetails.displayClaim(peer, raw, true);
        JSONObject changed = LiveDetails.displayClaim(wifi(RfEvidence.WIFI, "Other"), raw, false);
        assertEquals("Registry confirmed", WifiFamily.compare(first, peer, accepted, accepted, 0).level);
        assertEquals("disputed", disputed.getString("confidence"));
        assertEquals("review", changed.getString("confidence"));
        JSONObject stale = new JSONObject(first.toString()).put("asset_id", "old-id")
                .put("registry_confidence", "verified").put("asset_name", "Old name")
                .put("label", "Saved nickname").put("relationship", "My device");
        for (JSONObject contested : Arrays.asList(disputed, changed)) {
            JSONObject unrelated = wifi(RfEvidence.WIFI, "Other").put("addr", "C2:00:5E:77:41:42");
            assertNull(WifiFamily.compare(first, unrelated, accepted, contested, 7));
            WifiFamily.Match match = WifiFamily.compare(first, peer, accepted, contested, 7);
            assertEquals("Conflicting evidence", match.level);
            assertFalse(match.clues.toString().contains("Test router"));
            assertEquals("Conflicting evidence", WifiFamily.compare(first, peer, contested, accepted, 7).level);
            JSONObject exact = LiveDetails.locatorRow(stale, contested, metadata());
            assertFalse(exact.has("asset_id"));
            assertFalse(exact.has("asset_name"));
            assertFalse(exact.has("relationship"));
            assertFalse(exact.has("label"));
            assertFalse(exact.has("evidence"));
        }
        assertEquals("old-id", stale.getString("asset_id"));
        assertEquals("asset-1", LiveDetails.locatorRow(stale, accepted, null).getString("asset_id"));
        assertFalse(LiveDetails.locatorRow(stale, null, null).has("asset_id"));
        assertEquals(original, raw.toString());
    }

    @Test
    public void heldHistoryIncludesEarlierFormatsWithoutFakingSignalOrSeeingLaterFrames() throws Exception {
        JSONObject selected = ble("held", AT, -55);
        JSONObject noSignal = ble("earlier", AT - 1, Double.NaN).put("metadata",
                new JSONObject().put("companies", new JSONArray().put(
                        new JSONObject().put("company", "Example").put("id", 65535))));
        JSONObject future = ble("later", AT + 1, -20).put("metadata",
                new JSONObject().put("companies", new JSONArray().put(
                        new JSONObject().put("company", "Future").put("id", 65534))));
        SignalReading reading = SignalReading.held(selected, Arrays.asList(
                future, selected, noSignal, ble("prior", AT - 2, -65),
                ble("other", AT - 2, -70).put("receiver_id", "another"),
                ble("prior-survey", AT - 3, -93).put("session", "earlier"),
                ble("cached", AT - 3, -60).put("class", "cached"),
                ble("past", AT - RfEvidence.WINDOW - 1, -99),
                ble("mqtt", AT - 3, -88).put("via_mqtt", true),
                ble("other", AT - 3, -75).put("addr", "02:00:5E:00:53:22")));
        assertSame(selected, reading.latest);
        assertEquals(3, reading.broadcasts.size());
        assertEquals(2, reading.history.size());
        assertEquals(-60, reading.smooth, 0);
        assertEquals(Collections.singleton("Example (65535)"), reading.companies);
        assertFalse(reading.limited);
    }

    @Test
    public void heldHistoryCapsRowsAndKeepsSelectedAfterEviction() throws Exception {
        JSONObject selected = ble("held", AT, -48);
        List<JSONObject> rows = new ArrayList<>();
        for (int i = 1; i <= SignalReading.LIMIT; i++) rows.add(ble("before-" + i, AT - i, -80));
        SignalReading reading = SignalReading.held(selected, rows);
        assertTrue(reading.limited);
        assertEquals(SignalReading.LIMIT, reading.history.size());
        assertSame(selected, reading.history.get(0));
        assertEquals(AT - SignalReading.LIMIT + 1,
                reading.history.get(SignalReading.LIMIT - 1).getLong("at"));
        SignalReading evicted = SignalReading.held(selected, Collections.emptyList());
        assertSame(selected, evicted.latest);
        assertEquals(1, evicted.history.size());
    }

    @Test public void shareableSnapshotRejectsChangedEvidenceAndRevokedLabels() throws Exception {
        java.util.Map<String,JSONObject> live = new java.util.HashMap<>();
        live.put("fixture",claim());
        java.util.Map<String,JSONObject> copy = new java.util.HashMap<>();
        copy.put("fixture",new JSONObject(live.get("fixture").toString()));
        assertTrue(ShareableExport.unchanged(live,copy));
        copy.get("fixture").put("name","Changed after opening");
        assertFalse(ShareableExport.unchanged(live,copy));
        copy.clear();
        assertFalse(ShareableExport.unchanged(live,copy));
        assertFalse(ShareableExport.unchanged(copy,live));
    }
}
