package com.digitaldropkick.pocket;

import static org.junit.Assert.*;
import com.digitaldropkick.radio.ApAdmission;
import org.json.*;
import org.junit.Test;

public class ApEvidenceTest {
    static byte[] vendor(String hex) {
        byte[] v=new byte[hex.length()/2];
        for(int i=0;i<v.length;i++)v[i]=(byte)Integer.parseInt(hex.substring(i*2,i*2+2),16);
        return v;
    }
    @Test public void claimsStayScopedAndConservative() throws Exception {
        ApAdmission p=new ApAdmission();
        assertEquals("absent",p.state(true));
        p.vendor(vendor("506f9a16010180040102"));
        assertEquals("disallowed",p.state(true));
        assertTrue(ApAdmission.describe(p.state(true),p.reason()).contains("station limit"));
        assertEquals("incomplete",p.state(false));
        p.vendor(vendor("506f9a16040101"));
        assertEquals("conflict",p.state(true));
        p.vendor(vendor("506f9a160401"));
        assertEquals("malformed",p.state(true));
        assertTrue(ApAdmission.describe(p.state(true),p.reason()).contains("unknown"));
        ManagedProduct w=new ManagedProduct();
        assertNull(w.result(true));
        w.vendor(vendor("0050f204105400"));
        w.vendor(vendor("0050f2040800040050f2040003"));
        JSONObject row=new JSONObject().put("src","Android Wi-Fi").put("class","platform_update")
                .put("addr","02:00:5E:00:53:01").put("wps_type",w.result(true));
        assertTrue(WpsClaim.read(row).description.contains("Web camera"));
        assertTrue(WpsClaim.read(row).camera);
        JSONObject display=new JSONObject();
        SweepProvider.present(row,display);
        assertTrue(display.getString("wifi_details").contains("Web camera"));
        assertTrue(display.getString("wifi_details").contains("Joining was not tested"));
        assertEquals("incomplete",w.result(false).getString("state"));
        w.vendor(vendor("0050f2041054000800040050f2040002"));
        assertEquals("conflict",w.result(true).getString("state"));
        w.vendor(vendor("0050f20401"));
        assertEquals("malformed",w.result(true).getString("state"));
    }

    @Test public void exactBssidAndDatedMembership() throws Exception {
        String addr="02:00:5E:00:53:01";
        JSONObject d=NetworkReports.manual("Lab","Test AP","Fixture","2026-01-01T10:11:12Z",false,
                "02:00:5E:00:53:02,associated,5 GHz,,-53\n02:00:5E:00:53:03,dhcp\n02:00:5E:00:53:04,wired");
        long when=NetworkReports.captured(d).toEpochMilli();
        assertEquals("",NetworkReports.associatedSummary(d,addr,"5 GHz",when));
        JSONObject generic=new JSONObject(d.toString());
        d.put("bssid",addr);
        assertFalse(NetworkReports.sameScope(d,generic));
        assertTrue(NetworkReports.associatedSummary(d,addr,"5 GHz",when).contains("1 associated"));
        assertEquals("",NetworkReports.associatedSummary(d,addr,"5 GHz",when-1));
        assertEquals("",NetworkReports.associatedSummary(d,addr,"2.4 GHz",when));
        assertEquals("",NetworkReports.associatedSummary(d,"02:00:5E:00:53:06","5 GHz",when));
        d.put("bssid","00:00:00:00:00:00");
        assertThrows(JSONException.class,()->NetworkReports.snapshotRows(d));
    }

    @Test public void ownerCountersRequireOneScopedEpoch() throws Exception {
        JSONObject a=NetworkReports.manual("Lab","AP","Fixture","2026-01-01T10:00:00Z",true,
                "02:00:5E:00:53:02,associated,5 GHz").put("bssid","02:00:5E:00:53:01");
        JSONObject old=a.getJSONArray("clients").getJSONObject(0)
                .put("counter_epoch","A").put("ap_tx_bytes",100).put("ap_rx_bytes",500);
        JSONObject b=new JSONObject(a.toString()).put("observed_at","2026-01-01T10:00:08Z");
        JSONObject now=b.getJSONArray("clients").getJSONObject(0).put("ap_tx_bytes",1000100);
        NetworkReports.snapshotRows(b);
        assertTrue(NetworkReports.counterChange(b,now,a,old).contains("1.000 Mbit/s"));
        now.put("ap_rx_bytes",1);
        assertTrue(NetworkReports.counterChange(b,now,a,old).contains("counter reset"));
        now.put("ap_rx_bytes",501).put("counter_epoch","B");
        assertTrue(NetworkReports.counterChange(b,now,a,old).contains("Change unknown"));
        now.put("counter_epoch","A");b.put("bssid","02:00:5E:00:53:03");
        assertTrue(NetworkReports.counterChange(b,now,a,old).contains("Change unknown"));
        now.put("state","dhcp");
        assertThrows(JSONException.class,()->NetworkReports.snapshotRows(b));
    }
}
