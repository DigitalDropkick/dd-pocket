package com.digitaldropkick.pocket;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.widget.*;
import java.util.concurrent.*;
import java.util.function.*;
import org.json.JSONException;

/** Serialise private review writes. Never block the UI on history or attachment reads. */
abstract class ReviewActivity extends Activity {
    final ExecutorService worker = Executors.newSingleThreadExecutor();
    RfLedger ledger;
    PocketUi ui;
    LinearLayout list;
    int ticket;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ledger = new RfLedger(this,false);
    }

    void page(String title) { ui = new PocketUi(this,title,this::finish); }

    void results() {
        list = ui.column();
        ui.body.addView(list);
    }

    interface Work<T> { T run() throws Exception; }
    interface Save { void run() throws Exception; }

    <T> void load(Work<T> work, Consumer<T> render) {
        int current = ++ticket;
        worker.execute(() -> {
            try {
                T result = work.run();
                runOnUiThread(() -> {
                    if (ticket == current && !isDestroyed() && !isFinishing()) render.accept(result);
                });
            } catch (Exception bad) {
                runOnUiThread(() -> {
                    if (ticket != current || isDestroyed() || isFinishing()) return;
                    list.removeAllViews();
                    ui.info(list,"Review unavailable. Check the saved record and try again.");
                    ui.button(list,"Retry",false,this::refresh);
                });
            }
        });
    }

    abstract void refresh();

    void write(AlertDialog d, Save work) {
        d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
        d.setCancelable(false);
        d.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
        worker.execute(() -> {
            try {
                work.run();
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    d.dismiss();
                    refresh();
                });
            } catch (Exception bad) {
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                    d.setCancelable(true);
                    d.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(true);
                    new AlertDialog.Builder(this).setTitle("Review not saved")
                            .setMessage(bad instanceof JSONException ? bad.getMessage()
                            : "Check available storage and the original evidence, then retry.")
                            .setPositiveButton("OK",null).show();
                });
            }
        });
    }

    CheckBox tick(LinearLayout f, String message) {
        CheckBox box = new CheckBox(this);
        box.setText(message);
        f.addView(box);
        return box;
    }

    void dialog(String title, LinearLayout f, String ok, Consumer<AlertDialog> submit) {
        AlertDialog d = new AlertDialog.Builder(this).setTitle(title)
                .setView(RegistryForms.scroll(this,f)).setNegativeButton("Cancel",null)
                .setPositiveButton(ok,null).create();
        d.setOnShowListener(v -> d.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(b -> submit.accept(d)));
        d.show();
    }

    void confirm(String title, String message, String ok, Save work) {
        LinearLayout form = RegistryForms.form(this);
        RegistryForms.text(form,message);
        dialog(title,form,ok,d -> write(d,work));
    }

    static String value(EditText field) { return field.getText().toString().trim(); }

    @Override protected void onDestroy() {
        ticket++;
        worker.execute(ledger::close);
        worker.shutdown();
        super.onDestroy();
    }
}
