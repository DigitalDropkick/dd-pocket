package com.digitaldropkick.pocket;

import android.app.*;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.widget.*;

import org.json.*;

import java.util.*;
import java.util.concurrent.Executor;

final class SiteReview {
    static void open(
            Activity a,
            RfLedger db,
            Executor worker,
            SharedPreferences prefs,
            Collection<JSONObject> rows) {
        long ref = prefs.getLong("reference", 0);
        if (ref <= 0) {
            RegistryForms.error(a, "Choose or create a site baseline first.");
            return;
        }
        List<JSONObject> measured = new ArrayList<>(rows);
        worker.execute(
                () -> {
                    try {
                        SQLiteDatabase sql = db.getReadableDatabase();
                        JSONObject profile = null;
                        for (JSONObject r : LiveRegistry.references(sql))
                            if (r.optLong("id") == ref) profile = r;
                        if (profile == null) throw new JSONException("Reference unavailable");
                        JSONObject selected = profile;
                        String note = "";
                        try (Cursor c =
                                sql.rawQuery(
                                        "SELECT note FROM site_note WHERE ref=?",
                                        new String[] {"" + ref})) {
                            if (c.moveToFirst()) note = c.getString(0);
                        }
                        final String savedNote = note;
                        a.runOnUiThread(
                                () -> {
                                    LinearLayout form = RegistryForms.form(a);
                                    EditText site = new EditText(a);
                                    site.setSingleLine();
                                    site.setText("canonical".equals(selected.optString("origin"))
                                            ? CanonicalSites.display(selected.optString("site")) : selected.optString("site"));
                                    site.setContentDescription("Site name");
                                    form.addView(site);
                                    EditText name = new EditText(a);
                                    name.setSingleLine();
                                    name.setText(selected.optString("name"));
                                    name.setContentDescription("Baseline name");
                                    form.addView(name);
                                    EditText edit = new EditText(a);
                                    edit.setText(savedNote);
                                    edit.setHint("Private site notes");
                                    form.addView(edit);
                                    String origin = selected.optString("origin");
                                    // Live and Baseline Manager both create owner-editable references.
                                    boolean local = "local".equals(origin) || "operator".equals(origin);
                                    site.setEnabled(local);
                                    name.setEnabled(local);
                                    Button history = new Button(a);
                                    history.setText("Compare with a saved revision");
                                    form.addView(history);
                                    history.setOnClickListener(
                                            v -> revisions(a, db, worker, ref, measured));
                                    new AlertDialog.Builder(a)
                                            .setTitle("Site profile")
                                            .setView(RegistryForms.scroll(a, form))
                                            .setPositiveButton(
                                                    "Save profile",
                                                    (d, w) -> {
                                                        String s = site.getText().toString(),
                                                                n = name.getText().toString(),
                                                                notes = edit.getText().toString();
                                                        worker.execute(
                                                                () -> {
                                                                    try {
                                                                        SQLiteDatabase writable =
                                                                                db
                                                                                        .getWritableDatabase();
                                                                        writable.beginTransaction();
                                                                        try {
                                                                            if (local)
                                                                                writable.execSQL(
                                                                                        "UPDATE"
                                                                                            + " site_reference"
                                                                                            + " SET site=?,name=?"
                                                                                            + " WHERE"
                                                                                            + " id=?"
                                                                                            + " AND origin=?",
                                                                                        new Object
                                                                                                [] {
                                                                                            AssetRegistry
                                                                                                    .text(
                                                                                                            s,
                                                                                                            80,
                                                                                                            true),
                                                                                            AssetRegistry
                                                                                                    .text(
                                                                                                            n,
                                                                                                            80,
                                                                                                            true),
                                                                                            ref,
                                                                                            origin
                                                                                        });
                                                                            writable.execSQL(
                                                                                    "INSERT OR"
                                                                                        + " REPLACE"
                                                                                        + " INTO"
                                                                                        + " site_note"
                                                                                        + " VALUES(?,?)",
                                                                                    new Object[] {
                                                                                        ref,
                                                                                        AssetRegistry
                                                                                                .text(
                                                                                                        notes,
                                                                                                        1000,
                                                                                                        false)
                                                                                    });
                                                                            writable
                                                                                    .setTransactionSuccessful();
                                                                        } finally {
                                                                            writable
                                                                                    .endTransaction();
                                                                        }
                                                                        EnvironmentEngine.get(a).invalidate();
                                                                    } catch (Exception e) {
                                                                        RegistryForms.error(
                                                                                a,
                                                                                "Could not save"
                                                                                    + " this name"
                                                                                    + " or note."
                                                                                    + " Check for a"
                                                                                    + " duplicate"
                                                                                    + " reference.");
                                                                    }
                                                                });
                                                    })
                                            .setNeutralButton(
                                                    "Freeze revision",
                                                    (d, w) -> {
                                                        new AlertDialog.Builder(a)
                                                                .setTitle(
                                                                        "Save a new comparison"
                                                                            + " revision?")
                                                                .setMessage(
                                                                        "Copy this reference's"
                                                                            + " explicit"
                                                                            + " expectations and"
                                                                            + " currently measured"
                                                                            + " values into a dated"
                                                                            + " revision. Existing"
                                                                            + " revisions are"
                                                                            + " retained.")
                                                                .setPositiveButton(
                                                                        "Save revision",
                                                                        (v, k) ->
                                                                                worker.execute(
                                                                                        () -> {
                                                                                            try {
                                                                                                SQLiteDatabase
                                                                                                        writable =
                                                                                                                db
                                                                                                                        .getWritableDatabase();
                                                                                                writable
                                                                                                        .beginTransaction();
                                                                                                try {
                                                                                                    JSONArray
                                                                                                            expected =
                                                                                                                    new JSONArray();
                                                                                                    try (Cursor
                                                                                                            c =
                                                                                                                    writable
                                                                                                                            .rawQuery(
                                                                                                                                    "SELECT"
                                                                                                                                        + " protocol,addr"
                                                                                                                                        + " FROM"
                                                                                                                                        + " site_expectation"
                                                                                                                                        + " WHERE"
                                                                                                                                        + " ref=?"
                                                                                                                                        + " ORDER"
                                                                                                                                        + " BY protocol,addr",
                                                                                                                                    new String
                                                                                                                                            [] {
                                                                                                                                        ""
                                                                                                                                                + ref
                                                                                                                                    })) {
                                                                                                        while (c
                                                                                                                .moveToNext())
                                                                                                            expected
                                                                                                                    .put(
                                                                                                                            c
                                                                                                                                            .getString(
                                                                                                                                                    0)
                                                                                                                                    + "|"
                                                                                                                                    + c
                                                                                                                                            .getString(
                                                                                                                                                    1));
                                                                                                    }
                                                                                                    JSONObject
                                                                                                            signals =
                                                                                                                    signalMap(
                                                                                                                            measured);
                                                                                                    if (signals
                                                                                                                    .length()
                                                                                                            == 0)
                                                                                                        throw new JSONException(
                                                                                                                "No recent"
                                                                                                                    + " measurements");
                                                                                                    JSONObject
                                                                                                            body =
                                                                                                                    new JSONObject()
                                                                                                                            .put(
                                                                                                                                    "expected",
                                                                                                                                    expected)
                                                                                                                            .put(
                                                                                                                                    "signals",
                                                                                                                                    signals)
                                                                                                                            .put(
                                                                                                                                    "note",
                                                                                                                                    savedNote);
                                                                                                    writable
                                                                                                            .execSQL(
                                                                                                                    "INSERT"
                                                                                                                        + " INTO"
                                                                                                                        + " site_revision(ref,t,body)"
                                                                                                                        + " VALUES(?,?,?)",
                                                                                                                    new Object
                                                                                                                            [] {
                                                                                                                        ref,
                                                                                                                        System
                                                                                                                                .currentTimeMillis(),
                                                                                                                        body
                                                                                                                                .toString()
                                                                                                                    });
                                                                                                    writable
                                                                                                            .setTransactionSuccessful();
                                                                                                } finally {
                                                                                                    writable
                                                                                                            .endTransaction();
                                                                                                }
                                                                                                RegistryForms
                                                                                                        .error(
                                                                                                                a,
                                                                                                                "Saved"
                                                                                                                    + " comparison"
                                                                                                                    + " revision.");
                                                                                            } catch (
                                                                                                    Exception
                                                                                                            e) {
                                                                                                RegistryForms
                                                                                                        .error(
                                                                                                                a,
                                                                                                                "A revision"
                                                                                                                    + " needs"
                                                                                                                    + " recent"
                                                                                                                    + " measured"
                                                                                                                    + " observations"
                                                                                                                    + " and writable"
                                                                                                                    + " local"
                                                                                                                    + " storage.");
                                                                                            }
                                                                                        }))
                                                                .setNegativeButton("Cancel", null)
                                                                .show();
                                                    })
                                            .setNegativeButton("Close", null)
                                            .show();
                                });
                    } catch (Exception e) {
                        RegistryForms.error(a, "Site profile unavailable.");
                    }
                });
    }

    static JSONObject signalMap(Collection<JSONObject> rows) throws JSONException {
        JSONObject out = new JSONObject();
        long now = System.currentTimeMillis();
        for (JSONObject e : rows)
            if (RfEvidence.localRf(e)
                    && RfEvidence.recent(
                            e.optLong("at"), now, RfEvidence.freshFor(e.optString("src")))) {
                JSONObject v =
                        new JSONObject()
                                .put("at", e.getLong("at"))
                                .put("source", e.getString("src"));
                for (String k :
                        new String[] {
                            "rssi",
                            "first",
                            "min",
                            "max",
                            "average",
                            "window_samples",
                            "mhz",
                            "session",
                            "raw_ref"
                        }) if (e.has(k)) v.put(k, e.get(k));
                out.put(ObservationWindow.identity(e), v);
            }
        return out;
    }

    private static void revisions(
            Activity a, RfLedger db, Executor worker, long ref, List<JSONObject> current) {
        worker.execute(
                () -> {
                    try {
                        List<String> titles = new ArrayList<>();
                        List<JSONObject> bodies = new ArrayList<>();
                        try (Cursor c =
                                db.getReadableDatabase()
                                        .rawQuery(
                                                "SELECT t,body FROM site_revision WHERE ref=? ORDER"
                                                    + " BY t DESC",
                                                new String[] {"" + ref})) {
                            while (c.moveToNext()) {
                                titles.add(java.time.Instant.ofEpochMilli(c.getLong(0)).toString());
                                bodies.add(new JSONObject(c.getString(1)));
                            }
                        }
                        JSONObject now = signalMap(current);
                        a.runOnUiThread(
                                () -> {
                                    AlertDialog.Builder dialog =
                                            new AlertDialog.Builder(a)
                                                    .setTitle("Compare current measurements");
                                    if (titles.isEmpty())
                                        dialog.setMessage(
                                                "No frozen revisions for this reference.");
                                    else
                                        dialog.setItems(
                                                titles.toArray(new String[0]),
                                                (d, i) -> {
                                                    JSONObject old =
                                                            bodies.get(i).optJSONObject("signals");
                                                    JSONArray expected =
                                                            bodies.get(i).optJSONArray("expected");
                                                    List<String> lines = new ArrayList<>();
                                                    for (int k = 0;
                                                            expected != null
                                                                    && k < expected.length();
                                                            k++)
                                                        if (!now.has(expected.optString(k)))
                                                            lines.add(
                                                                    "Expected without recent"
                                                                        + " reception · "
                                                                            + expected.optString(
                                                                                    k));
                                                    for (Iterator<String> it = now.keys();
                                                            it.hasNext(); ) {
                                                        String key = it.next();
                                                        JSONObject
                                                                from =
                                                                        old == null
                                                                                ? null
                                                                                : old.optJSONObject(
                                                                                        key),
                                                                to = now.optJSONObject(key);
                                                        if (from == null)
                                                            lines.add("New in comparison · " + key);
                                                        else if (Math.abs(
                                                                        from.optDouble("rssi")
                                                                                - to.optDouble(
                                                                                        "rssi"))
                                                                >= 10)
                                                            lines.add(
                                                                    "RSSI changed · "
                                                                            + key
                                                                            + " · "
                                                                            + from.optDouble("rssi")
                                                                            + " to "
                                                                            + to.optDouble("rssi")
                                                                            + " dBm");
                                                    }
                                                    new AlertDialog.Builder(a)
                                                            .setTitle(titles.get(i))
                                                            .setMessage(
                                                                    lines.isEmpty()
                                                                            ? "No matching changes"
                                                                                  + " in available"
                                                                                  + " coverage."
                                                                            : String.join(
                                                                                    "\n", lines))
                                                            .setPositiveButton("Done", null)
                                                            .show();
                                                });
                                    dialog.setNegativeButton("Close", null).show();
                                });
                    } catch (Exception e) {
                        RegistryForms.error(a, "Revision unavailable.");
                    }
                });
    }
}
