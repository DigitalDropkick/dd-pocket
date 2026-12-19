package com.digitaldropkick.pocket;

import java.util.*;
import org.json.*;

/** Half-open intervals in measurement milliseconds. Never fill a gap. */
final class Isolation {
    static class Series {
        final TreeMap<Long,List<Double>> points=new TreeMap<>();
        final Set<String> formats=new TreeSet<>();
        void add(long t,double rssi) {
            if(Double.isFinite(rssi)) points.computeIfAbsent(t,k->new ArrayList<>()).add(rssi);
        }
        List<Double> samples(long start,long end) {
            List<Double> values=new ArrayList<>();
            for(List<Double> group:points.subMap(start,true,end,false).values()) values.addAll(group);
            return values;
        }
        double median(long start,long end) { return Advertisement.median(samples(start,end)); }
    }

    static String phase(int n,JSONArray items) {
        if(n==0) return "Baseline";
        if(n>items.length()*2) return "End";
        return items.optString((n-1)/2)+(n%2==1?" · moved away":" · returned");
    }

    static long interval(int n) { return n==0?120000:60000; }

    static String report(Map<String,Series> all, JSONObject test,long now) throws JSONException {
        JSONArray marks=test.getJSONArray("marks"), refs=test.getJSONArray("references");
        Set<String> fixed=new HashSet<>();
        for(int i=0;i<refs.length();i++) fixed.add(refs.getString(i));
        long start=marks.getJSONObject(0).getLong("at");
        long baseEnd=marks.length()>1?marks.getJSONObject(1).getLong("at"):now;
        StringBuilder out=new StringBuilder("Saved BLE · dBm · spread min…max · change from baseline\n");
        for(int i=0;i<marks.length();i++) {
            JSONObject marker=marks.getJSONObject(i);
            long lo=marker.getLong("at"), hi=i+1<marks.length()?marks.getJSONObject(i+1).getLong("at"):now;
            out.append("\n").append(new Date(lo)).append(" · ").append(marker.getString("label")).append("\n");
            if(marker.optBoolean("end")) break;
            if(hi<=lo || baseEnd<=start) {out.append("Invalid or stale time interval\n");continue;}
            int shifted=0,usable=0;
            List<String> order=new ArrayList<>(fixed);
            for(String a:all.keySet()) if(!fixed.contains(a)) order.add(a);
            for(String a:order) {
                boolean ref=fixed.contains(a);
                Series series=all.getOrDefault(a,new Series());
                List<Double> v=series.samples(lo,hi);
                out.append(ref?"Fixed · ":"").append(a).append("  n=").append(v.size());
                if(v.isEmpty()){out.append(" · missing\n");continue;}
                double m=Advertisement.median(v), delta=m-series.median(start,baseEnd);
                long lag=hi-series.points.lowerKey(hi);
                boolean stale=lag>RfEvidence.FRESH;
                out.append(" · ").append(m).append(" [").append(Collections.min(v)).append("…")
                        .append(Collections.max(v)).append("] · ")
                        .append(Double.isFinite(delta)?String.format(Locale.ROOT,"%+.1f dB",delta):"no baseline")
                        .append(" · ").append(lag/1000).append("s before phase end").append(stale?" · stale":"").append("\n");
                if(ref && !stale && Double.isFinite(delta)) {
                    usable++;
                    if(Math.abs(delta)>=6) shifted++;
                }
            }
            if(usable<fixed.size()) out.append("Reference coverage incomplete\n");
            if(shifted>0) out.append(shifted>=2?"Simultaneous reference changes":"Reference changed")
                    .append(" · ").append(shifted).append("/").append(usable).append(" shifted ≥6 dB · check receiver motion\n");
        }
        return out.toString();
    }
}
