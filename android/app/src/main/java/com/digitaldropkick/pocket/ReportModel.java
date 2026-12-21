package com.digitaldropkick.pocket;

import org.json.*;
import java.util.*;

/** Presentation of recorded evidence. Classification is scoped to the original source. */
final class ReportModel {
    static final String KNOWN="Operator-labeled", PARTIAL="Partial ID", UNKNOWN="Unidentified", LIMIT="Coverage", RECORD="Record", CHANGE="Change";
    static final String SITE="dd-pocket-site-review-v1", HEALTH="dd-pocket-recovery-v1", SESSION="dd-pocket-collection-v1",
        BASELINE="dd-pocket-baseline-check-v1", PCAP="dd-pocket-pcap-metadata-v1";
    static final String ROOT_SURVEY="dd-pocket-monitor-export-v1", FROZEN="dd-pocket-saved-reference-v1",
        FIELDKIT="dd-pocket-fieldkit-wifi-v1";
    static final class Row {
        final String title, category, summary, detail;
        final long samples;
        String bssid = "", captureKey = "";
        long offset;
        int mhz;
        boolean inHistory;
        Row transmitter(String address,int frequency,boolean history) {
            bssid = address; mhz = frequency; inHistory=history; return this;
        }
        Row(String title,String category,String summary,String detail,long samples){
            this.title=title;this.category=category;this.summary=summary;this.detail=detail;this.samples=samples;
        }
        boolean matches(String term){return (title+" "+summary+" "+detail+" "+category).toLowerCase(Locale.ROOT).contains(term);}
    }
    long nextFrameOffset = -1;
    final List<Row> rows=new ArrayList<>();
    String title, subtitle="", note="";
    static String value(JSONObject o,String key,String fallback){
        if(o==null||o.isNull(key))return fallback;
        String s=DashboardActivity.safe(o.optString(key)).trim();return s.isEmpty()?fallback:s;
    }
    static String power(JSONObject j){
        double p=j.optDouble("tx_power_dbm",Double.NaN);
        return Double.isFinite(p)?String.format(Locale.US,"%.2f dBm",p):"unknown";
    }
    static String human(String s){return s.replace('_',' ');}
    static String stamp(JSONObject j){
        for(String k:new String[]{"ended_utc","updated_utc","reviewed_utc","started_utc"})
            if(!j.isNull(k))return value(j,k,"");
        return "";
    }
    static String fields(JSONObject o){
        if(o==null)return "Unavailable";
        List<String> keys=new ArrayList<>();o.keys().forEachRemaining(keys::add);Collections.sort(keys);
        StringBuilder text=new StringBuilder();
        for(String key:keys){if(text.length()>0)text.append('\n');text.append(human(key)).append("  ").append(value(o,key,"unreported"));}
        return text.toString();
    }
    static boolean ble(String schema){return schema.equals("dd-pocket-ble-v1")||schema.equals("dd-pocket-ble-v2");}
    static boolean active(String state){return Arrays.asList("waiting","awaiting_operator","observing","restoring").contains(state);}
    static String kind(JSONObject j){
        switch(j.optString("schema")){
            case "dd-pocket-bssid-history-v1":return "BSSID evidence history";
            case "dd-pocket-beacon-fields-v1":return "Beacon field inspector";
            case ROOT_SURVEY:return "Root Wi-Fi survey"; case FROZEN:return "Frozen reference"; case FIELDKIT:return "FieldKit Wi-Fi";
            case SITE:return "Site review"; case HEALTH:return "Wi-Fi recovery"; case SESSION:return "Wi-Fi session";
            case BASELINE:return "Baseline comparison"; case PCAP:return "PCAP statistics";
            case "dd-pocket-ble-v1":case "dd-pocket-ble-v2":return "Bluetooth survey";
            case "":if(j.has("coverage")&&j.has("observations"))return "Wi-Fi survey";break;
        }
        throw new IllegalArgumentException("Unsupported report type");
    }
    static List<Row> select(List<Row> rows,String query,String filter,String sort){
        String term=query.trim().toLowerCase(Locale.ROOT);
        List<Row> result=new ArrayList<>();
        for(Row r:rows)if((filter.equals("All")||r.category.equals(filter))&&r.matches(term))result.add(r);
        if(sort.equals("Name"))result.sort(Comparator.comparing(r->r.title,String.CASE_INSENSITIVE_ORDER));
        if(sort.equals("Samples"))result.sort(Comparator.comparingLong((Row r)->r.samples).reversed());
        return result;
    }
    static JSONArray array(JSONObject j,String key){JSONArray a=j.optJSONArray(key);return a==null?new JSONArray():a;}
    static String timestamp(String s){
        try{return java.time.format.DateTimeFormatter.ofPattern("MMM d yyyy, HH:mm z",Locale.getDefault())
            .withZone(java.time.ZoneId.systemDefault()).format(java.time.OffsetDateTime.parse(s).toInstant());}
        catch(RuntimeException e){return DashboardActivity.safe(s);}
    }
    static Row wifi(JSONObject o,boolean labeledSource){
        String label=labeledSource?value(o,"operator_label",""):"", name=value(o,"ssid",""), addr=value(o,"bssid","Address unavailable");
        String category=!label.isEmpty()?KNOWN:!name.isEmpty()?PARTIAL:UNKNOWN;
        String freq=value(o,"frequency_mhz","?")+" MHz", samples=value(o,"samples","unknown")+" samples";
        JSONObject ad=o.optJSONObject("advertisement");
        String ssid=name.isEmpty()?(ad==null?"unreported":value(ad,"ssid_state","unreported")):name;
        String measured=o.has("rssi_avg")?signal(o):"Receiver RSSI unavailable";
        return new Row(!label.isEmpty()?label:!name.isEmpty()?name:addr,category,freq+" · "+samples+(o.has("rssi_avg")?"":" · no RSSI"),
            "BSSID  "+addr+"\nAdvertised SSID  "+ssid+"\n"+measured+"\n"+WifiRoles.beaconDetails(o)+
            (label.isEmpty()?"":"\nLabel source  Operator’s site inventory"),o.optLong("samples",0)).transmitter(addr,o.optInt("frequency_mhz"),false);
    }
    static String signal(JSONObject o){return "RSSI min / mean / max  "+value(o,"rssi_min","?")+" / "+
        value(o,"rssi_avg","?")+" / "+value(o,"rssi_max","?")+" dBm";}
    static Row bluetooth(JSONObject o){
        String addr=value(o,"address","Address unavailable"), name=value(o,"name",""), refs=MainActivity.referenceLabels(o);
        boolean clues=!name.isEmpty();
        JSONArray companies=array(o,"manufacturer_ids");
        for(int i=0;i<Math.min(companies.length(),32);i++)clues|=AssignedNumbers.COMPANIES.containsKey(companies.optInt(i,-1));
        for(String key:new String[]{"service_uuids","service_data_uuids"}){
            JSONArray services=array(o,key);
            for(int i=0;i<Math.min(services.length(),32);i++)clues|=AssignedNumbers.SERVICES.containsKey(services.optString(i).toLowerCase(Locale.ROOT));
        }
        int bond=o.optInt("local_bond_state",-1);
        String relation=bond==12?"bonded":bond==10?"none":bond==11?"bonding":"unknown";
        return new Row(name.isEmpty()?addr:name,clues?PARTIAL:UNKNOWN,value(o,"samples","?")+" samples · "+value(o,"rssi_avg","?")+" dBm BSSID-group mean",
            "Address  "+addr+"\nLocal bond  "+relation+"\n"+signal(o)+"\nIncomplete samples  "+value(o,"incomplete_data_samples","unknown")+
            "\nConnectable samples  "+value(o,"connectable_samples","unknown")+"\nFirst seen  "+value(o,"first_seen_utc","unknown")+
            "\nLast seen  "+value(o,"last_seen_utc","unknown")+"\n"+refs+(o.optBoolean("identifier_lists_limited")?"\nIdentifier list reached its collection limit.":""),o.optLong("samples",0));
    }
    static JSONObject measuredWifi(JSONObject site){
        if(site==null)return null;
        JSONArray history=array(site,"history");
        for(int i=0;i<history.length();i++){
            JSONObject r=history.optJSONObject(i);
            if(r!=null&&r.optInt("beacons")>0&&r.optInt("verified")>0)
                return r;
        }
        return null;
    }
    static String latestWifi(JSONObject site){
        JSONObject r=measuredWifi(site);if(r==null)return "";
        return value(site,"site","")+" · ID "+value(r,"id","?")+" · "+value(r,"captured","unknown")+" local\n"+
            r.optInt("beacons")+" beacons · "+r.optInt("verified")+"/"+r.optInt("frequencies")+" frequencies";
    }
    static ReportModel inventory(JSONObject site)throws JSONException{
        ReportModel m=new ReportModel();m.title="Inventory";
        m.subtitle=value(site,"site","")+" · latest import "+value(site,"observation_survey_id","unavailable");
        m.note="Site labels come from the operator. Observed addresses show radio visibility. Network membership requires separate evidence.";
        if(!site.has("equipment"))m.note+=" This earlier review has no equipment details. Refresh the site review with the matching backend.";
        JSONArray known=array(site,"equipment"),obs=array(site,"observations");
        for(int i=0;i<known.length();i++){
            JSONObject k=known.getJSONObject(i);m.rows.add(new Row(value(k,"name","Labeled equipment"),KNOWN,"Site inventory · saved label",
                "BSSID  "+value(k,"bssid","unknown")+"\nSource  Operator’s label for "+value(site,"site","this site"),0));
        }
        for(int i=0;i<obs.length();i++)m.rows.add(wifi(obs.getJSONObject(i),true));
        if(known.length()<site.optInt("equipment_count")||obs.length()<site.optInt("observation_count"))
            m.note+=" Summary includes "+known.length()+"/"+site.optInt("equipment_count")+" labels and "+obs.length()+"/"+site.optInt("observation_count")+" observation rows.";
        return m;
    }
    static ReportModel from(JSONObject j)throws Exception{
        ReportModel m=new ReportModel();m.title=kind(j);m.subtitle=timestamp(stamp(j));String schema=j.optString("schema");
        if ("dd-pocket-bssid-history-v1".equals(schema)) {
            m.title="BSSID evidence history"; m.subtitle=j.getString("bssid");
            JSONArray rows=array(j,"evidence"); long n=0;
            java.util.Set<String> surveys=new java.util.HashSet<>();
            for(int i=0;i<rows.length();i++) {
                JSONObject row=rows.getJSONObject(i); String source=row.getString("source");
                surveys.add(source.startsWith("fieldcaptures/")||"imported_inventory".equals(row.optString("source_kind"))?source:source.split("/",2)[0]);
                n+=row.optLong("samples");
                String evidence=WifiRoles.beaconDetails(row);
                if(row.optJSONObject("advertisement")==null && !row.optString("ssid").isEmpty()) evidence+="\nRecorded SSID · "+value(row,"ssid","unavailable");
                if(row.has("survey_captured")) evidence+="\nSurvey time · "+value(row,"survey_captured","unknown")+" local";
                JSONObject load=row.optJSONObject("ap_reported_load");
                if(load!=null) evidence+=String.format(Locale.getDefault(),
                    "\nAP-reported station count · %d–%d\nAP-reported channel utilization · %.1f–%.1f%% · %d load reports",
                    load.optInt("stations_min"),load.optInt("stations_max"),100.0*load.optInt("utilization_255_min")/255,
                    100.0*load.optInt("utilization_255_max")/255,load.optInt("samples"));
                if(load!=null && load.has("admission_32us_per_s_min"))
                    evidence+="\nAvailable admission capacity · "+load.optInt("admission_32us_per_s_min")+"–"
                            +load.optInt("admission_32us_per_s_max")+" × 32 µs/s · repeated reports may share a window";
                if (row.optJSONObject("element_counts")!=null) evidence+="\nElement ID → frames containing it · "+row.optJSONObject("element_counts");
                JSONObject variants=row.optJSONObject("broadcast_clues");
                if(variants!=null){
                    for(String field:new String[]{"ssid","security","primary_channel","authentication","phy","country","setup","security_details","vendor_element_prefixes","extension_ids"}){
                        JSONObject values=variants.optJSONObject(field); if(values==null)continue;
                        for(Iterator<String> it=values.keys(); it.hasNext();) {
                            String val=it.next(); JSONObject evidenceRow=values.optJSONObject(val);
                            evidence+="\n"+human(field)+" · "+val+" · "+evidenceRow.optInt("samples")+" frames · last "+WifiRoles.stamp(evidenceRow.optLong("last_ms"));
                        }
                    }
                }
                if(row.optBoolean("clue_view_limited")) evidence+="\nVariant display limit reached. The original capture is retained.";
                if (row.has("rssi_avg")) evidence+="\n"+signal(row);
                if (row.has("median_rssi_dbm")) evidence+="\nTransmitter median · "+value(row,"median_rssi_dbm","unknown")+" dBm";
                if (row.has("first_heard_ms")) evidence+="\nFirst heard · "+WifiRoles.stamp(row.optLong("first_heard_ms"));
                if (row.has("last_heard_ms")) evidence+="\nLast heard · "+WifiRoles.stamp(row.optLong("last_heard_ms"));
                String frequency = row.isNull("frequency_mhz") ? "frequency unavailable" : row.optInt("frequency_mhz")+" MHz";
                Row finding=new Row(source,RECORD,human(value(row,"source_kind",""))+" · "+frequency+" · "+row.optLong("samples")+" samples",evidence,row.optLong("samples")).transmitter(m.subtitle,row.optInt("frequency_mhz"),true);
                finding.captureKey=row.optString("capture_key");
                finding.offset=row.optLong("first_frame_offset",0);
                m.rows.add(finding);
            }
            java.util.LinkedHashSet<String> products=new java.util.LinkedHashSet<>();
            for(int i=0;i<rows.length();i++){
                JSONObject product=rows.getJSONObject(i).optJSONObject("product_evidence");
                if(product==null)continue;
                for(String key:new String[]{"manufacturer","model_name","model_number","device_type"}){
                    JSONArray variants=product.optJSONArray(key);
                    for(int k=0;variants!=null&&k<variants.length();k++){
                        JSONObject v=variants.optJSONObject(k);
                        if(v!=null)products.add(key.replace('_',' ')+" · "+value(v,"value","unavailable"));
                    }
                }
            }
            m.note=(products.isEmpty()?"":"Self-reported WPS clues\n"+String.join("\n",products)+"\n\n")+n+" exact-address samples across "+surveys.size()+" survey or capture sources. Rechecked "+j.optLong("raw_frames_checked")+" capture records in "+j.optInt("captures_checked")+" files. Source summaries cover earlier captures. Identity and ownership require independent confirmation.";
            m.note+=WifiRoles.allocation(j);
            int gaps=j.optInt("limitations_count");
            if (gaps>0) m.note+="\nPartial evidence · "+gaps+" source issues. "+array(j,"issues");
        }else if("dd-pocket-beacon-fields-v1".equals(schema)){
            m.subtitle=value(j,"bssid","")+" · "+value(j,"source","");
            JSONArray frames=array(j,"frames");
            m.nextFrameOffset=j.optLong("next_offset",-1);
            m.note=frames.length()+" matching advertisements on this page · "+j.optInt("records_checked")+" capture records examined.";
            if (m.nextFrameOffset<0) m.note+=j.has("issue")?"\nPartial read · "+value(j,"issue","Read error"):" End of capture.";
            m.note+="\nOffsets are byte positions in the capture. Each field includes its recorded bytes. Unresolved fields keep their original value.";
            for(int i=0;i<frames.length();i++){
                JSONObject frame=frames.getJSONObject(i), rx=frame.getJSONObject("receiver");
                StringBuilder evidence=new StringBuilder("Original capture offset · "+frame.getLong("offset"));
                evidence.append("\nCaptured / original bytes · ").append(frame.optInt("stored_bytes")).append(" / ").append(frame.optInt("original_bytes"));
                evidence.append("\nReceiver frequency · ").append(value(rx,"freq","unavailable")).append(rx.has("freq")?" MHz":"");
                for(String[] item:new String[][]{{"signal","RSSI","dBm"},{"noise","Noise","dBm"},{"legacy_rate_mbps","Reported legacy rate","Mb/s"},{"tsft","Receiver clock","µs"}})
                    if(rx.has(item[0])) evidence.append("\n").append(item[1]).append(" · ").append(value(rx,item[0],"")).append(" ").append(item[2]);
                if(rx.has("flags"))evidence.append("\nRadio flags · ").append(String.format(Locale.ROOT,"0x%02x",rx.optInt("flags")));
                evidence.append("\nRadiotap presence words (hex) · ").append(array(frame,"radiotap_words"))
                    .append("\nPresent field indexes, first word · ").append(array(frame,"initial_radiotap_fields"));
                evidence.append("\nTransmitter clock · ").append(frame.optLong("transmitter_clock_us")).append(" µs")
                    .append("\nSequence / fragment · ").append(frame.optInt("sequence")).append(" / ").append(frame.optInt("fragment"))
                    .append("\nBeacon interval · ").append(frame.optInt("interval_tu")).append(" TU")
                    .append("\nCapability flags (wire hex) · ").append(frame.optString("capability_bits"))
                    .append("\nReceiver header (hex) · ").append(frame.optString("radiotap_hex"))
                    .append("\nManagement header and fixed fields (hex) · ").append(frame.optString("header_hex"));
                JSONArray fields=array(frame,"fields");
                for(int n=0;n<fields.length();n++){
                    JSONObject f=fields.getJSONObject(n);
                    evidence.append("\n\nIE ").append(f.optInt("id")).append(" · ").append(value(f,"label","Unrecognized"))
                        .append(" · byte ").append(f.optInt("offset")).append(" · ").append(value(f,"declared_bytes","unknown")).append(" bytes");
                    if(!f.optBoolean("complete"))evidence.append(" · truncated");
                    if(f.has("meaning"))evidence.append("\n").append(value(f,"meaning",""));
                    evidence.append("\nHex · ").append(f.optString("value_hex").isEmpty()?"(empty)":f.optString("value_hex"));
                }
                if(!frame.optString("trailer_hex").isEmpty())evidence.append("\nCaptured trailer (hex) · ").append(frame.optString("trailer_hex"));
                evidence.append("\nFrame SHA-256 · ").append(frame.optString("sha256"));
                m.rows.add(new Row("Frame at byte "+frame.getLong("offset"),frame.optBoolean("element_list_complete")?RECORD:LIMIT,
                        WifiRoles.stamp(frame.optLong("at"))+" · "+human(value(frame,"frame_kind","advertisement"))+" · "+fields.length()+" elements",
                        evidence.toString(),1));
            }
        }else if(ble(schema)){
            BleArchive.Summary s=new BleArchive.Summary(j);
            m.subtitle=human(s.outcome)+" · "+m.subtitle;String summary=s.text();m.note=summary.substring(summary.indexOf('\n')+1);
            if(j.has("requested_seconds"))m.note+="\nRequested "+value(j,"requested_seconds","?")+" s · elapsed "+(j.isNull("elapsed_ms")?"unknown":j.optLong("elapsed_ms")/1000+" s");
            if(!s.outcome.equals("completed")||s.limited)m.note+="\nPartial coverage. Review the scan outcome.";
            m.note+="\nCounts refer to advertising addresses. Addresses can rotate. First seen describes this observation window. A local bond describes this handset only.";
            JSONArray a=j.getJSONArray("observations");for(int i=0;i<a.length();i++)m.rows.add(bluetooth(a.getJSONObject(i)));
        }else if(schema.equals(ROOT_SURVEY)){
            JSONObject inv=j.optJSONObject("inventory"), session=j.optJSONObject("session"), recovery=j.optJSONObject("recovery");
            JSONObject hold=j.optJSONObject("channel_hold");
            if(hold!=null){
                m.title="Wi-Fi channel hold";
                m.note=WifiRoles.summary(hold)+"\nRSSI belongs to the transmitter of each accepted frame.";
                JSONArray evidence=array(hold,"observations");
                for(int i=0;i<evidence.length();i++){
                    JSONObject r=evidence.getJSONObject(i);
                    String role="advertising_wifi".equals(r.optString("role"))?"Advertising Wi-Fi":"Client heard";
                    m.rows.add(new Row(role+" · "+value(r,"transmitter","unavailable"),RECORD,
                        r.optInt("samples")+" frames · median RSSI "+value(r,"median_rssi_dbm","unavailable"),
                        WifiRoles.radioDetails(r,hold.optInt("listening_frequency_mhz")),r.optInt("samples")).transmitter("advertising_wifi".equals(r.optString("role"))?r.optString("transmitter"):"",hold.optInt("listening_frequency_mhz"),false));
                }
            }else if(inv!=null){ReportModel inventory=from(inv);m.rows.addAll(inventory.rows);m.note="Beacon survey · advertising Wi-Fi only. Client transmissions were outside this survey’s scope.\n"+inventory.note;}
            else m.note="No finalized inventory.";
            m.subtitle=value(session,"captured",value(session,"survey",value(session,"title","Saved beacon measurements")));
            m.note+="\nSite  "+value(session,"site","Unassigned")+" · recovery  "+human(value(recovery,"outcome","unverified"));
            if(session!=null && session.has("state"))m.note+="\nCollection  "+human(value(session,"state","unknown"));
            if(session!=null && session.has("requested_site")&&!session.optString("requested_site").isEmpty())m.note+="\nRequested site  "+value(session,"requested_site","")+" · import "+value(session,"site_import","unconfirmed");
            if(j.has("limitation"))m.note+="\n"+value(j,"limitation","");
            if(recovery!=null && recovery.length()>0){
                m.rows.add(new Row("Managed Wi-Fi recovery", "verified".equals(recovery.optString("outcome"))?RECORD:LIMIT,
                    human(value(recovery,"outcome","unverified")),fields(recovery),0));
            }
        }else if(schema.equals(FIELDKIT)){
            JSONArray rows=j.getJSONArray("observations");
            m.note=rows.length()+" Wi-Fi scan rows saved by Termux:API. Capture time and cache age depend on the original scan.";
            for(int i=0;i<rows.length();i++){JSONObject r=rows.getJSONObject(i);String name=value(r,"ssid","");
                m.rows.add(new Row(name.isEmpty()?value(r,"bssid","Unnamed network"):name,name.isEmpty()?UNKNOWN:PARTIAL,
                    value(r,"frequency_mhz",value(r,"frequency","?"))+" MHz · "+value(r,"rssi",value(r,"level","?"))+" dBm",fields(r),1));}
        }else if(schema.equals(FROZEN)){
            JSONObject ref=j.getJSONObject("reference");
            m.subtitle=value(ref,"site","Site")+" / "+value(ref,"name","Reference");
            m.note="Frozen "+timestamp(value(ref,"created_utc","date unavailable"))+". Only later same-site surveys can establish change.";
            JSONArray training=ref.getJSONArray("surveys");
            for(int i=0;i<training.length();i++){JSONObject t=training.getJSONObject(i);
                m.rows.add(new Row("Training survey "+value(t,"id","?"),RECORD,value(t,"captured","unknown")+" local",fields(t),0));}
            if(j.optJSONObject("comparison")!=null)m.comparison(j.getJSONObject("comparison"));
            else m.note+="\n"+value(j,"limitation","No held-out comparison available.");
        }else if(schema.isEmpty()){
            JSONArray frequencies=j.getJSONArray("coverage"),obs=j.getJSONArray("observations");int verified=0;
            for(int i=0;i<frequencies.length();i++){
                JSONObject f=frequencies.getJSONObject(i);if(f.optString("status").equals("observed"))verified++;
                m.rows.add(new Row(value(f,"frequency_mhz","?")+" MHz","observed".equals(f.optString("status"))?RECORD:LIMIT,
                    human(value(f,"status","unverified"))+" · "+value(f,"valid_beacons","unknown")+" valid beacons"+CustomBeaconPlan.timing(f),fields(f),f.optLong("valid_beacons")));
            }
            long total=0;
            for(int i=0;i<frequencies.length();i++)total+=frequencies.getJSONObject(i).optLong("valid_beacons");
            m.note=verified+"/"+frequencies.length()+" frequencies with verified beacons · "+total+" valid beacons · "+obs.length()+" AP/frequency observations";
            for(int i=0;i<obs.length();i++)m.rows.add(wifi(obs.getJSONObject(i),false));
            JSONArray unmeasured=array(j,"identity_only_observations");
            if(unmeasured.length()>0)m.note+="\n"+unmeasured.length()+" AP/frequency rows have frames without a signal-strength reading.";
            for(int i=0;i<unmeasured.length();i++)m.rows.add(wifi(unmeasured.getJSONObject(i),false));
        }else if(schema.equals(PCAP)){
            JSONArray captures=j.getJSONArray("captures");m.note=captures.length()+" scoped captures. Counts describe captured frames.";
            if(captures.length()==0)m.note+=" Insufficient observations.";
            for(int i=0;i<captures.length();i++){
                JSONObject c=captures.getJSONObject(i);JSONArray aps=c.getJSONArray("access_points");String cap="Capture "+(i+1);
                if(aps.length()==0||"insufficient_observations".equals(c.optString("observation_status")))m.rows.add(new Row(cap,LIMIT,"Insufficient observations",human(value(c,"observation_reason","No usable access-point records")),0));
                JSONObject counts=c.optJSONObject("counts");
                m.rows.add(new Row(cap+" · record counts",RECORD,value(counts,"analyzed_frames","?")+" analyzed / "+value(counts,"pcap_records","?")+" records",
                    "Source  "+value(c,"source","unknown")+"\nFirst / last (Unix seconds)  "+value(c,"first_epoch","unknown")+" / "+value(c,"last_epoch","unknown")+
                    "\nObserved span  "+value(c,"observed_span_seconds","unknown")+" s\n"+fields(counts),0));
                for(int k=0;k<aps.length();k++){JSONObject a=aps.getJSONObject(k);
                    String advertised=value(a.optJSONObject("advertised"),"ssid","");
                    m.rows.add(new Row(advertised.isEmpty()?value(a,"bssid","Address unavailable"):advertised,advertised.isEmpty()?UNKNOWN:PARTIAL,
                        value(a,"frequency_mhz","?")+" MHz · "+value(a,"frames","?")+" frames · "+value(a,"rssi_avg_dbm","?")+" dBm BSSID-group mean",
                        "BSSID  "+value(a,"bssid","unknown")+"\nAll sampled transmitters on this BSSID · RSSI min / mean / max  "+value(a,"rssi_min","?")+" / "+value(a,"rssi_avg_dbm","?")+" / "+value(a,"rssi_max","?")+" dBm\n"+
                        "Reported mean noise  "+value(a,"reported_noise_avg_dbm","?")+" dBm\nRetry flags on captured data  "+value(a,"observed_data_retry_pct","?")+"%\n"+(a.has("advertisement")?WifiRoles.beaconDetails(a)+"\n":"")+fields(a),a.optLong("frames",0)).transmitter(a.optString("bssid"),a.optInt("frequency_mhz"),false));}
                JSONArray bins=array(c,"ten_second_bins");
                for(int b=0;b<bins.length();b++){JSONObject bin=bins.getJSONObject(b);
                    m.rows.add(new Row("10-second activity",RECORD,value(bin,"frames","?")+" frames", "UTC start  "+java.time.Instant.ofEpochSecond(bin.optLong("start_epoch")),bin.optLong("frames")));}
            }
        }else if(schema.equals(HEALTH)){
            m.note="Recorded recovery · "+human(j.getString("outcome"))+"\nMode "+value(j,"driver_mode","unknown")+" · interface "+value(j,"interface_type","unknown")+" · TX "+power(j);
            if(j.has("recovery_target"))m.note+="\nStarting Wi-Fi state · "+human(j.optString("recovery_target"));
            String[][] stages={{"Driver restoration","driver"},{"Android Wi-Fi","android_wifi"},{"Association","association"},{"Global IP","global_ip"},{"Internet reachability","internet"}};
            for(String[] stage:stages){String v=value(j,stage[1],"unknown");m.rows.add(new Row(stage[0],v.equals("verified")?RECORD:LIMIT,human(v),
                "Recorded "+value(j,"ended_utc","unknown")+"\nAndroid enable request  "+value(j,"enable_request","unknown")+"\nElapsed  "+value(j,"elapsed_s","?")+" s",0));}
        }else if(schema.equals(SESSION)){
            JSONArray passes=j.getJSONArray("passes");
            m.note=value(j,"site","")+" · "+human(j.getString("status"))+"\n"+passes.length()+"/"+j.getInt("rounds")+" passes started · "+value(j,"window_min","?")+" minute window";
            for(int i=0;i<passes.length();i++){JSONObject p=passes.getJSONObject(i);
                m.rows.add(new Row("Pass "+p.getInt("pass"),p.optBoolean("recovery_verified")?RECORD:LIMIT,value(p,"role","")+" · recovery "+(p.optBoolean("recovery_verified")?"verified":"unconfirmed"),
                    "Survey ID  "+value(p,"survey_id","no confirmed import")+"\nStarted  "+value(p,"started_utc","unknown")+"\nEnded  "+value(p,"ended_utc","unknown"),0));}
        }else if(schema.equals(SITE)){
            m.note=value(j,"site","")+" · "+human(j.getString("status"))+"\nFrozen references  "+j.getJSONArray("references").join(", ").replace("\"",""); if(j.getJSONArray("references").length()==0)m.note+="none";
            if(j.optJSONObject("comparison")!=null)m.comparison(j.getJSONObject("comparison"));
            JSONArray a=j.getJSONArray("history");
            for(int i=0;i<a.length();i++){JSONObject r=a.getJSONObject(i);m.rows.add(new Row("Survey "+r.getInt("id"),RECORD,
                r.getInt("beacons")+" beacons · "+r.getInt("verified")+"/"+r.getInt("frequencies")+" frequencies",
                "Captured  "+value(r,"captured","unknown")+" local\nOnly verified frequencies support comparison.",r.getInt("beacons")));}
        }else m.comparison(j);
        return m;
    }
    private void comparison(JSONObject j)throws JSONException{
        note+="\n"+value(j,"name","Reference")+" · "+human(j.getString("status"))+" · comparison survey "+j.getInt("survey_id")+
            "\nTraining IDs  "+j.getJSONArray("reference_ids")+" · Comparable MHz  "+j.getJSONArray("comparable_mhz");
        JSONObject groups=j.getJSONObject("groups");
        String[][] definitions={{"New for review","new_for_review",CHANGE},{"Signal changes","signal_changes",CHANGE},
            {"Labeled missing","labeled_missing",CHANGE},{"Coverage gaps","coverage_gaps",LIMIT},{"Limited observations","limited_new",LIMIT}};
        for(String[] g:definitions){
            JSONObject group=groups.optJSONObject(g[1]);if(group==null)continue;
            JSONArray first=group.getJSONArray("first");StringBuilder details=new StringBuilder();
            for(int i=0;i<first.length();i++)details.append(DashboardActivity.safe(first.optString(i))).append('\n');
            int count=group.getInt("count");
            if(count>first.length())details.append(first.length()).append(" of ").append(count).append(" details in this report.");
            rows.add(new Row(g[0],g[2],count+" recorded",details.length()==0?"No entries in this group.":details.toString().trim(),count));
        }
    }
}
