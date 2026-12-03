package com.digitaldropkick.pocket;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.*;
import android.widget.*;
import org.json.JSONObject;
import java.io.*;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

/** Shared local library, including files written by the original BLE collector. */
public final class BleArchiveActivity extends Activity {
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private PocketUi ui;
    private LocalReports library;
    private LinearLayout entries;
    private TextView status;
    private EditText search;
    private List<Path> files=Collections.emptyList();
    private boolean bleOnly;
    private int page;
    @Override public void onCreate(Bundle b){
        super.onCreate(b);bleOnly=getIntent().getBooleanExtra("ble_only",true);library=new LocalReports(getFilesDir().toPath());
        ui=new PocketUi(this,bleOnly?"Bluetooth archive":"Reports",this::finish);ui.body.setFocusableInTouchMode(true);
        ui.button(ui.body,bleOnly?"Import BLE report":"Import local report",true,this::pick);
        search=new EditText(this);search.setSingleLine();search.setHint("Search reports by type or date");search.setMinHeight(ui.dp(48));ui.body.addView(search);
        if(b!=null){page=b.getInt("page");search.setText(b.getString("search",""));}
        status=ui.info(ui.body,"");entries=ui.column();ui.body.addView(entries);
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){page=0;draw();}
            public void afterTextChanged(Editable e){}
        });reload(null);
    }
    private void reload(String message){
        io.execute(()->{try{List<Path> saved=library.list(bleOnly);runOnUiThread(()->{if(!isDestroyed()){files=saved;draw();if(message!=null)status.setText(message);}});}
            catch(IOException e){message("Private report library unavailable.");}});
    }
    private void draw(){
        entries.removeAllViews();List<Path> matching=new ArrayList<>();
        String q=search.getText().toString().trim().toLowerCase(Locale.ROOT);
        for(Path p:files)if((LocalReports.name(p)+" "+when(p)).toLowerCase(Locale.ROOT).contains(q))matching.add(p);
        page=Math.min(page,Math.max(0,(matching.size()-1)/20));int start=page*20,end=Math.min(start+20,matching.size());
        status.setText(matching.isEmpty()?(files.isEmpty()?"No saved reports. Choose a local JSON report to begin.":"No matching reports."):(start+1)+"–"+end+" of "+matching.size()+" reports");
        ui.gap(entries,8);
        for(int i=start;i<end;i++){Path p=matching.get(i);String date=p.getParent().equals(library.folder(true))?"Observed ":"Saved ";
            ui.tile(entries,LocalReports.name(p),date+when(p),()->ReportActivity.open(this,p));}
        if(page>0)ui.button(entries,"Previous reports",false,()->{page--;draw();ui.scroll.scrollTo(0,0);});
        if(end<matching.size())ui.button(entries,"More reports",false,()->{page++;draw();ui.scroll.scrollTo(0,0);});
    }
    private String when(Path p){return ReportModel.timestamp(Instant.ofEpochMilli(LocalReports.date(p)).toString());}
    private void message(String m){runOnUiThread(()->{if(!isDestroyed())status.setText(m);});}
    private void pick(){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json");
        i.putExtra(Intent.EXTRA_LOCAL_ONLY,true);try{startActivityForResult(i,1);}catch(RuntimeException e){message("Local document picker unavailable.");}
    }
    @Override public void onActivityResult(int req,int result,Intent data){
        super.onActivityResult(req,result,data);if(req!=1||result!=RESULT_OK||data==null||data.getData()==null)return;
        io.execute(()->{
            try(InputStream in=getContentResolver().openInputStream(data.getData())){
                if(in==null)throw new IOException();
                byte[] bytes=BleArchive.read(in);
                JSONObject j=new JSONObject(new String(bytes,java.nio.charset.StandardCharsets.UTF_8));
                if(!ReportModel.ble(j.optString("schema"))&&bytes.length>1024*1024)throw new DashboardActivity.ReportTooLarge();
                if(bleOnly&&!ReportModel.ble(j.optString("schema")))throw new IOException();
                Path p=library.save(j);
                runOnUiThread(()->{if(!isDestroyed()&&!isFinishing()){page=0;reload("Import saved in the private library.");ReportActivity.open(this,p);}});
            }catch(Exception e){message("Import failed. Choose supported JSON within 16 MiB for BLE or 1 MiB for field reports.");}
        });
    }
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putInt("page",page);b.putString("search",search.getText().toString());}
    @Override protected void onDestroy(){io.shutdown();super.onDestroy();}
}
