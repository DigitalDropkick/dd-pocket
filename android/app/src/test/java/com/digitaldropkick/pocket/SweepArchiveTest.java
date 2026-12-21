package com.digitaldropkick.pocket;

import static org.junit.Assert.*;
import org.json.JSONObject;
import org.junit.Test;

public class SweepArchiveTest {
    @Test public void onlyNewShortCompletedManagedSessions() throws Exception {
        JSONObject sample = new JSONObject().put("status","saving").put("started",1)
                .put("ended",600001).put("root_requested",false).put("gps_requested",false)
                .put("outcome","Completed and saved");
        assertTrue(SweepSessions.quickCandidate(sample));
        for(String flag:new String[]{"root_requested","gps_requested"})
            assertFalse(SweepSessions.quickCandidate(new JSONObject(sample.toString()).put(flag,true)));
        for(String flag:new String[]{"sha256","closing_native_session","usb_status"})
            assertFalse(SweepSessions.quickCandidate(new JSONObject(sample.toString()).put(flag,"present")));
        assertFalse(SweepSessions.quickCandidate(new JSONObject(sample.toString()).put("ended",1800002)));
        assertFalse(SweepSessions.quickCandidate(new JSONObject(sample.toString()).put("outcome","Stopped and saved · heat")));
        assertFalse(SweepSessions.quickCandidate(sample.put("status","saved")));
    }
    @Test public void measuredCloseLatencyDoesNotDisqualifyTheThirtyMinutePreset() throws Exception {
        JSONObject run = new JSONObject().put("status","saving").put("started",1)
                .put("ended",1800205).put("root_requested",false).put("gps_requested",false)
                .put("outcome","Completed and saved · timed stop").put("stop_basis","elapsed")
                .put("planned_duration_ms",1799630).put("elapsed_duration_ms",1800229);
        assertTrue(SweepSessions.quickCandidate(run));
        assertFalse(SweepSessions.quickCandidate(run.put("elapsed_duration_ms",1810001)));
        assertFalse(SweepSessions.quickCandidate(run.put("planned_duration_ms",1800001)));
        assertFalse(SweepSessions.quickCandidate(run.put("planned_duration_ms",1800000)
                .put("elapsed_duration_ms",1800001).put("stop_basis","unknown")));
    }
}
