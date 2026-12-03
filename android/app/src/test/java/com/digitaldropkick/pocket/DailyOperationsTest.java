package com.digitaldropkick.pocket;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.json.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class DailyOperationsTest {
    @Rule public TemporaryFolder tmp=new TemporaryFolder();
    private JSONObject fixture(String name)throws Exception{
        try(InputStream in=getClass().getResourceAsStream("/dashboard/"+name+".json")){
            assertNotNull(in);return DashboardActivity.readObject(in);
        }
    }
    @Test public void equipmentLabelsStaySeparateFromAdvertisedNamesAndLocalBonds()throws Exception{
        JSONObject site=fixture("site-review");ReportModel inventory=ReportModel.inventory(site);
        assertEquals(2,inventory.rows.size());
        assertEquals(ReportModel.KNOWN,inventory.rows.get(0).category);
        assertEquals(ReportModel.PARTIAL,inventory.rows.get(1).category);
        assertEquals(ReportModel.UNKNOWN,ReportModel.wifi(new JSONObject().put("operator_label","untrusted fixture"),false).category);
        JSONObject row=FieldCandidateTest.row("02:00:00:00:00:03",2,-60,-50,-55);
        row.put("local_bond_state",12);assertEquals(ReportModel.UNKNOWN,ReportModel.bluetooth(row).category);
        row.put("manufacturer_ids",new JSONArray().put(89));ReportModel.Row clue=ReportModel.bluetooth(row);
        assertEquals(ReportModel.PARTIAL,clue.category);assertTrue(clue.detail.contains("Nordic"));
        assertTrue(clue.detail.contains("bonded"));assertTrue(clue.detail.contains("unknown"));
        site.remove("equipment");assertTrue(ReportModel.inventory(site).note.contains("earlier review"));
    }
    @Test public void lookupIncludesEvidenceAndTheLastRowAndSortsNumerically()throws Exception{
        List<ReportModel.Row> rows=new ArrayList<>();
        for(int i=0;i<105;i++)rows.add(new ReportModel.Row("Row "+i,i==104?ReportModel.KNOWN:ReportModel.UNKNOWN,"AP","ID "+i,i));
        assertEquals(105,ReportModel.select(rows,"","All","Name").size());
        assertEquals("Row 104",ReportModel.select(rows,"","All","Samples").get(0).title);
        assertEquals(1,ReportModel.select(rows,"id 104",ReportModel.KNOWN,"Report order").size());
        assertTrue(ReportModel.select(rows,"id 104",ReportModel.UNKNOWN,"Name").isEmpty());
    }
    @Test public void historyHighlightsCoverageSeparatelyAndRetainsIdenticalImportsOnce()throws Exception{
        LocalReports lib=new LocalReports(tmp.getRoot().toPath());JSONObject site=fixture("site-review");
        Path saved=lib.save(site);assertEquals(saved,lib.save(site));assertEquals(1,lib.list(false).size());
        assertEquals("Site review",LocalReports.name(saved));
        assertThrows(IOException.class,()->lib.resolve("../fixture.json",false));
        ReportModel model=ReportModel.from(LocalReports.read(saved,false));
        assertTrue(model.rows.stream().anyMatch(r->r.title.equals("New for review")&&r.category.equals(ReportModel.CHANGE)&&r.samples==1));
        assertTrue(model.rows.stream().anyMatch(r->r.title.equals("Coverage gaps")&&r.category.equals(ReportModel.LIMIT)));
        assertTrue(ReportModel.latestWifi(site).contains("6 beacons"));
        site.getJSONArray("history").getJSONObject(0).put("verified",0);
        assertTrue(ReportModel.latestWifi(site).contains("ID 3"));
        assertTrue(ReportModel.from(fixture("native-partial")).rows.stream().anyMatch(r->r.category.equals(ReportModel.LIMIT)));
        assertTrue(ReportModel.from(fixture("mixed")).rows.stream().anyMatch(r->r.category.equals(ReportModel.LIMIT)));
    }
    @Test public void partialOrEmptyBleAttemptsNeverReplaceLatestCompletedMeasurement()throws Exception{
        LocalReports lib=new LocalReports(tmp.getRoot().toPath());
        JSONObject r=FieldCandidateTest.sample("v1");lib.save(r);
        assertEquals("",lib.latestBle(lib.list(true)));
        r.put("outcome","completed");lib.save(r);
        String last=lib.latestBle(lib.list(true));assertTrue(last.contains("4 samples"));
        r.put("started_utc","2026-02-01T00:00:00Z").put("ended_utc","2026-02-01T00:00:30Z").put("observations",new JSONArray());
        lib.save(r);assertEquals(last,lib.latestBle(lib.list(true)));
    }
    @Test public void termuxServiceAndCommandMustBothReportSuccess(){
        assertTrue(TermuxResult.succeeded(-1,0));
        assertFalse(TermuxResult.succeeded(0,0)); // Cancelled service result with a zero process exit.
        assertFalse(TermuxResult.succeeded(-1,1));
        assertFalse(TermuxResult.succeeded(Integer.MIN_VALUE,0));
    }
    @Test public void stagingAndCancellationAreExplicitAndScoped()throws Exception{
        assertEquals(ReportModel.timestamp("2026-01-01T00:00:00.123456Z"),ReportModel.timestamp("2026-01-01T00:00:00.123456+00:00"));
        ReportModel health=ReportModel.from(fixture("recovery-failed"));
        assertTrue(health.note.contains("0.00 dBm"));
        assertTrue(health.rows.stream().anyMatch(r->r.title.equals("Association")&&r.summary.equals("unverified")));
        assertTrue(health.rows.stream().anyMatch(r->r.title.equals("Internet reachability")&&r.summary.equals("not tested")));
        assertArrayEquals(new String[]{"cancel","fixture","session-1234_ab9"},FieldDashboard.arguments("cancel","fixture","session-1234_ab9","",""));
        assertThrows(IllegalArgumentException.class,()->FieldDashboard.arguments("cancel","fixture","../other","",""));
        assertFalse(ReportModel.active("cancelled"));assertTrue(ReportModel.active("awaiting_operator"));
    }
}
