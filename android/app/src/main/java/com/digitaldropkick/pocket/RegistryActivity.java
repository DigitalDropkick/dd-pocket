package com.digitaldropkick.pocket;

import android.app.*;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.*;

import org.json.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

public final class RegistryActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private RfLedger db;
    private PocketUi ui;
    private LinearLayout list;
    private TextView status;
    private static final int IMPORT = 81, EXPORT = 82, MAX_BYTES = 8 * 1024 * 1024;

    @Override
    public void onCreate(Bundle b) {
        super.onCreate(b);
        db = new RfLedger(this, false);
        ui = new PocketUi(this, "Known equipment", this::finish);
        ui.pair(ui.body, "Add my camera",
                () -> startActivity(new Intent(this, CameraReviewActivity.class).putExtra("add",true)),
                "Camera review", () -> startActivity(new Intent(this, CameraReviewActivity.class)));
        ui.button(ui.body,"Signal history and calibrated range",false,
                () -> startActivity(new Intent(this,SignalReviewActivity.class)));
        ui.button(ui.body, "Asset coverage and site sightings", true,
                () -> startActivity(new Intent(this, InventoryCoverage.class)));
        ui.button(
                ui.body,
                "Enroll a Bluetooth device",
                true,
                () ->
                        RegistryForms.chooseAsset(
                                this,
                                db,
                                worker,
                                "Select the owned device",
                                asset -> {
                                    if (asset != null) startBluetoothEnrollment(asset);
                                    else nameEnrollmentTarget();
                                }));
        ui.button(ui.body, "Identify an Easy-Switch slot", false, () ->
                RegistryForms.chooseAsset(this, db, worker, "Select your keyboard or mouse", a -> {
                    if (a == null) {
                        LinearLayout f = RegistryForms.form(this);
                        EditText n = RegistryForms.input(f, "Owned accessory name", "");
                        new AlertDialog.Builder(this).setTitle("Name your accessory").setView(f)
                            .setPositiveButton("Choose slot",(d,k)->{try {
                                chooseSlot(new JSONObject().put("id",UUID.randomUUID().toString()).put("name",AssetRegistry.text(n.getText().toString(),80,true)));
                            } catch(JSONException e){RegistryForms.error(this,"Enter a friendly name.");}}).setNegativeButton("Cancel",null).show();
                    } else chooseSlot(a);
                }));
        ui.button(
                ui.body,
                "Compare all radios",
                false,
                () ->
                        startActivity(
                                new Intent(this, AwarenessActivity.class)
                                        .putExtra("enroll", true)));
        ui.button(
                ui.body,
                "Add an exact identity",
                false,
                () -> RegistryForms.assign(this, db, worker, null, null, null, this::refresh));
        ui.button(
                ui.body,
                "Add a network interface",
                false,
                () ->
                        RegistryForms.chooseAsset(
                                this,
                                db,
                                worker,
                                "Select equipment for this interface",
                                this::networkInterface));
        ui.button(
                ui.body,
                "Network evidence",
                false,
                () -> startActivity(new Intent(this, NetworkReviewActivity.class)));
        ui.section(ui.body, "Personal registry");
        status = ui.info(ui.body, "Opening local registry");
        ui.pair(ui.body, "Export registry JSON", () -> document(EXPORT),
                "Import registry JSON", () -> document(IMPORT));
        list = ui.column();
        ui.body.addView(list);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        worker.execute(
                () -> {
                    try {
                        List<JSONObject> assets = AssetRegistry.assets(db.getReadableDatabase());
                        runOnUiThread(
                                () -> {
                                    if (isDestroyed()) return;
                                    list.removeAllViews();
                                    status.setText(
                                            assets.size()
                                                    + " owned assets · assignments require owner"
                                                    + " confirmation.");
                                    for (JSONObject a : assets)
                                        ui.button(
                                                list, a.optString("name"), false, () -> details(a));
                                });
                    } catch (Exception e) {
                        RegistryForms.error(this, "Registry unavailable.");
                    }
                });
    }

    private void details(JSONObject a) {
        worker.execute(
                () -> {
                    try {
                        JSONArray members =
                                AssetRegistry.members(db.getReadableDatabase(), a.getString("id"));
                        runOnUiThread(
                                () -> {
                                    if (isDestroyed()) return;
                                    String[] lines = new String[members.length()];
                                    for (int i = 0; i < lines.length; i++) {
                                        JSONObject m = members.optJSONObject(i);
                                        lines[i] = memberTitle(m);
                                    }
                                    new AlertDialog.Builder(this)
                                            .setTitle(a.optString("name"))
                                            .setItems(
                                                    lines,
                                                    (d, i) -> review(a, members.optJSONObject(i)))
                                            .setPositiveButton("Done", null)
                                            .setNegativeButton(
                                                    "Enroll Bluetooth identities",
                                                    (d, w) -> startBluetoothEnrollment(a))
                                            .setNeutralButton("Rename", (d, w) -> rename(a))
                                            .show();
                                });
                    } catch (Exception e) {
                        RegistryForms.error(this, "Could not read assigned identities.");
                    }
                });
    }

    private void startBluetoothEnrollment(JSONObject asset) {
        runEnrollment(asset, "");
    }

    private void runEnrollment(JSONObject asset, String slot) {
        startActivity(
                new Intent(this, AwarenessActivity.class)
                        .putExtra("enroll", true)
                        .putExtra("easySlot", slot)
                        .putExtra("assetId", asset.optString("id"))
                        .putExtra("assetName", asset.optString("name")));
    }

    private void chooseSlot(JSONObject asset) {
        String[] slots={"1","2","3"};
        new AlertDialog.Builder(this).setTitle("Which Easy-Switch slot are you testing?").setItems(slots,(d,k)->runEnrollment(asset,slots[k])).setNegativeButton("Cancel",null).show();
    }

    private void nameEnrollmentTarget() {
        LinearLayout body = RegistryForms.form(this);
        EditText name = RegistryForms.input(body, "Friendly equipment name", "");
        RegistryForms.text(body, "The first confirmed address saves this new asset.");
        AlertDialog dialog =
                new AlertDialog.Builder(this)
                        .setTitle("Name the owned device")
                        .setView(body)
                        .setPositiveButton("Continue to baseline", null)
                        .setNegativeButton("Cancel", null)
                        .create();
        dialog.setOnShowListener(
                x ->
                        dialog.getButton(-1)
                                .setOnClickListener(
                                        v -> {
                                            try {
                                                String label =
                                                        AssetRegistry.text(
                                                                name.getText().toString(),
                                                                80,
                                                                true);
                                                JSONObject asset =
                                                        new JSONObject()
                                                                .put(
                                                                        "id",
                                                                        UUID.randomUUID()
                                                                                .toString())
                                                                .put("name", label);
                                                dialog.dismiss();
                                                startBluetoothEnrollment(asset);
                                            } catch (JSONException invalid) {
                                                name.setError(
                                                        "Enter a friendly name of 1–80"
                                                            + " characters.");
                                            }
                                        }));
        dialog.show();
    }

    private void rename(JSONObject a) {
        LinearLayout l = RegistryForms.form(this);
        EditText name = RegistryForms.input(l, "Friendly equipment name", a.optString("name"));
        new AlertDialog.Builder(this)
                .setTitle("Rename owned equipment")
                .setView(l)
                .setPositiveButton(
                        "Save",
                        (d, w) -> {
                            try {
                                String next =
                                        AssetRegistry.text(name.getText().toString(), 80, true);
                                worker.execute(
                                        () -> {
                                            try {
                                                db.getWritableDatabase()
                                                        .execSQL(
                                                                "UPDATE asset SET name=? WHERE"
                                                                        + " id=?",
                                                                new Object[] {
                                                                    next, a.optString("id")
                                                                });
                                                runOnUiThread(this::refresh);
                                            } catch (Exception e) {
                                                RegistryForms.error(
                                                        this, "Rename could not be saved.");
                                            }
                                        });
                            } catch (Exception e) {
                                RegistryForms.error(this, "Enter a valid friendly name.");
                            }
                        })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void networkInterface(JSONObject asset) {
        LinearLayout form = RegistryForms.form(this);
        EditText name =
                RegistryForms.input(
                        form, "Equipment name", asset == null ? "" : asset.optString("name"));
        name.setEnabled(asset == null);
        EditText label = RegistryForms.input(form, "Interface label", "");
        EditText mac = RegistryForms.input(form, "Exact client MAC", "");
        Spinner medium =
                RegistryForms.options(form, "Connection medium", "unknown", "wifi", "ethernet");
        EditText ip = RegistryForms.input(form, "Recorded IP (optional)", "");
        EditText network = RegistryForms.input(form, "Network scope (optional)", "");
        EditText reason = RegistryForms.input(form, "Independent equipment evidence", "");
        android.widget.CheckBox approved = new android.widget.CheckBox(this);
        approved.setText("I approve this exact network interface");
        form.addView(approved);
        AlertDialog dialog =
                new AlertDialog.Builder(this)
                        .setTitle("Record network interface")
                        .setView(RegistryForms.scroll(this, form))
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Save interface", null)
                        .create();
        View.OnClickListener save =
                v -> {
                    try {
                        if (!approved.isChecked())
                            throw new org.json.JSONException(
                                    "Confirm this exact interface before saving");
                        JSONObject proof =
                                new JSONObject()
                                        .put("confirmed_at", System.currentTimeMillis())
                                        .put("allowed", true)
                                        .put(
                                                "note",
                                                AssetRegistry.text(
                                                        reason.getText().toString(), 512, true))
                                        .put("label", label.getText().toString().trim())
                                        .put("medium", medium.getSelectedItem().toString())
                                        .put("network", network.getText().toString().trim())
                                        .put("recorded_ip", ip.getText().toString().trim());
                        String id =
                                asset == null
                                        ? UUID.randomUUID().toString()
                                        : asset.getString("id");
                        JSONObject record =
                                AssetRegistry.entry(
                                        id,
                                        AssetRegistry.text(name.getText().toString(), 80, true),
                                        AssetRegistry.CLIENT,
                                        mac.getText().toString(),
                                        "verified",
                                        "",
                                        proof);
                        AssetRegistry.validate(record);
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
                        worker.execute(() -> saveInterface(record, dialog));
                    } catch (Exception e) {
                        RegistryForms.error(
                                this,
                                e.getMessage() == null
                                        ? "Check the interface fields."
                                        : e.getMessage());
                    }
                };
        dialog.setOnShowListener(
                v -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(save));
        dialog.show();
    }

    private void saveInterface(JSONObject record, AlertDialog dialog) {
        try {
            AssetRegistry.merge(db.getWritableDatabase(), record);
            runOnUiThread(
                    () -> {
                        if (isDestroyed()) return;
                        dialog.dismiss();
                        refresh();
                    });
        } catch (Exception failure) {
            runOnUiThread(
                    () -> {
                        if (isDestroyed()) return;
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                        RegistryForms.error(
                                this, "Could not save the interface. Check existing assignments.");
                    });
        }
    }

    static String memberTitle(JSONObject m) {
        if (!AssetRegistry.CLIENT.equals(m.optString("protocol")))
            return m.optString("protocol")
                    + " · "
                    + m.optString("address")
                    + " · "
                    + m.optString("confidence");
        JSONObject e = m.optJSONObject("evidence");
        return e.optString("label")
                + " · "
                + NetworkReports.medium(e.optString("medium"))
                + "\n"
                + m.optString("address")
                + " · "
                + NetworkReports.approval(m);
    }

    private void review(JSONObject a, JSONObject m) {
        if (AssetRegistry.CLIENT.equals(m.optString("protocol"))) {
            JSONObject proof = m.optJSONObject("evidence");
            String ip = proof.optString("recorded_ip"), network = proof.optString("network");
            String when = java.time.Instant.ofEpochMilli(proof.optLong("confirmed_at")).toString();
            new AlertDialog.Builder(this)
                    .setTitle(a.optString("name"))
                    .setMessage(
                            memberTitle(m)
                                    + (m.optString("hostname").isEmpty()
                                            ? ""
                                            : "\nRecorded hostname  " + m.optString("hostname"))
                                    + "\nRecorded IP  "
                                    + (ip.isEmpty() ? "Not supplied" : ip)
                                    + "\nNetwork scope  "
                                    + (network.isEmpty() ? "Unspecified" : network)
                                    + (proof.optString("expected_band").isEmpty()
                                            ? ""
                                            : "\nExpected band  "
                                                    + proof.optString("expected_band"))
                                    + "\nInventory confirmed  "
                                    + ReportModel.timestamp(when)
                                    + "\n\n"
                                    + proof.optString("note")
                                    + "\n\n"
                                    + "A timestamped AP or infrastructure record establishes"
                                    + " connection status.")
                    .setPositiveButton("Done", null)
                    .show();
            return;
        }
        LinearLayout l = RegistryForms.form(this);
        JSONObject e = m.optJSONObject("evidence");
        RegistryForms.text(
                l,
                m.optString("address")
                        + "\n"
                        + AssetRegistry.scope(m.optString("protocol"), m.optString("address"))
                        + "\nKnown hostname · "
                        + m.optString("hostname", ""));
        try {
            RegistryForms.text(l, e.toString(2));
        } catch (Exception ignored) {
        }
        EditText note = RegistryForms.input(l, "New independent evidence", "");
        Spinner confidence =
                RegistryForms.options(
                        l, "Reviewed confidence", "probable", "verified", "unclassified");
        confidence.setSelection(
                Arrays.asList("probable", "verified", "unclassified")
                        .indexOf(m.optString("confidence")));
        new AlertDialog.Builder(this)
                .setTitle("Assignment evidence")
                .setView(RegistryForms.scroll(this, l))
                .setNegativeButton("Done", null)
                .setPositiveButton(
                        "Record review",
                        (d, w) -> {
                            try {
                                String
                                        proof =
                                                AssetRegistry.text(
                                                        note.getText().toString(), 512, true),
                                        rank = confidence.getSelectedItem().toString();
                                JSONObject updated = new JSONObject(e.toString());
                                JSONArray reviews = updated.optJSONArray("reviews");
                                if (reviews == null) {
                                    reviews = new JSONArray();
                                    updated.put("reviews", reviews);
                                }
                                reviews.put(
                                        new JSONObject()
                                                .put("previous", m.optString("confidence"))
                                                .put("confidence", rank)
                                                .put("note", proof)
                                                .put("time", System.currentTimeMillis()));
                                if (updated.toString().length() > 16384)
                                    throw new JSONException("limit");
                                String data = updated.toString();
                                worker.execute(
                                        () -> {
                                            try {
                                                android.content.ContentValues v =
                                                        new android.content.ContentValues();
                                                v.put("confidence", rank);
                                                v.put("evidence", data);
                                                int n =
                                                        db.getWritableDatabase()
                                                                .update(
                                                                        "asset_identity",
                                                                        v,
                                                                        "asset_id=? AND protocol=?"
                                                                                + " AND addr=? AND"
                                                                                + " evidence=?",
                                                                        new String[] {
                                                                            a.optString("id"),
                                                                            m.optString("protocol"),
                                                                            m.optString("address"),
                                                                            e.toString()
                                                                        });
                                                RegistryForms.error(
                                                        this,
                                                        n == 1
                                                                ? "Evidence review saved."
                                                                : "Assignment changed. Reopen its"
                                                                        + " evidence.");
                                            } catch (Exception fail) {
                                                RegistryForms.error(
                                                        this, "Review could not be recorded.");
                                            }
                                        });
                            } catch (Exception invalid) {
                                RegistryForms.error(
                                        this,
                                        "Enter a short supporting note. The evidence history is"
                                                + " bounded.");
                            }
                        })
                .show();
    }

    private void document(int mode) {
        Intent i =
                new Intent(
                                mode == IMPORT
                                        ? Intent.ACTION_OPEN_DOCUMENT
                                        : Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("application/json")
                        .putExtra(Intent.EXTRA_LOCAL_ONLY, true);
        if (mode == EXPORT)
            i.putExtra(
                    Intent.EXTRA_TITLE,
                    "dd-pocket-registry-" + System.currentTimeMillis() + ".json");
        startActivityForResult(i, mode);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if ((request != IMPORT && request != EXPORT)
                || result != RESULT_OK
                || data == null
                || data.getData() == null) return;
        Uri uri = data.getData();
        if (!"content".equals(uri.getScheme())
                || !Arrays.asList(
                                "com.android.externalstorage.documents",
                                "com.android.providers.downloads.documents",
                                "com.android.providers.media.documents")
                        .contains(uri.getAuthority())) {
            RegistryForms.error(this, "Choose a document in local device storage.");
            return;
        }
        worker.execute(
                () -> {
                    try {
                        if (request == EXPORT) {
                            byte[] bytes =
                                    AssetRegistry.bundle(db.getReadableDatabase())
                                            .toString(2)
                                            .getBytes(StandardCharsets.UTF_8);
                            if (bytes.length > MAX_BYTES)
                                throw new IOException("Export size limit");
                            try (OutputStream out =
                                    getContentResolver().openOutputStream(uri, "wt")) {
                                if (out == null) throw new IOException();
                                out.write(bytes);
                            }
                            if (!Arrays.equals(bytes, read(uri)))
                                throw new IOException("Readback mismatch");
                            RegistryForms.error(this, "Local registry export verified.");
                            return;
                        }
                        JSONObject incoming =
                                AssetRegistry.importDocument(
                                        new JSONObject(
                                                new String(read(uri), StandardCharsets.UTF_8)));
                        String preview = importPreview(incoming);
                        runOnUiThread(
                                () -> {
                                    if (isDestroyed()) return;
                                    new AlertDialog.Builder(this)
                                            .setTitle("Import personal registry?")
                                            .setMessage(preview)
                                            .setPositiveButton(
                                                    "Import",
                                                    (d, w) ->
                                                            worker.execute(
                                                                    () -> {
                                                                        try {
                                                                            AssetRegistry.merge(
                                                                                    db
                                                                                            .getWritableDatabase(),
                                                                                    incoming);
                                                                            runOnUiThread(
                                                                                    this::refresh);
                                                                            RegistryForms.error(
                                                                                    this,
                                                                                    "Import"
                                                                                        + " complete.");
                                                                        } catch (Exception fail) {
                                                                            RegistryForms.error(
                                                                                    this,
                                                                                    "Import"
                                                                                        + " stopped."
                                                                                        + " Existing"
                                                                                        + " assignments"
                                                                                        + " were"
                                                                                        + " preserved.");
                                                                        }
                                                                    }))
                                            .setNegativeButton("Cancel", null)
                                            .show();
                                });
                    } catch (Exception fail) {
                        RegistryForms.error(
                                this, "Registry file unavailable, invalid or too large.");
                    }
                });
    }

    private static String importPreview(JSONObject incoming) throws JSONException {
        JSONArray assets = incoming.getJSONArray("assets");
        int total = 0, verified = 0;
        List<String> names = new ArrayList<>();
        for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.getJSONObject(i);
            JSONArray ids = a.getJSONArray("identities");
            total += ids.length();
            for (int j = 0; j < ids.length(); j++)
                if ("verified".equals(ids.getJSONObject(j).getString("confidence"))) verified++;
            if (names.size() < 8) names.add(a.getString("name"));
        }
        int clients = 0;
        for (int i = 0; i < assets.length(); i++) {
            JSONArray ids = assets.getJSONObject(i).getJSONArray("identities");
            for (int j = 0; j < ids.length(); j++)
                if (AssetRegistry.CLIENT.equals(ids.getJSONObject(j).optString("protocol")))
                    clients++;
        }
        return assets.length()
                + " assets · "
                + total
                + " exact identities · "
                + verified
                + " marked verified in this file.\n"
                + (clients > 0
                        ? clients + " LAN client interfaces · separate from radar assignments.\n"
                        : "")
                + String.join(", ", names)
                + (assets.length() > 8 ? " …" : "")
                + "\n"
                + "Import accepts these recorded assignments. A conflicting claim cancels the"
                + " entire import.";
    }

    private byte[] read(Uri uri) throws IOException {
        try (InputStream in = getContentResolver().openInputStream(uri);
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (in == null) throw new IOException();
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) != -1) {
                if (n > MAX_BYTES - out.size()) throw new IOException("Registry size limit");
                out.write(chunk, 0, n);
            }
            return out.toByteArray();
        }
    }

    @Override
    protected void onDestroy() {
        worker.execute(db::close);
        worker.shutdown();
        super.onDestroy();
    }
}
