package com.digitaldropkick.pocket;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.text.*;
import android.widget.*;

import org.json.*;

import java.util.*;
import java.util.concurrent.*;

/** One site, staged interface selections, explicit review and a reversible membership edit. */
public final class BaselineManager extends Activity {
    static void open(Activity a) {
        a.startActivity(new Intent(a, BaselineManager.class));
    }

    static void open(Activity a, JSONObject e) {
        a.startActivity(
                new Intent(a, BaselineManager.class)
                        .putExtra("exact", ObservationWindow.identity(e))
                        .putExtra("seen", e.optLong("at")));
    }

    private EnvironmentEngine engine;
    private PocketUi ui;
    private SharedPreferences prefs;
    private LinearLayout choices;
    private TextView siteTitle, note, staged;
    private long ref;
    private int offset;
    private String search = "",
            filter = "All",
            view = "All candidates",
            sid = "",
            preselect = "",
            modeNote = "";
    private final Set<String> selected = new LinkedHashSet<>();
    private Map<String, Long> membership = Collections.emptyMap();
    private final Map<String, Entry> candidates = new TreeMap<>();
    private List<JSONObject> references = Collections.emptyList();
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private int request;
    private boolean writing;
    private static final int PAGE = 35;

    private static final class Entry {
        String id, name = "", asset = "";
        long at;
        int mhz;
        boolean verified, current, historical;

        Entry(String id) {
            this.id = id;
        }
    }

    @Override
    public void onCreate(Bundle b) {
        super.onCreate(b);
        engine = EnvironmentEngine.get(this);
        prefs = getSharedPreferences("live-awareness", 0);
        ref = prefs.getLong("reference", 0);
        preselect = getIntent().getStringExtra("exact");
        if (preselect == null) preselect = "";
        if (b != null) {
            ref = b.getLong("ref", ref);
            sid = b.getString("sid", "");
            view = b.getString("view", view);
            preselect = "";
            selected.addAll(b.getStringArrayList("chosen"));
        }
        ui = new PocketUi(this, "Baseline Manager", this::finish);
        setContentView(ui.root);
        ui.button(ui.body,"Locations / Baselines",true,()->LocationActivity.open(this));
        siteTitle = ui.info(ui.body, "Loading site…");
        siteTitle.setTextSize(20);
        ui.pair(ui.body, "Select site", this::sites, "Create site", this::create);
        EditText q = RegistryForms.input(ui.body, "Search equipment or address", "");
        q.setSingleLine(true);
        q.addTextChangedListener(
                new TextWatcher() {
                    public void beforeTextChanged(CharSequence x, int a, int b, int c) {}

                    public void onTextChanged(CharSequence x, int a, int b, int c) {
                        search = x.toString().trim().toLowerCase(Locale.ROOT);
                        offset = 0;
                        draw();
                    }

                    public void afterTextChanged(Editable e) {}
                });
        ui.pair(
                ui.body,
                "Candidate source",
                () ->
                        choose(
                                "Candidate source",
                                new String[] {
                                    "All candidates",
                                    "Current observations",
                                    "Site members",
                                    "Verified registry",
                                    "Saved survey"
                                },
                                n -> {
                                    if ("Saved survey".equals(n)) surveys();
                                    else {
                                        view = n;
                                        offset = 0;
                                        draw();
                                    }
                                }),
                "Protocol",
                () ->
                        choose(
                                "Filter protocol",
                                new String[] {
                                    "All", "ble", "wifi", "classic", "lora", "network_client"
                                },
                                n -> {
                                    filter = n;
                                    offset = 0;
                                    draw();
                                }));
        ui.pair(
                ui.body,
                "Select equipment interfaces",
                this::assets,
                "Import saved survey",
                this::surveys);
        ui.pair(
                ui.body,
                "Link selected survey to site",
                this::linkSurvey,
                "Site survey history",
                this::siteSurveys);
        note = ui.info(ui.body, "");
        staged = ui.info(ui.body, "");
        ui.pair(
                ui.body,
                "Review additions",
                () -> review(true),
                "Review removals",
                () -> review(false));
        ui.button(ui.body, "Undo latest membership edit", false, this::undo);
        choices = ui.column();
        ui.body.addView(choices);
        load();
    }

    @Override
    protected void onStart() {
        super.onStart();
        engine.attach(this, null);
    }

    @Override
    protected void onStop() {
        engine.detach(this, null);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        request++;
        io.shutdown();
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putLong("ref", ref);
        b.putString("sid", sid);
        b.putString("view", view);
        b.putStringArrayList("chosen", new ArrayList<>(selected));
    }

    private void choose(
            String title, String[] options, java.util.function.Consumer<String> picked) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(options, (d, i) -> picked.accept(options[i]))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private String caption(Entry e) {
        return (e.name.isEmpty() ? e.id : e.name + " · " + e.id);
    }

    private void sites() {
        String[] names = new String[references.size()];
        for (int i = 0; i < names.length; i++) names[i] = LiveRegistry.title(references.get(i));
        if (names.length == 0) {
            create();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Select site baseline")
                .setItems(names, (d, i) -> site(references.get(i).optLong("id")))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void site(long id) {
        selected.clear();
        sid = "";
        if ("Saved survey".equals(view)) view = "All candidates";
        ref = id;
        prefs.edit().putLong("reference", id).apply();
        offset = 0;
        engine.invalidate();
        load();
    }

    private void create() {
        EditText name = new EditText(this);
        name.setHint("Site name");
        new AlertDialog.Builder(this)
                .setTitle("Create local site")
                .setView(name)
                .setPositiveButton(
                        "Create",
                        (d, w) -> {
                            String n = name.getText().toString().trim();
                            io.execute(
                                    () -> {
                                        try {
                                            long id =
                                                    LiveRegistry.reference(
                                                            engine.disk.getWritableDatabase(),
                                                            n,
                                                            "Expected equipment",
                                                            "operator");
                                            runOnUiThread(
                                                    () -> {
                                                        if (!isDestroyed()) site(id);
                                                    });
                                        } catch (Exception e) {
                                            error(e);
                                        }
                                    });
                        })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void error(Exception e) {
        runOnUiThread(
                () -> {
                    if (!isDestroyed()) {
                        writing = false;
                        modeNote =
                                e instanceof JSONException
                                        ? e.getMessage()
                                        : "Could not read or save this selection.";
                        draw();
                    }
                });
    }

    private void load() {
        int token = ++request;
        long localRef = ref;
        String session = sid;
        EnvironmentState state = engine.latest;
        io.execute(
                () -> {
                    try {
                        SQLiteDatabase db = engine.disk.getReadableDatabase();
                        List<JSONObject> refs = LiveRegistry.references(db);
                        Map<String, Long> members = SiteChanges.members(db, localRef);
                        Map<String, Entry> data = new TreeMap<>();
                        for (String id : members.keySet()) data.put(id, new Entry(id));
                        try (Cursor c =
                                db.rawQuery(
                                        "SELECT i.protocol,i.addr,a.name,a.id FROM asset_identity i"
                                            + " JOIN asset a ON a.id=i.asset_id WHERE"
                                            + " i.confidence='verified' ORDER BY a.name",
                                        null)) {
                            while (c.moveToNext()) {
                                String id = c.getString(0) + "|" + c.getString(1);
                                Entry e = data.computeIfAbsent(id, Entry::new);
                                e.verified = true;
                                e.name = c.getString(2);
                                e.asset = c.getString(3);
                            }
                        }
                        if (state != null)
                            for (String id : state.observed) {
                                JSONObject row = state.sourcesByIdentity.get(id).get(0);
                                Entry e = data.computeIfAbsent(id, Entry::new);
                                e.current = true;
                                e.at = row.optLong("at");
                                e.mhz = row.optInt("mhz");
                                if (e.name.isEmpty()) e.name = row.optString("name");
                            }
                        if (!session.isEmpty())
                            try (Cursor c =
                                    db.rawQuery(
                                            "SELECT src,radio_addr,max(t) FROM observation WHERE"
                                                + " sid=? AND category IN"
                                                + " ('advertisement','platform_update','classic_response','fresh','beacon','historical_import','dwell_summary')"
                                                + " GROUP BY src,radio_addr",
                                            new String[] {session})) {
                                while (c.moveToNext()) {
                                    String prot = AssetRegistry.protocol(c.getString(0));
                                    if (prot.isEmpty()) continue;
                                    String id = prot + "|" + c.getString(1);
                                    Entry e = data.computeIfAbsent(id, Entry::new);
                                    e.historical = true;
                                    if (c.getLong(2) > e.at) {
                                        e.at = c.getLong(2);
                                        e.mhz = 0;
                                    }
                                }
                            }
                        runOnUiThread(
                                () -> {
                                    if (isDestroyed() || request != token) return;
                                    membership = members;
                                    references = refs;
                                    candidates.clear();
                                    candidates.putAll(data);
                                    if (!preselect.isEmpty()) {
                                        Entry e = candidates.computeIfAbsent(preselect, Entry::new);
                                        e.at = Math.max(e.at, getIntent().getLongExtra("seen", 0));
                                        selected.add(preselect);
                                        preselect = "";
                                    }
                                    draw();
                                });
                    } catch (Exception e) {
                        error(e);
                    }
                });
    }

    private void draw() {
        if (choices == null) return;
        String title = "Choose a site";
        for (JSONObject r : references) if (r.optLong("id") == ref) title = LiveRegistry.title(r);
        siteTitle.setText(title + " · " + membership.size() + " expectations");
        staged.setText(selected.size() + " selected · " + view + " · " + filter);
        note.setText(modeNote);
        choices.removeAllViews();
        List<Entry> visible = new ArrayList<>();
        for (Entry e : candidates.values()) {
            if (!"All".equals(filter) && !e.id.startsWith(filter + "|")) continue;
            if (!caption(e).toLowerCase(Locale.ROOT).contains(search)) continue;
            if (view.equals("Site members") && !membership.containsKey(e.id)
                    || view.equals("Verified registry") && !e.verified
                    || view.equals("Current observations") && !e.current
                    || view.equals("Saved survey") && !e.historical) continue;
            visible.add(e);
        }
        EnvironmentState state = engine.latest;
        for (int i = offset; i < Math.min(offset + PAGE, visible.size()); i++) {
            Entry e = visible.get(i);
            boolean expected = membership.containsKey(e.id);
            String status =
                    expected
                            ? (e.current
                                    ? "Expected · recently observed"
                                    : state == null || !state.covered(e.id)
                                            ? "Expected · insufficient receiver coverage"
                                            : "Expected · no recent reception")
                            : (e.current
                                    ? "Observed outside site expectations"
                                    : e.historical
                                            ? "Historical observation"
                                            : "Registry candidate");
            CheckBox box = new CheckBox(this);
            box.setMinHeight(ui.dp(54));
            box.setText(
                    caption(e)
                            + "\n"
                            + status
                            + " · "
                            + (e.verified ? "Verified equipment" : "Unclassified ownership"));
            box.setChecked(selected.contains(e.id));
            choices.addView(box);
            box.setOnCheckedChangeListener(
                    (v, on) -> {
                        if (on) selected.add(e.id);
                        else selected.remove(e.id);
                        staged.setText(selected.size() + " selected · " + view + " · " + filter);
                    });
        }
        if (visible.isEmpty()) ui.info(choices, "No matching interfaces.");
        if (offset > 0)
            ui.button(
                    choices,
                    "Previous interfaces",
                    false,
                    () -> {
                        offset = Math.max(0, offset - PAGE);
                        draw();
                    });
        if (offset + PAGE < visible.size())
            ui.button(
                    choices,
                    "More interfaces",
                    false,
                    () -> {
                        offset += PAGE;
                        draw();
                    });
        ui.button(choices, "Refresh candidates", false, this::load);
    }

    private void assets() {
        Map<String, List<Entry>> assets = new LinkedHashMap<>();
        for (Entry e : candidates.values())
            if (e.verified) assets.computeIfAbsent(e.asset, k -> new ArrayList<>()).add(e);
        List<List<Entry>> groups = new ArrayList<>(assets.values());
        String[] names = new String[groups.size()];
        for (int i = 0; i < names.length; i++)
            names[i] =
                    groups.get(i).get(0).name
                            + " · "
                            + groups.get(i).size()
                            + " verified interfaces";
        new AlertDialog.Builder(this)
                .setTitle("Select equipment")
                .setItems(
                        names,
                        (d, i) -> {
                            List<Entry> rows = groups.get(i);
                            String[] labels = new String[rows.size()];
                            boolean[] checked = new boolean[rows.size()];
                            for (int j = 0; j < rows.size(); j++) {
                                labels[j] = rows.get(j).id;
                                checked[j] = selected.contains(labels[j]);
                            }
                            new AlertDialog.Builder(this)
                                    .setTitle("Choose verified interfaces")
                                    .setMultiChoiceItems(
                                            labels, checked, (v, j, on) -> checked[j] = on)
                                    .setPositiveButton(
                                            "Stage selection",
                                            (v, w) -> {
                                                for (int j = 0; j < labels.length; j++) {
                                                    if (checked[j]) selected.add(labels[j]);
                                                    else selected.remove(labels[j]);
                                                }
                                                draw();
                                            })
                                    .setNegativeButton("Cancel", null)
                                    .show();
                        })
                .setNegativeButton("Close", null)
                .show();
    }

    private void surveys() {
        io.execute(
                () -> {
                    try {
                        List<String> ids = new ArrayList<>(), labels = new ArrayList<>();
                        try (Cursor c =
                                engine.disk
                                        .getReadableDatabase()
                                        .rawQuery(
                                                "SELECT sid,group_concat(DISTINCT src),max(t) FROM"
                                                        + " observation WHERE sid<>'' GROUP BY sid"
                                                        + " ORDER BY max(t) DESC",
                                                null)) {
                            while (c.moveToNext()) {
                                ids.add(c.getString(0));
                                labels.add(
                                        c.getString(1)
                                                + " · "
                                                + new Date(c.getLong(2))
                                                + "\n"
                                                + c.getString(0));
                            }
                        }
                        runOnUiThread(
                                () -> {
                                    if (isDestroyed()) return;
                                    AlertDialog.Builder b =
                                            new AlertDialog.Builder(this)
                                                    .setTitle("Saved survey candidates");
                                    if (ids.isEmpty()) b.setMessage("No saved observations.");
                                    else
                                        b.setItems(
                                                labels.toArray(new String[0]),
                                                (v, i) -> {
                                                    sid = ids.get(i);
                                                    view = "Saved survey";
                                                    offset = 0;
                                                    load();
                                                });
                                    b.setNegativeButton("Cancel", null).show();
                                });
                    } catch (Exception e) {
                        error(e);
                    }
                });
    }

    private void linkSurvey() {
        if (ref <= 0) {
            sites();
            return;
        }
        if (sid.isEmpty()) {
            modeNote = "Choose a saved survey, then link it here.";
            draw();
            surveys();
            return;
        }
        long site = ref;
        String survey = sid;
        new AlertDialog.Builder(this)
                .setTitle("Link survey to this site?")
                .setMessage(
                        siteTitle.getText()
                                + "\n"
                                + survey
                                + "\nOnly the survey history link will be saved.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Link survey", (d, w) -> surveyLink(site, survey, true))
                .show();
    }

    private void surveyLink(long site, String survey, boolean add) {
        io.execute(
                () -> {
                    try {
                        SQLiteDatabase db = engine.disk.getWritableDatabase();
                        if (add)
                            db.execSQL(
                                    "INSERT OR IGNORE INTO site_survey(ref,sid,linked_at) "
                                            + "SELECT id,?,? FROM site_reference WHERE id=? AND EXISTS "
                                            + "(SELECT 1 FROM observation WHERE sid=?)",
                                    new Object[] {
                                        survey, System.currentTimeMillis(), site, survey
                                    });
                        else
                            db.delete(
                                    "site_survey",
                                    "ref=? AND sid=?",
                                    new String[] {"" + site, survey});
                        try (Cursor c =
                                db.rawQuery(
                                        "SELECT 1 FROM site_survey WHERE ref=? AND sid=?",
                                        new String[] {"" + site, survey})) {
                            if (c.moveToFirst() != add)
                                throw new JSONException("Site or saved survey is unavailable.");
                        }
                        runOnUiThread(
                                () -> {
                                    if (!isDestroyed() && ref == site) {
                                        modeNote =
                                                add
                                                        ? "Survey linked to this site."
                                                        : "Survey link removed.";
                                        draw();
                                    }
                                });
                    } catch (Exception e) {
                        error(e);
                    }
                });
    }

    private void siteSurveys() {
        if (ref <= 0) {
            sites();
            return;
        }
        long site = ref;
        io.execute(
                () -> {
                    List<String> ids = new ArrayList<>(), titles = new ArrayList<>();
                    try (Cursor c =
                            engine.disk
                                    .getReadableDatabase()
                                    .rawQuery(
                                            "SELECT s.sid,group_concat(DISTINCT o.src),max(o.t),count(o.k) FROM site_survey s "
                                                    + "LEFT JOIN observation o ON o.sid=s.sid WHERE s.ref=? GROUP BY s.sid "
                                                    + "ORDER BY max(o.t) DESC",
                                            new String[] {"" + site})) {
                        while (c.moveToNext()) {
                            ids.add(c.getString(0));
                            titles.add(
                                    c.getString(1)
                                            + " · "
                                            + c.getLong(3)
                                            + " records\n"
                                            + new Date(c.getLong(2)));
                        }
                        runOnUiThread(
                                () -> {
                                    if (isDestroyed() || ref != site) return;
                                    AlertDialog.Builder d =
                                            new AlertDialog.Builder(this)
                                                    .setTitle("Site survey history");
                                    if (ids.isEmpty())
                                        d.setMessage("No surveys linked to this site yet.");
                                    else
                                        d.setItems(
                                                titles.toArray(new String[0]),
                                                (v, i) -> {
                                                    String survey = ids.get(i);
                                                    new AlertDialog.Builder(this)
                                                            .setTitle(titles.get(i))
                                                            .setMessage(survey)
                                                            .setPositiveButton(
                                                                    "Inspect identities",
                                                                    (x, y) -> {
                                                                        sid = survey;
                                                                        view = "Saved survey";
                                                                        offset = 0;
                                                                        load();
                                                                    })
                                                            .setNeutralButton(
                                                                    "Remove link",
                                                                    (x, y) ->
                                                                            surveyLink(
                                                                                    site, survey,
                                                                                    false))
                                                            .setNegativeButton("Close", null)
                                                            .show();
                                                });
                                    d.setNegativeButton("Close", null).show();
                                });
                    } catch (Exception e) {
                        error(e);
                    }
                });
    }

    private void review(boolean add) {
        if (ref <= 0) {
            sites();
            return;
        }
        Map<String, Long> plus = new TreeMap<>();
        if (add)
            for (String id : selected) {
                Entry e = candidates.get(id);
                if (e != null) plus.put(id, e.at);
            }
        try {
            JSONArray changes = SiteChanges.diff(membership, plus, add ? Collections.emptySet() : selected);
            for (int i = 0; add && i < changes.length(); i++) {
                JSONObject change = changes.getJSONObject(i);
                Entry e = candidates.get(change.getString("protocol") + "|" + change.getString("addr"));
                if (e != null && e.mhz > 0) change.put("mhz", e.mhz);
            }
            confirm(changes, false, 0);
        } catch (Exception e) {
            error(e);
        }
    }

    private void undo() {
        long target = ref;
        io.execute(
                () -> {
                    try (Cursor c =
                            engine.disk
                                    .getReadableDatabase()
                                    .rawQuery(
                                            "SELECT id,body FROM site_edit WHERE ref=? AND undone=0"
                                                + " ORDER BY id DESC LIMIT 1",
                                            new String[] {"" + target})) {
                        if (!c.moveToFirst()) {
                            error(new JSONException("No reviewed change to undo for this site."));
                            return;
                        }
                        long edit = c.getLong(0);
                        JSONArray changes = new JSONArray(c.getString(1));
                        runOnUiThread(
                                () -> {
                                    if (!isDestroyed() && ref == target)
                                        confirm(changes, true, edit);
                                });
                    } catch (Exception e) {
                        error(e);
                    }
                });
    }

    private void confirm(JSONArray diff, boolean undo, long edit) {
        if (writing) return;
        if (diff.length() == 0) {
            modeNote = "No changes to this site's membership.";
            draw();
            return;
        }
        StringBuilder b = new StringBuilder(siteTitle.getText()).append("\n");
        for (int i = 0; i < diff.length(); i++) {
            JSONObject e = diff.optJSONObject(i);
            b.append(e.optBoolean(undo ? "before" : "after") ? "\nAdd  " : "\nRemove  ")
                    .append(e.optString("protocol"))
                    .append(" · ")
                    .append(e.optString("addr"));
        }
        long target = ref;
        new AlertDialog.Builder(this)
                .setTitle(undo ? "Review undo" : "Review site changes")
                .setMessage(b.toString())
                .setNegativeButton("Cancel", null)
                .setPositiveButton(
                        "Confirm " + diff.length() + " changes",
                        (v, w) -> {
                            writing = true;
                            io.execute(
                                    () -> {
                                        try {
                                            SiteChanges.apply(
                                                    engine.disk.getWritableDatabase(),
                                                    target,
                                                    diff,
                                                    undo,
                                                    edit);
                                            engine.invalidate();
                                            runOnUiThread(
                                                    () -> {
                                                        if (isDestroyed()) return;
                                                        writing = false;
                                                        selected.clear();
                                                        modeNote =
                                                                undo
                                                                        ? "Membership edit undone."
                                                                        : "Membership changes"
                                                                              + " saved.";
                                                        load();
                                                    });
                                        } catch (Exception e) {
                                            error(e);
                                        }
                                    });
                        })
                .show();
    }
}
