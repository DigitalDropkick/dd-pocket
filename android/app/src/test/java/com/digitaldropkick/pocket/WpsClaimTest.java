package com.digitaldropkick.pocket;

import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class WpsClaimTest {
    final JSONObject profile = new JSONObject(), ad = new JSONObject(), row = new JSONObject();
    public WpsClaimTest() throws Exception {
        row.put("at", 101L).put("raw_ref","survey/2412.beacons.pcap@24")
                .put("advertisement", ad.put("wps_product", profile).put("information_elements_complete", true));
    }

    @Test public void cameraReviewPreservesCorrectSourceOfConflictingEvidence() throws Exception {
        WpsClaim.Review review = new WpsClaim.Review();
        profile.put("device_type","Printer (3/5)");
        review.include(new JSONObject(row.toString()));
        assertNull(review.camera());
        profile.put("device_type","Camera (4/2)");
        row.put("at",1000);
        review.include(new JSONObject(row.toString()));
        row.put("at",900);
        review.include(row);
        JSONObject chosen = review.camera();
        assertTrue(chosen.getBoolean("mixed"));
        assertTrue(WpsClaim.read(chosen).camera);
        assertEquals(1000,chosen.getLong("at"));
        assertFalse(row.has("mixed"));
    }

    @Test public void claimsKeepOriginals() throws Exception {
        profile.put("device_type", "Printer (3/5)");
        String original = row.toString();
        WpsClaim d = WpsClaim.read(row);
        assertTrue(d.description.contains("All-in-one printer"));
        assertTrue(d.explain(row, 500000L).contains("historical"));
        assertTrue(d.explain(row, 500000L).contains("pcap@24"));
        assertFalse(d.camera);
        assertEquals(original, row.toString());
        profile.put("device_type","Camera (4/1)");
        assertTrue(WpsClaim.read(row).camera);
        assertTrue(WpsClaim.read(row).description.contains("security use unverified"));
    }

    @Test public void distinguishNoTypeMissingMalformedAndConflict() throws Exception {
        profile.put("manufacturer","Same brand").put("model_name","DL100");
        assertEquals("absent", WpsClaim.read(row).state);
        assertEquals("missing", WpsClaim.read(new JSONObject()).state);
        assertFalse(WpsClaim.read(row).camera);
        JSONObject claim = new JSONObject().put("revision", WpsClaim.REVISION).put("state","reported")
                .put("category",4).put("subtype",4).put("label","Security camera");
        ad.put("wps_type", claim);
        assertTrue(WpsClaim.read(row).camera);
        claim.put("label","Television");
        assertEquals("malformed", WpsClaim.read(row).state);
        claim.put("label","Security camera");
        profile.put("device_type","Television (7/1)");
        assertEquals("conflict", WpsClaim.read(row).state);
        assertFalse(WpsClaim.read(row).camera);
        ad.put("information_elements_complete",false);
        assertEquals("incomplete", WpsClaim.read(row).state);
    }
}
