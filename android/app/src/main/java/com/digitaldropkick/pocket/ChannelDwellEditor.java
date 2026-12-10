package com.digitaldropkick.pocket;

import android.app.AlertDialog;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.widget.*;
import java.util.function.Consumer;

/** Reviewable custom timing for a single supervised Home survey. */
final class ChannelDwellEditor implements TextWatcher {
    private final EditText[] rows = new EditText[CustomBeaconPlan.MHZ.length];
    private final TextView summary;
    private CustomBeaconPlan plan;
    private boolean filling;

    ChannelDwellEditor(android.app.Activity a, String previous, Consumer<CustomBeaconPlan> review) {
        LinearLayout form = RegistryForms.form(a);
        RegistryForms.text(form, "Enter 5–900 seconds per selected channel, up to 120 minutes total. Use 0 to skip. Apply 0 to all to start with an empty selection.");
        EditText all = number(form, "Seconds for all channels", "180");
        Button apply = new Button(a);
        apply.setText("Apply to all channels");
        form.addView(apply);
        summary = RegistryForms.text(form, "");
        summary.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        CustomBeaconPlan last;
        try { last = CustomBeaconPlan.parse(previous); }
        catch (IllegalArgumentException invalid) { last = CustomBeaconPlan.parse(CustomBeaconPlan.DEFAULT); }
        for (int i = 0; i < rows.length; i++)
            rows[i] = number(form, CustomBeaconPlan.channel(i), Integer.toString(last.seconds[i]));
        for (EditText row : rows) row.addTextChangedListener(this);
        update();
        apply.setOnClickListener(v -> apply(all, 0, rows.length));
        for (int band=0;band<2;band++) {
            final int first=band==0?0:4, end=band==0?4:rows.length;
            Button bandButton=new Button(a);
            bandButton.setText(band==0?"Apply to 2.4 GHz only":"Apply to 5 GHz only");
            form.addView(bandButton,form.indexOfChild(summary));
            bandButton.setOnClickListener(v -> apply(all,first,end));
        }
        AlertDialog dialog = new AlertDialog.Builder(a).setTitle("Custom channel listening time")
                .setView(RegistryForms.scroll(a, form)).setNegativeButton("Cancel", null)
                .setPositiveButton("Review sweep", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (plan == null) { android.widget.Toast.makeText(a,summary.getText(),android.widget.Toast.LENGTH_LONG).show(); return; }
            dialog.dismiss();
            review.accept(plan);
        }));
        dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        dialog.show();
    }

    private void apply(EditText input,int first,int end) {
        String value=input.getText().toString();
        if (!value.equals("0") && (!value.matches("[1-9][0-9]{0,2}") || Integer.parseInt(value)<5 || Integer.parseInt(value)>900)) {
            input.setError("Enter 5–900 seconds, or 0 to skip.");return;
        }
        filling=true;
        for(int i=first;i<end;i++)rows[i].setText(value);
        filling=false;update();
    }

    private static EditText number(LinearLayout form, String label, String value) {
        TextView title = RegistryForms.text(form, label);
        EditText field = RegistryForms.input(form, label, value);
        field.setId(android.view.View.generateViewId());
        title.setLabelFor(field.getId());
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setSingleLine();
        field.setSelectAllOnFocus(true);
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        field.setContentDescription(label);
        return field;
    }

    private void update() {
        String[] values = new String[rows.length];
        for (int i = 0; i < rows.length; i++) values[i] = rows[i].getText().toString();
        try {
            plan = new CustomBeaconPlan(values);
            summary.setText(plan.summary() + " · allow extra time to tune and restore Wi-Fi.");
        } catch (IllegalArgumentException invalid) {
            plan = null;
            summary.setText(invalid.getMessage());
        }
    }

    public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
    public void onTextChanged(CharSequence s, int start, int before, int count) {}
    public void afterTextChanged(Editable s) { if (!filling) update(); }
}
