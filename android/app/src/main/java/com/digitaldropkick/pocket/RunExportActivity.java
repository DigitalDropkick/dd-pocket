package com.digitaldropkick.pocket;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.*;

import org.json.*;

import java.io.File;
import java.util.*;
import java.util.concurrent.*;

/** Explicit private subset export, using the existing local survey destination. */
public final class RunExportActivity extends Activity {
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private RfLedger db;
    private PocketUi ui;
    private LinearLayout choices;
    private Spinner run;
    private TextView status;
    private int generation;

    static void open(Activity owner, String folder) {
        owner.startActivity(new Intent(owner, RunExportActivity.class).putExtra("folder", folder));
    }

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        db = new RfLedger(this, false);
        ui = new PocketUi(this, "Saved run export", this::finish);
        ui.info(
                ui.body,
                "Keep original bytes and measurements for future decoders. Only closed runs with a"
                        + " recorded session ID can be selected.");
        LinearLayout selector = RegistryForms.form(this);
        ui.body.addView(selector);
        choices = RegistryForms.form(this);
        ui.body.addView(choices);
        status = ui.info(ui.body, "Finding saved sessions…");
        status.setTextIsSelectable(true);
        String folder = getIntent().getStringExtra("folder");
        io.execute(
                () -> {
                    try {
                        List<RunEvidence> runs =
                                RunEvidence.list(
                                        this,
                                        db.getReadableDatabase(),
                                        folder == null ? "" : folder);
                        runOnUiThread(
                                () -> {
                                    if (isFinishing() || isDestroyed()) return;
                                    if (runs.isEmpty()) {
                                        status.setText(
                                                "No closed runs found here. Let the current run"
                                                    + " finish saving. Older unlinked data remains"
                                                    + " in Complete analysis.");
                                        return;
                                    }
                                    ui.section(selector, "Recording");
                                    run =
                                            ui.options(
                                                    selector,
                                                    "Saved run",
                                                    runs.stream()
                                                            .map(RunEvidence::title)
                                                            .toArray(String[]::new),
                                                    0);
                                    run.setOnItemSelectedListener(
                                            selection(index -> load(runs.get(index))));
                                });
                    } catch (Exception e) {
                        error("Could not read the recording list. Check storage and reopen.");
                    }
                });
    }

    private AdapterView.OnItemSelectedListener selection(java.util.function.IntConsumer listener) {
        return new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> a, View v, int pos, long id) {
                listener.accept(pos);
            }

            @Override
            public void onNothingSelected(AdapterView<?> a) {}
        };
    }

    private void load(RunEvidence item) {
        int token = ++generation;
        choices.removeAllViews();
        status.setText("Checking session membership…");
        io.execute(
                () -> {
                    try {
                        item.load(db.getReadableDatabase());
                        runOnUiThread(
                                () -> {
                                    if (token != generation || isFinishing() || isDestroyed())
                                        return;
                                    show(item);
                                });
                    } catch (Exception e) {
                        runOnUiThread(
                                () -> {
                                    if (token == generation)
                                        status.setText(
                                                "No verified session membership. Use the original"
                                                        + " ZIP or Complete analysis.");
                                });
                    }
                });
    }

    private void show(RunEvidence item) {
        ui.info(
                choices,
                item.title()
                        + "\n"
                        + item.children.size()
                        + (item.children.size() == 1 ? " linked session" : " linked sessions"));
        ui.section(choices, "Source");
        List<String> names = new ArrayList<>();
        names.add(RunEvidence.ALL);
        for (String s : RunEvidence.SOURCES) if (item.sources.contains(s)) names.add(s);
        Spinner source = ui.options(choices, "Recorded source", names.toArray(new String[0]), 0);
        ui.info(
                choices,
                "Includes the selected source and shared recording receipts. A LoRa packet can"
                        + " include a paired receiver fix. Cursors and the original archives stay"
                        + " unchanged.");
        CheckBox privateRows = new CheckBox(this);
        privateRows.setText(
                "Include private originals · names, addresses, payloads and any receiver location");
        choices.addView(privateRows);
        CheckBox nativeFiles = new CheckBox(this);
        nativeFiles.setText("Include original native ZIPs and PCAPs · may contain private traffic");
        choices.addView(nativeFiles);
        Button save = ui.button(choices, "Save private run ZIP", true, () -> {});
        save.setEnabled(false);
        privateRows.setOnCheckedChangeListener((b, v) -> save.setEnabled(v));
        source.setOnItemSelectedListener(
                selection(
                        n -> {
                            if (!source.isAttachedToWindow()) return;
                            boolean nativeAllowed =
                                    item.sources.contains(RfEvidence.NATIVE)
                                            && (n == 0 || RfEvidence.NATIVE.equals(names.get(n)));
                            nativeFiles.setVisibility(nativeAllowed ? View.VISIBLE : View.GONE);
                            if (!nativeAllowed) nativeFiles.setChecked(false);
                        }));
        nativeFiles.setVisibility(
                item.sources.contains(RfEvidence.NATIVE) ? View.VISIBLE : View.GONE);
        String target = SurveyExports.target(this);
        String where =
                SurveyExports.DOWNLOADS.equals(target)
                        ? "Downloads/DDK-Surveys"
                        : "your selected local survey folder";
        status.setText(
                "Destination · "
                        + where
                        + "\nKeep the ZIP private. No upload or sync acknowledgement.");
        save.setOnClickListener(
                v -> {
                    if (!privateRows.isChecked()) return;
                    String chosen = source.getSelectedItem().toString();
                    boolean files =
                            nativeFiles.isChecked()
                                    && (RunEvidence.ALL.equals(chosen)
                                            || RfEvidence.NATIVE.equals(chosen));
                    for (View x : new View[] {run, source, privateRows, nativeFiles, save})
                        x.setEnabled(false);
                    status.setText("Writing " + chosen + " and checking every ZIP member…");
                    ui.scroll.post(() -> ui.scroll.fullScroll(View.FOCUS_DOWN));
                    io.execute(
                            () -> {
                                File temp = null;
                                try {
                                    temp =
                                            File.createTempFile(
                                                    "pocket-run-", ".part", getCacheDir());
                                    JSONObject m = item.write(this, db, temp, chosen, files);
                                    JSONObject scope = m.getJSONObject("run");
                                    String name =
                                            "Pocket-run-"
                                                    + java.time.Instant.now()
                                                            .toString()
                                                            .replace(':', '-')
                                                    + "-"
                                                    + chosen.replace(' ', '-')
                                                    + "-"
                                                    + UUID.randomUUID().toString().substring(0, 8)
                                                    + ".zip";
                                    AnalysisExport.savePeriod(this, temp.toPath(), target, name);
                                    JSONArray problems = scope.getJSONArray("limitations");
                                    String result =
                                            "Run ZIP verified locally · "
                                                    + m.getLong("records_exported")
                                                    + " journal entries\n"
                                                    + where
                                                    + "\n"
                                                    + name
                                                    + "\nNative files · "
                                                    + scope.getInt("native_files")
                                                    + " · Coverage notes · "
                                                    + problems.length()
                                                    + "\n"
                                                    + summary(scope.getJSONObject("capture"))
                                                    + (problems.length() > 0
                                                            ? "\n" + problems.join("\n")
                                                            : "")
                                                    + "\n"
                                                    + "Check run.capture and run.limitations before"
                                                    + " interpreting gaps.";
                                    runOnUiThread(() -> status.setText(result));
                                } catch (Exception problem) {
                                    error(
                                            "Export incomplete. Check storage, folder access and"
                                                + " the original ZIP, then retry. The journal and"
                                                + " sync cursors are unchanged.");
                                } finally {
                                    if (temp != null) temp.delete();
                                    runOnUiThread(
                                            () -> {
                                                for (View x :
                                                        new View[] {
                                                            run, source, privateRows, nativeFiles
                                                        }) x.setEnabled(true);
                                                privateRows.setChecked(false);
                                                nativeFiles.setChecked(false);
                                                ui.scroll.post(
                                                        () ->
                                                                ui.scroll.smoothScrollTo(
                                                                        0, status.getTop()));
                                            });
                                }
                            });
                });
    }

    static String summary(JSONObject t) {
        List<String> details = new ArrayList<>();
        for (Iterator<String> it = t.keys(); it.hasNext(); ) {
            String key = it.next();
            details.add(key.replace('_', ' ') + " · " + t.optLong(key));
        }
        return String.join("\n", details);
    }

    private void error(String text) {
        runOnUiThread(() -> status.setText(text));
    }

    @Override
    protected void onDestroy() {
        generation++;
        io.execute(db::close);
        io.shutdown();
        super.onDestroy();
    }
}
