package com.digitaldropkick.pocket;

import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.text.InputFilter;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.util.*;

final class FieldDashboard {
    static final int PICK_FOLDER=30;
    private static final String AUTHORITY="com.termux.documents";
    private static final String DIRECTORY="/data/data/com.termux/files/home/DD-Pocket-Reports";
    private static final String PREF="termux_report_folder";
    private static final String[] FILES={"instrument-health.json","collection.json","site-review.json","backend-install.json"};
    private final DashboardActivity app;
    static final String[] SCHEMAS={ReportModel.HEALTH,ReportModel.SESSION,ReportModel.SITE,BackendCheck.SCHEMA};
    final JSONObject[] records=new JSONObject[FILES.length];
    String folderStatus="Link the Termux reports folder to read saved results.";
    private boolean reading;
    FieldDashboard(DashboardActivity app){this.app=app;}
    private EditText input(LinearLayout parent,String label,String value) {
        TextView title=new TextView(app);title.setText(label);parent.addView(title);
        EditText e=new EditText(app);e.setSingleLine();e.setContentDescription(label);
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(120)});e.setText(value);parent.addView(e);return e;
    }
    void form(String action) {
        LinearLayout p=new LinearLayout(app);p.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll=new ScrollView(app);scroll.addView(p);
        app.ui.pad(p,16,8,16,8);
        EditText site=input(p,"Site",app.getPreferences(0).getString("field_site","home-quiet"));
        boolean series=action.equals("series"), freeze=action.equals("reference");
        EditText first=input(p,series?"Observations including final holdout":freeze?"New reference name":"Reference name (optional)",series?app.getPreferences(0).getString("rounds","4"):"");
        EditText second=input(p,series?"Minutes between starts":freeze?"Held-out survey ID":"Later survey ID (optional)",series?app.getPreferences(0).getString("interval","30"):"");
        EditText third=series||freeze?input(p,series?"Maximum window (minutes)":"Training IDs, separated by spaces",series?app.getPreferences(0).getString("window","105"):""):null;
        if(series){
            for(EditText e:new EditText[]{first,second,third})e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            app.ui.section(p,"Session presets");
            app.ui.pair(p,"12 minutes",()->preset(first,second,third,"4","3","12"),"105 minutes",()->preset(first,second,third,"4","30","105"));
            app.ui.info(p,"Supervised dashboard sessions require approval for each pass. The final pass is held out.");
        } else if(records[2]!=null){
            JSONObject siteRecord=records[2];String recordSite=siteRecord.optString("site");
            app.ui.section(p,"From site "+recordSite);
            if(!freeze){
                JSONArray refs=ReportModel.array(siteRecord,"references");
                if(refs.length()>0)app.ui.button(p,"Choose frozen reference",false,()->select(refs,false,v->{site.setText(recordSite);first.setText(v);}));
            }
            JSONArray ids=new JSONArray(),hist=ReportModel.array(siteRecord,"history");
            for(int n=0;n<hist.length();n++){JSONObject row=hist.optJSONObject(n);if(row!=null)ids.put(row.optString("id"));}
            if(ids.length()>0){
                app.ui.button(p,freeze?"Choose held-out survey":"Choose comparison survey",false,()->select(ids,false,v->{site.setText(recordSite);second.setText(v);}));
                if(freeze)app.ui.button(p,"Choose training surveys",false,()->select(ids,true,v->{site.setText(recordSite);third.setText(v);}));
            }
        }
        AlertDialog dialog=new AlertDialog.Builder(app).setTitle(series?"Configure collection":freeze?"Select exact training surveys":"Review site")
            .setView(scroll).setPositiveButton("Review command",null).setNegativeButton("Cancel",null).create();
        dialog.setOnShowListener(v->dialog.getButton(-1).setOnClickListener(w->{
            try{
                String[] args=arguments(action,site.getText().toString().trim(),first.getText().toString().trim(),
                    second.getText().toString().trim(),third==null?"":third.getText().toString().trim());
                app.getPreferences(0).edit().putString("field_site",args[1]).apply();
                if(series)app.getPreferences(0).edit().putString("rounds",args[2]).putString("interval",args[3]).putString("window",args[4]).apply();
                dialog.dismiss();app.chooseField(args);
            }catch(IllegalArgumentException e){site.setError(e.getMessage());}
        }));dialog.show();
    }
    private static void preset(EditText a,EditText b,EditText c,String x,String y,String z){a.setText(x);b.setText(y);c.setText(z);}
    private void select(JSONArray values,boolean multi,java.util.function.Consumer<String> picked){
        String[] choices=new String[values.length()];for(int i=0;i<choices.length;i++)choices[i]=values.optString(i);
        AlertDialog.Builder d=new AlertDialog.Builder(app).setTitle(multi?"Training survey IDs":"Choose saved value");
        if(multi){boolean[] selected=new boolean[choices.length];
            d.setMultiChoiceItems(choices,selected,(v,k,on)->selected[k]=on).setPositiveButton("Use selection",(v,k)->{
                List<String> ids=new ArrayList<>();for(int i=0;i<choices.length;i++)if(selected[i])ids.add(choices[i]);picked.accept(String.join(" ",ids));});
        }else d.setItems(choices,(v,k)->picked.accept(choices[k]));
        d.setNegativeButton("Cancel",null).show();
    }
    static String[] arguments(String action,String site,String a,String b,String c) {
        String label="[A-Za-z0-9][A-Za-z0-9_-]{0,63}", id="[1-9][0-9]{0,8}";
        if(!site.matches(label))throw new IllegalArgumentException("Use a short site label.");
        List<String> args=new ArrayList<>(Arrays.asList(action,site));
        if(action.equals("series")){
            if(!a.matches("[1-9][0-9]?")||!b.matches("[1-9][0-9]{0,2}")||!c.matches("[1-9][0-9]{0,2}"))
                throw new IllegalArgumentException("Use whole numbers for session settings.");
            int n=Integer.parseInt(a), interval=Integer.parseInt(b), window=Integer.parseInt(c);
            if(n<4||n>11||interval<3||interval>120||window<12||window>360||(n-1)*interval+2>=window)
                throw new IllegalArgumentException("Use 4–11 passes, 3–120 minute intervals and 12–360 minutes with time for the last pass.");
            args.addAll(Arrays.asList(a,b,c));
        }else if(action.equals("cancel")){
            if(!a.matches("session-[a-z0-9_]{8}")||!b.isEmpty()||!c.isEmpty())throw new IllegalArgumentException("Invalid collection ID.");
            args.add(a);
        }else if(action.equals("reference")){
            String[] training=c.split("\\s+");
            Set<String> unique=new HashSet<>(Arrays.asList(training));
            if(!a.matches(label)||!b.matches(id)||training.length<3||training.length>10||
                unique.size()!=training.length||unique.contains(b)||!unique.stream().allMatch(i->i.matches(id)))
                throw new IllegalArgumentException("Choose a name, one holdout ID and 3–10 distinct older training IDs.");
            args.add(a);args.add(b);args.addAll(Arrays.asList(training));
        }else if(action.equals("review")){
            if((!a.isEmpty()&&!a.matches(label))||(!b.isEmpty()&&(a.isEmpty()||!b.matches(id))))
                throw new IllegalArgumentException("A survey ID requires a reference name.");
            if(!a.isEmpty())args.add(a);if(!b.isEmpty())args.add(b);
        }else throw new IllegalArgumentException("Unknown action.");
        return args.toArray(new String[0]);
    }
    void pickFolder(){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        // Termux serves its local home without advertising Root.FLAG_LOCAL_ONLY.
        // Restrict the actual retained grant by provider and exact document ID in selected().
        i.putExtra(DocumentsContract.EXTRA_INITIAL_URI,DocumentsContract.buildDocumentUri(AUTHORITY,DIRECTORY));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        new AlertDialog.Builder(app).setTitle("Link Termux reports").setMessage(
            "In the Android picker choose Termux → DD-Pocket-Reports. Run a site review once to create it. The dashboard reads three saved summaries.")
            .setPositiveButton("Choose folder",(d,w)->{try{app.startActivityForResult(i,PICK_FOLDER);}
                catch(RuntimeException e){app.notice("Document picker unavailable.");}}).setNegativeButton("Cancel",null).show();
    }
    void selected(Uri tree) {
        try{
            String id=DocumentsContract.getTreeDocumentId(tree);
            if(!AUTHORITY.equals(tree.getAuthority()) || !DIRECTORY.equals(id))
                throw new IllegalArgumentException("Choose the dedicated Termux folder.");
            app.getContentResolver().takePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION);
            app.getPreferences(0).edit().putString(PREF,tree.toString()).apply();refresh();
        }catch(RuntimeException e){app.notice("Choose Termux → DD-Pocket-Reports. Single JSON files can also be opened in the report viewer.");}
    }
    boolean linked(){return app.getPreferences(0).contains(PREF);}
    static Uri linkedTree(android.content.Context context){
        String value=context.getSharedPreferences("DashboardActivity",0).getString(PREF,null);
        if(value==null) value=context.getSharedPreferences(DashboardActivity.class.getName(),0).getString(PREF,null);
        if(value==null)return null;
        Uri tree=Uri.parse(value);
        return AUTHORITY.equals(tree.getAuthority()) && DIRECTORY.equals(DocumentsContract.getTreeDocumentId(tree)) ? tree:null;
    }
    void refresh(){
        String value=app.getPreferences(0).getString(PREF,null);if(value==null||reading)return;
        reading=true;
        new Thread(()->{
            JSONObject[] found=new JSONObject[FILES.length];String info="Linked to Termux · saved receipts";
            try{
                Uri tree=Uri.parse(value);
                if(!AUTHORITY.equals(tree.getAuthority())||!DIRECTORY.equals(DocumentsContract.getTreeDocumentId(tree)))throw new IOException();
                Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,DIRECTORY);
                try(Cursor rows=app.getContentResolver().query(children,new String[]{"document_id","_display_name"},null,null,null)){
                    if(rows==null)throw new IOException();
                    while(rows.moveToNext()){
                        int i=Arrays.asList(FILES).indexOf(rows.getString(1));if(i<0||!(DIRECTORY+"/"+FILES[i]).equals(rows.getString(0)))continue;
                        try(InputStream in=app.getContentResolver().openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree,rows.getString(0)))){
                            if(in==null)throw new IOException();
                            JSONObject j=DashboardActivity.readObject(in);if(!SCHEMAS[i].equals(j.optString("schema")))throw new IOException();
                            if(i<3&&!same(j,records[i]))ReportModel.from(j);found[i]=j;
                        }catch(Exception e){info="Unreadable saved receipt · "+FILES[i];}
                    }
                }
                for(int i=0;i<3;i++){
                    JSONObject j=found[i];if(j==null||same(j,records[i]))continue;
                    boolean terminal=i==0?!j.optString("outcome").equals("pending"):i==1?!ReportModel.active(j.optString("status")):true;
                    if(terminal)try{app.library.save(j);}catch(Exception e){info="Receipt readable · private history save failed";}
                }
            }catch(Exception e){info="Report folder unavailable. Relink to refresh saved results.";Arrays.fill(found,null);}
            String result=info;
            app.runOnUiThread(()->{
                reading=false;if(app.isDestroyed()||app.isFinishing())return;
                boolean changed=!folderStatus.equals(result);
                for(int i=0;i<found.length;i++){changed|=!same(records[i],found[i]);records[i]=found[i];}
                folderStatus=result;if(changed)app.receiptsChanged();
            });
        }).start();
    }
    private static boolean same(JSONObject a,JSONObject b){return a==b||a!=null&&b!=null&&a.toString().equals(b.toString());}
    static String summary(JSONObject j) throws Exception {
        String schema=j.optString("schema");
        StringBuilder s=new StringBuilder();
        if(schema.equals("dd-pocket-recovery-v1")){
            s.append("Recovery ").append(j.getString("outcome")).append(" · ").append(j.getString("ended_utc"));
            for(String[] stage:new String[][]{{"Driver / managed interface","driver"},{"Android Wi-Fi","android_wifi"},
                    {"Association","association"},{"Global IP","global_ip"},{"Internet reachability","internet"}})
                s.append("\n").append(stage[0]).append(": ").append(j.optString(stage[1],"unknown"));
            if(!j.isNull("driver_mode"))s.append("\nDriver mode: ").append(j.getInt("driver_mode"));
            if(j.has("interface_type"))s.append(" | interface ").append(j.getString("interface_type"));
            if(j.has("enable_request"))s.append("\nAndroid enable request: ").append(j.getString("enable_request"));
            if(j.has("elapsed_s"))s.append("\nRecovery elapsed: ").append(j.getInt("elapsed_s")).append(" s");
            if(!j.isNull("tx_power_dbm"))s.append("\nReported transmit power: ").append(j.getDouble("tx_power_dbm")).append(" dBm");
            if(!"verified".equals(j.optString("outcome")))s.append("\nPause native collection until recovery is verified locally.");
        }else if(schema.equals("dd-pocket-collection-v1")){
            JSONArray passes=j.getJSONArray("passes");
            s.append(j.getString("site")).append(" · ").append(j.getString("status")).append(" · ").append(j.getString("updated_utc"))
                .append("\n").append(passes.length()).append("/").append(j.getInt("rounds")).append(" passes started");
            for(int n=0;n<Math.min(11,passes.length());n++){JSONObject p=passes.getJSONObject(n);
                s.append("\n").append(p.getInt("pass")).append(" ").append(p.getString("role")).append(" | recovery ")
                    .append(p.optBoolean("recovery_verified")?"verified":"unconfirmed");
                if(p.has("survey_id"))s.append(" | import ID ").append(p.getInt("survey_id"));
            }
        }else if(schema.equals("dd-pocket-site-review-v1")){
            s.append(j.getString("site")).append(" · ").append(j.getString("status")).append(" · ").append(j.getString("reviewed_utc"));
            s.append("\nFrozen references: ").append(j.getJSONArray("references"));
            if(!j.isNull("comparison"))s.append("\n").append(summary(j.getJSONObject("comparison")));
            JSONArray rows=j.getJSONArray("history");
            for(int n=0;n<Math.min(50,rows.length());n++){JSONObject r=rows.getJSONObject(n);
                s.append("\nID ").append(r.getInt("id")).append(" | ").append(r.getString("captured")).append(" local | ")
                   .append(r.getInt("verified")).append("/").append(r.getInt("frequencies")).append(" frequencies | ").append(r.getInt("beacons")).append(" beacons");
            }
        }else if(schema.equals("dd-pocket-baseline-check-v1")){
            s.append(j.getString("name")).append(" · ").append(j.getString("status")).append("\nComparison survey ID ").append(j.getInt("survey_id"))
             .append(" | reference IDs ").append(j.getJSONArray("reference_ids")).append("\nComparable MHz: ").append(j.getJSONArray("comparable_mhz"));
            JSONObject groups=j.getJSONObject("groups");
            for(String[] group:new String[][]{{"New for review","new_for_review"},{"Signal changed","signal_changes"},
                    {"Labeled AP missing","labeled_missing"},{"Coverage gap","coverage_gaps"},{"Limited evidence","limited_new"}}){
                JSONObject g=groups.optJSONObject(group[1]);if(g==null)continue;
                s.append("\n").append(group[0]).append(": ").append(g.getInt("count"));
                JSONArray items=g.getJSONArray("first");
                for(int n=0;n<Math.min(20,items.length());n++)s.append("\n  ").append(DashboardActivity.safe(items.getString(n)));
            }
        }else throw new IllegalArgumentException("Unsupported field report");
        return s.toString();
    }
}
