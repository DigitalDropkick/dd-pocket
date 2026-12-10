package com.digitaldropkick.pocket;
import static org.junit.Assert.*;
import java.util.*;
import org.json.*;
import org.junit.Test;

public class NearbyCycleTest {
    @Test public void handsetBeaconReadinessCannotAuthorizeARecurringSlot() throws Exception {
        JSONObject local=new JSONObject().put("recovery_mode","handset").put("ready",true)
                .put("root",true).put("tools",true).put("restore",true).put("guard_present",false);
        assertEquals("",HomeRootSurvey.handsetProblem(local));
        assertFalse(RoundNative.ready(local,false,false,0));
        assertTrue(HomeRootSurvey.handsetProblem(new JSONObject(local.toString()).put("guard_present",true)).contains("recovery"));
        assertFalse(HomeRootSurvey.handsetProblem(new JSONObject(local.toString()).put("recovery_mode","peer")).isEmpty());
    }
    @Test public void customDurationsStayLocalBoundedAndExplicit(){
        CustomBeaconPlan full=CustomBeaconPlan.parse(CustomBeaconPlan.DEFAULT);
        assertEquals(2160,full.total);
        assertEquals(12,full.count);
        assertEquals(2460,full.deadlineSeconds());
        String edit="custom-0-5-900-180-0-0-0-0-0-0-0-0";
        CustomBeaconPlan mixed=CustomBeaconPlan.parse(edit);
        assertEquals(1085,mixed.total);
        assertEquals(3,mixed.count);
        assertTrue(mixed.schedule().contains("2427 MHz · 5 s"));
        assertFalse(mixed.schedule().contains("2412 MHz"));
        assertTrue(MonitorBridge.startTimeout("handset@"+edit)>mixed.deadlineSeconds()*1000L);
        assertEquals(540000,MonitorBridge.startTimeout("quick"));
        assertNull(BeaconPlan.fromId(edit));
        for(String invalid:new String[]{"custom-5",CustomBeaconPlan.DEFAULT.replace("180","901"),
                CustomBeaconPlan.DEFAULT.replace("180","0"),CustomBeaconPlan.DEFAULT.replace("180","610")}){
            try{CustomBeaconPlan.parse(invalid);fail(invalid);}catch(IllegalArgumentException expected){}
        }
    }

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
    @Test public void marginalIndoorGpsExplainsWhichPartOfTheFootprintCrossesTheBoundary(){
        ReceiverPlace home=new ReceiverPlace("Bench",0,0,15,6.84);
        assertEquals(ReceiverPlace.Match.EDGE,home.locate(0,0,9.9));
        String why=home.gateProblem(0,0,9.9);
        for(String part:new String[]{"crosses","GPS ±9.9 m","centre ±6.8 m","radius 15 m"})assertTrue(why.contains(part));
        assertEquals("",home.gateProblem(0,0,6));
        assertTrue(home.gateProblem(0,0.01,6).contains("outside"));
        assertTrue(home.gateProblem(0,0,Double.NaN).contains("last 15 s"));
    }
    @Test public void transientFailureCanRecoverWithoutASecondStartOrBorrowingTheNextCycle(){
        for(int minutes:new int[]{10,15}){
            long period=minutes*Rounds.MINUTE, latest=period-RoundNative.RESERVED_MS;
            assertFalse(RoundNative.mayPreflight(89_999,period,0,-1,period-89_999));
            for(long at=90_000;at<=latest;at+=RoundNative.RETRY_MS)
                assertTrue(RoundNative.mayPreflight(at,period,0,-1,period-at));
            assertTrue(RoundNative.mayPreflight(latest,period,0,-1,period-latest));
            assertFalse(RoundNative.mayPreflight(latest+1,period,0,-1,period));
            assertFalse(RoundNative.mayPreflight(119_000,period,0,0,period));
            assertFalse(RoundNative.mayPreflight(period+120_000,period,0,-1,period));
            assertTrue(RoundNative.mayPreflight(period+120_000,period,1,0,period));
            assertFalse(RoundNative.mayPreflight(120_000,period,0,-1,RoundNative.RESERVED_MS-1));
        }
    }
    @Test public void nativePreflightReportsRootPeerManagedAndLeaseIndependently() throws Exception {
        JSONObject receipt=new JSONObject().put("ready",false).put("root",false);
        assertTrue(RoundNative.readinessProblem(receipt,false,false,0).contains("root"));
        receipt.put("root",true).put("restore",true).put("tools",true).put("guard_present",false)
                .put("peer_note","Synthetic alternate peer unavailable");
        assertTrue(RoundNative.readinessProblem(receipt,false,false,0).contains("alternate peer"));
        JSONObject managed=new JSONObject().put("driver","verified").put("android_wifi","verified").put("association","unverified");
        receipt.put("managed",managed).put("peer_verified",true);
        assertTrue(RoundNative.readinessProblem(receipt,false,false,0).contains("association"));
        managed.put("association","verified").put("global_ip","verified");
        receipt.put("ready",true).put("configured",new JSONArray().put("bt-pan").put("synthetic-peer"));
        assertTrue(RoundNative.readinessProblem(receipt,true,true,659999).contains("lease"));
        assertEquals("",RoundNative.readinessProblem(receipt,true,true,660000));
        receipt.put("configured",new JSONArray().put("rndis0").put("synthetic-peer"));
        assertEquals("",RoundNative.readinessProblem(receipt,true,false,0));
        assertEquals("",RoundNative.readinessProblem(receipt,false,false,0));
        assertEquals("3 minutes · twelve channels, dual band",BeaconPlan.fromId("dual-15").label);
        assertEquals(10,BeaconPlan.fromId("dual-10").dwellSeconds);
        assertNull(BeaconPlan.fromId("invalid"));
    }
    @Test public void reconnectOnlyUsesTheSavedBluetoothRecoveryInterface() throws Exception {
        JSONObject r=new JSONObject().put("ready",false).put("root",true).put("restore",true).put("tools",true)
                .put("guard_present",false).put("peer_verified",false);
        assertFalse(RoundNative.needsSavedPan(r));
        r.put("configured",new JSONArray().put("usb0").put("synthetic-peer"));
        assertFalse(RoundNative.needsSavedPan(r));
        r.put("configured",new JSONArray().put("bt-pan").put("synthetic-peer"));
        assertTrue(RoundNative.needsSavedPan(r));
        r.put("peer_verified",true);assertFalse(RoundNative.needsSavedPan(r));
        r.put("peer_verified",false).put("guard_present",true);assertFalse(RoundNative.needsSavedPan(r));
        r.put("guard_present",false).put("restore",false);assertFalse(RoundNative.needsSavedPan(r));
    }
    @Test public void renewOnlyAShortExistingPanLeaseOnAVerifiedRoute() throws Exception {
        JSONObject r=new JSONObject().put("ready",true).put("peer_verified",true).put("guard_present",false)
                .put("configured",new JSONArray().put("bt-pan").put("synthetic-peer"));
        assertTrue(RoundNative.needsLeaseRenewal(r,true,true,659999));
        assertFalse(RoundNative.needsLeaseRenewal(r,true,true,660000));
        assertFalse(RoundNative.needsLeaseRenewal(r,true,false,1000));
        assertFalse(RoundNative.needsLeaseRenewal(r,false,true,1000));
        r.put("peer_verified",false);assertFalse(RoundNative.needsLeaseRenewal(r,true,true,1000));
        r.put("peer_verified",true).put("configured",new JSONArray().put("usb0").put("synthetic-peer"));
        assertFalse(RoundNative.needsLeaseRenewal(r,true,true,1000));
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
