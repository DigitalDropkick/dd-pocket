package com.digitaldropkick.pocket;

import android.app.*;
import android.database.Cursor;
import android.os.*;
import android.view.WindowManager;
import android.widget.*;
import java.util.*;
import java.util.concurrent.Executor;
import org.json.*;

final class IsolationPanel {
    private final Activity owner;
    private final RfLedger ledger;
    private final Executor worker;
    private final Handler clock=new Handler(Looper.getMainLooper());
    private final Map<String,Isolation.Series> data=new TreeMap<>();
    private String sid;
    private long until;

    IsolationPanel(Activity owner,RfLedger ledger,Executor worker) {
        this.owner=owner; this.ledger=ledger; this.worker=worker;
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
    void open() {
        background(()->{
            List<String> names=new ArrayList<>(), sessions=new ArrayList<>();
            List<JSONObject> tests=new ArrayList<>();
            try(Cursor c=ledger.getReadableDatabase().rawQuery(
                    "SELECT row FROM receipt WHERE name GLOB 'isolation/v1/*' ORDER BY rowid DESC",null)){
                while(c.moveToNext()) {
                    JSONObject test=new JSONObject(c.getString(0)); tests.add(test);
                    names.add((test.has("ended")?"Saved":"Resume")+" · "+new Date(test.getLong("started")));
                }
            }
            try(Cursor c=ledger.getReadableDatabase().rawQuery(
                    "SELECT id,started,duration,state FROM field_run WHERE sources=? ORDER BY started DESC",
                    new String[]{RfEvidence.BLE})){
                while(c.moveToNext()){
                    sessions.add(c.getString(0));
                    names.add(c.getString(3)+" · "+new Date(c.getLong(1))+" · "+c.getInt(2)+"s");
                }
            }
            show(()->new AlertDialog.Builder(owner).setTitle("BLE isolation · choose a saved or collecting run")
                    .setMessage(names.isEmpty()?"Start a 15-minute persistent BLE recording first.":null)
                    .setItems(names.toArray(new String[0]),(d,i)->{
                        JSONObject test=i<tests.size()?tests.get(i):null;
                        sid=test==null?sessions.get(i-tests.size()):test.optString("session");
                        load(test);
                    }).show());
        });
    }
    private void load(JSONObject test){
        background(()->{
            data.clear();until=0;
            try(Cursor c=ledger.getReadableDatabase().rawQuery(
                    "SELECT started+duration*1000 FROM field_run WHERE id=? AND ended IS NULL AND state='collecting'",new String[]{sid})){
                if(c.moveToFirst())until=c.getLong(0);
            }
            try(Cursor c=ledger.getReadableDatabase().rawQuery(
                    "SELECT radio_addr,t,signal,row FROM observation WHERE sid=? AND src=? AND category='advertisement' AND signal IS NOT NULL ORDER BY t",
                    new String[]{sid,RfEvidence.BLE})){
                while(c.moveToNext()) {
                    Isolation.Series s=data.computeIfAbsent(c.getString(0),k->new Isolation.Series());
                    s.add(c.getLong(1),c.getDouble(2));
                    JSONObject meta=new JSONObject(c.getString(3)).optJSONObject("metadata");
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
            String report=test==null?"":Isolation.report(data,test,System.currentTimeMillis());
            show(()->{if(test==null)setup();else if(test.has("ended"))results(test,report);else timer(test);});
        });
    }
    private void setup(){
        LinearLayout box=RegistryForms.form(owner);
        RegistryForms.text(box,"Keep Bluetooth on and receiver still. Baseline 2 min. Move only the named item away for 60 s, then back for 60 s. Confirm each move when it happens. Closing pauses prompts only.");
        EditText labels=RegistryForms.input(box,"Items, comma separated","Headphones, iPad, iPhone");
        List<String> refs=new ArrayList<>();
        Button start=button(box,"Start baseline",()->{});
        RegistryForms.text(box,"Select only confirmed fixed references (e.g. ROOK, lock, stationary proxy). Raw addresses stay separate.");
        for(String a:data.keySet()){
            CheckBox c=new CheckBox(owner); c.setText(a+" · "+data.get(a).points.size()+" timestamps");
            c.setOnCheckedChangeListener((v,on)->{if(on)refs.add(a);else refs.remove(a);});box.addView(c);
        }
        button(box,"Compare two raw addresses",()->compare(null));
        AlertDialog d=dialog("Isolation · saved samples only",box);
        start.setOnClickListener(v->{
            List<String> items=new ArrayList<>();
            for(String item:labels.getText().toString().split(","))if(!item.trim().isEmpty())items.add(item.trim());
            long now=System.currentTimeMillis();
            if(items.isEmpty() || until-now<120000L*(1+items.size())) {
                RegistryForms.error(owner,"Need fresh saved BLE and enough time. Start a 15-minute recording or extend and reopen.");return;
            }
            d.dismiss();
            background(()->{
                try(Cursor c=ledger.getReadableDatabase().rawQuery(
                        "SELECT max(t) FROM observation WHERE sid=? AND src=? AND category='advertisement' AND signal IS NOT NULL",
                        new String[]{sid,RfEvidence.BLE})){
                    if(!c.moveToFirst() || !RfEvidence.recent(c.getLong(0),now,RfEvidence.FRESH)){
                        RegistryForms.error(owner,"No fresh saved BLE. Check the recorder and reopen.");return;
                    }
                }
                JSONObject test=new JSONObject().put("id",UUID.randomUUID().toString()).put("session",sid)
                    .put("started",now).put("items",new JSONArray(items)).put("references",new JSONArray(refs))
                    .put("marks",new JSONArray()).put("step",0);
                mark(test,0,"Baseline",now,false);
            });
        });
    }
    private void mark(JSONObject test,int step,String label,long now,boolean end) throws Exception {
        JSONArray marks=test.getJSONArray("marks");
        if(marks.length()>0 && now<=marks.getJSONObject(marks.length()-1).getLong("at")) throw new JSONException("clock");
        marks.put(new JSONObject().put("label",label).put("at",now).put("end",end).put("step",step));
        test.put("step",step);
        if(end)test.put("ended",now);
        android.content.ContentValues v=new android.content.ContentValues();
        v.put("name","isolation/v1/"+test.getString("id"));v.put("row",test.toString());
        ledger.getWritableDatabase().replaceOrThrow("receipt",null,v);
        show(()->{if(end)load(test);else timer(test);});
    }
    private void timer(JSONObject test) {
        LinearLayout box=RegistryForms.form(owner);
        int step=test.optInt("step");
        JSONArray items=test.optJSONArray("items"), marks=test.optJSONArray("marks");
        JSONObject last=marks.optJSONObject(marks.length()-1);
        TextView status=RegistryForms.text(box,"");
        String next=Isolation.phase(step+1,items);
        Button advance=button(box,"Mark "+next,()->{});
        Button moved=button(box,"Receiver moved",()->{});
        Button finish=button(box,"End test now",()->{});
        RegistryForms.text(box,"Keep Bluetooth on. Each tap saves the actual time. Ending the test leaves recording alone.");
        AlertDialog d=dialog("Isolation · "+Isolation.phase(step,items),box);
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Runnable tick=new Runnable(){
            boolean prompted;
            public void run(){
                if(!d.isShowing())return;
                long now=System.currentTimeMillis(), left=last.optLong("at")+Isolation.interval(step)-now;
                boolean expired=now>=until;
                advance.setEnabled(!expired);moved.setEnabled(!expired);
                status.setText(expired?"Recording deadline passed or run closed. End and review gaps.":
                    (left>0?(left+999)/1000+" s until "+next:"NOW · "+next+" · confirm when done"));
                if(!prompted && left<=0 && !expired){
                    prompted=true;status.announceForAccessibility(status.getText());
                    status.playSoundEffect(android.view.SoundEffectConstants.CLICK);
                }
                clock.postDelayed(this,500);
            }
        };
        d.setOnDismissListener(x->clock.removeCallbacks(tick));tick.run();
        for(Button b:new Button[]{advance,moved,finish}) b.setOnClickListener(v->{
            long now=System.currentTimeMillis();d.dismiss();
            boolean end=b==finish || (b==advance && step==items.length()*2);
            background(()->mark(test,b==advance?step+1:step,end?"End":b==moved?"Receiver moved":next,now,end));
        });
    }
    private void results(JSONObject test,String report){
        LinearLayout box=RegistryForms.form(owner);
        button(box,"Compare two raw addresses",()->compare(test));
        RegistryForms.text(box,report).setTextIsSelectable(true);
        dialog("Isolation · saved phases",box);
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
                JSONArray marks=test==null?null:test.optJSONArray("marks");
                long end=marks!=null && marks.length()>1?marks.optJSONObject(1).optLong("at"):0;
                if(!cutoff.isEmpty()){
                    java.time.ZoneId zone=java.time.ZoneId.systemDefault();
                    end=java.time.Instant.ofEpochMilli(data.get(a).points.firstKey()).atZone(zone)
                            .toLocalDate().atTime(java.time.LocalTime.parse(cutoff)).atZone(zone).toInstant().toEpochMilli();
                }
                String text=SignalComparison.compare(data.get(a),data.get(b),marks,end);
                boolean saved;
                try(Cursor c=ledger.getReadableDatabase().rawQuery("SELECT 1 FROM receipt WHERE name=?",new String[]{key})){saved=c.moveToFirst();}
                show(()->{
                    LinearLayout result=RegistryForms.form(owner);
                    RegistryForms.text(result,a+" / "+b+"\n"+text+"\nReview applies only to this pair in this survey.");
                    AlertDialog d=dialog("Pair evidence",result);
                    button(result,saved?"Undo verified relationship":"I verified these streams are related",()->{
                        d.dismiss();
                        background(()->{
                            if(saved)ledger.getWritableDatabase().delete("receipt","name=?",new String[]{key});
                            else ledger.receipt(key,new JSONObject().put("verified",true).put("at",System.currentTimeMillis()));
                        });
                    });
                });
            });
        });
        dialog("Pair comparison · local time",box);
    }
}
