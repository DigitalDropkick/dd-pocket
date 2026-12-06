package com.digitaldropkick.pocket;

import android.app.*;
import android.content.*;
import android.os.*;
import android.widget.*;

import org.json.*;

final class EnvironmentDiagnostics {
    static void show(Activity a, EnvironmentEngine e, RadarPane radar) {
        LinearLayout pane = RegistryForms.form(a);
        TextView out = new TextView(a);
        out.setTextIsSelectable(true);
        pane.addView(out);
        AlertDialog dialog =
                new AlertDialog.Builder(a)
                        .setTitle("Receiver diagnostics")
                        .setView(RegistryForms.scroll(a, pane))
                        .setPositiveButton("Done", null)
                        .create();
        Handler h = new Handler(Looper.getMainLooper());
        Runnable update =
                new Runnable() {
                    public void run() {
                        EnvironmentState s = e.latest;
                        if (!dialog.isShowing()) return;
                        if (s != null) {
                            StringBuilder b =
                                    new StringBuilder("Sequence ")
                                            .append(s.sequence)
                                            .append(" · ")
                                            .append(java.time.Instant.ofEpochMilli(s.generated))
                                            .append("\nIngestion wait ")
                                            .append(s.queueMs)
                                            .append(" ms · durable catch-up ")
                                            .append(s.ingestMs)
                                            .append(" ms · projection ")
                                            .append(s.projectionMs)
                                            .append(" ms · source poll ")
                                            .append(s.pollMs)
                                            .append(" ms")
                                            .append("\nLatest ingestion-to-window ")
                                            .append(s.lastIngestionLatency)
                                            .append(" ms · pending callbacks ")
                                            .append(s.queuedTemporary)
                                            .append(" · durable row-ID lag ")
                                            .append(s.backlog)
                                            .append(" · capacity evictions ")
                                            .append(s.evictions)
                                            .append(
                                                    "\n"
                                                        + "Frames below are deliveries into"
                                                        + " temporary projection since process"
                                                        + " start. Durable writers have independent"
                                                        + " receipts.");
                            for (String src : RfEvidence.SOURCES) {
                                long[] n = s.stages.get(src);
                                if (n == null) continue;
                                JSONObject receipt = s.health.optJSONObject(src);
                                b.append("\n\n")
                                        .append(src)
                                        .append(" · ")
                                        .append(
                                                receipt == null
                                                        ? "No receipt"
                                                        : receipt.optString("state", "Unavailable"))
                                        .append("\nReceived ")
                                        .append(n[0])
                                        .append(" → accepted ")
                                        .append(n[1])
                                        .append(" → stored in window ")
                                        .append(n[2])
                                        .append(" → projected ")
                                        .append(s.bySource.getOrDefault(src, 0))
                                        .append(" identities → displayed ")
                                        .append(
                                                radar.displayed(src, s.sequence) < 0
                                                        ? "awaiting draw"
                                                        : radar.displayed(src, s.sequence))
                                        .append("\nDuplicate deliveries ")
                                        .append(n[3])
                                        .append(" · rejected ")
                                        .append(n[4])
                                        .append(" · evicted ")
                                        .append(n[5]);
                                JSONObject writer = s.durableWriters.get(src);
                                if (writer != null)
                                    b.append("\nLatest durable session ")
                                            .append(writer.optString("state"))
                                            .append(" · received ")
                                            .append(writer.optLong("received"))
                                            .append(" · stored ")
                                            .append(writer.optLong("inserted"))
                                            .append(" · uncommitted ")
                                            .append(writer.optLong("failed"));
                                if (receipt != null)
                                    b.append("\n")
                                            .append(receipt.optString("detail", ""))
                                            .append(" ")
                                            .append(
                                                    receipt.optLong("at") > 0
                                                            ? java.time.Instant.ofEpochMilli(
                                                                    receipt.optLong("at"))
                                                            : "");
                            }
                            int displayed = radar.displayed(s.sequence);
                            b.append("\n\nDisplayed radar points · ")
                                    .append(
                                            displayed < 0
                                                    ? "awaiting a draw for this sequence"
                                                    : displayed)
                                    .append("\n")
                                    .append(s.gps);
                            if (!s.error.isEmpty())
                                b.append("\nLast processing error · ").append(s.error);
                            out.setText(b.toString());
                        } else out.setText("Waiting for a generation. " + e.diagnosticError());
                        h.postDelayed(this, 700);
                    }
                };
        dialog.setOnDismissListener(w -> h.removeCallbacks(update));
        dialog.show();
        update.run();
    }
}
