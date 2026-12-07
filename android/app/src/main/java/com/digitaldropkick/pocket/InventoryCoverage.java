package com.digitaldropkick.pocket;

import android.app.*;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.WindowManager;
import android.widget.*;

import org.json.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Private host evidence, explicit import review, and a separate operator-selected site memory. */
public final class InventoryCoverage extends Activity {
    private PocketUi ui;
    private TextView summary, siteLabel;
    private LinearLayout assets;
    private RfLedger ledger;
    private EnvironmentEngine engine;
    private EnvironmentState live;
    private JSONObject metadata = new JSONObject();
    private long ref;
    private String site = "";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Consumer<EnvironmentState> listener = s -> live = s;
    private static final int FILE = 73;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        ledger = new RfLedger(this, false);
        engine = EnvironmentEngine.get(this);
        ui = new PocketUi(this, "Asset coverage", this::finish);
        summary = ui.info(ui.body, "Reading the local registry…");
        ui.pair(
                ui.body,
                "Review inventory file",
                this::chooseFile,
                "Undo last import",
                this::confirmUndo);
        ui.pair(
                ui.body,
                "Evidence and conflicts",
                this::findings,
                "Add Apple or Roku",
                this::manual);
        ui.section(ui.body, "Remember this place");
        siteLabel = ui.info(ui.body, "Choose a site profile");
        ui.pair(ui.body, "Choose site", this::chooseSite, "Save current visit", this::saveVisit);
        ui.pair(
                ui.body,
                "Site sightings",
                this::siteSightings,
                "Baseline Manager",
                () -> BaselineManager.open(this));
        ui.button(ui.body, "Compare current signals with this place", true, this::compareVisit);
        ui.button(ui.body, "Choose imported survey history for this site", false, this::linkHistory);
        ui.section(ui.body, "Equipment and interfaces");
        assets = ui.column();
        ui.body.addView(assets);
    }

    @Override
    protected void onStart() {
        super.onStart();
        engine.attach(this, listener);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    protected void onStop() {
        engine.detach(this, listener);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        worker.execute(ledger::close);
        worker.shutdown();
        super.onDestroy();
    }

    private interface Read {
        void run() throws Exception;
    }

    private void work(Read body) {
        worker.execute(
                () -> {
                    try {
                        body.run();
                    } catch (Exception e) {
                        error(e.getMessage());
                    }
                });
    }

    private void render(Runnable task) {
        runOnUiThread(
                () -> {
                    if (!isDestroyed() && !isFinishing()) task.run();
                });
    }

    private void error(String message) {
        RegistryForms.error(this, message == null ? "Inventory operation failed" : message);
    }

    private void message(String title, String body) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(body)
                .setPositiveButton("Done", null)
                .show();
    }

    private static String when(long t) {
        return t > 0
                ? java.time.Instant.ofEpochMilli(t)
                        .atZone(java.time.ZoneId.systemDefault())
                        .format(
                                java.time.format.DateTimeFormatter.ofPattern(
                                        "yyyy-MM-dd HH:mm:ss z"))
                : "unavailable";
    }

    private void refresh() {
        ref = getSharedPreferences("live-awareness", 0).getLong("reference", 0);
        final long selected = ref;
        work(
                () -> {
                    SQLiteDatabase db = ledger.getReadableDatabase();
                    List<JSONObject> all = AssetRegistry.assets(db);
                    int verified = 0, noWifi = 0, noBt = 0, probable = 0;
                    for (JSONObject a : all) {
                        JSONArray ids = AssetRegistry.members(db, a.getString("id"));
                        a.put("identities", ids);
                        boolean v = false, wifi = false, bt = false;
                        for (int j = 0; j < ids.length(); j++) {
                            JSONObject i = ids.getJSONObject(j);
                            String p = i.getString("protocol");
                            v |= "verified".equals(i.optString("confidence"));
                            if ("probable".equals(i.optString("confidence"))) probable++;
                            wifi |=
                                    p.equals("wifi")
                                            || (p.equals(AssetRegistry.CLIENT)
                                                    && "wifi"
                                                            .equals(
                                                                    i.getJSONObject("evidence")
                                                                            .optString("medium")));
                            bt |=
                                    Arrays.asList(
                                                    "ble",
                                                    "classic",
                                                    AssetRegistry.CONTROLLER,
                                                    AssetRegistry.PAIRING)
                                            .contains(p);
                        }
                        if (v) verified++;
                        if (!wifi) noWifi++;
                        if (!bt) noBt++;
                    }
                    JSONObject m = InventoryBatch.read(db, InventoryBatch.SOURCE);
                    if (m == null) m = new JSONObject();
                    JSONObject finalMeta = m;
                    JSONArray statuses = m.optJSONArray("sources"),
                            conflicts = m.optJSONArray("conflicts");
                    int unavailable = 0;
                    for (int i = 0; statuses != null && i < statuses.length(); i++)
                        if ("unavailable".equals(statuses.getJSONObject(i).optString("state")))
                            unavailable++;
                    String text =
                            all.size()
                                    + " registered assets · "
                                    + verified
                                    + " with verified identities\n"
                                    + noWifi
                                    + " without a Wi-Fi identity · "
                                    + noBt
                                    + " without Bluetooth\n"
                                    + probable
                                    + " probable assignments · "
                                    + (conflicts == null ? 0 : conflicts.length())
                                    + " reported conflicts\n"
                                    + (statuses == null
                                            ? "No host inventory reviewed"
                                            : unavailable
                                                    + " unavailable inventory sources · last"
                                                    + " refresh "
                                                    + m.optString("collected_at"));
                    String title = "";
                    for (JSONObject r : LiveRegistry.references(db))
                        if (selected == r.optLong("id")) title = r.optString("site");
                    String current = title;
                    render(
                            () -> {
                                metadata = finalMeta;
                                summary.setText(text);
                                site = current;
                                siteLabel.setText(
                                        site.isEmpty()
                                                ? "Choose or create the site you are physically at."
                                                : site
                                                        + " · imported survey label: " + historyLabel(selected, site));
                                assets.removeAllViews();
                                for (JSONObject a : all)
                                    ui.button(
                                            assets,
                                            a.optString("name")
                                                    + " · "
                                                    + a.optJSONArray("identities").length()
                                                    + " identities",
                                            false,
                                            () -> detail(a));
                            });
                });
    }

    private void detail(JSONObject asset) {
        work(
                () -> {
                    JSONArray ids =
                            AssetRegistry.members(
                                    ledger.getReadableDatabase(), asset.getString("id"));
                    List<String> descriptions = new ArrayList<>();
                    SQLiteDatabase db = ledger.getReadableDatabase();
                    for (int i = 0; i < ids.length(); i++) {
                        JSONObject id = ids.getJSONObject(i), proof = id.getJSONObject("evidence");
                        String role = id.getString("protocol"), address = id.getString("address");
                        boolean disputed = InventoryBatch.read(db, InventoryBatch.DISPUTE + role + "/" + address
                                + "/" + asset.getString("id")) != null;
                        StringBuilder b = new StringBuilder(address).append(" · ").append(role)
                                .append(" · ").append(disputed ? "Disputed assignment · see Evidence and conflicts"
                                        : id.optString("confidence"));
                        for (String k : new String[] {"label", "network", "recorded_ip", "host", "source_registry", "note"}) {
                            if (!proof.optString(k).isEmpty()) b.append("\n").append(proof.getString(k));
                        }
                        b.append("\nRecorded verification ").append(when(proof.optLong("confirmed_at")));
                        String[] sources;
                        switch (role) {
                            case "wifi": sources = new String[] {RfEvidence.WIFI, RfEvidence.NATIVE}; break;
                            case "ble": sources = new String[] {RfEvidence.BLE}; break;
                            case "classic": sources = new String[] {PhoneBluetooth.CLASSIC}; break;
                            case "lora": sources = new String[] {RfEvidence.LORA}; break;
                            default: sources = new String[0];
                        }
                        if (sources.length == 0) b.append("\nHost or network record. A separate radio observation is needed for a radar point.");
                        boolean matched = false;
                        for (String src : sources) {
                            try (Cursor c = db.rawQuery(
                                    "SELECT category,count(*),min(t),max(t),min(signal),max(signal),count(signal)"
                                    + " FROM observation WHERE src=? AND radio_addr=? GROUP BY category ORDER BY max(t) DESC",
                                    new String[]{src, address})) {
                                while (c.moveToNext()) {
                                    matched = true;
                                    b.append("\n\n").append(src).append(" · ").append(c.getString(0))
                                            .append("\n").append(c.getLong(1)).append(" saved rows")
                                            .append(" · first ").append(when(c.getLong(2)))
                                            .append("\nLast recorded ").append(when(c.getLong(3)));
                                    if (c.getLong(6) > 0) {
                                        b.append("\n").append(c.getLong(6)).append(" RSSI values · ")
                                                .append(c.getDouble(4)).append(" to ").append(c.getDouble(5)).append(" dBm");
                                        if (RfEvidence.LORA.equals(src)) b.append(" on the receiving link");
                                    }
                                }
                            }
                        }
                        if (!matched && sources.length > 0) b.append("\nNo matching saved radio rows on this phone.");
                        descriptions.add(b.toString());
                    }
                    render(() -> message(asset.optString("name"), descriptions.isEmpty()
                            ? "No exact radio identity recorded yet." : String.join("\n\n", descriptions)));
                });
    }

    private void findings() {
        List<String> lines = new ArrayList<>();
        List<JSONObject> corrections = new ArrayList<>();
        for (String k : new String[] {"conflicts", "sources", "candidates"}) {
            JSONArray a = metadata.optJSONArray(k);
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                corrections.add(k.equals("conflicts") && o.has("asset_id") ? o : null);
                if (k.equals("sources"))
                    lines.add(
                            o.optString("host")
                                    + " · "
                                    + o.optString("state")
                                    + " "
                                    + o.optString("reason")
                                    + "\nLast success "
                                    + o.optString("last_success", "unavailable"));
                else if (k.equals("conflicts"))
                    lines.add(
                            "Review · "
                                    + o.optString("address")
                                    + "\n"
                                    + o.optString("reason")
                                    + " "
                                    + o.optString("existing")
                                    + " "
                                    + o.optString("candidate")
                                    + " "
                                    + o.optString("names"));
                else
                    lines.add(
                            o.optString("asset")
                                    + " · "
                                    + o.optString("address")
                                    + "\n"
                                    + o.optString("host")
                                    + " · "
                                    + o.optString("role")
                                    + " · "
                                    + o.optString("source")
                                    + "\n"
                                    + o.optString("reason"));
            }
        }
        if (lines.isEmpty()) {
            message("Evidence", "Review a local inventory file to see host records and conflicts.");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Host records and conflicts")
                .setItems(
                        lines.toArray(new String[0]),
                        (d, i) -> {
                            JSONObject conflict = corrections.get(i);
                            if (conflict == null) {
                                message("Evidence", lines.get(i));
                                return;
                            }
                            new AlertDialog.Builder(this)
                                    .setTitle("Review disputed assignment")
                                    .setMessage(
                                            lines.get(i)
                                                    + "\n"
                                                    + "Retiring the exact registry assignment"
                                                    + " preserves the observations. Undo is"
                                                    + " available.")
                                    .setPositiveButton(
                                            "Retire assignment",
                                            (v, k) ->
                                                    work(
                                                            () -> {
                                                                InventoryBatch.retire(
                                                                        ledger
                                                                                .getWritableDatabase(),
                                                                        conflict);
                                                                render(
                                                                        () -> {
                                                                            engine.invalidate();
                                                                            refresh();
                                                                            error(
                                                                                    "Assignment"
                                                                                        + " retired");
                                                                        });
                                                            }))
                                    .setNegativeButton("Keep assignment", null)
                                    .show();
                        })
                .setNegativeButton("Close", null)
                .show();
    }

    private void chooseFile() {
        startActivityForResult(
                new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("application/json")
                        .putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                                DocumentsContract.buildDocumentUri("com.android.externalstorage.documents",
                                        "primary:Download/DD-Pocket-Inventory"))
                        .putExtra(Intent.EXTRA_LOCAL_ONLY, true),
                FILE);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != FILE || result != RESULT_OK || data == null || data.getData() == null)
            return;
        Uri uri = data.getData();
        if (!"content".equals(uri.getScheme())
                || !Arrays.asList(
                                "com.android.externalstorage.documents",
                                "com.android.providers.downloads.documents",
                                "com.android.providers.media.documents")
                        .contains(uri.getAuthority())) {
            error("Choose a document in local device storage");
            return;
        }
        work(
                () -> {
                    try (InputStream in = getContentResolver().openInputStream(uri);
                            ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                        if (in == null) throw new IOException("File unavailable");
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = in.read(buf)) != -1) {
                            if (n > 8 * 1024 * 1024 - out.size())
                                throw new IOException("File exceeds 8 MiB");
                            out.write(buf, 0, n);
                        }
                        JSONObject source =
                                new JSONObject(out.toString(StandardCharsets.UTF_8.name()));
                        JSONArray choices = InventoryBatch.choices(source);
                        JSONArray pending = new JSONArray();
                        int saved = 0, disputed = 0;
                        SQLiteDatabase db = ledger.getReadableDatabase();
                        for (int i = 0; i < choices.length(); i++) {
                            JSONObject asset = choices.getJSONObject(i);
                            JSONObject member = asset.getJSONArray("identities").getJSONObject(0);
                            String role = member.getString("protocol");
                            String address = AssetRegistry.address(role, member.getString("address"));
                            JSONObject old = InventoryBatch.existing(db, role, address);
                            if (old == null) pending.put(asset);
                            else if (asset.getString("id").equals(old.getString("asset_id"))) saved++;
                            else disputed++;
                        }
                        String counts = choices.length() + " in file · " + saved + " already saved · "
                                + disputed + " assigned to different equipment";
                        render(() -> review(source, pending, counts));
                    }
                });
    }

    private void review(JSONObject source, JSONArray choices, String counts) {
        String[] labels = new String[choices.length()];
        boolean[] checked = new boolean[labels.length];
        for (int i = 0; i < labels.length; i++) {
            JSONObject a = choices.optJSONObject(i);
            JSONObject m = a.optJSONArray("identities").optJSONObject(0);
            labels[i] =
                    a.optString("name")
                            + " · "
                            + m.optString("protocol") + " · " + m.optJSONObject("evidence").optString("label")
                            + "\n"
                            + m.optString("address")
                            + " · "
                            + m.optJSONObject("evidence").optString("note");
        }
        LinearLayout form = RegistryForms.form(this);
        RegistryForms.text(form, counts);
        if (choices.length() == 0) RegistryForms.text(form,
                "No new assignments to select. You can review and save the inventory evidence.");
        EditText search = RegistryForms.input(form, "Filter by device, interface or address", "");
        search.setVisibility(choices.length() == 0 ? android.view.View.GONE : android.view.View.VISIBLE);
        ListView list = new ListView(this);
        list.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE);
        form.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        ArrayAdapter<String> rows = new ArrayAdapter<>(this, android.R.layout.simple_list_item_multiple_choice);
        list.setAdapter(rows);
        List<Integer> visible = new ArrayList<>();
        AlertDialog.Builder dialog = new AlertDialog.Builder(this)
                .setTitle("Review " + labels.length + " new assignments")
                .setView(form)
                .setPositiveButton(
                        "Review selection",
                        (d, w) -> {
                            JSONArray picked = new JSONArray();
                            for (int i = 0; i < checked.length; i++)
                                if (checked[i]) picked.put(choices.opt(i));
                            new AlertDialog.Builder(this)
                                    .setTitle("Save reviewed inventory?")
                                    .setMessage(
                                            picked.length()
                                                    + " selected assignments. Host evidence and"
                                                    + " reported conflicts will also be saved"
                                                    + " locally.")
                                    .setPositiveButton(
                                            "Save reviewed",
                                            (v, k) ->
                                                    work(
                                                            () -> {
                                                                int count =
                                                                        InventoryBatch.apply(
                                                                                ledger
                                                                                        .getWritableDatabase(),
                                                                                source,
                                                                                picked);
                                                                render(
                                                                        () -> {
                                                                            engine.invalidate();
                                                                            refresh();
                                                                            error(
                                                                                    count
                                                                                            + " new assignments"
                                                                                            + " saved");
                                                                        });
                                                            }))
                                    .setNegativeButton("Cancel", null)
                                    .show();
                        })
                .setNegativeButton("Cancel", null);
        Runnable filter = () -> {
            String needle = search.getText().toString().trim().toLowerCase(Locale.ROOT);
            visible.clear();
            list.clearChoices();
            rows.setNotifyOnChange(false);
            rows.clear();
            for (int i = 0; i < labels.length; i++) {
                if (!labels[i].toLowerCase(Locale.ROOT).contains(needle)) continue;
                visible.add(i);
                rows.add(labels[i]);
            }
            rows.notifyDataSetChanged();
            for (int i = 0; i < visible.size(); i++) list.setItemChecked(i, checked[visible.get(i)]);
        };
        list.setOnItemClickListener((parent, view, index, rowId) ->
                checked[visible.get(index)] = list.isItemChecked(index));
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) { filter.run(); }
            public void afterTextChanged(Editable s) {}
        });
        filter.run();
        AlertDialog opened = dialog.create();
        opened.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        opened.show();
        opened.getWindow().setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);

    }

    private void confirmUndo() {
        work(
                () -> {
                    String key = InventoryBatch.latest(ledger.getReadableDatabase());
                    if (key == null) {
                        error("No active inventory import to undo");
                        return;
                    }
                    JSONObject a = InventoryBatch.read(ledger.getReadableDatabase(), key);
                    render(
                            () ->
                                    new AlertDialog.Builder(this)
                                            .setTitle("Undo reviewed import?")
                                            .setMessage(
                                                    (a.has("removed")
                                                                    ? "Restore the prior assignment"
                                                                            + " from "
                                                                    : a.optJSONArray("changes")
                                                                                    .length()
                                                                            + " additions from ")
                                                            + when(a.optLong("time"))
                                                            + ". Later edits are checked before"
                                                            + " undo.")
                                            .setPositiveButton(
                                                    "Undo change",
                                                    (d, w) ->
                                                            work(
                                                                    () -> {
                                                                        InventoryBatch.undo(
                                                                                ledger
                                                                                        .getWritableDatabase(),
                                                                                key);
                                                                        render(
                                                                                () -> {
                                                                                    engine
                                                                                            .invalidate();
                                                                                    refresh();
                                                                                });
                                                                    }))
                                            .setNegativeButton("Cancel", null)
                                            .show());
                });
    }

    private void chooseSite() {
        work(
                () -> {
                    List<JSONObject> rows = LiveRegistry.references(ledger.getReadableDatabase());
                    String[] labels = new String[rows.size()];
                    for (int i = 0; i < labels.length; i++)
                        labels[i] =
                                rows.get(i).optString("site")
                                        + " · "
                                        + rows.get(i).optString("name");
                    render(
                            () ->
                                    new AlertDialog.Builder(this)
                                            .setTitle("Where is the receiver?")
                                            .setItems(
                                                    labels,
                                                    (d, i) -> {
                                                        getSharedPreferences("live-awareness", 0)
                                                                .edit()
                                                                .putLong(
                                                                        "reference",
                                                                        rows.get(i).optLong("id"))
                                                                .apply();
                                                        engine.invalidate();
                                                        refresh();
                                                    })
                                            .setPositiveButton(
                                                    "Manage sites",
                                                    (d, w) -> BaselineManager.open(this))
                                            .setNegativeButton("Cancel", null)
                                            .show());
                });
    }

    private void saveVisit() {
        if (ref <= 0) {
            chooseSite();
            return;
        }
        long selected = ref;
        new AlertDialog.Builder(this)
                .setTitle("Save fresh sightings at " + site + "?")
                .setMessage(
                        "Only fresh measured identities enter this visit. Repeat sightings build a"
                                + " local place history. The registry and approved expectations are"
                                + " separate.")
                .setPositiveButton(
                        "Save visit",
                        (d, w) -> {
                            EnvironmentState captured = live;
                            work(
                                    () -> {
                                        int n =
                                                SiteVisits.save(
                                                        ledger.getWritableDatabase(),
                                                        selected,
                                                        captured,
                                                        System.currentTimeMillis());
                                        error(n + " fresh identities recorded at this site");
                                    });
                        })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private String historyLabel(long selected, String fallback) {
        return getSharedPreferences("inventory-survey-links", MODE_PRIVATE)
                .getString("ref/" + selected, fallback);
    }

    private void linkHistory() {
        if (ref <= 0) { chooseSite(); return; }
        JSONObject visits = metadata.optJSONObject("site_visits");
        if (visits == null || visits.length() == 0) {
            message("Imported survey history", "Review and save an inventory with site-tagged surveys first.");
            return;
        }
        long selected = ref;
        String place = site;
        List<String> names = new ArrayList<>();
        visits.keys().forEachRemaining(names::add);
        Collections.sort(names);
        String[] labels = new String[names.size() + 1];
        for (int i = 0; i < names.size(); i++) labels[i] = names.get(i);
        labels[names.size()] = "Use matching site name";
        new AlertDialog.Builder(this).setTitle("Survey history for " + place)
                .setItems(labels, (d, i) -> {
                    android.content.SharedPreferences.Editor edit =
                            getSharedPreferences("inventory-survey-links", MODE_PRIVATE).edit();
                    if (i == names.size()) edit.remove("ref/" + selected);
                    else edit.putString("ref/" + selected, names.get(i));
                    edit.apply();
                    refresh();
                }).setNegativeButton("Cancel", null).show();
    }

    private void compareVisit() {
        if (ref <= 0) {
            chooseSite();
            return;
        }
        long selected = ref, now = System.currentTimeMillis();
        EnvironmentState snapshot = live;
        String place = site;
        if (snapshot == null || now < snapshot.generated || now - snapshot.generated > 15000) {
            error("Open Live and receive fresh measurements first");
            return;
        }
        work(
                () -> {
                    JSONObject prior =
                            InventoryBatch.read(
                                    ledger.getReadableDatabase(), SiteVisits.PREFIX + selected);
                    JSONObject history =
                            prior == null ? new JSONObject() : prior.getJSONObject("identities");
                    JSONObject imported = metadata.optJSONObject("site_visits");
                    JSONObject surveys = imported == null ? null : imported.optJSONObject(historyLabel(selected, place));
                    Set<String> coveredRoles = new HashSet<>();
                    for (JSONObject reference : new JSONObject[] {history, surveys}) {
                        if (reference == null) continue;
                        reference.keys().forEachRemaining(key -> {
                            int split = key.indexOf('|');
                            if (split > 0) coveredRoles.add(key.substring(0, split));
                        });
                    }
                    List<String> newest = new ArrayList<>(), repeat = new ArrayList<>(), uncovered = new ArrayList<>();
                    for (Map.Entry<String, JSONObject> entry : snapshot.current.entrySet()) {
                        JSONObject row = entry.getValue();
                        String key = entry.getKey();
                        long seen = row.optLong("at");
                        if (!RfEvidence.localRf(row)
                                || !RfEvidence.recent(
                                        seen, now, RfEvidence.freshFor(row.optString("src"))))
                            continue;
                        boolean earlier = history.has(key) || (surveys != null && surveys.has(key));
                        boolean comparable = coveredRoles.contains(AssetRegistry.protocol(row.optString("src")));
                        String label = earlier ? "Previously seen" : comparable ? "New to saved visits"
                                : "No saved history for this radio";
                        String line =
                                label
                                        + " · "
                                        + key
                                        + "\n"
                                        + row.optString(
                                                "asset_name", row.optString("name", "Unnamed"))
                                        + " · "
                                        + when(seen);
                        (earlier ? repeat : comparable ? newest : uncovered).add(line);
                    }
                    Collections.sort(newest);
                    Collections.sort(repeat);
                    Collections.sort(uncovered);
                    int newCount = newest.size();
                    newest.addAll(repeat);
                    newest.addAll(uncovered);
                    render(
                            () -> {
                                if (newest.isEmpty()) {
                                    message(
                                            place,
                                            "No fresh signals in the current receiver view.");
                                    return;
                                }
                                new AlertDialog.Builder(this)
                                        .setTitle(
                                                place
                                                        + " · "
                                                        + newCount
                                                        + " new to saved visits, "
                                                        + repeat.size()
                                                        + " previously seen"
                                                        + (uncovered.isEmpty() ? "" : ", " + uncovered.size()
                                                                + " without comparable site history"))
                                        .setItems(
                                                newest.toArray(new String[0]),
                                                (d, i) ->
                                                        message("Measured sighting", newest.get(i)))
                                        .setNegativeButton("Close", null)
                                        .show();
                            });
                });
    }

    private void siteSightings() {
        if (ref <= 0) {
            chooseSite();
            return;
        }
        long selected = ref;
        String label = site;
        work(
                () -> {
                    JSONObject d =
                            InventoryBatch.read(
                                    ledger.getReadableDatabase(), SiteVisits.PREFIX + selected);
                    JSONObject ids = d == null ? new JSONObject() : d.getJSONObject("identities");
                    List<String> lines = new ArrayList<>();
                    Iterator<String> iter = ids.keys();
                    while (iter.hasNext()) {
                        String key = iter.next();
                        JSONObject v = ids.getJSONObject(key);
                        lines.add(
                                key
                                        + "\n"
                                        + v.optInt("visits")
                                        + " visit windows · last "
                                        + when(v.optLong("last")));
                    }
                    Collections.sort(lines);
                    JSONObject sites = metadata.optJSONObject("site_visits");
                    JSONObject imported = sites == null ? null : sites.optJSONObject(historyLabel(selected, label));
                    if (imported != null) {
                        Iterator<String> keys = imported.keys();
                        while (keys.hasNext()) {
                            String k = keys.next();
                            lines.add(
                                    k
                                            + "\n"
                                            + imported.optInt(k)
                                            + " owner-tagged historical surveys");
                        }
                    }
                    render(
                            () -> {
                                if (lines.isEmpty())
                                    message(
                                            label,
                                            "No measured visits have been saved for this profile.");
                                else
                                    new AlertDialog.Builder(this)
                                            .setTitle(label + " · sightings")
                                            .setItems(
                                                    lines.toArray(new String[0]),
                                                    (dlg, i) ->
                                                            message("Site evidence", lines.get(i)))
                                            .setNegativeButton("Done", null)
                                            .show();
                            });
                });
    }

    private void manual() {
        RegistryForms.chooseAsset(
                this, ledger, worker, "Select your Apple or Roku device", this::manualForm);
    }

    private void manualForm(JSONObject asset) {
        LinearLayout f = RegistryForms.form(this);
        EditText name =
                RegistryForms.input(
                        f, "Friendly device name", asset == null ? "" : asset.optString("name"));
        name.setEnabled(asset == null);
        Spinner kind =
                RegistryForms.options(
                        f,
                        "Address shown by device",
                        "Wi-Fi hardware",
                        "Private Wi-Fi address for this network",
                        "Bluetooth controller",
                        "Ethernet");
        EditText addr = RegistryForms.input(f, "Exact address from device settings", ""),
                network = RegistryForms.input(f, "Network name for private Wi-Fi", ""),
                note =
                        RegistryForms.input(
                                f, "Evidence, for example Settings > General > About", "");
        AlertDialog dlg =
                new AlertDialog.Builder(this)
                        .setTitle("Record a device setting")
                        .setView(RegistryForms.scroll(this, f))
                        .setPositiveButton("Save", null)
                        .setNegativeButton("Cancel", null)
                        .create();
        dlg.setOnShowListener(
                x ->
                        dlg.getButton(-1)
                                .setOnClickListener(
                                        v -> {
                                            try {
                                                int type = kind.getSelectedItemPosition();
                                                String p =
                                                        type == 2
                                                                ? AssetRegistry.CONTROLLER
                                                                : AssetRegistry.CLIENT;
                                                String
                                                        address =
                                                                AssetRegistry.address(
                                                                        p,
                                                                        addr.getText().toString()),
                                                        ssid =
                                                                AssetRegistry.text(
                                                                        network.getText()
                                                                                .toString(),
                                                                        32,
                                                                        type == 1);
                                                JSONObject e =
                                                        new JSONObject()
                                                                .put(
                                                                        "confirmed_at",
                                                                        System.currentTimeMillis())
                                                                .put(
                                                                        "note",
                                                                        AssetRegistry.text(
                                                                                note.getText()
                                                                                        .toString(),
                                                                                512,
                                                                                true))
                                                                .put(
                                                                        "label",
                                                                        kind.getSelectedItem())
                                                                .put(
                                                                        "source_registry",
                                                                        "Owner device settings")
                                                                .put(
                                                                        "address_role",
                                                                        new String[] {
                                                                                    "hardware",
                                                                                    "private_network",
                                                                                    "controller",
                                                                                    "hardware"
                                                                                }
                                                                                [type]);
                                                if (type != 2)
                                                    e.put("medium", type == 3 ? "ethernet" : "wifi")
                                                            .put("allowed", false)
                                                            .put("network", ssid);
                                                JSONObject b =
                                                        AssetRegistry.entry(
                                                                asset == null
                                                                        ? UUID.randomUUID()
                                                                                .toString()
                                                                        : asset.getString("id"),
                                                                AssetRegistry.text(
                                                                        name.getText().toString(),
                                                                        80,
                                                                        true),
                                                                p,
                                                                address,
                                                                "verified",
                                                                "",
                                                                e);
                                                JSONObject doc =
                                                        new JSONObject()
                                                                .put(
                                                                        "schema",
                                                                        InventoryBatch.SCHEMA)
                                                                .put(
                                                                        "assets",
                                                                        b.getJSONArray("assets"))
                                                                .put(
                                                                        "run_id",
                                                                        "manual-device-setting");
                                                JSONArray choices = InventoryBatch.choices(doc);
                                                work(
                                                        () -> {
                                                            InventoryBatch.apply(
                                                                    ledger.getWritableDatabase(),
                                                                    doc,
                                                                    choices);
                                                            render(
                                                                    () -> {
                                                                        dlg.dismiss();
                                                                        engine.invalidate();
                                                                        refresh();
                                                                    });
                                                        });
                                            } catch (Exception e) {
                                                error(e.getMessage());
                                            }
                                        }));
        dlg.show();
    }
}
