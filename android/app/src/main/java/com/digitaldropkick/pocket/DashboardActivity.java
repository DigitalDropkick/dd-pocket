package com.digitaldropkick.pocket;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputFilter;
import android.widget.EditText;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

public final class DashboardActivity extends Activity {
    private static final String PERMISSION = "com.termux.permission.RUN_COMMAND";
    private static final String PREFIX = "/data/data/com.termux/files/usr/bin/";
    private static final String HOME = "/data/data/com.termux/files/home";
    private static final int GRANT = 21, MAX_REPORT_BYTES = 1024 * 1024;
    PocketUi ui;
    LocalReports library;
    private LinearLayout content;
    private String page="Home", latestBle="", message="", pendingResult="";
    private Bundle inventoryState;
    private ObservationList inventoryList;
    private String inventorySource="Wi-Fi";
    private ReportModel bluetoothInventory;
    private boolean readingInventory;
    private boolean resumed;
    private int libraryGeneration;
    private final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable poll=new Runnable(){public void run(){
        if(!resumed)return;
        consumeResult();
        if(field!=null)field.refresh();
        boolean active=field!=null&&field.records[1]!=null&&ReportModel.active(field.records[1].optString("status"));
        handler.postDelayed(this,!pendingResult.isEmpty()?1000:active?5000:30000);
    }};
    private TextView status;
    private boolean backendMatches;
    private FieldDashboard field;

    enum Tool {
        OBSERVE_24("Observe 2.4 GHz / 60 seconds", "monobserve --authorized 2412 60", "Configured lab AP only. Temporarily disconnects Wi-Fi."),
        OBSERVE_5("Observe 5 GHz / 60 seconds", "monobserve --authorized 5200 60", "Configured lab AP only. Temporarily disconnects Wi-Fi."),
        HOME_SURVEY("Survey home / save inventory", "monscan --authorized --site home", "Temporarily disconnects Wi-Fi and imports a survey for the home site."),
        REGENERATE("Regenerate latest survey reports", "monreport", "Rewrites the latest survey's local inventory.json and inventory.csv."),
        PCAP("Open PCAP analysis / FieldKit", "fieldkit", "Use option 13 to select a saved capture."),
        HISTORY("Home survey history", "moninventory history home", "Reads survey history for the home site."),
        BASELINE("Check home / normal baseline", "monbaseline check home normal", "Requires an approved reference named normal at the home site."),
        RECOVER("Restore normal Wi-Fi", "wifiup", "Restores managed Wi-Fi. Stop any active radio session first.");

        final String title, command, note;
        Tool(String title, String command, String note) {
            this.title = title;
            this.command = command;
            this.note = note;
        }
    }

    static boolean matchesBackend(String line) {
        return ("dd-pocket-backend-v1 " + BuildConfig.BACKEND_ID).equals(line.trim());
    }

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        if(Intent.ACTION_MAIN.equals(getIntent().getAction()) && getIntent().hasCategory(Intent.CATEGORY_LAUNCHER)){
            startActivity(new Intent(this,CommandActivity.class));finish();return;
        }
        String entry=getIntent().getStringExtra("page");
        if(java.util.Arrays.asList("Wi-Fi","Baselines","Inventory","Integration").contains(entry))page=entry;
        if(state!=null){page=state.getString("page","Home");pendingResult=state.getString("pending","");inventoryState=state.getBundle("inventory");inventorySource=state.getString("source","Wi-Fi");}
        library=new LocalReports(getFilesDir().toPath());field=new FieldDashboard(this);draw();
    }
    @Override protected void onSaveInstanceState(Bundle b){
        super.onSaveInstanceState(b);b.putString("page",page);b.putString("pending",pendingResult);b.putString("source",inventorySource);
        if(inventoryList!=null){inventoryState=new Bundle();inventoryList.save(inventoryState);}
        if(inventoryState!=null)b.putBundle("inventory",inventoryState);
    }
    @Override public void onBackPressed(){if(page.equals("Home"))super.onBackPressed();else navigate("Home");}
    private void navigate(String next){page=next;message="";inventoryState=null;draw();}
    private void draw(){
        inventoryList=null;
        ui=new PocketUi(this,page.equals("Home")?"Dashboard":page,page.equals("Home")?null:()->navigate("Home"));
        content=ui.body;content.setFocusableInTouchMode(true);status=ui.info(content,message);
        status.setVisibility(message.isEmpty()?android.view.View.GONE:android.view.View.VISIBLE);
        switch(page){
            case "Wi-Fi":wifi();break;
            case "Baselines":baselines();break;
            case "Inventory":inventory();break;
            case "Integration":integration();break;
            default:home();
        }
        ui.divider(ui.root);LinearLayout nav=ui.row();nav.setBackgroundColor(PocketUi.BG);ui.root.addView(nav);
        for(String route:new String[]{"Home","Baselines","Inventory","Reports"}){
            boolean current=page.equals(route);
            TextView tab=ui.text(route,14,current?PocketUi.ACCENT:PocketUi.MUTED,current);
            tab.setGravity(android.view.Gravity.CENTER);tab.setMinimumHeight(ui.dp(54));tab.setSelected(current);
            ui.touch(tab,current?PocketUi.GREEN:PocketUi.BG,0,()->{if(route.equals("Reports"))archive(false);else navigate(route);});
            nav.addView(tab,new LinearLayout.LayoutParams(0,-2,1));
        }
    }
    void notice(String value){message=value;status.setText(value);status.setVisibility(android.view.View.VISIBLE);status.announceForAccessibility(value);}
    private void archive(boolean bleOnly){startActivity(new Intent(this,BleArchiveActivity.class).putExtra("ble_only",bleOnly));}
    private void bluetooth(){startActivity(new Intent(this,MainActivity.class));}
    private static String v(JSONObject j,String key,String none){return ReportModel.value(j,key,none);}
    private void health(LinearLayout parent,boolean stages){
        JSONObject h=field.records[0];String outcome=v(h,"outcome","unknown");
        boolean verified="verified".equals(outcome);
        String target=v(h,"recovery_target","connected");
        verified &= ("connected".equals(target)||"associated".equals(target)||"managed".equals(target))
                && "verified".equals(v(h,"driver","unknown")) && "verified".equals(v(h,"android_wifi","unknown"))
                && ("managed".equals(target)||"verified".equals(v(h,"association","unknown")))
                && (!"connected".equals(target)||"verified".equals(v(h,"global_ip","unknown")));
        LinearLayout card=ui.panel(parent);card.addView(ui.text("INSTRUMENT HEALTH",12,PocketUi.MUTED,true));
        String title=h==null?"Recovery unknown":verified?"Managed Wi-Fi restored":outcome.equals("pending")?"Recovery in progress":"Recovery unverified";
        card.addView(ui.text(title,23,verified?PocketUi.ACCENT:h==null?PocketUi.INK:PocketUi.AMBER,true));
        if(h==null){ui.info(card,field.folderStatus);return;}
        ui.info(card,"Last receipt · "+ReportModel.timestamp(ReportModel.stamp(h)));
        if(verified && !"connected".equals(target))ui.info(card,"At start · "+("managed".equals(target)?"Wi-Fi enabled with no association":"associated with no provisioned IP"));
        if(stages){
            ui.gap(card,8);
            String[][] names={{"Driver / managed mode","driver"},{"Android Wi-Fi","android_wifi"},{"Association","association"},{"Global IP","global_ip"},{"Internet reachability","internet"}};
            for(String[] pair:names){LinearLayout row=ui.row();card.addView(row);
                row.addView(ui.text(pair[0],14,PocketUi.INK,false),new LinearLayout.LayoutParams(0,-2,1));
                String val=v(h,pair[1],"unknown");row.addView(ui.text(ReportModel.human(val),14,val.equals("unverified")?PocketUi.AMBER:PocketUi.MUTED,true));}
            if(!verified&&!outcome.equals("pending"))ui.info(card,"Confirm managed Wi-Fi locally before starting another native pass.");
            ui.gap(card,6);ui.info(card,"Mode "+v(h,"driver_mode","?")+" · "+v(h,"interface_type","unknown")+" · TX "+ReportModel.power(h));
        }else if(!verified)ui.info(card,"Open Wi-Fi to review the recovery stages.");
    }
    private void home(){
        ui.button(content,"Return to RF command center",true,()->{startActivity(new Intent(this,CommandActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP));finish();});
        health(content,false);
        ui.section(content,"Quick actions");
        ui.pair(content,"Wi-Fi sessions",()->navigate("Wi-Fi"),"Bluetooth survey",this::bluetooth);
        ui.tile(content,"Collection status",sessionLine(),()->navigate("Wi-Fi"));
        ui.section(content,"Last successful measurements");
        LinearLayout card=ui.panel(content);
        card.addView(ui.text("Wi-Fi  /  verified beacon import",15,PocketUi.INK,true));String wifi=getPreferences(0).getString("last_wifi","");
        ui.info(card,wifi.isEmpty()?"No verified import recorded.":wifi);ui.gap(card,7);ui.divider(card);ui.gap(card,7);
        card.addView(ui.text("Bluetooth  /  completed survey",15,PocketUi.INK,true));
        ui.info(card,latestBle.isEmpty()?"No completed survey with samples recorded.":latestBle);
        ui.section(content,"Instrument");
        ui.tile(content,"Integration",field.folderStatus,()->navigate("Integration"));
    }
    private String sessionLine(){
        JSONObject c=field.records[1];if(c==null)return "No collection receipt available";
        return v(c,"site","")+" · "+ReportModel.human(v(c,"status","unknown"))+" · "+ReportModel.array(c,"passes").length()+"/"+c.optInt("rounds")+" passes started";
    }
    private void openManagedWifi(){
        startActivity(new Intent(this,AwarenessActivity.class).putExtra("wifi_discovery",true));
    }
    private void wifi(){
        ui.section(content,"Android managed Wi-Fi");
        ui.info(content,"Discover nearby access points while the phone stays associated. Requires precise Location and Android Location.");
        ui.button(content,"Scan nearby Wi-Fi",true,this::openManagedWifi);
        ui.section(content,"Advanced monitor-mode surveys");
        ui.button(content,"Advanced Wi-Fi monitor",true,()->startActivity(new Intent(this,AdvancedWifiActivity.class)));
        ui.info(content,"Termux interrupts managed Wi-Fi for a supervised survey. A verified alternate link and independent recovery guard are required.");
        ui.button(content,"Saved root survey measurements",false,()->SavedResultsActivity.open(this,"beacons"));
        ui.button(content,"Backend setup",false,this::checkBackend);
        ui.button(content,"Configure session",true,()->field.form("series"));
        ui.section(content,"Collection status");LinearLayout panel=ui.panel(content);ui.info(panel,sessionLine());
        JSONObject c=field.records[1];
        if(c!=null){
            int passes=ReportModel.array(c,"passes").length();
            android.widget.ProgressBar bar=new android.widget.ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
            bar.setMax(Math.max(1,c.optInt("rounds")));bar.setProgress(passes);bar.setContentDescription(passes+" passes started");panel.addView(bar);
            ui.info(panel,"Last receipt · "+ReportModel.timestamp(ReportModel.stamp(c)));
            if(ReportModel.active(c.optString("status"))){
                String sid=c.optString("session_id",""),site=c.optString("site","");
                if(sid.matches("session-[a-z0-9_]{8}")&&site.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,63}"))
                    ui.button(panel,"Cancel this session",false,()->chooseField(FieldDashboard.arguments("cancel",site,sid,"","")));
                else ui.button(panel,"Open Termux to stop",false,this::openTermux);
                ui.info(panel,"In local Termux, STOP at the prompt or Ctrl+C also requests recovery.");
            }
            JSONObject approval=c.optJSONObject("approval");
            if(approval!=null&&"awaiting_operator".equals(c.optString("status"))){
                int index=approval.optInt("pass");String nonce=approval.optString("nonce"),sid=c.optString("session_id"),site=c.optString("site");
                if(nonce.matches("[a-f0-9]{32}")&&sid.matches("session-[a-z0-9_]{8}")&&site.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,63}")&&index>=1&&index<=11)
                    ui.button(panel,"Approve pass "+index,true,()->{
                        if(!backendMatches){checkBackend();return;}
                        if(managedSessionActive())return;
                        new AlertDialog.Builder(this).setTitle("Authorize pass "+index+" at "+site+"?").setMessage("This single native observation interrupts handset Wi-Fi. Remain at the handset with your recovery path available.")
                            .setNegativeButton("Cancel",null).setPositiveButton("Authorize this pass",(d,w)->requestBackendResult(new String[]{"field",BuildConfig.BACKEND_ID,"approve-pass",site,sid,Integer.toString(index),nonce},"approve-pass")).show();});
            }
            ui.button(panel,"View pass details",false,()->openRecord(c));
        }
        ui.section(content,"Recovery");health(content,true);ui.gap(content,7);
        ui.button(content,"Review Wi-Fi recovery command",false,()->choose(Tool.RECOVER));
        ui.pair(content,"Refresh receipts",field::refresh,"Integration",()->navigate("Integration"));
        ui.section(content,"Troubleshooting");
        for(Tool t:new Tool[]{Tool.OBSERVE_24,Tool.OBSERVE_5,Tool.HOME_SURVEY,Tool.REGENERATE})ui.tile(content,t.title,t.note,()->choose(t));
    }
    private void baselines(){
        ui.button(content,"Browse site history and frozen references",true,()->SavedResultsActivity.open(this,"baseline"));
        JSONObject site=field.records[2];ui.button(content,"Prepare site review receipt",false,()->field.form("review"));
        if(site==null)ui.info(ui.panel(content),field.folderStatus+" · No site review loaded.");
        else{
            LinearLayout p=ui.panel(content);p.addView(ui.text(v(site,"site","Site"),20,PocketUi.INK,true));
            ui.info(p,ReportModel.human(v(site,"status","unknown"))+" · "+ReportModel.timestamp(ReportModel.stamp(site)));
            JSONArray refs=ReportModel.array(site,"references");java.util.List<String> names=new java.util.ArrayList<>();
            for(int i=0;i<refs.length();i++)names.add(safe(refs.optString(i)));
            ui.info(p,"Frozen references · "+(names.isEmpty()?"none":String.join(", ",names)));
            JSONObject check=site.optJSONObject("comparison");
            if(check!=null){
                ui.section(content,"Held-out comparison");
                try{ReportModel m=ReportModel.from(check);ui.info(content,m.note.trim());
                    for(ReportModel.Row r:m.rows){LinearLayout line=ui.row();ui.pad(line,0,4,0,4);content.addView(line);
                        line.addView(ui.text(r.title,15,PocketUi.INK,false),new LinearLayout.LayoutParams(0,-2,1));
                        line.addView(ui.text(r.summary,15,r.samples>0?PocketUi.AMBER:PocketUi.MUTED,true));}
                }catch(Exception e){ui.info(content,"Comparison details unavailable.");}
                ui.button(content,"Inspect comparison evidence",false,()->openRecord(check));
            }
            ui.tile(content,"Survey history",ReportModel.array(site,"history").length()+" recent imports in this review",()->openRecord(site));
        }
        ui.section(content,"Reference approval");
        ui.button(content,"Select training and held-out surveys",false,()->field.form("reference"));
        ui.info(content,"Termux shows the selected IDs and coverage before asking you to freeze a new reference.");
    }
    private void inventory(){
        ui.pair(content,"Wi-Fi inventory",this::managedInventory,"Bluetooth inventory",()->source("Bluetooth"));
        if(inventorySource.equals("Bluetooth")){
            if(bluetoothInventory==null){
                ui.info(content,"Reading latest Bluetooth archive entry…");readBluetoothInventory();
            }else{
                ui.info(ui.panel(content),bluetoothInventory.subtitle+"\n"+bluetoothInventory.note);
                ui.section(content,"Bluetooth observations");inventoryList=new ObservationList(ui,content,bluetoothInventory.rows,inventoryState);
            }
            return;
        }
        JSONObject site=field.records[2];
        if(site==null){ui.info(ui.panel(content),"Saved site review unavailable. Open Wi-Fi inventory above for nearby access points.");
            ui.button(content,"Review site",true,()->field.form("review"));return;}
        try{ReportModel m=ReportModel.inventory(site);ui.info(ui.panel(content),m.subtitle+"\n"+m.note);
            ui.section(content,"Equipment and observations");inventoryList=new ObservationList(ui,content,m.rows,inventoryState);
        }catch(Exception e){ui.info(content,"Inventory details unavailable.");}
    }
    private void managedInventory(){startActivity(new Intent(this,CommandActivity.class).putExtra("section","Inventory").putExtra("wifi_inventory",true));}
    private void source(String source){inventoryState=null;inventorySource=source;draw();}
    private void readBluetoothInventory(){
        if(readingInventory)return;readingInventory=true;
        new Thread(()->{
            ReportModel result=new ReportModel();result.subtitle="Bluetooth archive";result.note="No local BLE survey recorded.";
            try{
                java.util.List<java.nio.file.Path> files=library.list(true);
                if(!files.isEmpty()){
                    java.nio.file.Path p=files.get(0);
                    if(p.toString().endsWith(".pending"))result.note="Latest session unfinished. Sample count unknown. Earlier surveys are available in Reports.";
                    else result=ReportModel.from(LocalReports.read(p,true));
                }
            }catch(Exception e){result.note="Latest survey unavailable. Open Reports to review earlier entries.";}
            ReportModel loaded=result;runOnUiThread(()->{
                readingInventory=false;if(isDestroyed())return;bluetoothInventory=loaded;
                if(page.equals("Inventory")&&inventorySource.equals("Bluetooth"))redraw();
            });
        }).start();
    }
    private void integration(){
        ui.section(content,"Backend setup");
        ui.info(content,"Only advanced Termux tools use this bridge. Ordinary Wi-Fi discovery works directly in Android.");
        ui.button(content,"Scan nearby Wi-Fi",true,this::openManagedWifi);
        String installed=null;
        try{ installed=getPackageManager().getPackageInfo("com.termux",0).versionName; }
        catch(PackageManager.NameNotFoundException ignored){ }
        boolean grant=checkSelfPermission(PERMISSION)==PackageManager.PERMISSION_GRANTED;
        ui.info(ui.panel(content),"Termux application · "+(installed==null?"Missing":installed)
            +"\nAndroid run-command permission · "+(grant?"Granted":"Not granted")
            +"\nBackend protocol v1 · expected fingerprint\n"+BuildConfig.BACKEND_ID);
        ui.section(content,"Local installation");
        ui.info(content,BackendCheck.receipt(field.records[3]));
        ui.info(content,"The owner kit includes the version-matched installer. It backs up installed tools. Link Termux → DD-Pocket-Reports to see its local installation receipt.");
        ui.pair(content,"Link reports folder",field::pickFolder,"Refresh receipts",field::refresh);
        ui.section(content,"Optional direct commands");
        ui.info(content,backendMatches?BackendCheck.Result.MATCH.text:getPreferences(0).getString("backend_note","Direct access has not been verified."));
        ui.info(content,"Termux disables external apps by default. Enabling its bridge grants broad command access. Leave it disabled for normal Android discovery.");
        if(installed!=null)ui.button(content,"Request read-only direct check",false,()->new AlertDialog.Builder(this)
            .setTitle("Check through Termux?").setMessage("Send the fixed status command. Termux may show a policy error if its external-app bridge is disabled.")
            .setNegativeButton("Cancel",null).setPositiveButton("Request check",(d,w)->requestBackendResult(new String[]{"status"},"status")).show());
        ui.button(content,"Review local status line",false,this::localStatus);
        ui.button(content,"Open Termux",false,this::openTermux);
        ui.section(content,"Saved local measurements");
        ui.tile(content,"PCAP analysis","Open a retained capture or its saved statistics.",()->SavedResultsActivity.open(this,"pcap"));
        ui.tile(content,"Home survey history","Browse actual site imports and measured coverage.",()->SavedResultsActivity.open(this,"history"));
        ui.tile(content,"Check home / normal baseline","Review frozen references and compare a later survey.",()->SavedResultsActivity.open(this,"baseline"));
        ui.info(content,"DD Pocket Internal · "+BuildConfig.VERSION_NAME+" · code "+BuildConfig.VERSION_CODE);
    }
    private void openRecord(JSONObject j){
        new Thread(()->{try{java.nio.file.Path p=library.save(j);runOnUiThread(()->{if(!isDestroyed()&&resumed)ReportActivity.open(this,p);});}
            catch(Exception e){runOnUiThread(()->{if(!isDestroyed())notice("Could not open this saved result.");});}}).start();
    }
    void receiptsChanged(){
        JSONObject site=field.records[2],survey=ReportModel.measuredWifi(site);
        if(survey!=null){
            String date=v(survey,"captured","");String previous=getPreferences(0).getString("last_wifi_time","");
            if(!date.isEmpty()&&date.compareTo(previous)>=0)
                getPreferences(0).edit().putString("last_wifi_time",date).putString("last_wifi",ReportModel.latestWifi(site)).apply();
        }
        redraw();
    }
    private void redraw(){
        if(inventoryList!=null){inventoryState=new Bundle();inventoryList.save(inventoryState);}
        int position=ui.scroll.getScrollY();draw();ui.scroll.post(()->ui.scroll.scrollTo(0,position));
    }
    private void checkBackend() {
        backendMatches=false;
        navigate("Integration");
        field.refresh();
    }
    private void backendNote(String note){
        getPreferences(0).edit().putString("backend_note",note).apply();
        redraw();notice(note);
    }
    private void localStatus(){
        EditText input=new EditText(this);
        input.setSingleLine();input.setHint("dd-pocket-backend status output");
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(160)});
        new AlertDialog.Builder(this).setTitle("Review a local status line").setView(input)
            .setPositiveButton("Check status",(d,w)->{
                String line=input.getText().toString().trim();
                if(line.isEmpty()){notice("Enter a status line to compare.");return;}
                notice(matchesBackend(line)?"Local fingerprint matches. External command access is separately verified."
                    :"This line does not confirm a matching installation. Review the installer receipt.");
            }).setNegativeButton("Cancel",null).show();
    }

    private boolean managedSessionActive(){
        android.content.SharedPreferences p=getSharedPreferences(FieldCaptureService.PREF,0);
        boolean active=p.getBoolean("managedSelected",false)&&p.getLong("androidEnd",0)>android.os.SystemClock.elapsedRealtime();
        if(active)notice("Finish the Android Wi-Fi session under Radios before starting a native monitor operation.");
        return active;
    }
    private void choose(Tool t) {
        if((t==Tool.OBSERVE_24||t==Tool.OBSERVE_5||t==Tool.HOME_SURVEY)&&managedSessionActive())return;
        String message = t.command + "\n\n" + t.note;
        if (t == Tool.OBSERVE_24 || t == Tool.OBSERVE_5 || t == Tool.HOME_SURVEY)
            message += "\n\nUse local Termux at an authorized site. Stop with Ctrl+C and verify Wi-Fi recovery.";
        if (!backendMatches) message += "\n\nUse Check Termux backend before direct execution.";
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle(t.title).setMessage(message)
            .setPositiveButton("Copy & open Termux", (d,w) -> copyAndOpen(t.command))
            .setNegativeButton("Cancel", null);
        if (backendMatches) dialog.setNeutralButton("Direct run (optional)", (d,w) -> confirmDirect(t));
        dialog.setPositiveButton(backendMatches?"Review direct run":"Check backend",(d,w)->{if(backendMatches)confirmDirect(t);else checkBackend();});
        dialog.setNeutralButton("Copy for troubleshooting",(d,w)->copyAndOpen(t.command));
        dialog.show();
    }
    void chooseField(String[] args) {
        if(args[0].equals("series")&&managedSessionActive())return;
        String[] invocation=new String[args.length+2];
        invocation[0]="field"; invocation[1]=BuildConfig.BACKEND_ID;
        System.arraycopy(args,0,invocation,2,args.length);
        String command="dd-pocket-backend "+String.join(" ",invocation);
        String note=args[0].equals("cancel")?"Request a cooperative stop for this exact session. Check the final recovery receipt.":args[0].equals("series")?"Review each pass in the dashboard. Wi-Fi disconnects briefly. Only recovered, completed passes are imported.":
            args[0].equals("reference")?"Local Termux shows the exact coverage and requires YES to freeze this reference.":
            "Reads this site's saved inventory and refreshes the local site review.";
        AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle("Review field action")
            .setMessage(note+"\n\n"+command).setPositiveButton("Copy & open Termux",(d,w)->copyAndOpen(command))
            .setNegativeButton("Cancel",null);
        if(backendMatches&&(args[0].equals("review")||args[0].equals("cancel")))
            dialog.setNeutralButton(args[0].equals("review")?"Run site review":"Request stop",(d,w)->requestBackendResult(invocation,args[0]));
        else if(backendMatches)dialog.setNeutralButton("Run in Termux",(d,w)->new AlertDialog.Builder(this)
            .setTitle("Confirm Termux execution").setMessage("Termux command permission grants broad access. Run the reviewed command in a visible Termux session?")
            .setPositiveButton("Run",(a,b)->dispatchArgs(invocation,args[0])).setNegativeButton("Cancel",null).show());
        if(args[0].equals("series")){
            invocation[2]="series-ui";
            dialog.setPositiveButton(backendMatches?"Start supervised session":"Check backend",(d,w)->{
                if(!backendMatches){checkBackend();return;}dispatchArgs(invocation,"GUI series",true);});
            dialog.setNeutralButton(null,null);
        }else if(backendMatches && (args[0].equals("review")||args[0].equals("cancel"))){
            dialog.setPositiveButton("Run reviewed action",(d,w)->requestBackendResult(invocation,args[0]));
            dialog.setNeutralButton("Copy for troubleshooting",(d,w)->copyAndOpen(command));
        }
        dialog.show();
    }
    @Override protected void onResume(){
        super.onResume();if(isFinishing())return;resumed=true;handler.post(poll);
        bluetoothInventory=null;if(page.equals("Inventory")&&inventorySource.equals("Bluetooth"))readBluetoothInventory();
        int generation=++libraryGeneration;
        new Thread(()->{try{String last=library.latestBle(library.list(true));
            runOnUiThread(()->{if(!isDestroyed()&&generation==libraryGeneration&&!last.equals(latestBle)){latestBle=last;if(page.equals("Home"))redraw();}});
        }catch(Exception ignored){}}).start();
    }
    @Override protected void onPause(){resumed=false;handler.removeCallbacks(poll);super.onPause();}
    private void requestBackendResult(String[] args,String action){
        if(action.equals("status"))backendMatches=false;
        if(!action.equals("status")&&!backendMatches){notice("Check the installed backend first.");return;}
        if(checkSelfPermission(PERMISSION)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{PERMISSION},GRANT);notice("Retry the reviewed action after granting Termux command permission.");return;
        }
        Intent i=new Intent("com.termux.RUN_COMMAND").setClassName("com.termux","com.termux.app.RunCommandService");
        i.putExtra("com.termux.RUN_COMMAND_PATH",PREFIX+"dd-pocket-backend");i.putExtra("com.termux.RUN_COMMAND_ARGUMENTS",args);
        i.putExtra("com.termux.RUN_COMMAND_WORKDIR",HOME);i.putExtra("com.termux.RUN_COMMAND_BACKGROUND",true);
        pendingResult=TermuxResult.prepare(this,i,action);
        handler.removeCallbacks(poll);handler.postDelayed(poll,400);
        try{if(startService(i)==null)throw new IllegalStateException();notice("Request sent · waiting for Termux.");}
        catch(RuntimeException e){pendingResult="";notice("Termux request unavailable. Use the manual command.");}
    }
    private void consumeResult(){
        if(pendingResult.isEmpty())return;
        android.content.SharedPreferences p=getSharedPreferences(TermuxResult.PREF,0);
        if(pendingResult.equals(p.getString("returned",""))){
            pendingResult="";boolean ok=p.getBoolean("ok",false);String action=p.getString("action","");
            if(action.equals("status")){
                backendMatches=ok;
                BackendCheck.Result reason=BackendCheck.Result.valueOf(p.getString("diagnostic","UNKNOWN"));
                backendNote(reason.text);
            }
            else {notice(ok?(action.equals("cancel")?"Stop requested. Wait for the final collection and recovery receipts.":"Site review finished. Refreshing the saved result."):"Termux reported failure. Review the local command and saved receipts.");field.refresh();}
        }else if(android.os.SystemClock.elapsedRealtime()-p.getLong("since",0)>60000){
            pendingResult="";
            if("status".equals(p.getString("action",""))){backendMatches=false;backendNote(BackendCheck.Result.TIMEOUT.text);}
            else notice("No completion received from Termux. Check its notification.");
        }
    }
    private void copyAndOpen(String command) {
        ClipboardManager clipboard=getSystemService(ClipboardManager.class);
        if (clipboard == null) { notice(getString(R.string.clipboard_unavailable)); return; }
        try {
            clipboard.setPrimaryClip(ClipData.newPlainText("DD Pocket command",command));
        } catch (SecurityException e) {
            notice(getString(R.string.clipboard_unavailable));
            return;
        }
        notice("Command copied. Paste and execute in Termux when ready.");
        openTermux();
    }
    private void openTermux() {
        try {
            Intent i=getPackageManager().getLaunchIntentForPackage("com.termux");
            if(i==null) { notice("Termux launch activity not found. Open Termux manually."); return; }
            startActivity(i);
        } catch(RuntimeException ex) { notice("Open Termux manually."); }
    }
    private void confirmDirect(Tool t) {
        new AlertDialog.Builder(this).setTitle("Optional privileged integration")
            .setMessage("Termux command permission and allow-external-apps must be enabled. This grants the app broad Termux execution capability, not an OS-enforced command allowlist; Termux may have root access. Only enable for a trusted, reviewed build. The dashboard sends fixed commands after confirmation.\n\n"+t.command)
            .setPositiveButton("Confirm direct run",(d,w)->dispatch(t))
            .setNegativeButton("Cancel",null).show();
    }
    private void dispatch(Tool t) {
        dispatchArgs(new String[]{"run",BuildConfig.BACKEND_ID,t.command},t.command);
    }
    private void dispatchArgs(String[] args,String label) {dispatchArgs(args,label,false);}
    private void dispatchArgs(String[] args,String label,boolean background) {
        if (!backendMatches) { notice(getString(R.string.backend_check_first)); return; }
        if(checkSelfPermission(PERMISSION)!=PackageManager.PERMISSION_GRANTED) {
            notice("Review the Android Termux command permission, then retry the selected action.");
            requestPermissions(new String[]{PERMISSION},GRANT);
            return;
        }
        try {
            Intent i=new Intent("com.termux.RUN_COMMAND");
            i.setClassName("com.termux","com.termux.app.RunCommandService");
            i.putExtra("com.termux.RUN_COMMAND_PATH",PREFIX+"dd-pocket-backend");
            i.putExtra("com.termux.RUN_COMMAND_ARGUMENTS", args);
            i.putExtra("com.termux.RUN_COMMAND_WORKDIR",HOME);
            i.putExtra("com.termux.RUN_COMMAND_BACKGROUND",background);
            i.putExtra("com.termux.RUN_COMMAND_SESSION_ACTION","0");
            if(startService(i)==null) throw new IllegalStateException("Service not available");
            notice("Requested: "+label+". Check Termux or its notification for actual execution and recovery status.");
        } catch(RuntimeException ex) {
            notice("Termux declined the direct request. Check Integration for the backend fingerprint and permission.");
        }
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==FieldDashboard.PICK_FOLDER&&result==RESULT_OK&&data!=null&&data.getData()!=null)field.selected(data.getData());
    }
    static final class ReportTooLarge extends java.io.IOException {}
    static String readReport(InputStream input) throws Exception {
        return summarize(readObject(input));
    }
    static JSONObject readObject(InputStream input) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int n;
        while ((n = input.read(chunk)) != -1) {
            if (n > MAX_REPORT_BYTES - bytes.size()) throw new ReportTooLarge();
            bytes.write(chunk, 0, n);
        }
        return new JSONObject(bytes.toString(StandardCharsets.UTF_8.name()));
    }
    static String safe(String s) {
        String clean=s.replaceAll("[\\p{Cc}\\p{Cf}]","?");
        return clean.length()>120 ? clean.substring(0,120)+"..." : clean;
    }
    static String summarize(JSONObject j) throws Exception {
        String schema=j.optString("schema");
        StringBuilder s=new StringBuilder("Saved report (not live)\n");
        if(schema.equals("dd-pocket-recovery-v1")||schema.equals("dd-pocket-collection-v1")||
           schema.equals("dd-pocket-site-review-v1")||schema.equals("dd-pocket-baseline-check-v1"))
            return s.append(FieldDashboard.summary(j)).toString();
        if("dd-pocket-pcap-metadata-v1".equals(schema)) {
            JSONArray captures=j.getJSONArray("captures");
            s.append("Wireless captures: ").append(captures.length()).append("\n");
            if (captures.length() == 0) s.append("Insufficient observations: no captures in this report.\n");
            int shown=0, insufficient=0;
            boolean displayLimited = false;
            for(int i=0;i<captures.length();i++) {
                JSONObject c=captures.getJSONObject(i);
                JSONArray aps=c.getJSONArray("access_points");
                boolean unusable = aps.length() == 0
                        || "insufficient_observations".equals(c.optString("observation_status"));
                if (unusable) insufficient++;
                if (shown >= 60 || (unusable && insufficient > 60)) {
                    displayLimited = true;
                    continue;
                }
                s.append("\nCapture ").append(i + 1).append("\n");
                if (unusable) {
                    JSONObject counts = c.optJSONObject("counts");
                    boolean empty = "empty_capture".equals(c.optString("observation_reason"))
                            || (counts != null && (counts.length() == 0 || counts.optLong("pcap_records", -1) == 0));
                    s.append(empty ? "Insufficient observations: empty capture.\n"
                                   : "Insufficient observations: no usable frame evidence for this scope.\n");
                }
                if (!c.isNull("observed_span_seconds"))
                    s.append("Span: ").append(c.optString("observed_span_seconds")).append(" sec\n");
                if (aps.length() > 60 - shown) displayLimited = true;
                for(int a=0;a<aps.length() && shown<60;a++,shown++) {
                    JSONObject o=aps.getJSONObject(a);
                    s.append(safe(o.optString("bssid"))).append(" | ").append(o.optInt("frequency_mhz")).append(" MHz\n");
                    s.append("Frames ").append(o.optInt("frames")).append(" | data ").append(o.optInt("data_frames")).append(" | beacons ").append(o.optInt("beacons")).append("\n");
                    s.append("Average RSSI ").append(o.optString("rssi_avg_dbm","unavailable")).append(" dBm | retry flags ").append(o.optString("observed_data_retry_pct","unavailable")).append("%\n");
                }
            }
            if (insufficient > 0)
                s.append("\nCaptures with insufficient observations: ").append(insufficient)
                        .append("/").append(captures.length()).append("\n");
            if (displayLimited) s.append("\nDisplay limited to 60 AP summaries and 60 insufficient-capture details.");
            s.append("\nCaptured samples only, not throughput or a threat finding.");
        } else if ("dd-pocket-ble-v1".equals(schema) || "dd-pocket-ble-v2".equals(schema)
                || (schema.isEmpty() && j.has("observations") && j.has("coverage"))) {
            JSONArray rows=j.getJSONArray("observations");
            s.append("Observations: ").append(rows.length()).append("\n");
            if(j.has("outcome")) s.append("Outcome: ").append(safe(j.optString("outcome"))).append("\n");
            if(j.has("coverage")) {
                JSONArray coverage=j.getJSONArray("coverage"); int observed=0;
                for(int i=0;i<coverage.length();i++) if("observed".equals(coverage.getJSONObject(i).optString("status"))) observed++;
                s.append("Frequencies with verified beacons: ").append(observed).append("/").append(coverage.length()).append("\n");
                if (observed == 0 || rows.length() == 0) s.append("Insufficient observations for a Wi-Fi survey comparison.\n");
                else if (observed < coverage.length()) s.append("Partial coverage. Only frequencies with verified beacons can be compared.\n");
            } else {
                if (rows.length() == 0) s.append("Insufficient observations: no usable BLE observations in this report.\n");
                if (j.optBoolean("truncated")) s.append("Partial coverage. The BLE collector reached its address limit.\n");
                if (j.has("outcome") && !"completed".equals(j.optString("outcome")))
                    s.append("Partial coverage. Full BLE scan completion is unconfirmed.\n");
            }
            for(int i=0;i<Math.min(60,rows.length());i++) {
                JSONObject o=rows.getJSONObject(i);
                s.append("\n").append(safe(o.optString("name",o.optString("ssid","")))).append("\n");
                s.append(safe(o.optString("address",o.optString("bssid","")))).append(" | ").append(o.optString("rssi_avg","unavailable")).append(" dBm | samples ").append(o.optInt("samples")).append("\n");
            }
            if(rows.length()>60) s.append("\nDisplay limited to 60 observations.");
        } else throw new IllegalArgumentException("Unsupported schema");
        s.append("\nObservations do not certify that a site is free of unauthorized devices.");
        return s.toString();
    }
}
