package com.digitaldropkick.pocket;

import android.Manifest;
import android.app.*;
import android.content.pm.PackageManager;
import android.location.*;
import android.os.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;

final class PlaceControls {
    private final Activity a;
    private final PocketUi ui;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private Future<?> running;
    private CancellationSignal gpsRequest;
    PlaceControls(Activity a,PocketUi ui){this.a=a;this.ui=ui;}
    void close(){if(gpsRequest!=null)gpsRequest.cancel();if(running!=null)running.cancel(true);worker.shutdownNow();}
    void open(){open(null);}
    void open(Runnable onSelected){
        LinearLayout f=RegistryForms.form(a);
        ReceiverPlace selected=ReceiverPlace.selected(a);
        ui.info(f,selected==null?"Choose a named place for your receiver.":"Selected place · "+selected.name+" · "+(int)selected.radius+" m receiver footprint");
        ui.info(f,"A reading belongs here when a recent receiver GPS fix and its accuracy fit inside the footprint. Equipment ownership and frozen baselines are managed separately.");
        AlertDialog dialog=new AlertDialog.Builder(a).setTitle("My places").setView(RegistryForms.scroll(a,f)).setNegativeButton("Close",null).create();
        if(selected!=null && onSelected==null){
            ui.button(f,"View readings collected here",true,()->{dialog.dismiss();period(selected);});
            ui.button(f,"Change footprint radius",false,()->{dialog.dismiss();radius(selected,this::open);});
        }
        Runnable done=onSelected==null?this::open:onSelected;
        TextView loading=ui.info(f,"Loading saved locations…");
        LinearLayout choices=RegistryForms.form(a); f.addView(choices);
        ui.button(f,"Define a receiver place",false,()->{dialog.dismiss();define("",done);});
        dialog.show();
        worker.execute(()->{
            Map<String,String> sites=new TreeMap<>();
            Set<String> grouped=new HashSet<>();
            boolean read=true;
            try(RfLedger db=new RfLedger(a,false)){
                LocationBook.State state=LocationBook.read(db.getReadableDatabase(),Long.MAX_VALUE);
                sites.putAll(state.labels);
                grouped.addAll(state.groups.keySet());
            }catch(Exception failure){read=false;}
            final boolean available=read;
            a.runOnUiThread(()->{
                if(a.isDestroyed() || !dialog.isShowing())return;
                loading.setText(available?"Saved locations and receiver footprints":"Saved location history unavailable. Existing receiver footprints are listed.");
                Set<String> shown=new HashSet<>();
                for(Map.Entry<String,String> e:sites.entrySet()){
                    String key=e.getKey();ReceiverPlace p=ReceiverPlace.forSite(a,key);
                    if(p!=null)shown.add(p.name);
                    String label=e.getValue()+(p==null?" · Set GPS footprint":" · "+(int)p.radius+" m");
                    ui.button(choices,label,false,()->{
                        dialog.dismiss();
                        if(p==null)define(key,done);else select(p,done);
                    });
                }
                for(String key:ReceiverPlace.names(a))if(!shown.contains(key) && !grouped.contains(key.toLowerCase(Locale.ROOT))){
                    ReceiverPlace p=ReceiverPlace.read(a,key);
                    if(p!=null)ui.button(choices,key+" · "+(int)p.radius+" m",false,()->{dialog.dismiss();select(p,done);});
                }
            });
        });
    }
    private void select(ReceiverPlace p,Runnable done){
        ReceiverPlace.prefs(a).edit().putString("selected",p.name).apply();
        done.run();
    }
    private boolean activeRootPlace(ReceiverPlace place){
        return Rounds.active(a) && Rounds.prefs(a).getBoolean("root",false)
                && place.name.equals(Rounds.prefs(a).getString("rootSite",""));
    }
    void radius(ReceiverPlace place,Runnable done){
        if(activeRootPlace(place)){
            RegistryForms.error(a,"Stop and save the active root Wi-Fi cycle before changing its authorized area.");return;
        }
        int[] metres={15,25,50,100,250};String[] labels=new String[metres.length];
        for(int n=0;n<metres.length;n++)labels[n]=metres[n]+" m";
        LinearLayout f=RegistryForms.form(a);
        ui.info(f,place.name+" · GPS centre uncertainty "+String.format(Locale.ROOT,"%.1f m",place.centreError)+". Changing the radius keeps the saved centre and original observations. It affects future GPS matching and guarded Wi-Fi cycles at this place.");
        Spinner options=RegistryForms.options(f,"Receiver footprint",labels);
        for(int n=0;n<metres.length;n++)if(place.radius==metres[n])options.setSelection(n);
        AlertDialog d=new AlertDialog.Builder(a).setTitle("Change footprint radius").setView(RegistryForms.scroll(a,f)).setPositiveButton("Save radius",null).setNegativeButton("Cancel",null).create();
        d.show();d.getButton(-1).setOnClickListener(v->{
            if(activeRootPlace(place)){
                RegistryForms.error(a,"Stop the active root cycle before changing its area.");return;
            }
            int radius=metres[options.getSelectedItemPosition()];
            if(place.centreError>=radius){RegistryForms.error(a,"The centre uncertainty already covers this radius.");return;}
            try{new ReceiverPlace(place.name,place.lat,place.lon,radius,place.centreError).save(a);d.dismiss();done.run();}
            catch(Exception failure){RegistryForms.error(a,"The receiver footprint could not be saved.");}
        });
    }
    void define(String site,Runnable done){
        LinearLayout f=RegistryForms.form(a);
        EditText name=RegistryForms.input(f,"Place name",site);name.setHint("Home");
        if(!site.isEmpty())name.setEnabled(false);
        EditText lat=RegistryForms.input(f,"Centre latitude",""), lon=RegistryForms.input(f,"Centre longitude","");
        EditText error=RegistryForms.input(f,"Centre uncertainty in metres","");error.setHint("Enter a measured uncertainty");
        Spinner radius=RegistryForms.options(f,"Receiver footprint","15 m","25 m","50 m","100 m","250 m");
        TextView status=ui.info(f,"Use a current GPS fix or supply known coordinates and their uncertainty.");
        ui.button(f,"Use my current receiver GPS",false,()->{
            if(a.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED){
                a.requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION,Manifest.permission.ACCESS_FINE_LOCATION},71);
                status.setText("Grant precise location, then tap again.");return;
            }
            if(gpsRequest!=null)gpsRequest.cancel();CancellationSignal cancel=new CancellationSignal();gpsRequest=cancel;
            LocationManager location=a.getSystemService(LocationManager.class);
            if(location==null||!location.isProviderEnabled(LocationManager.GPS_PROVIDER)){status.setText("GPS is unavailable. Enable Location or enter known coordinates.");return;}
            status.setText("Waiting up to 20 seconds for receiver GPS");
            new Handler(Looper.getMainLooper()).postDelayed(()->{if(cancel==gpsRequest){cancel.cancel();gpsRequest=null;status.setText("GPS timed out. Try closer to a window or enter known coordinates.");}},20000);
            try{location.getCurrentLocation(LocationManager.GPS_PROVIDER,cancel,a.getMainExecutor(),l->{
                if(cancel!=gpsRequest)return;gpsRequest=null;
                long age=l==null?-1:SystemClock.elapsedRealtime()-l.getElapsedRealtimeNanos()/1000000;
                if(l==null||!l.hasAccuracy()||l.isMock()||age<0||age>ReceiverPlace.MAX_FIX_AGE){status.setText("No recent measured GPS fix. Try again.");return;}
                lat.setText(String.valueOf(l.getLatitude()));lon.setText(String.valueOf(l.getLongitude()));error.setText(String.valueOf(l.getAccuracy()));
                status.setText("Receiver fix acquired. Check the footprint before saving.");
            });}catch(SecurityException e){status.setText("Precise location permission is needed.");}
        });
        AlertDialog d=new AlertDialog.Builder(a).setTitle("Define receiver place").setView(RegistryForms.scroll(a,f))
                .setPositiveButton("Save place",null).setNegativeButton("Cancel",null).create();
        d.setOnDismissListener(ignore->{if(gpsRequest!=null){gpsRequest.cancel();gpsRequest=null;}});
        d.show();d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                String key=name.getText().toString().trim();
                for(String existing:ReceiverPlace.names(a))if(existing.equalsIgnoreCase(key)){name.setError("A place with this name already exists");return;}
                int m=new int[]{15,25,50,100,250}[radius.getSelectedItemPosition()];
                ReceiverPlace p=new ReceiverPlace(key,Double.parseDouble(lat.getText().toString()),Double.parseDouble(lon.getText().toString()),m,Double.parseDouble(error.getText().toString()));
                if(p.centreError>=m){status.setText("Centre uncertainty covers the footprint. Choose a larger radius or a more accurate fix.");return;}
                p.save(a);d.dismiss();done.run();
            }catch(Exception invalid){status.setText("Enter a name, valid coordinates and a non-negative uncertainty.");}
        });
    }
    void cycleReport(){
        SharedPreferencesView view=new SharedPreferencesView(a);
        if(view.run.isEmpty()){RegistryForms.error(a,"Start a coverage cycle to see its receiver evidence.");return;}
        String[] intervals=view.last==0?new String[]{"Current or last cycle"}:new String[]{"Current or last cycle","Previous cycle"};
        new AlertDialog.Builder(a).setTitle("Cycle evidence").setItems(intervals,(which,index)->{
            long cycle=view.last-index, first=view.start+cycle*view.period,end=Math.min(view.end+1,first+view.period);
            TextView text=ui.text("Counting saved measurements…",15,PocketUi.INK,false);
            LinearLayout box=ui.column();ui.pad(box,16,12,16,12);box.setBackgroundColor(PocketUi.BG);box.addView(text);
            AlertDialog dialog=new AlertDialog.Builder(a).setTitle("Cycle "+(cycle+1)+" · coverage").setView(RegistryForms.scroll(a,box))
                    .setNeutralButton("Operator context",(button,w)->OperatorContextActivity.open(a,first,end,""))
                    .setPositiveButton("Close",null).create();
            dialog.show();
            worker.submit(()->{
                String message;
                try(RfLedger db=new RfLedger(a.getApplicationContext(),false)){
                    StringBuilder s=new StringBuilder();
                    for(Map.Entry<String,CycleCoverage.Evidence> entry:CycleCoverage.read(db.getReadableDatabase(),view.run,first,end).entrySet()){
                        CycleCoverage.Evidence e=entry.getValue();
                        s.append(entry.getKey()).append("\n").append("Receiver GPS".equals(entry.getKey())?e.rows+" recorded fixes":e.text()).append("\n\n");
                        if(RfEvidence.LORA.equals(entry.getKey())){
                            String note=Rounds.prefs(a).getString("usbNote","");
                            if(!note.isEmpty())s.append(note).append("\n\n");
                        }
                        if(RfEvidence.NATIVE.equals(entry.getKey())){
                            String note=RoundNative.report(Rounds.prefs(a),view.run,cycle);
                            if(note.isEmpty())note=Rounds.prefs(a).getBoolean("root",false)
                                    ?"No native slot status recorded for this interval":"Native Wi-Fi was off for this run";
                            s.append(note).append("\n\n");
                        }
                    }
                    message=s.toString().trim();
                }catch(Exception ex){message="Coverage evidence unavailable";}
                final String value=message;a.runOnUiThread(()->{if(dialog.isShowing())text.setText(value);});
            });
        }).setNegativeButton("Close",null).show();
    }
    static final class SharedPreferencesView {
        final String run;final long start,end,period,last;
        SharedPreferencesView(Activity a){
            android.content.SharedPreferences p=Rounds.prefs(a);run=p.getString("lastRun","");
            start=p.getLong("wallStart",0);long stop=p.getLong("wallEnd",0);end=stop==0?System.currentTimeMillis():stop;
            period=p.getInt("cycle",10)*Rounds.MINUTE;last=Math.max(0,end-start-(stop==0?0:1))/period;
        }
    }
    void period(ReceiverPlace place){
        new AlertDialog.Builder(a).setTitle(place.name+" · saved receiver readings")
                .setItems(new String[]{"Last 24 hours","Last seven days","All retained dates"},(d,i)->analyze(place,i))
                .setNegativeButton("Back",(d,w)->open()).show();
    }
    private void analyze(ReceiverPlace place,int period){
        long until=System.currentTimeMillis(),since=period==2?0:until-(period==0?1L:7L)*86400000L;
        LinearLayout f=RegistryForms.form(a);TextView t=ui.info(f,"Reading the local journals…");
        AlertDialog d=new AlertDialog.Builder(a).setTitle(place.name+" · measured here")
                .setView(RegistryForms.scroll(a,f)).setPositiveButton("Done",null).create();
        d.setOnDismissListener(x->{if(running!=null)running.cancel(true);});d.show();
        running=worker.submit(()->{
            String result;
            try(RfLedger db=new RfLedger(a.getApplicationContext(),false)){
                ReceiverPlace.Summary s=place.summarize(db.getReadableDatabase(),since,until);
                StringBuilder text=new StringBuilder("Receiver footprint · ").append((int)place.radius).append(" m\n");
                java.text.DateFormat clock=java.text.DateFormat.getDateTimeInstance();
                for(Map.Entry<String,ReceiverPlace.Count> entry:s.sources.entrySet()){
                    ReceiverPlace.Count c=entry.getValue();text.append("\n").append(entry.getKey()).append("  ·  ").append(c.matched)
                            .append(" rows here · ").append(c.samples).append(" samples · ").append(c.identities.size()).append(" identities");
                    if(c.matched>0)text.append("\n").append(clock.format(new Date(c.first))).append(" – ").append(clock.format(new Date(c.last)));
                    text.append('\n');
                }
                text.append("\nAll receivers · ").append(s.outcomes[1]).append(" overlap the edge · ").append(s.outcomes[2])
                        .append(" outside · ").append(s.outcomes[3]).append(" without a usable recent fix · ").append(s.unproven)
                        .append(" without local receiver provenance.\nGPS uses a preceding fix up to 15 s old. Counts come from saved local journals.");
                result=text.toString();
            }catch(Exception failure){result="Could not read saved receiver evidence · "+failure.getClass().getSimpleName();}
            final String message=result;a.runOnUiThread(()->{if(d.isShowing()&&!a.isDestroyed())t.setText(message);});
        });
    }
}
