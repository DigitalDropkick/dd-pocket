package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.Test;

public class GnssEvidenceTest {
    @Test
    public void preserveSentenceExactlyAndNeverCountAsFix() throws Exception {
        String text = "$TEST,01,,0.0800,*FF\r\n";
        JSONObject original = GnssEvidence.nmea(text, 1234567890123L);
        assertFalse(RfEvidence.validFix(original));
        assertFalse(AnalysisExport.safe(original, AnalysisExport.PRIVATE).has("sentence"));
        JSONObject privateRow =
                new JSONObject(
                                AnalysisExport.safe(
                                                original,
                                                AnalysisExport.PRIVATE | AnalysisExport.ORIGINALS)
                                        .toString())
                        .getJSONObject("retained_original");
        assertEquals(text, privateRow.getString("sentence"));
        assertEquals(1234567890123L, privateRow.getLong("provider_time_ms"));
    }
}
