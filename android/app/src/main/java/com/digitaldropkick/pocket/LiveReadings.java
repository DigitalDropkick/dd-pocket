package com.digitaldropkick.pocket;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.text.DateFormat;
import java.util.*;

/** Read-only view of the same projection as the radar. A tapped row freezes its measured values. */
final class LiveReadings {
    private static final int PAGE = 15;
    private final Activity owner;
    private final LiveDetails details;
    private final TextView summary;
    private final Button filter, previous, next;
    private final List<Button> cells = new ArrayList<>();
    private final List<JSONObject> visible = new ArrayList<>();
    private final DateFormat clock = DateFormat.getTimeInstance(DateFormat.MEDIUM);
    private EnvironmentState state;
    private String source = "All sources";
    private int page;

    LiveReadings(Activity owner, PocketUi ui, LinearLayout body, LiveDetails details) {
        this.details = details;
        this.owner = owner;
        summary = ui.info(body, "Waiting for receiver measurements");
        filter = ui.button(body, source, false, this::chooseSource);
        LinearLayout controls = ui.row();
        body.addView(controls);
        previous =
                ui.action(
                        "Previous",
                        false,
                        () -> {
                            page--;
                            draw();
                        });
        next =
                ui.action(
                        "Next",
                        false,
                        () -> {
                            page++;
                            draw();
                        });
        for (Button b : new Button[] {previous, next})
            controls.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
        for (int i = 0; i < PAGE; i++) {
            final int index = i;
            final JSONObject[] touched = {null};
            Button b =
                    ui.button(
                            body,
                            "",
                            false,
                            () -> {
                                JSONObject selected = touched[0];
                                touched[0] = null;
                                if (selected == null && index < visible.size())
                                    selected = visible.get(index);
                                if (selected != null) inspect(selected);
                            });
            b.setSingleLine(false);
            b.setIncludeFontPadding(true);
            b.setMaxLines(Integer.MAX_VALUE);
            b.setOnTouchListener(
                    (view, e) -> {
                        int action = e.getActionMasked();
                        if (action == android.view.MotionEvent.ACTION_DOWN
                                && index < visible.size()) touched[0] = visible.get(index);
                        else if (action == android.view.MotionEvent.ACTION_CANCEL)
                            touched[0] = null;
                        return false;
                    });
            b.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
            b.setVisibility(View.GONE);
            cells.add(b);
        }
    }

    void show(EnvironmentState s) {
        state = s;
        draw();
    }

    void unavailable(String error) {
        state = null;
        visible.clear();
        for (Button b : cells) b.setVisibility(View.GONE);
        previous.setEnabled(false);
        next.setEnabled(false);
        summary.setText("Current readings unavailable · " + error);
    }

    private void chooseSource() {
        List<String> names = new ArrayList<>();
        names.add("All sources");
        Collections.addAll(names, RfEvidence.SOURCES);
        new AlertDialog.Builder(owner)
                .setTitle("Reading source")
                .setItems(
                        names.toArray(new String[0]),
                        (dialog, which) -> {
                            source = names.get(which);
                            filter.setText(source);
                            page = 0;
                            draw();
                        })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void draw() {
        if (state == null) return;
        List<JSONObject> matches = state.measurements;
        if (!"All sources".equals(source)) {
            matches = new ArrayList<>();
            for (JSONObject row : state.measurements)
                if (source.equals(row.optString("src"))) matches.add(row);
        }
        int pages = Math.max(1, (matches.size() + PAGE - 1) / PAGE);
        page = Math.min(pages - 1, Math.max(0, page));
        previous.setEnabled(page > 0);
        next.setEnabled(page + 1 < pages);
        summary.setText(
                "Sequence "
                        + state.sequence
                        + " · "
                        + matches.size()
                        + " listed · page "
                        + (page + 1)
                        + " of "
                        + pages
                        + "\nLatest measurement for each receiver source and address."
                        + " The five-minute Live window can include temporary and saved readings."
                        + (matches.isEmpty() ? "\nNo measured readings for this selection." : ""));
        visible.clear();
        visible.addAll(
                matches.subList(
                        Math.min(matches.size(), page * PAGE),
                        Math.min(matches.size(), (page + 1) * PAGE)));
        for (int i = 0; i < cells.size(); i++) {
            Button b = cells.get(i);
            if (i >= visible.size()) {
                b.setVisibility(View.GONE);
                continue;
            }
            JSONObject row = visible.get(i);
            String name = RadioLabel.display(row);
            String src = row.optString("src");
            long t = row.optLong("at");
            String label =
                    (name.isEmpty() ? row.optString("addr") : name)
                            + " · "
                            + src
                            + "\n"
                            + (row.has("rssi") ? row.optInt("rssi") + " dBm" : "RSSI unavailable")
                            + " · "
                            + clock.format(new Date(t))
                            + " · "
                            + (RfEvidence.recent(t, state.generated, RfEvidence.freshFor(src))
                                    ? "Fresh at update"
                                    : "Aged at update")
                            + sampleInfo(row);
            if (!label.contentEquals(b.getText())) b.setText(label);
            b.setVisibility(View.VISIBLE);
        }
    }

    static String sampleInfo(JSONObject row) {
        String latest = "\nLatest · " + RadioLabel.retention(row);
        if (!row.has("window_median")) return latest;
        return latest + "\nLive window median " + row.optDouble("window_median")
                + " dBm · n=" + row.optInt("window_rssi_samples", row.optInt("window_samples"));
    }

    private void inspect(JSONObject row) {
        String src = row.optString("src");
        long t = row.optLong("at");
        new AlertDialog.Builder(owner)
                .setTitle("Measured reading")
                .setMessage(
                        src
                                + " · "
                                + row.optString("class") + RadioLabel.details(row)
                                + "\n"
                                + row.optString("addr")
                                + "\nMeasured "
                                + DateFormat.getDateTimeInstance().format(new Date(t))
                                + "\n"
                                + (row.has("rssi")
                                        ? "RSSI " + row.optInt("rssi") + " dBm"
                                        : "RSSI unavailable")
                                + (row.has("mhz")
                                        ? "\nFrequency " + row.optInt("mhz") + " MHz"
                                        : "")
                                + (row.has("snr") ? "\nSNR " + row.optDouble("snr") + " dB" : "")
                                + "\nSelected · " + RadioLabel.retention(row) + "\n"
                                + row.optInt("window_samples")
                                + " rows in the five-minute Live window (all sessions)"
                                + (RfEvidence.LORA.equals(src)
                                        ? "\nSignal values describe the receiving link."
                                        : ""))
                .setNeutralButton(
                        "Evidence fields",
                        (d, w) -> ObservationGuide.show(owner, row))
                .setNegativeButton("Signal details", (d, w) -> details.show(row))
                .setPositiveButton("Close", null)
                .show();
    }
}
