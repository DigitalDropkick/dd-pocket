package com.digitaldropkick.pocket;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.widget.*;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.*;
import java.util.ArrayList;
import java.util.UUID;

/** Operator-present, single bounded beacon survey. The backend owns radio safety and recovery. */
public final class AdvancedWifiActivity extends Activity {
    private static final int[] HOLD_SECONDS = {15, 30, 60, 120, 180, 240};
    private static final int SAVE = 48, PERM = 49;
    private PocketUi ui;
    private TextView bridgeStatus, checks, peerStatus, progress, outcome;
    private Button check, peer, tetherSettings, start, stop, restore, export, requestPan, releasePan;
    private TextView panStatus;
    private boolean panHadIpv4;
    private boolean openAfterRecovery;
    private Spinner profile, holdDuration, holdWidth;
    private int holdFrequency, holdCenter;
    private int supportedCenter(){
        if(holdFrequency>=5180 && holdFrequency<=5240)return 5210;
        return holdFrequency>=5745 && holdFrequency<=5805 ? 5775 : 0;
    }
    private String holdBssid;
    private boolean holdRequested;
    private EditText siteLabel;
    private SurveyLocation collectionLocation;
    private Button reviewRun;
    private SharedPreferences prefs;
    private JSONObject ready = new JSONObject(), session = new JSONObject();
    private String message = "", id = "", exportName = "", restoration = "";
    private boolean visible, matched;
    private long nextPoll, readyAt;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final String[] actions = {
        "bridge",
        "inspect",
        "configure",
        "verify-link",
        "start",
        "session",
        "stop",
        "restore",
        "export"
    };
    private final long[] handled = new long[actions.length];
    private final Runnable tick =
            new Runnable() {
                public void run() {
                    if (!visible) return;
                    update();
                    handler.postDelayed(this, 700);
                }
            };

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = MonitorBridge.prefs(this);
        id = prefs.getString("selected", "");
        if (state != null) {
            exportName = state.getString("export", "");
            openAfterRecovery = state.getBoolean("openAfterRecovery");
        }
        ui = new PocketUi(this, "Advanced Wi-Fi", this::finish);
        ui.info(
                ui.body,
                "DD Pocket Internal "
                        + BuildConfig.VERSION_NAME
                        + " · code "
                        + BuildConfig.VERSION_CODE);
        ui.info(
                ui.body,
                "Use Home → Start Root Wi-Fi survey for phone-only beacon collection. This workspace"
                        + " restores managed Wi-Fi locally after each bounded survey or channel hold.");
        String recoveryReview = getIntent().getBooleanExtra("review_recovery", false)
                ? new RoundNative(this).recoveryReview() : "";
        if (!recoveryReview.isEmpty()) {
            ui.section(ui.body, "Last Sweep recovery");
            ui.info(ui.body, recoveryReview + "\nWhen the survey has stopped, use Emergency Wi-Fi"
                    + " restoration to check the managed connection. This can interrupt Wi-Fi."
                    + " A separate confirmation is required.");
        }
        holdBssid = getIntent().getStringExtra("hold_bssid");
        holdFrequency = getIntent().getIntExtra("hold_mhz", 0);
        holdCenter = getIntent().getIntExtra("center_mhz",0);
        if((holdCenter!=5210 && holdCenter!=5775) || (Math.abs(holdFrequency-holdCenter)!=10 && Math.abs(holdFrequency-holdCenter)!=30)) holdCenter=0;
        holdRequested = holdBssid != null && WifiRoles.supported(holdBssid, holdFrequency);
        ui.section(ui.body, holdRequested ? "Listen on this channel" : "Authorized beacon survey");
        if (holdRequested) {
            ui.info(ui.body, holdBssid+" · "+WifiRoles.channel(holdFrequency)
                    +(holdCenter==0?" · primary channel":" · 80 MHz reported by Android")
                    +"\nAdvertising APs and search frames on this channel; uplink and association requests scoped to the selected BSSID.");
            if(supportedCenter()!=0) holdWidth=ui.options(ui.body,"Channel width",
                new String[]{"Primary channel only","80 MHz · bonded channel"},holdCenter==0?0:1);
            String[] durations = new String[HOLD_SECONDS.length];
            for (int i = 0; i < durations.length; i++) {
                int seconds = HOLD_SECONDS[i];
                durations[i] = seconds > 60 ? seconds / 60 + " minutes" : seconds + " seconds";
            }
            holdDuration = ui.options(ui.body, "Listening time", durations, 1);
        }
        if (!holdRequested) profile =
                ui.options(
                        ui.body,
                        "Beacon survey profile",
                        BeaconPlan.labels(),
                        0);
        siteLabel=new EditText(this);
        siteLabel.setSingleLine();
        siteLabel.setHint("Site label (optional)");
        siteLabel.setContentDescription("Site label for verified survey import");
        siteLabel.setText(prefs.getString("last_site",""));
        siteLabel.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(64)});
        if (!holdRequested) ui.body.addView(siteLabel);
        collectionLocation=new SurveyLocation(this,ui.body);
        start = ui.button(ui.body, holdRequested ? "Start channel hold" : "Start beacon survey", true, this::confirmStart);
        bridgeStatus = ui.info(ui.body, "");
        check = ui.button(ui.body, "Check backend and root", false, this::checkBridge);
        peer = ui.button(ui.body, "Choose and verify owned peer", false, this::choosePeer);

        tetherSettings = ui.button(ui.body, "Open USB tethering settings", false, () -> {
            try {
                startActivity(new Intent("android.settings.TETHER_SETTINGS"));
            } catch (android.content.ActivityNotFoundException unavailable) {
                notice("Open Android Settings and search for USB tethering. Return here and tap Check backend and root.");
            }
        });
        ui.body.removeView(peer);ui.body.removeView(tetherSettings);
        progress = ui.info(ui.body, "");
        stop =
                ui.button(
                        ui.body,
                        "Stop and restore",
                        false,
                        () ->
                                confirm(
                                        "Stop this survey?",
                                        "The backend keeps partial observations and verifies"
                                                + " managed Wi-Fi recovery.",
                                        "Stop and restore",
                                        () -> send("stop", id)));
        restore =
                ui.button(
                        ui.body,
                        "Emergency Wi-Fi restoration",
                        false,
                        () ->
                                confirm(
                                        "Restore managed Wi-Fi?",
                                        "An active survey must stop first. The independent Termux"
                                                + " wifiup tool uses the shared lock and verifies"
                                                + " association and IP.",
                                        "Restore Wi-Fi",
                                        () -> emergency()));
        outcome = ui.info(ui.body, "");
        ui.button(
                ui.body,
                "Refresh session",
                false,
                () -> {
                    if (matched) send("session", id.isEmpty() ? "latest" : id);
                    else checkBridge();
                });
        reviewRun =
                ui.button(
                        ui.body,
                        "Open this survey’s measurements",
                        true,
                        () ->
                                SavedResultsActivity.open(
                                        this, "beacons", session.optString("survey")));
        ui.button(
                ui.body,
                "Browse saved root Wi-Fi results",
                false,
                () -> SavedResultsActivity.open(this, "beacons"));
        export = ui.button(ui.body, "Export summary JSON", false, () -> send("export", id));
        ui.section(ui.body, "Backend and recovery path");
        checks = ui.info(ui.body, "");
        peerStatus = ui.info(ui.body, "");
        peerStatus.setVisibility(android.view.View.GONE);
        LinearLayout connectionTools=ui.column();
        Button setup=ui.button(ui.body,"Show connection and recovery setup",false,()->{});
        ui.body.addView(connectionTools);
        connectionTools.addView(peer);connectionTools.addView(tetherSettings);
        connectionTools.setVisibility(android.view.View.GONE);
        setup.setOnClickListener(
                v -> {
                    boolean open = connectionTools.getVisibility() != android.view.View.VISIBLE;
                    connectionTools.setVisibility(
                            open ? android.view.View.VISIBLE : android.view.View.GONE);
                    setup.setText(
                            open
                                    ? "Hide connection and recovery setup"
                                    : "Show connection and recovery setup");
                });
        ui.button(
                connectionTools,
                "Bridge setup and report folder",
                false,
                () -> {
                    startActivity(
                            new Intent(this, DashboardActivity.class)
                                    .putExtra("page", "Integration"));
                });
        ui.button(
                connectionTools, "Verify restored Wi-Fi connection", false, this::chooseValidation);
        ui.button(connectionTools, "Bluetooth PAN setup", false, this::panHelp);
        panStatus = ui.info(connectionTools, "");
        requestPan =
                ui.button(
                        connectionTools, "Request paired iPhone network", false, this::requestPan);
        releasePan =
                ui.button(
                        connectionTools,
                        "Release Bluetooth recovery link",
                        false,
                        () ->
                                PanRecoveryService.release(
                                        "Bluetooth recovery request released by operator."));
        ui.button(
                connectionTools,
                "Open local Termux",
                false,
                () -> {
                    Intent i = getPackageManager().getLaunchIntentForPackage("com.termux");
                    if (i != null) startActivity(i);
                    else notice("Termux is unavailable.");
                });
        ui.info(
                ui.body,
                "If DD Pocket closes, the bounded collector and its recovery guard run in Termux."
                        + " At the handset, wifiup is the independent restoration command.");
        // Consume only replies delivered after this instance opens. Previously stored output cannot
        // grant readiness.
        for (int i = 0; i < actions.length; i++)
            handled[i] = prefs.getLong("done." + actions[i], 0);
        render();
        if (getIntent().getBooleanExtra("check_readiness", false)
                && checkSelfPermission(MonitorBridge.PERMISSION)
                        == PackageManager.PERMISSION_GRANTED
                && !MonitorBridge.pending(prefs, "bridge")
                && !MonitorBridge.pending(prefs, "inspect")) checkBridge();
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        visible = false;
        handler.removeCallbacks(tick);
        super.onPause();
    }

    @Override
    protected void onSaveInstanceState(Bundle s) {
        super.onSaveInstanceState(s);
        s.putString("export", exportName);
        s.putBoolean("openAfterRecovery",openAfterRecovery);
    }

    private void notice(String note) {
        message = note;
        render();
    }

    private void confirm(String title, String text, String button, Runnable run) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(text)
                .setNegativeButton("Cancel", null)
                .setPositiveButton(button, (dialog, which) -> run.run())
                .show();
    }

    private void send(String action, String... args) {
        if (!action.equals("bridge") && !matched) {
            notice("Run Check backend and root first.");
            return;
        }
        try {
            MonitorBridge.send(this, action, args);
            if (!action.equals("session")) message = "Waiting for Termux · " + action;
        } catch (RuntimeException ex) {
            message = ex.getMessage();
        }
        render();
    }

    private void checkBridge() {
        if (checkSelfPermission(MonitorBridge.PERMISSION) != PackageManager.PERMISSION_GRANTED) {
            confirm(
                    "Allow Termux commands?",
                    "This Android permission can execute broad Termux commands. DD Pocket uses a"
                        + " fixed, version-checked helper. Grant only if you approve the optional"
                        + " bridge.",
                    "Request permission",
                    () -> requestPermissions(new String[] {MonitorBridge.PERMISSION}, PERM));
            return;
        }
        matched = false;
        ready = new JSONObject();
        readyAt = 0;
        send("bridge");
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(code, perms, grants);
        if (code == PERM && grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED)
            checkBridge();
        else
            notice(
                    "Android Settings → Apps → DD Pocket Internal → Permissions → Additional"
                            + " permissions → Run commands in Termux.");
    }

    private void panHelp() {
        new AlertDialog.Builder(this)
                .setTitle("Use your iPhone as a recovery peer")
                .setMessage(
                        "On your iPhone, enable Personal Hotspot → Allow Others to Join. Keep its"
                            + " Bluetooth settings open while connecting.\n\n"
                            + "On the OnePlus, open the paired iPhone’s Bluetooth settings and"
                            + " enable Internet access if offered. Keep managed Wi-Fi on for"
                            + " verification. Choose Request paired iPhone network, then Check"
                            + " backend and root. Select the PAN interface and confirm the gateway"
                            + " belongs to your iPhone, or enter another owned peer reachable on"
                            + " that link.\n\n"
                            + "A route and a reply bound to the alternate interface are required. A"
                            + " Bluetooth pairing by itself is insufficient.")
                .setPositiveButton(
                        "Open Bluetooth settings",
                        (x, y) ->
                                startActivity(
                                        new Intent(
                                                android.provider.Settings
                                                        .ACTION_BLUETOOTH_SETTINGS)))
                .setNegativeButton("Back", null)
                .show();
    }

    private void requestPan() {
        confirm(
                "Request the paired Bluetooth network?",
                "Android will keep the already-paired hotspot available alongside Wi-Fi for up to"
                    + " 16 minutes. A notification shows the request. Verify the owned peer before"
                    + " any survey.",
                "Request network",
                () -> {
                    try {
                        PanRecoveryService.request(this);
                    } catch (RuntimeException unavailable) {
                        notice(
                                "Android could not start the recovery-link service. Reopen this"
                                    + " screen and retry.");
                    }
                });
    }

    private void choosePeer() {
        JSONArray choices = ready.optJSONArray("interfaces");
        if (choices == null || choices.length() == 0) {
            notice(
                    "Enable USB tethering to your computer, connect USB Ethernet, or connect a Bluetooth tether. Then check backend and root again.");
            return;
        }
        ArrayList<JSONObject> interfaces = new ArrayList<>();
        ArrayList<String> labels = new ArrayList<>();
        for (int i = 0; i < choices.length(); i++) {
            JSONObject row = choices.optJSONObject(i);
            if (row != null) {
                interfaces.add(row);
                String name = row.optString("interface");
                String kind = name.matches("bt-pan|bnep[0-9]+") ? "Bluetooth tether" :
                        name.startsWith("eth") ? "Wired Ethernet" : "USB tether";
                labels.add(
                        kind + " · " + name
                                + " · "
                                + (row.optBoolean("ipv4") ? "IPv4 available" : "awaiting IPv4"));
            }
        }
        if (interfaces.size() == 1) {
            peerForm(interfaces.get(0));
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Select alternate interface")
                .setItems(labels.toArray(new String[0]), (dlg, i) -> peerForm(interfaces.get(i)))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void peerForm(JSONObject row) {
        LinearLayout body = ui.column();
        ui.pad(body, 20, 8, 20, 4);
        String iface = row.optString("interface");
        JSONArray previous = ready.optJSONArray("configured");
        String gateway = row.optString("gateway");
        JSONArray neighbors = row.optJSONArray("local_peers");
        ui.info(
                body,
                iface
                        + (gateway.isEmpty()
                                ? " · no IPv4 gateway reported"
                                : " · reported gateway " + gateway));
        EditText entry = new EditText(this);
        entry.setSingleLine();
        entry.setHint("Owned peer IPv4");
        entry.setContentDescription("Owned peer IPv4");
        entry.setText(
                previous != null && iface.equals(previous.optString(0))
                        ? previous.optString(1)
                        : neighbors != null && neighbors.length() == 1 ? neighbors.optString(0) : gateway);
        body.addView(entry);
        if (neighbors != null && neighbors.length() > 0) {
            ui.info(body, "Seen on this wired link. Select only a computer you own.");
            for (int n = 0; n < neighbors.length(); n++) {
                String address = neighbors.optString(n);
                ui.button(body, address, false, () -> entry.setText(address));
            }
        }
        ui.info(
                body,
                "Use your computer’s address on this cable or your phone’s Bluetooth tether address. "
                        + "Pocket saves the peer after it answers through this interface.");
        new AlertDialog.Builder(this)
                .setTitle("Confirm an owned recovery peer")
                .setView(RegistryForms.scroll(this, body))
                .setNegativeButton("Cancel", null)
                .setPositiveButton(
                        "Verify and save",
                        (dlg, i) -> {
                            readyAt = 0;
                            send("configure", iface, entry.getText().toString().trim());
                        })
                .show();
    }

    private boolean usingRequestedPan() {
        JSONArray pair = ready.optJSONArray("configured");
        return PanRecoveryService.held() && pair != null
                && pair.optString(0).matches("bt-pan|bnep[0-9]+");
    }

    private void inspectRecovery() { send("inspect", "handset"); }

    private boolean freshReady() {
        return HomeRootSurvey.handsetProblem(ready).isEmpty() && readyAt > 0
                && SystemClock.elapsedRealtime() - readyAt < 120000;
    }

    private void confirmStart() {
        if (!freshReady()) {
            notice("Check backend and root again to refresh the preflight.");
            return;
        }
        int duration = holdRequested ? HOLD_SECONDS[holdDuration.getSelectedItemPosition()] : 0;
        BeaconPlan plan = holdRequested ? null : BeaconPlan.values()[profile.getSelectedItemPosition()];
        if (holdWidth!=null) holdCenter=holdWidth.getSelectedItemPosition()==1?supportedCenter():0;
        String selected = holdRequested ? "listen@hold@"+holdFrequency+"@"+duration+"@"+holdBssid+(holdCenter>0?"@"+holdCenter:"") : "handset@"+plan.id;
        String site = holdRequested ? "" : siteLabel.getText().toString().trim();
        if(!site.isEmpty()&&!site.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,63}")){
            siteLabel.setError("Use letters, numbers, underscores or dashes.");return;
        }
        confirm(
                "Authorize monitor mode?",
                "Use only at a site you have permission to survey. Managed Wi-Fi will disconnect."
                    + (holdRequested ? " Listen on "+WifiRoles.channel(holdFrequency)+" for "+duration+" seconds. Only transmitter metadata is saved."
                            : " Planned listening: " + plan.label + ", " + plan.dwellSeconds + " seconds per channel.")
                    + " The phone restores managed Wi-Fi locally. No other connection is required."
                        + (site.isEmpty()
                                ? " Save without assigning a site."
                                : " Add the verified result to site " + site + "."),
                "Start authorized survey",
                () -> {
                    if (!matched
                            || !freshReady()
                            || active()
                            || MonitorBridge.pending(prefs, "configure")) {
                        notice("Readiness changed. Check backend and root again before starting.");
                        return;
                    }
                    id = UUID.randomUUID().toString().replace("-", "");
                    String chosen=collectionLocation.token(), ownerId=id;
                    java.util.concurrent.CompletableFuture.runAsync(()->{
                        try(RfLedger db=new RfLedger(this,false)){SurveyLocation.remember(db,ownerId,chosen);}
                        catch(Exception ex){runOnUiThread(()->notice("Could not save the location choice. Review this survey in Locations / Baselines."));}
                    });
                    prefs.edit().putString("selected", id).apply();
                    session = new JSONObject();
                    readyAt = 0;
                    nextPoll = 0;
                    openAfterRecovery = true;
                    if (!holdRequested) prefs.edit().putString("last_site", site).apply();
                    if (site.isEmpty()) send("start", id, selected);
                    else send("start", id, selected, site);
                });
    }

    private void emergency() {
        if (active() && !id.isEmpty()) {
            send("stop", id);
            return;
        }
        readyAt = 0;
        restoration = "";
        send("restore");
    }

    private boolean active() {
        String s = session.optString("state");
        return s.equals("starting")
                || s.equals("checking")
                || s.equals("listening")
                || s.equals("restoring")
                || s.equals("stop_requested")
                || MonitorBridge.pending(prefs, "start");
    }

    private void update() {
        long now = SystemClock.elapsedRealtime();
        boolean panIpv4 = PanRecoveryService.hasIpv4();
        if (panHadIpv4 != panIpv4) {
            panHadIpv4 = panIpv4;
            readyAt = 0;
            if (matched && !active() && !MonitorBridge.pending(prefs, "inspect")) inspectRecovery();
        }
        for (int i = 0; i < actions.length; i++) {
            String action = actions[i];
            long done = prefs.getLong("done." + action, 0);
            if (done != 0 && done != handled[i]) {
                handled[i] = done;
                accept(action, MonitorBridge.result(prefs, action));
            }
            if (prefs.contains("id." + action) && !MonitorBridge.pending(prefs, action)) {
                prefs.edit().remove("id." + action).apply();
                if (action.equals("bridge")
                        || action.equals("inspect")
                        || action.equals("configure")) {
                    readyAt = 0;
                    matched = false;
                }
                message =
                        "No current reply for "
                                + action
                                + ". Check the local Termux session and refresh.";
            }
        }
        if (matched && active() && now >= nextPoll && !MonitorBridge.pending(prefs, "session")) {
            nextPoll = now + 3500;
            send("session", id.isEmpty() ? "latest" : id);
        }
        render();
    }

    private void accept(String action, JSONObject r) {
        if (action.equals("bridge")) {
            matched = r.optBoolean("matched");
            message = r.optString("note", "No verified reply.");
            if (matched) {
                if (!active()) inspectRecovery();
                send("session", id.isEmpty() ? "latest" : id);
            }
            return;
        }
        if (r.has("error")) {
            message = r.optString("error");
            if (action.equals("inspect") || action.equals("configure")) readyAt = 0;
            return;
        }
        switch (action) {
            case "configure":
            case "inspect":
                ready = r;
                readyAt = SystemClock.elapsedRealtime();
                message = "Preflight received from Termux.";
                break;
            case "restore":
                restoration = r.optString("note") + " " + stages(r.optJSONObject("recovery"));
                inspectRecovery();
                break;
            case "stop":
                message = "Stop requested. Wait for the recovery receipt.";
                break;
            case "start":
            case "session":
                String found = r.optString("id");
                if (!found.isEmpty() && !found.matches("[0-9a-f]{32}")) break;
                if (id.isEmpty() && !found.isEmpty()) {
                    id = found;
                    prefs.edit().putString("selected", id).apply();
                }
                if (found.equals(id) || id.isEmpty()) {
                    session = r;
                    if (openAfterRecovery
                            && r.has("survey")
                            && java.util.Arrays.asList(
                                            "complete",
                                            "insufficient_observations",
                                            "partial",
                                            "cancelled")
                                    .contains(r.optString("state"))
                            && r.optJSONObject("recovery") != null
                            && "verified"
                                    .equals(r.optJSONObject("recovery").optString("outcome"))) {
                        openAfterRecovery=false;
                        SavedResultsActivity.open(this,"beacons",r.optString("survey"));
                    }
                    if (action.equals("start")) {
                        readyAt = 0;
                        send("session", id);
                    }
                }
                break;
            case "verify-link":
                if (r.optString("session").equals(id) || r.optString("session").equals("manual"))
                    prefs.edit().putString("link_receipt", r.toString()).apply();
                break;
            case "export":
                String name = r.optString("file");
                if (name.equals("monitor-" + id + ".json")) {
                    exportName = name;
                    if (FieldDashboard.linkedTree(this) == null)
                        message =
                                "Export saved in Termux → DD-Pocket-Reports. Link this folder under"
                                    + " Integration for a second local copy.";
                    else chooseExport();
                }
                break;
        }
    }

    private static String stages(JSONObject j) {
        if (j == null) return "No staged recovery receipt.";
        return "Driver "
                + j.optString("driver", "unknown")
                + " · Android Wi-Fi "
                + j.optString("android_wifi", "unknown")
                + " · association "
                + j.optString("association", "unknown")
                + " · IP "
                + j.optString("global_ip", "unknown")
                + (j.has("outcome") ? " · internet " + j.optString("internet", "not_tested") : "");
    }

    private void chooseValidation() {
        EditText host = new EditText(this);
        host.setSingleLine(true);
        host.setHint("Owned HTTPS hostname (optional)");
        host.setText(prefs.getString("validation_host", ""));
        new AlertDialog.Builder(this)
                .setTitle("Check this Wi-Fi connection")
                .setMessage(
                        "Check the Wi-Fi gateway. To check DNS and TLS, enter a hostname you"
                            + " control. The Termux helper sends a HEAD request and records status"
                            + " only. This also enables the same checks after verified"
                            + " restoration.")
                .setView(host)
                .setNegativeButton("Cancel", null)
                .setPositiveButton(
                        "Check",
                        (d, w) -> {
                            String name = host.getText().toString().trim();
                            if (!name.isEmpty()
                                    && (!name.matches("(?i)[a-z0-9][a-z0-9.-]{0,251}[a-z0-9]")
                                            || !name.contains("."))) {
                                notice("Enter an owned hostname without a path.");
                                return;
                            }
                            prefs.edit().putString("validation_host", name).apply();
                            verifyLink();
                        })
                .show();
    }

    private void verifyLink() {
        android.net.ConnectivityManager cm =
                getSystemService(android.net.ConnectivityManager.class);
        if (!matched || active() || cm == null) {
            notice("Check the matching backend and finish the survey first.");
            return;
        }
        for (android.net.Network n : cm.getAllNetworks()) {
            android.net.NetworkCapabilities cap = cm.getNetworkCapabilities(n);
            android.net.LinkProperties lp = cm.getLinkProperties(n);
            if (cap == null
                    || lp == null
                    || !cap.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                    || !"wlan0".equals(lp.getInterfaceName())) continue;
            String gw = "-";
            for (android.net.RouteInfo route : lp.getRoutes())
                if (route.isDefaultRoute() && route.getGateway() instanceof java.net.Inet4Address) {
                    gw = route.getGateway().getHostAddress();
                    break;
                }
            String checked =
                    session.optJSONObject("recovery") != null
                                    && "verified"
                                            .equals(
                                                    session.optJSONObject("recovery")
                                                            .optString("outcome"))
                                    && !id.isEmpty()
                            ? id
                            : "manual";
            send(
                    "verify-link",
                    checked,
                    Long.toUnsignedString(n.getNetworkHandle()),
                    gw,
                    prefs.getString("validation_host", ""));
            return;
        }
        notice("Managed Wi-Fi network unavailable · verification pending.");
    }

    private void render() {
        if (ui == null || outcome == null) return;
        boolean panHeld = PanRecoveryService.held();
        panStatus.setText(
                PanRecoveryService.status()
                        + (panHeld
                                ? "\nRequest expires in "
                                        + ((PanRecoveryService.remaining() + 999) / 1000)
                                        + " s."
                                : "")
                        + (usingRequestedPan()
                                        && !active()
                                        && PanRecoveryService.remaining() < 11 * 60_000L
                                ? " Release and request again before starting a survey."
                                : ""));
        requestPan.setEnabled(!active() && !panHeld);
        releasePan.setEnabled(!active() && panHeld);
        bridgeStatus.setText(
                matched
                        ? "Matched by direct Termux execution."
                        : "Run the direct backend check. An installer receipt alone cannot"
                                + " authorize collection.");
        check.setEnabled(
                !MonitorBridge.pending(prefs, "bridge")
                        && !MonitorBridge.pending(prefs, "inspect")
                        && (!active() || !matched));
        checks.setText(
                ready.length() == 0
                        ? "Root and recovery prerequisites unverified."
                        : "Root "
                                + yes(ready, "root")
                                + " · local wifiup and guard tools "
                                + yes(ready, "restore")
                                + " · collection tools "
                                + yes(ready, "tools")
                                + "\n"
                                + stages(ready.optJSONObject("managed"))
                                + (ready.optBoolean("guard_present")
                                        ? "\n"
                                                + "Existing guard or unresolved recovery. Review"
                                                + " before starting."
                                        : ""));
        JSONArray selected = ready.optJSONArray("configured");
        peerStatus.setText(
                (selected == null
                                ? "No saved recovery peer. Open connection and recovery setup"
                                      + " below."
                                : selected.optString(0) + " → " + selected.optString(1))
                        + "\n"
                        + ready.optString(
                                "peer_note", "Select a PAN or wired link and an owned peer.")
                        + (ready.has("checked_at")
                                ? "\nChecked " + ready.optString("checked_at")
                                : ""));
        peer.setEnabled(
                matched
                        && !active()
                        && ready.optBoolean("root")
                        && !MonitorBridge.pending(prefs, "configure"));
        tetherSettings.setEnabled(!active());
        start.setEnabled(
                matched && freshReady() && !active() && !MonitorBridge.pending(prefs, "configure"));
        stop.setEnabled(matched && active() && !id.isEmpty());
        restore.setEnabled(matched && !MonitorBridge.pending(prefs, "restore"));
        StringBuilder line =
                new StringBuilder("channel_hold".equals(session.optString("profile")) ? "Channel hold · " : "Native beacon survey · ")
                        .append(session.optString("state", "No current session").replace('_', ' '));
        if (session.has("started_at"))
            line.append("\nStarted ").append(session.optString("started_at"));
        if (session.has("requested_seconds"))
            line.append("\nPlanned listening · ").append(session.optInt("requested_seconds")).append(" s");
        if (session.has("frequency_mhz"))
            line.append("\nListening on ").append(session.optInt("frequency_mhz")).append(" MHz");
        if (session.has("channel_hold"))
            line.append("\n").append(WifiRoles.summary(session.optJSONObject("channel_hold")));
        JSONArray channels = session.optJSONArray("channels");
        if (channels != null) {
            line.append("\n")
                    .append(channels.length())
                    .append(" / ")
                    .append(session.optInt("planned"))
                    .append(" dwells saved");
            for (int i = 0; i < channels.length(); i++) {
                JSONObject c = channels.optJSONObject(i);
                if (c != null)
                    line.append("\n")
                            .append(c.optInt("frequency_mhz"))
                            .append(" MHz · ")
                            .append(c.optInt("valid_beacons"))
                            .append(" beacons · ")
                            .append(c.optString("status").replace('_', ' ')).append(CustomBeaconPlan.timing(c));
            }
        }
        JSONArray signals = session.optJSONArray("signals");
        if (signals != null && signals.length() > 0) {
            JSONObject s = signals.optJSONObject(0);
            if (s != null)
                line.append("\nStrongest reported mean · ")
                        .append(s.optDouble("rssi_avg"))
                        .append(" dBm · ")
                        .append(s.optInt("samples"))
                        .append(" samples");
        }
        if (session.has("recovery"))
            line.append("\n").append(stages(session.optJSONObject("recovery")));
        if (session.has("note")) line.append("\n").append(session.optString("note"));
        JSONObject recovered = session.optJSONObject("recovery");
        if (matched
                && !active()
                && !id.isEmpty()
                && recovered != null
                && "verified".equals(recovered.optString("outcome"))
                && !id.equals(prefs.getString("checked_link_session", ""))) {
            prefs.edit().putString("checked_link_session", id).remove("link_receipt").apply();
            handler.post(this::verifyLink);
        }
        try {
            JSONObject link = session.optJSONObject("wifi_path");
            if (link == null) link = new JSONObject(prefs.getString("link_receipt", "{}"));
            if (link.has("gateway")
                    && (id.equals(link.optString("session"))
                            || link.optString("session").equals("manual")))
                line.append("\n")
                        .append(
                                link.optString("session").equals("manual")
                                        ? "Manual Wi-Fi path check"
                                        : "Post-recovery Wi-Fi path check")
                        .append(" · ")
                        .append(java.time.Instant.ofEpochMilli(link.optLong("checked_at_ms", 0)))
                        .append("\nGateway ")
                        .append(link.optString("gateway"))
                        .append(" · DNS ")
                        .append(link.optString("dns"))
                        .append(" · HTTPS ")
                        .append(link.optString("https"));
        } catch (org.json.JSONException invalid) {
            line.append("\nWi-Fi path verification unavailable");
        }
        progress.setText(line.toString());
        outcome.setText(
                message
                        + (restoration.isEmpty()
                                ? ""
                                : "\nLast manual restoration · " + restoration));
        reviewRun.setEnabled(!active()&&!session.optString("survey").isEmpty());
        export.setEnabled(
                matched
                        && !active()
                        && session.has("survey")
                        && !MonitorBridge.pending(prefs, "export"));
    }

    private static String yes(JSONObject o, String key) {
        return o.optBoolean(key) ? "verified" : "unverified";
    }

    private void chooseExport() {
        Intent i =
                new Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("application/json");
        i.putExtra(Intent.EXTRA_TITLE, exportName);
        i.putExtra(Intent.EXTRA_LOCAL_ONLY, true);
        try {
            startActivityForResult(i, SAVE);
        } catch (RuntimeException unavailable) {
            notice("No local document picker. The report is in Termux → DD-Pocket-Reports.");
        }
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != SAVE || result != RESULT_OK || data == null || data.getData() == null) return;
        String file = exportName;
        Uri destination = data.getData();
        if (!file.matches("monitor-[0-9a-f]{32}\\.json")) return;
        new Thread(
                        () -> {
                            String note;
                            try {
                                if (!"com.android.externalstorage.documents"
                                        .equals(destination.getAuthority()))
                                    throw new IOException(
                                            "Choose internal storage or an attached local drive.");
                                Uri tree = FieldDashboard.linkedTree(this);
                                if (tree == null)
                                    throw new IOException(
                                            "The report is in Termux → DD-Pocket-Reports. Link that"
                                                + " one folder under Integration to save a second"
                                                + " copy.");
                                String parent = DocumentsContract.getTreeDocumentId(tree);
                                Uri source =
                                        DocumentsContract.buildDocumentUriUsingTree(
                                                tree, parent + "/" + file);
                                try (InputStream in = getContentResolver().openInputStream(source);
                                        OutputStream out =
                                                getContentResolver()
                                                        .openOutputStream(destination, "wt")) {
                                    if (in == null || out == null)
                                        throw new IOException("Local storage unavailable.");
                                    byte[] block = new byte[8192];
                                    int n;
                                    while ((n = in.read(block)) != -1) out.write(block, 0, n);
                                }
                                note =
                                        "Survey report saved. The Termux originals remain"
                                                + " available.";
                            } catch (Exception failure) {
                                note =
                                        "Export copy incomplete. "
                                                + (failure instanceof IOException
                                                        ? failure.getMessage()
                                                        : "Check the linked Termux reports folder"
                                                                + " and local destination.");
                            }
                            String finalNote = note;
                            runOnUiThread(() -> notice(finalNote));
                        })
                .start();
    }
}
