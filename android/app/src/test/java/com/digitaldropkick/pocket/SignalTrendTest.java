package com.digitaldropkick.pocket;

import static org.junit.Assert.*;
import java.util.*;
import org.json.*;
import org.junit.Test;

public class SignalTrendTest {
    private static final long T=1700000000000L;
    private static final String ADDRESS="02:10:00:00:00:10";
    static JSONObject sample(long time,int rssi) throws Exception {
        return new JSONObject().put("src","Bluetooth LE").put("at",time).put("session","one")
                .put("class","advertisement").put("addr",ADDRESS).put("ble_request","balanced").put("rssi",rssi);
    }

    static List<JSONObject> series(int start,int n,int rssi) throws Exception {
        List<JSONObject> rows=new ArrayList<>();
        for (int i=0;i<n;i++) rows.add(sample(T+(start+i)*1000L,rssi));
        return rows;
    }

    @Test public void freshOnlyAndBreaks() throws Exception {
        List<JSONObject> rows=series(1,10,-65);rows.addAll(series(11,10,-52));
        rows.add(sample(T+19000,-52));rows.add(sample(T+21000,-33));
        rows.add(sample(T+15500,-10).put("ble_request","low_power"));
        rows.add(sample(T+16000,-11).put("session","two"));
        rows.add(sample(T+16000,-14).put("addr","02:10:00:00:00:12"));
        rows.add(sample(T+16010,-21).put("receiver_id","other"));
        rows.add(sample(T+16002,-70).put("class","historical_import"));
        rows.add(sample(T+16500,-127).put("wall_change_ms",5300));
        rows.add(sample(T+18500,-51).put("callback_ms",T+18900).put("screen_state_basis","callback").put("screen_off",true));
        Collections.reverse(rows);
        JSONObject selected=sample(T+20000,-52);
        SignalTrend s=new SignalTrend(selected,rows,T+20000,10,List.of());
        assertEquals(21,s.total.n);
        assertEquals(1,s.duplicates);
        assertEquals(1,s.clockChanges);
        assertEquals(1,s.ignored);
        assertEquals(1,s.breaks.size());
        assertTrue(Double.isNaN(s.change));
        assertEquals(-52,s.recent.median,0);
        assertEquals(4,s.recent.occupied);
        assertEquals("off",s.points.get(18).screen);
        assertEquals("unavailable",s.latest().screen);
        rows=series(1,10,-65);rows.addAll(series(11,10,-52));
        s=new SignalTrend(selected,rows,T+20000,10,List.of());
        assertEquals(13,s.change,0);
        assertTrue(s.summary(T+20000).contains("stronger"));
        assertEquals(-65,s.rolling.get(9),0);
        assertTrue(Double.isNaN(s.rolling.get(1)));
        s=new SignalTrend(selected,rows,T+50000,10,List.of());
        assertTrue(s.summary(T+50000).contains("Coverage gap"));
        assertEquals(0,s.recent.n);
    }

    @Test public void gapNeverFilledAndCacheExcluded() throws Exception {
        List<JSONObject> rows=series(1,4,-65);rows.addAll(series(17,4,-52));
        SignalTrend s=new SignalTrend(rows.get(0),rows,T+20000,10,List.of());
        assertTrue(Double.isNaN(s.change));
        assertEquals(1,s.breaks.size());
        assertEquals(4,s.recent.n);
        rows.add(sample(T+20000,-45));
        assertEquals(1,new SignalTrend(rows.get(0),rows,T+20000,10,List.of()).conflicts);
        JSONObject cached=sample(T+18000,-44).put("src","Android Wi-Fi").put("class","platform_cache").put("mhz",2412);
        assertFalse(SignalTrend.fresh(cached));
        assertFalse(RangeBook.supported(cached));
        assertTrue(RangeBook.supported(cached.put("class","platform_update")));
        assertFalse(RangeBook.supported(cached.put("role","client")));
        assertFalse(RangeBook.supported(sample(T,-40).put("ble_request","unknown")));
    }

    @Test public void guardMarkers() throws Exception {
        assertTrue(SignalEvidence.marker("Bluetooth LE",T,new JSONObject().put("state","coverage")
                .put("detail","BLE paused for Classic inquiry")).gap);
        assertTrue(SignalEvidence.marker("Android Wi-Fi",T,new JSONObject().put("native_reserved",true)).gap);
        assertFalse(SignalEvidence.marker("Bluetooth LE",T,new JSONObject().put("native_reserved",true)).gap);
        assertTrue(SignalEvidence.marker("Bluetooth LE",T,new JSONObject().put("receiver_context",
                new JSONObject().put("motion","variation"))).gap);
    }

    static JSONObject profile() throws Exception {
        return RangeBook.profile(sample(T,-40),"install","owned","lab","Line of sight","portrait","",false,T);
    }

    static List<JSONObject> trial() throws Exception {
        List<JSONObject> list=new ArrayList<>();
        JSONObject p=profile();
        int[] levels={-40,-46,-52,-58,-58,-52,-46,-40,-50,-56,-57,-63};
        for (int i=0;i<levels.length;i++) {
            long time=T+70000L*i;
            JSONObject begin=ReviewLog.next(p,"begin",time).put("index",i);
            List<JSONObject> rows=series(70*i,60,levels[i]);
            list.add(RangeBook.summarize(p,begin,rows.get(0),60,rows,List.of()));
        }
        return list;
    }

    @Test public void independentTestsAndWithheldEstimates() throws Exception {
        List<JSONObject> rows=series(1000,10,-50);
        SignalTrend live=new SignalTrend(rows.get(0),rows,T+1009000,10,List.of());
        List<JSONObject> stops=trial();
        RangeFit fit=new RangeFit(stops);
        assertTrue(fit.report(),fit.reason.isEmpty());
        assertEquals(6,fit.empirical.tests);
        assertEquals(6,fit.log.covered);
        assertEquals(2,fit.rotated.tests);
        assertEquals(0,fit.empirical.error(),.0001);
        assertTrue(fit.estimate(live,live.end).contains("ft"));
        assertTrue(fit.estimate(live,live.end+60000).startsWith("Range unavailable"));
        assertTrue(fit.estimate(live,T).startsWith("Range unavailable"));
        assertTrue(new RangeFit(stops.subList(0,9)).estimate(live,live.end).startsWith("Range unavailable"));
        for (int outside:new int[]{-39,-59,-20,-90}) {
            SignalTrend x=new SignalTrend(rows.get(0),series(1000,10,outside),live.end,10,List.of());
            assertTrue(fit.estimate(x,x.end).startsWith("Range unavailable"));
        }
        stops.get(1).put("q3",-40);
        assertTrue(new RangeFit(stops).reason.contains("Overlapping"));
        stops=trial();stops.get(3).put("started",T);
        assertTrue(new RangeFit(stops).reason.contains("overlapping"));
        stops=trial();stops.get(7).put("q1",-65).put("q3",-65).put("median",-65);
        assertFalse(new RangeFit(stops).reason.isEmpty());
    }

    @Test public void neverTransferOrUseSparseAndInterruptedStops() throws Exception {
        JSONObject p=profile(),row=sample(T,-40);
        assertTrue(RangeBook.matches(p,row,"install","owned"));
        assertFalse(RangeBook.matches(p,row,"other","owned"));
        assertFalse(RangeBook.matches(p,row,"install","new asset"));
        assertFalse(RangeBook.matches(p,sample(T,-40).put("ble_request","low_power"),"install","owned"));
        assertFalse(RangeBook.matches(p,sample(T,-40).put("src","Native Wi-Fi").put("class","beacon")
                .put("mhz",2412),"install","owned"));
        JSONObject begin=ReviewLog.next(p,"begin",T).put("index",0);
        assertThrows(JSONException.class,()->RangeBook.summarize(p,begin,row,60,series(0,4,-42),List.of()));
        assertThrows(JSONException.class,()->RangeBook.summarize(p,begin,row,60,series(0,60,-42),
                List.of(new SignalTrend.Mark(T+5000,"Classic",true))));
        assertThrows(JSONException.class,()->RangeBook.summarize(p,begin,row,60,series(0,60,-42),
                List.of(new SignalTrend.Mark(T+3000,"Motion",true))));
    }
}
