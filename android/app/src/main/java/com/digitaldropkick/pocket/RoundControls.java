package com.digitaldropkick.pocket;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.hardware.usb.*;
import android.widget.*;
import java.util.*;

final class RoundControls {
    final Activity a;final PocketUi ui;final PlaceControls places;
    RoundControls(Activity a,PocketUi ui,PlaceControls places){this.a=a;this.ui=ui;this.places=places;}
    CheckBox choice(LinearLayout f,String label,boolean selected){
        CheckBox box=new CheckBox(a);box.setText(label);box.setChecked(selected);f.addView(box);return box;
    }
    static void openFrom(Activity a,PocketUi ui) {
        PlaceControls places=new PlaceControls(a,ui);
        new RoundControls(a,ui,places).open(places::close);
    }

    static void labelShortcut(Activity a,TextView button) {
        SharedPreferences prefs=Rounds.prefs(a);
        SharedPreferences.OnSharedPreferenceChangeListener listener=(store,key)->{
            if ("id".equals(key)) button.setText(Rounds.active(a)?"Manage collection cycle":"Start collection cycle");
        };
        button.addOnAttachStateChangeListener(new android.view.View.OnAttachStateChangeListener(){
            public void onViewAttachedToWindow(android.view.View v){prefs.registerOnSharedPreferenceChangeListener(listener);listener.onSharedPreferenceChanged(prefs,"id");}
            public void onViewDetachedFromWindow(android.view.View v){prefs.unregisterOnSharedPreferenceChangeListener(listener);}
        });
        if(button.isAttachedToWindow())prefs.registerOnSharedPreferenceChangeListener(listener);
        listener.onSharedPreferenceChanged(prefs,"id");
    }

    void open(){open(()->{});}
    private void open(Runnable closed){
        LinearLayout f=RegistryForms.form(a);
        SharedPreferences p=Rounds.prefs(a);
        boolean active=Rounds.active(a);
        TextView schedule=ui.info(f,Rounds.status(a));
        TextView nativeStatus=ui.info(f,p.getString("nativeNote","Native beacon slot has no receipt yet"));
        if(!p.getString("usbNote","").isEmpty())ui.info(f,p.getString("usbNote",""));
        if(active){
            ui.pair(f,"Cycle evidence",places::cycleReport,"Operator context",()->OperatorContextActivity.open(a));

            AlertDialog monitor=new AlertDialog.Builder(a).setTitle("Coverage cycle").setView(RegistryForms.scroll(a,f))
                    .setNegativeButton("Close",null).setPositiveButton("Stop and save",(d,w)->
                        a.startService(new Intent(a,FieldCaptureService.class).setAction(Rounds.STOP))).create();
            Runnable update=new Runnable(){public void run(){
                if(!monitor.isShowing())return;
                schedule.setText(Rounds.status(a));nativeStatus.setText(p.getString("nativeNote","Awaiting receiver"));
                schedule.postDelayed(this,1000);
            }};
            monitor.setOnDismissListener(ignored->{schedule.removeCallbacks(update);closed.run();});monitor.show();update.run();return;
        }
        Spinner cycle=RegistryForms.options(f,"Cycle interval","10 minutes","15 minutes");
        cycle.setSelection(p.getInt("cycle",10)==15?1:0);
        SurveyLocation location=new SurveyLocation(a,f);
        Spinner length=RegistryForms.options(f,"Recording duration","One cycle","30 minutes","1 hour","Until I stop");
        int lastDuration=p.getInt("roundMinutes",-1);
        length.setSelection(lastDuration==0?3:lastDuration==60?2:lastDuration==30?1:0);
        ui.info(f,"BLE listens continuously. Managed Wi-Fi requests a scan about once a minute when available. Android can throttle requests. Classic uses the last 30 seconds when Bluetooth is free.");
        CheckBox classic=choice(f,"Include Bluetooth Classic inquiry",p.getBoolean("classic",false));
        boolean preferRoot=p.getBoolean("root",ReceiverPlace.selected(a)!=null);
        CheckBox gps=choice(f,"Record receiver GPS",preferRoot || p.getBoolean("roundGps",false));
        UsbManager manager=a.getSystemService(UsbManager.class);
        List<UsbDevice> radios=manager==null?Collections.emptyList():ReceiverService.radios(manager);
        List<String> choices=new ArrayList<>();choices.add("Off");
        for(UsbDevice usb:radios)choices.add("USB receiver "+usb.getDeviceId()+(manager.hasPermission(usb)?" · authorized":" · needs permission"));
        if(radios.isEmpty())choices.add("Requested · no USB receiver attached");
        if(radios.size()>1)choices.add("Choose one USB receiver…");
        Spinner radio=RegistryForms.options(f,"LoRa receiver",choices.toArray(new String[0]));
        if(p.getBoolean("wantCycleUsb",p.getBoolean("roundRadio",false))){
            int selection=radios.size()<=1?1:choices.size()-1;
            for(int n=0;n<radios.size();n++)if(radios.get(n).getDeviceId()==p.getInt("roundDevice",-1))selection=n+1;
            radio.setSelection(selection);
        }
        EditText antenna=RegistryForms.input(f,"Antenna label",p.getString("roundAntenna",a.getSharedPreferences("command-center",0).getString("antenna","mobile")));
        CheckBox root=choice(f,"Include guarded root Wi-Fi beacons each cycle",preferRoot);
        Spinner rootPlan=RegistryForms.options(f,"Root Wi-Fi listening time per cycle",BeaconPlan.labels());
        BeaconPlan lastPlan=BeaconPlan.fromId(p.getString("rootProfile","quick"));
        rootPlan.setSelection(lastPlan==null?BeaconPlan.QUICK.ordinal():lastPlan.ordinal());
        rootPlan.setEnabled(preferRoot);
        CheckBox paired=choice(f,"Reconnect my saved Bluetooth recovery link when a root slot needs it",p.getBoolean("cyclePan",true));
        if(radios.isEmpty())ui.info(f,"USB LoRa unavailable · attach a supported radio to include it.");
        TextView presetStatus=ui.info(f,"");
        Button all=ui.action("Select all interfaces",false,()->{
            classic.setChecked(true);gps.setChecked(true);root.setChecked(true);
            if(radios.size()<=1)radio.setSelection(1);
            if(radios.size()>1 && radio.getSelectedItemPosition()==0)radio.setSelection(choices.size()-1);
            String usb=radios.isEmpty()?"USB LoRa unavailable":radios.size()>1?"Select one attached USB LoRa receiver":"USB LoRa selected";
            presetStatus.setText("All-interface preset applied. "+usb+". You can adjust the selections below.");
        });
        f.addView(all,2);
        f.removeView(presetStatus);f.addView(presetStatus,3);
        if(!p.getString("lastRun","").isEmpty())
            f.addView(ui.action("Review last cycle",false,places::cycleReport),4);
        SavedLinkCheck savedLink=new SavedLinkCheck(a,ui,f);
        TextView placeStatus=ui.info(f,"");
        Runnable refresh=()->{
            ReceiverPlace place=ReceiverPlace.selected(a);
            if(place==null){placeStatus.setText("Choose a saved location for guarded root Wi-Fi. Other receivers can run without a footprint.");return;}
            String problem=place.gateProblem(a);
            placeStatus.setText("Root Wi-Fi footprint · "+place.name+" · "+(int)place.radius+" m\n"
                    +(problem.isEmpty()?"Receiver GPS inside the footprint":problem));
        };
        refresh.run();
        ui.button(f,"Choose receiver place",false,()->places.open(refresh));
        ui.button(f,"Review footprint radius",false,()->{
            ReceiverPlace place=ReceiverPlace.selected(a);
            if(place==null)places.open(refresh);else places.radius(place,refresh);
        });
        root.setOnCheckedChangeListener((b,on)->{rootPlan.setEnabled(on);if(on)gps.setChecked(true);});
        ui.info(f,"Native Wi-Fi uses the root receiver on 2.4 and 5 GHz and briefly interrupts managed Wi-Fi. Readiness checks start 90 seconds into each cycle and retry every 15 seconds after a failed check. The run reserves time for capture and recovery. Cycle evidence shows the actual measurements and any condition that prevented capture.");
        AlertDialog d=new AlertDialog.Builder(a).setTitle("Coverage cycle").setView(RegistryForms.scroll(a,f)).setPositiveButton("Start cycle",null).setNegativeButton("Cancel",null).create();
        d.setOnDismissListener(ignored->{savedLink.close();closed.run();});d.show();
        d.getButton(-1).setOnClickListener(v->{
            List<String> permissions=new ArrayList<>();
            for(String permission:new String[]{Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT,Manifest.permission.ACCESS_FINE_LOCATION})
                if(a.checkSelfPermission(permission)!=PackageManager.PERMISSION_GRANTED)permissions.add(permission);
            if(permissions.contains(Manifest.permission.ACCESS_FINE_LOCATION))permissions.add(Manifest.permission.ACCESS_COARSE_LOCATION);
            if(!permissions.isEmpty()){presetStatus.setText("Allow Nearby devices and precise location, then tap Start cycle again.");a.requestPermissions(permissions.toArray(new String[0]),71);return;}
            int minutes=cycle.getSelectedItemPosition()==0?10:15;
            boolean withRoot=root.isChecked(),withGps=gps.isChecked();
            BeaconPlan plan=BeaconPlan.values()[rootPlan.getSelectedItemPosition()];
            ReceiverPlace place=ReceiverPlace.selected(a);
            if(withRoot && place==null){places.open(refresh);return;}
            if(withRoot && !withGps){RegistryForms.error(a,"Enable Record receiver GPS for guarded root Wi-Fi.");return;}
            if(withRoot && RoundNative.busy(a)){RegistryForms.error(a,"Previous native Wi-Fi work or a recovery guard is active. Open Advanced Wi-Fi to verify recovery first.");return;}
            String label=antenna.getText().toString().trim();
            if(!label.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,39}")){antenna.setError("Use a short antenna name with letters, numbers, underscores or dashes.");return;}
            int deviceChoice=radio.getSelectedItemPosition();
            if(!radios.isEmpty() && deviceChoice>radios.size()){radio.performClick();return;}
            boolean usbRequested=deviceChoice>0;
            UsbDevice selected=usbRequested && !radios.isEmpty()?radios.get(deviceChoice-1):null;
            if(usbRequested && radios.isEmpty() && !ReceiverService.radios(manager).isEmpty()){
                RegistryForms.error(a,"A receiver was attached. Reopen cycle settings to select it.");return;
            }
            if(selected!=null && !ReceiverService.radios(manager).contains(selected)){
                RegistryForms.error(a,"The selected USB receiver was disconnected. Reopen the cycle settings to refresh receivers.");return;
            }
            if(selected!=null && !manager.hasPermission(selected)){
                try {
                    UsbGrant.request(a,manager,selected);
                    presetStatus.setText("Approve Android’s USB prompt, then tap Start cycle again.");
                } catch(RuntimeException unavailable) {
                    presetStatus.setText("USB receiver unavailable. Reopen the cycle after attaching the radio.");
                }
                return;
            }
            Intent i=new Intent(a,FieldCaptureService.class).setAction(Rounds.ACTION).putExtra("locationChoice",location.token())
                    .putExtra("cycle",minutes).putExtra("minutes",new int[]{minutes,30,60,0}[length.getSelectedItemPosition()])
                    .putExtra("usbUnavailable",usbRequested && radios.isEmpty())
                    .putExtra("rootProfile",plan.id)
                    .putExtra("classic",classic.isChecked()).putExtra("radio",selected!=null).putExtra("device",selected==null?-1:selected.getDeviceId())
                    .putExtra("antenna",label).putExtra("gps",withGps).putExtra("root",withRoot).putExtra("cyclePan",withRoot && paired.isChecked()).putExtra("rootSite",place==null?"":place.name);
            Runnable go=()->{
                try { a.startForegroundService(i);d.dismiss(); }
                catch(RuntimeException failure){RegistryForms.error(a,"Android declined the recording service.");}
            };
            if(withRoot)new AlertDialog.Builder(a).setTitle("Authorize recurring monitor mode at "+place.name+"?")
                    .setMessage("Each cycle interrupts managed Wi-Fi for "+plan.label+" of planned listening, plus setup and restoration. "+(paired.isChecked()?"Pocket may request the already-paired Bluetooth network if your saved peer uses it. ":"")+"The local recovery peer must reply before capture. Internet is optional. Stop and save ends the schedule.")
                    .setPositiveButton("Authorize this run",(dialog,w)->go.run()).setNegativeButton("Cancel",null).show();
            else go.run();
        });
    }
}
