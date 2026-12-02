package com.digitaldropkick.pocket;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Bundle;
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
    private static final int PICK = 20, GRANT = 21, MAX_REPORT_BYTES = 1024 * 1024;
    private LinearLayout content;
    private TextView status, report;

    private static final class Tool {
        final String title, executable, note;
        final boolean disruptive;
        final String[] args;
        Tool(String title, String executable, String note, boolean disruptive, String... args) {
            this.title=title; this.executable=executable; this.note=note;
            this.disruptive=disruptive; this.args=args;
        }
        String command() {
            return executable + (args.length == 0 ? "" : " " + String.join(" ", args));
        }
    }

    private int dp(int v) { return (int)(v * getResources().getDisplayMetrics().density); }
    private TextView label(String s, int size) {
        TextView t=new TextView(this); t.setText(s); t.setTextSize(size);
        t.setTextColor(Color.rgb(218,231,242)); t.setPadding(0,dp(5),0,dp(5));
        content.addView(t); return t;
    }
    private void button(String name, Runnable action) {
        Button b=new Button(this); b.setText(name); b.setAllCaps(false);
        b.setOnClickListener(v -> action.run()); content.addView(b);
    }
    private void tool(Tool t) {
        button(t.title, () -> choose(t));
        label(t.note, 12);
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll=new ScrollView(this);
        content=new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16),dp(16),dp(16),dp(24));
        content.setBackgroundColor(Color.rgb(15,24,34));
        scroll.addView(content); setContentView(scroll);
        label("DD POCKET / INTERNAL SECURITY", 23);
        label("Dashboard 0.5.0 preview | Local diagnostics", 14);
        status=label("No live result loaded. Tools require the installed Termux backend.", 14);
        label("WIRELESS", 18);
        tool(new Tool("Observe 2.4 GHz / 60 seconds","monobserve","Configured lab AP only. Temporary Wi-Fi interruption.",true,"--authorized","2412","60"));
        tool(new Tool("Observe 5 GHz / 60 seconds","monobserve","Configured lab AP only. Temporary Wi-Fi interruption.",true,"--authorized","5200","60"));
        tool(new Tool("Survey home / save inventory","monscan","Authorized home site only. Temporary Wi-Fi interruption.",true,"--authorized","--site","home"));
        tool(new Tool("Review latest survey","monreport","Offline report from the existing Termux inventory.",false));
        tool(new Tool("Open PCAP analysis / FieldKit","fieldkit","Use option 13 to select a saved capture.",false));
        label("BASELINES",18);
        tool(new Tool("Home survey history","moninventory","Offline database query.",false,"history","home"));
        tool(new Tool("Check home / normal baseline","monbaseline","Requires a previously approved reference; does not establish safety.",false,"check","home","normal"));
        label("BLUETOOTH",18);
        button("Open BLE collector",() -> startActivity(new Intent(this,MainActivity.class)));
        label("RECOVERY",18);
        tool(new Tool("Restore normal Wi-Fi","wifiup","Stop any active radio session first. Reboot normally if recovery fails.",false));
        button("Open Termux",this::openTermux);
        label("LOCAL REPORT VIEWER",18);
        button("Open saved JSON report",this::pickReport);
        report=label("Select a local DD Pocket JSON report. No file is uploaded.",14);
        report.setTextIsSelectable(true);
        button("Clear displayed report",() -> report.setText("No report loaded."));
        label("Direct command dispatch is optional. Copy and open Termux is the default. No background scanning, automatic trust or external data transfer.",12);
    }

    private void choose(Tool t) {
        String message=t.command()+"\n\n"+t.note;
        if(t.disruptive) message+="\n\nRun only in your authorized environment. Stop with Ctrl+C in Termux, then use wifiup if needed.";
        new AlertDialog.Builder(this).setTitle(t.title).setMessage(message)
            .setPositiveButton("Copy & open Termux",(d,w)->copyAndOpen(t.command()))
            .setNeutralButton("Direct run (optional)",(d,w)->confirmDirect(t))
            .setNegativeButton("Cancel",null).show();
    }
    private void copyAndOpen(String command) {
        ClipboardManager clipboard=getSystemService(ClipboardManager.class);
        if(clipboard!=null) clipboard.setPrimaryClip(ClipData.newPlainText("DD Pocket command",command));
        status.setText("Command copied. Paste and execute in Termux when ready.");
        openTermux();
    }
    private void openTermux() {
        try {
            Intent i=getPackageManager().getLaunchIntentForPackage("com.termux");
            if(i==null) { status.setText("Termux launch activity not found. Open Termux manually."); return; }
            startActivity(i);
        } catch(RuntimeException ex) { status.setText("Open Termux manually."); }
    }
    private void confirmDirect(Tool t) {
        new AlertDialog.Builder(this).setTitle("Optional privileged integration")
            .setMessage("Termux command permission and allow-external-apps must be enabled. This grants the app broad Termux execution capability, not an OS-enforced command allowlist; Termux may have root access. Only enable for a trusted, reviewed build. The dashboard sends fixed commands after confirmation.\n\n"+t.command())
            .setPositiveButton("Confirm direct run",(d,w)->dispatch(t))
            .setNegativeButton("Cancel",null).show();
    }
    private void dispatch(Tool t) {
        if(checkSelfPermission(PERMISSION)!=PackageManager.PERMISSION_GRANTED) {
            status.setText("Direct integration not authorized. Grant only if you accept the risk; then retry. Copy mode still works.");
            requestPermissions(new String[]{PERMISSION},GRANT);
            return;
        }
        try {
            Intent i=new Intent("com.termux.RUN_COMMAND");
            i.setClassName("com.termux","com.termux.app.RunCommandService");
            i.putExtra("com.termux.RUN_COMMAND_PATH",PREFIX+t.executable);
            i.putExtra("com.termux.RUN_COMMAND_ARGUMENTS",t.args);
            i.putExtra("com.termux.RUN_COMMAND_WORKDIR",HOME);
            i.putExtra("com.termux.RUN_COMMAND_BACKGROUND",false);
            i.putExtra("com.termux.RUN_COMMAND_SESSION_ACTION","0");
            if(startService(i)==null) throw new IllegalStateException("Service not available");
            status.setText("Requested: "+t.command()+". Check Termux or its notification for actual execution and recovery status.");
        } catch(RuntimeException ex) {
            status.setText("Direct request failed. Use Copy & open Termux; no completion was verified.");
        }
    }
    private void pickReport() {
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("application/json");
        try { startActivityForResult(i,PICK); }
        catch(RuntimeException e) { report.setText("Document picker unavailable."); }
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(request!=PICK || result!=RESULT_OK || data==null || data.getData()==null) return;
        android.net.Uri uri=data.getData();
        report.setText("Reading selected report...");
        new Thread(()->{
            String summary;
            try(InputStream in=getContentResolver().openInputStream(uri)) {
                if(in==null) throw new IllegalArgumentException("No input stream");
                ByteArrayOutputStream out=new ByteArrayOutputStream();
                byte[] buf=new byte[8192]; int n;
                while((n=in.read(buf))!=-1) {
                    if(out.size()+n>MAX_REPORT_BYTES) throw new IllegalArgumentException("Report exceeds 1 MiB preview limit");
                    out.write(buf,0,n);
                }
                summary=summarize(new JSONObject(out.toString(StandardCharsets.UTF_8.name())));
            } catch(Exception ex) { summary="Unable to read supported report: "+ex.getClass().getSimpleName(); }
            final String text=summary;
            runOnUiThread(()->{ if(!isDestroyed() && !isFinishing()) report.setText(text); });
        }).start();
    }
    private static String safe(String s) {
        String clean=s.replaceAll("[\\p{Cc}\\p{Cf}]","?");
        return clean.length()>120 ? clean.substring(0,120)+"..." : clean;
    }
    static String summarize(JSONObject j) throws Exception {
        String schema=j.optString("schema");
        StringBuilder s=new StringBuilder("Saved report (not live)\n");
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
        } else if(schema.startsWith("dd-pocket-ble-v") || (j.has("observations") && j.has("coverage"))) {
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
