package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.json.*;
import org.junit.Test;

import java.nio.ByteBuffer;

public class BroadcastFieldsTest {
    @Test
    public void copyBuffersBeforeDecoding() throws Exception {
        BroadcastFields.Wifi input = new BroadcastFields.Wifi();
        assertEquals("unavailable", input.json().getString("state"));
        input.count = 0;
        assertEquals("empty", input.json().getString("state"));
        ByteBuffer b = ByteBuffer.wrap(new byte[] {1, 0, -1, -16, 0, 1});
        b.position(1).limit(5);
        input.count = 4;
        input.add(238, -1, b);
        input.add(255, 45, b.asReadOnlyBuffer());
        input.add(238, -1, ByteBuffer.allocate(0));
        input.add(9, -1, ByteBuffer.allocate(511));
        b.put(1, (byte) 3);
        assertEquals(1, b.position());
        JSONObject fields = input.json();
        assertEquals("retained", fields.getString("state"));
        assertEquals("00fff000", fields.getJSONArray("fields").getJSONObject(0).getString("hex"));
        assertEquals(
                1022, fields.getJSONArray("fields").getJSONObject(3).getString("hex").length());
        JSONObject row = new JSONObject().put("src", "Android Wi-Fi").put("wifi_elements", fields);
        assertTrue(BroadcastFields.describe(row).contains("ID 255 · ext 45 · 4 bytes"));
        assertTrue(BroadcastFields.describe(row).contains("#3 · ID 238 · 0 bytes"));
        assertFalse(
                AnalysisExport.safe(row, AnalysisExport.PRIVATE).toString().contains("00fff000"));
        assertTrue(
                AnalysisExport.safe(row, AnalysisExport.PRIVATE | AnalysisExport.ORIGINALS)
                        .toString()
                        .contains("00fff000"));
        input.count++;
        input.unavailable(7);
        assertEquals("partial", input.json().getString("state"));
    }

    @Test
    public void nameKnownFieldsWithoutInventingChannelActivity() {
        assertEquals(
                "AP channel report · operating class 81 · listed channels 1, 6, 11 · advertised only",
                BroadcastFields.meaning(51, -1, "5101060b"));
        assertEquals("Incomplete AP channel report", BroadcastFields.meaning(51, -1, "51"));
        assertEquals("HE capabilities", BroadcastFields.meaning(255, 35, "0000"));
        assertEquals("EHT operation", BroadcastFields.meaning(255, 106, ""));
        assertEquals("Unrecognized extension", BroadcastFields.meaning(255, 254, "0354"));
    }

    @Test
    public void preserveTailPaddingAndLongAdvertisingData() throws Exception {
        byte[] raw = new byte[1701];
        raw[0] = 2;
        raw[1] = (byte) 0xee;
        raw[2] = 7;
        raw[1700] = (byte) 0xab;
        JSONObject m = new JSONObject();
        BroadcastFields.advertisement(m, raw, true);
        assertEquals(3402, m.getString("raw_hex").length());
        assertTrue(m.getString("raw_hex").endsWith("ab"));
        JSONObject row = new JSONObject().put("src", "Bluetooth LE").put("metadata", m);
        String text = BroadcastFields.describe(row);
        assertTrue(text.contains("type 0xEE"));
        assertTrue(text.contains("terminator and remainder"));
        assertTrue(text.endsWith("ab"));
        JSONObject temp = new JSONObject();
        BroadcastFields.advertisement(temp, raw, false);
        assertFalse(temp.has("raw_hex"));
        m = new JSONObject().put("data_status", 2);
        BroadcastFields.advertisement(m, new byte[] {4, 1, 2}, true);
        assertTrue(m.getBoolean("malformed_ad"));
        assertEquals("040102", m.getString("raw_hex"));
        String problem = BroadcastFields.describe(row.put("metadata", m));
        assertTrue(problem.contains("controller"));
        assertTrue(problem.contains("incomplete"));
    }

    @Test
    public void packetOnlyKeepsApprovedRadioMetadata() throws Exception {
        byte[] sample = {18, 11, 72, (byte) 0x81, 0, 34, 4, 1, 2, 3, 4, 72, 2};
        JSONObject r = MeshWire.parse(sample).packet;
        assertEquals(2, r.getInt("hop_limit"));
        JSONArray fields = r.getJSONArray("wire_fields");
        assertEquals(2, fields.length());
        assertEquals("488100", fields.getJSONObject(0).getString("hex"));
        assertEquals(9, fields.getJSONObject(1).getInt("offset"));
        assertEquals(1, r.getInt("excluded_fields"));
        assertFalse(r.toString().contains("01020304"));
        assertFalse(AnalysisExport.safe(r, 0).has("wire_fields"));
    }
}
