package com.digitaldropkick.pocket;

import static org.junit.Assert.*;
import java.time.Instant;
import java.util.*;
import org.json.*;
import org.junit.Test;

public class CameraBookTest {
    private static final long AT = 1700000000000L;
    private static final String CLIENT = "02:00:00:00:00:10";
    private static final String OTHER = "02:00:00:00:00:11";
    private static final String SOURCE = CameraBook.SOURCES[0];
    private final JSONObject camera, link;

    public CameraBookTest() throws Exception {
        camera=CameraBook.registration(UUID.randomUUID().toString(),"Bench","Lab","Scope",SOURCE,"",false,AT);
        link=CameraBook.link(camera,"wifi",CLIENT,SOURCE,AT);
    }

    @Test public void setupOptionalEitherRadioAndCorrections() throws Exception {
        for (String role : new String[]{"setup_ap","setup_ble"}) {
            List<JSONObject> events = new ArrayList<>(List.of(camera));
            JSONObject temp=CameraBook.link(camera,role,OTHER,SOURCE,AT+1);
            assertThrows(JSONException.class,() -> CameraBook.check(events,temp));
            CameraBook.check(events,link); // Already installed
            events.add(ReviewLog.next(camera,"setup_start",AT));
            CameraBook.check(events,temp);
            assertFalse(CameraBook.permanent(temp));
            events.add(temp);
            events.add(ReviewLog.next(camera,"network_joined",AT+2));
            JSONObject end=ReviewLog.next(camera,"setup_end",AT+3);
            CameraBook.check(events,end);
            events.add(end);
            assertEquals("setup_end",CameraBook.phase(events));
            JSONObject undo=ReviewLog.next(camera,"withdraw",AT+4).put("target",end.getString("id"));
            CameraBook.check(events,undo);
            events.add(undo);
            assertEquals("network_joined",CameraBook.phase(ReviewLog.active(events)));
            assertEquals(6,events.size());
        }
    }

    private JSONObject list(String line) throws Exception {
        return NetworkReports.manual("Lab","Radio A","Scope",Instant.ofEpochMilli(AT).toString(),true,line);
    }

    @Test public void datedClientOnlyAtMatchingScopeAndReceiver() throws Exception {
        JSONObject source=list(CLIENT+",associated,5 GHz,,-55");
        JSONObject s=CameraBook.snapshot(camera,link,source,"a".repeat(64),AT+1);
        assertEquals(-55,s.getInt("rssi_dbm"));
        assertTrue(CameraBook.summary(s,AT+600000).contains("Historical"));
        assertTrue(CameraBook.summary(s,AT+1).contains("at this AP"));
        assertNull(CameraBook.snapshot(camera,link,source,"a",AT-1));
        assertNull(CameraBook.snapshot(camera,link,list(OTHER+",associated"),"b",AT+1));
        assertNull(CameraBook.snapshot(camera,link,source.put("site","Other"),"b",AT+1));
        assertNull(CameraBook.snapshot(camera,link,source.put("site","Lab").put("ssid","Other"),"b",AT+1));
        JSONObject lease=CameraBook.snapshot(camera,link,list(CLIENT+",dhcp"),"b".repeat(64),AT+1);
        assertTrue(CameraBook.summary(lease,AT+1).contains("association unknown"));
        assertFalse(lease.has("rssi_dbm"));
    }

    @Test public void noWirelessSignalForLeaseOrEthernet() throws Exception {
        JSONObject ethernet=CameraBook.link(camera,"wired",CLIENT,SOURCE,AT);
        assertNull(CameraBook.snapshot(camera,ethernet,list(CLIENT+",associated"),"a",AT+1));
        assertNull(CameraBook.snapshot(camera,link,list(CLIENT+",wired"),"a",AT+1));
        assertNotNull(CameraBook.snapshot(camera,ethernet,list(CLIENT+",wired"),"a",AT+1));
        for (String bad : new String[]{"dhcp,,,-57","wired,,,-42","associated,,,0","offline,,,-67"})
            assertThrows(JSONException.class,() -> NetworkReports.snapshotRows(list(CLIENT+","+bad)));
        assertThrows(JSONException.class,() -> CameraBook.link(camera,"wifi","FF:FF:FF:FF:FF:FF",SOURCE,AT));
        assertThrows(JSONException.class,() -> CameraBook.registration("x","", "Lab","SSID",SOURCE,"",false,AT));
        assertTrue(ReviewLog.key(camera).startsWith("inventory-local-review/"));
        assertTrue(ReviewLog.key(link).startsWith("inventory-local-review/"));
    }
}
