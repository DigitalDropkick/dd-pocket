package com.digitaldropkick.pocket;

import android.app.AlertDialog;
import android.content.*;
import android.os.SystemClock;
import java.util.*;
import org.json.*;

/** Home is another client of the same guarded backend. Its requested plan never changes the guard. */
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
    void begin(int n){
        if(n<0||n>=BeaconPlan.values().length)return;
        BeaconPlan plan=BeaconPlan.values()[n];
        a.pref.edit().putInt("home-root-time",n).apply();
        if(home.contains("phase")||MonitorBridge.pending(bridge,"start")){a.notice("A survey or readiness check is active.");return;}
        new AlertDialog.Builder(a).setTitle("Start an authorized passive Wi-Fi survey?")
            .setMessage(plan.label+" · "+plan.dwellSeconds+" seconds per channel. Allow extra time for tuning and recovery. Normal Wi-Fi will disconnect. Keep the verified USB, Ethernet or Bluetooth recovery link connected. Internet is optional.")
            .setNegativeButton("Cancel",null).setPositiveButton("Verify and start",(d,w)->{
                if(home.contains("phase"))return;
                String site=a.getSharedPreferences(SurveyLocation.PREF,0).getString("selected","");
                home.edit().putString("profile",plan.id).putString("site",CanonicalSites.KEYS.contains(site)?site:"")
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
        return row.optString("state","checking")+" · "+n+"/"+row.optInt("planned")+" channels · "+beacons+" valid beacons"
                +(rec==null?"":"\nManaged Wi-Fi · "+rec.optString("outcome","unverified"));
    }
    String update(){
        String phase=home.getString("phase",""),sid=home.getString("sid","");
        try{
            if(phase.isEmpty())return home.getString("note","Ready for guarded preflight. Restore and setup are available under Root Wi-Fi preflight.");
            if(!phase.equals("start") && (System.currentTimeMillis()-home.getLong("begin",0)>120000
                    || System.currentTimeMillis()<home.getLong("begin",0))){
                end("Preflight expired. Tap Start to verify again.");return home.getString("note","");
            }
            String ticket=home.getString("ticket","");
            if(ticket.equals(bridge.getString("completed_id."+phase,""))){
                JSONObject r=MonitorBridge.result(bridge,phase);
                if(r.has("error"))end(r.optString("error")+" Open Root Wi-Fi preflight for diagnostics.");
                else if(phase.equals("bridge")){
                    if(!r.optBoolean("matched"))end(r.optString("note")+" Open Root Wi-Fi preflight for setup.");
                    else {request("inspect");note("Verifying root, managed Wi-Fi, alternate peer and independent recovery…");}
                } else if(phase.equals("inspect")){
                    String problem=RoundNative.readinessProblem(r,PanRecoveryService.held(),PanRecoveryService.hasIpv4(),PanRecoveryService.remaining());
                    if(!problem.isEmpty())end("Collection blocked · "+problem+". Open Root Wi-Fi preflight to review the local link.");
                    else {
                        String id=UUID.randomUUID().toString().replace("-","");
                        String site=home.getString("site",""), profile=home.getString("profile","");
                        if(BeaconPlan.fromId(profile)==null)throw new IllegalStateException("Invalid saved profile.");
                        bridge.edit().putString("selected",id).apply();home.edit().putString("sid",id).apply();
                        if(site.isEmpty())request("start",id,profile);else request("start",id,profile,site);
                        note("Guard verified · starting selected channel plan");
                    }
                } else if(sid.equals(r.optString("id")))end(progress(r));
                else end("Backend returned an unmatched session. Review its receipt in Advanced Wi-Fi.");
            } else if(phase.equals("start")){
                JSONObject s=MonitorBridge.result(bridge,"session");
                if(sid.equals(s.optString("id")))note(progress(s));
                long now=SystemClock.elapsedRealtime(), last=home.getLong("poll",0);
                if((now<last||now-last>3500)&&!MonitorBridge.pending(bridge,"session")){
                    home.edit().putLong("poll",now).apply();MonitorBridge.send(a,"session",sid);
                }
                if(!MonitorBridge.pending(bridge,"start")&&System.currentTimeMillis()-home.getLong("begin",0)>540000)
                    end("Start receipt expired. Review recovery in Root Wi-Fi preflight before restarting.");
            } else if(!MonitorBridge.pending(bridge,phase))end("No verified backend reply. Open Root Wi-Fi preflight to check setup.");
        }catch(RuntimeException e){if(!phase.equals("start"))end(e.getMessage());else note("Waiting for backend status · "+e.getMessage());}
        return home.getString("note","");
    }
}
