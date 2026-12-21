package com.digitaldropkick.pocket;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.*;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.widget.*;
import java.util.*;
import java.util.concurrent.Executor;
import org.json.*;

/** Foreground prompts only. The recording service owns its schedule and all radio activity. */
final class IsolationPanel {
    private final Activity owner;
    private final RfLedger ledger;
    private final Executor worker;
    private final Handler clock=new Handler(Looper.getMainLooper());
    private final Map<String,Isolation.Series> data=new TreeMap<>();
    private final Map<String,String> names=new HashMap<>();
    private final SharedPreferences recording;
    private String sid;

    IsolationPanel(Activity owner,RfLedger ledger,Executor worker) {
        this.owner=owner; this.ledger=ledger; this.worker=worker;
        recording=owner.getSharedPreferences(FieldCaptureService.PREF,0);
    }
    interface Work {void run() throws Exception;}
    private void background(Work work) {
        worker.execute(()->{
            try {work.run();}
            catch(Exception failure){RegistryForms.error(owner,"Survey unavailable or marker not saved. Check storage and reopen saved tests.");}
        });
    }
    private void show(Runnable r) {
        owner.runOnUiThread(()->{if(!owner.isDestroyed()&&!owner.isFinishing())r.run();});
    }
    private Button button(LinearLayout box,String text,Runnable click) {
        Button b=new Button(owner); b.setText(text); b.setAllCaps(false);
        b.setOnClickListener(v->click.run()); box.addView(b); return b;
    }
    private AlertDialog dialog(String title,LinearLayout box) {
        return new AlertDialog.Builder(owner).setTitle(title).setView(RegistryForms.scroll(owner,box))
                .setNegativeButton("Close",null).show();
    }
    private static String stamp(long at){
        return new java.text.SimpleDateFormat("HH:mm:ss.SSS",Locale.ROOT).format(new Date(at));
    }

    void open() {
        background(()->{
            List<String> titles=new ArrayList<>(), sessions=new ArrayList<>();
            List<JSONObject> tests=new ArrayList<>();
            try(Cursor c=ledger.getReadableDatabase().rawQuery(
                    "SELECT row FROM receipt WHERE name GLOB 'isolation/v1/*' ORDER BY rowid DESC",null)){
                while(c.moveToNext()) {
                    JSONObject test=new JSONObject(c.getString(0)); tests.add(test);
                    titles.add((test.has("ended")?"Saved":"Resume")+" · "+new Date(test.getLong("started"))
                            +(test.optBoolean("timed")?" · timed":""));
                }
            }
            try(Cursor c=ledger.getReadableDatabase().rawQuery(
                    "SELECT id,started,duration,state FROM field_run WHERE sources=? ORDER BY started DESC",
                    new String[]{RfEvidence.BLE})){
                while(c.moveToNext()){
                    sessions.add(c.getString(0));
                    titles.add(c.getString(3)+" · "+new Date(c.getLong(1))+" · "+c.getInt(2)+"s");
                }
            }
            show(()->new AlertDialog.Builder(owner).setTitle("BLE isolation · choose a saved or collecting run")
                    .setMessage(titles.isEmpty()?"Start a 15-minute persistent BLE recording first.":null)
                    .setItems(titles.toArray(new String[0]),(d,i)->{
                        JSONObject test=i<tests.size()?tests.get(i):null;
                        sid=test==null?sessions.get(i-tests.size()):test.optString("session");
                        load(test);
                    }).show());
        });
    }

    private void load(JSONObject test){
        background(()->{
            if(test!=null&&!test.has("ended")){
                show(()->timer(test));
                return;
            }
            data.clear();
            names.clear();
            String delivery=CaptureMetrics.sessionDeliveries(ledger.getReadableDatabase(),sid);
            try(Cursor c=ledger.getReadableDatabase().rawQuery(
                    "SELECT radio_addr,t,signal,row FROM observation WHERE sid=? AND src=? AND category='advertisement' AND signal IS NOT NULL ORDER BY t",
                    new String[]{sid,RfEvidence.BLE})){
                while(c.moveToNext()) {
                    String address=c.getString(0);
                    Isolation.Series s=data.computeIfAbsent(address,k->new Isolation.Series());
                    s.add(c.getLong(1),c.getDouble(2));
                    JSONObject reading=new JSONObject(c.getString(3));
                    s.delivery(c.getLong(1),reading);
                    String name=RfEvidence.bounded(reading.optString("name"));
                    if(name.isEmpty() || "BLE advertisement".equals(name))names.remove(address);
                    else names.put(address,"Advertised "+name);
                    JSONObject meta=reading.optJSONObject("metadata");
                    JSONArray companies=meta==null?null:meta.optJSONArray("companies");
                    for(int j=0;companies!=null && j<companies.length();j++){
                        JSONObject company=companies.optJSONObject(j);
                        if(company==null || company.optInt("id")!=76) continue;
                        String hex=company.optString("hex","");
                        if(hex.length()>=4 && hex.matches("[a-fA-F0-9]+"))
                            s.formats.add(hex.substring(0,hex.startsWith("0719")&&hex.length()>=10?10:4));
                    }
                }
            }
            if(test==null){
                try(Cursor c=ledger.getReadableDatabase().rawQuery(
                        "SELECT i.addr,a.name FROM asset_identity i JOIN asset a ON a.id=i.asset_id"
                        +" LEFT JOIN receipt d ON d.name=?||'ble/'||i.addr||'/'||a.id"
                        +" WHERE i.protocol='ble' AND i.confidence='verified' AND d.name IS NULL",
                        new String[]{InventoryBatch.DISPUTE})){
                    while(c.moveToNext()){
                        String a=c.getString(0);
                        names.put(a,"Registry "+RfEvidence.bounded(c.getString(1))
                                +(names.containsKey(a)?" · "+names.get(a):""));
                    }
                }
                boolean collecting=remaining()>0 && recordingOpen();
                show(()->setup(collecting,delivery));
                return;
            }
            String context=receiverContext(ledger.getReadableDatabase(),sid,data);
            String report=(delivery.isEmpty()?"":delivery+"\n")+context
                    + Isolation.report(data,test,System.currentTimeMillis());
            List<IsolationTrials.Trial> trials=IsolationTrials.assess(test,data);
            List<IsolationTrials.Trial> previous=earlierTrials(test,trials);
            show(()->results(test,report,trials,previous));
        });
    }

    private static String receiverContext(SQLiteDatabase db,String session,Map<String,Isolation.Series> series)
            throws JSONException {
        Isolation.Series trace=new Isolation.Series();
        int reports=0, unknown=0;
        try(Cursor c=db.rawQuery("SELECT row FROM session_event WHERE sid=? AND kind='receipt' ORDER BY seq",
                new String[]{session})){
            while(c.moveToNext()){
                JSONObject row=new JSONObject(c.getString(0));
                JSONObject context=row.optJSONObject("receiver_context");
                if(context==null)continue;
                trace.context(row);
                reports++;
                if("unknown".equals(context.optString("motion")))unknown++;
            }
        }
        for(Isolation.Series s:series.values())s.context.addAll(trace.context);
        return reports==0?"Receiver sensor context unavailable\n":
                "Receiver context · "+reports+" intervals · "+unknown+" unknown. Quiet cannot prove stationary.\n";
    }

    // Compare only manually selected exact targets. Never scan unrelated sessions for matches.
    private List<IsolationTrials.Trial> earlierTrials(JSONObject test,List<IsolationTrials.Trial> current) throws Exception {
        List<IsolationTrials.Trial> out=new ArrayList<>();
        if(current.stream().noneMatch(t -> t.result==IsolationTrials.Result.CONSISTENT))return out;
        SQLiteDatabase db=ledger.getReadableDatabase();
        try(Cursor c=db.rawQuery("SELECT row FROM receipt WHERE name GLOB 'isolation/v1/*'",null)){
            while(c.moveToNext()){
                JSONObject r=new JSONObject(c.getString(0));
                if(!r.has("ended") || !r.has("targets") || sid.equals(r.optString("session")))continue;
                JSONArray items=r.optJSONArray("items");
                for(int index=0;items!=null && index<items.length();index++){
                    boolean match=false;
                    for(IsolationTrials.Trial selected:current)
                        if(IsolationTrials.sameItem(r,index,selected)){match=true;break;}
                    if(!match)continue;
                    Map<String,Isolation.Series> selected=new HashMap<>();
                    selected.put(IsolationTrials.target(r,index),new Isolation.Series());
                    JSONArray refs=r.optJSONArray("references");
                    for(int i=0;refs!=null&&i<refs.length();i++)selected.put(refs.getString(i),new Isolation.Series());
                    try(Cursor rows=db.rawQuery(
                            "SELECT radio_addr,t,signal,row FROM observation WHERE sid=? AND src=? AND category='advertisement'"
                            +" AND signal IS NOT NULL AND t>=? AND t<?",
                            new String[]{r.getString("session"),RfEvidence.BLE,Long.toString(r.getLong("started")),Long.toString(r.getLong("ended"))})){
                        while(rows.moveToNext()){
                            Isolation.Series line=selected.get(rows.getString(0));
                            if(line!=null){
                                line.add(rows.getLong(1),rows.getDouble(2));
                                line.delivery(rows.getLong(1),new JSONObject(rows.getString(3)));
                            }
                        }
                    }
                    receiverContext(db,r.getString("session"),selected);
                    out.add(new IsolationTrials.Trial(r,index,selected));
                }
            }
        }
        return out;
    }

    private String caption(String address){
        return address+(names.containsKey(address)?" · "+names.get(address):"");
    }

    private List<String> items(EditText labels){
        List<String> out=new ArrayList<>();
        Set<String> keys=new HashSet<>();
        for(String part:labels.getText().toString().split(",")){
            String item=RfEvidence.clean(part);
            if(item.isEmpty())continue;
            if(!keys.add(item.toLowerCase(Locale.ROOT))){
                labels.setError("Use a different label for each item.");
                return Collections.emptyList();
            }
            out.add(item);
        }
        if(out.isEmpty())labels.setError("Enter at least one item.");
        return out;
    }

    private void targets(List<String> items, Map<String,String> selected, TextView status){
        if(items.isEmpty())return;
        LinearLayout box=RegistryForms.form(owner);
        RegistryForms.text(box,"Optional · choose only an exact address you can test with your own item. A selection is a trial hypothesis, never enrollment.");
        List<String> addresses=new ArrayList<>(data.keySet());
        String[] choices=new String[addresses.size()+1];
        choices[0]="No target chosen";
        for(int i=0;i<addresses.size();i++)choices[i+1]=caption(addresses.get(i));
        Map<String,Spinner> fields=new LinkedHashMap<>();
        for(String label:items){
            RegistryForms.text(box,label);
            Spinner s=RegistryForms.options(box,"Test address for "+label,choices);
            s.setSelection(Math.max(0,addresses.indexOf(selected.get(label))+1));
            fields.put(label,s);
        }
        Button apply=button(box,"Use selections",()->{});
        AlertDialog d=dialog("Known test items",box);
        apply.setOnClickListener(v->{
            Map<String,String> next=new LinkedHashMap<>();
            for(Map.Entry<String,Spinner> item:fields.entrySet()){
                int which=item.getValue().getSelectedItemPosition();
                if(which<=0)continue;
                String address=addresses.get(which-1);
                if(next.containsValue(address)){
                    RegistryForms.error(owner,"Use a different address per item.");
                    return;
                }
                next.put(item.getKey(),address);
            }
            selected.clear();
            selected.putAll(next);
            status.setText(next.isEmpty()?"No targets selected":next.size()+" trial targets selected · renaming an item clears its selection");
            d.dismiss();
        });
    }

    private void setup(boolean collecting,String delivery){
        LinearLayout box=RegistryForms.form(owner);
        if(!delivery.isEmpty())RegistryForms.text(box,delivery);
        if(!collecting){
            RegistryForms.text(box,"Saved run · "+data.size()+" addresses. For new movements, choose a collecting BLE run. To review a previous experiment, choose its saved test.");
            button(box,"Compare two raw addresses",()->compare(null));
            for(String address:data.keySet()) RegistryForms.text(box,caption(address)).setTextIsSelectable(true);
            dialog("Saved BLE comparisons",box);
            return;
        }
        RegistryForms.text(box,"Keep Bluetooth on, Classic inquiry off and receiver still. Baseline 2 min. Move one item away for 60 s and back for 60 s.");
        EditText labels=RegistryForms.input(box,"Items, comma separated","Headphones, iPad, iPhone");
        CheckBox timed=new CheckBox(owner);
        timed.setText("Hands-free timed prompts");
        box.addView(timed);
        RegistryForms.text(box,"Hands-free advances the plan with this panel in front. One tone means away, two mean back. Check notification volume first. Confirm actual moves in review. Closing stops cues and leaves recording alone.");
        Map<String,String> selected=new LinkedHashMap<>();
        TextView status=RegistryForms.text(box,"No targets selected");
        button(box,"Select test addresses",()->targets(items(labels),selected,status));
        List<String> refs=new ArrayList<>();
        Button start=button(box,"Start baseline",()->{});
        button(box,"Compare two raw addresses",()->compare(null));
        RegistryForms.text(box,"Select only confirmed fixed references (e.g. ROOK, lock, stationary proxy). Raw addresses stay separate.");
        for(String a:data.keySet()){
            CheckBox c=new CheckBox(owner); c.setText(caption(a)+" · "+data.get(a).points.size()+" timestamps");
            c.setOnCheckedChangeListener((v,on)->{if(on)refs.add(a);else refs.remove(a);});box.addView(c);
        }
        AlertDialog d=dialog("Isolation · saved samples only",box);
        start.setOnClickListener(v->{
            List<String> order=items(labels);
            if(order.isEmpty())return;
            boolean handsFree=timed.isChecked();
            Map<String,String> chosen=new LinkedHashMap<>();
            for(int i=0;i<order.size();i++){
                String a=selected.get(order.get(i));
                if(a==null)continue;
                if(refs.contains(a)){
                    RegistryForms.error(owner,"A test address cannot also be a fixed reference.");
                    return;
                }
                chosen.put(Integer.toString(i),a);
            }
            d.dismiss();
            background(()->{
                long now=System.currentTimeMillis(), elapsed=SystemClock.elapsedRealtime();
                if(remaining()<120000L*(1+order.size()) || !recordingOpen()){
                    RegistryForms.error(owner,"Need fresh saved BLE and enough time. Start a 15-minute recording or extend and reopen.");return;
                }
                try(Cursor c=ledger.getReadableDatabase().rawQuery(
                        "SELECT max(t) FROM observation WHERE sid=? AND src=? AND category='advertisement' AND signal IS NOT NULL",
                        new String[]{sid,RfEvidence.BLE})){
                    if(!c.moveToFirst() || !RfEvidence.recent(c.getLong(0),now,RfEvidence.FRESH)){
                        RegistryForms.error(owner,"No fresh saved BLE. Check the recorder and reopen.");return;
                    }
                }
                save(null,IsolationTimeline.start(UUID.randomUUID().toString(),sid,now,elapsed,boot(),
                        new JSONArray(order),new JSONArray(refs),new JSONObject(chosen),handsFree));
            });
        });
    }

    private int boot(){
        return android.provider.Settings.Global.getInt(owner.getContentResolver(),"boot_count",-1);
    }

    private long remaining(){
        if(!sid.equals(recording.getString("id/"+RfEvidence.BLE,"")))return 0;
        return Math.max(0, recording.getLong("end/"+RfEvidence.BLE,0)-SystemClock.elapsedRealtime());
    }

    private boolean recordingOpen(){
        try(Cursor c=ledger.getReadableDatabase().rawQuery(
                "SELECT 1 FROM field_run WHERE id=? AND ended IS NULL AND state='collecting' AND sources=?",
                new String[]{sid,RfEvidence.BLE})){
            return c.moveToFirst();
        }
    }

    private long deadline(){
        try(Cursor c=ledger.getReadableDatabase().rawQuery(
                "SELECT coalesce(ended,started+duration*1000) FROM field_run WHERE id=?",new String[]{sid})){
            return c.moveToFirst()?c.getLong(0):0;
        }
    }

    private void save(JSONObject previous,JSONObject test) throws Exception {
        String key="isolation/v1/"+test.getString("id");
        SQLiteDatabase db=ledger.getWritableDatabase();
        ContentValues v=new ContentValues();
        v.put("name",key);
        v.put("row",test.toString());
        db.beginTransactionNonExclusive();
        try{
            if(previous==null)db.insertOrThrow("receipt",null,v);
            else {
                try(Cursor c=db.rawQuery("SELECT row FROM receipt WHERE name=?",new String[]{key})){
                    if(!c.moveToFirst() || !new JSONObject(c.getString(0)).toString().equals(previous.toString()))
                        throw new IllegalStateException("Trial advanced in another window");
                }
                db.replaceOrThrow("receipt",null,v);
            }
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
        show(()->{if(test.has("ended"))load(test);else timer(test);});
    }

    private void prompt(TextView status, String next, boolean back, boolean end){
        status.announceForAccessibility(next);
        try {
            AudioManager audio=owner.getSystemService(AudioManager.class);
            if(audio==null || audio.getRingerMode()!=AudioManager.RINGER_MODE_NORMAL)return;
            ToneGenerator sound=new ToneGenerator(AudioManager.STREAM_NOTIFICATION,75);
            try {
                sound.startTone(end ? ToneGenerator.TONE_PROP_ACK
                        : back ? ToneGenerator.TONE_PROP_BEEP2 : ToneGenerator.TONE_PROP_BEEP,500);
            } finally { clock.postDelayed(sound::release,650); }
        }catch(RuntimeException unavailable){
            // Text and accessibility always provide the cue. Audio can be disabled by Android.
        }
    }

    private void timer(JSONObject test) {
        LinearLayout box=RegistryForms.form(owner);
        int step=test.optInt("step"), boot=boot();
        JSONArray items=test.optJSONArray("items");
        boolean timed=test.optBoolean("timed"), lastItem=step==items.length()*2;
        String next=Isolation.phase(step+1,items);
        String cueText=lastItem?"End":(step%2==0?"Move away · ":"Bring back · ")+items.optString(step/2);
        TextView status=RegistryForms.text(box,"");
        TextView info=RegistryForms.text(box,timed?"Planned boundaries only · review actual movements afterward."
                :"Confirm each change when it happens. Each tap saves the actual time.");
        long boundary=IsolationTimeline.next(test);
        if(timed && step>0)info.append("\nLast plan "+stamp(boundary-Isolation.interval(step)));
        Button advance=button(box,"Mark "+next,()->{});
        if(timed)advance.setVisibility(android.view.View.GONE);
        Button moved=button(box,"Receiver moved",()->{});
        Button finish=button(box,"End test now",()->{});
        RegistryForms.text(box,"Keep Bluetooth on. Leave this panel open for prompts. Ending a test leaves recording alone.");
        AlertDialog d=dialog((timed?"Timed plan · ":"Isolation · ")+Isolation.phase(step,items),box);
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        class Tick implements Runnable, ViewTreeObserver.OnWindowFocusChangeListener {
            @Override public void onWindowFocusChanged(boolean focused){
                clock.removeCallbacks(this);
                if(focused)clock.post(this);
            }
            boolean prompted,writing;
            String issue(long now) {
                if(!IsolationTimeline.reliableClock(test,now,SystemClock.elapsedRealtime(),boot))
                    return "Clock changed or phone restarted";
                if(remaining()==0)return "Recording deadline passed or run closed";
                return "";
            }
            void advance(String kind){
                if(writing || !d.isShowing())return;
                long now=System.currentTimeMillis();
                String stopped=issue(now);
                boolean due=timed && now>=boundary;
                boolean cue=due && now-boundary<=IsolationTimeline.CUE_GRACE
                        && d.getWindow().getDecorView().hasWindowFocus() && stopped.isEmpty();
                writing=true;
                if(cue)prompt(status,cueText,step%2==1,lastItem);
                d.dismiss();
                background(()->{
                    if(!stopped.isEmpty() || !recordingOpen()){
                        save(test,IsolationTimeline.interrupt(test,now,deadline(),
                                stopped.isEmpty()?"Recording closed":stopped));
                        return;
                    }
                    JSONObject result=IsolationTimeline.due(test,now,cue);
                    if(!result.has("ended") && !kind.equals("scheduled")){
                        // Keep a button event on a boundary in acquisition order.
                        long t=Math.max(now,IsolationTimeline.last(result).optLong("at")+1);
                        result=IsolationTimeline.manual(result,kind,t);
                    }
                    if(result!=test)save(test,result);
                    else show(()->timer(test));
                });
            }
            public void run(){
                if(writing || !d.isShowing() || owner.isDestroyed())return;
                if(!d.getWindow().getDecorView().hasWindowFocus())return;
                long now=System.currentTimeMillis(), left=boundary-now;
                String stopped=issue(now);
                if(!stopped.isEmpty()) {
                    advance.setEnabled(false);moved.setEnabled(false);
                    status.setText(stopped+" · end and review gaps.");
                    d.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    return;
                }
                status.setText(left>0?(left+999)/1000+" s until "+cueText+" · "+stamp(boundary)
                        :"NOW · "+cueText+(timed?"":" · confirm when done"));
                if(left<=0){
                    if(timed){advance("scheduled");return;}
                    if(!prompted){
                        prompted=true;
                        status.announceForAccessibility(status.getText());
                        status.playSoundEffect(android.view.SoundEffectConstants.CLICK);
                    }
                }
                clock.postDelayed(this,500);
            }
        }
        Tick tick=new Tick();
        ViewTreeObserver observer=d.getWindow().getDecorView().getViewTreeObserver();
        observer.addOnWindowFocusChangeListener(tick);
        d.setOnDismissListener(x->{
            clock.removeCallbacks(tick);
            if(observer.isAlive())observer.removeOnWindowFocusChangeListener(tick);
        });
        advance.setOnClickListener(v->tick.advance("phase"));
        moved.setOnClickListener(v->tick.advance("receiver"));
        finish.setOnClickListener(v->tick.advance("end"));
        tick.run();
    }

    private void results(JSONObject test,String report,List<IsolationTrials.Trial> trials,List<IsolationTrials.Trial> previous){
        LinearLayout box=RegistryForms.form(owner);
        if(test.has("interrupted"))RegistryForms.text(box,"Interrupted · "+test.optString("interrupted"));
        if(IsolationTimeline.moved(test))RegistryForms.text(box,"Receiver moved. Repeat with it stationary.");
        RegistryForms.text(box,IsolationTrials.queue(trials,previous));
        Button review=button(box,"Review or correct steps",()->{});
        button(box,"Compare two raw addresses",()->compare(test));
        if(trials.stream().anyMatch(t->!t.overlay.isEmpty()))
            RegistryForms.text(box,"Each plot shows raw median dBm before the away step, while away, and after return. Missing phases have a gap. Timed movements need confirmation.");
        for(IsolationTrials.Trial t:trials){
            if(t.overlay.isEmpty())continue;
            RegistryForms.text(box,t.item+" · "+t.reason);
            box.addView(new IsolationPlot(owner,t));
            int position=0;
            for(Map.Entry<String,Isolation.Window[]> line:t.overlay.entrySet()){
                StringBuilder values=new StringBuilder(position==0?"● Target · ":"■ Fixed · ").append(line.getKey());
                String[] names={"Before","Away","Back"};
                for(int i=0;i<3;i++){
                    Isolation.Window w=line.getValue()[i];
                    values.append("\n").append(names[i]).append(" · ").append(w.count==0?"missing":w.median+" dBm · n="+w.count+(w.stale?" · stale":w.supported?"":" · limited"));
                }
                TextView label=RegistryForms.text(box,values.toString());
                label.setTextColor(IsolationPlot.COLORS[position%IsolationPlot.COLORS.length]);
                label.setBackgroundColor(0xff112030);
                label.setPadding(16,8,16,12);
                label.setTextIsSelectable(true);
                position++;
            }
        }
        RegistryForms.text(box,"Screening needs two independent recordings, a ≥6 dB fall and recovery, return within 6 dB, stable fixed references and supported windows. Review raw measurements below.");
        RegistryForms.text(box,report).setTextIsSelectable(true);
        AlertDialog parent=dialog("Isolation · saved phases",box);
        review.setOnClickListener(v->review(test,parent));
    }

    private void review(JSONObject test,AlertDialog parent) {
        try{
            JSONArray phases=IsolationTimeline.phases(test);
            List<JSONObject> rows=new ArrayList<>();
            List<String> labels=new ArrayList<>();
            for(int i=1;i<phases.length();i++){
                JSONObject m=phases.getJSONObject(i);
                if(m.optBoolean("end"))continue;
                rows.add(m);
                labels.add(m.optString("label")+" · "+stamp(m.optLong("at"))+"\n"+IsolationTimeline.basis(m));
            }
            if(rows.isEmpty()){
                RegistryForms.error(owner,"No item steps were recorded.");
                return;
            }
            new AlertDialog.Builder(owner).setTitle("Review actual movements")
                    .setItems(labels.toArray(new String[0]),(d,i)->adjust(test,rows.get(i),parent))
                    .setNegativeButton("Back",null).show();
        }catch(JSONException e){RegistryForms.error(owner,"Cannot read the saved markers.");}
    }

    private void adjust(JSONObject test,JSONObject phase,AlertDialog parent){
        int index=phase.optInt("index");
        JSONObject raw=test.optJSONArray("marks").optJSONObject(index);
        long origin=raw.optLong("at");
        LinearLayout box=RegistryForms.form(owner);
        RegistryForms.text(box,"Original "+stamp(origin)+" · "+IsolationTimeline.basis(raw)
                +"\nReviewed "+stamp(phase.optLong("at"))+" · "+IsolationTimeline.basis(phase)
                +(raw.has("planned_at")?"\nPlanned "+stamp(raw.optLong("planned_at")):"")
                +(raw.has("recorded_at")?"\nRecorded "+stamp(raw.optLong("recorded_at")):"")
                +(raw.has("cue_at")?"\nCue requested "+stamp(raw.optLong("cue_at")):"")
                +"\nEnter the signed offset in seconds from the original time. Zero confirms that time. Only use times you know.");
        EditText offset=RegistryForms.input(box,"Seconds from original time","0");
        Button apply=button(box,"Confirm actual time",()->{});
        Button missed=button(box,"Mark step missed",()->{});
        Button undo=button(box,"Undo review · restore original",()->{});
        JSONArray edits=test.optJSONArray("edits");
        boolean reviewed=false;
        StringBuilder history=new StringBuilder();
        for(int i=0;edits!=null && i<edits.length();i++){
            JSONObject edit=edits.optJSONObject(i);
            if(edit.optInt("index")!=index)continue;
            reviewed=!"undo".equals(edit.optString("action"));
            history.append("\n").append(new Date(edit.optLong("at"))).append(" · ").append(edit.optString("action"));
            if(edit.has("actual_at"))history.append(" · ").append(stamp(edit.optLong("actual_at")));
        }
        undo.setEnabled(reviewed);
        if(history.length()>0)RegistryForms.text(box,"Operator history"+history);
        AlertDialog d=dialog(phase.optString("label"),box);
        for(Button button:new Button[]{apply,missed,undo})button.setOnClickListener(v->{
            try{
                long actual=0;
                if(button==apply){
                    String input=offset.getText().toString().trim().replace('−','-');
                    if(!input.matches("[+-]?[0-9]{1,5}([.][0-9]{1,3})?"))
                        throw new IllegalArgumentException();
                    actual=origin+Math.round(Double.parseDouble(input)*1000);
                }
                JSONObject updated=IsolationTimeline.edit(test,index,button==apply?"correct":button==missed?"missed":"undo",actual,System.currentTimeMillis());
                d.dismiss();parent.dismiss();
                background(()->save(test,updated));
            }catch(Exception invalid){
                offset.setError("Use a signed offset like −2 or 3.5. Keep times between adjacent steps.");
            }
        });
    }

    private void compare(JSONObject test){
        if(data.size()<2){RegistryForms.error(owner,"Need two saved addresses.");return;}
        LinearLayout box=RegistryForms.form(owner);
        String[] addresses=data.keySet().toArray(new String[0]);
        Spinner[] input={new Spinner(owner),new Spinner(owner)};
        for(int i=0;i<2;i++){
            input[i].setAdapter(new ArrayAdapter<>(owner,android.R.layout.simple_spinner_dropdown_item,addresses));
            input[i].setSelection(i);box.addView(input[i]);
        }
        EditText time=RegistryForms.input(box,"Optional pre-move cutoff HH:mm:ss on run date","");
        button(box,"Compare",()->{
            String a=(String)input[0].getSelectedItem(),b=(String)input[1].getSelectedItem();
            if(a.equals(b)){RegistryForms.error(owner,"Select different addresses.");return;}
            String cutoff=time.getText().toString().trim();
            String key="comparison/v1/"+sid+"/"+(a.compareTo(b)<0?a+"/"+b:b+"/"+a);
            background(()->{
                JSONArray marks=test==null?null:IsolationTimeline.phases(test);
                boolean confirmed=marks!=null && !test.has("interrupted") && !IsolationTimeline.moved(test);
                for(int i=0;confirmed && i<marks.length();i++){
                    JSONObject mark=marks.getJSONObject(i);
                    if(!mark.optBoolean("end") && !IsolationTimeline.confirmed(mark))confirmed=false;
                }
                long end=confirmed && marks.length()>1?marks.optJSONObject(1).optLong("at"):0;
                if(!cutoff.isEmpty()){
                    java.time.ZoneId zone=java.time.ZoneId.systemDefault();
                    end=java.time.Instant.ofEpochMilli(data.get(a).points.firstKey()).atZone(zone)
                            .toLocalDate().atTime(java.time.LocalTime.parse(cutoff)).atZone(zone).toInstant().toEpochMilli();
                }
                String text=SignalComparison.compare(data.get(a),data.get(b),confirmed?marks:null,end)
                        +(test!=null && !confirmed?"\nExcluded test phases · unconfirmed, interrupted or receiver moved.":"");
                JSONObject note;
                try(Cursor c=ledger.getReadableDatabase().rawQuery("SELECT row FROM receipt WHERE name=?",new String[]{key})){
                    note=c.moveToFirst()?new JSONObject(c.getString(0)):null;
                }
                show(()->{
                    LinearLayout result=RegistryForms.form(owner);
                    RegistryForms.text(result,a+" / "+b+"\n"+text+"\nOperator note only. Applies to this pair in this survey. No association upgrade.");
                    boolean excluded=note!=null && note.optBoolean("excluded");
                    if(note!=null)RegistryForms.text(result,(excluded?"Excluded by operator":"Verified by operator")
                            +(note.has("at")?" · "+new Date(note.optLong("at")):""));
                    AlertDialog d=dialog("Pair evidence",result);
                    if(note!=null)button(result,excluded?"Undo pair exclusion":"Undo verified relationship",()->{
                        d.dismiss();
                        background(()->ledger.getWritableDatabase().delete("receipt","name=?",new String[]{key}));
                    });
                    else for(boolean reject:new boolean[]{false,true}){
                        button(result,reject?"Exclude this relationship":"I verified these streams are related",()->{
                            d.dismiss();
                            background(()->ledger.receipt(key,new JSONObject().put("verified",!reject)
                                    .put("excluded",reject).put("basis","operator").put("at",System.currentTimeMillis())));
                        });
                    }
                });
            });
        });
        dialog("Pair comparison · local time",box);
    }
}
