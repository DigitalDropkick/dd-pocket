package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.json.*;
import org.junit.Test;

import java.util.*;

public class CollectionEvidenceTest {
    private static final String ID = "0123456789abcdef0123456789abcdef",
            SURVEY = "20260101-120000-FIXTURE";

    private JSONObject frame() throws Exception {
        return new JSONObject()
                .put("session", ID)
                .put("seq", 1)
                .put("survey", SURVEY)
                .put("bssid", "02:00:5E:00:53:01")
                .put("ssid", "Bench")
                .put("at", 1800000000000L)
                .put("rssi", -62)
                .put("noise_dbm", -95)
                .put("mhz", 2412)
                .put("log_offset", 70);
    }

    @Test
    public void nativeUsesOriginalClockAndRetainsEvidenceOffset() throws Exception {
        JSONObject f = frame(), e = BeaconJournal.event(f, ID, SURVEY, 1);
        assertEquals(f.getLong("at"), e.getLong("at"));
        assertEquals(-95, e.getInt("noise_dbm"));
        assertTrue(RfEvidence.localRf(e));
        assertEquals(SURVEY + "/2412.log@70", e.getString("raw_ref"));
        assertThrows(Exception.class, () -> BeaconJournal.event(f, ID, SURVEY, 2));
        assertThrows(Exception.class, () -> BeaconJournal.event(f.put("rssi", 127), ID, SURVEY, 1));
    }

    @Test
    public void fullBeaconEvidenceSurvivesJournalAndSavedHistory() throws Exception {
        JSONObject ad = new JSONObject().put("ssid_state","hidden")
                .put("wps_product",new JSONObject().put("manufacturer","Bench Works").put("model_name","Beacon One"))
                .put("security","RSN element").put("information_elements_complete",true);
        JSONObject f=frame().put("advertisement",ad).put("pcap_offset",70).put("ssid","");
        f.remove("rssi");
        JSONObject e=BeaconJournal.event(f,ID,SURVEY,1);
        assertFalse(e.has("rssi"));
        assertEquals(SURVEY+"/2412.beacons.pcap@70",e.getString("raw_ref"));
        assertEquals("Hidden SSID",WifiFamily.ssid(e));
        assertTrue(WifiRoles.discoveryDetails(e).contains("WPS Model · Beacon One"));
        assertTrue(WifiRoles.discoveryDetails(BeaconJournal.event(frame(),ID,SURVEY,1)).contains("Summary only"));
        JSONObject history=new JSONObject().put("schema","dd-pocket-bssid-history-v1").put("bssid",e.get("addr"))
                .put("evidence",new JSONArray().put(new JSONObject().put("source",SURVEY+"/2412.beacons.pcap")
                    .put("samples",1).put("advertisement",ad).put("frequency_mhz",2412)));
        ReportModel m=ReportModel.from(history);
        assertEquals("BSSID evidence history",m.title);
        assertTrue(m.rows.get(0).inHistory);
        assertEquals(e.getString("addr"),m.rows.get(0).bssid);
        assertThrows(Exception.class,()->BeaconJournal.event(f.put("pcap_offset",100),ID,SURVEY,1));
    }

    @Test
    public void concurrentAndroidSubscribersShareMeasurementKey() throws Exception {
        JSONObject e =
                RfEvidence.event(
                        RfEvidence.BLE,
                        "live/02:00:5E:00:53:01/123",
                        "02:00:5E:00:53:01",
                        "Bench",
                        5,
                        "advertisement",
                        -65,
                        1);
        String key = ObservationWindow.frameKey(e);
        assertEquals(
                key,
                ObservationWindow.frameKey(
                        new JSONObject(e.toString()).put("key", "saved/02:00:5E:00:53:01/123")));
        assertNotEquals(
                key,
                ObservationWindow.frameKey(
                        new JSONObject(e.toString()).put("key", "saved/02:00:5E:00:53:01/124")));
    }

    @Test
    public void measuredAndImportedSessionsHaveExplicitFreshness() throws Exception {
        JSONObject e = frame();
        for (String kind :
                new String[] {
                    "platform_cache",
                    "historical_import",
                    "historical",
                    "local",
                    "mqtt",
                    "dwell_summary",
                    "simulated"
                }) assertFalse(RfEvidence.localRf(e.put("class", kind)));
        assertEquals(
                "Fresh · last seen 60 s ago",
                SignalReading.freshness(RfEvidence.WIFI, 1000, 61000));
        assertEquals(
                "Stale · last seen 60 s ago", SignalReading.freshness(RfEvidence.BLE, 1000, 61000));
        assertTrue(RfEvidence.freshFor(RfEvidence.LORA) > RfEvidence.freshFor(RfEvidence.WIFI));
    }

    @Test
    public void shareableProjectionCannotLeakIdentifiersViaNestedFields() throws Exception {
        JSONObject raw =
                BeaconJournal.event(frame(), ID, SURVEY, 1)
                        .put("future_secret", "private")
                        .put("key", "private")
                        .put("session", ID)
                        .put("metadata", new JSONObject().put("name", "private"))
                        .put(
                                "fix",
                                new JSONObject()
                                        .put("lat", 1)
                                        .put("lon", 2)
                                        .put("accuracy_m", 3)
                                        .put("time", 4)
                                        .put("extra", "private"));
        String clean = ShareableExport.measurement(raw, Collections.emptySet()).toString();
        for (String privateText :
                new String[] {"02:00", "Bench", "private", ID, "lat", "survey", "offset"})
            assertFalse(clean.contains(privateText));
        JSONObject opt =
                ShareableExport.measurement(
                        raw, new HashSet<>(Arrays.asList("gps", "address", "ssid")));
        assertEquals("Bench", opt.getString("ssid"));
        assertFalse(opt.getJSONObject("receiver_fix").has("extra"));
        assertTrue(opt.has("address"));
    }

    @Test
    public void shareableProjectionRejectsMalformedAllowedFields() throws Exception {
        JSONObject raw =
                new JSONObject()
                        .put("class", "private identity")
                        .put("src", "private identity")
                        .put("path", "private identity")
                        .put("rssi", new JSONObject().put("private", 1))
                        .put("samples", "private identity");
        JSONObject out = ShareableExport.measurement(raw, Collections.emptySet());
        assertFalse(out.toString().contains("private"));
        assertFalse(out.has("rssi"));
        assertFalse(out.has("samples"));
    }
}
