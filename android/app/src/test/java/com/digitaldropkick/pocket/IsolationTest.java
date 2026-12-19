package com.digitaldropkick.pocket;

import static org.junit.Assert.*;
import java.util.*;
import org.json.*;
import org.junit.Test;

public class IsolationTest {
    @Test public void fields() throws Exception {
        String beats="0719011020"+"00".repeat(22);
        assertTrue(AppleFields.parse(beats).contains("0x2010 · likely Beats Flex"));
        assertFalse(AppleFields.parse(beats.replace("1020","2010")).contains("Flex"));
        String many=AppleFields.parse("100200001202abcdff00");
        assertTrue(many.contains("Nearby Info") && many.contains("short") && many.contains("Unknown format"));
        assertTrue(AppleFields.parse("1219"+"aa".repeat(25)).contains("long"));
        assertTrue(AppleFields.parse("1203abcdef").contains("Unknown length"));
        assertTrue(AppleFields.parse("0719011020").contains("truncated"));
        assertTrue(AppleFields.parse("07").contains("Truncated"));
        assertTrue(AppleFields.parse("xz").contains("Malformed"));
        assertTrue(AppleFields.parse("a").contains("Malformed"));
        assertTrue(AppleFields.parse("").contains("unavailable"));
        JSONObject m=new JSONObject().put("metadata",new JSONObject().put("companies",new JSONArray()
                .put(new JSONObject().put("id",0x4c00).put("hex",beats))));
        assertFalse(AppleFields.describe(m).contains("Flex"));
    }
    @Test public void expiration() {
        assertEquals(0,Coverage.extension(100,100,30));
        assertEquals(300,Coverage.extension(101,100,900));
        assertEquals(0,Coverage.extension(101,100,3600));
        assertTrue(Coverage.remaining(100,100).contains("TIME UP"));
    }
    @Test public void rotationAndOverlap() {
        Isolation.Series a=new Isolation.Series(),b=new Isolation.Series(),c=new Isolation.Series();
        a.formats.add("0719");b.formats.add("0719");
        for(int i=0;i<10;i++){
            a.add(10000*i,-60+i);
            if(i!=3)c.add(10000*i,-40+i);
            b.add(95000+10000*i,-55+i);
        }
        assertTrue(SignalComparison.compare(a,b,null,0).contains("possible rotation"));
        String together=SignalComparison.compare(a,c,null,50000);
        assertTrue(together.contains("rotation contradicted"));
        assertTrue(together.contains("n=9") && together.contains("n=4"));
        assertTrue(SignalComparison.compare(a,new Isolation.Series(),null,0).contains("Missing"));
    }
    @Test public void references() throws Exception {
        JSONObject test=new JSONObject("{marks:[{at:1,label:baseline},{at:120001,label:away},{at:180001,label:end,end:true}],references:[a,b,c,d,e]}");
        Map<String,Isolation.Series> rows=new TreeMap<>();
        for(String id:Arrays.asList("a","b","c","d")){
            Isolation.Series s=new Isolation.Series();rows.put(id,s);
            s.add(119999,-55);s.add(id.equals("d")?120001:179999,id.equals("c")?-55:-70);
            s.add(180001,-20);
        }
        String report=Isolation.report(rows,test,200000);
        assertTrue(report.contains("Simultaneous reference changes · 2/3"));
        assertTrue(report.contains("missing") && report.contains("stale"));
        assertFalse(report.contains("-20.0"));
    }
}
