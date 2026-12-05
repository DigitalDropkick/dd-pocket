package com.digitaldropkick.pocket;

import android.app.PendingIntent;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import java.util.UUID;

/** One outstanding, expiring capability for an explicitly requested noninteractive command. */
public final class TermuxResult extends BroadcastReceiver {
    static final String PREF="termux-result";
    static String prepare(Context context,Intent command,String kind){
        String id=UUID.randomUUID().toString();
        context.getSharedPreferences(PREF,0).edit().clear().putString("pending",id).putString("action",kind)
            .putLong("since",SystemClock.elapsedRealtime()).apply();
        Intent target=new Intent(context,TermuxResult.class).setData(Uri.fromParts("dd-pocket-result",id,null));
        PendingIntent result=PendingIntent.getBroadcast(context,0,target,PendingIntent.FLAG_ONE_SHOT|PendingIntent.FLAG_MUTABLE);
        command.putExtra("com.termux.RUN_COMMAND_PENDING_INTENT",result);return id;
    }
    // Termux encodes its own status as an Android activity result independently of the process exit code.
    static boolean succeeded(int serviceResult,int exitCode){
        return serviceResult==android.app.Activity.RESULT_OK && exitCode==0;
    }
    @Override public void onReceive(Context c,Intent i){
        SharedPreferences p=c.getSharedPreferences(PREF,0);
        String id=p.getString("pending","");long age=SystemClock.elapsedRealtime()-p.getLong("since",0);
        if(id.isEmpty()||i.getData()==null||!id.equals(i.getData().getSchemeSpecificPart())||age<0||age>60000)return;
        Bundle b=i.getBundleExtra("result");
        boolean ok=b!=null&&succeeded(b.getInt("err",Integer.MIN_VALUE),b.getInt("exitCode",-1));
        String action=p.getString("action","");
        SharedPreferences.Editor result = p.edit();
        if(action.equals("status")){
            BackendCheck.Result reason = b == null ? BackendCheck.Result.UNKNOWN : BackendCheck.classify(
                b.getInt("err", Integer.MIN_VALUE), b.getInt("exitCode", -1), b.getString("stdout"),
                b.getString("errmsg", "") + " " + b.getString("stderr", ""));
            ok = reason == BackendCheck.Result.MATCH;
            result.putString("diagnostic", reason.name());
        }
        result.remove("pending").putBoolean("ok",ok).putString("returned",id).apply();
    }
}
