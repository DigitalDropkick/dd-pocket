package com.digitaldropkick.pocket;

import java.util.*;
import org.json.*;

/** Pairwise evidence within one selected run. No cross-session identity assignment. */
final class SignalComparison {
    static Map<Long,Double> bins(Isolation.Series s,long end) {
        Map<Long,List<Double>> groups=new HashMap<>();
        s.points.headMap(end,false).forEach((t,v)->groups.computeIfAbsent(t/10000,k->new ArrayList<>()).addAll(v));
        Map<Long,Double> result=new HashMap<>();
        groups.forEach((k,v)->result.put(k,Advertisement.median(v)));
        return result;
    }
    static class Correlation {
        int n;
        double r;
        Correlation(Isolation.Series a,Isolation.Series b,long end) {
            Map<Long,Double> x=bins(a,end),y=bins(b,end);
            double sx=0,sy=0,xx=0,yy=0,xy=0;
            for(long k:x.keySet()) if(y.containsKey(k)) {
                double u=x.get(k),v=y.get(k);
                n++; sx+=u; sy+=v; xx+=u*u; yy+=v*v; xy+=u*v;
            }
            double denom=Math.sqrt((n*xx-sx*sx)*(n*yy-sy*sy));
            r=n<3||!(denom>0)?Double.NaN:(n*xy-sx*sy)/denom;
        }
        public String toString(){
            return "n="+n+" · "+(Double.isFinite(r)?String.format(Locale.ROOT,"r=%.3f",r):"insufficient variation or bins");
        }
    }

    static String compare(Isolation.Series a,Isolation.Series b,JSONArray marks,long cutoff){
        if(a.points.isEmpty()||b.points.isEmpty())return "Missing measurements";
        if(a.points.firstKey()>b.points.firstKey()){Isolation.Series swap=a;a=b;b=swap;}
        long last=a.points.lastKey(),first=b.points.firstKey(),gap=first-last;
        boolean overlap=gap<=0;
        double diff=Math.abs(a.median(Math.max(0,last-30000),last+1)-b.median(first,first+30000));
        boolean same=!Collections.disjoint(a.formats,b.formats);
        Correlation all=new Correlation(a,b,Long.MAX_VALUE);
        int together=0,contrary=0;
        for(int i=1;marks!=null && i+1<marks.length();i++){
            JSONObject m=marks.optJSONObject(i);
            if(!m.optString("label").endsWith(" · moved away"))continue;
            long lo=marks.optJSONObject(i-1).optLong("at"),mid=m.optLong("at"),hi=marks.optJSONObject(i+1).optLong("at");
            if(lo>=mid||mid>=hi)continue;
            double x=a.median(mid,hi)-a.median(lo,mid),y=b.median(mid,hi)-b.median(lo,mid);
            if(!Double.isFinite(x+y))continue;
            if(x<=-6 && y<=-6)together++;
            else if(Math.abs(x-y)>=6)contrary++;
        }
        int score=overlap?(all.n>=6 && all.r>=.8?2:0)+Math.min(1,together)-contrary:
                (gap<=10000?1:0)+(same?1:0)+(diff<=6?1:0);
        String confidence=score>=2?"moderate":"low";
        return (overlap?"Simultaneous transmissions · rotation contradicted":
                "Successive streams · possible rotation")+"\n"+confidence+" support · "+Math.max(0,score)+"/3"
                +"\n"+(overlap?"Overlap "+(Math.min(last,b.points.lastKey())-first):"Gap "+gap)+" ms"
                +"\nPublic formats "+a.formats+" / "+b.formats+(same?" · shared":" · different or missing")
                +(overlap?"":String.format(Locale.ROOT,"\nBoundary median difference %.1f dB",diff))
                +"\nShared 10 s median bins · whole run "+all
                +"\nPre-move "+(cutoff>0?new Correlation(a,b,cutoff):"no marker")
                +"\nAway phases with both falling ≥6 dB: "+together+" · divergent: "+contrary
                +"\nCo-movement, receiver motion and common formats can resemble continuity. No identity inferred.";
    }
}
