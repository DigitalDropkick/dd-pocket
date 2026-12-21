package com.digitaldropkick.pocket;

import java.util.*;
import org.json.JSONObject;

/** Measurement-time only. A callback supplies screen context, never a second RF sample. */
final class SignalTrend {
    static final int[] WINDOWS = {10,30,60,120,180};
    static final long SPAN = 360000;
    static final int CAP = 4096;
    static final String UNKNOWN = "unreported";
    final long end;
    final int seconds;
    final List<Point> points = new ArrayList<>();
    final List<Mark> marks = new ArrayList<>();
    final List<Double> rolling = new ArrayList<>();
    final List<Integer> breaks = new ArrayList<>();
    final String source;
    int ignored, duplicates, conflicts, missing, clockChanges;
    boolean limited;
    long maxGap;
    double change = Double.NaN;
    Stats recent, total;

    static final class Point {
        final long t;
        final int dbm;
        final String screen;
        Point(JSONObject o) {
            t = o.optLong("at");
            dbm = o.optInt("rssi");
            screen = "callback".equals(o.optString("screen_state_basis")) && o.optLong("callback_ms")>0
                    && o.opt("screen_off") instanceof Boolean
                    ? o.optBoolean("screen_off")?"off":"on" : "unavailable";
        }
    }

    static final class Mark {
        final long t;
        final String label;
        final boolean gap;
        Mark(long t,String label,boolean gap) { this.t=t;this.label=label;this.gap=gap; }
    }

    static boolean supported(String src) {
        return RfEvidence.BLE.equals(src) || RfEvidence.WIFI.equals(src)
                || RfEvidence.NATIVE.equals(src) || PhoneBluetooth.CLASSIC.equals(src);
    }

    static boolean fresh(JSONObject o) {
        String src = o.optString("src"), k = o.optString("class");
        double v = o.optDouble("rssi",Double.NaN);
        return o.optLong("at")>0 && o.opt("rssi") instanceof Number && Double.isFinite(v)
                && v == Math.rint(v) && RfEvidence.signal(src,v)
                && (RfEvidence.BLE.equals(src) && k.equals("advertisement")
                || PhoneBluetooth.CLASSIC.equals(src) && k.equals("classic_response")
                || (RfEvidence.WIFI.equals(src) && k.equals("platform_update")
                    || RfEvidence.NATIVE.equals(src) && k.equals("beacon"))
                    && WifiRoles.accessPoint(o) && v > -127 && v < 0);
    }

    static String mode(JSONObject o) {
        String src=o.optString("src");
        if (RfEvidence.WIFI.equals(src)) return "managed";
        if (RfEvidence.NATIVE.equals(src)) return "native";
        if (PhoneBluetooth.CLASSIC.equals(src)) return "inquiry";
        String v=o.optString("ble_request");
        return v.equals("balanced") || v.equals("low_power") ? v : UNKNOWN;
    }

    static String band(JSONObject o) {
        String src=o.optString("src");int mhz=o.optInt("mhz");
        if (RfEvidence.BLE.equals(src) || PhoneBluetooth.CLASSIC.equals(src)) return "2.4 GHz";
        if (mhz >= 2400 && mhz <= 2500) return "2.4 GHz";
        if (mhz >= 4900 && mhz < 5925) return "5 GHz";
        if (mhz >= 5925 && mhz <= 7125) return "6 GHz";
        return UNKNOWN;
    }

    static boolean same(JSONObject a, JSONObject b) {
        return a.optString("src").equals(b.optString("src"))
            && !a.optString("addr").isEmpty() && a.optString("addr").equalsIgnoreCase(b.optString("addr"))
            && a.optString("session").equals(b.optString("session"))
            && SignalHistory.receiver(a).equals(SignalHistory.receiver(b))
            && band(a).equals(band(b)) && mode(a).equals(mode(b));
    }

    /** Rank quartiles of ordered observations. Median is the average of the two central values. */
    static final class Stats {
        int n, occupied;
        long first,last;
        long gap;
        double median=Double.NaN, lo=Double.NaN, hi=Double.NaN;
        int min,max;
        Stats(List<Point> pts,long start,long end) {
            List<Double> values=new ArrayList<>();
            long previous=start,sec=-1;
            for (Point p:pts) {
                if (p.t<=start || p.t>end) continue;
                if (first==0) first=p.t;
                last=p.t;
                values.add((double)p.dbm);
                if (sec!=p.t/1000) {occupied++;sec=p.t/1000;}
                gap=Math.max(gap,p.t-previous);previous=p.t;
            }
            gap=Math.max(gap,end-previous);
            n=values.size();
            if (n==0) return;
            Collections.sort(values);
            min=values.get(0).intValue();max=values.get(n-1).intValue();
            median=(values.get((n-1)/2)+values.get(n/2))/2;
            lo=values.get((n-1)/4);hi=values.get((3*n)/4);
        }
        boolean enough() { return n>=3 && occupied>=3; }
        String text() {
            return n+" samples · "+occupied+" occupied seconds"
                    + (n>0?"\nMedian "+fmt(median)+" dBm · IQR "+fmt(hi-lo)+" dB · "+min+" to "+max+" dBm":"");
        }
    }

    static String fmt(double v) { return String.format(Locale.US,"%.1f",v); }

    private static int rank(int[] bins, int position) {
        for (int i=0;i<bins.length;i++) if ((position-=bins[i])<0) return i-160;
        throw new IllegalStateException("Unexpected signal histogram");
    }

    boolean blocked(long a,long b) {
        for (Mark mark:marks) if (mark.gap && a<mark.t && mark.t<=b) return true;
        return false;
    }

    SignalTrend(JSONObject selected, List<JSONObject> rows, long end, int seconds, List<Mark> context) {
        if (Arrays.binarySearch(WINDOWS,seconds)<0) throw new IllegalArgumentException("Unknown trend window");
        this.end=end; this.seconds=seconds;source=selected.optString("src");
        marks.addAll(context);
        long width=seconds*1000L, silence=Math.min(width,RfEvidence.freshFor(source));
        TreeMap<Long,Point> ordered=new TreeMap<>();
        Set<Long> ambiguous=new HashSet<>();
        for (JSONObject row:rows) {
            long t=row.optLong("at");
            if (t<=end-SPAN || t>end || !same(selected,row)) continue;
            if (!fresh(row)) {
                ignored++;
                if ("platform_cache".equals(row.optString("class"))) marks.add(new Mark(t,"Stale framework result",false));
                continue;
            }
            if (row.has("wall_change_ms")) {
                clockChanges++;marks.add(new Mark(t,"Clock change",true));continue;
            }
            Point point = new Point(row);
            Point prior = ordered.putIfAbsent(t,point);
            if (prior != null) {
                if (prior.dbm!=point.dbm) ambiguous.add(t);
                else duplicates++;
            }
        }
        for (Long t:ambiguous) {ordered.remove(t);marks.add(new Mark(t,"Conflicting samples",true));}
        conflicts=ambiguous.size();
        points.addAll(ordered.values());
        marks.sort(Comparator.comparingLong(m -> m.t));
        int[] bins=new int[287];
        int left=0, occupied=0;
        long previous=0, lastBreak=end-SPAN;
        for (int i=0;i<points.size();i++) {
            Point p=points.get(i);
            if (previous!=0) maxGap=Math.max(maxGap,p.t-previous);
            if (previous!=0 && (p.t-previous>silence || blocked(previous,p.t))) {
                breaks.add(i);left=i;occupied=0;Arrays.fill(bins,0);lastBreak=p.t-1;
            }
            while (left<i && points.get(left).t<=p.t-width) {
                Point old=points.get(left++);
                bins[old.dbm+160]--;
                if (left==i || points.get(left).t/1000!=old.t/1000) occupied--;
            }
            if (i==left || p.t/1000!=previous/1000) occupied++;
            bins[p.dbm+160]++;
            int n=i-left+1;
            rolling.add(occupied>=3 ? (rank(bins,(n-1)/2)+rank(bins,n/2))/2.0 : Double.NaN);
            previous=p.t;
        }
        total = new Stats(points,end-SPAN,end);
        recent = new Stats(points,Math.max(lastBreak,end-width),end);
        Stats next=null;
        for (long upper=end;upper-width>=end-SPAN;upper-=width) {
            Stats block=new Stats(points,upper-width,upper);
            if (!block.enough() || block.gap>silence || blocked(upper-width,upper)) {
                missing++;next=null;continue;
            }
            if (next!=null && next.first-block.last<=silence) {
                double diff=next.median-block.median;
                if (!Double.isFinite(change) || Math.abs(diff)>Math.abs(change)) change=diff;
            }
            next=block;
        }
    }

    Point latest() { return points.isEmpty()?null:points.get(points.size()-1); }

    String summary(long now) {
        Point p=latest();
        if (p==null) return "No fresh measurements in this selection · coverage gap"
                +(ignored>0?" · "+ignored+" excluded":"");
        boolean stale=end-p.t>Math.min(1000L*seconds,RfEvidence.freshFor(source)) || blocked(p.t,end);
        return "Last raw "+p.dbm+" dBm · "+ReviewLog.age(p.t,now)
                + (RfEvidence.BLE.equals(source)?" · screen at callback "+p.screen:"")
                + "\n"+seconds+" s · "+recent.text()
                + (stale?"\nCoverage gap · current signal unavailable":!recent.enough()?
                    "\nRolling trend pending · need 3 occupied seconds":"")
                + "\nStrongest change between adjacent "+seconds+" s windows · "
                +(!Double.isFinite(change)?"insufficient coverage":change==0?"unchanged":
                    fmt(Math.abs(change))+" dB "+(change>0?"stronger":"weaker"))
                +"\n"+breaks.size()+" breaks · "+ignored+" excluded · "+conflicts+" conflicts"
                + (limited?" · limited history":"");
    }
}
