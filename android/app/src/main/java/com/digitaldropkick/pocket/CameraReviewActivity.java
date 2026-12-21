package com.digitaldropkick.pocket;

import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.widget.*;
import java.nio.file.*;
import java.util.*;
import org.json.*;

/** The review queue is scoped to authorized assets. No discovery, monitoring or network access. */
public final class CameraReviewActivity extends ReviewActivity {
    private int filter;
    private boolean add;
    private static final String[] FILTERS = {"All camera evidence","Verified interfaces","Setup history",
            "Self-reported types","Corrections"};

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        page("Camera review");
        add = state == null && getIntent().getBooleanExtra("add",false);
        filter = state == null ? 0 : state.getInt("filter");
        ui.info(ui.body,"Only your inventory. A type is a transmitter claim. Setup is an operator event. "
                + "A verified interface needs your confirmation. No recording or stream status is inferred.");
        ui.button(ui.body,"Add my camera",true,this::choose);
        ui.button(ui.body,"Import or record a dated AP list",false,() ->
                startActivity(new Intent(this,NetworkReviewActivity.class)));
        Button filters = ui.button(ui.body,"Show · "+FILTERS[filter],false,() -> {});
        filters.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Camera evidence")
                .setSingleChoiceItems(FILTERS,filter,(d,i) -> {
                    filter=i; filters.setText("Show · "+FILTERS[i]);d.dismiss();refresh();
                }).show());
        results();
    }

    @Override protected void onSaveInstanceState(Bundle state) { super.onSaveInstanceState(state);state.putInt("filter",filter); }
    @Override protected void onResume() {
        super.onResume();
        refresh();
        if (add) { add=false; choose(); }
    }

    private void choose() {
        RegistryForms.chooseAsset(this,ledger,worker,"Choose authorized equipment",this::register);
    }

    private void register(JSONObject existing) {
        LinearLayout f=RegistryForms.form(this);
        EditText name = RegistryForms.input(f,"Equipment name",existing==null?"":existing.optString("name"));
        name.setEnabled(existing==null);
        EditText model=RegistryForms.input(f,"Camera model","");
        EditText site=RegistryForms.input(f,"Site as recorded on AP list","");
        EditText network=RegistryForms.input(f,"Exact SSID or wired network scope","");
        RegistryForms.text(f,"Use an authorized inventory source. No reset or setup broadcast required.");
        Spinner source=RegistryForms.options(f,"Evidence source",CameraBook.SOURCES);
        EditText ref=RegistryForms.input(f,"Inventory reference (required for NVR, no passwords)","");
        Spinner medium=RegistryForms.options(f,"Permanent interface","Wi-Fi client","Ethernet");
        EditText address=RegistryForms.input(f,"Permanent client MAC (optional)","");
        CheckBox share=tick(f,"Share with private MeshDeck history (model, dated evidence and confirmed interfaces including setup)");
        CheckBox approve=tick(f,"I am authorized. I confirm this camera and any exact client above belong to the selected asset.");
        RegistryForms.text(f,"A new client adds an exact equipment link. Network permission and Home membership stay separate.");
        dialog("Add my camera",f,"Save camera",d -> {
            if (!approve.isChecked()) { RegistryForms.error(this,"Confirm the asset and exact link first.");return; }
            String id=existing==null?UUID.randomUUID().toString():existing.optString("id");
            String label=value(name), mac=value(address), role=CameraBook.CODES[medium.getSelectedItemPosition()];
            String evidence=source.getSelectedItem().toString();
            try {
                long now=System.currentTimeMillis();
                JSONObject p=CameraBook.registration(id,value(model),value(site),value(network),
                        evidence,value(ref),share.isChecked(),now);
                JSONObject link=mac.isEmpty()?null:CameraBook.link(p,role,mac,evidence,now);
                write(d,() -> CameraBook.register(ledger.getWritableDatabase(),label,p,link));
            } catch (JSONException bad) { RegistryForms.error(this,"Check model, site, network, source reference and interface."); }
        });
    }

    private void link(JSONObject p, boolean setup) {
        LinearLayout f=RegistryForms.form(this);
        Spinner type=RegistryForms.options(f,"Interface role",setup?CameraBook.ROLES:new String[]{"Wi-Fi client","Ethernet"});
        EditText address=RegistryForms.input(f,"Exact interface address","");
        Spinner proof=RegistryForms.options(f,"Source of confirmation",CameraBook.SOURCES);
        RegistryForms.text(f,"Setup AP or BLE is optional. Record only a broadcast you confirmed during normal setup. "
                + "Temporary links stay in this setup history. Permanent clients enter Known equipment.");
        CheckBox approve=tick(f,"I confirm this exact interface belongs to this camera.");
        dialog("Confirm another interface",f,"Confirm link",d -> {
            if (!approve.isChecked()) { RegistryForms.error(this,"Confirm the exact link first.");return; }
            try {
                JSONObject e=CameraBook.link(p,CameraBook.CODES[type.getSelectedItemPosition()],value(address),
                        proof.getSelectedItem().toString(),System.currentTimeMillis());
                write(d,() -> CameraBook.save(ledger.getWritableDatabase(),p,e));
            } catch (JSONException bad) { RegistryForms.error(this,bad.getMessage()); }
        });
    }

    private void mark(JSONObject p,String event) {
        long at=System.currentTimeMillis();
        confirm("Save operator mark",event.replace('_',' ')+" · "+WifiRoles.stamp(at)
                +"\nThis records your observation only. No radio changes.","Save mark",
                () -> CameraBook.save(ledger.getWritableDatabase(),p,ReviewLog.next(p,event,at)));
    }

    private void snapshots(JSONObject p,JSONObject link) {
        load(() -> {
            List<JSONObject> choices=new ArrayList<>();
            Path dir=getFilesDir().toPath().resolve("network-reviews");
            if (Files.isDirectory(dir)) try (DirectoryStream<Path> paths=Files.newDirectoryStream(dir,"*.json")) {
                for (Path path:paths) {
                    JSONObject result=CameraBook.fromFile(p,link,path,System.currentTimeMillis());
                    if (result!=null) choices.add(result);
                }
            }
            choices.sort(Comparator.comparingLong((JSONObject x)->x.optLong("measured")).reversed());
            return choices;
        }, choices -> {
            if (choices.isEmpty()) {
                RegistryForms.error(this,"No same-site, same-network dated match. Import an AP list or check scope and clock.");
                return;
            }
            String[] labels=new String[choices.size()];
            for (int i=0;i<labels.length;i++) labels[i]=CameraBook.summary(choices.get(i),System.currentTimeMillis());
            new AlertDialog.Builder(this).setTitle("Select dated evidence · "+link.optString("address"))
                    .setItems(labels,(d,i) -> confirm("Attach this client row",labels[i]
                            +"\nAn AP measurement describes its link to the client. Phone beacons describe the AP.",
                            "Attach",() -> CameraBook.save(ledger.getWritableDatabase(),p,choices.get(i))))
                    .setNegativeButton("Cancel",null).show();
        });
    }

    private static final class Page {
        final Map<String,String> names=new HashMap<>();
        final Set<String> verified=new HashSet<>();
        final List<JSONObject> claims=new ArrayList<>();
        final Map<String,JSONObject> reviews=new HashMap<>();
        List<JSONObject> log;
    }

    private Page read() throws Exception {
        Page page=new Page();
        SQLiteDatabase db=ledger.getReadableDatabase();
        page.log=ReviewLog.read(db,CameraBook.TOPIC);
        for (JSONObject a:AssetRegistry.assets(db)) page.names.put(a.getString("id"),a.getString("name"));
        for (JSONObject e:page.log) if ("link".equals(e.optString("event")) && CameraBook.registered(db,e))
            page.verified.add(e.getString("id"));
        for (JSONObject r:ReviewLog.read(db,"type_review")) page.reviews.put(r.getString("asset_id")+"/"+r.getString("address"),r);
        // Start from approved APs, never from a vendor, client address, or network name.
        try (Cursor c=db.rawQuery("SELECT asset_id,addr FROM asset_identity WHERE protocol='wifi' AND confidence='verified'",null)) {
            while (c.moveToNext()) {
                String id=c.getString(0),mac=c.getString(1);
                if (!ReviewLog.verified(db,id,"wifi",mac)) continue;
                for(String source:new String[]{RfEvidence.NATIVE,RfEvidence.WIFI})
                try (Cursor rows=db.rawQuery("SELECT row FROM observation WHERE src=? AND radio_addr=? "
                        +"AND category IN ('beacon','platform_update') AND (row LIKE '%device_type%' "
                        +"OR row LIKE '%wps_type%') ORDER BY t DESC LIMIT 128",new String[]{source,mac})) {
                    JSONObject sample=null; String last="";
                    while (rows.moveToNext()) {
                        JSONObject row=new JSONObject(rows.getString(0));
                        if (!WifiRoles.accessPoint(row)) continue;
                        WpsClaim claim=WpsClaim.read(row);
                        if ("absent".equals(claim.state) || "unavailable".equals(claim.state)) continue;
                        if (sample==null) { sample=row; last=claim.description; }
                        if (claim.camera) sample.put("mentioned",true);
                        if (!last.equals(claim.description) || "conflict".equals(claim.state)) sample.put("mixed",true);
                    }
                    if (sample!=null && sample.optBoolean("mentioned"))
                        page.claims.add(sample.put("asset_id",id).put("address",mac));
                }
            }
        }
        return page;
    }

    @Override void refresh() { load(this::read,this::render); }

    private void render(Page data) {
        list.removeAllViews();
        int count=0;
        for (JSONObject p:data.log) {
            if (!"register".equals(p.optString("event"))) continue;
            List<JSONObject> history=ReviewLog.group(data.log,p.optString("id"));
            List<JSONObject> active=ReviewLog.active(history);
            boolean corrected=active.size()!=history.size();
            String name=data.names.getOrDefault(p.optString("asset_id"),"Equipment unavailable");
            if (filter==4 && corrected) {
                ui.tile(list,name+" · corrected","View retained evidence",()->history(history));count++;
            }
            if (active.isEmpty() || filter==3 || filter==4) continue;
            if (filter==1 && active.stream().noneMatch(e -> data.verified.contains(e.optString("id")))) continue;
            if (filter==2 && "installed".equals(CameraBook.phase(active))) continue;
            card(data,p,name,history,active);count++;
        }
        for (JSONObject row:data.claims) {
            String id=row.optString("asset_id"), mac=row.optString("address");
            JSONObject review=data.reviews.get(id+"/"+mac);
            boolean declined=review!=null && review.optBoolean("disagree");
            if (declined ? filter!=4 : filter!=0 && filter!=3) continue;
            LinearLayout box=ui.panel(list);
            ui.section(box,(declined?"Operator disagrees · ":"Self-report · ")+data.names.get(id));
            ui.info(box,mac+"\n"+(row.optBoolean("mixed")?"Conflicting types in recent evidence. ":"")
                    + WpsClaim.read(row).explain(row,System.currentTimeMillis())
                    +"\nLatest of up to 128 saved type reports on this verified BSSID. No automatic camera assignment.");
            ui.button(box,declined?"Restore to review":"Disagree with camera claim",false,() ->
                    confirm("Save local correction","The original transmitter claim remains available.","Save review",() -> {
                        JSONObject note=ReviewLog.start("type_review",id,false,System.currentTimeMillis())
                                .put("address",mac).put("disagree",!declined);
                        SQLiteDatabase db=ledger.getWritableDatabase();
                        db.beginTransaction();
                        try { ReviewLog.append(db,note,0);db.setTransactionSuccessful(); }
                        finally { db.endTransaction(); }
                    }));
            count++;
        }
        if (count==0) ui.info(list,"No matching camera evidence in your authorized inventory. Add an installed camera "
                +"from its label or app. A setup broadcast can be absent.");
    }

    private void card(Page data,JSONObject p,String name,List<JSONObject> log,List<JSONObject> active) {
        LinearLayout box=ui.panel(list);
        ui.section(box,name+" · "+p.optString("model"));
        long now=System.currentTimeMillis();
        ui.info(box,"Owner inventory · "+p.optString("source")+" "+p.optString("reference")
                +"\n"+p.optString("site")+" · "+p.optString("network")+" · "+(p.optBoolean("share")?"Private sync enabled":"Local review")
                +"\nLast confirmed "+WifiRoles.stamp(p.optLong("started"))+" · "+ReviewLog.age(p.optLong("started"),now));
        String phase=CameraBook.phase(active);
        boolean setup=phase.equals("setup_start") || phase.equals("network_joined");
        for (JSONObject e:active) {
            String event=e.optString("event");
            if (event.equals("link") && CameraBook.permanent(e)) {
                boolean valid=data.verified.contains(e.optString("id"));
                ui.section(box,(valid?"Verified interface":"Review assignment")+" · "+e.optString("role"));
                ui.info(box,e.optString("address")+" · "+e.optString("source")).setTextIsSelectable(true);
                if (!valid) continue;
                List<JSONObject> matches=new ArrayList<>();
                for (JSONObject s:active) if (e.optString("id").equals(s.optString("link"))) matches.add(s);
                matches.sort(Comparator.comparingLong((JSONObject s)->s.optLong("measured")).reversed());
                if (matches.isEmpty()) ui.info(box,"No dated association. An AP beacon measures the AP only.");
                else {
                    JSONObject first=matches.get(0);
                    boolean conflict=matches.stream().anyMatch(s -> s.optLong("measured")==first.optLong("measured")
                            && (!s.optString("state").equals(first.optString("state")) || !s.optString("ap").equals(first.optString("ap"))));
                    ui.info(box,conflict?"Conflicting snapshots at the same time. Review evidence history.":CameraBook.summary(first,now));
                    ui.info(box,"No phone-to-camera distance. Current connection beyond this dated list is unknown.");
                }
                ui.button(box,"Attach dated AP evidence",false,()->snapshots(p,e));
            } else if (event.equals("link")) {
                ui.info(box,"Operator setup history · "+e.optString("role").replace('_',' ')+" · "+e.optString("address")
                        +" · "+WifiRoles.stamp(e.optLong("started"))+" · temporary only");
            } else if (!event.equals("register") && !event.equals("snapshot"))
                ui.info(box,"Operator mark · "+event.replace('_',' ')+" · "+WifiRoles.stamp(e.optLong("started")));
        }
        ui.button(box,"Confirm another interface",false,()->link(p,setup));
        if (!setup) ui.button(box,"Mark setup start",false,()->mark(p,"setup_start"));
        else {
            if (phase.equals("setup_start")) ui.button(box,"Mark network joined",false,()->mark(p,"network_joined"));
            ui.button(box,"Mark setup ended",false,()->mark(p,"setup_end"));
        }
        ui.button(box,"Evidence history",false,()->history(log));
        JSONObject last=active.get(active.size()-1);
        ui.button(box,"Correct last step",false,() -> confirm("Withdraw "+last.optString("event").replace('_',' '),
                "Keeps the original history. "+(last.optBoolean("created")?"Releases only the unchanged new client link created in this step."
                        :"Existing registry assignments stay intact.")+" Repeat to correct an earlier step.","Withdraw step",() ->
                        CameraBook.save(ledger.getWritableDatabase(),p,ReviewLog.next(p,"withdraw",System.currentTimeMillis())
                                .put("target",last.getString("id")))));
        ui.gap(list,12);
    }

    private void history(List<JSONObject> rows) {
        StringBuilder text=new StringBuilder();
        for (JSONObject e:rows) {
            text.append(WifiRoles.stamp(e.optLong("started"))).append(" · ").append(e.optString("event").replace('_',' '))
                    .append(" · ").append(e.optString("id").substring(0,8)).append("\n");
            for (String key:new String[]{"source","model","role","address","target"})
                if (e.has(key)) text.append(e.optString(key)).append(" ");
            if (e.has("digest")) text.append(CameraBook.summary(e,System.currentTimeMillis()));
            text.append("\n\n");
        }
        new AlertDialog.Builder(this).setTitle("Retained camera evidence").setMessage(text.toString())
                .setPositiveButton("Done",null).show();
    }
}
