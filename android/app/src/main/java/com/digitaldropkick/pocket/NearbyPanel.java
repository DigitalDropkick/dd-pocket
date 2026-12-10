package com.digitaldropkick.pocket;

import android.app.*;
import android.content.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.function.Consumer;
import org.json.JSONObject;

final class NearbyPanel {
    final Activity a;final PocketUi ui;final Consumer<JSONObject> details;final Runnable refresh;
    final PlaceControls places;
    final WifiRoles wifiRoles;
    final TextView headline,context,cycle;
    final RoundControls rounds;final ReceiverCamera camera;
    private EnvironmentState state;
    private boolean held;
    private AlertDialog chartDialog;
    private ReceiverChart chart;
    private TextView chartText;
    private final List<Button> sourceButtons=new ArrayList<>();

    NearbyPanel(Activity a,PocketUi ui,Consumer<JSONObject> details,Runnable refresh){
        this.a=a;this.ui=ui;this.details=details;this.refresh=refresh;
        camera=new ReceiverCamera(a,ui,details);places=new PlaceControls(a,ui);rounds=new RoundControls(a,ui,places);
        wifiRoles = new WifiRoles(a, ui);
        LinearLayout box=ui.panel(ui.body);
        ui.section(box,"Around me");
        headline=ui.text("Waiting for receiver readings",24,PocketUi.INK,true);box.addView(headline);
        context=ui.info(box,"Recent signals will appear here as the receivers hear them.");
        ui.button(box,"Wi-Fi networks and clients",true,wifiRoles::open);
        ui.pair(box,"Explore signals",this::groups,"Signal chart",this::graph);
        ui.pair(box,"Coverage cycle",rounds::open,"My places",places::open);
        ui.button(box,"Locations / Baselines",false,()->LocationActivity.open(a));
        cycle=ui.info(box,Rounds.status(a));
        ui.pair(box,"Camera overlay",camera::open,"Cycle evidence",places::cycleReport);
    }
    static String counts(NearbySignals data) {
        return data.verifiedAssets.size()+" verified assets heard · "+data.count(NearbySignals.Group.NEW)
                +" new to saved history · "+data.count(NearbySignals.Group.EARLIER)+" heard earlier";
    }
    private void set(TextView text,String value){if(!value.contentEquals(text.getText()))text.setText(value);}
    void show(EnvironmentState s,boolean frozen){
        wifiRoles.update(s, frozen);
        state=s;held=frozen;camera.update(s,frozen);NearbySignals data=s==null?null:s.nearby;
        set(headline,data==null?"Receiver readings unavailable":(frozen?"Held frame · ":"")+data.count(NearbySignals.Group.NOW)+" identities heard recently");
        set(context,data==null?"Receiver evidence unavailable":counts(data)+"\n"+data.count(NearbySignals.Group.STRONGER)
                +" stronger than their "+NearbySignals.distance(data.metres)+" calibration · "+data.count(NearbySignals.Group.UNRESOLVED)+" without a usable comparison");
        set(cycle,Rounds.status(a)+(Rounds.prefs(a).getBoolean("root",false)?"\n"+Rounds.prefs(a).getString("nativeNote",""):""));
        if(chartDialog!=null && chartDialog.isShowing())updateGraph();
    }
    private void groups(){
        if(state==null||state.nearby==null){RegistryForms.error(a,"Waiting for the observation engine");return;}
        NearbySignals n=state.nearby;
        LinearLayout f=RegistryForms.form(a);
        ui.info(f,"Each count represents a protocol and address heard by this receiver. An asset can advertise several identities. Rotating addresses can appear new.");
        AlertDialog d=new AlertDialog.Builder(a).setTitle("Explore signals").setView(RegistryForms.scroll(a,f)).setNegativeButton("Back",null).create();
        String[] titles={"Heard recently","Heard earlier in the last five minutes","New to saved history","Stronger than calibrated boundary","Overlaps calibrated boundary","Weaker than calibrated boundary","No usable boundary comparison"};
        for(NearbySignals.Group g:NearbySignals.Group.values())ui.button(f,titles[g.ordinal()]+" · "+n.count(g),false,()->{d.dismiss();list(titles[g.ordinal()],n.rows(g));});
        ui.info(f,"Boundary comparisons require a measurement of that exact BLE identity at the selected distance and fresh signal samples. Other signals still appear in the inventory.");
        ui.button(f,"Boundary · "+NearbySignals.distance(n.metres),false,()->{d.dismiss();chooseBoundary();});
        ui.button(f,"Calibrate an owned Bluetooth identity",false,()->{
            d.dismiss();a.startActivity(new Intent(a,CommandActivity.class).putExtra("section","Inventory").putExtra("ble_inventory",true));
        });
        d.show();
    }
    private void chooseBoundary(){
        String[] labels=new String[6];for(int m=10;m<=15;m++)labels[m-10]=NearbySignals.distance(m);
        new AlertDialog.Builder(a).setTitle("Measured BLE reference distance").setItems(labels,(d,i)->{
            a.getSharedPreferences("command-center",0).edit().putInt("perimeter",10+i).apply();refresh.run();
        }).setNegativeButton("Back",null).show();
    }
    private void list(String title,List<JSONObject> items){
        List<JSONObject> rows=new ArrayList<>(items);
        rows.sort(Comparator.comparingLong((JSONObject e)->e.optLong("at")).reversed());
        if(rows.isEmpty()){new AlertDialog.Builder(a).setTitle(title).setMessage("No matching measured identities in this frame.").setPositiveButton("Done",null).show();return;}
        String[] names=new String[rows.size()];long now=state.generated;
        for(int i=0;i<rows.size();i++){JSONObject e=rows.get(i);String name=e.optString("asset_name",e.optString("name"));
            names[i]=(name.isEmpty()?e.optString("addr"):name)+" · "+e.optString("src")+"\n"+e.optString("addr")+" · "
                    +(e.has("rssi")?e.optInt("rssi")+" dBm":"RSSI unavailable")+" · "+Math.max(0,(now-e.optLong("at"))/1000)+" s ago";}
        new AlertDialog.Builder(a).setTitle(title).setItems(names,(d,i)->details.accept(rows.get(i))).setNegativeButton("Back",null).show();
    }
    private void source(String src){
        if(state==null)return;List<JSONObject> matches=new ArrayList<>();
        for(JSONObject e:state.measurements)if(src.equals(e.optString("src")))matches.add(e);
        list(src+" · latest measured rows",matches);
    }
    private void graph(){
        LinearLayout f=ui.column();ui.pad(f,14,12,14,12);f.setBackgroundColor(PocketUi.BG);
        ui.section(f,"Signal strength over five minutes");
        chartText=ui.info(f,"Waiting for measured readings");
        chart=new ReceiverChart(a,ui,this::source);
        chart.setContentDescription("Five receiver lanes. Exact per-receiver readings are available in the buttons below.");
        int laneHeight=Math.max(ui.dp(305),(int)(a.getResources().getDisplayMetrics().scaledDensity*270));
        f.addView(chart,new LinearLayout.LayoutParams(-1,laneHeight));
        ui.info(f,"Each dot is the average received strength over 10 seconds. Bars span the lowest and highest measured values. Gaps have no measured RSSI. Values outside the −120 to −30 dBm axis remain in the readings.");
        sourceButtons.clear();
        for(String src:ReceiverChart.SOURCES)sourceButtons.add(ui.button(f,src,false,()->source(src)));
        ui.info(f,"For the camera overlay, select a Bluetooth LE reading, open the signal locator, then tap Camera locator.");
        chartDialog=new AlertDialog.Builder(a).setTitle("Signal chart").setView(RegistryForms.scroll(a,f)).setPositiveButton("Close",null).create();
        chartDialog.setOnDismissListener(d->{chartDialog=null;chart=null;sourceButtons.clear();});chartDialog.show();updateGraph();
    }
    void updateGraph(){
        chart.data(state);set(chartText,state==null?"Receiver data unavailable":(held?"Held reading":"Live")+" · "+new java.text.SimpleDateFormat("HH:mm:ss",Locale.getDefault()).format(new Date(state.generated))+" · sequence "+state.sequence);
        for(int i=0;i<sourceButtons.size();i++){String src=ReceiverChart.SOURCES[i];int dbm=0,rows=0;
            ReceiverChart.Bin[] bins=state==null?null:state.signalBins.get(src);
            if(bins!=null)for(ReceiverChart.Bin b:bins)if(b!=null){dbm+=b.n;rows+=b.rows;}
            set(sourceButtons.get(i),src+" · "+rows+" measured rows · "+dbm+" with RSSI");
        }
    }
    void background(){wifiRoles.dismiss();camera.close();if(chartDialog!=null)chartDialog.dismiss();}
    void close(){background();wifiRoles.close();places.close();}
}
