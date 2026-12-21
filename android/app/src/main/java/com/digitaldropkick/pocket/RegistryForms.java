package com.digitaldropkick.pocket;

import android.app.*;
import android.widget.*;

import org.json.*;

import java.util.*;
import java.util.concurrent.Executor;

final class RegistryForms {
    static void assign(
            Activity owner,
            RfLedger ledger,
            Executor worker,
            String protocol,
            String address,
            JSONObject comparison,
            Runnable saved) {
        chooseAsset(
                owner,
                ledger,
                worker,
                "Assign to owned equipment",
                asset -> form(owner, ledger, worker, asset, protocol, address, comparison, saved));
    }

    static void chooseAsset(
            Activity owner,
            RfLedger ledger,
            Executor worker,
            String title,
            java.util.function.Consumer<JSONObject> selection) {
        chooseAsset(owner, ledger, worker, title, true, selection);
    }

    static void chooseExisting(
            Activity owner,
            RfLedger ledger,
            Executor worker,
            java.util.function.Consumer<JSONObject> selection) {
        chooseAsset(owner, ledger, worker, "Select existing device", false, selection);
    }

    private static void chooseAsset(
            Activity owner,
            RfLedger ledger,
            Executor worker,
            String title,
            boolean allowNew,
            java.util.function.Consumer<JSONObject> selection) {
        worker.execute(
                () -> {
                    try {
                        List<JSONObject> assets =
                                AssetRegistry.assets(ledger.getReadableDatabase());
                        owner.runOnUiThread(
                                () -> {
                                    if (owner.isDestroyed() || owner.isFinishing()) return;
                                    if (assets.isEmpty() && !allowNew) {
                                        error(
                                                owner,
                                                "The registry is empty. Choose Register as new"
                                                    + " device.");
                                        return;
                                    }
                                    int offset = allowNew ? 1 : 0;
                                    String[] choices = new String[assets.size() + offset];
                                    if (allowNew) choices[0] = "Create a new asset";
                                    java.util.Set<String> names = new java.util.HashSet<>();
                                    java.util.Set<String> repeated = new java.util.HashSet<>();
                                    for (JSONObject asset : assets)
                                        if (!names.add(asset.optString("name"))) repeated.add(asset.optString("name"));
                                    for (int i = 0; i < assets.size(); i++) {
                                        JSONObject asset = assets.get(i);
                                        String name = asset.optString("name");
                                        choices[i + offset] = name + (repeated.contains(name)
                                                ? " · " + asset.optString("id").substring(0,8) : "");
                                    }
                                    new AlertDialog.Builder(owner)
                                            .setTitle(title)
                                            .setItems(
                                                    choices,
                                                    (d, i) ->
                                                            selection.accept(
                                                                    allowNew && i == 0
                                                                            ? null
                                                                            : assets.get(
                                                                                    i - offset)))
                                            .setNegativeButton("Cancel", null)
                                            .show();
                                });
                    } catch (Exception e) {
                        error(owner, "Cannot read the local registry.");
                    }
                });
    }

    static LinearLayout form(Activity a) {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        int p = Math.round(18 * a.getResources().getDisplayMetrics().density);
        l.setPadding(p, p / 2, p, p / 2);
        return l;
    }

    static TextView text(LinearLayout l, String s) {
        TextView t = new TextView(l.getContext());
        t.setText(s);
        t.setTextSize(15);
        l.addView(t);
        return t;
    }

    static EditText input(LinearLayout l, String title, String value) {
        EditText e = new EditText(l.getContext());
        e.setSingleLine();
        e.setHint(title);
        e.setContentDescription(title);
        e.setText(value);
        l.addView(e);
        return e;
    }

    static Spinner options(LinearLayout l, String label, String... values) {
        Spinner s = new Spinner(l.getContext());
        s.setContentDescription(label);
        s.setMinimumHeight(Math.round(48 * l.getResources().getDisplayMetrics().density));
        ArrayAdapter<String> a =
                new ArrayAdapter<>(
                        l.getContext(), android.R.layout.simple_spinner_dropdown_item, values);
        s.setAdapter(a);
        l.addView(s);
        return s;
    }

    static ScrollView scroll(Activity a, LinearLayout l) {
        ScrollView s = new ScrollView(a);
        s.addView(l);
        return s;
    }

    static void error(Activity a, String s) {
        a.runOnUiThread(
                () -> {
                    if (!a.isDestroyed() && !a.isFinishing())
                        Toast.makeText(a, s, Toast.LENGTH_LONG).show();
                });
    }

    static void form(
            Activity a,
            RfLedger ledger,
            Executor worker,
            JSONObject asset,
            String protocol,
            String address,
            JSONObject comparison,
            Runnable saved) {
        LinearLayout l = form(a);
        EditText name =
                input(l, "Friendly equipment name", asset == null ? "" : asset.optString("name"));
        name.setEnabled(asset == null);
        String[] protocols = {"ble", "wifi", "lora", "classic"};
        Spinner technology = options(l, "Identity technology", protocols);
        if (protocol != null) {
            technology.setSelection(Arrays.asList(protocols).indexOf(protocol));
            technology.setEnabled(false);
        }
        EditText addr = input(l, "Exact observed address", address == null ? "" : address);
        addr.setEnabled(address == null);
        text(
                l,
                protocol == null
                        ? "Enter an exact address from an owned device or an authorized record."
                        : AssetRegistry.scope(protocol, address));
        if (comparison != null)
            text(
                    l,
                    comparison.optString("pattern")
                            + "\nIndependent same-radio controls: "
                            + comparison.optInt("same_protocol_controls")
                            + (comparison.optBoolean("coverage_limited")
                                    ? " · coverage limited"
                                    : ""));
        EditText hostname = input(l, "Known Wi-Fi hostname (optional)", "");
        EditText note =
                input(l, "Supporting evidence, such as an owned label or inventory record", "");
        Spinner rank = options(l, "Identification confidence", "probable", "verified");
        text(
                l,
                "Verified requires an independent reason you can describe. A power-cycle pattern"
                        + " alone supports a probable match.");
        AlertDialog dialog =
                new AlertDialog.Builder(a)
                        .setTitle("Confirm exact identity")
                        .setView(scroll(a, l))
                        .setPositiveButton("Save assignment", null)
                        .setNegativeButton("Cancel", null)
                        .create();
        dialog.setOnShowListener(
                x ->
                        dialog.getButton(-1)
                                .setOnClickListener(
                                        v -> {
                                            try {
                                                String p = technology.getSelectedItem().toString(),
                                                        mac =
                                                                AssetRegistry.address(
                                                                        p,
                                                                        addr.getText().toString()),
                                                        friendly =
                                                                AssetRegistry.text(
                                                                        name.getText().toString(),
                                                                        80,
                                                                        true),
                                                        proof =
                                                                AssetRegistry.text(
                                                                        note.getText().toString(),
                                                                        512,
                                                                        false),
                                                        h =
                                                                AssetRegistry.text(
                                                                        hostname.getText()
                                                                                .toString(),
                                                                        253,
                                                                        false),
                                                        confidence =
                                                                rank.getSelectedItem().toString();
                                                if (!p.equals("wifi") && !h.isEmpty()) {
                                                    hostname.setError(
                                                            "Hostnames belong to Wi-Fi records.");
                                                    return;
                                                }
                                                if (proof.isEmpty()
                                                        && (comparison == null
                                                                || "verified".equals(confidence)
                                                                || comparison.optBoolean(
                                                                        "coverage_limited", true)
                                                                || !"Disappeared when off · reappeared when on"
                                                                        .equals(
                                                                                comparison
                                                                                        .optString(
                                                                                                "pattern")))) {
                                                    note.setError(
                                                            "Describe the independent supporting"
                                                                    + " evidence.");
                                                    return;
                                                }
                                                JSONObject evidence =
                                                        new JSONObject()
                                                                .put(
                                                                        "confirmed_at",
                                                                        System.currentTimeMillis())
                                                                .put("note", proof)
                                                                .put(
                                                                        "address_scope",
                                                                        AssetRegistry.scope(
                                                                                p, mac));
                                                if (comparison != null)
                                                    evidence.put("comparison", comparison);
                                                String id =
                                                        asset == null
                                                                ? UUID.randomUUID().toString()
                                                                : asset.getString("id");
                                                JSONObject entry =
                                                        AssetRegistry.entry(
                                                                id,
                                                                friendly,
                                                                p,
                                                                mac,
                                                                confidence,
                                                                h,
                                                                evidence);
                                                dialog.getButton(-1).setEnabled(false);
                                                worker.execute(
                                                        () -> {
                                                            try {
                                                                AssetRegistry.merge(
                                                                        ledger
                                                                                .getWritableDatabase(),
                                                                        entry);
                                                                a.runOnUiThread(
                                                                        () -> {
                                                                            if (!a.isDestroyed()) {
                                                                                dialog.dismiss();
                                                                                saved.run();
                                                                            }
                                                                        });
                                                            } catch (Exception fail) {
                                                                a.runOnUiThread(
                                                                        () -> {
                                                                            if (!a.isDestroyed()) {
                                                                                dialog.getButton(-1)
                                                                                        .setEnabled(
                                                                                                true);
                                                                                error(
                                                                                        a,
                                                                                        "Assignment"
                                                                                            + " conflicts"
                                                                                            + " with"
                                                                                            + " an existing"
                                                                                            + " claim"
                                                                                            + " or could"
                                                                                            + " not be"
                                                                                            + " saved.");
                                                                            }
                                                                        });
                                                            }
                                                        });
                                            } catch (Exception invalid) {
                                                error(
                                                        a,
                                                        "Check the name, exact address and"
                                                                + " supporting evidence.");
                                            }
                                        }));
        dialog.show();
    }
}
