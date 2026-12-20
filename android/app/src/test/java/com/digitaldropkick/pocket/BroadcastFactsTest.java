package com.digitaldropkick.pocket;

import com.digitaldropkick.radio.BroadcastFacts;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class BroadcastFactsTest {
    private static JSONObject frame(JSONObject meta) throws Exception {
        return new JSONObject().put("src","Bluetooth LE").put("class","advertisement")
                .put("name","Misleading name").put("metadata",meta);
    }

    @Test public void commonVectors() throws Exception {
        JSONArray cases;
        try (InputStream in = getClass().getResourceAsStream("/radio-id.json")) {
            cases = new JSONArray(new String(in.readAllBytes(),StandardCharsets.UTF_8));
        }
        for (int i=0; i<cases.length(); i++) {
            JSONObject c=cases.getJSONObject(i), meta=c.optJSONObject("meta");
            String label=c.getString("test");
            BroadcastFacts f=BroadcastFacts.from(meta == null ? c.getJSONObject("row") : frame(meta));
            JSONObject doc=f.json();
            assertEquals(label,c.getString("state"),f.state());
            if (c.has("title")) assertEquals(label,c.getString("title"),f.title());
            JSONArray hits=doc.getJSONArray("facts"), rules=c.getJSONArray("rules");
            assertEquals(label,rules.length(),hits.length());
            for (int k=0;k<rules.length();k++)
                assertEquals(label,rules.getString(k),hits.getJSONArray(k).getString(0));
            assertFalse(doc.toString().contains("Misleading"));
            assertFalse(f.explain().contains("Private field"));
            if (meta != null && meta.has("raw_hex") && !"malformed".equals(f.state())) {
                byte[] raw=HexFormat.of().parseHex(meta.getString("raw_hex"));
                meta.remove("raw_hex");
                BroadcastFacts live=BroadcastFacts.live(meta,raw);
                assertEquals(label,doc.toString(),live.json().toString());
                meta.put("interpretation",live.json());
                JSONObject tmp=frame(meta).put("session","passive");
                assertEquals(label,doc.toString(),BroadcastFacts.from(tmp).json().toString());
                assertFalse(meta.toString().contains("raw_hex"));
            }
        }
    }

    @Test public void staleTitleIsIgnored() throws Exception {
        JSONObject meta=new JSONObject().put("raw_hex","020106")
                .put("interpretation",new JSONObject().put("title","Beats Flex"));
        assertEquals("BLE flags",BroadcastFacts.from(frame(meta)).title());
        assertEquals("withheld",BroadcastFacts.from(null).state());
        assertNull(BroadcastFacts.projection(new JSONObject().put("v","unverified")));
    }
}
