package com.digitaldropkick.pocket;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class SavedReportTest {
    private static String pcap(JSONObject... captures) throws Exception {
        JSONArray items = new JSONArray();
        for (JSONObject capture : captures) items.put(capture);
        return DashboardActivity.summarize(new JSONObject().put("schema", "dd-pocket-pcap-metadata-v1").put("captures", items));
    }

    @Test public void currentAndLegacyPcapDistinguishEmptyFromFiltered() throws Exception {
        JSONObject empty = new JSONObject().put("access_points", new JSONArray())
                .put("counts", new JSONObject()).put("observed_span_seconds", JSONObject.NULL);
        JSONObject filtered = new JSONObject().put("access_points", new JSONArray())
                .put("counts", new JSONObject().put("pcap_records", 2).put("outside_scope", 2))
                .put("observation_status", "insufficient_observations").put("observation_reason", "no_usable_frames");
        JSONObject observed = new JSONObject().put("access_points", new JSONArray().put(new JSONObject().put("frames", 3)));
        String summary = pcap(empty, filtered, observed);
        assertTrue(summary.contains("Insufficient observations: empty capture"));
        assertTrue(summary.contains("no usable frame evidence"));
        assertTrue(summary.contains("Captures with insufficient observations: 2/3"));
        assertTrue(summary.contains("Frames 3"));
        assertFalse(summary.contains("null sec"));
        assertTrue(pcap().contains("Insufficient observations"));
    }

    @Test public void coverageAndUsableFramesSurviveDisplayLimits() throws Exception {
        JSONArray rows = new JSONArray();
        for (int i=0; i<60; i++) rows.put(new JSONObject().put("frames", 1));
        String result = pcap(new JSONObject().put("access_points", rows),
                             new JSONObject().put("access_points", new JSONArray()));
        assertTrue(result.contains("Captures with insufficient observations: 1/2"));
        assertTrue(result.contains("Display limited"));
        JSONObject[] manyEmpty = new JSONObject[62];
        java.util.Arrays.fill(manyEmpty, new JSONObject().put("access_points", new JSONArray()));
        manyEmpty[61] = new JSONObject().put("access_points", new JSONArray().put(new JSONObject().put("frames", 9)));
        result = pcap(manyEmpty);
        assertTrue(result.contains("Captures with insufficient observations: 61/62"));
        assertTrue(result.contains("Frames 9"));
    }

    @Test public void nativeSurveyUsesCoverageAndSupportsOlderReports() throws Exception {
        JSONObject survey = new JSONObject().put("observations", new JSONArray());
        JSONArray coverage = new JSONArray().put(new JSONObject().put("status", "tune_failed"));
        survey.put("coverage", coverage);
        assertTrue(DashboardActivity.summarize(survey).contains("Insufficient observations"));
        coverage.put(new JSONObject().put("status", "observed"));
        survey.getJSONArray("observations").put(new JSONObject().put("samples", 4));
        String result = DashboardActivity.summarize(survey);
        assertTrue(result.contains("verified beacons: 1/2"));
        assertTrue(result.contains("Partial coverage"));
        assertFalse(result.contains("Insufficient observations"));
    }

    @Test public void bleReportsSeparateOutcomeFromNumberOfObservations() throws Exception {
        for (String version : new String[]{"v1", "v2"}) {
            JSONObject ble = new JSONObject().put("schema", "dd-pocket-ble-" + version)
                    .put("observations", new JSONArray()).put("outcome", "completed");
            assertTrue(DashboardActivity.summarize(ble).contains("no usable BLE observations"));
            ble.getJSONArray("observations").put(new JSONObject().put("samples", 3));
            assertFalse(DashboardActivity.summarize(ble).contains("Partial coverage"));
            ble.put("truncated", true).put("outcome", "interrupted");
            String result = DashboardActivity.summarize(ble);
            assertTrue(result.contains("address limit"));
            assertTrue(result.contains("completion is unconfirmed"));
            for (String outcome : new String[]{"start_permission_denied", "completed_stop_permission_denied"}) {
                ble.put("truncated", false).put("outcome", outcome);
                result = DashboardActivity.summarize(ble);
                assertTrue(result.contains(outcome));
                assertTrue(result.contains("completion is unconfirmed"));
            }
        }
    }
}
