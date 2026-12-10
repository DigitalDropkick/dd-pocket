package com.digitaldropkick.pocket;

import android.Manifest;
import android.app.PendingIntent;
import android.content.*;
import android.content.pm.PackageManager;
import android.hardware.usb.*;
import android.net.Uri;
import android.os.SystemClock;
import java.util.*;
import org.json.JSONObject;

/** The grant continues one explicit Home request, including through an Activity recreation. */
final class HomeReceiver {
    static final int LOCATION = 684;
    static final String[] LABELS={"30 seconds","2 minutes","5 minutes","15 minutes","30 minutes","1 hour"};
    static final int[] SECONDS={30,120,300,900,1800,3600};
    static final String ACTION="com.digitaldropkick.pocket.HOME_RECEIVER_GRANT";
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("home-receiver",0);}
    static boolean pending(SharedPreferences p){
        long age=SystemClock.elapsedRealtime()-p.getLong("elapsed",-1);
        long wall=System.currentTimeMillis()-p.getLong("wall",0);
        return p.contains("token") && age>=0 && age<120000 && wall>=0 && wall<120000;
    }
    static void finish(Context c,String note){
        prefs(c).edit().remove("token").putString("note",note).commit();
    }
    static void start(CommandActivity a,int preset){
        if(preset<0 || preset>=SECONDS.length) return;
        SharedPreferences p=prefs(a);
        if(pending(p))return;
        if ("Opening USB receiver · waiting for handshake".equals(p.getString("note","")) && System.currentTimeMillis()-p.getLong("dispatched",0)<8000)return;
        JSONObject current=a.session();
        if(current!=null && current.isNull("ended")){a.notice("Receiver already running. Use Stop and save.");return;}
        a.pref.edit().putInt("receiver-duration",preset).apply();
        UsbManager usb=a.getSystemService(UsbManager.class);
        List<UsbDevice> devices=ReceiverService.radios(usb);
        if(devices.size()!=1){finish(a,devices.isEmpty()?"Attach the supported USB radio, then tap Start.":"More than one receiver is attached. Select one in advanced controls.");return;}
        String token=UUID.randomUUID().toString(),antenna=a.pref.getString("receiver-antenna","mobile");
        UsbDevice radio=devices.get(0);
        if(!p.edit().putString("token",token).putString("antenna",antenna)
                .putInt("device",radio.getDeviceId()).putInt("seconds",SECONDS[preset])
                .putLong("elapsed",SystemClock.elapsedRealtime()).putLong("wall",System.currentTimeMillis())
                .putString("note","Preparing receiver").commit())return;
        if(a.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION,Manifest.permission.ACCESS_FINE_LOCATION},LOCATION);
            return;
        }
        permission(a);
    }
    static void permission(Context c){
        SharedPreferences p=prefs(c);
        if(!pending(p))return;
        if(c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED){
            finish(c,"GPS permission declined. Allow precise location and retry.");return;
        }
        UsbManager usb=c.getSystemService(UsbManager.class);
        UsbDevice radio=selected(usb,p);
        if(radio==null){finish(c,"USB radio disconnected. Reconnect and retry.");return;}
        String token=p.getString("token","");
        if(usb.hasPermission(radio)){granted(c,token);return;}
        Intent i=new Intent(c,UsbGrant.class).setAction(ACTION).setData(new Uri.Builder()
                .scheme("dd-pocket-home").authority("usb").appendPath(token).build());
        p.edit().putString("note","Waiting for USB permission").apply();
        try{usb.requestPermission(radio,PendingIntent.getBroadcast(c,0,i,PendingIntent.FLAG_ONE_SHOT|PendingIntent.FLAG_IMMUTABLE));}
        catch(RuntimeException ex){finish(c,"Android could not request USB access. Reconnect and retry.");}
    }
    private static UsbDevice selected(UsbManager m,SharedPreferences p){
        for(UsbDevice d:ReceiverService.radios(m)) if(d.getDeviceId()==p.getInt("device",-1))return d;
        return null;
    }
    static synchronized void granted(Context c,String token){
        SharedPreferences p=prefs(c);
        if(!pending(p)||token==null||!token.equals(p.getString("token","")))return;
        UsbManager usb=c.getSystemService(UsbManager.class);UsbDevice d=selected(usb,p);
        if(d==null||!usb.hasPermission(d)){finish(c,"USB permission declined or radio disconnected. Tap Start to retry.");return;}
        Intent start=new Intent(c,ReceiverService.class).setAction("start").putExtra("radio",true).putExtra("gps",true)
                .putExtra("device",d.getDeviceId()).putExtra("seconds",p.getInt("seconds",0))
                .putExtra("antenna",p.getString("antenna","mobile")).putExtra("home_request",token);
        p.edit().putLong("dispatched",System.currentTimeMillis()).apply();
        finish(c,"Opening USB receiver · waiting for handshake");
        try{c.startForegroundService(start);}catch(RuntimeException ex){finish(c,"Android declined the start. Return to Home and retry.");}
    }
    static String status(Context c,JSONObject s){
        SharedPreferences p=prefs(c);
        if(p.contains("token"))return pending(p)?p.getString("note","Waiting for permission"):"Start request expired. Tap Start to retry.";
        if(s==null)return p.getString("note","Ready to start a receiver survey");
        String note=p.getString("note","");
        if(s.isNull("ended")||note.isEmpty()||RfEvidence.ms(s,"ended")>=p.getLong("wall",0)){
            JSONObject h=s.optJSONObject("usb_health"), n=h==null?null:h.optJSONObject("counts");
            int fixes=n==null?0:n.optInt("gps_fixes"),fresh=n==null?0:n.optInt("packet_fresh");
            return "USB · "+s.optString("state","unknown")+"  ·  GPS "+fixes+" fixes  ·  "+fresh+" fresh RF packets"
                    +(s.isNull("ended")&&fresh==0?"\nWaiting for first fresh reception":"");
        }
        return note;
    }
}
