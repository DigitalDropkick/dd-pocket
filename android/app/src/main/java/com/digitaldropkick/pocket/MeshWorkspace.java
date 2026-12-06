package com.digitaldropkick.pocket;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.os.*;
import android.widget.*;

import org.json.*;

import java.util.*;
import java.util.concurrent.*;

/** A passive reader of native USB and imported mesh evidence. Does not acquire the USB device. */
public final class MeshWorkspace extends Activity {
    static void open(Activity a) {
        a.startActivity(new Intent(a, MeshWorkspace.class));
    }

    private EnvironmentEngine engine;
    private RecordingPanel recordingPanel;
    private final java.util.function.Consumer<EnvironmentState> recorder =
            s -> recordingPanel.update(s);
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean active, busy;
    private int epoch;
    private String historyError = "";
    private final ExecutorService liveIo = Executors.newSingleThreadExecutor();
    private final Runnable sweepChanged = this::onDelivery;
    private boolean liveBusy, liveAgain;
    private long cursor;
    private MeshSweep sweep;
    private MeshSignalChart liveChart;
    private TextView liveStatus, liveReading, liveDeliveries;
    private Button sweepControls;
    private CameraLocator camera;
    private static final int CAMERA = 421;
    private static final String[] WINDOWS = {
        "5 minutes", "30 minutes", "1 hour", "24 hours", "Complete session"
    };
    private static final long[] LENGTHS = {300000, 1800000, 3600000, 86400000, Long.MAX_VALUE};
    private int window, page;
    private String session = "", node = "";
    private PocketUi ui;
    private TextView summary, health, axes;
    private LinearLayout timeline, graph;
    private MeshSignalChart rssi, snr;
    private RfPlot map;
    private MeshLinks links;
    private MeshHistory data;
    private boolean showRoute;
    private List<JSONObject> route = Collections.emptyList();
    private TextView routeStatus;

    @Override
    public void onCreate(Bundle b) {
        super.onCreate(b);
        engine = EnvironmentEngine.get(this);
        if (b != null) {
            window = b.getInt("window");
            page = b.getInt("page");
            session = b.getString("session", "");
            node = b.getString("node", "");
        }
        ui = new PocketUi(this, "LoRa intelligence", this::finish);
        setContentView(ui.root);
        ui.section(ui.body, "Active sweep");
        LinearLayout live = ui.panel(ui.body);
        liveStatus = ui.info(live, "Checking the receiver…");
        liveReading = ui.info(live, "");
        liveReading.setTextSize(20);
        liveDeliveries = ui.info(live, "");
        ui.info(live, "Received link RSSI · dBm · last 5 minutes");
        liveChart = new MeshSignalChart(this, "rssi");
        live.addView(liveChart, -1, ui.dp(80));
        ui.button(live, "Camera overlay", true, this::requestCamera);
        sweepControls =
                ui.button(
                        live,
                        "Start LoRa survey",
                        false,
                        () ->
                                startActivity(
                                        new Intent(this, CommandActivity.class)
                                                .putExtra("mesh_controls", true)));
        recordingPanel = new RecordingPanel(this, ui.body, false);
        ui.section(ui.body, "Packet history");
        LinearLayout controls = ui.panel(ui.body);
        summary = ui.info(controls, "Reading mesh journal…");
        summary.setTextSize(20);
        ui.pair(
                controls,
                "Time window",
                () ->
                        new AlertDialog.Builder(this)
                                .setTitle("Measurement window")
                                .setItems(
                                        WINDOWS,
                                        (d, i) -> {
                                            if (i == 4) sessions();
                                            else {
                                                window = i;
                                                session = "";
                                                changed();
                                            }
                                        })
                                .setNegativeButton("Cancel", null)
                                .show(),
                "Node inventory",
                this::nodes);
        ui.pair(
                controls,
                "All nodes",
                () -> {
                    node = "";
                    changed();
                },
                "USB diagnostics",
                this::diagnostics);
        health = ui.info(controls, "");
        ui.section(ui.body, "Receiving link · packet time");
        axes = ui.info(ui.body, "");
        ui.info(ui.body, "RSSI · dBm");
        rssi = new MeshSignalChart(this, "rssi");
        ui.body.addView(rssi, -1, ui.dp(90));
        ui.info(ui.body, "SNR · dB");
        snr = new MeshSignalChart(this, "snr");
        ui.body.addView(snr, -1, ui.dp(90));
        ui.section(ui.body, "Logical links");
        links = new MeshLinks(this);
        ui.body.addView(links, -1, ui.dp(180));
        graph = ui.column();
        ui.body.addView(graph);
        ui.section(ui.body, "Receiver locations at reception");
        routeStatus = ui.info(ui.body, "Receiver position");
        ui.pair(
                ui.body,
                "GPS route",
                () -> {
                    showRoute = true;
                    reload();
                },
                "Reception markers",
                () -> {
                    showRoute = false;
                    reload();
                });
        map = new RfPlot(this, "map", e -> alert("Receiver fix", e.toString()));
        ui.body.addView(map, -1, ui.dp(175));
        ui.section(ui.body, "Packet timeline");
        ui.pair(
                ui.body,
                "Newer packets",
                () -> {
                    page = Math.max(0, page - 1);
                    reload();
                },
                "Older packets",
                () -> {
                    if (data != null && (page + 1) * MeshHistory.PAGE < data.total) {
                        page++;
                        reload();
                    }
                });
        timeline = ui.column();
        ui.body.addView(timeline);
    }

    @Override
    protected void onStart() {
        super.onStart();
        active = true;
        cursor = MeshPulse.cursor();
        MeshPulse.listen(sweepChanged);
        engine.attach(this, recorder);
        handler.post(tick);
    }

    @Override
    protected void onStop() {
        active = false;
        handler.removeCallbacks(tick);
        MeshPulse.remove(sweepChanged);
        if (camera != null) camera.dismiss();
        engine.detach(this, recorder);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        epoch++;
        io.shutdown();
        liveIo.shutdown();
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putInt("window", window);
        b.putInt("page", page);
        b.putString("session", session);
        b.putString("node", node);
    }

    private final Runnable tick =
            new Runnable() {
                public void run() {
                    if (active) {
                        refreshSweep();
                        refresh();
                        handler.postDelayed(this, 2000);
                    }
                }
            };

    private void onDelivery() {
        if (!active) return;
        for (MeshPulse.Delivery d : MeshPulse.since(cursor)) {
            cursor = d.seq;
            if (camera != null) camera.delivery(d);
        }
        refreshSweep();
    }

    private void refreshSweep() {
        if (!active) return;
        if (liveBusy) {
            liveAgain = true;
            return;
        }
        liveBusy = true;
        liveIo.execute(
                () -> {
                    MeshSweep next = null;
                    String failure = "";
                    try {
                        next = MeshSweep.read(engine.disk, System.currentTimeMillis());
                    } catch (JSONException | android.database.SQLException ex) {
                        failure = "Receiver journal read failed · " + ex.getClass().getSimpleName();
                    }
                    MeshSweep view = next;
                    String error = failure;
                    runOnUiThread(
                            () -> {
                                liveBusy = false;
                                if (!active || isDestroyed()) return;
                                sweep = view;
                                sweepControls.setText(
                                        view == null ? "Start LoRa survey" : "Survey controls");
                                liveStatus.setText(
                                        !error.isEmpty()
                                                ? error
                                                : view == null
                                                        ? "No active LoRa sweep"
                                                        : view.status());
                                liveReading.setText(
                                        view == null
                                                ? "Start a LoRa USB survey from Home."
                                                : view.lastReading());
                                liveDeliveries.setText(
                                        view == null
                                                ? ""
                                                : view.deliverySummary()
                                                        + "\n"
                                                        + view.receiverSummary());
                                liveChart.window(
                                        view == null ? Collections.emptyList() : view.plot,
                                        System.currentTimeMillis());
                                if (camera != null) camera.meshReading(view);
                                if (liveAgain) {
                                    liveAgain = false;
                                    refreshSweep();
                                }
                            });
                });
    }

    private void requestCamera() {
        if (checkSelfPermission(android.Manifest.permission.CAMERA)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {android.Manifest.permission.CAMERA}, CAMERA);
        } else openCamera();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code != CAMERA || isFinishing() || isDestroyed()) return;
        if (results.length > 0
                && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) openCamera();
        else
            alert(
                    "Camera permission",
                    "The live sweep and graph stay available. To use the overlay, allow Camera in"
                        + " DD Pocket app permissions.");
    }

    private void openCamera() {
        if (camera == null) {
            camera = CameraLocator.mesh(this, () -> camera = null);
            camera.meshReading(sweep);
        }
    }

    private void changed() {
        page = 0;
        reload();
    }

    private void reload() {
        epoch++;
        refresh();
    }

    private void refresh() {
        if (busy || !active) return;
        busy = true;
        int ticket = epoch, offset = page * MeshHistory.PAGE;
        String sid = session, n = node;
        boolean needRoute = showRoute;
        long end = System.currentTimeMillis(), from = window == 4 ? 0 : end - LENGTHS[window];
        EnvironmentState state = engine.latest;
        io.execute(
                () -> {
                    MeshHistory result = null;
                    String failure = "";
                    List<JSONObject> receiverRoute = Collections.emptyList();
                    try {
                        result = MeshHistory.read(engine.disk, from, end, sid, n, offset, state);
                        if (needRoute)
                            receiverRoute = MeshHistory.route(engine.disk, from, end, sid, n);
                    } catch (Exception e) {
                        failure = e.getClass().getSimpleName();
                    }
                    MeshHistory out = result;
                    String detail = failure;
                    List<JSONObject> measuredRoute = receiverRoute;
                    runOnUiThread(
                            () -> {
                                busy = false;
                                if (!active || isDestroyed()) return;
                                if (ticket != epoch) {
                                    refresh();
                                    return;
                                }
                                if (out == null) {
                                    summary.setText(
                                            "Mesh journal unavailable · " + detail + " · retrying");
                                    return;
                                }
                                data = out;
                                route = measuredRoute;
                                historyError = detail;
                                render(state, end);
                            });
                });
    }

    private void render(EnvironmentState s, long end) {
        summary.setText(
                WINDOWS[window]
                        + " · "
                        + data.total
                        + " journal packets · "
                        + (node.isEmpty() ? "All nodes" : data.name(node))
                        + "\n"
                        + data.fresh
                        + " fresh received RF");
        health.setText(
                (data.status.isEmpty() ? "No current USB receipt" : data.status)
                        + (s == null ? "" : " · environment sequence " + s.sequence));
        axes.setText(
                data.points.size()
                        + " of "
                        + data.signalTotal
                        + " eligible receiver-link samples plotted · "
                        + data.geoTotal
                        + " correlated fixes. Time increases to the right. Signal on relayed"
                        + " traffic describes the final receiving link.");
        rssi.values(data.points);
        snr.values(data.points);
        routeStatus.setText(
                showRoute && !historyError.isEmpty()
                        ? "GPS route unavailable · " + historyError
                        : showRoute
                                ? route.size()
                                        + " plotted receiver GPS fixes · up to 400 time samples"
                                : data.geoTotal
                                        + " packet(s) with eligible receiver GPS · up to 400"
                                        + " markers");
        map.set(showRoute ? route : data.fixes, end, false, true, MeshHistory.PLOT);
        graph.removeAllViews();
        links.show(data);
        if (data.links.isEmpty()) ui.info(graph, "No qualified direct link in this window.");
        int edges = 0;
        for (Map.Entry<String, Integer> link : data.links.entrySet()) {
            if (edges++ == 8) break;
            ui.info(
                    graph,
                    link.getKey() + " · " + link.getValue() + " packet(s), no hop decrement");
        }
        ui.button(
                graph,
                "All logical relationships",
                false,
                () ->
                        alert(
                                "Logical relationships",
                                data.links.isEmpty()
                                        ? "No direct-link evidence."
                                        : String.join("\n", data.links.keySet())
                                                + "\n"
                                                + "Arrows indicate reception from an origin with"
                                                + " unchanged hop counts. Intermediate relays"
                                                + " remain unresolved."));
        timeline.removeAllViews();
        ui.info(timeline, "Page " + (page + 1) + " · newest first · " + data.classes);
        if (data.page.isEmpty()) ui.info(timeline, "No packet evidence in this selection.");
        for (JSONObject e : data.page)
            ui.tile(
                    timeline,
                    data.name(e.optString("addr").toUpperCase(Locale.ROOT)),
                    java.time.Instant.ofEpochMilli(e.optLong("at"))
                            + " · "
                            + MeshHistory.description(e),
                    () -> packet(e));
    }

    private void packet(JSONObject e) {
        String origin = e.optString("addr").toUpperCase(Locale.ROOT);
        StringBuilder body =
                new StringBuilder("Origin ")
                        .append(data.name(origin))
                        .append("\nReceiver ")
                        .append(e.optString("receiver_node", "Unrecorded"))
                        .append("\n")
                        .append(MeshHistory.description(e))
                        .append("\nPacket ID ")
                        .append(e.optString("packet_id", "unrecorded"))
                        .append(" · hops ")
                        .append(e.optString("hop_start", "?"))
                        .append(" → ")
                        .append(e.optString("hop_limit", "?"))
                        .append("\nRelay hint (one byte) ")
                        .append(e.optString("relay_node", "unavailable"))
                        .append("\nReceiver GPS ")
                        .append(e.optString("gps_reason", "unavailable"))
                        .append("\n")
                        .append(e.optString("provenance", ""));
        new AlertDialog.Builder(this)
                .setTitle("Packet evidence")
                .setMessage(body)
                .setPositiveButton(
                        "Node history",
                        (d, w) -> {
                            node = origin;
                            changed();
                        })
                .setNeutralButton("Evidence fields", (d, w) -> evidenceFields(e))
                .setNegativeButton("Close", null)
                .show();
    }

    private void evidenceFields(JSONObject e) {
        String sid = e.optString("session"), key = e.optString("key");
        if (!sid.matches("[a-f0-9]{32}")
                || !key.startsWith(sid + "/")
                || !key.substring(sid.length() + 1).matches("[0-9]+")) {
            alert("Retained measurement", e.toString());
            return;
        }
        io.execute(
                () -> {
                    String original = null;
                    try (Cursor c =
                            engine.disk
                                    .getReadableDatabase()
                                    .rawQuery(
                                            "SELECT row FROM session_event WHERE sid=? AND seq=?"
                                                + " AND kind='packet'",
                                            new String[] {sid, key.substring(sid.length() + 1)})) {
                        if (c.moveToFirst()) original = c.getString(0);
                    } catch (android.database.SQLException ignored) {
                        // The projected measurement and its raw reference are still available.
                    }
                    String evidence = original;
                    runOnUiThread(
                            () -> {
                                if (!isFinishing() && !isDestroyed())
                                    alert(
                                            evidence == null
                                                    ? "Retained measurement"
                                                    : "Recorded receiver packet",
                                            evidence == null ? e.toString() : evidence);
                            });
                });
    }

    private void nodes() {
        if (data == null) return;
        List<String> ids = new ArrayList<>(data.nodes);
        String[] names = new String[ids.size()];
        for (int i = 0; i < ids.size(); i++)
            names[i] =
                    data.name(ids.get(i))
                            + (data.cachedNodes.contains(ids.get(i))
                                    ? " · cached node record"
                                    : " · packet evidence");
        AlertDialog.Builder d =
                new AlertDialog.Builder(this).setTitle("Node inventory · cached and observed");
        if (ids.isEmpty()) d.setMessage("No cached or recorded nodes.");
        else
            d.setItems(
                    names,
                    (v, i) -> {
                        node = ids.get(i);
                        changed();
                    });
        d.setNegativeButton("Close", null).show();
    }

    private void sessions() {
        io.execute(
                () -> {
                    List<String> keys = new ArrayList<>(), names = new ArrayList<>();
                    try (Cursor c =
                            engine.disk
                                    .getReadableDatabase()
                                    .rawQuery(
                                            "SELECT sid,min(t),count(*) FROM observation WHERE"
                                                + " src='LoRa' AND sid<>'' GROUP BY sid ORDER BY"
                                                + " max(t) DESC",
                                            null)) {
                        while (c.moveToNext()) {
                            keys.add(c.getString(0));
                            names.add(new Date(c.getLong(1)) + " · " + c.getInt(2) + " packets");
                        }
                    }
                    runOnUiThread(
                            () -> {
                                if (isDestroyed()) return;
                                AlertDialog.Builder d =
                                        new AlertDialog.Builder(this)
                                                .setTitle("Complete mesh session");
                                if (keys.isEmpty()) d.setMessage("No retained packet sessions.");
                                else
                                    d.setItems(
                                            names.toArray(new String[0]),
                                            (v, i) -> {
                                                session = keys.get(i);
                                                window = 4;
                                                changed();
                                            });
                                d.setNegativeButton("Close", null).show();
                            });
                });
    }

    private void diagnostics() {
        EnvironmentState state = engine.latest;
        JSONObject h = state == null ? null : state.health.optJSONObject("lora-feed");
        JSONObject session = h == null ? null : h.optJSONObject("session");
        if (session == null && state != null) session = state.health.optJSONObject(RfEvidence.LORA);
        alert(
                "Receiver and USB transport",
                session == null
                        ? "No native receiver receipt. Connect and authorize your radio from"
                                + " Radios."
                        : session.toString()
                                + "\n"
                                + (h == null
                                        ? session.optString("usb_health", "")
                                        : h.optString("usb_health", "")));
    }

    private void alert(String title, String body) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(body)
                .setPositiveButton("Done", null)
                .show();
    }
}
