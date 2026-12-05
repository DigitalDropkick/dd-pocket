package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.json.*;
import org.junit.Test;

import java.util.UUID;

public class AssetEnrollmentTest {
    private static final String MAC = "02:00:00:00:00:10",
            CONTROL = "02:00:00:00:00:20",
            OTHER = "02:00:00:00:00:11";
    private static final long START = 1800000000000L;

    private static JSONObject sample(String id, long at) throws Exception {
        return RfEvidence.event(RfEvidence.BLE, id + at, id, "", at, "advertisement", -71, 1)
                .put(
                        "metadata",
                        new JSONObject()
                                .put(
                                        "companies",
                                        new JSONArray()
                                                .put(
                                                        new JSONObject()
                                                                .put("id", 76)
                                                                .put("company", "Apple, Inc."))));
    }

    private EnrollmentComparison record(boolean control, boolean rotate) throws Exception {
        EnrollmentComparison c = new EnrollmentComparison();
        for (int i = 0; i < 3; i++) {
            long t = START + i * 40000L;
            c.start(t);
            if (control) c.sample(sample(CONTROL, t + 100));
            if (i != 1) {
                c.sample(sample(i == 2 && rotate ? OTHER : MAC, t + 200));
                c.sample(sample(i == 2 && rotate ? OTHER : MAC, t + 5200));
            }
            c.sample(sample(MAC, t - 1));
            c.finish(t + 30000);
        }
        return c;
    }

    @Test
    public void exactPatternAndWitnesses() throws Exception {
        EnrollmentComparison c = record(true, false);
        String key = "ble|" + MAC;
        assertTrue(c.candidate(key));
        JSONObject compared = c.evidence(key);
        assertEquals(1, compared.getInt("same_protocol_controls"));
        assertFalse(compared.getBoolean("coverage_limited"));
        assertEquals(
                "Apple, Inc.",
                compared.getJSONArray("windows")
                        .getJSONObject(0)
                        .getJSONObject("identity")
                        .getJSONObject("companies")
                        .getString("76"));
        JSONObject proof =
                new JSONObject()
                        .put("confirmed_at", START)
                        .put("note", "")
                        .put("comparison", compared);
        JSONObject bundle =
                AssetRegistry.entry(
                        UUID.randomUUID().toString(),
                        "Bench asset",
                        "ble",
                        MAC,
                        "probable",
                        "",
                        proof);
        AssetRegistry.validate(bundle);
        bundle.getJSONArray("assets")
                .getJSONObject(0)
                .getJSONArray("identities")
                .getJSONObject(0)
                .put("confidence", "verified");
        assertThrows(JSONException.class, () -> AssetRegistry.validate(bundle));
    }

    @Test
    public void rotationNeverJoinsAndSilenceLimitsCoverage() throws Exception {
        EnrollmentComparison c = record(true, true);
        assertFalse(c.candidate("ble|" + MAC));
        assertFalse(c.candidate("ble|" + OTHER));
        assertTrue(record(false, false).evidence("ble|" + MAC).getBoolean("coverage_limited"));
        assertTrue(AssetRegistry.scope("wifi", MAC).contains("Locally administered"));
        assertTrue(AssetRegistry.scope("ble", MAC).contains("unverified"));
    }

    @Test
    public void interruptedPhaseRequiresRepeat() throws Exception {
        EnrollmentComparison c = new EnrollmentComparison();
        c.start(START);
        c.sample(sample(MAC, START + 1));
        c.interrupt();
        assertEquals(0, c.next);
        assertTrue(c.keys().isEmpty());
        assertThrows(IllegalStateException.class, () -> c.finish(START + 30000));
    }

    @Test
    public void oneAssetCanHaveMultipleExactIdentitiesButNoDuplicateClaims() throws Exception {
        JSONObject evidence =
                new JSONObject().put("note", "Synthetic chassis label").put("confirmed_at", START);
        String id = UUID.randomUUID().toString();
        JSONObject bundle =
                AssetRegistry.entry(
                        id, "Bench asset", "wifi", MAC, "verified", "bench.invalid", evidence);
        JSONArray members =
                bundle.getJSONArray("assets").getJSONObject(0).getJSONArray("identities");
        members.put(
                AssetRegistry.entry(id, "Bench asset", "ble", OTHER, "probable", "", evidence)
                        .getJSONArray("assets")
                        .getJSONObject(0)
                        .getJSONArray("identities")
                        .getJSONObject(0));
        AssetRegistry.validate(bundle);
        members.put(members.getJSONObject(0));
        assertThrows(JSONException.class, () -> AssetRegistry.validate(bundle));
    }

    @Test
    public void solitaryOnSamplesRemainLimitedEvenWithWitness() throws Exception {
        EnrollmentComparison c = new EnrollmentComparison();
        for (int i = 0; i < 3; i++) {
            long t = START + i * 40000L;
            c.start(t);
            c.sample(sample(CONTROL, t + 100));
            if (i != 1) c.sample(sample(MAC, t + 500));
            c.finish(t + 30000);
        }
        JSONObject evidence = c.evidence("ble|" + MAC);
        assertTrue(evidence.getBoolean("sparse_on_observations"));
        assertTrue(evidence.getBoolean("coverage_limited"));
    }

    @Test
    public void externalDeviceListUsesStableSourceIdsAndExactAddresses() throws Exception {
        JSONObject d =
                new JSONObject()
                        .put("name", "Synthetic bench")
                        .put("id", "bench-a")
                        .put(
                                "bluetooth",
                                new JSONArray()
                                        .put(
                                                new JSONObject()
                                                        .put("address", MAC)
                                                        .put("confidence", "verified")
                                                        .put("evidence", "Owned label"))
                                        .put(
                                                new JSONObject()
                                                        .put("address", OTHER)
                                                        .put("evidence", "Separate owned record")));
        JSONObject file =
                new JSONObject()
                        .put("schema", AssetRegistry.DEVICE_LIST)
                        .put("source", "fixture-inventory")
                        .put("confirmed_at_ms", START)
                        .put("devices", new JSONArray().put(d));
        JSONObject asset =
                AssetRegistry.importDocument(file).getJSONArray("assets").getJSONObject(0);
        assertEquals(2, asset.getJSONArray("identities").length());
        assertEquals(
                "probable",
                asset.getJSONArray("identities").getJSONObject(1).getString("confidence"));
        d.put("name", "Renamed bench");
        assertEquals(
                asset.getString("id"),
                AssetRegistry.importDocument(file)
                        .getJSONArray("assets")
                        .getJSONObject(0)
                        .getString("id"));
        d.getJSONArray("bluetooth").getJSONObject(0).put("evidence", JSONObject.NULL);
        assertThrows(JSONException.class, () -> AssetRegistry.importDocument(file));
        d.getJSONArray("bluetooth").getJSONObject(0).remove("evidence");
        assertThrows(JSONException.class, () -> AssetRegistry.importDocument(file));
    }
}
