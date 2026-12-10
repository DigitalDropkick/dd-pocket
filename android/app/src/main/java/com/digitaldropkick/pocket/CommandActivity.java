package com.digitaldropkick.pocket;

import static com.digitaldropkick.pocket.RfPlot.*;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.view.*;
import android.widget.*;

import org.json.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

public final class CommandActivity extends Activity {
    static final int LIMIT = 1000;
    private static final java.util.List<String> LIVE_RETURN_PAGES =
            java.util.Arrays.asList("Home", "Inventory", "Surveys", "Evidence", "Radios");
    final Handler main = new Handler(Looper.getMainLooper());
    final ExecutorService worker = Executors.newSingleThreadExecutor();
    CommandUi ui;
    FieldControls controls;
    FieldPanel panel;
    SharedPreferences pref;
    RfLedger db;
    RfFeed feed;
    String page = "Home", filter = "All", message = "", linkStatus = "Reading local receipts";
    boolean demo, paused, visible, busy, linked, clipped;
    long clock, fixtureClock;
    int density;
    JSONObject health = new JSONObject(), displayHealth = new JSONObject();
    List<JSONObject> rows = new ArrayList<>(), snaps = new ArrayList<>();
    String lastContent = "";
    private final java.util.function.Consumer<EnvironmentState> homeListener =
            state -> {
                if (visible && "Home".equals(page)) panel.environment(state);
                if (visible && "Inventory".equals(page)) panel.wifiInventory.update(state);
            };
    private String snapshotHead = "";
    private List<JSONObject> cachedSnapshots = Collections.emptyList();
    final Runnable poll =
            new Runnable() {
                public void run() {
                    if (visible) {
                        refresh();
                        main.postDelayed(this, 2500);
                    }
                }
            };
    String exportId = "", exportType = "";
    File staged;
    boolean exportBusy;
    RadarPane liveRadar;
    LinearLayout liveTail;
    TextView liveState, sourceControl, pauseControl;
    TextView clearFilter;

    @Override
    public void onCreate(Bundle b) {
        super.onCreate(b);
        pref = getSharedPreferences("command-center", 0);
        demo = BuildConfig.DEBUG && new File(getFilesDir(), "rf-fixture.json").isFile();
        db = new RfLedger(this, demo);
        if (!demo) worker.execute(() -> SurveyExports.resumePending(this, db));
        feed = demo ? new RfFeed(this, db) : EnvironmentEngine.get(this).feed;
        controls = new FieldControls(this);
        panel = new FieldPanel(this);
        if (b != null) {
            page = b.getString("page", "Home");
            panel.query = b.getString("inventory_query", "");
            panel.page = b.getInt("inventory_page");
            panel.source = b.getString("inventory_source", "");
            exportId = b.getString("exportId", "");
            exportType = b.getString("exportType", "");
        }
        filter = pref.getString("filter", "All");
        density = pref.getInt("density", 36);
        clock = System.currentTimeMillis();
        staged =
                new File(
                        getCacheDir(),
                        "rf-export-"
                                + (b == null
                                        ? UUID.randomUUID().toString()
                                        : b.getString("stage", UUID.randomUUID().toString())));
        if (demo)
            worker.execute(
                    () -> {
                        try {
                            loadFixture();
                        } catch (Exception e) {
                            runOnUiThread(() -> notice("Training fixture unreadable."));
                        }
                    });
        if (b == null) {
            String section = getIntent().getStringExtra("section");
            if (LIVE_RETURN_PAGES.contains(section)) page = section;
            if ("Inventory".equals(section) && getIntent().getBooleanExtra("ble_inventory",false))panel.source=RfEvidence.BLE;
            if ("Inventory".equals(section) && getIntent().getBooleanExtra("wifi_inventory", false))
                panel.source = RfEvidence.WIFI;
        }
        draw(false);
        if (b == null && getIntent().getBooleanExtra("mesh_controls", false) && !demo)
            main.post(controls::startLora);
        if (b == null && getIntent().getBooleanExtra("gps_controls",false) && !demo) panel.receiver(true);
        if (b == null && getIntent().getBooleanExtra("record_controls", false) && !demo)
            main.post(controls::androidSession);
    }

    @Override
    protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putString("page", page);
        b.putString("inventory_query", panel.query);
        b.putInt("inventory_page", panel.page);
        b.putString("inventory_source", panel.source);
        b.putString("exportId", exportId);
        b.putString("exportType", exportType);
        b.putString("stage", staged.getName().substring(10));
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        if ("Inventory".equals(page)) draw(true);
        if (!demo) EnvironmentEngine.get(this).attach(this, homeListener);
        main.post(poll);
    }

    @Override
    protected void onPause() {
        visible = false;
        panel.wifiInventory.stop();
        main.removeCallbacks(poll);
        if (!demo) EnvironmentEngine.get(this).detach(this, homeListener);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacks(poll);
        worker.execute(() -> db.close());
        worker.shutdown();
        super.onDestroy();
    }

    private void loadFixture() throws Exception {
        try (InputStream in = new FileInputStream(new File(getFilesDir(), "rf-fixture.json"))) {
            JSONObject j = new JSONObject(RfFeed.read(in));
            if (!"dd-pocket-synthetic-v1".equals(j.optString("schema"))) throw new IOException();
            fixtureClock = j.getLong("at");
            JSONObject docs = j.getJSONObject("files");
            for (Iterator<String> it = docs.keys(); it.hasNext(); ) {
                String k = it.next();
                feed.ingest(k, docs.getJSONObject(k));
            }
            JSONArray events = j.getJSONArray("android");
            for (int i = 0; i < events.length(); i++) db.add(events.getJSONObject(i));
        }
    }

    boolean touching;

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) touching = true;
        try {
            return super.dispatchTouchEvent(event);
        } finally {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)
                touching = false;
        }
    }

    @Override public void onRequestPermissionsResult(int code,String[] perms,int[] grants) {
        super.onRequestPermissionsResult(code,perms,grants);
        if(code==HomeReceiver.LOCATION) HomeReceiver.permission(this);
    }

    void refresh() {
        if (!demo && "Home".equals(page)) panel.refreshHomeSurveys();
        controls.results();
        if (busy) return;
        busy = true;
        String requestedPage = page, term = panel.query, source = panel.source;
        int offset = panel.page, metres = pref.getInt("perimeter", 12);
        worker.execute(
                () -> {
                    try {
                        if (demo) feed.refresh();
                        long t =
                                demo && fixtureClock > 0
                                        ? fixtureClock
                                        : System.currentTimeMillis();
                        JSONObject h =
                                db.receipts()
                                        .put("lora_readable", feed.loraReadable)
                                        .put("wifi_readable", feed.wifiReadable);
                        boolean fieldHome = !demo && requestedPage.equals("Home");
                        List<JSONObject> latest =
                                fieldHome ? Collections.emptyList() : db.latest(0, LIMIT + 1);
                        if (requestedPage.equals("Evidence") || demo) {
                            try (android.database.Cursor c =
                                    db.getReadableDatabase()
                                            .rawQuery(
                                                    "SELECT id FROM snapshot ORDER BY t DESC,rowid DESC LIMIT 1",
                                                    null)) {
                                String head = c.moveToFirst() ? c.getString(0) : "";
                                if (!head.equals(snapshotHead)) {
                                    cachedSnapshots = db.snapshots(25);
                                    snapshotHead = head;
                                }
                            }
                        }
                        List<JSONObject> history = cachedSnapshots;
                        JSONArray inv =
                                requestedPage.equals("Inventory")
                                        ? db.inventory(term, offset, source, t, metres)
                                        : new JSONArray();
                        String perimeter =
                                (requestedPage.equals("Inventory") || requestedPage.equals("Live"))
                                        ? db.perimeterSummary(t, metres)
                                        : "";
                        JSONArray jobs =
                                requestedPage.equals("Evidence")
                                        ? db.exportJobs()
                                        : new JSONArray();
                        boolean cap = latest.size() > LIMIT;
                        if (cap) latest.remove(LIMIT);
                        boolean ok = feed.linked;
                        String status = feed.status;
                        String signature =
                                requestedPage
                                        + term
                                        + source
                                        + offset
                                        + metres
                                        + inv.toString().hashCode()
                                        + jobs.toString().hashCode()
                                        + perimeter
                                        + h.toString().hashCode()
                                        + "/"
                                        + latest.size()
                                        + "/"
                                        + (latest.isEmpty() ? "" : latest.get(0).optString("key"))
                                        + "/"
                                        + (history.isEmpty() ? "" : history.get(0).optString("id"))
                                        + "/"
                                        + status
                                        + "/"
                                        + (t / 10000);
                        runOnUiThread(
                                () -> {
                                    busy = false;
                                    if (isDestroyed() || !visible) return;
                                    if (!page.equals(requestedPage)
                                            || !term.equals(panel.query)
                                            || offset != panel.page
                                            || !source.equals(panel.source)) {
                                        refresh();
                                        return;
                                    }
                                    panel.inventory = inv;
                                    panel.jobs = jobs;
                                    panel.census = perimeter;
                                    boolean updated = !signature.equals(lastContent);
                                    lastContent = signature;
                                    health = h;
                                    linked = ok;
                                    linkStatus = status;
                                    snaps = history;
                                    if (!paused || !page.equals("Live")) {
                                        rows = latest;
                                        clock = t;
                                        displayHealth = h;
                                        clipped = cap;
                                    }
                                    if (updated && !touching && !(paused && page.equals("Live"))) {
                                        if (page.equals("Live")) updateLive();
                                        else if (fieldHome) panel.refreshHomePower();
                                        else draw(true);
                                    }
                                });
                    } catch (Exception failure) {
                        runOnUiThread(
                                () -> {
                                    busy = false;
                                    if (visible)
                                        notice(
                                                "Evidence store unavailable · retained readings may"
                                                        + " be stale.");
                                });
                    }
                });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String next = intent.getStringExtra("section");
        if ("Inventory".equals(next) && intent.getBooleanExtra("ble_inventory", false)) { panel.source=RfEvidence.BLE; panel.page=0; }
        if ("Inventory".equals(next) && intent.getBooleanExtra("wifi_inventory", false)) { panel.source = RfEvidence.WIFI; panel.page = 0; }
        if (LIVE_RETURN_PAGES.contains(next)) go(next);
    }

    void go(String next) {
        if ("Device ID".equals(next) && demo) {
            Toast.makeText(
                            this,
                            "Open Device ID from the live instrument to identify equipment.",
                            Toast.LENGTH_LONG)
                    .show();
            return;
        }
        if ("Device ID".equals(next) || ("Live".equals(next) && !demo)) {
            startActivity(
                    new Intent(this, AwarenessActivity.class)
                            .putExtra("device_id", "Device ID".equals(next)));
            return;
        }
        if (!"Inventory".equals(next)) panel.wifiInventory.stop();
        page = next;
        paused = false;
        message = "";
        draw(false);
        refresh();
    }

    @Override
    public void onBackPressed() {
        if (page.equals("LoRa survey") || page.equals("Radios")) go("Surveys");
        else if (!page.equals("Home")) go("Home");
        else super.onBackPressed();
    }

    void notice(String msg) {
        message = msg;
        if (visible && !isDestroyed()) {
            draw(true);
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
        }
    }

    void draw(boolean keep) {
        int top = keep && ui != null ? ui.scroll.getScrollY() : 0;
        String sub;
        switch (page) {
            case "Home":
                sub = "Portable environmental monitoring";
                break;
            case "Live":
                sub = "Environmental observations";
                break;
            case "Inventory":
                sub = "Search measurements and identity evidence";
                break;
            case "Surveys":
                sub = "Independent collectors and receiver controls";
                break;
            case "LoRa survey":
                sub = "Meshtastic · Android-authorized USB";
                break;
            case "Map":
                sub = "Receiver positions and measured coverage";
                break;
            case "Radios":
                sub = "Collection sources and controls";
                break;
            case "Evidence":
                sub = "Saved surveys, local exports and comparisons";
                break;
            default:
                sub = "Instrument health and integration";
        }
        liveRadar = null;
        ui = new CommandUi(this, page, sub, demo);
        if (!message.isEmpty()) ui.label(ui.body, message, 14, AMBER);
        switch (page) {
            case "Home":
                panel.home();
                break;
            case "Inventory":
                panel.inventory();
                break;
            case "Surveys":
                panel.surveys();
                break;
            case "Live":
                live();
                break;
            case "Radios":
                radios();
                break;
            case "LoRa survey":
                lora();
                break;
            case "Map":
                map();
                break;
            case "Evidence":
                panel.exports();
                history();
                break;
            default:
                system();
        }
        if (top > 0) {
            ScrollView s = ui.scroll;
            s.post(() -> s.scrollTo(0, top));
        }
    }

    String at(long t) {
        return t <= 0
                ? "time unavailable"
                : new java.text.SimpleDateFormat("MMM d, HH:mm:ss", Locale.US).format(new Date(t));
    }

    String age(long t) {
        long diff = (clock - t) / 1000;
        if (t <= 0) return "age unknown";
        if (t > clock) return "clock ahead";
        if (diff >= 86400)
            return new java.text.SimpleDateFormat("MMM d, yyyy", Locale.US).format(new Date(t));
        return diff < 60
                ? diff + " s ago"
                : diff < 3600 ? diff / 60 + " min ago" : diff / 3600 + " h ago";
    }

    static String val(JSONObject o, String key, String fallback) {
        return o == null || o.isNull(key) || o.optString(key).isEmpty()
                ? fallback
                : RfEvidence.bounded(o.optString(key));
    }

    static String num(double x, String unit) {
        return Double.isFinite(x) ? String.format(Locale.US, "%.1f %s", x, unit) : "unavailable";
    }

    String state(String src) {
        return RfEvidence.state(src, displayHealth, rows, clock, demo, linked);
    }

    List<JSONObject> filtered() {
        List<JSONObject> out = new ArrayList<>();
        for (JSONObject e : rows)
            if (filter.equals("All") || filter.equals(e.optString("src"))) out.add(e);
        return out;
    }

    void legacy(String name) {
        if (demo) {
            notice("Training view · operational tools are available in the field build.");
            return;
        }
        startActivity(new Intent(this, DashboardActivity.class).putExtra("page", name));
    }

    void archive() {
        if (demo) {
            notice("Training view · the private report archive is isolated.");
            return;
        }
        startActivity(new Intent(this, BleArchiveActivity.class).putExtra("ble_only", false));
    }

    void dialog(String title, String body) {
        TextView text = new TextView(this);
        text.setText(body);
        text.setTextIsSelectable(true);
        text.setTextColor(TEXT);
        text.setTextSize(15);
        ui.pad(text, 20, 10, 20, 10);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(text);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(scroll)
                .setPositiveButton("Done", null)
                .show();
    }

    void plot(
            LinearLayout parent,
            String mode,
            List<JSONObject> data,
            int height,
            RfPlot.Pick tap,
            boolean motion,
            String description) {
        RfPlot chart = new RfPlot(this, mode, tap);
        parent.addView(chart, new LinearLayout.LayoutParams(-1, ui.dp(height)));
        chart.set(data, clock, motion, paused, density);
        chart.setContentDescription(description);
    }

    void metrics(LinearLayout parent, String... pairs) {
        LinearLayout row = ui.row(parent);
        ui.pad(row, 0, 5, 0, 5);
        for (int i = 0; i < pairs.length; i += 2) {
            LinearLayout cell = ui.col();
            ui.weighted(row, cell);
            ui.mono(cell, pairs[i], 19, TEXT);
            ui.label(cell, pairs[i + 1], 12, DIM);
        }
    }

    void openManagedWifi() {
        if (demo) { notice("Hardware discovery is available in the field view."); return; }
        startActivity(new Intent(this, AwarenessActivity.class).putExtra("wifi_discovery", true));
    }

    private void live() {
        LinearLayout card = ui.card(), top = ui.row(card);
        ui.weighted(top, ui.text("Signal scope", 19, TEXT, true));
        liveState = ui.label(top, "", 11, CYAN);
        if (!demo) ui.button(ui.row(card), "Scan nearby Wi-Fi", CYAN, this::openManagedWifi);
        LinearLayout switches = ui.row(card);
        sourceControl = ui.button(switches, "", CYAN, this::filters);
        pauseControl = ui.button(switches, "", TEXT, () -> {
            paused = !paused;
            updateLive();
            if (!paused) refresh();
        });
        clearFilter = ui.button(ui.row(card), "Show all sources", AMBER, () -> selectFilter("All"));
        liveRadar = new RadarPane(this, db, worker,
                () -> demo && fixtureClock > 0 ? fixtureClock : System.currentTimeMillis(),
                filter, "", density, this::evidence);
        card.addView(liveRadar);
        ui.label(card, "Amber ring · first in 30 s    White tick · labeled or bonded", 12, DIM);
        ui.actions(
                ui.body,
                "Take snapshot",
                this::snapshot,
                "Collection controls",
                () -> go("Radios"));
        liveTail = ui.col();
        ui.body.addView(liveTail);
        updateLive();
    }

    private void selectFilter(String next) {
        filter = next;
        pref.edit().putString("filter", next).apply();
        updateLive();
    }

    private void updateLive() {
        if (liveRadar == null) return;
        List<JSONObject> selected = filtered();
        int[] bands = new int[4];
        int count = 0, samples = 0, newIds = 0, signalCount = 0;
        double sum = 0;
        Set<String> ids = new HashSet<>();
        for (JSONObject e : selected)
            if (RfEvidence.recent(e.optLong("at"), clock, RfEvidence.WINDOW)
                    && RfEvidence.localRf(e)) {
                count++;
                samples += e.optInt("samples");
                try {
                    String proof = RfEvidence.provenance(e, displayHealth.optJSONObject("site"));
                    e.put(
                            "evidence_mark",
                            proof.startsWith("Operator labeled")
                                    || proof.startsWith("Locally bonded"));
                } catch (JSONException ignored) {
                }
                if (ids.add(RfEvidence.addressKey(e))
                        && RfEvidence.recent(e.optLong("first"), clock, RfEvidence.WINDOW))
                    newIds++;
                if (RfEvidence.signal(e.optString("src"), e.optDouble("rssi"))) {
                    double v = e.optDouble("rssi");
                    sum += v;
                    signalCount++;
                    bands[v < -100 ? 0 : v < -80 ? 1 : v < -60 ? 2 : 3]++;
                }
            }
        boolean incoming = demo;
        for (String src : RfEvidence.SOURCES)
            if ((filter.equals("All") || filter.equals(src)) && state(src).equals("Live"))
                incoming = true;
        liveState.setText(paused ? "PAUSED" : demo ? "SIMULATED" : "5 MIN WINDOW");
        sourceControl.setText(filter.equals("All") ? "All sources" : filter);
        clearFilter.setVisibility(filter.equals("All") ? View.GONE : View.VISIBLE);
        pauseControl.setText(paused ? "Resume view" : "Pause view");
        liveRadar.scope(filter, "");
        liveRadar.display(paused, incoming, displayHealth.optJSONObject("site"));
        liveTail.removeAllViews();
        if (filter.equals(RfEvidence.BLE) || filter.equals("All"))
            ui.entry(
                    ui.card(liveTail),
                    "Bluetooth perimeter · " + pref.getInt("perimeter", 12) + " m",
                    panel.census,
                    VIOLET,
                    () -> go("Inventory"));
        ui.section(liveTail, "Recent activity");
        metrics(liveTail, Integer.toString(count), "RF rows in sample",
                Integer.toString(newIds), "New IDs in sample",
                signalCount == 0 ? "—" : String.format(Locale.US, "%.0f", sum / signalCount),
                "Mean dBm / row");
        LinearLayout act = ui.card(liveTail);
        long recent =
                selected.stream()
                        .filter(
                                e ->
                                        RfEvidence.localRf(e)
                                                && RfEvidence.recent(e.optLong("at"), clock, 60000))
                        .count();
        ui.mono(
                act,
                at(clock)
                        + " · "
                        + recent
                        + " observed rows in the last minute · "
                        + samples
                        + " local RF samples / 5 min",
                12,
                DIM);
        plot(
                act,
                "activity",
                selected,
                62,
                null,
                false,
                "RF observation rows per 12.5 second interval in the past five minutes");
        addRows(act, selected, 6);
        ui.section(liveTail, "RSSI distribution");
        LinearLayout distribution = ui.card(liveTail);
        String[] names = {"Below −100", "−100 to <−80", "−80 to <−60", "−60 and above"};
        for (int i = 0; i < bands.length; i++) {
            LinearLayout line = ui.row(distribution);
            ui.weighted(line, ui.text(names[i] + " dBm", 13, DIM, false));
            ProgressBar bar =
                    new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(Math.max(1, signalCount));
            bar.setProgress(bands[i]);
            ui.weighted(line, bar);
            ui.mono(line, "  " + bands[i], 13, TEXT);
        }
        ui.label(distribution, "Local RF rows · 5 minute window · " + at(clock), 12, DIM);
        ui.label(
                act,
                "Recent journal projection · up to 1,000 rows. LoRa feed: latest 96 packets per"
                        + " read. Native Wi-Fi: up to 128 AP rows per dwell.",
                12,
                DIM);
    }

    void filters() {
        String[] choices = {
            "All", RfEvidence.LORA, RfEvidence.NATIVE, RfEvidence.WIFI, RfEvidence.BLE
        };
        new AlertDialog.Builder(this)
                .setTitle("Scope source")
                .setSingleChoiceItems(
                        choices,
                        Arrays.asList(choices).indexOf(filter),
                        (dialog, n) -> {
                            dialog.dismiss();
                            selectFilter(choices[n]);
                        })
                .setNegativeButton("Close", null)
                .show();
    }

    void addRows(LinearLayout c, List<JSONObject> list, int n) {
        int shown = 0;
        for (JSONObject e : list) {
            if (shown >= n) break;
            String src = e.optString("src");
            ui.rule(c);
            ui.entry(
                    c,
                    val(e, "name", e.optString("addr")),
                    src
                            + " · "
                            + e.optString("class")
                            + " · "
                            + num(e.optDouble("rssi"), "dBm")
                            + " · "
                            + age(e.optLong("at")),
                    color(src),
                    () -> evidence(e));
            shown++;
        }
        if (shown == 0)
            ui.label(c, "Awaiting observations. Choose a collector under Radios.", 14, DIM);
    }

    void evidence(JSONObject e) {
        String src = e.optString("src");
        String path = "";
        if (src.equals(RfEvidence.LORA)) {
            int hs = e.optInt("hop_start", -1), hl = e.optInt("hop_limit", -1);
            path =
                    "\nHop evidence  "
                            + (!"fresh".equals(e.optString("class")) || hl < 0 || hs < hl || hs > 7
                                    ? "unknown"
                                    : hs == hl
                                            ? "direct reception (equal counters)"
                                            : (hs - hl) + " relays from hop counters")
                            + "\nSNR  "
                            + num(e.optDouble("snr"), "dB")
                            + "\nDelivered  "
                            + at(e.optLong("received"));
        }
        dialog(
                val(e, "name", "Observation"),
                src
                        + " · "
                        + e.optString("class")
                        + "\n"
                        + e.optString("addr")
                        + "\nMeasured  "
                        + at(e.optLong("at"))
                        + "\nRSSI  "
                        + num(e.optDouble("rssi"), "dBm")
                        + "\nSamples  "
                        + e.optInt("samples")
                        + (e.has("mhz") ? "\nFrequency  " + e.optInt("mhz") + " MHz" : "")
                        + path
                        + "\nFirst in this journal  "
                        + at(e.optLong("first"))
                        + "\n"
                        + RfEvidence.provenance(e, health.optJSONObject("site"))
                        + "\n"
                        + RfEvidence.baseline(e, health.optJSONObject("site")));
    }

    JSONObject loraFeed() {
        return health.optJSONObject("lora-feed");
    }

    JSONObject session() {
        JSONObject f = loraFeed();
        return f == null ? null : f.optJSONObject("session");
    }

    int remaining() {
        JSONObject s = session();
        if (s == null) return 0;
        long end = RfEvidence.ms(s, "started") + s.optInt("seconds") * 1000L;
        return (int) Math.max(0, (end - clock + 999) / 1000);
    }

    void radios() {
        LinearLayout l = ui.card();
        ui.entry(
                l,
                "LoRa / Meshtastic",
                state(RfEvidence.LORA) + " · USB radio, GPS and survey controls",
                GREEN,
                () -> go("LoRa survey"));
        LinearLayout w = ui.card();
        ui.entry(
                w,
                "Native Wi-Fi",
                state(RfEvidence.NATIVE) + " · verified beacon dwell and managed recovery",
                CYAN,
                () -> legacy("Wi-Fi"));
        JSONObject wf = health.optJSONObject("wifi-feed"),
                ch = wf == null ? null : wf.optJSONObject("channels");
        if (ch != null) {
            int verified = 0;
            ArrayList<String> summary = new ArrayList<>();
            for (Iterator<String> it = ch.keys(); it.hasNext(); ) {
                String k = it.next();
                JSONObject c = ch.optJSONObject(k);
                if (c == null) continue;
                boolean ok = c.optString("status").equals("observed");
                if (ok) verified++;
                summary.add(
                        (ok ? "■ " : "□ ")
                                + k
                                + " MHz · "
                                + c.optString("status")
                                + " · "
                                + c.optInt("valid_beacons")
                                + " beacons" + CustomBeaconPlan.timing(c) + " · "
                                + at(RfEvidence.ms(c, "time")));
            }
            final String detail = String.join("\n", summary);
            ui.entry(
                    w,
                    "Frequency coverage",
                    verified + " / " + ch.length() + " reported dwells with valid beacons",
                    TEXT,
                    () -> dialog("Native beacon coverage", detail));
        }
        LinearLayout a = ui.card();
        ui.entry(
                a,
                "Android observations",
                "Bluetooth LE · "
                        + state(RfEvidence.BLE)
                        + "\nAndroid Wi-Fi · "
                        + state(RfEvidence.WIFI),
                VIOLET,
                controls::androidSession);
        ui.actions(
                a,
                controls.activeAndroid() ? "Stop Android session" : "Configure Android session",
                controls::androidSession,
                null,
                null);
        ui.button(ui.row(a), "Scan nearby Wi-Fi", CYAN, this::openManagedWifi);
        ui.section("Independent tools");
        LinearLayout c = ui.card();
        ui.entry(
                c,
                "BLE survey and imports",
                "30 s to 15 min · identification evidence and bonded state",
                VIOLET,
                this::openBleReport);
        ui.rule(c);
        ui.entry(
                c,
                "Advanced Wi-Fi monitor",
                "Beacon surveys · alternate connection and managed Wi-Fi recovery",
                CYAN,
                this::openAdvancedWifi);
        ui.label(
                c,
                "Managed Android Wi-Fi can be unavailable during native monitor dwells. Verified"
                        + " beacons appear after each finished dwell.",
                13,
                DIM);
    }

    void savedResults(String view){
        if(demo){notice("Exit training to open your private results.");return;}
        SavedResultsActivity.open(this,view);
    }

    void openBleReport() {
        if (demo) {
            notice("Training data is isolated.");
            return;
        }
        startActivity(new Intent(this, MainActivity.class));
    }

    void exportAll() {
        if (demo) {
            notice("Exit training to export field results.");
            return;
        }
        SavedResultsActivity.exportAll(this);
    }

    void prepareRootWifi() {
        if (demo) {
            notice("Exit training to check the physical radio.");
            return;
        }
        startActivity(
                new Intent(this, AdvancedWifiActivity.class).putExtra("check_readiness", true));
    }

    void openAdvancedWifi() {
        if (demo) {
            notice("Exit training to use the physical radio.");
            return;
        }
        startActivity(new Intent(this, AdvancedWifiActivity.class));
    }

    void lora() {
        if (!demo)
            ui.actions(ui.body, "Live sweep and camera", () -> MeshWorkspace.open(this), null, null);
        JSONObject s = session(), f = loraFeed();
        String state = state(RfEvidence.LORA), sid = val(s, "id", "");
        LinearLayout c = ui.card();
        ui.mono(
                c,
                "USB / " + state.toUpperCase(Locale.ROOT),
                14,
                state.equals("Disconnected") || state.equals("Wrong radio") ? AMBER : GREEN);
        ui.entry(
                c,
                val(s, "node", "No verified radio"),
                "Firmware "
                        + val(s, "firmware", "unavailable")
                        + " · "
                        + val(s, "antenna", "antenna unset"),
                TEXT,
                null);
        if (s != null) {
            ui.label(
                    c,
                    val(s, "detail", "Receipt available")
                            + " · "
                            + at(RfEvidence.ms(s, "heartbeat")),
                    13,
                    DIM);
            metrics(
                    c,
                    s.optString("packets", "0"),
                    "Packets / survey",
                    s.optString("segments", "0"),
                    "USB segments",
                    s.optInt("seconds") + " s",
                    "Time limit");
            long start = RfEvidence.ms(s, "started"),
                    end = s.isNull("ended") ? clock : RfEvidence.ms(s, "ended");
            ProgressBar bar =
                    new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(Math.max(1, s.optInt("seconds")));
            bar.setProgress((int) Math.max(0, Math.min(bar.getMax(), (end - start) / 1000)));
            c.addView(bar);
            ui.mono(
                    c,
                    at(start)
                            + " · "
                            + val(s, "state", "unknown")
                            + " · "
                            + bar.getProgress()
                            + " s elapsed",
                    12,
                    DIM);
        }
        ui.actions(c, "New survey", controls::startLora, "Receiver map", () -> go("Map"));
        boolean active = s != null && s.isNull("ended");
        if (active) {
            ui.actions(
                    c,
                    s.optString("state").equals("paused") ? "Resume USB" : "Pause USB",
                    () ->
                            panel.receiverAction(
                                    s.optString("state").equals("paused") ? "resume" : "pause", s),
                    "Stop survey",
                    () -> panel.receiverAction("stop", s));
            if (Arrays.asList("awaiting_usb", "disconnected").contains(s.optString("state")))
                ui.actions(
                        c,
                        "Request USB grant",
                        () -> panel.receiverAction("authorize", s),
                        null,
                        null);
        }
        if (f != null && f.optJSONObject("usb_health") != null) {
            JSONObject h = f.optJSONObject("usb_health"),
                    counts = h.optJSONObject("counts"),
                    last = h.optJSONObject("last");
            if (counts != null) {
                metrics(
                        c,
                        Long.toString(counts.optLong("usb_bytes")),
                        "USB bytes",
                        Long.toString(counts.optLong("frames")),
                        "Decoded frames",
                        Long.toString(counts.optLong("packet_fresh")),
                        "Fresh RF packets");
                ui.entry(
                        c,
                        "Receiver diagnostics",
                        "Last frame "
                                + age(last == null ? 0 : RfEvidence.ms(last, "frame"))
                                + " · last fresh RF "
                                + age(last == null ? 0 : RfEvidence.ms(last, "fresh_rf")),
                        GREEN,
                        () -> dialog("USB receive evidence", h.toString()));
            }
        }
        ui.section("Reception history");
        LinearLayout r = ui.card();
        JSONArray packets = f == null ? null : f.optJSONArray("packets");
        Map<String, Integer> counts = new LinkedHashMap<>();
        List<JSONObject> lrows = new ArrayList<>();
        for (int i = 0; packets != null && i < Math.min(96, packets.length()); i++)
            try {
                lrows.add(RfEvidence.packet(packets.getJSONObject(i), sid));
            } catch (JSONException ignored) {
            }
        for (int i = 0; packets != null && i < packets.length(); i++) {
            JSONObject p = packets.optJSONObject(i);
            if (p != null) {
                String k = p.optString("class");
                counts.put(k, counts.getOrDefault(k, 0) + 1);
            }
        }
        ui.label(
                r,
                "Latest "
                        + (packets == null ? 0 : packets.length())
                        + " packet receipts · up to 96",
                13,
                DIM);
        ArrayList<String> labels = new ArrayList<>();
        for (String k :
                new String[] {
                    "fresh",
                    "historical",
                    "local",
                    "mqtt",
                    "undated",
                    "unverified",
                    "clock_uncertain"
                }) if (counts.containsKey(k)) labels.add(k.replace('_', ' ') + " " + counts.get(k));
        ui.mono(
                r,
                labels.isEmpty() ? "Awaiting packet evidence" : String.join("  ·  ", labels),
                13,
                TEXT);
        plot(
                r,
                "snr",
                lrows,
                76,
                null,
                false,
                "Mean SNR per time bin for fresh LoRa reception in the last five minutes");
        plot(
                r,
                "rssi",
                lrows,
                74,
                null,
                false,
                "Mean fresh receiver RSSI in dBm over five minutes");
        ui.label(r, "Fresh receiver RSSI (dBm) and SNR (dB)", 12, DIM);
        ui.label(r, "Mean SNR (dB) · fresh packets per 12.5 s bin", 12, DIM);
        addRows(r, lrows, 3);
        ui.section("GPS and interruptions");
        LinearLayout g = ui.card();
        JSONArray fixes = f == null ? null : f.optJSONArray("fixes");
        JSONObject fix = fixes == null ? null : fixes.optJSONObject(0);
        ui.entry(g, "Receiver GPS", gpsStatus(fix, s), GREEN, () -> go("Map"));
        JSONArray receipts = f == null ? null : f.optJSONArray("receipts");
        for (int i = 0; receipts != null && i < Math.min(4, receipts.length()); i++) {
            JSONObject e = receipts.optJSONObject(i);
            if (e != null)
                ui.label(
                        g,
                        at(RfEvidence.ms(e, "time"))
                                + " · "
                                + val(e, "state", "")
                                + " · "
                                + val(e, "detail", ""),
                        13,
                        DIM);
        }
        ui.actions(g, "Survey exports", () -> go("Evidence"), "Back to radios", () -> go("Radios"));
    }

    String gpsStatus(JSONObject f, JSONObject s) {
        return RfEvidence.validFix(f)
                ? num(f.optDouble("accuracy_m"), "m accuracy")
                        + " · "
                        + age(RfEvidence.ms(f, "time"))
                : s != null && s.optInt("gps") == 1
                        ? "Requested · waiting for a measured fix"
                        : "Off or unavailable";
    }

    void map() {
        JSONObject f = loraFeed(), s = session();
        JSONArray fixes = f == null ? null : f.optJSONArray("fixes");
        List<JSONObject> geo = new ArrayList<>();
        if (fixes != null)
            for (int i = 0; i < fixes.length(); i++) {
                JSONObject p = fixes.optJSONObject(i);
                if (RfEvidence.validFix(p)) geo.add(p);
            }
        int correlated = 0;
        for (JSONObject e : rows) {
            JSONObject fix = e.optJSONObject("fix");
            if (s != null
                    && s.optString("id").equals(e.optString("session"))
                    && RfEvidence.validFix(fix)) {
                try {
                    JSONObject marker = MeshHistory.marker(e);
                    if (marker != null) {
                        geo.add(marker);
                        correlated++;
                    }
                } catch (JSONException ignored) {
                }
            }
        }
        geo.sort((a, b) -> Long.compare(RfEvidence.ms(b, "time"), RfEvidence.ms(a, "time")));
        LinearLayout c = ui.card();
        ui.mono(c, "RECEIVER TRACK   /   GPS", 13, GREEN);
        ui.button(ui.row(c), "Equipment map", CYAN, () -> EquipmentMapActivity.open(this,""));
        ui.label(c, gpsStatus(geo.isEmpty() ? null : geo.get(0), s), 13, DIM);
        plot(
                c,
                "map",
                geo,
                270,
                this::fixDetail,
                false,
                "Local receiver GPS points. Coordinates, accuracy and time are available in the"
                        + " list.");
        ui.label(c, "● GPS fix   ◉ Latest   ◌ Accuracy radius   ◆ RF-correlated fix", 12, DIM);
        metrics(
                c,
                Integer.toString(geo.size() - correlated),
                "GPS fixes",
                Integer.toString(correlated),
                "RF matches");
        ui.label(
                c,
                "Local east/north projection · receiver positions only. Blank areas have untested"
                        + " coverage.",
                13,
                DIM);
        ui.section("Measured positions");
        LinearLayout list = ui.card();
        if (geo.isEmpty())
            ui.entry(
                    list,
                    "No GPS observations",
                    "Enable receiver GPS when starting an authorized LoRa survey.",
                    DIM,
                    () -> go("LoRa survey"));
        for (int i = 0; i < Math.min(8, geo.size()); i++) {
            JSONObject p = geo.get(i);
            ui.entry(
                    list,
                    p.has("signal") ? "RF-correlated receiver fix" : "Receiver fix",
                    at(RfEvidence.ms(p, "time"))
                            + " · "
                            + num(p.optDouble("accuracy_m"), "m accuracy"),
                    p.has("signal") ? AMBER : GREEN,
                    () -> fixDetail(p));
        }
    }

    void fixDetail(JSONObject f) {
        dialog(
                "Receiver position",
                String.format(Locale.US, "%.6f°, %.6f°", f.optDouble("lat"), f.optDouble("lon"))
                        + "\nGPS · "
                        + at(RfEvidence.ms(f, "time"))
                        + "\nAccuracy  "
                        + num(f.optDouble("accuracy_m"), "m")
                        + (f.has("signal")
                                ? "\nReceiver RSSI  " + num(f.optDouble("signal"), "dBm")
                                : ""));
    }

    void snapshot() {
        CheckBox gps = new CheckBox(this);
        gps.setText("Include one fresh receiver GPS fix");
        ui.pad(gps, 18, 6, 12, 6);
        new AlertDialog.Builder(this)
                .setTitle("Save environmental snapshot?")
                .setMessage(
                        "Save the latest five minutes across all sources, including coverage limits"
                                + " and reference evidence. Stored privately on this phone.")
                .setView(gps)
                .setNegativeButton("Cancel", null)
                .setPositiveButton(
                        "Save snapshot",
                        (d, w) -> {
                            final boolean allow = gps.isChecked();
                            final long t =
                                    paused
                                            ? clock
                                            : (demo ? fixtureClock : System.currentTimeMillis());
                            final JSONObject h = paused ? displayHealth : health;
                            final boolean connection = linked;
                            worker.execute(
                                    () -> {
                                        try {
                                            SnapshotCapture.save(
                                                    db, db, h, t, connection, allow, 0);
                                            runOnUiThread(
                                                    () -> {
                                                        if (!isDestroyed()) {
                                                            go("Evidence");
                                                            notice(
                                                                    "Snapshot saved to private"
                                                                            + " history.");
                                                        }
                                                    });
                                        } catch (Exception e) {
                                            runOnUiThread(
                                                    () -> notice("Snapshot could not be saved."));
                                        }
                                    });
                        })
                .show();
    }

    void history() {
        LinearLayout c = ui.card();
        ui.entry(
                c,
                "Saved results",
                "Open a survey, review coverage or export your retained observations",
                CYAN,
                () -> savedResults("all"));
        ui.actions(
                c,
                "PCAP analysis",
                () -> savedResults("pcap"),
                "Site history",
                () -> savedResults("history"));
        ui.actions(
                c,
                "Frozen baselines",
                () -> savedResults("baseline"),
                "Report archive",
                this::archive);
        ui.actions(
                c,
                "Take snapshot",
                this::snapshot,
                "Root Wi-Fi surveys",
                () -> savedResults("beacons"));
        ui.section("Environmental snapshots");
        LinearLayout box = ui.card();
        if (snaps.isEmpty())
            ui.label(box, "No snapshots saved. Capture a measurement window from Live.", 14, DIM);
        for (JSONObject s : snaps) {
            JSONArray obs = s.optJSONArray("observations");
            ui.entry(
                    box,
                    at(s.optLong("at")),
                    (s.optBoolean("simulated") ? "Simulated · " : "")
                            + (s.has("window_totals")
                                    ? s.optJSONObject("window_totals").optLong("rows")
                                    : obs == null ? 0 : obs.length())
                            + " rows · "
                            + (SnapshotCapture.complete(s)
                                    ? s.optLong("measured_identity_count")
                                    : RfLedger.members(s).size())
                            + " local RF identifiers",
                    TEXT,
                    () -> snapshotDetail(s));
            ui.rule(box);
        }
        ui.section("LoRa survey journal");
        LinearLayout surveys = ui.card();
        JSONObject f = loraFeed();
        JSONArray hist = f == null ? null : f.optJSONArray("history");
        if (hist == null || hist.length() == 0)
            ui.entry(
                    surveys,
                    "No survey receipts",
                    "Link the Termux report folder to read finished surveys.",
                    DIM,
                    () -> go("System"));
        for (int i = 0; hist != null && i < hist.length(); i++) {
            JSONObject s = hist.optJSONObject(i);
            if (s == null) continue;
            ui.entry(
                    surveys,
                    val(s, "antenna", "Antenna unset") + " · " + val(s, "state", "unknown"),
                    at(RfEvidence.ms(s, "started"))
                            + " · "
                            + s.optInt("packets")
                            + " packets · "
                            + s.optInt("segments")
                            + " segments",
                    GREEN,
                    () -> surveyDetail(s));
            ui.rule(surveys);
        }
        JSONObject ar = health.optJSONObject("android_history");
        JSONArray runs = ar == null ? null : ar.optJSONArray("runs");
        if (runs != null && runs.length() > 0) {
            ui.section("Android field sessions");
            LinearLayout log = ui.card();
            for (int i = 0; i < runs.length(); i++) {
                JSONObject item = runs.optJSONObject(i);
                String outcome = item.optString("state");
                if (outcome.equals("collecting") && !FieldCaptureService.observing)
                    outcome = "interrupted · end unverified";
                ui.entry(
                        log,
                        item.optString("sources") + " · " + outcome,
                        at(item.optLong("started"))
                                + " · "
                                + item.optInt("seconds")
                                + " s limit · "
                                + (outcome.equals("collecting")
                                        ? "in progress"
                                        : item.optInt("measured")
                                                + " verified rows at close · tap to review"),
                        TEXT,
                        item.optString("state").equals("collecting")
                                ? null
                                : () -> SavedResultsActivity.open(this,"all",item.optString("id")));
            }
        }
        ui.section("References and equipment");
        LinearLayout refs = ui.card();
        ui.entry(
                refs,
                "Station synchronization",
                "Local MeshDeck spool and owner-controlled transfer",
                GREEN,
                () ->
                        dialog(
                                "Station synchronization",
                                "Select a finished LoRa survey and choose MeshDeck export. Pick"
                                    + " local phone storage. That file contains fresh RF metadata"
                                    + " without GPS.\n\n"
                                    + "After you transfer it to your trusted station, run there:\n"
                                    + "meshdeck import-observations FILE --station DD-Pocket\n\n"
                                    + "MeshDeck deduplicates stable observation IDs. Its stations"
                                    + " command shows the receipt. This phone has no Dell"
                                    + " credentials or automatic transfer."));
        ui.entry(
                refs,
                "Frozen Wi-Fi baselines",
                "Held-out comparison and explicit approval",
                CYAN,
                () -> legacy("Baselines"));
        ui.entry(
                refs,
                "Equipment inventory",
                "Operator labels and public identification evidence",
                TEXT,
                () -> legacy("Inventory"));
    }

    void snapshotDetail(JSONObject s) {
        JSONArray obs = s.optJSONArray("observations");
        JSONObject totals = s.optJSONObject("window_totals");
        JSONObject states = s.optJSONObject("sources"),
                bins = s.optJSONObject("signal_bins"),
                coverage = s.optJSONObject("coverage");
        StringBuilder b =
                new StringBuilder(
                        (s.has("environment_sequence") ? "Live sequence " + s.optLong("environment_sequence") + " · " + s.optString("selected_site") + "\n" : "")
                                + at(s.optLong("at"))
                                + " · 5 minutes\n"
                                + (obs == null ? 0 : obs.length())
                                + " observation rows"
                                + (totals == null
                                        ? ""
                                        : " shown · "
                                                + totals.optLong("rows")
                                                + " available · "
                                                + totals.optLong("measured_rows")
                                                + " measured")
                                + (s.optBoolean("clipped")
                                        ? (SnapshotCapture.complete(s)
                                                ? " · detail sampled across receivers"
                                                : " · legacy detail and signal bins limited to 1,000 rows")
                                        : "")
                                + "\n");
        for (String src : RfEvidence.SOURCES)
            b.append("\n")
                    .append(src)
                    .append(" · ")
                    .append(val(states, src, "unavailable"))
                    .append(" · ")
                    .append(bins == null ? "—" : bins.optString(src));
        b.append(
                "\n"
                    + "RSSI row counts in dBm: below −100 / −100 to <−80 / −80 to <−60 / −60 and"
                    + " above.\n");
        JSONObject frequencies =
                coverage == null ? null : coverage.optJSONObject("native_channels");
        b.append("\nNative coverage: ")
                .append(
                        frequencies == null
                                ? "unavailable"
                                : frequencies.length() + " reported channel dwells");
        b.append("\nGPS: ")
                .append(
                        s.has("receiver_fix")
                                ? "one measured receiver fix"
                                : "omitted or no fresh fix");
        Set<String> first = new LinkedHashSet<>();
        JSONArray examples = s.optJSONArray("first_seen_examples");
        if (examples == null) first = RfLedger.firstSeen(s);
        else for (int i = 0; i < examples.length(); i++) first.add(examples.optString(i));
        if (SnapshotCapture.complete(s)) {
            boolean projected = "retained_live_window".equals(s.optString("snapshot_scope"));
            b.append(
                    projected
                            ? "\nScope: retained Live window. Earlier history can expire."
                            : "\nScope: recorded journal, including every eligible row in the interval.");
            if (projected)
                b.append("\nWindow capacity evictions since monitoring began: ")
                        .append(s.optLong("volatile_capacity_evictions"));
        }
        b.append("\nFirst recorded in this window: ")
                .append(s.optLong("first_seen_count", first.size()))
                .append(" scoped identifiers");
        if (!first.isEmpty()) b.append("\n").append(String.join("\n", take(first, 5)));
        b.append("\nFrozen reference: ").append(val(s, "reference", "none selected"));
        Map<String, Integer> refs = new TreeMap<>();
        for (int i = 0; obs != null && i < obs.length(); i++) {
            String r = obs.optJSONObject(i).optString("reference");
            refs.put(r, refs.getOrDefault(r, 0) + 1);
        }
        for (Map.Entry<String, Integer> e : refs.entrySet())
            b.append("\n").append(e.getKey()).append(" · ").append(e.getValue());
        AlertDialog.Builder dlg =
                new AlertDialog.Builder(this)
                        .setTitle("Snapshot evidence")
                        .setMessage(b.toString())
                        .setNegativeButton("Done", null)
                        .setNeutralButton("Local export", (d, w) -> prepareExport("snapshot", s));
        if (snaps.size() > 1) dlg.setPositiveButton("Compare…", (d, w) -> compare(s));
        dlg.show();
    }

    void compare(JSONObject current) {
        List<JSONObject> other = new ArrayList<>();
        for (JSONObject s : snaps)
            if (!s.optString("id").equals(current.optString("id"))) other.add(s);
        String[] names = new String[other.size()];
        for (int i = 0; i < names.length; i++)
            names[i] =
                    at(other.get(i).optLong("at"))
                            + " · "
                            + other.get(i).optString("id").substring(0, 6);
        new AlertDialog.Builder(this)
                .setTitle("Compare selected snapshot against")
                .setItems(
                        names,
                        (d, w) -> {
                            JSONObject ref = other.get(w);
                            worker.execute(
                                    () -> {
                                        try {
                                            Set<String> a = SnapshotCapture.members(db, current),
                                                    b = SnapshotCapture.members(db, ref),
                                                    only = new TreeSet<>(a),
                                                    missing = new TreeSet<>(b);
                                            only.removeAll(b);
                                            missing.removeAll(a);
                                            StringBuilder body =
                                                    new StringBuilder(
                                                            "Selected "
                                                                    + at(current.optLong("at"))
                                                                    + "\nReference "
                                                                    + at(ref.optLong("at"))
                                                                    + "\n");
                                            for (String src : RfEvidence.SOURCES)
                                                body.append("\n")
                                                        .append(src)
                                                        .append(": ")
                                                        .append(
                                                                val(
                                                                        ref.optJSONObject(
                                                                                "sources"),
                                                                        src,
                                                                        "unknown"))
                                                        .append(" → ")
                                                        .append(
                                                                val(
                                                                        current.optJSONObject(
                                                                                "sources"),
                                                                        src,
                                                                        "unknown"));
                                            body.append("\n\nSeen only in selected window: ")
                                                    .append(only.size())
                                                    .append("\n")
                                                    .append(String.join("\n", take(only, 12)));
                                            body.append("\n\nSeen only in comparison window: ")
                                                    .append(missing.size())
                                                    .append("\n")
                                                    .append(String.join("\n", take(missing, 12)));
                                            body.append(
                                                    "\n\n"
                                                            + "A missing observation can reflect sampling or coverage."
                                                            + " Display limited to 12 identifiers per group.");
                                            if ((!SnapshotCapture.complete(ref)
                                                            && ref.optBoolean("clipped"))
                                                    || (!SnapshotCapture.complete(current)
                                                            && current.optBoolean("clipped")))
                                                body.append(
                                                        "\nAn older snapshot contains only sampled membership.");
                                            if ("retained_live_window"
                                                            .equals(ref.optString("snapshot_scope"))
                                                    || "retained_live_window"
                                                            .equals(
                                                                    current.optString(
                                                                            "snapshot_scope")))
                                                body.append(
                                                        "\nA Live snapshot covers the retained projection at save time.");
                                            runOnUiThread(
                                                    () -> {
                                                        if (!isDestroyed())
                                                            dialog(
                                                                    "Snapshot comparison",
                                                                    body.toString());
                                                    });
                                        } catch (RuntimeException error) {
                                            runOnUiThread(
                                                    () -> {
                                                        if (!isDestroyed())
                                                            notice(
                                                                    "Snapshot membership unavailable.");
                                                    });
                                        }
                                    });
                        })
                .show();
    }

    static List<String> take(Set<String> set, int n) {
        List<String> result = new ArrayList<>(set);
        return result.subList(0, Math.min(n, result.size()));
    }

    void surveyDetail(JSONObject s) {
        String info =
                at(RfEvidence.ms(s, "started"))
                        + " · "
                        + val(s, "state", "unknown")
                        + "\nAntenna: "
                        + val(s, "antenna", "unknown")
                        + "\nRadio: "
                        + val(s, "node", "unavailable")
                        + "\nFirmware: "
                        + val(s, "firmware", "unavailable")
                        + "\nVerified USB segments: "
                        + s.optInt("segments")
                        + "\nPacket receipts: "
                        + s.optInt("packets")
                        + "\nGPS selection: "
                        + (s.optInt("gps") == 1 ? "enabled" : "off")
                        + "\n\n"
                        + "The station file contains fresh RF packet measurements. The full local"
                        + " survey can include precise receiver GPS. Transfer to the Dell is a"
                        + " separate operator action.";
        AlertDialog.Builder b =
                new AlertDialog.Builder(this)
                        .setTitle("Survey summary")
                        .setMessage(info)
                        .setNegativeButton("Done", null);
        if (!demo && !s.isNull("ended"))
            b.setPositiveButton("MeshDeck export", (d, w) -> stationOptions(s))
                    .setNeutralButton(
                            "Full local survey",
                            (d, w) ->
                                    panel.export(
                                            s.optString("id"),
                                            s.optBoolean("native") ? "receiver" : "termux"));
        b.show();
    }

    void stationOptions(JSONObject s) {
        CheckBox positions = new CheckBox(this);
        positions.setEnabled(s.optInt("gps") == 1);
        positions.setText(
                "The handset and USB radio traveled together. Include precise receiver fixes paired"
                        + " with fresh RF.");
        ui.pad(positions, 18, 6, 12, 6);
        new AlertDialog.Builder(this)
                .setTitle("Prepare MeshDeck station file")
                .setMessage(
                        "Default export includes verified RF packet metadata. The optional"
                            + " positions below belong to the receiving station. Choose local phone"
                            + " storage.")
                .setView(positions)
                .setNegativeButton("Cancel", null)
                .setPositiveButton(
                        "Prepare file",
                        (d, w) ->
                                prepareExport(positions.isChecked() ? "station-gps" : "station", s))
                .show();
    }

    void system() {
        LinearLayout c = ui.card();
        ui.entry(
                c,
                "Advanced Wi-Fi monitor",
                "Authorized beacons and managed Wi-Fi recovery",
                CYAN,
                this::openAdvancedWifi);

        Intent battery = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int lvl = battery == null ? -1 : battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = battery == null ? 0 : battery.getIntExtra(BatteryManager.EXTRA_SCALE, 0),
                status = battery == null ? 0 : battery.getIntExtra(BatteryManager.EXTRA_STATUS, 0);
        boolean charging =
                status == BatteryManager.BATTERY_STATUS_CHARGING
                        || status == BatteryManager.BATTERY_STATUS_FULL;
        long available = new StatFs(getFilesDir().getPath()).getAvailableBytes();
        File dbfile = getDatabasePath(demo ? "rf-training-v1.db" : "rf-field-v1.db");
        long size =
                dbfile.length()
                        + new File(dbfile + "-wal").length()
                        + new File(dbfile + "-shm").length();
        ui.mono(c, "ANDROID  /  " + at(System.currentTimeMillis()), 12, DIM);
        metrics(
                c,
                lvl < 0 || scale <= 0 ? "—" : Math.round(lvl * 100f / scale) + "%",
                charging ? "Phone · charging" : "Phone · on battery",
                String.format(Locale.US, "%.1f GB", available / 1e9),
                "Free local storage");
        ui.label(
                c,
                String.format(
                        Locale.US,
                        "RF journal: %.1f KiB · USB radio power draw unmeasured.",
                        size / 1024.0),
                13,
                DIM);
        JSONObject radio = loraFeed();
        if (radio != null && radio.has("journal_bytes"))
            ui.label(
                    c,
                    "Termux USB journal: "
                            + num(radio.optLong("journal_bytes") / 1024.0, "KiB")
                            + " · "
                            + at(session() == null ? 0 : RfEvidence.ms(session(), "heartbeat")),
                    13,
                    DIM);
        JSONObject fault = health.optJSONObject("journal_fault");
        if (fault != null)
            ui.label(
                    c,
                    "Journal error · "
                            + at(fault.optLong("at"))
                            + " · "
                            + val(fault, "detail", "write unavailable"),
                    14,
                    RED);
        ui.section("Collector health");
        LinearLayout list = ui.card();
        for (String src : RfEvidence.SOURCES) {
            JSONObject h = health.optJSONObject(src);
            String detail = state(src);
            if (h != null)
                detail +=
                        " · "
                                + at(h.optLong("at"))
                                + (h.optString("detail").isEmpty()
                                        ? ""
                                        : " · " + h.optString("detail"));
            ui.entry(
                    list,
                    src,
                    detail,
                    color(src),
                    () -> go(src.equals(RfEvidence.LORA) ? "LoRa survey" : "Radios"));
            ui.rule(list);
        }
        JSONObject recovery = health.optJSONObject("recovery");
        ui.entry(
                list,
                "Managed Wi-Fi recovery",
                recovery == null
                        ? "Awaiting recovery receipt"
                        : val(recovery, "outcome", "unknown")
                                + " · "
                                + val(recovery, "ended_utc", "time unavailable"),
                recovery != null && "failed".equals(recovery.optString("outcome")) ? RED : TEXT,
                () -> {
                    if (recovery == null) legacy("Wi-Fi");
                    else
                        try {
                            dialog("Managed Wi-Fi recovery", FieldDashboard.summary(recovery));
                        } catch (Exception e) {
                            notice("Recovery receipt unreadable.");
                        }
                });
        ui.section("Local integration");
        LinearLayout local = ui.card();
        ui.entry(
                local,
                "Upstream notices",
                "N0RMA · Ryan Davis · MIT license",
                TEXT,
                () -> {
                    try (InputStream in = getAssets().open("licenses/N0RMA.txt")) {
                        dialog("N0RMA attribution", RfFeed.read(in));
                    } catch (IOException ex) {
                        notice("License asset unavailable.");
                    }
                });
        ui.entry(
                local,
                "Independent Termux USB survey",
                "Optional existing collector · fingerprint-guarded",
                GREEN,
                controls::legacyLora);
        ui.entry(local, "Termux report folder", linkStatus, CYAN, this::link);
        ui.entry(local, "Backend fingerprint", controls.guard(), TEXT, controls::check);
        ui.entry(
                local,
                "Dashboard and CLI tools",
                "Inventory, PCAP reports, BLE archives and operator recovery",
                TEXT,
                () -> legacy("Home"));
        ui.section("Display");
        LinearLayout settings = ui.card();
        ui.entry(
                settings,
                "Scope density",
                density + " identifiers maximum",
                TEXT,
                () -> {
                    int[] v = {16, 36, 72};
                    new AlertDialog.Builder(this)
                            .setTitle("Scope density")
                            .setItems(
                                    new String[] {"Sparse · 16", "Standard · 36", "Dense · 72"},
                                    (d, w) -> {
                                        density = v[w];
                                        pref.edit().putInt("density", density).apply();
                                        draw(true);
                                    })
                            .show();
                });
        ui.label(
                settings,
                "System animation settings control the sweep. Observation history remains readable"
                        + " with motion disabled.",
                13,
                DIM);
    }

    void link() {
        if (demo) {
            notice("The simulated view uses bundled test receipts.");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Link Termux reports")
                .setMessage(
                        "Choose Termux → DD-Pocket-Reports. DD Pocket reads the named field"
                                + " receipts and the survey you explicitly select for export.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton(
                        "Choose folder",
                        (d, w) -> {
                            Intent i =
                                    new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                                            .addFlags(
                                                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                                                            | Intent
                                                                    .FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                            i.putExtra(
                                    DocumentsContract.EXTRA_INITIAL_URI,
                                    DocumentsContract.buildDocumentUri(
                                            RfFeed.AUTH, RfFeed.DIRECTORY));
                            try {
                                startActivityForResult(i, 80);
                            } catch (RuntimeException e) {
                                notice("Android document picker unavailable.");
                            }
                        })
                .show();
    }

    void prepareExport(String type, JSONObject record) {
        if (exportBusy) {
            notice("An export is being prepared.");
            return;
        }
        exportBusy = true;
        exportId = record.optString("id");
        exportType = type;
        final String id = exportId;
        worker.execute(
                () -> {
                    try (FileOutputStream out = new FileOutputStream(staged)) {
                        if (type.equals("snapshot")) SnapshotCapture.export(db, record, out);
                        else {
                            int n =
                                    feed.export(
                                            id,
                                            type.startsWith("station"),
                                            type.equals("station-gps"),
                                            out);
                            if (type.startsWith("station") && n == 0)
                                throw new IOException("No eligible fresh RF records");
                        }
                        runOnUiThread(
                                () -> {
                                    exportBusy = false;
                                    if (isDestroyed()) return;
                                    Intent i =
                                            new Intent(Intent.ACTION_CREATE_DOCUMENT)
                                                    .addCategory(Intent.CATEGORY_OPENABLE)
                                                    .setType("application/octet-stream");
                                    i.putExtra(
                                            Intent.EXTRA_TITLE,
                                            "dd-pocket-"
                                                    + type
                                                    + "-"
                                                    + id
                                                    + (type.equals("snapshot")
                                                            ? ".json"
                                                            : ".jsonl"));
                                    try {
                                        startActivityForResult(i, 81);
                                    } catch (RuntimeException e) {
                                        staged.delete();
                                        notice("Local document picker unavailable.");
                                    }
                                });
                    } catch (Exception e) {
                        staged.delete();
                        runOnUiThread(
                                () -> {
                                    exportBusy = false;
                                    notice(
                                            "Export unavailable · check the sealed local survey and"
                                                    + " eligible records.");
                                });
                    }
                });
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        Uri uri = data == null ? null : data.getData();
        if (result != RESULT_OK || uri == null) {
            if (request == 81) staged.delete();
            return;
        }
        if (request == 87 || request == 88) {
            panel.readReceipt(request, uri);
            return;
        }
        if (request == 86) {
            if (!SurveyExports.allowed(uri)) {
                notice("Choose a local folder on phone storage.");
                return;
            }
            try {
                getContentResolver()
                        .takePersistableUriPermission(
                                uri,
                                Intent.FLAG_GRANT_READ_URI_PERMISSION
                                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                panel.destination(uri.toString());
            } catch (SecurityException e) {
                notice("A persistent read and write grant is required.");
            }
            return;
        }
        if (request == 80) {
            try {
                if (!RfFeed.allowed(uri)) throw new SecurityException();
                getContentResolver()
                        .takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                getSharedPreferences("DashboardActivity", 0)
                        .edit()
                        .putString("termux_report_folder", uri.toString())
                        .apply();
                notice("Termux report folder linked.");
                refresh();
            } catch (RuntimeException e) {
                notice("Choose exactly Termux → DD-Pocket-Reports.");
            }
        } else if (request == 81) {
            if (!"content".equals(uri.getScheme())
                    || !Arrays.asList(
                                    "com.android.externalstorage.documents",
                                    "com.android.providers.downloads.documents")
                            .contains(uri.getAuthority())) {
                staged.delete();
                notice("Choose local phone storage in the document picker.");
                return;
            }
            worker.execute(
                    () -> {
                        boolean ok = false;
                        try (InputStream in = new FileInputStream(staged);
                                OutputStream out =
                                        getContentResolver().openOutputStream(uri, "wt")) {
                            if (out == null) throw new IOException();
                            byte[] b = new byte[8192];
                            int n;
                            while ((n = in.read(b)) != -1) out.write(b, 0, n);
                            out.flush();
                            ok = true;
                        } catch (Exception e) {
                            ok = false;
                        } finally {
                            staged.delete();
                        }
                        boolean success = ok;
                        runOnUiThread(
                                () ->
                                        notice(
                                                success
                                                        ? "Export saved to the selected local file."
                                                        : "Export failed · the selected file may be"
                                                                + " partial."));
                    });
        }
    }
}
