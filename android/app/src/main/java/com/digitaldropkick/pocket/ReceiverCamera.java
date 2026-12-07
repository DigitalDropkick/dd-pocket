package com.digitaldropkick.pocket;

import android.Manifest;
import android.app.*;
import android.content.pm.PackageManager;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.function.Consumer;
import org.json.JSONObject;

/** Screen-fixed meters over the existing local-only rear preview. No directional placement. */
final class ReceiverCamera {
    static final int PERMISSION=83;
    final Activity a;final PocketUi ui;final Consumer<JSONObject> select;
    final ArrayList<TextView> labels=new ArrayList<>();
    final ArrayList<ProgressBar> meters=new ArrayList<>();
    final JSONObject[] rows=new JSONObject[ReceiverChart.SOURCES.length];
    private EnvironmentState state;private AlertDialog dialog;private PhonePreview preview;
    boolean waiting,held;
    ReceiverCamera(Activity a,PocketUi ui,Consumer<JSONObject> select){this.a=a;this.ui=ui;this.select=select;}
    void open(){
        if(a.checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){
            waiting=true;a.requestPermissions(new String[]{Manifest.permission.CAMERA},PERMISSION);return;
        }
        present();
    }
    void permission(boolean ok){if(!waiting)return;waiting=false;if(ok)present();else RegistryForms.error(a,"Camera permission is off. Signal chart remains available.");}
    void present(){
        if(dialog!=null&&dialog.isShowing())return;
        LinearLayout outer=ui.column();outer.setBackgroundColor(PocketUi.BG);TextView status=ui.info(outer,"Opening local camera…");
        FrameLayout frame=new FrameLayout(a);outer.addView(frame,new LinearLayout.LayoutParams(-1,0,1));
        preview=new PhonePreview(a,status::setText);frame.addView(preview,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout overlay=ui.column();overlay.setBackgroundColor(0xd0162028);ui.pad(overlay,12,4,12,4);
        ScrollView sc=new ScrollView(a);sc.addView(overlay);
        frame.addView(sc,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
        ui.info(overlay,"Strongest fresh signal per receiver · fixed screen positions");
        for(int n=0;n<ReceiverChart.SOURCES.length;n++){
            final int i=n;
            LinearLayout line=ui.column();line.setMinimumHeight(ui.dp(44));overlay.addView(line);
            TextView t=ui.text("",14,ReceiverChart.COLORS[i],true);line.addView(t);labels.add(t);
            ProgressBar meter=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal);meter.setMax(100);
            meter.setProgressTintList(android.content.res.ColorStateList.valueOf(ReceiverChart.COLORS[i]));meters.add(meter);line.addView(meter);
            line.setOnClickListener(v->{if(rows[i]!=null){JSONObject selected=rows[i];close();select.accept(selected);}});
            line.setFocusable(true);
        }
        dialog=new AlertDialog.Builder(a).setTitle("Camera signal overlay").setView(outer).setPositiveButton("Close",null).create();
        dialog.setOnDismissListener(d->{if(preview!=null)preview.close();preview=null;dialog=null;labels.clear();meters.clear();Arrays.fill(rows,null);});
        dialog.show();dialog.getWindow().setLayout(-1,-1);update(state,held);
    }
    void update(EnvironmentState s,boolean frozen){
        state=s;held=frozen;if(dialog==null||labels.isEmpty())return;
        for(int i=0;i<ReceiverChart.SOURCES.length;i++){
            String src=ReceiverChart.SOURCES[i];
            JSONObject row=s==null?null:s.strongest.get(src);
            if(row!=null&&(!RfEvidence.recent(row.optLong("at"),s.generated,RfEvidence.freshFor(src))
                    ||!RfEvidence.signal(src,row.optDouble("rssi"))))row=null;
            rows[i]=row;
            String label=(frozen?"Held · ":"")+src+" · ";
            if(row==null){label+="no fresh RSSI";meters.get(i).setProgress(0);}
            else{
                int dbm=row.optInt("rssi");String name=row.optString("asset_name",row.optString("name"));
                label+=dbm+" dBm · "+(name.isEmpty()?row.optString("addr"):name)+" · "+(s.generated-row.optLong("at"))/1000+" s";
                meters.get(i).setProgress(Math.max(0,Math.min(100,Math.round((dbm+120)*100f/90))));
            }
            if(!label.contentEquals(labels.get(i).getText()))labels.get(i).setText(label);
        }
    }
    void close(){waiting=false;if(dialog!=null)dialog.dismiss();}
}
