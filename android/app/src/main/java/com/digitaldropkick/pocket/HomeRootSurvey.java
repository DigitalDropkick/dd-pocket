package com.digitaldropkick.pocket;

import android.app.AlertDialog;
import android.content.*;
import android.os.SystemClock;
import java.util.*;
import org.json.*;

/** One operator-confirmed beacon sweep with an independent handset restoration watchdog. */
final class HomeRootSurvey {
    private final CommandActivity a;
    private final SharedPreferences home,bridge;
    HomeRootSurvey(CommandActivity activity){
        a=activity; home=a.getSharedPreferences("home-native-survey",0); bridge=MonitorBridge.prefs(a);
    }
    private void note(String s){home.edit().putString("note",s).apply();}
    private void end(String s){home.edit().remove("phase").remove("ticket").putString("note",s).apply();}
    private void request(String action,String... args){
        String ticket=MonitorBridge.send(a,action,args);
        home.edit().putString("phase",action).putString("ticket",ticket).apply();
    }
    static String[] plans(){
        String[] fixed=BeaconPlan.labels();
        String[] options=Arrays.copyOf(fixed,fixed.length+1);
        options[fixed.length]="Custom · set time per channel";
        return options;
    }
    void begin(int n){
        if(n<0||n>BeaconPlan.values().length)return;
        a.pref.edit().putInt("home-root-time",n).apply();
        if(home.contains("phase")||MonitorBridge.pending(bridge,"start")){a.notice("A survey or readiness check is active.");return;}
        if(n==BeaconPlan.values().length){
            new ChannelDwellEditor(a,home.getString("last-custom",CustomBeaconPlan.DEFAULT),plan ->
                confirm(plan.profile, plan.schedule()));
        }else{
            BeaconPlan plan=BeaconPlan.values()[n];
            confirm(plan.id,plan.label+" · "+plan.dwellSeconds+" seconds per channel.");
        }
    }
    private void confirm(String profile,String description){
        new AlertDialog.Builder(a).setTitle("Start an authorized passive Wi-Fi survey?")
            .setMessage(description+"\n\nUse this at an authorized location with the phone in hand. Normal Wi-Fi and remote access over it will pause. The phone listens for beacons, then restores Wi-Fi locally. No hotspot, tether or internet is needed. Allow extra time for tuning and restoration.")
            .setNegativeButton("Cancel",null).setPositiveButton("Verify and start",(d,w)->{
                if(home.contains("phase"))return;
                String site=a.getSharedPreferences(SurveyLocation.PREF,0).getString("selected","");
                if(profile.startsWith("custom-"))home.edit().putString("last-custom",profile).apply();
                home.edit().putString("profile",profile).putString("recovery-mode","handset").putString("site",CanonicalSites.KEYS.contains(site)?site:"")
                    .putLong("begin",System.currentTimeMillis()).remove("sid").apply();
                try{request("bridge");note("Checking the installed Termux backend…");}
                catch(RuntimeException e){end(e.getMessage()+" Open Root Wi-Fi preflight for setup.");}
            }).show();
    }
    void stop(){
        String sid=home.getString("sid","");
        if(!home.contains("phase")){a.notice("No Home Wi-Fi survey is active.");return;}
        if(sid.isEmpty()){end("Cancelled before entering monitor mode.");return;}
        try{MonitorBridge.send(a,"stop",sid);note("Stop requested · waiting for managed Wi-Fi recovery");}
        catch(RuntimeException e){note(e.getMessage());}
    }
    private String progress(JSONObject row){
        JSONArray channels=row.optJSONArray("channels");
        int n=channels==null?0:channels.length(),beacons=0;
        for(int i=0;i<n;i++){JSONObject ch=channels.optJSONObject(i);if(ch!=null)beacons+=ch.optInt("valid_beacons");}
        JSONObject rec=row.optJSONObject("recovery");
        StringBuilder timing=new StringBuilder();
        JSONArray schedule=row.optJSONArray("channel_plan");
        String phase=row.optString("state","checking");
        boolean active=phase.equals("starting")||phase.equals("listening")||phase.equals("stop_requested");
        long listened=0;
        int completed=0;
        for(int i=0;schedule!=null && i<schedule.length();i++){
            JSONObject ch=schedule.optJSONObject(i);
            if(ch==null)continue;
            if(ch.has("listening_ms"))listened+=ch.optLong("listening_ms");
            if("complete".equals(ch.optString("state")))completed++;
            if("low_storage".equals(ch.optString("state")))
                timing.append("\n").append(ch.optInt("frequency_mhz")).append(" MHz · stopped for low storage");
            if("capture_failed".equals(ch.optString("state")))
                timing.append("\n").append(ch.optInt("frequency_mhz")).append(" MHz · capture failed");
            if("listening".equals(ch.optString("state"))){
                if(!active){timing.append("\n").append(ch.optInt("frequency_mhz")).append(" MHz · final timing unavailable");continue;}
                long elapsed=Math.max(0,(System.currentTimeMillis()-ch.optLong("started_ms",System.currentTimeMillis()))/1000);
                timing.append("\n").append(ch.optInt("frequency_mhz")).append(" MHz · ")
                    .append(Math.min(elapsed,ch.optInt("requested_seconds"))).append(" / ").append(ch.optInt("requested_seconds")).append(" s");
            }
        }
        if(schedule!=null)timing.append("\nTimed listening in closed dwells · ").append(CustomBeaconPlan.duration((int)(listened/1000)));
        String coverage=(schedule==null?n:completed)+"/"+row.optInt("planned")+(schedule==null?" channels":" full dwells");
        return phase+" · "+coverage+" · "+Math.max(beacons,row.optInt("live_beacons"))+" valid beacons"+timing
                +(row.optString("note").isEmpty()?"":"\n"+row.optString("note"))
                +(rec==null?"":"\nManaged Wi-Fi · "+rec.optString("outcome","unverified"));
    }
    String update(){
        String phase=home.getString("phase",""),sid=home.getString("sid","");
        try{
            if(phase.isEmpty())return home.getString("note","Ready for a phone-only beacon survey. Keep normal Wi-Fi enabled before starting.");
            if((phase.equals("bridge")||phase.equals("inspect")) && (System.currentTimeMillis()-home.getLong("begin",0)>120000
                    || System.currentTimeMillis()<home.getLong("begin",0))){
                end("Preflight expired. Tap Start to verify again.");return home.getString("note","");
            }
            String ticket=home.getString("ticket","");
            boolean handset="handset".equals(home.getString("recovery-mode",""));
            if(!ticket.isEmpty() && ticket.equals(bridge.getString("completed_id."+phase,""))){
                JSONObject r=MonitorBridge.result(bridge,phase);
                if(r.has("error"))end(r.optString("error")+" Open Root Wi-Fi preflight for diagnostics.");
                else if(phase.equals("bridge")){
                    if(!r.optBoolean("matched"))end(r.optString("note")+" Open Root Wi-Fi preflight for setup.");
                    else if(handset){request("inspect","handset");note("Checking root, starting Wi-Fi state and the local restore tool…");}
                    else {request("inspect");note("Verifying the previously selected recovery link…");}
                } else if(phase.equals("inspect")){
                    String problem=handset?handsetProblem(r):RoundNative.readinessProblem(r,PanRecoveryService.held(),PanRecoveryService.hasIpv4(),PanRecoveryService.remaining());
                    if(!problem.isEmpty())end("Collection blocked · "+problem);
                    else {
                        String id=UUID.randomUUID().toString().replace("-","");
                        String site=home.getString("site",""), profile=home.getString("profile","");
                        if(handset && profile.startsWith("custom-"))CustomBeaconPlan.parse(profile);
                        else if(BeaconPlan.fromId(profile)==null)throw new IllegalStateException("Invalid saved profile.");
                        if(handset)profile="handset@"+profile;
                        bridge.edit().putString("selected",id).apply();home.edit().putString("sid",id).apply();
                        if(site.isEmpty())request("start",id,profile);else request("start",id,profile,site);
                        note("Starting selected channels · arming restoration watchdog");
                    }
                } else if(sid.equals(r.optString("id"))){
                    if(phase.equals("start") && handset && "stopped_without_recovery_receipt".equals(r.optString("state"))){
                        request("session",sid);note("Collector interrupted · checking the local restoration receipt…");
                    } else if(phase.equals("session") && "stopped_without_recovery_receipt".equals(r.optString("state"))){
                        end("Collector interrupted. Check the restoration receipt in Root Wi-Fi preflight. Use Emergency Wi-Fi restoration if needed.");
                    } else end(progress(r));
                }
                else end("Backend returned an unmatched session. Review its receipt in Advanced Wi-Fi.");
            } else if(phase.equals("start")){
                JSONObject s=MonitorBridge.result(bridge,"session");
                if(sid.equals(s.optString("id")))note(progress(s));
                long now=SystemClock.elapsedRealtime(), last=home.getLong("poll",0);
                if((now<last||now-last>3500)&&!MonitorBridge.pending(bridge,"session")){
                    home.edit().putLong("poll",now).apply();MonitorBridge.send(a,"session",sid);
                }
                if(!MonitorBridge.pending(bridge,"start")&&System.currentTimeMillis()-home.getLong("begin",0)>MonitorBridge.startTimeout("handset@"+home.getString("profile","")))
                    end("Start receipt expired. Review recovery in Root Wi-Fi preflight before restarting.");
            } else if(!MonitorBridge.pending(bridge,phase))end("No verified backend reply. Open Root Wi-Fi preflight to check setup.");
        }catch(RuntimeException e){if(!phase.equals("start"))end(e.getMessage());else note("Waiting for backend status · "+e.getMessage());}
        return home.getString("note","");
    }

    static String handsetProblem(JSONObject r){
        if(!"handset".equals(r.optString("recovery_mode")))return "Refresh the matching phone-only backend.";
        if(!r.optBoolean("root"))return "Allow the existing Termux root access, then retry.";
        if(!r.optBoolean("restore")||!r.optBoolean("tools"))return "Check the installed capture and restore tools in Root Wi-Fi preflight.";
        if(r.optBoolean("guard_present",true))return "Check the previous recovery receipt in Root Wi-Fi preflight.";
        if(!r.optBoolean("ready"))return "Enable normal Wi-Fi on the phone and retry when its starting state is known.";
        return "";
    }
}
