package com.digitaldropkick.pocket;
import static org.junit.Assert.*;
import java.util.*;
import org.json.*;
import org.junit.Test;

public class NearbyCycleTest {
    private final long now=200000;
    @Test public void boundaryUsesExactFreshBleEvidenceAndCountsUniqueAssets() throws Exception {
        JSONObject ble=RfEvidence.event(RfEvidence.BLE,"a","02:00:5E:00:00:01","lab",now,"advertisement",-54,1)
                .put("registry_confidence","verified").put("asset_id","lab");
        JSONObject wifi=RfEvidence.event(RfEvidence.WIFI,"b","02:00:5E:00:00:02","lab",now,"platform_update",-42,1).put("registry_confidence","verified").put("asset_id","lab");
        JSONObject old=RfEvidence.event(RfEvidence.BLE,"c","02:00:5E:00:00:03","lab",now-35000,"advertisement",-43,1);
        EnvironmentState s=new EnvironmentState(1,now,new JSONObject());
        for(JSONObject e:Arrays.asList(ble,wifi,old)){
            String k=e.getString("key");s.current.put(k,e);if(e==old)continue;s.observed.add(k);s.sourcesByIdentity.put(k,Arrays.asList(e));
        }
        String key=RfEvidence.BLE+"|"+ble.getString("addr");List<double[]> points=new ArrayList<>();s.boundaryHistories.put(key,points);
        for(int i=0;i<5;i++) points.add(new double[]{now-i*1000,-54});
        Map<String,double[]> refs=Collections.singletonMap(RfEvidence.addressKey(ble),new double[]{-68,1});
        NearbySignals n=NearbySignals.project(s,12,refs);
        assertEquals(1,n.verifiedAssets.size());assertEquals(2,n.count(NearbySignals.Group.NOW));assertEquals(1,n.count(NearbySignals.Group.EARLIER));
        assertEquals(1,n.count(NearbySignals.Group.STRONGER));assertEquals(1,n.count(NearbySignals.Group.UNRESOLVED));
        points.remove(0);assertEquals(2,NearbySignals.project(s,12,refs).count(NearbySignals.Group.UNRESOLVED));
    }
    @Test public void chartSeparatesRowCountsFromValidMeasurementsAndLeavesGaps(){
        Map<String,ReceiverChart.Bin[]> bins=new HashMap<>();String src=RfEvidence.WIFI;
        ReceiverChart.measure(bins,src,now,now-1000,-70);ReceiverChart.measure(bins,src,now,now-2000,-50);
        ReceiverChart.measure(bins,src,now,now-3000,Double.NaN);ReceiverChart.measure(bins,src,now,now+1,-1);
        ReceiverChart.Bin bin=bins.get(src)[29];assertEquals(3,bin.rows);assertEquals(2,bin.n);assertEquals(-60,bin.sum/bin.n,0);
        assertEquals(-70,bin.low,0);assertEquals(-50,bin.high,0);assertNull(bins.get(src)[28]);
    }
    @Test public void cyclesIncludeUntilStoppedAndLimitClassicToFinalThirtySeconds(){
        assertTrue(Rounds.valid(10,0));assertTrue(Rounds.valid(15,30));assertFalse(Rounds.valid(7,0));
        assertFalse(Rounds.valid(10,-1));assertEquals(0,Rounds.phase(569999,10,true));assertEquals(1,Rounds.phase(570000,10,true));
        assertEquals(2,Rounds.phase(600000,10,true));assertEquals(0,Rounds.phase(899999,15,false));
    }
    @Test public void placeRequiresAccuracyAndCoordinatesAtReceiver(){
        ReceiverPlace place=new ReceiverPlace("Lab",0,0,15,2);
        assertEquals(ReceiverPlace.Match.INSIDE,place.locate(0,0,3));assertEquals(ReceiverPlace.Match.EDGE,place.locate(0,0,16));
        assertEquals(ReceiverPlace.Match.OUTSIDE,place.locate(0,.01,2));assertEquals(ReceiverPlace.Match.NO_FIX,place.locate(91,0,1));
        assertEquals(ReceiverPlace.Match.NO_FIX,place.locate(0,0,Double.NaN));
    }
    @Test public void nativeRequiresVerifiedPeerMatchingReceiptAndSufficientPanLease() throws Exception {
        JSONObject inspect=new JSONObject().put("ready",true).put("restore",true).put("peer_verified",true).put("guard_present",false)
                .put("configured",new JSONArray().put("bt-pan").put("test-peer"));
        assertFalse(RoundNative.ready(inspect,true,true,659999));assertFalse(RoundNative.ready(inspect,true,false,999999));
        assertTrue(RoundNative.ready(inspect,true,true,660000));inspect.put("guard_present",true);assertFalse(RoundNative.ready(inspect,false,false,0));
        JSONObject recovery=new JSONObject().put("outcome","verified").put("ended_utc","2026-12-06T01:02:03Z");
        JSONObject receipt=new JSONObject().put("id","first").put("recovery",recovery);
        assertFalse(RoundNative.recovered(receipt,"other"));assertTrue(RoundNative.recovered(receipt,"first"));
        assertFalse(RoundNative.manualAfter(new JSONObject(),now));assertFalse(RoundNative.manualAfter(receipt.put("restored",true),Long.MAX_VALUE));
        recovery.put("outcome","unverified");assertFalse(RoundNative.recovered(receipt,"first"));
    }
    @Test public void nestedFalseNullUnknownAndDuplicateFieldNamesRemainDistinct() throws Exception {
        JSONObject row=new JSONObject().put("sid","session").put("screen_off",false).put("metadata",new JSONObject().put("sid",4)
                .put("record_available",true).put("new_field",JSONObject.NULL));
        List<String[]> fields=new ArrayList<>();ObservationGuide.flatten(row,"",fields);Map<String,String[]> m=new HashMap<>();
        for(String[] f:fields)m.put(f[0],f);
        assertEquals("false",m.get("screen_off")[1]);assertEquals("true",m.get("metadata.record_available")[1]);
        assertTrue(m.get("metadata.record_available")[2].contains("ScanRecord"));
        assertTrue(m.get("metadata.sid")[2].contains("advertising set"));assertTrue(m.get("sid")[2].contains("session"));
        assertTrue(m.get("metadata.new_field")[1].contains("null"));assertTrue(m.get("metadata.new_field")[2].contains("undocumented"));
    }
}
