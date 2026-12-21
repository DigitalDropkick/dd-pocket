package com.digitaldropkick.pocket;

import java.util.*;
import org.json.*;

/** Half-open intervals in measurement milliseconds. Never fill a gap. */
final class Isolation {
    static class Series {
        final TreeMap<Long,List<Double>> points=new TreeMap<>();
        final Set<String> formats=new TreeSet<>();
        final List<long[]> deliveries=new ArrayList<>();
        final List<long[]> context=new ArrayList<>();

        void delivery(long t,JSONObject row) {
            long received=row.optLong("callback_ms",0);
            boolean changed=Math.abs(row.optDouble("wall_change_ms",0))>=2000;
            if(changed || received>t)deliveries.add(new long[]{t,received,changed?1:0});
        }

        void context(JSONObject sample){
            JSONObject c=sample.optJSONObject("receiver_context");
            if(c==null || c.optInt("version")!=1 || !"sweep_health".equals(sample.optString("state")))return;
            long end=sample.optLong("at"),tick=sample.optLong("elapsed_ms",-1);
            long duration=tick-c.optLong("from_elapsed_ms",-1);
            if(end<=0 || tick<0 || c.optLong("through_elapsed_ms",-1)!=tick || duration<=0 || duration>120000)return;
            boolean varied="variation".equals(c.optString("motion")) || "changed".equals(c.optString("tilt"));
            context.add(new long[]{end-duration,end,c.optBoolean("clock_change")?2:varied?1:0});
        }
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

    static final class Window {
        final int count, bins;
        int late;
        boolean clockChange, movement;
        final double median;
        final boolean supported, stale;
        final long lag, maxGap;
        final String summary;

        Window(Series series,long start,long end) {
            List<Double> v=series==null || start>=end ? Collections.emptyList() : series.samples(start,end);
            if(series!=null && start<end){
                for(long[] delivery:series.deliveries){
                    if(delivery[0]<start || delivery[0]>=end)continue;
                    if(delivery[1]>=end)late++;
                    if(delivery[2]!=0)clockChange=true;
                }
                for(long[] c:series.context){
                    if(c[0]>=end || c[1]<=start)continue;
                    if(c[2]==1)movement=true;
                    if(c[2]==2)clockChange=true;
                }
            }
            count=v.size();
            median=Advertisement.median(v);
            if(count==0){
                stale=supported=false;
                lag=maxGap=-1;
                bins=0;
                summary="n=0 · missing";
                return;
            }
            int occupied=0;
            long previous=-1, last=start, largest=0;
            for(long t:series.points.subMap(start,true,end,false).keySet()){
                long b=t/10000;
                if(b!=previous)occupied++;
                previous=b;
                largest=Math.max(largest,t-last);
                last=t;
            }
            bins=occupied;
            lag=end-last;
            maxGap=Math.max(largest,lag);
            stale=lag>RfEvidence.FRESH;
            supported=end-start>=30000 && bins>=3 && maxGap<=RfEvidence.FRESH && !clockChange;
            summary="n="+count+" · "+median+" ["+Collections.min(v)+"…"+Collections.max(v)+"]"
                    +" · "+bins+" occupied 10 s bins · "+lag/1000+"s before phase end"
                    +" · longest gap "+maxGap+" ms"+(stale?" · stale":supported?"":" · limited")
                    +(late==0?"":" · "+late+" delivered after phase")
                    +(clockChange?" · recorder clock changed":"")
                    +(movement?" · receiver variation or tilt in overlapping interval":"");
        }
    }

    static String phase(int n,JSONArray items) {
        if(n==0) return "Baseline";
        if(n>items.length()*2) return "End";
        return items.optString((n-1)/2)+(n%2==1?" · moved away":" · returned");
    }

    static long interval(int n) { return n==0?120000:60000; }

    static String report(Map<String,Series> all, JSONObject test,long now) throws JSONException {
        JSONArray marks=IsolationTimeline.phases(test), refs=test.optJSONArray("references");
        Set<String> fixed=new LinkedHashSet<>();
        for(int i=0;refs!=null && i<refs.length();i++) fixed.add(refs.getString(i));
        long start=marks.getJSONObject(0).getLong("at");
        long baseEnd=marks.length()>1?marks.getJSONObject(1).getLong("at"):now;
        StringBuilder out=new StringBuilder("Saved BLE · raw reading median dBm · spread min…max · change from baseline\n");
        if(test.has("interrupted"))out.append("Interrupted · ").append(test.getString("interrupted")).append("\n");
        JSONArray raw=test.getJSONArray("marks");
        for(int i=0;i<raw.length();i++) {
            JSONObject m=raw.getJSONObject(i);
            if(IsolationTimeline.receiver(m))
                out.append("Receiver moved · ").append(new Date(m.getLong("at")))
                        .append(" · repeat with a fixed receiver\n");
        }
        if(fixed.isEmpty())out.append("No fixed reference selected\n");
        List<String> order=new ArrayList<>(fixed);
        for(String a:all.keySet()) if(!fixed.contains(a)) order.add(a);
        Map<String,Window> baseline=new HashMap<>();
        for(String address:order)baseline.put(address,new Window(all.get(address),start,baseEnd));
        for(int i=0;i<marks.length();i++) {
            JSONObject marker=marks.getJSONObject(i);
            long lo=marker.getLong("at"), hi=i+1<marks.length()?marks.getJSONObject(i+1).getLong("at"):now;
            out.append("\n").append(new Date(lo)).append(" · ").append(marker.getString("label"))
                    .append(" · ").append(IsolationTimeline.basis(marker)).append("\n");
            if(marker.has("planned_at"))
                out.append("Planned ").append(new Date(marker.getLong("planned_at"))).append("\n");
            if(marker.has("cue_at"))
                out.append("Cue requested ").append(new Date(marker.getLong("cue_at"))).append("\n");
            if(marker.optBoolean("end")) break;
            JSONObject next=marks.optJSONObject(i+1);
            if(!IsolationTimeline.confirmed(marker) || next!=null && !next.optBoolean("end") && !IsolationTimeline.confirmed(next))
                out.append("Provisional window · confirm the movements before interpreting changes\n");
            if(hi<=lo || baseEnd<=start) {out.append("Invalid or stale time interval\n");continue;}
            int shifted=0,usable=0,covered=0;
            for(String a:order) {
                boolean ref=fixed.contains(a);
                Window base=baseline.get(a);
                Window w=i==0 ? base : new Window(all.get(a),lo,hi);
                out.append(ref?"Fixed · ":"").append(a).append("  ").append(w.summary);
                double delta=w.median-base.median;
                if(w.count>0)out.append(" · ").append(Double.isFinite(delta)?String.format(Locale.ROOT,"%+.1f dB",delta):"no baseline");
                out.append("\n");
                if(ref && w.supported && base.supported)covered++;
                // Even a sparse, fresh pair warrants a warning. It cannot establish stability.
                if(ref && !w.stale && !base.stale && !w.clockChange && !base.clockChange
                        && Double.isFinite(delta)) {
                    usable++;
                    if(Math.abs(delta)>=6) shifted++;
                }
            }
            if(covered<fixed.size()) out.append("Reference coverage incomplete · ")
                    .append(covered).append("/").append(fixed.size())
                    .append(" supported. Sparse shifts are warnings only.\n");
            if(shifted>0) out.append(shifted>=2?"Simultaneous reference changes":"Reference changed")
                    .append(" · ").append(shifted).append("/").append(usable).append(" shifted ≥6 dB · check receiver motion\n");
        }
        return out.toString();
    }
}
