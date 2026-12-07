package com.digitaldropkick.pocket;

import android.content.*;
import android.database.*;
import android.database.sqlite.SQLiteDatabase;
import java.util.*;
import org.json.*;

/** Session ownership is explicit even if independent recordings overlap in wall time. */
final class CycleCoverage {
    static String key(String run,String sid){return "coverage-owner/"+run+"/"+sid;}
    static void link(RfLedger db,String run,String sid,String source)throws JSONException{
        if(run.isEmpty()||sid.isEmpty())return;
        db.receipt(key(run,sid),new JSONObject().put("source",source));
    }
    static final class Evidence {
        long rows,last;int identities;
        String text(){return rows==0?"No saved measurements in this cycle":rows+" measured rows · "+identities+" identities · last "+java.text.DateFormat.getTimeInstance().format(new Date(last));}
    }
    static Map<String,Evidence> read(SQLiteDatabase db,String run,long start,long end){
        Map<String,Evidence> results=new LinkedHashMap<>();
        for(String src:ReceiverChart.SOURCES)results.put(src,new Evidence());
        String[] bind={"coverage-owner/"+run+"/",String.valueOf(start),String.valueOf(end)};
        // Half-open boundaries count each reading in one and only one cycle.
        try(Cursor c=db.rawQuery("SELECT o.src,count(*),count(DISTINCT o.radio_addr),max(o.t) FROM observation o JOIN receipt r ON r.name=?1||o.sid WHERE o.t>=?2 AND o.t<?3 AND o.category IN "+ObservationWindow.MEASURED+" GROUP BY o.src",bind)){
            while(c.moveToNext()){
                Evidence v=results.get(c.getString(0));if(v==null)continue;
                v.rows=c.getLong(1);v.identities=c.getInt(2);v.last=c.getLong(3);
            }
        }
        Evidence gps=new Evidence();results.put("Receiver GPS",gps);
        try(Cursor c=db.rawQuery("SELECT count(*),max(e.t) FROM session_event e JOIN receipt r ON r.name=?1||e.sid WHERE e.kind='fix' AND e.t>=?2 AND e.t<?3",bind)){
            if(c.moveToFirst()){gps.rows=c.getLong(0);gps.last=c.getLong(1);}
        }
        return results;
    }
}
