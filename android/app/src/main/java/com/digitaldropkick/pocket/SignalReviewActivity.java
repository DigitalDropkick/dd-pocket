package com.digitaldropkick.pocket;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.*;
import android.widget.*;
import java.util.*;
import org.json.*;

/** A selected sample stays frozen unless the operator explicitly follows saved updates. */
public final class SignalReviewActivity extends ReviewActivity {
    private String src,key,addr;
    private boolean follow,resumed,ticking;
    private int seconds;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Runnable tick=this::refresh;
    private String selectedProfile="";
    private TextView title,summary,notes,readout;
    private LinearLayout controls;
    private TrendPlot graph;
    private Button live,period;
    private Frame current;
    private String controlsKey;
    private final List<Runnable> timers=new ArrayList<>();

    static void open(Context owner,JSONObject row) {
        owner.startActivity(new Intent(owner,SignalReviewActivity.class)
                .putExtra("src",row.optString("src"))
                .putExtra("key",row.optString("journal_key",row.optString("key"))));
    }

    static int seconds(Context app,String src) {
        int v=app.getSharedPreferences("saved-trends",0).getInt(src,10);
        return Arrays.binarySearch(SignalTrend.WINDOWS,v)>=0?v:10;
    }

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        src=getIntent().getStringExtra("src");
        key=getIntent().getStringExtra("key");
        if (src==null) {
            page("Signal history");
            ui.info(ui.body,"Select a saved measurement on a verified interface. Each radio stays separate. "
                    +"Other transmitters are accessible from a reading in Live or Saved.");
            results();
            return;
        }
        page("Signal trend");
        seconds=seconds(this,src);
        title=ui.info(ui.body,"Reading saved evidence…");
        title.setTextIsSelectable(true);
        LinearLayout buttons=ui.row();ui.body.addView(buttons);
        live=ui.action("",true,() -> {follow=!follow;selectedProfile="";refresh();});
        period=ui.action(seconds+" s window",false,this::window);
        for (Button b:new Button[]{live,period}) buttons.addView(b,new LinearLayout.LayoutParams(0,-2,1));
        summary=ui.info(ui.body,"");
        readout=ui.info(ui.body,"Range unavailable · signal-strength mode");
        graph=new TrendPlot(this);
        ui.body.addView(graph,new LinearLayout.LayoutParams(-1,ui.dp(185)));
        ui.info(ui.body,"Six minutes · measurement time. Blue points are raw dBm. Green is the rolling median. "
                +"Amber marks interruptions or motion. Empty time is unknown coverage.");
        notes=ui.info(ui.body,"");
        controls=ui.column();
        ui.body.addView(controls);
        results();
    }

    @Override protected void onResume() { super.onResume();resumed=true;refresh(); }
    @Override protected void onPause() {
        resumed=false;handler.removeCallbacks(tick);selectedProfile="";
        super.onPause();
    }

    private void window() {
        String[] items=new String[SignalTrend.WINDOWS.length];
        for(int i=0;i<items.length;i++) items[i]=SignalTrend.WINDOWS[i]+" seconds";
        new AlertDialog.Builder(this).setTitle("Rolling window · "+src)
                .setSingleChoiceItems(items,Arrays.binarySearch(SignalTrend.WINDOWS,seconds),(d,i)->{
                    seconds=SignalTrend.WINDOWS[i];
                    getSharedPreferences("saved-trends",0).edit().putInt(src,seconds).apply();
                    period.setText(seconds+" s window");d.dismiss();refresh();
                }).show();
    }

    static final class Frame {
        JSONObject row;
        String install,asset;
        SignalTrend trend;
        List<JSONObject> log;
        long now;
    }

    private void library() {
        load(()->{
            SQLiteDatabase db=ledger.getReadableDatabase();
            Map<String,JSONObject> found=new LinkedHashMap<>();
            try (Cursor c=db.rawQuery("SELECT i.asset_id,a.name,i.protocol,i.addr FROM asset_identity i"
                    +" JOIN asset a ON a.id=i.asset_id WHERE i.protocol IN ('ble','wifi','classic') AND i.confidence='verified'"
                    +" ORDER BY a.name,i.addr",null)) {
                while(c.moveToNext()) {
                    if (!ReviewLog.verified(db,c.getString(0),c.getString(2),c.getString(3))) continue;
                    for (String source:new String[]{RfEvidence.BLE,RfEvidence.WIFI,RfEvidence.NATIVE,PhoneBluetooth.CLASSIC}) {
                        if(!AssetRegistry.protocol(source).equals(c.getString(2))) continue;
                        JSONObject r=SignalEvidence.latest(db,source,c.getString(3),System.currentTimeMillis());
                        if (r!=null) found.put(c.getString(1)+" · "+source+"\n"+c.getString(3),r);
                    }
                }
            }
            return found;
        },all->{
            list.removeAllViews();
            for (Map.Entry<String,JSONObject> e:all.entrySet()) {
                JSONObject row=e.getValue();
                ui.tile(list,e.getKey(),WifiRoles.stamp(row.optLong("at"))+" · "+row.optInt("rssi")+" dBm",
                        ()->open(this,row));
            }
            if (all.isEmpty()) ui.info(list,"No dated readings on a confirmed interface yet.");
        });
    }

    private Frame read(boolean following,int width) throws Exception {
        SQLiteDatabase db=ledger.getReadableDatabase();
        Frame frame=new Frame();frame.now=System.currentTimeMillis();
        JSONObject row=SignalEvidence.selected(db,src,key);
        if (row==null || !SignalTrend.fresh(row)) return frame;
        if (following) {
            // Deliberately stop at a session boundary. A new session can be opened on its own.
            JSONObject newer=SignalEvidence.latest(db,src,row.getString("addr").toUpperCase(Locale.ROOT),frame.now);
            if (newer!=null && SignalTrend.same(row,newer)) row=newer;
        }
        frame.row=row;
        frame.trend=SignalEvidence.series(db,row,following?frame.now:row.getLong("at"),width);
        frame.install=SignalEvidence.installation(db);
        frame.asset=RangeBook.verifiedAsset(db,row);
        frame.log=ReviewLog.read(db,RangeBook.TOPIC);
        return frame;
    }

    @Override void refresh() {
        handler.removeCallbacks(tick);
        if (src==null) {library();return;}
        boolean following=follow;int width=seconds;
        live.setText(follow?"Freeze at selection":"Follow saved updates");
        load(()->read(following,width),this::render);
    }

    private void render(Frame frame) {
        if (!resumed) return;
        current=frame;
        if (frame.row==null) {
            controlsKey=null;list.removeAllViews();controls.removeAllViews();
            summary.setText("");readout.setText("Range unavailable");notes.setText("");
            graph.setVisibility(android.view.View.GONE);
            title.setText("No matching saved measurement. A temporary Live reading can expire.");
            live.setEnabled(false);return;
        }
        SignalTrend t=frame.trend;
        addr=frame.row.optString("addr");
        title.setText((follow?"Following this saved session":"Saved · "+WifiRoles.stamp(t.end))
                +"\n"+src+" · "+addr+"\n"+SignalHistory.receiver(frame.row)+" · "+SignalTrend.band(frame.row)
                +" · mode "+SignalTrend.mode(frame.row).replace('_',' '));
        summary.setText(t.summary(frame.now));
        graph.show(t);
        Set<String> marks=new LinkedHashSet<>();
        for (SignalTrend.Mark m:t.marks) marks.add(m.label);
        notes.setText("Selected period · "+t.total.text()+" · largest between-sample gap "
                +(t.total.n<2?"unknown":SignalTrend.fmt(t.maxGap/1000.)+" s")
                +(marks.isEmpty()?"":"\n"+String.join(" · ",marks))
                +"\nSignal changes alone do not establish movement.");
        String key=frame.asset+"/"+frame.install+"/"+frame.log.size()+"/"+selectedProfile;
        if (key.equals(controlsKey) && list.getChildCount()>0) {
            for(Runnable run:timers)run.run();
            if (follow || ticking)handler.postDelayed(tick,2000);
            return;
        }
        controlsKey=key;
        timers.clear();
        list.removeAllViews();controls.removeAllViews();
        readout.setText("Range unavailable · signal-strength mode");
        ui.button(controls,"Raw observation",false,()->ObservationGuide.show(this,current.row));
        boolean pending=false;
        if(frame.asset.isEmpty()) {
            ui.info(controls,"Range needs a verified, undisputed BLE transmitter or Wi-Fi AP, known band "
                    +"and operating mode. Older BLE measurements can lack request mode. "
                    +"A saved boundary, client, or advertised power cannot supply a curve.");
        } else {
            for(JSONObject p:frame.log) {
                if(!"register".equals(p.optString("event"))
                        || !RangeBook.matches(p,frame.row,frame.install,frame.asset)) continue;
                List<JSONObject> group=ReviewLog.group(frame.log,p.optString("id"));
                List<JSONObject> active=ReviewLog.active(group);
                if(active.isEmpty()) continue;
                trial(frame,p,active,group.get(group.size()-1).optString("id"));
                pending|=RangeBook.pending(active)!=null;
            }
            ui.button(list,"New measured calibration",false,()->newProfile(current));
        }
        ticking=pending;
        for (Runnable run:timers)run.run();
        if(follow || pending) handler.postDelayed(tick,2000);
    }

    private void newProfile(Frame frame) {
        LinearLayout f=RegistryForms.form(this);
        RegistryForms.text(f,"Use only a stationary transmitter you control. Measure receiver positions at 1, 2, 4 and 8 m, "
                +"then return and test separately at 3 and 6 m. Keep Bluetooth on. No radio is started here.");
        EditText site=RegistryForms.input(f,"Site","");
        Spinner path=RegistryForms.options(f,"Signal path",RangeBook.PATHS);
        EditText orientation=RegistryForms.input(f,"Fixed orientation and height","");
        EditText obstacles=RegistryForms.input(f,"Obstacle details (required for walls)","");
        CheckBox share=tick(f,"Include stop statistics, path type and exact interface in private MeshDeck history");
        CheckBox confirm=tick(f,"I confirm this receiver and the stationary, owned transmitter above.");
        dialog("Measured calibration",f,"Create profile",d -> {
            if(!confirm.isChecked()) { RegistryForms.error(this,"Confirm the transmitter and receiver first.");return;}
            try {
                JSONObject p=RangeBook.profile(frame.row,frame.install,frame.asset,value(site),
                        path.getSelectedItem().toString(),value(orientation),value(obstacles),
                        share.isChecked(),System.currentTimeMillis());
                write(d,()->RangeBook.create(ledger.getWritableDatabase(),p,frame.row));
            } catch (JSONException ex) { RegistryForms.error(this,"Check site, path, obstacles and orientation."); }
        });
    }

    private void trial(Frame frame,JSONObject p,List<JSONObject> active,String expected) {
        LinearLayout box=ui.panel(list);
        String scope=p.optString("site")+" · "+p.optString("path")+"\n"+p.optString("orientation")
                +" · "+p.optString("obstacles");
        ui.section(box,scope);
        String id=p.optString("id");
        RangeFit fit=new RangeFit(active);
        int n=fit.stops.size(),duration=RangeBook.duration(p);
        JSONObject start=RangeBook.pending(active);
        ui.info(box,fit.report()+"\n"+n+(n==1?" saved position · ":" saved positions · ")+WifiRoles.stamp(p.optLong("started")));
        if(!fit.reason.isEmpty())ui.info(box,"Range unavailable · "+fit.reason);
        if(fit.reason.isEmpty()) {
            boolean selected=id.equals(selectedProfile);
            if(selected) timers.add(()->readout.setText(scope+"\n"+fit.estimate(current.trend,current.trend.end)));
            ui.button(box,selected?"Use signal strength":"Select calibrated range",false,()->{
                if (selected) { selectedProfile="";refresh();return; }
                new AlertDialog.Builder(this).setTitle("Confirm matching placement")
                        .setMessage(scope+"\n"+addr+" · "+src+"\nUse only the original orientation, site, band and obstruction. "
                                +"Range is a tested interval for this interface. It supplies no bearing.")
                        .setPositiveButton("Conditions match",(d,k)->{selectedProfile=id;refresh();})
                        .setNegativeButton("Cancel",null).show();
            });
        }
        if(n<RangeFit.MARKS.length) {
            String task=RangeFit.task(n);
            if(start==null) {
                ui.info(box,"Next · "+task+". Start a compatible saved survey separately. Hold the measured position for "
                        +duration+" seconds. "+(n>=10?"Change orientation for this challenge only.":"Keep orientation fixed."));
                ui.button(box,"Mark "+task,false,()->change(current,p,expected,"begin",
                        "Confirm placement at "+task+" in "+scope+". Keep the receiver still. This does not start a scanner."));
            } else {
                TextView timer=ui.info(box,"");
                Button save=ui.button(box,"Save measured stop",true,()->change(current,p,expected,"stop",
                        "Confirm you held the marked position and orientation throughout. Any interrupted stop must be repeated."));
                timers.add(()->{
                    long remaining=Math.max(0,(start.optLong("started")+duration*1000L+3000-current.now+999)/1000);
                    timer.setText(task+" · "+remaining+" s left including 3 s for delivery. No earlier samples count.");
                    save.setEnabled(remaining==0);
                });
            }
        }
        if (n>0) ui.button(box,"Show placement evidence",false,()->{
            StringBuilder notes=new StringBuilder();
            for(JSONObject e:fit.stops) notes.append(RangeFit.task(e.optInt("index"))).append("\n")
                    .append(WifiRoles.stamp(e.optLong("started"))).append(" · ").append(e.optInt("duration_s"))
                    .append(" s · n=").append(e.optInt("n")).append(" · ").append(e.optInt("occupied"))
                    .append(" occupied s\n").append(e.optDouble("median")).append(" dBm · Q1–Q3 ")
                    .append(e.optDouble("q1")).append(" to ").append(e.optDouble("q3")).append(" dBm\n\n");
            new AlertDialog.Builder(this).setTitle("Independent stops").setMessage(notes).setPositiveButton("Done",null).show();
        });
        ui.button(box,start!=null?"Discard pending mark":n>0?"Withdraw last position":"Withdraw profile",
                false,()->change(current,p,expected,"withdraw","Exclude the last step from estimates. The record stays in private history."));
        ui.gap(list,12);
    }

    private void change(Frame frame,JSONObject p,String expected,String event,String prompt) {
        confirm("Calibration · "+event,prompt,"Confirm",()->{
            int boot=android.provider.Settings.Global.getInt(getContentResolver(),"boot_count",-1);
            RangeBook.change(ledger.getWritableDatabase(),p,frame.row,event,System.currentTimeMillis(),
                    SystemClock.elapsedRealtime(),boot,expected);
            selectedProfile="";
        });
    }
}
