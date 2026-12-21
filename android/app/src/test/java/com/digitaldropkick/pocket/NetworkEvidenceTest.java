package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

public class NetworkEvidenceTest {
    private static final String MAC = "02:00:00:AB:00:01", OTHER = "02:00:00:AB:00:02";

    @Test public void verifyTheBytesOnEveryOpen() throws Exception {
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("ap-evidence");
        byte[] sample = "{\"ok\":true}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String digest = SurveyExports.hex(
                java.security.MessageDigest.getInstance("SHA-256").digest(sample));
        java.nio.file.Path file = dir.resolve(digest + ".json");
        java.nio.file.Path other = dir.resolve("other.json");
        try {
            java.nio.file.Files.write(file, sample);
            assertTrue(NetworkReports.verified(file).getBoolean("ok"));
            java.nio.file.Files.write(file, "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            assertThrows(JSONException.class, () -> NetworkReports.verified(file));
            java.nio.file.Files.move(file, other);
            java.nio.file.Files.write(other, sample);
            java.nio.file.Files.createSymbolicLink(file, other);
            assertThrows(JSONException.class, () -> NetworkReports.verified(file));
        } finally {
            java.nio.file.Files.deleteIfExists(file);
            java.nio.file.Files.deleteIfExists(other);
            java.nio.file.Files.deleteIfExists(dir);
        }
    }

    static JSONObject portable() throws Exception {
        JSONObject nic =
                new JSONObject()
                        .put("address", MAC)
                        .put("label", "Bench Ethernet")
                        .put("medium", "ethernet")
                        .put("recorded_ip", "192.0.2.10")
                        .put("confidence", "verified")
                        .put("allowed", true)
                        .put("evidence", "Synthetic equipment record");
        JSONObject asset =
                new JSONObject()
                        .put("name", "Bench host")
                        .put("id", "host")
                        .put("network_clients", new JSONArray().put(nic));
        return new JSONObject()
                .put("schema", AssetRegistry.DEVICE_LIST_NETWORK)
                .put("source", "bench")
                .put("confirmed_at_ms", 1L)
                .put("devices", new JSONArray().put(asset));
    }

    static JSONObject list(String at, boolean all, String lines) throws Exception {
        return NetworkReports.manual("Bench", "Test AP", "Fixture", at, all, lines);
    }

    @Test
    public void roleScopesIpAndApproval() throws Exception {
        JSONObject portable = portable(), v = AssetRegistry.importDocument(portable);
        JSONObject asset = v.getJSONArray("assets").getJSONObject(0),
                client = asset.getJSONArray("identities").getJSONObject(0);
        assertEquals(AssetRegistry.NETWORK_SCHEMA, v.getString("schema"));
        assertEquals(AssetRegistry.CLIENT, client.getString("protocol"));
        assertNotEquals(AssetRegistry.protocol(RfEvidence.WIFI), client.getString("protocol"));
        assertEquals("192.0.2.10", client.getJSONObject("evidence").getString("recorded_ip"));
        assertTrue(RegistryActivity.memberTitle(client).contains("Bench Ethernet"));
        assertTrue(RegistryActivity.memberTitle(client).contains("Owner-approved client"));
        assertTrue(NetworkReports.numericIp("2001:db8::1"));
        assertFalse(NetworkReports.numericIp("host.invalid"));
        assertFalse(NetworkReports.numericIp("192.0.2.256"));
        client.getJSONObject("evidence").put("allowed", false);
        assertEquals("Recorded client", NetworkReports.approval(client));
        assertThrows(
                JSONException.class,
                () -> AssetRegistry.validate(v.put("schema", AssetRegistry.SCHEMA)));
        assertThrows(
                JSONException.class,
                () ->
                        AssetRegistry.importDocument(
                                portable.put("schema", AssetRegistry.DEVICE_LIST)));
    }

    @Test
    public void wireAssociationAndHistoryAreDistinct() throws Exception {
        JSONObject v = AssetRegistry.importDocument(portable());
        JSONObject previous = list("2025-01-01T08:00:00Z", true, MAC + ",wired");
        JSONObject now =
                list(
                        "2025-01-01T09:00:00Z",
                        true,
                        MAC + ",associated,5 GHz,192.0.2.20\n" + OTHER + ",associated");
        ReportModel m = NetworkReports.snapshot(now, v, previous);
        assertTrue(m.note.contains("2 current clients · 1 without an approved exact match"));
        assertTrue(m.note.contains("1 newly connected"));
        assertEquals("Bench host", m.rows.get(0).title);
        assertTrue(m.rows.get(0).summary.contains("Ethernet interface reported as wireless"));
        assertEquals(ReportModel.CHANGE, m.rows.get(1).category);
        previous.put("complete", false);
        assertTrue(
                NetworkReports.snapshot(now, v, previous)
                        .note
                        .contains("No earlier complete list"));
        previous.put("complete", true).put("ap", "Different AP");
        assertTrue(
                NetworkReports.snapshot(now, v, previous)
                        .note
                        .contains("No earlier complete list"));
        now = list("2025-01-01T09:00:00Z", false, OTHER + ",offline\n" + MAC + ",unknown");
        m = NetworkReports.snapshot(now, v, null);
        assertTrue(m.note.contains("0 current clients"));
        assertTrue(m.note.contains("Partial AP list"));
        assertFalse(m.rows.get(0).category.equals(ReportModel.CHANGE));
    }

    @Test
    public void duplicateAndUntimedInputRejected() throws Exception {
        assertThrows(
                JSONException.class,
                () -> NetworkReports.snapshotRows(list("2025-01-01", true, MAC + ",associated")));
        assertThrows(
                JSONException.class,
                () ->
                        NetworkReports.snapshotRows(
                                list(
                                        "2025-01-01T00:00:00Z",
                                        true,
                                        MAC + ",wired\n" + MAC + ",offline")));
        assertThrows(
                JSONException.class,
                () ->
                        NetworkReports.snapshotRows(
                                list("2025-01-01T00:00:00Z", true, MAC + ",lease")));
        JSONObject registry = AssetRegistry.importDocument(portable());
        JSONObject otherRole =
                new JSONObject(
                        registry.getJSONArray("assets")
                                .getJSONObject(0)
                                .getJSONArray("identities")
                                .getJSONObject(0)
                                .toString());
        otherRole.put("protocol", "wifi");
        registry.getJSONArray("assets").getJSONObject(0).getJSONArray("identities").put(otherRole);
        AssetRegistry.validate(registry);
    }

    @Test
    public void savedSignalReviewSeparatesAveragesPeaksAndGaps() throws Exception {
        JSONObject coverage =
                new JSONObject().put("2412", "observed").put("5180", "no_verified_beacons");
        JSONObject survey =
                new JSONObject()
                        .put("survey_id", 1)
                        .put("captured_device_local", "2025-01-01T12:00:00")
                        .put("verified", 1)
                        .put("requested", 2)
                        .put("valid_beacons", 3)
                        .put("coverage", coverage)
                        .put("missing_references", new JSONObject());
        JSONObject row =
                new JSONObject()
                        .put("survey_id", 1)
                        .put("bssid", MAC)
                        .put("ssid", "Fixture")
                        .put("mean_dbm", -65)
                        .put("peak_dbm", -50)
                        .put("frequency_mhz", 2412)
                        .put("samples", 2)
                        .put("reasons", new JSONArray().put("comparable_mean"))
                        .put(
                                "home",
                                new JSONObject()
                                        .put(
                                                "Bench AP",
                                                new JSONObject()
                                                        .put("mean_dbm", -67)
                                                        .put("peak_dbm", -45)));
        JSONObject spike =
                new JSONObject(row.toString())
                        .put("bssid", OTHER)
                        .put("samples", 1)
                        .put("mean_dbm", -72)
                        .put("peak_dbm", -40)
                        .put("reasons", new JSONArray().put("comparable_peak"));
        JSONObject second = new JSONObject(survey.toString()).put("survey_id", 2);
        JSONObject input =
                new JSONObject()
                        .put("schema", NetworkReports.WIFI)
                        .put("site", "Bench")
                        .put(
                                "wifi",
                                new JSONObject()
                                        .put("surveys", new JSONArray().put(survey).put(second))
                                        .put(
                                                "flags",
                                                new JSONArray()
                                                        .put(row)
                                                        .put(spike)
                                                        .put(
                                                                new JSONObject(row.toString())
                                                                        .put("survey_id", 2))));
        ReportModel m = NetworkReports.wifi(input);
        assertTrue(m.note.contains("1 additional peak-only · 1 repeated"));
        assertEquals(ReportModel.LIMIT, m.rows.get(0).category);
        assertTrue(m.rows.get(0).detail.contains("5180 MHz"));
        coverage.put("5180", "observed");
        assertThrows(JSONException.class, () -> NetworkReports.wifi(input));
        coverage.put("5180", "no_verified_beacons");
        row.put("peak_dbm", -70);
        assertThrows(JSONException.class, () -> NetworkReports.wifi(input));
    }
}
