package com.digitaldropkick.pocket;

import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.*;

import org.json.*;

import java.util.*;
import java.util.concurrent.Executor;

final class EnrollmentGuide {
    private final AwarenessActivity owner;
    private final RfLedger known;
    private final Executor worker;
    private final Runnable saved;
    private final JSONObject target;
    private final Button action;
    private final TextView status;
    private EnrollmentComparison comparison = new EnrollmentComparison();
    private long deadline;
    private final String slot;
    private final Map<String, Integer> priorCycles = new HashMap<>();
    private final List<Long> cycles = new ArrayList<>();
    private final java.util.ArrayDeque<Integer> signalTrace = new java.util.ArrayDeque<>();
    private final TextView trace;
    private String traceIdentity = "";
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable finish = this::finishPhase;

    private void finishPhase() {
        if (!comparison.running) return;
        long now = System.currentTimeMillis();
        long expected = comparison.phases[comparison.next].start + EnrollmentComparison.MILLIS;
        if (Math.abs(now - expected) > 2000) {
            interrupt();
            status.setText("Clock or collection interruption. Repeat this window.");
            return;
        }
        comparison.finish(Math.max(now, expected));
        render();
    }

    EnrollmentGuide(
            AwarenessActivity owner,
            PocketUi ui,
            LinearLayout parent,
            RfLedger known,
            Executor worker,
            Runnable saved,
            JSONObject target) {
        this.owner = owner;
        String input = owner.getIntent().getStringExtra("easySlot");
        this.slot = input != null && input.matches("[123]") ? input : "";
        this.known = known;
        this.worker = worker;
        this.saved = saved;
        this.target = target;
        ui.section(
                parent,
                target == null
                        ? "Owned equipment enrollment"
                        : target.optString("name") + " · Bluetooth LE");
        status = ui.info(parent, "");
        trace = ui.info(parent, "Select one observed signal for its live dBm history.");
        ui.button(
                parent,
                "Select signal to graph",
                false,
                () -> {
                    List<String> keys = new ArrayList<>(comparison.keys());
                    if (keys.isEmpty()) {
                        RegistryForms.error(owner, "Start a window and wait for an advertisement.");
                        return;
                    }
                    new AlertDialog.Builder(owner)
                            .setTitle("Signal to graph")
                            .setItems(
                                    keys.toArray(new String[0]),
                                    (d, i) -> {
                                        traceIdentity = keys.get(i);
                                        signalTrace.clear();
                                        trace.setText(traceIdentity + " · waiting for next sample");
                                    })
                            .setNegativeButton("Cancel", null)
                            .show();
                });
        action = ui.button(parent, "Start baseline", true, this::next);
        render();
    }

    void sample(JSONObject e) throws JSONException {
        if (target == null || RfEvidence.BLE.equals(e.optString("src"))) comparison.sample(e);
        String src = e.optString("src");
        if (comparison.running
                && !traceIdentity.isEmpty()
                && traceIdentity.equals(
                        AssetRegistry.protocol(src)
                                + "|"
                                + e.optString("addr").toUpperCase(Locale.ROOT))
                && RfEvidence.signal(src, e.optDouble("rssi"))) {
            if (signalTrace.size() == 32) signalTrace.removeFirst();
            signalTrace.addLast(e.optInt("rssi"));
        }
    }

    void interrupt() {
        if (comparison.running) {
            main.removeCallbacks(finish);
            comparison.interrupt();
            render();
            status.setText(
                    "Window interrupted. Repeat it with the same device and handset positions.");
        }
    }

    void tick() {
        if (comparison.running) {
            render();
            if (!signalTrace.isEmpty()) {
                String levels = "▁▂▃▄▅▆▇█";
                StringBuilder bars = new StringBuilder();
                for (int value : signalTrace)
                    bars.append(levels.charAt(Math.max(0, Math.min(7, (value + 100) / 8))));
                trace.setText(
                        traceIdentity
                                + " · "
                                + signalTrace.peekLast()
                                + " dBm\n"
                                + bars
                                + "\nRecent range "
                                + Collections.min(signalTrace)
                                + " to "
                                + Collections.max(signalTrace)
                                + " dBm");
            }
        }
    }

    private void render() {
        int n = comparison.next;
        if (comparison.running) {
            action.setText("Cancel current window");
            status.setText(
                    EnrollmentComparison.PHASES[n]
                            + " · "
                            + Math.max(0, (deadline - SystemClock.elapsedRealtime() + 999) / 1000)
                            + " s remaining · "
                            + comparison.phases[n].rows.size()
                            + " observed identities");
        } else if (n == 3) {
            action.setText("Review changes");
            status.setText(
                    comparison.keys().stream().filter(comparison::candidate).count()
                            + " on/off/on candidates · "
                            + comparison.keys().size()
                            + " exact identities across three windows. Select an identity to review"
                            + " its evidence.");
        } else {
            String[] instructions = {
                "Leave the owned device on. Keep the handset in place for 30 seconds.",
                "Power off only the owned device and wait for shutdown. Keep the handset in the"
                        + " same place.",
                "Power the same device back on and wait for it to finish starting."
            };
            action.setText(
                    new String[] {
                                "Capture baseline · 30 s",
                                "Capture powered-off window · 30 s",
                                "Capture powered-on window · 30 s"
                            }
                            [n]);
            if (!slot.isEmpty()) {
                instructions =
                        new String[] {
                            "Use the existing pairing on slot "
                                    + slot
                                    + ". Wake the accessory once.",
                            "Switch the accessory to a different existing slot. Keep the receiver"
                                + " still.",
                            "Return to slot " + slot + " and wake the accessory once."
                        };
                action.setText(
                        new String[] {
                                    "Capture selected slot · 30 s",
                                    "Capture alternate slot · 30 s",
                                    "Confirm selected slot · 30 s"
                                }
                                [n]);
            }
            status.setText("Step " + (n + 1) + " of 3 · " + instructions[n]);
        }
    }

    private void next() {
        if (comparison.running) {
            interrupt();
            return;
        }
        if (comparison.next == 3) {
            review();
            return;
        }
        comparison.start(System.currentTimeMillis());
        deadline = SystemClock.elapsedRealtime() + EnrollmentComparison.MILLIS;
        main.postDelayed(finish, EnrollmentComparison.MILLIS);
        render();
    }

    private void review() {
        List<String> keys = new ArrayList<>(comparison.keys());
        keys.sort(
                Comparator.<String>comparingInt(
                                k ->
                                        comparison.candidate(k)
                                                ? 1 + priorCycles.getOrDefault(k, 0)
                                                : 0)
                        .reversed()
                        .thenComparing(k -> k));
        String[] lines = new String[keys.size()];
        for (int i = 0; i < keys.size(); i++) {
            String key = keys.get(i);
            lines[i] =
                    key
                            + "\n"
                            + (!slot.isEmpty() && comparison.candidate(key)
                                    ? "Matched controlled slot change"
                                    : comparison.transitions(key))
                            + " · prior matching cycles "
                            + priorCycles.getOrDefault(key, 0);
        }
        AlertDialog.Builder menu =
                new AlertDialog.Builder(owner).setTitle("Power-cycle comparison");
        if (keys.isEmpty())
            menu.setMessage(
                    "No measured identities. Check scanner health and repeat with observable owned"
                            + " equipment.");
        else menu.setItems(lines, (d, i) -> show(keys.get(i)));
        menu.setPositiveButton("Done", null)
                .setNeutralButton(
                        "Repeat cycle",
                        (d, w) ->
                                new AlertDialog.Builder(owner)
                                        .setTitle("Start a new comparison?")
                                        .setMessage(
                                                "The next measured cycle keeps a tally of exact"
                                                        + " candidates from earlier cycles in this"
                                                        + " enrollment.")
                                        .setPositiveButton(
                                                "Start new",
                                                (dd, ww) -> {
                                                    for (String k : comparison.keys())
                                                        if (comparison.candidate(k))
                                                            priorCycles.merge(k, 1, Integer::sum);
                                                    cycles.add(comparison.phases[2].end);
                                                    comparison = new EnrollmentComparison();
                                                    render();
                                                })
                                        .setNegativeButton("Cancel", null)
                                        .show())
                .show();
    }

    private void assign(String protocol, String address, JSONObject proof) {
        if (target == null)
            RegistryForms.assign(owner, known, worker, protocol, address, proof, saved);
        else RegistryForms.form(owner, known, worker, target, protocol, address, proof, saved);
    }

    private void show(String key) {
        try {
            JSONObject proof = comparison.evidence(key);
            proof.put("prior_matching_cycles", priorCycles.getOrDefault(key, 0))
                    .put("prior_cycle_ends", new JSONArray(cycles));
            String support = comparison.support(key, priorCycles.getOrDefault(key, 0));
            proof.put("control_evidence", support);
            if (!slot.isEmpty()) proof.put("control", "owner Easy-Switch slot").put("slot", slot);
            String[] parts = key.split("\\|", 2);
            StringBuilder msg =
                    new StringBuilder(
                                    slot.isEmpty()
                                            ? proof.getString("pattern")
                                            : "Controlled slot " + slot + " comparison")
                            .append("\n")
                            .append(support)
                            .append(" · prior corroborated cycles ")
                            .append(priorCycles.getOrDefault(key, 0))
                            .append("\n");
            for (int i = 0; i < 3; i++) {
                EnrollmentComparison.Phase p = comparison.phases[i];
                JSONObject row = p.rows.get(key);
                msg.append("\n")
                        .append(EnrollmentComparison.PHASES[i])
                        .append(" · ")
                        .append(row == null ? 0 : row.optInt("samples"))
                        .append(" samples · ")
                        .append(p.counts.getOrDefault(parts[0], 0))
                        .append(" total ")
                        .append(parts[0])
                        .append(" observations");
                if (row != null
                        && (row.getJSONObject("companies").length() > 0
                                || row.getJSONObject("services").length() > 0))
                    msg.append("\nCompany IDs ")
                            .append(row.getJSONObject("companies"))
                            .append(" · services ")
                            .append(row.getJSONObject("services"));
            }
            msg.append("\n\nSame-radio comparison identities in all windows · ")
                    .append(proof.getInt("same_protocol_controls"))
                    .append(proof.getBoolean("coverage_limited") ? " · coverage limited" : "")
                    .append(
                            proof.optBoolean("sparse_on_observations")
                                    ? "\n"
                                            + "Sparse on-window observations: repeated measurements"
                                            + " across 3 seconds were missing."
                                    : "")
                    .append(
                            "\n"
                                + "A missing advertisement can result from scan coverage or address"
                                + " rotation.\n")
                    .append(AssetRegistry.scope(parts[0], parts[1]));
            new AlertDialog.Builder(owner)
                    .setTitle(parts[1])
                    .setMessage(msg.toString())
                    .setPositiveButton(
                            "Assign to owned asset", (d, w) -> assign(parts[0], parts[1], proof))
                    .setNegativeButton("Back", (d, w) -> review())
                    .show();
        } catch (Exception failure) {
            RegistryForms.error(owner, "Comparison evidence unavailable.");
        }
    }
}
