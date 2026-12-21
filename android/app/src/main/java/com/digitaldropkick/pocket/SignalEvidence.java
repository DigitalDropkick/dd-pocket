package com.digitaldropkick.pocket;

import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import java.util.*;
import org.json.*;

/** Bounded read paths use the measured timestamp and the same receiver and session. */
final class SignalEvidence {
    static JSONObject latest(SQLiteDatabase db,String src,String address,long until) throws JSONException {
        try (Cursor c=db.rawQuery("SELECT row FROM observation WHERE src=? AND radio_addr=? AND t<=? "
                +"AND category IN "+ObservationWindow.MEASURED+" AND signal IS NOT NULL ORDER BY t DESC LIMIT 128",
                new String[]{src,address,Long.toString(until)})) {
            while(c.moveToNext()) {
                JSONObject row=new JSONObject(c.getString(0));
                if (SignalTrend.fresh(row)) return row;
            }
        }
        return null;
    }

    static String installation(SQLiteDatabase db) {
        return DatabaseUtils.stringForQuery(db,"SELECT id FROM analysis_instance",null);
    }

    static JSONObject selected(SQLiteDatabase db,String src,String key) throws JSONException {
        try (Cursor c=db.rawQuery("SELECT row FROM observation WHERE src=? AND k=?",new String[]{src,key})) {
            return c.moveToFirst()?new JSONObject(c.getString(0)):null;
        }
    }

    static List<JSONObject> rows(SQLiteDatabase db,JSONObject selected,long from,long until) throws JSONException {
        List<JSONObject> rows=new ArrayList<>();
        try (Cursor c=db.rawQuery("SELECT row FROM observation WHERE src=? AND radio_addr=? AND t>=? AND t<? "
                +"AND sid=? ORDER BY t DESC LIMIT "+(SignalTrend.CAP+1),
                new String[]{selected.getString("src"),selected.getString("addr").toUpperCase(Locale.ROOT),
                        Long.toString(from),Long.toString(until),selected.getString("session")})) {
            while(c.moveToNext()) rows.add(new JSONObject(c.getString(0)));
        }
        return rows;
    }

    static SignalTrend.Mark marker(String source,long t,JSONObject event) {
        String detail=event.optString("detail").toLowerCase(Locale.ROOT);
        if ("coverage".equals(event.optString("state")) || "scan_failure".equals(event.optString("state"))) {
            if (detail.contains("classic") && RfEvidence.BLE.equals(source))
                return new SignalTrend.Mark(t,"Classic inquiry boundary",true);
            if (detail.contains("native") && RfEvidence.WIFI.equals(source))
                return new SignalTrend.Mark(t,"Native Wi-Fi reservation boundary",true);
            if (detail.contains("suspend") || detail.contains("error") || detail.contains("paused")
                    || "scan_failure".equals(event.optString("state")))
                return new SignalTrend.Mark(t,"Receiver interruption",true);
        }
        JSONObject motion=event.optJSONObject("receiver_context");
        if (motion!=null && ("variation".equals(motion.optString("motion"))
                || "changed".equals(motion.optString("tilt")) || motion.optBoolean("clock_change")))
            return new SignalTrend.Mark(t,"Receiver motion, tilt or clock change",true);
        if (event.optBoolean("native_reserved"))
            return new SignalTrend.Mark(t,"Native Wi-Fi reserved",RfEvidence.WIFI.equals(source));
        return null;
    }

    static List<SignalTrend.Mark> context(SQLiteDatabase db,JSONObject selected,long from,long until) throws JSONException {
        List<SignalTrend.Mark> marks=new ArrayList<>();
        String sid=selected.getString("session"),src=selected.getString("src");
        // Per-source coverage is authoritative. Health from a concurrent receiver is
        // only context; join it through the recording owner, never just a timestamp.
        try (Cursor c=db.rawQuery("SELECT sid,t,row FROM session_event WHERE sid=? AND kind='receipt' "
                +"AND t>=? AND t<? ORDER BY seq DESC LIMIT 513",
                new String[]{sid,Long.toString(from),Long.toString(until)})) {
            if (c.getCount()>512) marks.add(new SignalTrend.Mark(until-1,"Limited receiver history",true));
            while (c.moveToNext()) {
                SignalTrend.Mark m=marker(src,c.getLong(1),new JSONObject(c.getString(2)));
                if (m!=null) marks.add(m);
            }
        }
        // Health is emitted once per sweep, often on the BLE anchor even for Wi-Fi.
        if (!RfEvidence.BLE.equals(src)) {
            String suffix="/"+sid;
            try (Cursor c=db.rawQuery("SELECT name FROM receipt WHERE name GLOB 'coverage-owner/*'"
                    +" AND substr(name,-length(?))=? LIMIT 2",new String[]{suffix,suffix})) {
                if (c.getCount()==1 && c.moveToFirst()) {
                    String name=c.getString(0),prefix=name.substring(0,name.length()-sid.length());
                    try(Cursor h=db.rawQuery("SELECT t,row FROM session_event WHERE sid IN "
                            +SweepSessions.MEMBERS+" AND sid<>?2 AND kind='receipt' AND t>=?3 AND t<?4 "
                            +"ORDER BY seq DESC LIMIT 513",new String[]{prefix,sid,Long.toString(from),Long.toString(until)})) {
                        if (h.getCount()>512) marks.add(new SignalTrend.Mark(until-1,"Limited receiver history",true));
                        while(h.moveToNext()) {
                            JSONObject v=new JSONObject(h.getString(1));
                            if(!"sweep_health".equals(v.optString("state")))continue;
                            SignalTrend.Mark m=marker(src,h.getLong(0),v);
                            if(m!=null)marks.add(m);
                        }
                    }
                } else if(c.getCount()>1)marks.add(new SignalTrend.Mark(until-1,"Conflicting receiver ownership",true));
            }
        }
        try (Cursor c=db.rawQuery("SELECT ended FROM field_run WHERE id=? AND ended>=? AND ended<?",
                new String[]{sid,Long.toString(from),Long.toString(until)})) {
            if (c.moveToFirst()) marks.add(new SignalTrend.Mark(c.getLong(0),"Receiver stopped",true));
        }
        return marks;
    }

    static SignalTrend series(SQLiteDatabase db,JSONObject selected,long anchor,int seconds) throws JSONException {
        long from=anchor-SignalTrend.SPAN+1,until=anchor+1;
        List<JSONObject> rows=rows(db,selected,from,until);
        SignalTrend t=new SignalTrend(selected,rows,anchor,seconds,context(db,selected,from,until));
        t.limited=rows.size()>SignalTrend.CAP;
        return t;
    }
}
