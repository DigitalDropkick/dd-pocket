package com.digitaldropkick.pocket;

import static org.junit.Assert.*;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.json.*;
import java.io.*;
import java.nio.file.*;
import java.util.Arrays;

public class FieldCandidateTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    static JSONObject row(String addr,int n,int lo,int hi,double avg)throws Exception{
        return new JSONObject().put("address",addr).put("samples",n).put("rssi_min",lo).put("rssi_max",hi).put("rssi_avg",avg);
    }
    static JSONObject sample(String schema)throws Exception{
        JSONArray rows=new JSONArray().put(row("02:00:00:00:00:01",3,-60,-50,-55))
            .put(row("02:00:00:00:00:02",1,-75,-75,-75));
        return new JSONObject().put("schema","dd-pocket-ble-"+schema).put("started_utc","2026-01-01T00:00:00Z")
            .put("ended_utc","2026-01-01T00:00:30Z").put("outcome","interrupted").put("truncated",false).put("observations",rows);
    }
    @Test public void archiveRestartsDeduplicatesAndPreservesV1Unknowns()throws Exception{
        Path folder=temp.getRoot().toPath();JSONObject report=sample("v1");
        BleArchive first=new BleArchive(folder);Path path=first.save(report);
        BleArchive restarted=new BleArchive(folder);
        assertEquals(path,restarted.save(new JSONObject(report.toString(2))));
        assertEquals(1,restarted.recent(0).size());assertTrue(restarted.recent(25).isEmpty());
        BleArchive.Summary s=new BleArchive.Summary(new JSONObject(new String(Files.readAllBytes(path),java.nio.charset.StandardCharsets.UTF_8)));
        assertEquals(4,s.samples);assertEquals(-60,s.weighted/s.samples,0.01);assertEquals(2,s.unknownBonds);
        assertEquals(0,s.knownCompleteness);assertTrue(s.text().contains("interrupted"));
        Path marker=restarted.begin("2026-01-02T01:00:00Z",900);
        assertEquals(marker,new BleArchive(folder).recent(0).get(0));
        assertTrue(new String(Files.readAllBytes(marker),java.nio.charset.StandardCharsets.UTF_8).contains("sample count unknown"));
    }
    @Test public void archiveChecksCountsCoverageIdentityAndSizeBeforePublication()throws Exception{
        JSONObject r=sample("v2");JSONArray rows=r.getJSONArray("observations");
        rows.getJSONObject(0).put("local_bond_state",12).put("incomplete_data_samples",1);
        BleArchive.Summary s=new BleArchive.Summary(r);assertEquals(3,s.knownCompleteness);assertEquals(1,s.incomplete);
        assertEquals(1,s.bonded);assertEquals(1,s.unknownBonds);
        BleArchive archive=new BleArchive(temp.getRoot().toPath());archive.save(r);
        rows.getJSONObject(0).put("incomplete_data_samples",4);assertThrows(IOException.class,()->archive.save(r));
        rows.getJSONObject(0).put("incomplete_data_samples",1).put("rssi_avg",10);assertThrows(IOException.class,()->archive.save(r));
        rows.put(1,rows.getJSONObject(0));assertThrows(IOException.class,()->archive.save(r));
        assertEquals(1,archive.recent(0).size());
        assertThrows(IOException.class,()->BleArchive.read(new ByteArrayInputStream(new byte[BleArchive.LIMIT+1])));
    }
    @Test public void fieldInputsStayWithinCliAndHoldoutBounds(){
        assertArrayEquals(new String[]{"series","fixture","4","3","12"},FieldDashboard.arguments("series","fixture","4","3","12"));
        assertThrows(IllegalArgumentException.class,()->FieldDashboard.arguments("series","lab; bad","4","3","12"));
        assertThrows(IllegalArgumentException.class,()->FieldDashboard.arguments("series","lab","11","30","300"));
        assertThrows(IllegalArgumentException.class,()->FieldDashboard.arguments("reference","lab","quiet","4","2 2 3"));
        assertThrows(IllegalArgumentException.class,()->FieldDashboard.arguments("reference","lab","quiet","4","1 3 4"));
        assertEquals(7,FieldDashboard.arguments("reference","lab","quiet","4","1 2 3").length);
        assertArrayEquals(new int[]{30,120,300,900},MainActivity.DURATIONS);
    }
    @Test public void fifthPassPartialAndChangeGroupsFromRealProducers() throws Exception{
        for(String[] check:new String[][]{{"recovery-failed","Association: unverified","Global IP: unverified","0.0 dBm","Internet reachability: not_tested"},
                {"site-review","New for review: 1","Limited evidence: 0","reference IDs","frequencies"}}){
            try(InputStream in=getClass().getResourceAsStream("/dashboard/"+check[0]+".json")){
                assertNotNull(in);String text=DashboardActivity.readReport(in);
                for(String value:Arrays.copyOfRange(check,1,check.length))assertTrue(text,text.contains(value));
            }
        }
    }
    @Test public void publicAssignmentsIncludeServiceDataAndUnmappedManufacturers()throws Exception{
        JSONObject r=new JSONObject().put("manufacturer_ids",new JSONArray().put(89).put(65534))
            .put("service_data_uuids",new JSONArray().put("0000180f-0000-1000-8000-00805f9b34fb"));
        String labels=MainActivity.referenceLabels(r);
        assertTrue(labels.contains("Nordic Semiconductor"));assertTrue(labels.contains("Battery"));assertTrue(labels.contains("unmapped"));
    }
}
