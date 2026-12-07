package com.digitaldropkick.pocket;

import android.content.*;
import android.database.*;
import android.database.sqlite.SQLiteDatabase;
import android.location.*;
import android.os.SystemClock;
import java.util.*;
import org.json.*;

/** Owner-defined footprints describe the receiving instrument only. Stored privately outside exports. */
final class ReceiverPlace {
    static final long MAX_FIX_AGE = 15000;
    enum Match { INSIDE, EDGE, OUTSIDE, NO_FIX }
    final String name;
    final double lat, lon, radius, centreError;
    ReceiverPlace(String name,double lat,double lon,double radius,double centreError) {
        this.name=name;this.lat=lat;this.lon=lon;this.radius=radius;this.centreError=centreError;
        if (name.isEmpty() || name.length()>64 || !Double.isFinite(lat) || Math.abs(lat)>90
                || !Double.isFinite(lon) || Math.abs(lon)>180 || !Double.isFinite(radius)
                || radius<10 || radius>1000 || !Double.isFinite(centreError) || centreError<0)
            throw new IllegalArgumentException("Invalid receiver footprint");
    }
    static SharedPreferences prefs(Context c) {return c.getSharedPreferences("receiver-places",0);}
    static ReceiverPlace forSite(Context c,String site) {
        ReceiverPlace found=null;
        for(String name:names(c)) {
            if(!name.equalsIgnoreCase(site)) continue;
            if(found!=null) return null;
            found=read(c,name);
        }
        return found;
    }
    void save(Context c) throws JSONException {
        prefs(c).edit().putString("place/"+name,new JSONObject().put("lat",lat).put("lon",lon)
                .put("radius",radius).put("error",centreError).toString()).putString("selected",name).apply();
    }
    static ReceiverPlace read(Context c,String name) {
        try {
            JSONObject v=new JSONObject(prefs(c).getString("place/"+name,""));
            return new ReceiverPlace(name,v.getDouble("lat"),v.getDouble("lon"),v.getDouble("radius"),v.getDouble("error"));
        } catch (JSONException | IllegalArgumentException missing) {return null;}
    }
    static ReceiverPlace selected(Context c) {return read(c,prefs(c).getString("selected",""));}
    static List<String> names(Context c) {
        List<String> names=new ArrayList<>();
        for(String k:prefs(c).getAll().keySet()) if(k.startsWith("place/")) names.add(k.substring(6));
        Collections.sort(names,String.CASE_INSENSITIVE_ORDER);return names;
    }
    static Location lastGPS(Context c) {
        try {
            LocationManager m=c.getSystemService(LocationManager.class);
            if (m==null || !m.isProviderEnabled(LocationManager.GPS_PROVIDER)) return null;
            Location l=m.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            if(l==null || l.isMock() || !LocationManager.GPS_PROVIDER.equals(l.getProvider()) || !l.hasAccuracy())return null;
            long age=SystemClock.elapsedRealtime()-l.getElapsedRealtimeNanos()/1000000;
            return age>=0 && age<=MAX_FIX_AGE ? l:null;
        } catch(SecurityException | IllegalArgumentException e){return null;}
    }
    private double distance(double latitude,double longitude) {
        double a=Math.pow(Math.sin(Math.toRadians(latitude-lat)/2),2)
                + Math.cos(Math.toRadians(lat))*Math.cos(Math.toRadians(latitude))*Math.pow(Math.sin(Math.toRadians(longitude-lon)/2),2);
        return 6371000*2*Math.asin(Math.sqrt(Math.min(1,Math.max(0,a))));
    }
    Match locate(double latitude,double longitude,double error) {
        if (!Double.isFinite(latitude)||Math.abs(latitude)>90||!Double.isFinite(longitude)||Math.abs(longitude)>180||!Double.isFinite(error)||error<0) return Match.NO_FIX;
        double d=distance(latitude,longitude);
        if(d+error+centreError<=radius)return Match.INSIDE;
        return d-error-centreError>radius ? Match.OUTSIDE:Match.EDGE;
    }
    String gateProblem(double latitude,double longitude,double accuracy) {
        Match match=locate(latitude,longitude,accuracy);
        if(match==Match.INSIDE)return "";
        if(match==Match.NO_FIX)return "Waiting for a receiver GPS fix with reported accuracy from the last 15 s";
        String reason=match==Match.EDGE?"GPS uncertainty crosses the footprint":"Receiver is outside the footprint";
        return String.format(Locale.ROOT,"%s · %.1f m from centre · GPS ±%.1f m · centre ±%.1f m · radius %.0f m",
                reason,distance(latitude,longitude),accuracy,centreError,radius);
    }
    String gateProblem(Context c) {
        Location l=lastGPS(c);
        return l==null?gateProblem(Double.NaN,Double.NaN,Double.NaN)
                :gateProblem(l.getLatitude(),l.getLongitude(),l.getAccuracy());
    }
    static final class Count {
        long rows, matched, samples, first, last;
        final Set<String> identities=new HashSet<>();
    }
    static final class Summary {
        final Map<String,Count> sources=new LinkedHashMap<>();
        final long[] outcomes=new long[Match.values().length];
        long fixes, unproven;
        Summary(){for(String src:RfEvidence.SOURCES)sources.put(src,new Count());}
    }
    Summary summarize(SQLiteDatabase sql,long since,long until) throws JSONException {
        String[] bounds={String.valueOf(since),String.valueOf(until)};
        String fixSql="SELECT e.t,e.row FROM session_event e JOIN receiver_run r ON r.id=e.sid WHERE e.kind='fix' AND e.t BETWEEN ? AND ? ORDER BY e.t,e.seq";
        String obsSql="SELECT o.src,o.radio_addr,o.t,o.row,CASE WHEN f.id IS NOT NULL OR r.id IS NOT NULL THEN 1 ELSE 0 END FROM observation o LEFT JOIN field_run f ON f.id=o.sid LEFT JOIN receiver_run r ON r.id=o.sid WHERE o.t BETWEEN ? AND ? AND o.category IN "+ObservationWindow.MEASURED+" ORDER BY o.t,o.rowid";
        Summary summary=new Summary();
        try(Cursor fixes=sql.rawQuery(fixSql,new String[]{String.valueOf(since-MAX_FIX_AGE),bounds[1]});
            Cursor rows=sql.rawQuery(obsSql,bounds)){
            boolean next=fixes.moveToFirst();
            long fixTime=0; Match current=Match.NO_FIX;
            while(rows.moveToNext()){
                if(Thread.currentThread().isInterrupted())throw new android.os.OperationCanceledException();
                String src=rows.getString(0); long t=rows.getLong(2);
                while(next && fixes.getLong(0)<=t){
                    JSONObject fix=new JSONObject(fixes.getString(1)); long ft=RfEvidence.ms(fix,"time");
                    if(RfEvidence.validFix(fix) && ft==fixes.getLong(0)){
                        current=locate(fix.getDouble("lat"),fix.getDouble("lon"),fix.getDouble("accuracy_m"));
                        fixTime=ft;summary.fixes++;
                    }
                    next=fixes.moveToNext();
                }
                Count counter=summary.sources.get(src);
                if(counter==null)continue;
                counter.rows++;
                JSONObject row=new JSONObject(rows.getString(3));
                boolean nativeJournal=RfEvidence.NATIVE.equals(src) && row.has("raw_ref") && !row.optString("session").isEmpty();
                if(rows.getInt(4)==0 && !nativeJournal){summary.unproven++;continue;}
                Match match=RfEvidence.recent(fixTime,t,MAX_FIX_AGE)?current:Match.NO_FIX;
                summary.outcomes[match.ordinal()]++;
                if(match!=Match.INSIDE)continue;
                counter.matched++;counter.samples+=row.optLong("samples",1);
                counter.identities.add(rows.getString(1));
                if(counter.first==0)counter.first=t;counter.last=t;
            }
        }
        return summary;
    }
}
