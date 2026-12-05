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
        action = ui.button(parent, "Start baseline", true, this::next);
        render();
    }

    void sample(JSONObject e) throws JSONException {
        if (target == null || RfEvidence.BLE.equals(e.optString("src"))) comparison.sample(e);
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
        if (comparison.running) render();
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
                Comparator.comparing((String k) -> !comparison.candidate(k)).thenComparing(k -> k));
        String[] lines = new String[keys.size()];
        for (int i = 0; i < keys.size(); i++) {
            String key = keys.get(i);
            lines[i] = key + "\n" + comparison.transitions(key);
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
                        "New comparison",
                        (d, w) ->
                                new AlertDialog.Builder(owner)
                                        .setTitle("Start a new comparison?")
                                        .setMessage(
                                                "This clears the three temporary windows. Saved"
                                                        + " assignments remain in the registry.")
                                        .setPositiveButton(
                                                "Start new",
                                                (dd, ww) -> {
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
            String[] parts = key.split("\\|", 2);
            StringBuilder msg = new StringBuilder(proof.getString("pattern")).append("\n");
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
