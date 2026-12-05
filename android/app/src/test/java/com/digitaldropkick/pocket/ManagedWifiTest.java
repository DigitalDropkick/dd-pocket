package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.Test;

public class ManagedWifiTest {
    @Test
    public void bootClockAndFreshnessRequireCurrentMeasurements() {
        long open = 10_000_000, now = open + 5_000_000, wall = 1_700_000_000_000L;
        assertEquals(wall - 5000, ManagedWifi.wall(open, now, wall));
        assertEquals(0, ManagedWifi.wall(0, now, wall));
        assertEquals(0, ManagedWifi.wall(now + 1, now, wall));
        assertTrue(ManagedWifi.fresh(true, open, open, now));
        assertFalse(ManagedWifi.fresh(false, now, open, now));
        assertFalse(ManagedWifi.fresh(true, open - 1, open, now));
        assertFalse(ManagedWifi.fresh(true, now + 1, open, now));
        assertFalse(ManagedWifi.fresh(true, open, open, open + RfEvidence.FRESH * 1000 + 1));
    }

    @Test
    public void policyErrorsNeverProvePresenceOrGrantCompatibility() throws Exception {
        String good = "dd-pocket-backend-v1 " + BuildConfig.BACKEND_ID;
        assertEquals(BackendCheck.Result.MATCH, BackendCheck.classify(-1, 0, good, ""));
        assertEquals(
                BackendCheck.Result.POLICY,
                BackendCheck.classify(2, -1, good, "allow-external-apps property"));
        assertEquals(BackendCheck.Result.UNKNOWN, BackendCheck.classify(2, -1, good, ""));
        assertEquals(
                BackendCheck.Result.DIFFERENT,
                BackendCheck.classify(-1, 0, "dd-pocket-backend-v1 " + "0".repeat(64), ""));
        assertEquals(BackendCheck.Result.ABSENT, BackendCheck.classify(-1, 127, "", ""));
        assertEquals(BackendCheck.Result.PERMISSION, BackendCheck.classify(-1, 126, "", ""));
        assertEquals(
                BackendCheck.Result.INCOMPLETE,
                BackendCheck.classify(-1, 1, "dd-pocket-backend-v1 unavailable", ""));
        JSONObject receipt =
                new JSONObject()
                        .put("schema", BackendCheck.SCHEMA)
                        .put("fingerprint", BuildConfig.BACKEND_ID)
                        .put("installed_utc", "2026-01-01T01:00:00Z")
                        .put("external_policy", "default_disabled");
        assertTrue(BackendCheck.receipt(receipt).contains("disabled at install"));
        assertTrue(BackendCheck.receipt(receipt.put("fingerprint", "bogus")).contains("Invalid"));
    }
}
