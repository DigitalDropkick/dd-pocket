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
    void open(){
        LinearLayout f=RegistryForms.form(a);
        SharedPreferences p=Rounds.prefs(a);
        boolean active=Rounds.active(a);
        TextView schedule=ui.info(f,Rounds.status(a));
        TextView nativeStatus=ui.info(f,p.getString("nativeNote","Native beacon slot has no receipt yet"));
        if(!p.getString("usbNote","").isEmpty())ui.info(f,p.getString("usbNote",""));
        if(active){
            ui.button(f,"Cycle evidence",false,places::cycleReport);
            AlertDialog monitor=new AlertDialog.Builder(a).setTitle("Coverage cycle").setView(RegistryForms.scroll(a,f))
                    .setNegativeButton("Close",null).setPositiveButton("Stop and save",(d,w)->
                        a.startService(new Intent(a,FieldCaptureService.class).setAction(Rounds.STOP))).create();
            Runnable update=new Runnable(){public void run(){
                if(!monitor.isShowing())return;
                schedule.setText(Rounds.status(a));nativeStatus.setText(p.getString("nativeNote","Awaiting receiver"));
                schedule.postDelayed(this,1000);
            }};
            monitor.setOnDismissListener(ignored->schedule.removeCallbacks(update));monitor.show();update.run();return;
        }
        Spinner cycle=RegistryForms.options(f,"Cycle interval","10 minutes","15 minutes");
        cycle.setSelection(p.getInt("cycle",10)==15?1:0);
        SurveyLocation location=new SurveyLocation(a,f);
        Spinner length=RegistryForms.options(f,"Recording duration","One cycle","30 minutes","1 hour","Until I stop");
        ui.info(f,"BLE listens continuously. Managed Wi-Fi requests a scan about once a minute when available. Android can throttle requests. Classic uses the last 30 seconds when Bluetooth is free.");
        CheckBox classic=choice(f,"Include Bluetooth Classic inquiry",false);
        boolean preferRoot=p.getBoolean("root",ReceiverPlace.selected(a)!=null);
        CheckBox gps=choice(f,"Record receiver GPS",preferRoot || p.getBoolean("roundGps",false));
        UsbManager manager=a.getSystemService(UsbManager.class);
        List<UsbDevice> radios=manager==null?Collections.emptyList():ReceiverService.radios(manager);
        List<String> choices=new ArrayList<>();choices.add("Off");
        for(UsbDevice usb:radios)choices.add("USB receiver "+usb.getDeviceId()+(manager.hasPermission(usb)?" · authorized":" · needs permission"));
        Spinner radio=RegistryForms.options(f,"LoRa receiver",choices.toArray(new String[0]));
        EditText antenna=RegistryForms.input(f,"Antenna label",a.getSharedPreferences("command-center",0).getString("antenna","mobile"));
        CheckBox root=choice(f,"Include guarded root Wi-Fi beacons each cycle",preferRoot);
        CheckBox paired=choice(f,"Reconnect my saved Bluetooth recovery link when a root slot needs it",p.getBoolean("cyclePan",true));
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
        root.setOnCheckedChangeListener((b,on)->{if(on)gps.setChecked(true);});
        ui.info(f,"Native Wi-Fi uses the root receiver on 2.4 and 5 GHz and briefly interrupts managed Wi-Fi. Readiness checks start 90 seconds into each cycle and retry every 15 seconds after a failed check. The run reserves time for capture and recovery. Cycle evidence shows the actual measurements and any condition that prevented capture.");
        AlertDialog d=new AlertDialog.Builder(a).setTitle("Coverage cycle").setView(RegistryForms.scroll(a,f)).setPositiveButton("Start cycle",null).setNegativeButton("Cancel",null).create();
        d.setOnDismissListener(ignored->savedLink.close());d.show();
        d.getButton(-1).setOnClickListener(v->{
            List<String> permissions=new ArrayList<>();
            for(String permission:new String[]{Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT,Manifest.permission.ACCESS_FINE_LOCATION})
                if(a.checkSelfPermission(permission)!=PackageManager.PERMISSION_GRANTED)permissions.add(permission);
            if(permissions.contains(Manifest.permission.ACCESS_FINE_LOCATION))permissions.add(Manifest.permission.ACCESS_COARSE_LOCATION);
            if(!permissions.isEmpty()){a.requestPermissions(permissions.toArray(new String[0]),71);return;}
            int minutes=cycle.getSelectedItemPosition()==0?10:15;
            boolean withRoot=root.isChecked(),withGps=gps.isChecked();
            ReceiverPlace place=ReceiverPlace.selected(a);
            if(withRoot && place==null){places.open(refresh);return;}
            if(withRoot && !withGps){RegistryForms.error(a,"Enable Record receiver GPS for guarded root Wi-Fi.");return;}
            if(withRoot && RoundNative.busy(a)){RegistryForms.error(a,"Previous native Wi-Fi work or a recovery guard is active. Open Advanced Wi-Fi to verify recovery first.");return;}
            String label=antenna.getText().toString().trim();
            if(!label.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,39}")){antenna.setError("Use a short antenna name with letters, numbers, underscores or dashes.");return;}
            UsbDevice selected=radio.getSelectedItemPosition()==0?null:radios.get(radio.getSelectedItemPosition()-1);
            if(selected!=null&&!manager.hasPermission(selected)){
                RegistryForms.error(a,"Use Live’s USB permission control for this radio, then start the cycle.");return;
            }
            Intent i=new Intent(a,FieldCaptureService.class).setAction(Rounds.ACTION).putExtra("locationChoice",location.token())
                    .putExtra("cycle",minutes).putExtra("minutes",new int[]{minutes,30,60,0}[length.getSelectedItemPosition()])
                    .putExtra("classic",classic.isChecked()).putExtra("radio",selected!=null).putExtra("device",selected==null?-1:selected.getDeviceId())
                    .putExtra("antenna",label).putExtra("gps",withGps).putExtra("root",withRoot).putExtra("cyclePan",withRoot && paired.isChecked()).putExtra("rootSite",place==null?"":place.name);
            Runnable go=()->{try{a.startForegroundService(i);d.dismiss();}catch(RuntimeException failure){RegistryForms.error(a,"Android declined the recording service.");}};
            if(withRoot)new AlertDialog.Builder(a).setTitle("Authorize recurring monitor mode at "+place.name+"?")
                    .setMessage("Each cycle can briefly interrupt the OnePlus Wi-Fi connection for a two-frequency beacon survey. "+(paired.isChecked()?"Pocket may request the already-paired Bluetooth network for your saved peer. ":"")+"The peer must reply before capture. Stop and save ends the schedule.")
                    .setPositiveButton("Authorize this run",(dialog,w)->go.run()).setNegativeButton("Cancel",null).show();
            else go.run();
        });
    }
}
