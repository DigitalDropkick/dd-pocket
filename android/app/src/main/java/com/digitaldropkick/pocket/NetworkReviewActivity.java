package com.digitaldropkick.pocket;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

/** Private, operator-imported reports. No radio permissions or network requests. */
public final class NetworkReviewActivity extends Activity {
    static void forRadio(Activity a,JSONObject r) {
        if (!WifiRoles.accessPoint(r))return;
        a.startActivity(new Intent(a,NetworkReviewActivity.class)
                .putExtra("bssid",r.optString("addr")).putExtra("band",SignalTrend.band(r)));
    }

    private PocketUi ui;
    private Path folder, selected;
    private RfLedger ledger;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private int generation;
    private Bundle filters = new Bundle();
    private ObservationList observations;

    @Override
    public void onCreate(Bundle saved) {
        super.onCreate(saved);
        ledger = new RfLedger(this, false);
        folder = getFilesDir().toPath().resolve("network-reviews");
        if (saved != null && saved.getString("selected", "").matches("[a-f0-9]{64}\\.json")) {
            selected = folder.resolve(saved.getString("selected"));
            if (saved.getBundle("filters") != null) filters = saved.getBundle("filters");
        }
        if (selected != null) show(selected);
        else library();
    }

    private void display(int ticket, Runnable task) {
        runOnUiThread(
                () -> {
                    if (!isFinishing() && !isDestroyed() && generation == ticket) task.run();
                });
    }

    private List<Path> files() throws Exception {
        List<Path> paths = new ArrayList<>();
        if (Files.isDirectory(folder))
            try (Stream<Path> s = Files.list(folder)) {
                s.filter(p -> p.getFileName().toString().matches("[a-f0-9]{64}\\.json"))
                        .forEach(paths::add);
            }
        paths.sort(
                Comparator.comparingLong((Path p) -> p.toFile().lastModified())
                        .reversed()
                        .thenComparing(Path::toString));
        return paths;
    }

    private JSONObject read(Path p) throws Exception {
        try (InputStream in = Files.newInputStream(p)) {
            return DashboardActivity.readObject(in);
        }
    }

    private JSONObject previous(JSONObject current) throws Exception {
        Instant at = NetworkReports.captured(current), best = null;
        JSONObject choice = null;
        boolean tie = false;
        for (Path p : files()) {
            JSONObject d = read(p);
            if (!NetworkReports.sameScope(current, d) || !d.optBoolean("complete")) continue;
            Instant when = NetworkReports.captured(d);
            if (!when.isBefore(at)) continue;
            if (best == null || when.isAfter(best)) {
                best = when;
                choice = d;
                tie = false;
            } else if (when.equals(best)) tie = true;
        }
        return tie ? null : choice;
    }

    private ReportModel model(JSONObject d) throws Exception {
        if (NetworkReports.AP.equals(d.optString("schema")))
            return NetworkReports.snapshot(
                    d, AssetRegistry.bundle(ledger.getReadableDatabase()), previous(d));
        return NetworkReports.wifi(d);
    }

    private void library() {
        final int ticket = ++generation;
        selected = null;
        observations = null;
        filters = new Bundle();
        String radio=getIntent().getStringExtra("bssid");
        final boolean specific=WifiRoles.unicast(radio);
        ui = new PocketUi(this, specific?"AP client evidence":"Network evidence", this::finish);
        if (specific) ui.info(ui.body,radio+" · "+getIntent().getStringExtra("band")
                +"\nOnly dated lists from an authorized AP explicitly naming this BSSID appear here."
                +" Compare the site and date. A beacon, shared name, DHCP lease or nearby device cannot establish membership."
                +" Each association applies at the listed time. An empty list says nothing about the current network.");
        ui.button(ui.body, "Record AP client list", true, this::manual);
        ui.button(
                ui.body,
                "Import local AP list or Wi-Fi review",
                false,
                () -> {
                    Intent intent =
                            new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                    .addCategory(Intent.CATEGORY_OPENABLE)
                                    .setType("application/json")
                                    .putExtra(Intent.EXTRA_LOCAL_ONLY, true);
                    try {
                        startActivityForResult(intent, 1);
                    } catch (RuntimeException e) {
                        RegistryForms.error(this, "Local document picker unavailable.");
                    }
                });
        ui.section(ui.body, "Saved network evidence");
        TextView status = ui.info(ui.body, "Opening local records…");
        worker.execute(
                () -> {
                    try {
                        List<Path> paths = new ArrayList<>();
                        List<String> titles = new ArrayList<>();
                        int omitted=0;
                        for (Path path : files()) {
                            JSONObject d;
                            try {
                                if(specific) {
                                    if(!Files.isRegularFile(path,java.nio.file.LinkOption.NOFOLLOW_LINKS)
                                            || Files.size(path)>1024*1024)throw new java.io.IOException();
                                    byte[] bytes=Files.readAllBytes(path);
                                    if(!path.getFileName().toString().equals(SurveyExports.hex(
                                            java.security.MessageDigest.getInstance("SHA-256").digest(bytes))+".json"))
                                        throw new java.io.IOException();
                                    d=new JSONObject(new String(bytes,java.nio.charset.StandardCharsets.UTF_8));
                                    String line=NetworkReports.associatedSummary(d,radio,
                                            getIntent().getStringExtra("band"),System.currentTimeMillis());
                                    if(line.isEmpty())continue;
                                    paths.add(path);titles.add(line);
                                    continue;
                                }
                                d=read(path);
                            }catch(Exception bad){omitted++;continue;}
                            paths.add(path);
                            titles.add(
                                    NetworkReports.AP.equals(d.optString("schema"))
                                            ? d.optString("ap")
                                                    + " · "
                                                    + ReportModel.timestamp(
                                                            d.optString("observed_at"))
                                            : "Wi-Fi signal review · " + d.optString("site"));
                        }
                        final int ignored=omitted;
                        display(
                                ticket,
                                () -> {
                                    status.setText((paths.isEmpty()
                                            ? (specific ? "No matching dated list. Client membership unknown."
                                                : "No saved AP lists or Wi-Fi signal reviews.")
                                            : paths.size() + " saved records")
                                            +(ignored>0?" · "+ignored+" could not be verified":""));
                                    for (int i = 0; i < paths.size(); i++) {
                                        Path path = paths.get(i);
                                        ui.button(ui.body, titles.get(i), false, () -> show(path));
                                    }
                                });
                    } catch (Exception err) {
                        display(ticket, () -> status.setText("Could not read the local records."));
                    }
                });
    }

    private void show(Path path) {
        final int ticket = ++generation;
        selected = path;
        ui = new PocketUi(this, "Network evidence", this::library);
        TextView caption = ui.info(ui.body, "Comparing the saved evidence…");
        worker.execute(
                () -> {
                    try {
                        ReportModel result = model(read(path));
                        display(
                                ticket,
                                () -> {
                                    ui.title.setText(result.title);
                                    caption.setText(result.subtitle);
                                    ui.info(ui.panel(ui.body), result.note);
                                    observations =
                                            new ObservationList(ui, ui.body, result.rows, filters);
                                    ui.scroll.post(
                                            () -> ui.scroll.scrollTo(0, filters.getInt("scroll")));
                                });
                    } catch (Exception err) {
                        display(
                                ticket,
                                () -> caption.setText("This saved record could not be compared."));
                    }
                });
    }

    private Path save(JSONObject input) throws Exception {
        model(input); // Validate before committing any evidence.
        byte[] bytes = input.toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > 1024 * 1024)
            throw new IllegalArgumentException("Maximum report size is 1 MiB");
        StringBuilder hash = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes))
            hash.append(String.format(Locale.ROOT, "%02x", b & 255));
        Files.createDirectories(folder);
        Path path = folder.resolve(hash + ".json");
        if (!Files.exists(path)) BleArchive.writeAtomic(path, bytes);
        return path;
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != 1 || result != RESULT_OK || data == null || data.getData() == null) return;
        final int ticket = generation;
        worker.execute(
                () -> {
                    try (InputStream in = getContentResolver().openInputStream(data.getData())) {
                        if (in == null) throw new IllegalArgumentException();
                        Path path = save(DashboardActivity.readObject(in));
                        display(ticket, () -> show(path));
                    } catch (Exception err) {
                        display(
                                ticket,
                                () ->
                                        RegistryForms.error(
                                                this,
                                                "Import failed. Check the report format, coverage"
                                                    + " and timestamps."));
                    }
                });
    }

    private void manual() {
        LinearLayout form = RegistryForms.form(this);
        EditText site = RegistryForms.input(form, "Site", ""),
                ap = RegistryForms.input(form, "Access point", ""),
                ssid = RegistryForms.input(form, "SSID scope (optional)", "");
        RegistryForms.text(form,"Only enter a BSSID if your authorized client list identifies one specific radio."
                +" Leave it blank for a whole router or site. A network name alone is insufficient.");
        EditText bssid=RegistryForms.input(form,"Exact BSSID from AP list (optional)","");
        EditText at =
                RegistryForms.input(
                        form,
                        "Observation time with timezone",
                        OffsetDateTime.now().withNano(0).toString());
        RegistryForms.text(
                form,
                "One row per client. Enter MAC, state, optional band, IP and AP-measured RSSI in dBm. States are"
                    + " associated, wired, dhcp, offline and unknown. Only associated clients can have AP RSSI.");
        EditText rows = new EditText(this);
        rows.setHint("Client rows");
        rows.setContentDescription("Client rows");
        rows.setMinLines(3);
        rows.setGravity(android.view.Gravity.TOP);
        rows.setInputType(
                android.text.InputType.TYPE_CLASS_TEXT
                        | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        form.addView(rows, new LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT));
        CheckBox full = new CheckBox(this);
        full.setText("All client rows in this AP scope were captured");
        form.addView(full);
        AlertDialog dialog =
                new AlertDialog.Builder(this)
                        .setTitle("Record AP client list")
                        .setView(RegistryForms.scroll(this, form))
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Save snapshot", null)
                        .create();
        dialog.setOnShowListener(
                ignored ->
                        dialog.getButton(-1)
                                .setOnClickListener(
                                        v -> {
                                            try {
                                                JSONObject input =
                                                        NetworkReports.manual(
                                                                site.getText().toString(),
                                                                ap.getText().toString(),
                                                                ssid.getText().toString(),
                                                                at.getText().toString(),
                                                                full.isChecked(),
                                                                rows.getText().toString());
                                                String radio=bssid.getText().toString().trim();
                                                if(!radio.isEmpty())input.put("bssid",radio.toUpperCase(Locale.ROOT));
                                                NetworkReports.snapshotRows(input);
                                                dialog.getButton(-1).setEnabled(false);
                                                final int ticket = generation;
                                                worker.execute(
                                                        () -> {
                                                            try {
                                                                Path path = save(input);
                                                                display(
                                                                        ticket,
                                                                        () -> {
                                                                            dialog.dismiss();
                                                                            show(path);
                                                                        });
                                                            } catch (Exception err) {
                                                                display(
                                                                        ticket,
                                                                        () -> {
                                                                            dialog.getButton(-1)
                                                                                    .setEnabled(
                                                                                            true);
                                                                            RegistryForms.error(
                                                                                    this,
                                                                                    "Snapshot could"
                                                                                        + " not be"
                                                                                        + " saved.");
                                                                        });
                                                            }
                                                        });
                                            } catch (Exception err) {
                                                RegistryForms.error(
                                                        this,
                                                        err.getMessage() == null
                                                                ? "Check the snapshot fields."
                                                                : err.getMessage());
                                            }
                                        }));
        dialog.show();
    }

    @Override
    public void onBackPressed() {
        if (selected != null) library();
        else super.onBackPressed();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (selected != null) {
            out.putString("selected", selected.getFileName().toString());
            if (observations != null) observations.save(filters);
            filters.putInt("scroll", ui.scroll.getScrollY());
            out.putBundle("filters", filters);
        }
    }

    @Override
    protected void onDestroy() {
        generation++;
        worker.execute(ledger::close);
        worker.shutdown();
        super.onDestroy();
    }
}
