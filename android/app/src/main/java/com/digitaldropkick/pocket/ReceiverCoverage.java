package com.digitaldropkick.pocket;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.util.HashSet;
import java.util.Set;

/** A refreshable one-shot report. Opening it never starts a recorder or requests permission. */
final class ReceiverCoverage {
    private final Activity host;
    private final Context app;
    private final LinearLayout body;
    private final ScrollView scroll;
    private final AlertDialog dialog;
    private final Set<String> expanded = new HashSet<>();

    static void show(Activity host) {
        if (!host.isDestroyed() && !host.isFinishing()) new ReceiverCoverage(host).open();
    }

    private ReceiverCoverage(Activity host) {
        this.host = host;
        app = host.getApplicationContext();
        body = RegistryForms.form(host);
        body.setBackgroundColor(PocketUi.BG);
        scroll = RegistryForms.scroll(host, body);
        dialog = new AlertDialog.Builder(host)
                .setTitle("Receiver coverage")
                .setView(scroll)
                .setNeutralButton("Refresh", null)
                .setPositiveButton("Close", null)
                .create();
    }

    private void open() {
        text("Reading receiver status…", false);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> refresh());
        refresh();
    }

    private boolean visible() {
        return dialog.isShowing() && !host.isFinishing() && !host.isDestroyed();
    }

    private void refresh() {
        Button button = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        button.setEnabled(false);
        boolean demo = BuildConfig.DEBUG && new File(app.getFilesDir(), "rf-fixture.json").isFile();
        EnvironmentState live = !demo && host instanceof AwarenessActivity
                ? EnvironmentEngine.get(app).latest : null;
        new Thread(() -> {
            try {
                ReceiverRuntime snapshot = new ReceiverRuntime(app, live, demo);
                host.runOnUiThread(() -> {
                    if (!visible()) return;
                    int position = scroll.getScrollY();
                    body.removeAllViews();
                    text(snapshot.overview, true);
                    text("Tap a source for details. Quiet periods can occur while listening."
                            + " Refresh reads status only.", false);
                    for (ReceiverEvidence.Card c : snapshot.cards) card(c, snapshot.allowCells);
                    button.setEnabled(true);
                    scroll.post(() -> scroll.scrollTo(0, position));
                });
            } catch (RuntimeException blocked) {
                host.runOnUiThread(() -> {
                    if (!visible()) return;
                    body.removeAllViews();
                    text("Receiver status unavailable. Tap Refresh to retry.", true);
                    button.setEnabled(true);
                });
            }
        }, "receiver-coverage").start();
    }

    private int dp(int value) {
        return Math.round(host.getResources().getDisplayMetrics().density * value);
    }

    private TextView text(String value, boolean heading) {
        TextView label = RegistryForms.text(body, value);
        label.setTextColor(heading ? PocketUi.INK : PocketUi.MUTED);
        if (heading) label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setPadding(0, dp(6), 0, dp(8));
        label.setLineSpacing(0, 1.08f);
        label.setTextIsSelectable(!heading);
        return label;
    }

    private Button action() {
        Button b = new Button(host);
        b.setAllCaps(false);
        b.setSingleLine(false);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setMinHeight(dp(52));
        b.setTextSize(16);
        b.setTextColor(PocketUi.ACCENT);
        b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(PocketUi.PANEL));
        body.addView(b, new LinearLayout.LayoutParams(-1, -2));
        return b;
    }

    private void card(ReceiverEvidence.Card card, boolean allowCells) {
        Button toggle = action();
        TextView detail = text(card.detail, false);
        Button cache = allowCells && "Cell infrastructure".equals(card.title) ? action() : null;
        if (cache != null) {
            cache.setText("Read cached cell counts once");
            cache.setOnClickListener(v -> {
                cache.setEnabled(false);
                new Thread(() -> {
                    String counts = ReceiverRuntime.cachedCells(app);
                    host.runOnUiThread(() -> {
                        if (!visible() || !detail.isAttachedToWindow()) return;
                        detail.setText(card.detail + "\n" + counts);
                        cache.setEnabled(true);
                    });
                }, "receiver-cell-cache").start();
            });
        }
        Runnable redraw = () -> {
            boolean open = expanded.contains(card.title);
            toggle.setText((open ? "−  " : "+  ") + card.title + "\n" + card.summary);
            toggle.setStateDescription(open ? "Expanded" : "Collapsed");
            detail.setVisibility(open ? View.VISIBLE : View.GONE);
            if (cache != null) cache.setVisibility(detail.getVisibility());
        };
        toggle.setOnClickListener(v -> {
            if (!expanded.add(card.title)) expanded.remove(card.title);
            redraw.run();
        });
        redraw.run();
    }
}
