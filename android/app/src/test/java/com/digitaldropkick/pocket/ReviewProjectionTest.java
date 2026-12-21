package com.digitaldropkick.pocket;

import static org.junit.Assert.*;
import org.json.*;
import org.junit.Test;

public class ReviewProjectionTest {
    @Test public void privateFieldsNeverLeaveInStationProjection() throws Exception {
        JSONObject p=ReviewLog.start("camera","fixture",true,1000)
                .put("model","Fixture").put("source","Equipment label");
        for (String k:new String[]{"site","network","reference","ap","key","session","orientation","obstacles","raw"})
            p.put(k,"do not send");
        JSONObject out=ReviewLog.station(p);
        assertFalse(out.toString().contains("do not send"));
        assertEquals("Fixture",out.getString("model"));
        assertEquals(p.getString("id"),out.getString("id"));
        assertThrows(JSONException.class,()->ReviewLog.station(p.put("share",false)));
        assertThrows(JSONException.class,()->ReviewLog.station(p.put("share",true).put("topic","type_review")));
    }
}
