package com.digitaldropkick.pocket;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;

/** A monotonic, bounded schedule owned by the existing field foreground service. */
final class Rounds {
    static final String ACTION = "nearbyRounds", STOP = "stopNearbyRounds", PREF = "nearby-rounds";
    static final long MINUTE = 60_000, CLASSIC_WINDOW = 30_000;

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    static boolean valid(int cycle, int total) {
        return (cycle == 10 || cycle == 15) && (total == 0 || total == cycle || total == 30 || total == 60);
    }

    static int phase(long elapsed, int cycle, boolean classic) {
        long period = cycle * MINUTE;
        int index = (int)(elapsed / period);
        return 2 * index + (classic && elapsed % period >= period - CLASSIC_WINDOW ? 1 : 0);
    }

    static boolean active(Context context) {
        SharedPreferences p = prefs(context);
        int boot = android.provider.Settings.Global.getInt(context.getContentResolver(), "boot_count", -1);
        return !p.getString("id","").isEmpty() && p.getLong("boot",-2)==boot
                && (p.getBoolean("continuous",false) || p.getLong("end",0)>SystemClock.elapsedRealtime());
    }

    static String status(Context c) {
        SharedPreferences p=prefs(c);
        String note=p.getString("outcome","");
        if (!active(c)) return note.isEmpty() ? "No coverage cycle running" : note;
        long now=SystemClock.elapsedRealtime();
        int cycle=p.getInt("cycle",10);
        long elapsed=Math.max(0,now-p.getLong("start",now)), end=p.getLong("end",now);
        String stage = p.getString("stage","Starting recorders");
        long remain=Math.max(0,(end-now+999)/1000);
        if (p.getBoolean(StationMode.KEY,false))
            return "Station · slice "+p.getInt(StationMode.SLICE,1)+" · save in "+remain/60+"m "+remain%60+"s · until stopped\n"+stage;
        return "Cycle "+(elapsed/(cycle*MINUTE)+1)
                +(p.getBoolean("sweep",false) && p.getBoolean("continuous",false) ? " of "+cycle+" min" : "")
                +" · "+remain/60+"m "+remain%60+"s "+(p.getBoolean("continuous",false)
                    ? (p.getLong(SweepLimit.END,0)>0?"in this cycle":"in this cycle · until stopped")
                    : "left")+SweepLimit.status(p,now)+"\n"+stage;
    }

    static Intent receiver(Context c, Intent selection, String token, int seconds) {
        return new Intent(c,ReceiverService.class).setAction("start").putExtra("round_owner",token)
                .putExtra("seconds",seconds).putExtra("device",selection.getIntExtra("device",-1))
                .putExtra("antenna",selection.getStringExtra("antenna"))
                .putExtra("radio",selection.getBooleanExtra("radio",false))
                .putExtra("gps",selection.getBooleanExtra("gps",false));
    }
}
