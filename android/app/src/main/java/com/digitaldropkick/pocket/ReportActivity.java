package com.digitaldropkick.pocket;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.TextView;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;

public final class ReportActivity extends Activity {
    private PocketUi ui;
    private Path file;
    private boolean ble;
    private ObservationList list;
    private Bundle browserState;
    private TextView status;
    static void open(Activity app,Path p){
        app.startActivity(new Intent(app,ReportActivity.class).putExtra("file",p.getFileName().toString())
            .putExtra("ble",p.getParent().getFileName().toString().equals("ble-surveys")));
    }
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        browserState=saved==null?null:saved.getBundle("browser");
        if(browserState==null)browserState=new Bundle();
        ui=new PocketUi(this,"Saved report",this::finish);ui.body.setFocusableInTouchMode(true);
        status=ui.info(ui.body,"Reading local report…");
        ble=getIntent().getBooleanExtra("ble",false);
        new Thread(()->{
            try{
                file=new LocalReports(getFilesDir().toPath()).resolve(getIntent().getStringExtra("file"),ble);
                if(file.toString().endsWith(".pending")){
                    try(InputStream in=Files.newInputStream(file)){
                        String pending=new String(BleArchive.read(in),StandardCharsets.UTF_8);
                        display(()->{ui.title.setText("Unfinished survey");status.setText(pending);});return;
                    }
                }
                JSONObject j=LocalReports.read(file,ble);ReportModel m=ReportModel.from(j);
                display(()->{ui.title.setText(m.title);status.setText(m.subtitle.isEmpty()?"Saved local summary":m.subtitle);
                    ui.gap(ui.body,8);ui.info(ui.panel(ui.body),m.note.trim());
                    ui.gap(ui.body,8);ui.button(ui.body,"Export JSON",false,this::export);
                    if(ReportModel.SITE.equals(j.optString("schema"))&&j.has("observations")){
                        boolean inventory=getIntent().getBooleanExtra("inventory",false);
                        ui.button(ui.body,inventory?"View site history":"View site inventory",false,()->{
                            Intent next=new Intent(getIntent());next.putExtra("inventory",!inventory);startActivity(next);finish();
                        });
                        if(inventory)try{
                            ReportModel site=ReportModel.inventory(j);ui.title.setText("Saved inventory");ui.info(ui.body,site.note);
                            ui.section(ui.body,"Equipment and observations");list=new ObservationList(ui,ui.body,site.rows,browserState);
                        }catch(Exception e){status.setText("Inventory details unavailable.");}
                    }
                    if(list==null){ui.section(ui.body,"Evidence");list=new ObservationList(ui,ui.body,m.rows,browserState);}
                    ui.scroll.post(()->ui.scroll.scrollTo(0,browserState.getInt("scroll")));
                });
            }catch(Exception e){display(()->status.setText("This entry could not be read. The saved file is available in its original location."));}
        }).start();
    }
    private void display(Runnable action){runOnUiThread(()->{if(!isDestroyed()&&!isFinishing())action.run();});}
    @Override protected void onSaveInstanceState(Bundle b){
        super.onSaveInstanceState(b);
        // A second configuration change can arrive while the private file is still loading.
        if(list!=null){list.save(browserState);browserState.putInt("scroll",ui.scroll.getScrollY());}
        b.putBundle("browser",browserState);
    }
    private void export(){
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json");
        i.putExtra(Intent.EXTRA_LOCAL_ONLY,true);i.putExtra(Intent.EXTRA_TITLE,"dd-pocket-report.json");
        try{startActivityForResult(i,1);}catch(RuntimeException e){status.setText("Local document picker unavailable.");}
    }
    @Override protected void onActivityResult(int req,int result,Intent data){
        super.onActivityResult(req,result,data);if(req!=1||result!=RESULT_OK||data==null||data.getData()==null)return;
        new Thread(()->{
            try{
                Path source=new LocalReports(getFilesDir().toPath()).resolve(getIntent().getStringExtra("file"),ble);
                try(OutputStream out=getContentResolver().openOutputStream(data.getData(),"wt");InputStream in=Files.newInputStream(source)){
                    if(out==null)throw new IOException();out.write(BleArchive.read(in));
                }
                display(()->status.setText("Report exported."));
            }catch(Exception e){display(()->status.setText("Export failed. Choose a writable local document."));}
        }).start();
    }
}
