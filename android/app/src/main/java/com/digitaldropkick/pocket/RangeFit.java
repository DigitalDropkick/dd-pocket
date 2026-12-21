package com.digitaldropkick.pocket;

import java.util.*;
import org.json.*;

/** Frozen training stops, independent return and intermediate distances, then a changed-orientation challenge.
 * One vote per stop. No population confidence, advertised Tx power or fitted bearing. */
final class RangeFit {
    static final int[] MARKS={1,2,4,8, 8,4,2,1, 3,6, 3,6};
    static final String REVISION="range/1";
    static String phase(int i) {
        return i<4?"Outward":i<8?"Return":i<10?"Independent check":"Changed orientation";
    }
    static String task(int index) {
        return index<MARKS.length ? phase(index)+" · "+MARKS[index]+" m ("+fmt(MARKS[index]*3.28084)+" ft)"
                : "Trial complete";
    }
    static String fmt(double d) { return SignalTrend.fmt(d); }

    final double[] y=new double[4], low=new double[4], high=new double[4];
    double slope,intercept;
    String reason="";
    final List<JSONObject> stops;
    final Score empirical=new Score(),log=new Score(),rotated=new Score();
    double narrowest=Double.POSITIVE_INFINITY;
    long date;

    static final class Score {
        final List<Double> errors=new ArrayList<>();
        int covered,tests;
        void test(double truth,Interval prediction) {
            tests++;
            if (prediction==null) return;
            errors.add(Math.abs(prediction.center-truth));
            if (truth>=prediction.from && truth<=prediction.to) covered++;
        }
        double error() {
            return errors.isEmpty()?Double.NaN:Advertisement.median(new ArrayList<>(errors));
        }
        String text() {
            return "n="+tests+" · "+errors.size()+" estimates · median absolute error "
                    +(errors.isEmpty()?"unavailable":fmt(error())+" m")
                    +" · covered "+covered+"/"+tests;
        }
        boolean acceptable() {
            return tests==6 && errors.size()==tests && covered>=5 && error()<=1.0;
        }
    }

    static final class Interval {
        final double center,from,to;
        Interval(double center,double from,double to) {
            this.center=center;this.from=from;this.to=to;
        }
        String display() {
            // Round outward. Intervals describe observed bands, never a probability.
            return String.format(Locale.US,"%.1f–%.1f m · %.1f–%.1f ft",
                    Math.floor(from*10)/10,Math.ceil(to*10)/10,
                    Math.floor(from*32.8084)/10,Math.ceil(to*32.8084)/10);
        }
    }

    RangeFit(List<JSONObject> records) {
        stops=new ArrayList<>();
        for (JSONObject item:records) if ("stop".equals(item.optString("event"))) stops.add(item);
        long prior=0;
        for (int i=0;i<stops.size();i++) {
            JSONObject x=stops.get(i);
            long a=x.optLong("started"),b=x.optLong("ended");
            int duration=x.optInt("duration_s");
            if (i>=MARKS.length || x.optInt("index",-1)!=i || x.optInt("metres")!=MARKS[i]
                    || a<=0 || a<prior || b-a!=duration*1000L
                    || !(duration>=45 && duration<=60 || duration==480)
                    || x.optInt("n")<6 || x.optInt("occupied")<6 || x.optInt("n")<x.optInt("occupied")
                    || x.optLong("gap_ms",-1)<0 || x.optLong("gap_ms")>(duration==480?90000:20000)
                    || !x.optBoolean("clean")) { reason="Incomplete or overlapping stops";return; }
            double r=x.optDouble("median"),lo=x.optDouble("q1"),hi=x.optDouble("q3");
            if (!(lo>=-127 && hi<0 && lo<=r && r<=hi && hi-lo<=8)) { reason="Unstable stop";return; }
            if (i<4) {
                y[i]=r;
                low[i]=Math.min(lo,r-1);
                high[i]=Math.max(hi,r+1);
                if (i>0) {
                    narrowest=Math.min(narrowest,y[i-1]-y[i]);
                    if (high[i]>=low[i-1]) { reason="Overlapping or reversed training bands";return; }
                }
            }
            prior=b;
            if (i==9) date=b;
        }
        if (stops.size()<4) {reason="Need four measured training stops";return;}
        // RSSI = intercept + slope * log2(metres). Distances are 1, 2, 4 and 8 m.
        slope=(-1.5*y[0]-.5*y[1]+.5*y[2]+1.5*y[3])/5;
        intercept=(y[0]+y[1]+y[2]+y[3])/4-1.5*slope;
        for (int i=4;i<stops.size();i++) {
            JSONObject s=stops.get(i);
            double r=s.optDouble("median"), spread=s.optDouble("q3")-s.optDouble("q1");
            if (i<10) {
                empirical.test(MARKS[i],interval(r,spread,false));
                log.test(MARKS[i],interval(r,spread,true));
            } else {
                rotated.test(MARKS[i],interval(r,spread,useLog()));
            }
        }
        if (stops.size()<10) reason="Need the separate return and 3/6 m checks";
        else if (!empirical.acceptable() && !log.acceptable()) reason="Independent checks did not pass";
    }

    // Pick empirical bands if both pass. No tuning on held-out observations.
    boolean useLog() { return !empirical.acceptable() && log.acceptable(); }

    private Interval interval(double r,double spread,boolean distanceFit) {
        if (!(r<=stops.get(0).optDouble("q3") && r>=stops.get(3).optDouble("q1") && spread>=0 && spread<narrowest && spread<=8)) return null;
        double value;
        if (distanceFit) {
            value = Math.pow(2,(r-intercept)/slope);
        } else {
            int k=0;
            while (k<3 && r<(y[k]+y[k+1])/2) k++;
            value=MARKS[k];
        }
        // Bound by adjacent measured marks. Log estimates use adjacent octaves on the fit.
        double a,b;
        if (distanceFit) {
            a=Math.max(1,value/Math.sqrt(2));b=Math.min(8,value*Math.sqrt(2));
        } else {
            a=Math.max(1,value*.75);b=Math.min(8,value*1.5);
        }
        return a>=b || value<1 || value>8 ? null : new Interval(value,a,b);
    }

    String report() {
        return "Empirical bands · "+empirical.text()+"\nLog-distance fit · "+log.text()
                +"\nChanged orientation · "+rotated.text()+" · separate test only"
                +"\n"+(reason.isEmpty()?(useLog()?"Log fit":"Empirical bands")+" passed for original orientation":reason)
                +". Coverage describes these tests only.";
    }

    String estimate(SignalTrend trend,long at) {
        String why=reason;
        if (why.isEmpty() && (date<=0 || date>at)) why="Calibration postdates this measurement";
        if (why.isEmpty() && (trend.limited || trend.conflicts>0 || trend.clockChanges>0))
            why="Limited or conflicting history";
        if (why.isEmpty() && (!trend.recent.enough() || trend.latest()==null
                || at-trend.latest().t>Math.min(RfEvidence.freshFor(trend.source),trend.seconds*1000L)
                || trend.blocked(at-trend.seconds*1000L,at))) why="Too few recent uninterrupted measurements";
        if (why.isEmpty()) {
            Interval interval=interval(trend.recent.median,trend.recent.hi-trend.recent.lo,useLog());
            if (interval!=null) return interval.display()+" · calibrated "+WifiRoles.stamp(date);
            why="Outside the measured span or conflicting signal";
        }
        return "Range unavailable · "+why;
    }
}
