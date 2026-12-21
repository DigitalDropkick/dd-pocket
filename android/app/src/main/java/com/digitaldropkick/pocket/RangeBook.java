package com.digitaldropkick.pocket;

import android.database.sqlite.SQLiteDatabase;
import org.json.*;
import java.util.*;

/** Explicitly scoped measured placements. Never reads the old single-boundary table. */
final class RangeBook {
    static final String TOPIC="range";
    static final String[] PATHS={"Line of sight","Wall obstructed"};

    static boolean supported(JSONObject row) {
        String source=row.optString("src");
        return SignalTrend.fresh(row) && (RfEvidence.BLE.equals(source) || WifiRoles.accessPoint(row))
                && !SignalTrend.UNKNOWN.equals(SignalTrend.mode(row))
                && !SignalTrend.UNKNOWN.equals(SignalTrend.band(row))
                && SignalHistory.LOCAL.equals(SignalHistory.receiver(row)) && !row.has("wall_change_ms");
    }

    static JSONObject profile(JSONObject row,String install,String id,String site,String path,
                              String orientation,String obstacles,boolean share,long now) throws JSONException {
        if (!supported(row) || install.isEmpty() || id.isEmpty() || !Arrays.asList(PATHS).contains(path))
            throw new JSONException("Select a measured, supported interface");
        return ReviewLog.start(TOPIC,id,share,now).put("revision",RangeFit.REVISION)
                .put("receiver",install).put("address",AssetRegistry.address(AssetRegistry.protocol(row.getString("src")),
                        row.getString("addr"))).put("source",row.getString("src"))
                .put("mode",SignalTrend.mode(row)).put("band",SignalTrend.band(row))
                .put("site",AssetRegistry.text(site,80,true)).put("path",path)
                .put("orientation",AssetRegistry.text(orientation,80,true))
                .put("obstacles",AssetRegistry.text(obstacles,100,PATHS[1].equals(path)));
    }

    static boolean matches(JSONObject p,JSONObject row,String install,String id) {
        return supported(row) && RangeFit.REVISION.equals(p.optString("revision"))
                && !id.isEmpty() && id.equals(p.optString("asset_id"))
                && !install.isEmpty() && install.equals(p.optString("receiver"))
                && row.optString("addr").equalsIgnoreCase(p.optString("address"))
                && row.optString("src").equals(p.optString("source"))
                && SignalTrend.mode(row).equals(p.optString("mode"))
                && SignalTrend.band(row).equals(p.optString("band"));
    }

    static String verifiedAsset(SQLiteDatabase db,JSONObject row) throws JSONException {
        String protocol=AssetRegistry.protocol(row.optString("src"));
        if (!supported(row)) return "";
        String addr=AssetRegistry.address(protocol,row.getString("addr"));
        JSONObject owner=LiveRegistry.claim(db,protocol,addr);
        if (owner==null || !ReviewLog.verified(db,owner.optString("id"),protocol,addr)) return "";
        JSONObject shown=LiveDetails.displayClaim(row,owner,false);
        if (shown==null || !"verified".equals(shown.optString("confidence"))) return "";
        if ("wifi".equals(protocol) && "conflict".equals(WpsClaim.read(row).state)) return "";
        return owner.getString("id");
    }

    static void check(SQLiteDatabase db,JSONObject p,JSONObject row) throws JSONException {
        if (!matches(p,row,SignalEvidence.installation(db),verifiedAsset(db,row)))
            throw new JSONException("Receiver, verified interface, band or request changed. Reopen signal history.");
    }

    static int duration(JSONObject p) {return "managed".equals(p.optString("mode")) ? 480 : 60;}

    static JSONObject pending(List<JSONObject> active) {
        if (active.isEmpty()) return null;
        JSONObject last=active.get(active.size()-1);
        return "begin".equals(last.optString("event")) ? last : null;
    }

    static JSONObject summarize(JSONObject profile,JSONObject begin,JSONObject selected,int duration,
                                List<JSONObject> rows,List<SignalTrend.Mark> marks) throws JSONException {
        long start=begin.getLong("started"), end=start+duration*1000L;
        int index=begin.getInt("index");
        if (index<0 || index>=RangeFit.MARKS.length || duration<45 || duration>duration(profile)
                || duration(profile)>60 && duration!=duration(profile))
            throw new JSONException("Hold this mark for the requested duration");
        if (rows.size()>SignalTrend.CAP) throw new JSONException("Stop exceeds the sample limit. Repeat with less load.");
        for (SignalTrend.Mark mark:marks) if (mark.gap)
            throw new JSONException("Repeat this mark · "+mark.label);
        TreeMap<Long,SignalTrend.Point> points=new TreeMap<>();
        for (JSONObject row:rows) {
            long t=row.optLong("at");
            if (t<start || t>=end || !SignalTrend.fresh(row)) continue;
            if (!SignalTrend.same(row,selected) || row.has("wall_change_ms"))
                throw new JSONException("Mixed mode, receiver, channel band or session");
            SignalTrend.Point x=new SignalTrend.Point(row);
            SignalTrend.Point prior=points.putIfAbsent(t,x);
            if (prior!=null && prior.dbm!=x.dbm) throw new JSONException("Conflicting measurements");
        }
        SignalTrend.Stats stats=new SignalTrend.Stats(new ArrayList<>(points.values()),start-1,end-1);
        if (stats.n>0 && (stats.min<-127 || stats.max>=0))
            throw new JSONException("Signal outside calibration limits. Only negative received power supports a measured profile.");
        if (stats.occupied<6 || stats.gap>(duration>60?90000:20000) || stats.hi-stats.lo>8
                )
            throw new JSONException("Sparse or unstable measurements. Repeat this mark after checking coverage.");
        return ReviewLog.next(profile,"stop",start).put("ended",end).put("begin",begin.getString("id"))
                .put("index",index).put("metres",RangeFit.MARKS[index]).put("session",selected.getString("session"))
                .put("duration_s",duration).put("n",stats.n).put("occupied",stats.occupied)
                .put("gap_ms",stats.gap).put("q1",stats.lo).put("q3",stats.hi).put("median",stats.median)
                .put("clean",true);
    }

    static void create(SQLiteDatabase db,JSONObject p,JSONObject row) throws JSONException {
        db.beginTransaction();
        try {
            check(db,p,row);
            ReviewLog.append(db,p,0);
            db.setTransactionSuccessful();
        } finally {db.endTransaction();}
    }

    static void change(SQLiteDatabase db,JSONObject profile,JSONObject selected,String action,
                       long now,long tick,int boot,String expected) throws JSONException {
        db.beginTransaction();
        try {
            List<JSONObject> all=ReviewLog.group(ReviewLog.read(db,TOPIC),profile.getString("id"));
            List<JSONObject> active=ReviewLog.active(all);
            if (active.isEmpty() || !all.get(all.size()-1).optString("id").equals(expected))
                throw new JSONException("Calibration changed. Reopen it.");
            JSONObject begin=pending(active),out=ReviewLog.next(profile,action,now);
            if ("withdraw".equals(action)) {
                out.put("target",active.get(active.size()-1).getString("id"));
                if ("stop".equals(active.get(active.size()-1).optString("event")))
                    out.put("also",active.get(active.size()-1).getString("begin"));
            } else if ("begin".equals(action) && begin==null) {
                check(db,profile,selected);
                int i=new RangeFit(active).stops.size();
                if (i>=RangeFit.MARKS.length) throw new JSONException("All marks saved");
                if (!RfEvidence.recent(selected.getLong("at"),now,RfEvidence.freshFor(selected.optString("src"))))
                    throw new JSONException("No recent saved measurement. Check the running recorder.");
                for (JSONObject x:all) if ("stop".equals(x.optString("event")) && x.optLong("ended")>now)
                    throw new JSONException("Placements cannot overlap");
                out.put("index",i).put("metres",RangeFit.MARKS[i]).put("boot",boot).put("tick",tick)
                        .put("key",selected.getString("key")).put("session",selected.getString("session"));
            } else if ("stop".equals(action) && begin!=null) {
                long start=begin.getLong("started"),elapsed=tick-begin.getLong("tick");
                if (boot<0 || boot!=begin.optInt("boot",-1) || elapsed<0 || Math.abs(now-start-elapsed)>2000)
                    throw new JSONException("Clock or boot changed. Discard this mark and repeat.");
                int duration=(int)Math.min(duration(profile),(elapsed-3000)/1000);
                if (duration<(duration(profile)==480?480:45)) throw new JSONException("Wait for the measurement and save interval");
                JSONObject anchor=SignalEvidence.selected(db,profile.getString("source"),begin.getString("key"));
                if (anchor==null) throw new JSONException("Original anchor missing. Discard this mark.");
                check(db,profile,anchor);
                long end=start+duration*1000L;
                out=summarize(profile,begin,anchor,duration,SignalEvidence.rows(db,anchor,start,end),
                        SignalEvidence.context(db,anchor,start,end));
            } else throw new JSONException("Refresh the trial before marking");
            ReviewLog.append(db,out,all.size());
            db.setTransactionSuccessful();
        } finally {db.endTransaction();}
    }
}
