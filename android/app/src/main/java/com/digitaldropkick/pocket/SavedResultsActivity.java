package com.digitaldropkick.pocket;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.widget.*;

import org.json.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One read-only route from the operator's saved measurements to detail and local export. */
public final class SavedResultsActivity extends Activity {
    private static final int SAVE = 49, LINK = 50, PERMISSION = 51;
    private static final String[] VIEWS = {"all", "beacons", "pcap", "history", "baseline"};
    private static final String[] LABELS = {
        "All saved results",
        "Root Wi-Fi surveys",
        "PCAP analysis",
        "Site survey history",
        "Frozen site baselines"
    };
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private PocketUi ui;
    private RetainedResults store;
    private RfLedger ledger;
    private SharedPreferences prefs;
    private JSONArray catalog = new JSONArray(), sessions = new JSONArray();
    private List<Path> reports = new ArrayList<>();
    private JSONObject selected;
    private ReportModel model;
    private Path detailFile, output;
    private String view,
            site,
            action = "",
            request = "",
            note = "",
            warning = "",
            compare = "",
            initial = "";
    private int listPage, detailPage, generation, bundleWarnings;
    private boolean working, visible, bulk, openNormal;
    private boolean offerExport, includeClassifications;

    static void bssid(Activity owner, String address) {
        if (!WifiRoles.unicast(address)) return;
        owner.startActivity(new Intent(owner, SavedResultsActivity.class).putExtra("history_bssid", address));
    }

    static void frames(Activity owner, String address, String key, long offset) {
        if(!WifiRoles.unicast(address) || !key.matches("[0-9a-f]{32}") || offset<0) return;
        owner.startActivity(new Intent(owner,SavedResultsActivity.class).putExtra("frame_bssid",address)
                .putExtra("capture_key",key).putExtra("frame_offset",offset));
    }

    private boolean framePage() {return selected!=null && "bssid-frames".equals(selected.optString("kind"));}

    private void analyzeBssid() {
        if (ready()) {
            if (framePage()) send("bssid-frames",selected.optString("address"),selected.optString("cursor"));
            else send("bssid-history", selected.optString("id"));
        }
        else { note="Link the reports folder and verify the matched Termux backend to read saved radio evidence."; draw(); }
    }

    static void exportAll(Activity a) {
        a.startActivity(new Intent(a, SavedResultsActivity.class).putExtra("offer_export", true));
    }

    static void open(Activity a, String view) {
        open(a, view, "");
    }

    static void open(Activity a, String view, String survey) {
        a.startActivity(
                new Intent(a, SavedResultsActivity.class)
                        .putExtra("view", view)
                        .putExtra("survey", survey));
    }

    @Override
    public void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = MonitorBridge.prefs(this);
        offerExport =
                b == null
                        ? getIntent().getBooleanExtra("offer_export", false)
                        : b.getBoolean("offer_export");
        view = getIntent().getStringExtra("view");
        if (!Arrays.asList(VIEWS).contains(view)) view = "all";
        site = (view.equals("history") || view.equals("baseline")) ? "home" : "";
        openNormal = view.equals("baseline");
        initial = getIntent().getStringExtra("survey");
        if (initial == null) initial = "";
        try {
            store = new RetainedResults(this);
            ledger = new RfLedger(this, false);
            String bssid = getIntent().getStringExtra("history_bssid");
            if (b == null && bssid != null && WifiRoles.unicast(bssid))
                selected = new JSONObject().put("kind","bssid-history").put("id",bssid)
                        .put("title","BSSID history · "+bssid);

            if(b==null && getIntent().hasExtra("frame_bssid")){
                String address=getIntent().getStringExtra("frame_bssid"), key=getIntent().getStringExtra("capture_key");
                long offset=getIntent().getLongExtra("frame_offset",-1);
                if(WifiRoles.unicast(address) && key!=null && key.matches("[0-9a-f]{32}") && offset>=0){
                    String cursor=key+"@"+offset;
                    selected=new JSONObject().put("kind","bssid-frames").put("id",address+"/"+cursor)
                            .put("address",address).put("key",key).put("cursor",cursor).put("title","Beacon field inspector");
                }
            }
            if (b != null) {
                view = b.getString("view", view);
                site = b.getString("site", site);
                openNormal = b.getBoolean("openNormal");
                listPage = b.getInt("page");
                detailPage = b.getInt("detailPage");
                selected =
                        b.containsKey("selected") ? new JSONObject(b.getString("selected")) : null;
                compare = b.getString("compare", "");
                initial = b.getString("initial", "");
                action = b.getString("action", "");
                request = b.getString("request", "");
                bulk = b.getBoolean("bulk");
                includeClassifications = b.getBoolean("include_classifications");
                bundleWarnings = b.getInt("warnings");
                String file = b.getString("detail", "");
                if (!file.isEmpty()) detailFile = store.cacheFile(file);
                file = b.getString("out", "");
                if (!file.isEmpty()
                        && file.matches("(?:saved-[a-f0-9]{64}|all-[A-Za-z0-9-]+)\\.(?:json|zip)"))
                    output = getCacheDir().toPath().resolve("saved-results").resolve(file);
            }
        } catch (Exception bad) {
            Toast.makeText(this, "Local results storage is unavailable.", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        ui = new PocketUi(this, "Saved results", this::back);
        reloadLocal(b == null);
    }

    private interface Work {
        Runnable run() throws Exception;
    }

    private void task(Work work) {
        int current = ++generation;
        working = true;
        draw();
        worker.execute(
                () -> {
                    Runnable callback;
                    try {
                        callback = work.run();
                    } catch (Exception ex) {
                        String msg = ex.getMessage();
                        callback =
                                () ->
                                        note =
                                                msg == null
                                                        ? "Could not read the saved result."
                                                        : DashboardActivity.safe(msg);
                    }
                    Runnable deliver = callback;
                    runOnUiThread(
                            () -> {
                                if (isDestroyed() || isFinishing() || current != generation) return;
                                working = false;
                                deliver.run();
                                draw();
                            });
                });
    }

    private void reloadLocal(boolean refresh) {
        final JSONObject choice = selected;
        final Path saved = detailFile;
        task(
                () -> {
                    List<Path> local = new LocalReports(getFilesDir().toPath()).list(false);
                    JSONArray runs = RetainedResults.localSessions(ledger.getReadableDatabase());
                    String file =
                            getSharedPreferences("saved-result-library", MODE_PRIVATE)
                                    .getString("catalog", "");
                    JSONObject cached = null;
                    if (!file.isEmpty())
                        try {
                            cached = RetainedResults.json(store.cacheFile(file));
                        } catch (Exception ignored) {
                        }
                    JSONObject result = cached;
                    return () -> {
                        reports = local;
                        sessions = runs;
                        if (result != null) applyCatalog(result);
                        if (!action.isEmpty()) {
                            poll();
                            return;
                        }
                        if (offerExport) {
                            offerExport = false;
                            confirmAll();
                        } else if (choice != null) {
                            if (isSession(choice)) openSession();
                            else if (saved != null && Files.isRegularFile(saved)) readDetail(saved);
                            else if ("bssid-history".equals(choice.optString("kind")) || framePage()) {
                                String cachedName=getSharedPreferences("saved-result-library", MODE_PRIVATE)
                                        .getString("view."+choice.optString("id"),"");
                                if(!ready() && !cachedName.isEmpty()){
                                    try { Path f=store.cacheFile(cachedName); if(Files.isRegularFile(f)){note="Previously decoded local evidence.";readDetail(f);return;} }
                                    catch(IOException ignored) {}
                                }
                                analyzeBssid();
                            }
                            else send("detail", choice.optString("id"));
                        } else if (refresh && ready() && !openLocalInitial()) send("catalog");
                        else openInitial();
                    };
                });
    }

    private boolean ready() {
        return RfFeed.allowed(FieldDashboard.linkedTree(this))
                && checkSelfPermission(MonitorBridge.PERMISSION)
                        == PackageManager.PERMISSION_GRANTED;
    }

    private void applyCatalog(JSONObject doc) {
        if (!RetainedResults.CATALOG.equals(doc.optString("schema"))) return;
        catalog = ReportModel.array(doc, "items");
        JSONArray warnings = ReportModel.array(doc, "warnings");
        warning = warnings.length() > 0 ? warnings.optString(0) : "";
    }

    private boolean openLocalInitial() {
        if (initial.isEmpty()) return false;
        for (int i = 0; i < sessions.length(); i++) {
            JSONObject row = sessions.optJSONObject(i);
            if (row != null && initial.equals(row.optString("id"))) {
                initial = "";
                choose(row);
                return true;
            }
        }
        return false;
    }

    private void openInitial() {
        if (openLocalInitial()) return;
        if (openNormal && selected == null && view.equals("baseline")) {
            openNormal = false;
            for (int i = 0; i < catalog.length(); i++) {
                JSONObject row = catalog.optJSONObject(i);
                if (row != null && matches(row) && "normal".equals(row.optString("title"))) {
                    choose(row);
                    return;
                }
            }
        }
        if (initial.isEmpty() || selected != null) return;
        for (int i = 0; i < catalog.length(); i++) {
            JSONObject row = catalog.optJSONObject(i);
            if (row != null
                    && "beacons".equals(row.optString("kind"))
                    && initial.equals(row.optString("title"))) {
                initial = "";
                choose(row);
                return;
            }
        }
        note = "The selected survey is absent from the last saved index. Refresh after recovery.";
    }

    private void send(String name, String... args) {
        if (!action.isEmpty()) {
            note = "A saved-results request is already running.";
            draw();
            return;
        }
        try {
            request = MonitorBridge.send(this, name, args);
            action = name;
            note = "Reading local Termux results…";
            draw();
            handler.postDelayed(this::poll, 250);
        } catch (Exception ex) {
            note = ex.getMessage();
            draw();
        }
    }

    private void poll() {
        if (!visible || action.isEmpty() || working) return;
        if (MonitorBridge.pending(prefs, action)) {
            handler.removeCallbacks(pollAgain);
            handler.postDelayed(pollAgain, 400);
            return;
        }
        String done = action;
        action = "";
        if (!request.equals(prefs.getString("completed_id." + done, ""))) {
            note = "No matching reply. Check Termux integration and retry.";
            draw();
            return;
        }
        JSONObject receipt = MonitorBridge.result(prefs, done);
        if (receipt.has("error")) {
            note = receipt.optString("error");
            // A failed refresh leaves the prior index visible with an explicit error.
            draw();
            return;
        }
        task(
                () -> {
                    Path file = store.receive(receipt);
                    if (done.equals("bundle"))
                        return () -> {
                            bundleWarnings = receipt.optInt("limitations");
                            if (bulk) allExport(file, bundleWarnings);
                            else if (selected != null
                                    && "reference".equals(selected.optString("kind"))
                                    && !compare.isEmpty()
                                    && detailFile != null) exportCompared(file, detailFile);
                            else
                                pick(
                                        file,
                                        "dd-pocket-"
                                                + selected.optString("kind")
                                                + "-"
                                                + selected.optString("id")
                                                + ".zip");
                        };
                    JSONObject doc = RetainedResults.json(file);
                    if (done.equals("catalog") || done.equals("assign-site")) {
                        if (!RetainedResults.CATALOG.equals(doc.optString("schema")))
                            throw new IOException("Invalid result index.");
                        return () -> {
                            getSharedPreferences("saved-result-library", MODE_PRIVATE)
                                    .edit()
                                    .putString("catalog", file.getFileName().toString())
                                    .apply();
                            applyCatalog(doc);
                            note =
                                    done.equals("assign-site")
                                            ? "Survey added to site history."
                                            : "Saved Termux results refreshed.";
                            if (done.equals("assign-site") && selected != null) {
                                String id = selected.optString("id");
                                selected = null;
                                for (int i = 0; i < catalog.length(); i++)
                                    if (id.equals(catalog.optJSONObject(i).optString("id"))) {
                                        choose(catalog.optJSONObject(i));
                                        break;
                                    }
                            } else openInitial();
                        };
                    }
                    ReportModel detail = ReportModel.from(doc);
                    LegacySiteSurveys.retain(ledger,doc);
                    return () -> {
                        model = detail;
                        detailFile = file;
                        note = "";
                        if (selected != null && compare.isEmpty())
                            getSharedPreferences("saved-result-library", MODE_PRIVATE)
                                    .edit()
                                    .putString(
                                            "view." + selected.optString("id"),
                                            file.getFileName().toString())
                                    .apply();
                    };
                });
    }

    private final Runnable pollAgain = this::poll;

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        poll();
    }

    @Override
    protected void onPause() {
        visible = false;
        handler.removeCallbacks(pollAgain);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        ++generation;
        worker.execute(
                () -> {
                    if (ledger != null) ledger.close();
                });
        worker.shutdown();
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putBoolean("offer_export", offerExport);
        b.putBoolean("include_classifications", includeClassifications);
        b.putString("view", view);
        b.putString("site", site);
        b.putInt("page", listPage);
        b.putInt("detailPage", detailPage);
        if (selected != null) b.putString("selected", selected.toString());
        if (detailFile != null) b.putString("detail", detailFile.getFileName().toString());
        if (output != null) b.putString("out", output.getFileName().toString());
        b.putString("action", action);
        b.putString("request", request);
        b.putString("compare", compare);
        b.putString("initial", initial);
        b.putBoolean("openNormal", openNormal);
        b.putBoolean("bulk", bulk);
        b.putInt("warnings", bundleWarnings);
    }

    private static boolean isSession(JSONObject row) {
        return Arrays.asList("android", "receiver").contains(row.optString("kind"));
    }

    private void choose(JSONObject row) {
        if (busy()) return;
        selected = row;
        model = null;
        detailFile = null;
        detailPage = 0;
        note = "";
        initial = "";
        compare = "";
        if (isSession(row)) openSession();
        else {
            String filename =
                    getSharedPreferences("saved-result-library", MODE_PRIVATE)
                            .getString("view." + row.optString("id"), "");
            if (!ready() && !filename.isEmpty()) {
                try {
                    Path cached = store.cacheFile(filename);
                    if (Files.isRegularFile(cached)) {
                        note = "Previously opened local copy.";
                        readDetail(cached);
                        return;
                    }
                } catch (IOException ignored) {
                }
            }
            if (ready()) send("detail", row.optString("id"));
            else {
                note =
                        "Link the reports folder and matched backend to open this result for the"
                                + " first time.";
                draw();
            }
        }
    }

    private void openSession() {
        final JSONObject item = selected;
        final int page = detailPage;
        task(
                () -> {
                    ReportModel result =
                            RetainedResults.sessionPage(ledger.getReadableDatabase(), item, page);
                    return () -> model = result;
                });
    }

    private void readDetail(Path file) {
        task(
                () -> {
                    ReportModel result = ReportModel.from(RetainedResults.json(file));
                    return () -> {
                        model = result;
                        detailFile = file;
                    };
                });
    }

    private boolean busy() {
        return working || !action.isEmpty();
    }

    private void back() {
        if (selected == null || getIntent().hasExtra("frame_bssid") || getIntent().hasExtra("history_bssid")) {
            finish();
            return;
        }
        if (!action.isEmpty()) action = "";
        ++generation;
        working = false;
        selected = null;
        model = null;
        detailFile = null;
        note = "";
        draw();
    }

    @Override
    public void onBackPressed() {
        back();
    }

    private static String type(String k) {
        switch (k) {
            case "bssid-history":
                return "BSSID evidence history";
            case "beacons":
                return "Root Wi-Fi beacons";
            case "import":
                return "Imported beacon survey";
            case "capture":
                return "Saved PCAP file";
            case "statistics":
                return "PCAP statistics";
            case "series":
                return "Wi-Fi survey series";
            case "fieldkit":
                return "FieldKit Wi-Fi";
            case "reference":
                return "Frozen reference";
            case "receiver":
                return "USB / GPS";
            case "android":
                return "Android survey";
            default:
                return k;
        }
    }

    private boolean matches(JSONObject r) {
        String kind = r.optString("kind");
        switch (view) {
            case "beacons":
                return kind.equals("beacons") || kind.equals("import") || kind.equals("series");
            case "pcap":
                return kind.equals("statistics") || kind.equals("capture");
            case "history":
                return r.has("survey_id") && site.equals(r.optString("site"));
            case "baseline":
                return kind.equals("reference") && site.equals(r.optString("site"));
            default:
                return true;
        }
    }

    private void draw() {
        if (ui == null || isFinishing()) return;
        ui.body.removeAllViews();
        ui.body.addView(ui.title);
        ui.gap(ui.body, 8);
        int index = Arrays.asList(VIEWS).indexOf(view);
        ui.title.setText(
                selected == null ? LABELS[Math.max(0, index)] : type(selected.optString("kind")));
        if (!note.isEmpty()) ui.info(ui.body, note);
        if (working) ui.info(ui.body, "Opening saved data…");
        if (selected != null) {
            detail();
            return;
        }
        ui.pair(ui.body, "Choose view", this::views, "Refresh results", this::refresh);
        ui.button(ui.body,"Operator context",false,()->OperatorContextActivity.open(this));
        if (view.equals("history") || view.equals("baseline"))
            ui.button(ui.body, "Site · " + site, false, this::sites);
        if (!warning.isEmpty()) ui.info(ui.body, warning);
        if (note.contains("Termux") && note.contains("permission"))
            ui.button(
                    ui.body,
                    "Check backend setup",
                    false,
                    () ->
                            startActivity(
                                    new Intent(this, DashboardActivity.class)
                                            .putExtra("page", "Integration")));
        if (!ready()) {
            ui.info(
                    ui.body,
                    "Phone records are available offline. Termux results need a matched backend and"
                            + " read access to its reports folder.");
            ui.button(ui.body, "Connect saved Termux results", false, this::setup);
        }
        if (view.equals("all")) {
            ui.button(ui.body, "Export all saved results", true, this::confirmAll);
            ui.button(ui.body, "Receiver coverage", false, () -> ReceiverCoverage.show(this));
            ui.button(ui.body, "Analysis export", false, () -> startActivity(new Intent(this, AnalysisExportActivity.class)));
        }
        if (view.equals("beacons"))
            ui.button(
                    ui.body,
                    "Start a supervised root survey",
                    false,
                    () -> startActivity(new Intent(this, AdvancedWifiActivity.class)));
        ArrayList<JSONObject> rows = new ArrayList<>();
        for (int i = 0; i < catalog.length(); i++) {
            JSONObject o = catalog.optJSONObject(i);
            if (o != null && matches(o)) rows.add(o);
        }
        rows.sort(
                Comparator.comparing(
                                (JSONObject o) -> o.optString("captured", o.optString("title")))
                        .reversed());
        if (view.equals("all")) {
            ArrayList<JSONObject> all = new ArrayList<>();
            for (int i = 0; i < sessions.length(); i++) all.add(sessions.optJSONObject(i));
            all.addAll(rows);
            rows = all;
        }
        List<Path> local = new ArrayList<>();
        for (Path p : reports) {
            String n = LocalReports.name(p);
            if (view.equals("all")
                    || view.equals("pcap") && n.equals("PCAP statistics")
                    || view.equals("beacons")
                            && Arrays.asList("Root Wi-Fi survey", "Wi-Fi survey").contains(n))
                local.add(p);
        }
        if (view.equals("baseline")
                && rows.stream().noneMatch(o -> o.optString("title").equals("normal"))
                && site.equals("home"))
            ui.info(
                    ui.body,
                    "No frozen reference named normal is listed for home. Choose another recorded"
                        + " site or refresh. A comparison requires a frozen reference and a later"
                        + " survey.");
        int count = rows.size() + local.size();
        if (count == 0) {
            ui.info(
                    ui.body,
                    view.equals("pcap")
                            ? "No standalone PCAP or scoped statistics are listed. Open Root Wi-Fi surveys"
                                  + " for each sweep’s captured beacons and BSSID history. Earlier text-only surveys"
                                  + " retain their original summaries."
                            : view.equals("history")
                                    ? "No imported surveys are listed under this exact site. Check"
                                            + " the site picker or open Root Wi-Fi surveys for"
                                            + " unassigned runs."
                                    : "No matching saved results.");
        } else {
            listPage = Math.min(listPage, (count - 1) / RetainedResults.PAGE);
            int start = listPage * RetainedResults.PAGE,
                    end = Math.min(count, start + RetainedResults.PAGE);
            ui.section(ui.body, (start + 1) + "–" + end + " of " + count + " saved results");
            for (int i = start; i < end; i++) {
                if (i >= rows.size()) {
                    Path p = local.get(i - rows.size());
                    ui.tile(
                            ui.body,
                            LocalReports.name(p),
                            "Phone archive · " + new Date(LocalReports.date(p)),
                            () -> ReportActivity.open(this, p));
                    continue;
                }
                JSONObject o = rows.get(i);
                String k = o.optString("kind");
                String hint =
                        type(k)
                                + (o.has("site") ? " · " + o.optString("site") : "")
                                + (o.has("survey_id") ? " · import " + o.optInt("survey_id") : "");
                if (o.has("frequencies"))
                    hint +=
                            " · "
                                    + o.optInt("beacons")
                                    + " beacons · "
                                    + o.optInt("verified")
                                    + "/"
                                    + o.optInt("frequencies")
                                    + " frequencies";
                if (isSession(o))
                    hint += " · " + new Date(o.optLong("started")) + " · " + o.optString("state");
                ui.tile(
                        ui.body,
                        DashboardActivity.safe(o.optString("title")),
                        hint,
                        () -> choose(o));
            }
            if (listPage > 0)
                ui.button(
                        ui.body,
                        "Previous results",
                        false,
                        () -> {
                            listPage--;
                            draw();
                        });
            if (end < count)
                ui.button(
                        ui.body,
                        "More results",
                        false,
                        () -> {
                            listPage++;
                            draw();
                        });
        }
        if (!action.isEmpty()) ui.info(ui.body, "Waiting for " + action + "…");
    }

    private void views() {
        if (busy()) return;
        new AlertDialog.Builder(this)
                .setTitle("Saved results")
                .setItems(
                        LABELS,
                        (d, i) -> {
                            view = VIEWS[i];
                            if (site.isEmpty()) site = "home";
                            listPage = 0;
                            note = "";
                            draw();
                            ui.scroll.scrollTo(0, 0);
                        })
                .show();
    }

    private void sites() {
        TreeSet<String> all = new TreeSet<>();
        all.add("home");
        for (int i = 0; i < catalog.length(); i++) {
            String s = catalog.optJSONObject(i).optString("site");
            if (!s.isEmpty()) all.add(s);
        }
        String[] values = all.toArray(new String[0]);
        new AlertDialog.Builder(this)
                .setTitle("Select site label")
                .setItems(
                        values,
                        (d, i) -> {
                            site = values[i];
                            listPage = 0;
                            draw();
                        })
                .show();
    }

    private void detail() {
        String kind = selected.optString("kind");
        ui.section(ui.body, DashboardActivity.safe(selected.optString("title")));
        if (model != null) {
            ui.info(ui.body, model.subtitle);
            ui.info(ui.panel(ui.body), model.note);
        }
        if (framePage()) {
            if(!busy()){
                if(model==null)ui.button(ui.body,"Read captured frames",true,this::analyzeBssid);
                if(!ready())ui.button(ui.body,"Open backend setup",false,this::setup);
                if(model!=null && model.nextFrameOffset>=0)
                    ui.button(ui.body,"Next captured frames",true,()->frames(this,selected.optString("address"),selected.optString("key"),model.nextFrameOffset));
            }
            if(detailFile!=null)ui.button(ui.body,"Save this private field report",false,()->pick(detailFile,"dd-pocket-beacon-fields.json"));
            if(model!=null)new ObservationList(ui,ui.body,model.rows,null);
            return;
        }
        if ("bssid-history".equals(kind)) {
            if (!busy()) {
                ui.button(ui.body, "Decode saved evidence again", true, this::analyzeBssid);
                if (!ready()) ui.button(ui.body, "Open backend setup", false, this::setup);
            }
            if (detailFile != null) ui.button(ui.body,"Save readable JSON",false,()->pick(detailFile,"dd-pocket-bssid-history.json"));
            if (model != null) new ObservationList(ui, ui.body, model.rows, null);
            return;
        }
        if (!isSession(selected)) {
            if (model == null && !busy())
                ui.button(
                        ui.body,
                        "Retry opening result",
                        true,
                        () -> {
                            if (ready()) send("detail", selected.optString("id"));
                            else setup();
                        });
            if (kind.equals("beacons") && !selected.has("site") && ready() && model != null)
                ui.button(ui.body, "Add recovered survey to site history", false, this::assignSite);
            if (kind.equals("reference"))
                ui.button(ui.body, "Choose comparison survey", false, this::compareSurvey);
            ui.button(ui.body, "Export complete result", false, this::confirmBundle);
            if (detailFile != null)
                ui.button(
                        ui.body,
                        "Save readable JSON",
                        false,
                        () -> pick(detailFile, "dd-pocket-result.json"));
        } else if (!"collecting".equals(selected.optString("state"))) {
            ui.button(
                    ui.body,
                    "Export complete survey",
                    false,
                    () -> {
                        try {
                            SurveyExports.enqueue(this, ledger, selected.optString("id"), kind);
                            note = "Queued for your configured local export destination.";
                            draw();
                        } catch (RuntimeException e) {
                            note = "Export could not be queued.";
                            draw();
                        }
                    });
        }
        if (isSession(selected) && model != null) {
            if (detailPage > 0)
                ui.button(
                        ui.body,
                        "Previous measurements",
                        false,
                        () -> {
                            detailPage--;
                            openSession();
                        });
            if (model.rows.size() == RetainedResults.PAGE)
                ui.button(
                        ui.body,
                        "More measurements",
                        false,
                        () -> {
                            detailPage++;
                            openSession();
                        });
        }
        if (model != null && !model.rows.isEmpty())
            new ObservationList(ui, ui.body, model.rows, null);
    }

    private void assignSite() {
        if (busy()) return;
        EditText entry = new EditText(this);
        entry.setSingleLine();
        entry.setHint("Site label");
        entry.setContentDescription("Survey site label");
        entry.setFilters(
                new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(64)});
        TreeSet<String> sites = new TreeSet<>();
        for (int i = 0; i < catalog.length(); i++) {
            String name = catalog.optJSONObject(i).optString("site");
            if (!name.isEmpty()) sites.add(name);
        }
        LinearLayout body = ui.column();
        ui.pad(body, 18, 4, 18, 4);
        ui.info(
                body,
                "The existing import tool checks the saved recovery and observations. Frozen"
                        + " references keep their existing membership.");
        body.addView(entry);
        if (!sites.isEmpty())
            ui.button(
                    body,
                    "Choose existing site",
                    false,
                    () -> {
                        String[] labels = sites.toArray(new String[0]);
                        new AlertDialog.Builder(this)
                                .setTitle("Site history")
                                .setItems(labels, (d, i) -> entry.setText(labels[i]))
                                .show();
                    });
        AlertDialog dialog =
                new AlertDialog.Builder(this)
                        .setTitle("Add this survey to a site?")
                        .setView(body)
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Add to history", null)
                        .create();
        dialog.setOnShowListener(
                x ->
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                                .setOnClickListener(
                                        v -> {
                                            String siteName = entry.getText().toString().trim();
                                            if (!siteName.matches(
                                                    "[A-Za-z0-9][A-Za-z0-9_-]{0,63}")) {
                                                entry.setError("Enter a short site label.");
                                                return;
                                            }
                                            dialog.dismiss();
                                            send("assign-site", selected.optString("id"), siteName);
                                        }));
        dialog.show();
    }

    private void compareSurvey() {
        if (busy()) return;
        ArrayList<JSONObject> rows = new ArrayList<>();
        ArrayList<String> labels = new ArrayList<>();
        for (int i = 0; i < catalog.length(); i++) {
            JSONObject r = catalog.optJSONObject(i);
            if (r.has("survey_id") && selected.optString("site").equals(r.optString("site"))) {
                rows.add(r);
                labels.add("Survey " + r.optInt("survey_id") + " · " + r.optString("captured"));
            }
        }
        if (rows.isEmpty()) {
            note = "No imported surveys were found for this site.";
            draw();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Compare this frozen reference")
                .setItems(
                        labels.toArray(new String[0]),
                        (d, i) -> {
                            compare = rows.get(i).optString("survey_id");
                            model = null;
                            detailFile = null;
                            send("detail", selected.optString("id"), compare);
                        })
                .show();
    }

    private void refresh() {
        if (busy()) return;
        if (ready()) send("catalog");
        else setup();
    }

    private void setup() {
        if (busy()) return;
        if (!RfFeed.allowed(FieldDashboard.linkedTree(this))) {
            Intent i =
                    new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                            .putExtra(
                                    DocumentsContract.EXTRA_INITIAL_URI,
                                    DocumentsContract.buildDocumentUri(
                                            RfFeed.AUTH, RfFeed.DIRECTORY))
                            .addFlags(
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                                            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            try {
                startActivityForResult(i, LINK);
            } catch (RuntimeException e) {
                note = "Open Termux once, then choose its DD-Pocket-Reports folder.";
                draw();
            }
        } else if (checkSelfPermission(MonitorBridge.PERMISSION)
                != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[] {MonitorBridge.PERMISSION}, PERMISSION);
        else if (selected != null && (framePage() || "bssid-history".equals(selected.optString("kind")))) analyzeBssid();
        else if (selected != null) send("detail", selected.optString("id"));
        else send("catalog");
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] results) {
        super.onRequestPermissionsResult(code, p, results);
        if (code == PERMISSION) {
            if (ready()) setup();
            else {
                note =
                        "Phone results are available. Enable the Termux command permission to read"
                                + " its index.";
                draw();
            }
        }
    }

    private void confirmAll() {
        if (busy()) return;
        final boolean linked = ready();
        LinearLayout options = RegistryForms.form(this);
        RegistryForms.text(
                options,
                "Save retained Bluetooth, Wi-Fi, LoRa and GPS records, snapshots and archived"
                    + " reports to one local ZIP.");
        CheckBox backend = new CheckBox(this);
        backend.setText(R.string.export_termux_results);
        backend.setChecked(linked);
        backend.setEnabled(linked);
        options.addView(backend);
        RegistryForms.text(
                options,
                linked
                        ? "Adds root beacon logs, measured coverage, recovery and PCAP statistics."
                        : "Phone records only. Connect saved Termux results to include root"
                              + " captures.");
        CheckBox originals = new CheckBox(this);
        originals.setText(R.string.export_original_pcaps);
        originals.setEnabled(linked);
        options.addView(originals);
        RegistryForms.text(
                options,
                "Original packet files can contain private traffic. Their statistics are included"
                    + " with Termux results.");
        CheckBox labels = new CheckBox(this);
        labels.setText(R.string.export_private_labels);
        options.addView(labels);
        backend.setOnCheckedChangeListener(
                (button, on) -> {
                    originals.setEnabled(on);
                    if (!on) originals.setChecked(false);
                });
        new AlertDialog.Builder(this)
                .setTitle("Export all saved results?")
                .setView(RegistryForms.scroll(this, options))
                .setNeutralButton("Sanitized copy", (d, w) -> shareable())
                .setNegativeButton("Cancel", null)
                .setPositiveButton(
                        "Create ZIP",
                        (dialog, which) -> {
                            bulk = true;
                            includeClassifications = labels.isChecked();
                            bundleWarnings = 0;
                            if (backend.isChecked())
                                send(
                                        "bundle",
                                        "all",
                                        originals.isChecked() ? "originals" : "metadata");
                            else allExport(null, 0);
                        })
                .show();
    }

    private void confirmBundle() {
        if (busy()) return;
        boolean captures = "capture".equals(selected.optString("kind")) || "beacons".equals(selected.optString("kind"));
        String id = selected.optString("id");
        bulk = false;
        if (!captures) {
            send("bundle", id, "metadata");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Include original PCAP files?")
                .setMessage(
                        "Metadata includes RF statistics. Original PCAP files can contain private"
                                + " traffic. Either choice retains the originals in place.")
                .setNegativeButton("Cancel", null)
                .setNeutralButton("Metadata only", (d, w) -> send("bundle", id, "metadata"))
                .setPositiveButton("Include originals", (d, w) -> send("bundle", id, "originals"))
                .show();
    }

    private void allExport(Path termux, int warnings) {
        task(
                () -> {
                    Path dir =
                            Files.createDirectories(
                                    getCacheDir().toPath().resolve("saved-results"));
                    Path file = Files.createTempFile(dir, "all-", ".zip");
                    try {
                        RetainedResults.phoneArchive(
                                this, ledger, file, termux, warnings, includeClassifications);
                    } catch (Exception e) {
                        Files.deleteIfExists(file);
                        throw e;
                    }
                    return () ->
                            pick(file, "DD-Pocket-results-" + System.currentTimeMillis() + ".zip");
                });
    }

    private void shareable() {
        String[] fields = {
            "Receiver GPS", "Equipment names", "Radio addresses and node IDs", "Wi-Fi SSIDs"
        };
        String[] keys = {"gps", "label", "address", "ssid"};
        Set<String> include = new LinkedHashSet<>();
        new AlertDialog.Builder(this)
                .setTitle("Include in shareable measurements?")
                .setMultiChoiceItems(
                        fields,
                        new boolean[fields.length],
                        (d, i, on) -> {
                            if (on) include.add(keys[i]);
                            else include.remove(keys[i]);
                        })
                .setPositiveButton(
                        "Create local ZIP",
                        (d, w) ->
                                task(
                                        () -> {
                                            Path dir =
                                                    Files.createDirectories(
                                                            getCacheDir()
                                                                    .toPath()
                                                                    .resolve("saved-results"));
                                            Path file =
                                                    Files.createTempFile(
                                                            dir, "all-shareable-", ".zip");
                                            try {
                                                ShareableExport.write(ledger, file, include);
                                            } catch (Exception e) {
                                                Files.deleteIfExists(file);
                                                throw e;
                                            }
                                            return () ->
                                                    pick(
                                                            file,
                                                            "DD-Pocket-shareable-measurements.zip");
                                        }))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void exportCompared(Path bundle, Path comparison) {
        task(
                () -> {
                    Path combined =
                            Files.createTempFile(
                                    getCacheDir().toPath().resolve("saved-results"),
                                    "all-",
                                    ".zip");
                    try {
                        RetainedResults.comparisonArchive(combined, bundle, comparison);
                    } catch (Exception failed) {
                        Files.deleteIfExists(combined);
                        throw failed;
                    }
                    return () -> pick(combined, "dd-pocket-reference-comparison.zip");
                });
    }

    private void pick(Path file, String name) {
        output = file;
        Intent i =
                new Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType(name.endsWith(".zip") ? "application/zip" : "application/json")
                        .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                        .putExtra(Intent.EXTRA_TITLE, name);
        try {
            startActivityForResult(i, SAVE);
        } catch (RuntimeException e) {
            note = "Open the Android local document picker and retry.";
            draw();
        }
    }

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (req == LINK) {
            if (!RfFeed.allowed(uri)) {
                note = "Choose only Termux → DD-Pocket-Reports.";
                draw();
                return;
            }
            try {
                getContentResolver()
                        .takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                getSharedPreferences("DashboardActivity", 0)
                        .edit()
                        .putString("termux_report_folder", uri.toString())
                        .apply();
                setup();
            } catch (SecurityException e) {
                note = "The read grant was unavailable. Choose the folder again.";
                draw();
            }
        } else if (req == SAVE && output != null) {
            final Path file = output;
            task(
                    () -> {
                        RetainedResults.writeLocal(this, uri, file);
                        if (file.getFileName().toString().startsWith("all-"))
                            Files.deleteIfExists(file);
                        return () -> {
                            output = null;
                            note =
                                    "Local export verified with SHA-256."
                                            + (bundleWarnings > 0
                                                    ? " Review "
                                                            + bundleWarnings
                                                            + " limitations in the Termux manifest."
                                                    : "");
                        };
                    });
        }
    }
}
