package com.digitaldropkick.pocket;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class BleArchiveActivity extends Activity {
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private BleArchive archive;
    private LinearLayout choices;
    private TextView detail;
    private int offset, generation;
    private Path selected;
    private Button export;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        archive=new BleArchive(getFilesDir().toPath().resolve("ble-surveys"));
        ScrollView scroll=new ScrollView(this); LinearLayout body=new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL); scroll.addView(body); setContentView(scroll);
        add(body,"Return to dashboard",this::finish);
        add(body,"Import BLE v1 or v2 JSON",()->pick(false));
        export=add(body,"Export selected survey",()->pick(true)); export.setEnabled(false);
        detail=new TextView(this); detail.setTextIsSelectable(true); body.addView(detail);
        choices=new LinearLayout(this); choices.setOrientation(LinearLayout.VERTICAL); body.addView(choices);
        add(body,"Newer surveys",()->{offset=Math.max(0,offset-25); reload();});
        add(body,"Older surveys",()->{offset+=25; reload();});
        reload();
    }
    private Button add(LinearLayout parent,String label,Runnable onClick) {
        Button b=new Button(this); b.setText(label); parent.addView(b); b.setOnClickListener(v->onClick.run()); return b;
    }
    private void reload() {
        int ticket=++generation, page=offset;
        io.execute(()->{
            try {
                List<Path> files=archive.recent(page);
                runOnUiThread(()->{
                    if(isDestroyed()||ticket!=generation)return;
                    choices.removeAllViews(); selected=null; export.setEnabled(false);
                    detail.setText(files.isEmpty()?"No saved surveys on this page.":"Select a saved survey.");
                    for(Path p:files) {
                        String name=p.getFileName().toString();
                        String when=Instant.ofEpochMilli(Long.parseLong(name.substring(0,name.indexOf('-',1)))).toString();
                        add(choices,when+(name.endsWith(".pending")?" | unfinished":" | saved"),()->open(p));
                    }
                });
            } catch(Exception e){ message("Could not read the local archive."); }
        });
    }
    private void message(String value){runOnUiThread(()->{if(!isDestroyed())detail.setText(value);});}
    private void open(Path p) {
        int ticket=++generation;
        selected=null; export.setEnabled(false);
        io.execute(()->{
            try(InputStream stream=Files.newInputStream(p)) {
                String value=new String(BleArchive.read(stream), StandardCharsets.UTF_8);
                boolean full=p.toString().endsWith(".json");
                if(full) {
                    JSONObject j=new JSONObject(value);
                    StringBuilder s=new StringBuilder(new BleArchive.Summary(j).text()).append("\n");
                    JSONArray rows=j.getJSONArray("observations");
                    for(int i=0;i<Math.min(rows.length(),60);i++){
                        JSONObject row=rows.getJSONObject(i);
                        s.append("\n").append(row.getString("address")).append(" | ").append(row.getInt("samples"))
                         .append(" samples | RSSI ").append(row.getInt("rssi_min")).append(" / ")
                         .append(row.getDouble("rssi_avg")).append(" / ").append(row.getInt("rssi_max")).append(" dBm\n")
                         .append("Local bond: ").append(bond(row.optInt("local_bond_state",-1)))
                         .append(" | incomplete samples: ").append(row.isNull("incomplete_data_samples")?"unknown":String.valueOf(row.getInt("incomplete_data_samples")))
                         .append("\n").append(MainActivity.referenceLabels(row)).append("\n");
                        if(row.optBoolean("identifier_lists_limited"))s.append("Identifier display limited during collection.\n");
                    }
                    if(rows.length()>60)s.append("First 60 addresses shown. Export includes all rows.");
                    value=s.toString();
                }
                String result=value; runOnUiThread(()->{if(ticket==generation&&!isDestroyed()){
                    detail.setText(result); selected=full?p:null; export.setEnabled(full); }});
            } catch(Exception e){ message("Could not read this saved survey."); }
        });
    }
    private static String bond(int state) {
        switch(state){case 10:return "none";case 11:return "bonding";case 12:return "bonded";default:return "unknown";}
    }
    private void pick(boolean writing){
        Intent i=new Intent(writing?Intent.ACTION_CREATE_DOCUMENT:Intent.ACTION_OPEN_DOCUMENT);
        i.putExtra(Intent.EXTRA_LOCAL_ONLY,true);
        i.setType("application/json"); i.addCategory(Intent.CATEGORY_OPENABLE);
        if(writing)i.putExtra(Intent.EXTRA_TITLE,"dd-pocket-ble.json");
        try{startActivityForResult(i,writing?2:1);}catch(RuntimeException e){message("Document picker unavailable.");}
    }
    @Override protected void onActivityResult(int req,int result,Intent data){
        super.onActivityResult(req,result,data);
        if(result!=RESULT_OK||data==null||data.getData()==null)return;
        android.net.Uri uri=data.getData(); Path source=selected;
        io.execute(()->{
            try {
                if(req==1) {
                    try(InputStream in=getContentResolver().openInputStream(uri)){
                        if(in==null)throw new IOException();
                        archive.save(new JSONObject(new String(BleArchive.read(in),StandardCharsets.UTF_8)));
                    }
                    runOnUiThread(()->{if(!isDestroyed()){offset=0;reload();}});
                } else if(req==2 && source!=null) {
                    try(InputStream in=Files.newInputStream(source);OutputStream out=getContentResolver().openOutputStream(uri,"wt")){
                        if(out==null)throw new IOException();
                        out.write(BleArchive.read(in));
                    }
                    message("Selected survey exported.");
                }
            }catch(Exception e){message("File operation failed. Check the document, available space and permissions.");}
        });
    }
    @Override protected void onDestroy(){io.shutdown();super.onDestroy();}
}
