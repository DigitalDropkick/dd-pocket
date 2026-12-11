package com.digitaldropkick.pocket;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.os.Handler;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Read-only projection of native transmitter, managed scan and infrastructure evidence. */
final class WifiRoles {
    private static final String[] TABS = {"Advertising Wi-Fi", "Client heard", "Connected to my AP"};
    private final Activity owner;
    private final PocketUi ui;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler clock = new Handler(android.os.Looper.getMainLooper());
    private EnvironmentState env;
    private boolean held;
    private int tab, generation;
    private AlertDialog dialog;
    private ListView list;
    private TextView status;
    private Button[] tabs;
    private List<Item> visible = new ArrayList<>();
    private JSONObject hold;
    private JSONArray snapshots;
    private Map<String,String> names = new HashMap<>();
    private String note = "";

    WifiRoles(Activity owner, PocketUi ui) { this.owner = owner; this.ui = ui; }
    void update(EnvironmentState state, boolean paused) { env = state; held = paused; }

    static boolean unicast(String address) {
        return address!=null && address.matches("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}")
                && (Integer.parseInt(address.substring(0,2),16)&1)==0 && !address.equals("00:00:00:00:00:00");
    }
    static boolean supported(String address, int mhz) {
        if (!unicast(address)) return false;
        return (mhz>=2412 && mhz<=2472 && (mhz-2412)%5==0) ||
                mhz==5180 || mhz==5200 || mhz==5220 || mhz==5240 ||
                mhz==5745 || mhz==5765 || mhz==5785 || mhz==5805 || mhz==5825;
    }
    static String channel(int mhz) {
        int ch = android.net.wifi.ScanResult.convertFrequencyMhzToChannelIfSupported(mhz);
        return ch>0 ? "channel "+ch+" · "+mhz+" MHz" : "Frequency "+(mhz>0?mhz+" MHz":"unavailable");
    }
    static int center80(JSONObject r) {
        if(r.optInt("channel_width",-1)!=android.net.wifi.ScanResult.CHANNEL_WIDTH_80MHZ)return 0;
        int mhz=r.optInt("mhz"),center=r.optInt("center_freq0_mhz");
        int delta=Math.abs(mhz-center);
        return (center==5210||center==5775)&&(delta==10||delta==30)?center:0;
    }
    static void listen(Activity a,String address,int mhz,int center) {
        if (!supported(address,mhz)) {
            RegistryForms.error(a,"This radio hold supports 2.4 GHz channels 1–13 and selected non-DFS 5 GHz channels. A measured BSSID and frequency are required."); return;
        }
        a.startActivity(new Intent(a,AdvancedWifiActivity.class).putExtra("hold_bssid",address).putExtra("hold_mhz",mhz).putExtra("center_mhz",center));
    }
    static String age(long ts) {
        long d=System.currentTimeMillis()-ts;
        if(ts<=0 || d<0) return "unknown";
        return d<60_000 ? d/1000+" s ago" : d<3_600_000 ? d/60_000+" min ago" : stamp(ts);
    }
    static String stamp(long ts) { return ts>0 ? DateFormat.getDateTimeInstance().format(new Date(ts)) : "unknown"; }
    static String summary(JSONObject h) {
        if(h==null || h.length()==0)return "No channel hold measurements yet.";
        JSONObject counts=h.optJSONObject("counts");
        String state=h.optString("state","unknown");
        if (("starting".equals(state)||"listening".equals(state)) &&
                !RfEvidence.recent(h.optLong("updated_ms"),System.currentTimeMillis(),10_000))
            state="last saved update · current receiver state unverified";
        return channel(h.optInt("listening_frequency_mhz"))+" · "+state.replace('_',' ')+
                "\nMeasured listening time "+h.optLong("listening_ms")/1000+" s / "+h.optInt("requested_seconds")+" s"+
                " · "+(counts==null?0:counts.optInt("accepted"))+" frames · last observation "+age(h.optLong("last_observation_ms"))+
                (counts!=null&&counts.optInt("capacity_excluded_frames")>0?"\nCapacity exclusions: "+counts.optInt("capacity_excluded_frames"):"");
    }
    static String radioDetails(JSONObject r,int mhz) {
        JSONObject ad=r.optJSONObject("advertisement");
        StringBuilder b=new StringBuilder();
        b.append(r.optString("transmitter")).append("\nListened on ").append(channel(mhz))
         .append("\nFirst heard ").append(stamp(r.optLong("first_heard_ms"))).append("\nLast heard ").append(stamp(r.optLong("last_heard_ms")))
         .append("\nTransmitter median RSSI ").append(r.isNull("median_rssi_dbm")?"unavailable":r.optDouble("median_rssi_dbm")+" dBm")
         .append(" · ").append(r.optInt("rssi_samples")).append(" RSSI samples")
         .append("\nFrames ").append(r.optInt("samples")).append(" · ").append(r.optString("frame_categories","{}"));
        if (ad!=null) {
            b.append("\n").append(beaconDetails(r));
        } else {
            b.append("\n").append(r.isNull("bssid")?"Probe request: this transmitter searched. Association is unknown.":
                    "To AP "+r.optString("bssid")+". AP membership requires separate station-list evidence.");
        }
        return b.toString();
    }
    static String allocation(JSONObject record) {
        JSONObject a=record.optJSONObject("address_allocation");
        if(a==null)return "";
        if("registered prefix".equals(a.optString("status"))) return "\nIEEE prefix registrant · "+ReportModel.value(a,"registrant","undisclosed")
                +" (/"+a.optInt("bits")+"). Component supplier or address holder; product identity is unverified.";
        return "\nIEEE prefix · "+a.optString("status").replace("local or group address","locally administered BSSID; manufacturer lookup is inapplicable");
    }

    static String beaconDetails(JSONObject row) {
        JSONObject ad = row.optJSONObject("advertisement");
        if (ad == null)
            return "Summary only. This record retained no decoded beacon elements. Reanalyze an original capture or listen again."+allocation(row);
        boolean complete = ad.optBoolean("information_elements_complete");
        StringBuilder text = new StringBuilder("Broadcast evidence · ")
                .append(complete ? "complete element list" : "partial or unspecified element coverage");
        if (row.has("advertisement_at_ms")) text.append(" · ").append(stamp(row.optLong("advertisement_at_ms")));
        if (row.has("advertisement_frame")) text.append(" · ").append(row.optString("advertisement_frame").replace('_', ' '));
        text.append("\nSSID · ").append(ReportModel.value(ad,"ssid",ad.optString("ssid_state","unavailable")))
            .append("\nAdvertised primary channel · ").append(ReportModel.value(ad,"advertised_primary_channel","unresolved"));
        JSONObject channels = ad.optJSONObject("channel_evidence");
        if (channels != null && channels.length()>0) text.append(" · ").append(channels);
        text.append("\nAdvertised security · ").append(ReportModel.value(ad,"security","unavailable"));
        for (String[] field : new String[][]{{"advertised_authentication","Authentication"},{"advertised_phy","PHY capabilities"},
                    {"supported_rates_mbps","Supported legacy rates (Mb/s)"},{"clues","Setup clues"}}) {
            JSONArray list = ad.optJSONArray(field[0]);
            if (list != null && list.length() > 0) text.append("\n").append(field[1]).append(" · ").append(clues(list));
        }
        if (!ad.isNull("country_code")) text.append("\nAdvertised country · ").append(ad.optString("country_code"));
        if (!ad.isNull("beacon_interval_tu")) text.append("\nAdvertised interval · ").append(ad.optInt("beacon_interval_tu")).append(" TU (1.024 ms each)");
        if (!ad.isNull("dtim_period")) text.append("\nDTIM period · ").append(ad.optInt("dtim_period")).append(" beacon intervals");
        JSONObject product = ad.optJSONObject("wps_product"), history = row.optJSONObject("product_evidence");
        boolean found=false;
        for (String[] field : new String[][]{{"manufacturer","Manufacturer"},{"model_name","Model"},{"model_number","Model number"},{"device_type","Device type"}}) {
            JSONArray variants = history == null ? null : history.optJSONArray(field[0]);
            if (variants != null && variants.length()>0) {
                for (int i=0; i<variants.length(); i++) {
                    JSONObject v=variants.optJSONObject(i);
                    if (v!=null) text.append("\nWPS ").append(field[1]).append(" · ").append(ReportModel.value(v,"value","unavailable"))
                        .append(" · ").append(v.optInt("samples")).append(" samples · last ").append(stamp(v.optLong("last_ms")));
                }
                found=true;
            } else if (product != null && !product.isNull(field[0])) {
                text.append("\nWPS ").append(field[1]).append(" · ").append(ReportModel.value(product,field[0],"unavailable"));
                found=true;
            }
        }
        if (found) text.append("\nProduct clues are the transmitter’s own WPS claims.");
        else text.append(complete && ad.has("wps_product") ? "\nNo decodable WPS product description in this frame." : "\nProduct description unresolved with this recording.");
        text.append(allocation(row));
        return text.toString();
    }

    static String discoveryDetails(JSONObject r) {
        return RfEvidence.NATIVE.equals(r.optString("src")) ? beaconDetails(r) : androidDetails(r);
    }
    static String androidDetails(JSONObject r) {
        JSONObject primary=r.optJSONObject("channel_evidence");
        return "Android scan frequency "+channel(r.optInt("mhz"))+"\nAdvertised primary channel elements "+
                (primary==null||primary.length()==0?"unknown":primary.toString())+
                "\nAdvertised security capabilities "+ReportModel.value(r,"capabilities","unknown")+
                "\nSetup clues "+clues(r.optJSONArray("setup_clues"))+
                "\nJoin permissions and services available after joining are untested.";
    }
    private static String clues(JSONArray a) {
        List<String> values=new ArrayList<>();
        for(int i=0;a!=null && i<a.length();i++) values.add(a.optString(i));
        return values.isEmpty()?"none recorded":String.join(" · ",values);
    }
    private static final class Item {
        final String addr, title, body, source;
        final int freq;
        int center;
        final long at;
        Item(String addr,String title,String body,String source,int freq,long at) {
            this.addr=addr;this.title=title;this.body=body;this.source=source;this.freq=freq;this.at=at;
        }
        @Override public String toString() {return title+"\n"+source;}
    }
    void open(){
        dismiss();tab=0;
        LinearLayout box=RegistryForms.form(owner);
        status=ui.info(box,"Reading local evidence…");
        LinearLayout controls=ui.column();box.addView(controls);tabs=new Button[3];
        for(int i=0;i<TABS.length;i++){final int next=i;tabs[i]=ui.button(controls,TABS[i],false,()->{tab=next;render();});}
        list=new ListView(owner);box.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        list.setOnItemClickListener((parent,v,pos,id)->{if(pos<visible.size())detail(visible.get(pos));});
        dialog=new AlertDialog.Builder(owner).setTitle("Wi-Fi networks and clients").setView(box)
                .setNeutralButton("Asset coverage",(d,w)->owner.startActivity(new Intent(owner,InventoryCoverage.class)))
                .setNegativeButton("Back",null).create();
        dialog.setOnDismissListener(d->{generation++;clock.removeCallbacksAndMessages(null);dialog=null;});
        dialog.show();
        if(dialog.getWindow()!=null)dialog.getWindow().setLayout(-1,-1);
        load(++generation);
    }
    private void load(int ticket){
        if(dialog==null||ticket!=generation)return;
        worker.execute(()->{
            JSONObject latest=null;
            JSONArray station=null;
            Map<String,String> verified=new HashMap<>();
            String reason="";
            try (RfLedger ledger=new RfLedger(owner,false)){
                android.database.sqlite.SQLiteDatabase db=ledger.getReadableDatabase();
                JSONObject inv=InventoryBatch.read(db,InventoryBatch.STATIONS);
                if(inv!=null)station=inv.optJSONArray("station_snapshots");
                try(Cursor c=db.rawQuery("SELECT i.protocol,i.addr,a.name FROM asset_identity i JOIN asset a ON a.id=i.asset_id WHERE i.protocol IN ('wifi','network_client') AND i.confidence='verified' AND NOT EXISTS (SELECT 1 FROM receipt WHERE name='inventory-dispute/'||i.protocol||'/'||i.addr||'/'||i.asset_id)",null)){
                    while(c.moveToNext())verified.put(c.getString(0)+"/"+c.getString(1).toUpperCase(Locale.ROOT),c.getString(2));
                }
                RfFeed feed=new RfFeed(owner,ledger);
                if(feed.tree()==null)reason="Link Termux → DD-Pocket-Reports to read channel holds here.";
                else try(InputStream in=feed.open("wifi-hold-latest.json");ByteArrayOutputStream out=new ByteArrayOutputStream()){
                    byte[] b=new byte[8192]; int n;
                    while((n=in.read(b))!=-1){if(out.size()+n>8*1024*1024)throw new java.io.IOException("Size limit");out.write(b,0,n);}
                    JSONObject doc=new JSONObject(out.toString("UTF-8"));
                    if("dd-pocket-wifi-hold-v1".equals(doc.optString("schema")))latest=doc;
                    else reason="Unsupported channel report.";
                }catch(FileNotFoundException absent){reason="No saved channel hold in the linked folder.";}
            }catch(Exception unavailable){reason="Local evidence unavailable. Check Asset coverage and the linked reports folder.";}
            final JSONObject h=latest;final JSONArray snapshot=station; final String statusNote=reason;
            owner.runOnUiThread(()->{
                if(dialog==null||ticket!=generation)return;
                hold=h;snapshots=snapshot;names=verified;note=statusNote;render();
                clock.postDelayed(()->load(ticket),2500);
            });
        });
    }
    private String name(String role,String addr,String fallback){
        return names.getOrDefault(role+"/"+addr.toUpperCase(Locale.ROOT), fallback);
    }
    private String corroboration(String tx,String ap){
        List<String> lines=new ArrayList<>();
        for(int i=0;ap!=null && snapshots!=null && i<snapshots.length();i++){
            JSONObject s=snapshots.optJSONObject(i);
            if(s!=null&&tx.equalsIgnoreCase(s.optString("address"))&&ap.equalsIgnoreCase(s.optString("bssid")))
                lines.add("AP station snapshot · "+s.optString("observed","time unavailable")+" · "+s.optString("source"));
        }
        return lines.isEmpty()?"No matching AP station snapshot in this inventory.":String.join("\n",lines);
    }
    private void render(){
        if(dialog==null)return;
        List<Item> rows=new ArrayList<>();
        if(tab==2)rows.addAll(stationItems(snapshots,names));
        else {
            if(tab==0 && env!=null){
                for(JSONObject e:env.current.values()){
                    String src=e.optString("src");
                    if(!RfEvidence.WIFI.equals(src)&&!RfEvidence.NATIVE.equals(src))continue;
                    String addr=e.optString("addr");int freq=e.optInt("mhz");long at=e.optLong("at");
                    rows.add(new Item(addr,name("wifi",addr,ReportModel.value(e,"name",addr)),addr+"\n"+
                        discoveryDetails(e)+
                        "\nObserved "+stamp(at)+" · "+ReportModel.value(e,"class","source-reported")+" · RSSI "+ReportModel.value(e,"rssi","unknown"),
                        src+" · "+channel(freq)+" · "+age(at),freq,at));
                    rows.get(rows.size()-1).center=center80(e);
                }
            }
            JSONArray evidence=hold==null?null:hold.optJSONArray("observations");
            for(int i=0;evidence!=null&&i<evidence.length();i++){
                JSONObject e=evidence.optJSONObject(i);if(e==null)continue;
                boolean ad="advertising_wifi".equals(e.optString("role"));
                if(ad!=(tab==0))continue;
                String addr=e.optString("transmitter");int freq=hold.optInt("listening_frequency_mhz");
                long at=e.optLong("last_heard_ms");JSONObject adv=e.optJSONObject("advertisement");
                rows.add(new Item(addr,name(ad?"wifi":"network_client",addr,ReportModel.value(adv,"ssid",addr)),
                        radioDetails(e,freq)+(ad?"":"\n"+corroboration(addr,e.isNull("bssid")?null:e.optString("bssid"))),
                        "Channel hold · "+age(at)+" · "+e.optInt("samples")+" frames",ad?freq:0,at));
            }
        }
        rows.sort(Comparator.comparingLong((Item e)->e.at).reversed().thenComparing(e->e.addr));
        int first=list.getFirstVisiblePosition();View v=list.getChildAt(0);int top=v==null?0:v.getTop();
        visible=rows;list.setAdapter(new ArrayAdapter<>(owner,android.R.layout.simple_list_item_1,rows));
        if(first<rows.size())list.setSelectionFromTop(first,top);
        for(int i=0;i<3;i++)tabs[i].setEnabled(i!=tab);
        status.setText(TABS[tab]+" · "+rows.size()+" evidence rows\n"+(tab==2?
                "Association at the AP’s snapshot time. DHCP and ARP are separate LAN evidence.":
                (held?"Android display held. ":"")+summary(hold))+(note.isEmpty()||tab==2?"":"\n"+note));
    }
    private void detail(Item item) {
        AlertDialog.Builder d=new AlertDialog.Builder(owner).setTitle(item.title).setMessage(item.body).setNegativeButton("Back",null);
        if(tab==0) d.setNeutralButton("Analyze BSSID history",(a,w)->SavedResultsActivity.bssid(owner,item.addr));
        if(tab==0) d.setPositiveButton("Listen on this channel",(a,w)->listen(owner,item.addr,item.freq,item.center));
        d.show();
    }
    private static List<Item> stationItems(JSONArray entries,Map<String,String> names) {
        List<Item> items=new ArrayList<>();
        for(int i=0;entries!=null&&i<entries.length();i++){
            JSONObject s=entries.optJSONObject(i);if(s==null)continue;
            String addr=s.optString("address"), ap=s.optString("bssid"), when=s.optString("observed","");
            if(!unicast(addr)||!unicast(ap)||when.isEmpty())continue;
            String label=names.getOrDefault("network_client/"+addr.toUpperCase(Locale.ROOT),addr);
            items.add(new Item(addr,label,addr+"\nAP "+ap+"\nSource "+s.optString("source")+"\nStation snapshot "+when,
                    "AP "+ap+" · "+when,0,0));
        }
        return items;
    }
    static void stations(Activity a,JSONArray rows){
        List<Item> items=stationItems(rows,java.util.Collections.emptyMap());
        AlertDialog.Builder b=new AlertDialog.Builder(a).setTitle("Connected to my AP").setNegativeButton("Back",null);
        if(items.isEmpty())b.setMessage("No timestamped AP station snapshot in the reviewed inventory. Import the AP station list through the inventory workflow.");
        else b.setItems(items.stream().map(Item::toString).toArray(String[]::new),(d,i)->
                new AlertDialog.Builder(a).setTitle(items.get(i).title).setMessage(items.get(i).body).setPositiveButton("Done",null).show());
        b.show();
    }
    void dismiss(){if(dialog!=null)dialog.dismiss();}
    void close(){dismiss();clock.removeCallbacksAndMessages(null);worker.shutdown();}
}
