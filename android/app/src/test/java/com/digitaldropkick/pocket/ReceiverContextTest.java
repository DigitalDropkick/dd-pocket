package com.digitaldropkick.pocket;

import static org.junit.Assert.*;
import org.json.JSONObject;
import org.junit.Test;

public class ReceiverContextTest {
    @Test public void hintsAreCoarseAndBounded() throws Exception {
        ReceiverContext.Window w = new ReceiverContext.Window(1000,11000);
        for (int i=1; i<=60; i++) {
            long t=1000+i*500L;
            w.sample(t,t,0,0,9.8);
            w.sample(t+100,t+100,7,7,0);
        }
        JSONObject first = w.finish(31100,41100,"registered");
        assertEquals(60,first.getInt("samples"));
        assertEquals("quiet",first.getString("motion"));
        assertEquals("similar",first.getString("tilt"));
        assertFalse(first.has("x") || first.has("location") || first.has("latitude"));
        for (int i=1; i<=20; i++) {
            long t=31100+i*500L;
            w.sample(t,t,i<18 ? 9.8 : 13,0,0);
        }
        JSONObject second=w.finish(41200,51200,"registered");
        assertEquals("variation",second.getString("motion"));
        assertEquals("changed",second.getString("tilt"));
        assertEquals(100,second.getLong("age_ms"));
    }

    @Test public void noDeliveryDelayClockDiscontinuityAndPositionPrivacy() throws Exception {
        ReceiverContext.Window w=new ReceiverContext.Window(0,1000);
        assertEquals("unknown",w.finish(30000,31000,"unavailable").getString("motion"));
        w.sample(1000,31000,0,0,9.8);
        w.sample(31000,35000,0,0,9.8);
        w.sample(36001,36000,0,0,9.8);
        w.sample(39000,39001,Double.NaN,0,0);
        for(int i=0;i<20;i++)w.sample(41000+i*500,41000+i*500,0,0,9.8);
        JSONObject row=w.finish(60000,73000,"registered");
        assertEquals(4,row.getInt("discarded"));
        assertTrue(row.getBoolean("clock_change"));
        assertEquals("unknown",row.getString("motion"));
        assertEquals(11000,row.getLong("max_gap_ms"));
        assertEquals("not_requested",ReceiverContext.confidence("trial",false,100));
        ReceiverContext.position("other",1,3);
        assertEquals("no_fix",ReceiverContext.confidence("trial",true,100));
    }

    @Test public void optionalMeshKeepsOriginalFilterAndOverlapPath() {
        assertArrayEquals(BleWindow.FILTER_TYPES,BleWindow.filters(false));
        int[] extended=BleWindow.filters(true);
        assertEquals(0x2a,extended[extended.length-2]);
        assertEquals(0x2b,extended[extended.length-1]);
        assertEquals(BleWindow.FILTER_TYPES.length+2,extended.length);
    }
}
