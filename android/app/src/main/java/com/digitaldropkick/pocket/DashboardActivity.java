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
    private static final int PICK = 20, GRANT = 21, MAX_REPORT_BYTES = 1024 * 1024;
    private LinearLayout content;
    private TextView status, report, backendStatus;
    private boolean backendMatches;
    private int reportRequest;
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

    private int dp(int v) { return (int)(v * getResources().getDisplayMetrics().density); }
    TextView label(String s, int size) {
        TextView t=new TextView(this); t.setText(s); t.setTextSize(size);
        t.setTextColor(Color.rgb(218,231,242)); t.setPadding(0,dp(5),0,dp(5));
        content.addView(t); return t;
    }
    void button(String name, Runnable action) {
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
        label("DD Pocket " + BuildConfig.VERSION_NAME + " | Local diagnostics", 14);
        status=label("No live result loaded. Tools require the installed Termux backend.", 14);
        backendStatus = label(getString(R.string.backend_unverified), 14);
        button("Check Termux backend", this::checkBackend);
        field=new FieldDashboard(this);
        field.mount();
        label("BLUETOOTH",18);
        button("Open BLE collector",() -> startActivity(new Intent(this,MainActivity.class)));
        button("Saved BLE surveys / import",() -> startActivity(new Intent(this,BleArchiveActivity.class)));
        label("Other Termux tools",18);
        tool(Tool.OBSERVE_24);
        tool(Tool.OBSERVE_5);
        tool(Tool.HOME_SURVEY);
        tool(Tool.REGENERATE);
        tool(Tool.PCAP);
        label("BASELINES",18);
        tool(Tool.HISTORY);
        tool(Tool.BASELINE);
        label("RECOVERY",18);
        tool(Tool.RECOVER);
        button("Open Termux",this::openTermux);
        label("LOCAL REPORT VIEWER",18);
        button("Open saved JSON report",this::pickReport);
        report=label("Select a local DD Pocket JSON report. No file is uploaded.",14);
        report.setTextIsSelectable(true);
        button("Clear displayed report",() -> { reportRequest++; report.setText("No report loaded."); });
        label("Direct command dispatch is optional. Copy and open Termux is the default. No background scanning, automatic trust or external data transfer.",12);
    }

    private void checkBackend() {
        // Rechecking revokes the prior match, including when the dialog is canceled.
        backendMatches = false;
        backendStatus.setText(R.string.backend_unverified);
        EditText input = new EditText(this);
        input.setSingleLine();
        input.setHint("Paste the status line from Termux");
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(160)});
        new AlertDialog.Builder(this).setTitle("Check installed Termux utilities")
            .setMessage("Run dd-pocket-backend status in local Termux. Paste its single status line here. This check reads only the installed DD Pocket utility files.")
            .setView(input)
            .setNeutralButton("Copy status command", (d,w) -> copyAndOpen("dd-pocket-backend status"))
            .setPositiveButton("Check status", (d,w) -> {
                backendMatches = matchesBackend(input.getText().toString());
                backendStatus.setText(backendMatches
                    ? "Installed utility fingerprints match this dashboard. Termux rechecks them before direct execution."
                    : "Missing or different backend. Review commands manually in Termux. Saved reports are available.");
            })
            .setNegativeButton("Cancel", null).show();
    }

    private void choose(Tool t) {
        String message = t.command + "\n\n" + t.note;
        if (t == Tool.OBSERVE_24 || t == Tool.OBSERVE_5 || t == Tool.HOME_SURVEY)
            message += "\n\nUse local Termux at an authorized site. Stop with Ctrl+C and verify Wi-Fi recovery.";
        if (!backendMatches) message += "\n\nUse Check Termux backend before direct execution.";
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle(t.title).setMessage(message)
            .setPositiveButton("Copy & open Termux", (d,w) -> copyAndOpen(t.command))
            .setNegativeButton("Cancel", null);
        if (backendMatches) dialog.setNeutralButton("Direct run (optional)", (d,w) -> confirmDirect(t));
        dialog.show();
    }
    void chooseField(String[] args) {
        String[] invocation=new String[args.length+2];
        invocation[0]="field"; invocation[1]=BuildConfig.BACKEND_ID;
        System.arraycopy(args,0,invocation,2,args.length);
        String command="dd-pocket-backend "+String.join(" ",invocation);
        String note=args[0].equals("series")?"Confirm each pass at the handset. Wi-Fi disconnects briefly. Stop with Ctrl+C. Only recovered, completed passes are imported.":
            args[0].equals("reference")?"Local Termux shows the exact coverage and requires YES to freeze this reference.":
            "Reads this site's saved inventory and refreshes the local site review.";
        AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle("Review field action")
            .setMessage(note+"\n\n"+command).setPositiveButton("Copy & open Termux",(d,w)->copyAndOpen(command))
            .setNegativeButton("Cancel",null);
        if(backendMatches)dialog.setNeutralButton("Run in Termux",(d,w)->new AlertDialog.Builder(this)
            .setTitle("Confirm Termux execution").setMessage("Termux command permission grants broad access. Run the reviewed command in a visible Termux session?")
            .setPositiveButton("Run",(a,b)->dispatchArgs(invocation,args[0])).setNegativeButton("Cancel",null).show());
        dialog.show();
    }
    @Override protected void onResume(){super.onResume();if(field!=null)field.refresh();}
    private void copyAndOpen(String command) {
        ClipboardManager clipboard=getSystemService(ClipboardManager.class);
        if (clipboard == null) { status.setText(R.string.clipboard_unavailable); return; }
        try {
            clipboard.setPrimaryClip(ClipData.newPlainText("DD Pocket command",command));
        } catch (SecurityException e) {
            status.setText(R.string.clipboard_unavailable);
            return;
        }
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
            .setMessage("Termux command permission and allow-external-apps must be enabled. This grants the app broad Termux execution capability, not an OS-enforced command allowlist; Termux may have root access. Only enable for a trusted, reviewed build. The dashboard sends fixed commands after confirmation.\n\n"+t.command)
            .setPositiveButton("Confirm direct run",(d,w)->dispatch(t))
            .setNegativeButton("Cancel",null).show();
    }
    private void dispatch(Tool t) {
        dispatchArgs(new String[]{"run",BuildConfig.BACKEND_ID,t.command},t.command);
    }
    private void dispatchArgs(String[] args,String label) {
        if (!backendMatches) { backendStatus.setText(R.string.backend_check_first); return; }
        if(checkSelfPermission(PERMISSION)!=PackageManager.PERMISSION_GRANTED) {
            status.setText("Direct integration not authorized. Grant only if you accept the risk; then retry. Copy mode still works.");
            requestPermissions(new String[]{PERMISSION},GRANT);
            return;
        }
        try {
            Intent i=new Intent("com.termux.RUN_COMMAND");
            i.setClassName("com.termux","com.termux.app.RunCommandService");
            i.putExtra("com.termux.RUN_COMMAND_PATH",PREFIX+"dd-pocket-backend");
            i.putExtra("com.termux.RUN_COMMAND_ARGUMENTS", args);
            i.putExtra("com.termux.RUN_COMMAND_WORKDIR",HOME);
            i.putExtra("com.termux.RUN_COMMAND_BACKGROUND",false);
            i.putExtra("com.termux.RUN_COMMAND_SESSION_ACTION","0");
            if(startService(i)==null) throw new IllegalStateException("Service not available");
            status.setText("Requested: "+label+". Check Termux or its notification for actual execution and recovery status.");
        } catch(RuntimeException ex) {
            status.setText("Direct request failed. Use Copy & open Termux; no completion was verified.");
        }
    }
    private void pickReport() {
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.putExtra(Intent.EXTRA_LOCAL_ONLY,true);
        i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("application/json");
        try { startActivityForResult(i,PICK); }
        catch(RuntimeException e) { report.setText("Document picker unavailable."); }
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (request==FieldDashboard.PICK_FOLDER) {
            if(result==RESULT_OK&&data!=null&&data.getData()!=null)field.selected(data.getData());
            return;
        }
        if (request != PICK) return;
        if (result != RESULT_OK || data == null || data.getData() == null) {
            status.setText(R.string.report_selection_canceled);
            return;
        }
        final int selected = ++reportRequest;
        android.net.Uri uri=data.getData();
        report.setText("Reading selected report...");
        new Thread(()->{
            String summary;
            try(InputStream in=getContentResolver().openInputStream(uri)) {
                if(in==null) throw new IllegalArgumentException("No input stream");
                summary = readReport(in);
            } catch (ReportTooLarge e) { summary = "Report exceeds the 1 MiB preview limit."; }
            catch (SecurityException e) { summary = "The selected provider denied access to this report."; }
            catch (Exception e) { summary = "Unable to read a supported DD Pocket JSON report."; }
            final String text=summary;
            runOnUiThread(()->{ if(selected == reportRequest && !isDestroyed() && !isFinishing()) report.setText(text); });
        }).start();
    }
    static final class ReportTooLarge extends java.io.IOException {}
    static String readReport(InputStream input) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int n;
        while ((n = input.read(chunk)) != -1) {
            if (n > MAX_REPORT_BYTES - bytes.size()) throw new ReportTooLarge();
            bytes.write(chunk, 0, n);
        }
        return summarize(new JSONObject(bytes.toString(StandardCharsets.UTF_8.name())));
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
