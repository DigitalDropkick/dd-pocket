package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import com.digitaldropkick.radio.BssLoad;
import org.json.JSONObject;
import org.junit.Test;

public class BssLoadTest {
    @Test public void preserveStatesAndUnits() throws Exception {
        BssLoad load = BssLoad.decode(new byte[]{1, 2, (byte)128, 4, 3}, 1, true);
        assertEquals(513, load.stations);
        assertEquals(50.20, load.percent(), 0.0001);
        assertEquals(772, load.admission);
        assertEquals("reported", BssLoad.decode(new byte[5], 1, true).state);
        assertEquals("absent", BssLoad.decode(null, 0, true).state);
        assertEquals("truncated", BssLoad.decode(null, 0, false).state);
        assertEquals("malformed", BssLoad.decode(new byte[4], 1, true).state);
        assertEquals("ambiguous", BssLoad.decode(new byte[5], 2, true).state);
        assertEquals("malformed", BssLoad.values(0, 0, 31251).state);
        JSONObject ad = new JSONObject().put("element_ids", new org.json.JSONArray().put(11));
        JSONObject row = new JSONObject().put("advertisement", ad);
        assertTrue(WifiMetadata.loadDetails(row).contains("summary only"));
        JSONObject fact = new JSONObject().put("version",BssLoad.VERSION).put("state","reported")
                .put("stations",0).put("utilization_255",0).put("admission_32us_per_s",0);
        ad.put("bss_load",fact);
        assertTrue(WifiMetadata.loadDetails(row).contains("0.00%"));
        fact.remove("stations");
        assertTrue(WifiMetadata.loadDetails(row).contains("malformed"));
    }
}
