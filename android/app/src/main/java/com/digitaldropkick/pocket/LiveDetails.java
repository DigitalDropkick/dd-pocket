package com.digitaldropkick.pocket;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.widget.*;

import org.json.*;

import java.text.DateFormat;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/** Exact identity operations stay on the same compact or expanded radar. */
final class LiveDetails {
    private final Activity owner;
    private final RfLedger registry, buffer;
    private final Executor worker;
    private final SharedPreferences prefs;
    private final Consumer<JSONObject> refresh, locator;
    private final Consumer<Set<String>> expectations;
    private final android.os.Handler clock =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable ageTick;
    private AlertDialog panel;
    private int selection;

    LiveDetails(
            Activity owner,
            RfLedger registry,
            RfLedger buffer,
            Executor worker,
            SharedPreferences prefs,
            Consumer<JSONObject> refresh,
            Consumer<JSONObject> locator,
            Consumer<Set<String>> expectations) {
        this.owner = owner;
        this.registry = registry;
        this.buffer = buffer;
        this.worker = worker;
        this.prefs = prefs;
        this.refresh = refresh;
        this.locator = locator;
        this.expectations = expectations;
    }

    private interface Job<T> {
        T run() throws Exception;
    }

    private <T> void read(Job<T> job, Consumer<T> result) {
        int ticket = selection;
        worker.execute(
                () -> {
                    try {
                        T data = job.run();
                        owner.runOnUiThread(
                                () -> {
                                    if (ticket == selection
                                            && !owner.isFinishing()
                                            && !owner.isDestroyed()) result.accept(data);
                                });
                    } catch (Exception failure) {
                        owner.runOnUiThread(
                                () -> {
                                    if (ticket == selection)
                                        RegistryForms.error(
                                                owner,
                                                "Could not read or save the exact identity in local"
                                                        + " storage.");
                                });
                    }
                });
    }

    void close() {
        selection++;
        dismiss();
    }

    private void dismiss() {
        if (ageTick != null) clock.removeCallbacks(ageTick);
        if (panel != null) {
            panel.dismiss();
            panel = null;
        }
    }

    private static class Data {
        JSONObject claim, display, ref, mark;
        boolean expected;
        SignalReading reading;
        List<WifiFamily.Match> family = Collections.emptyList();

        String rank() {
            return display != null ? display.optString("confidence")
                    : mark != null ? "familiar" : "unclassified";
        }

        String claimTitle() {
            if (display == null) return "";
            if ("disputed".equals(rank())) return "Disputed assignment";
            if ("review".equals(rank())) return "Review changed evidence";
            return ("verified".equals(rank()) ? "" : "Possible · ") + display.optString("name");
        }
    }

    // Keep the stored claim intact for guarded writes. Only the exact frame informs the display.
    static JSONObject displayClaim(JSONObject row, JSONObject claim, boolean disputed)
            throws JSONException {
        if (claim == null) return null;
        JSONObject display = new JSONObject().put("id", claim.optString("id"));
        String rank = claim.optString("confidence");
        if (disputed || "disputed".equals(rank)) return display.put("confidence", "disputed");
        if ("verified".equals(rank)) {
            List<String> changes = IdentityReconciliation.differences(
                    SignalReading.remembered(claim.optString("evidence")), row);
            if (!changes.isEmpty())
                return display.put("confidence", "review")
                        .put("enrollment_change", new JSONArray(changes));
        }
        return display.put("confidence", rank).put("name", claim.optString("name"));
    }

    private static String disputeKey(String protocol, String address, JSONObject claim) {
        return InventoryBatch.DISPUTE + protocol + "/" + address + "/" + claim.optString("id");
    }

    private static boolean disputed(SQLiteDatabase db, String protocol, String address,
                                    JSONObject claim) throws JSONException {
        return claim != null && InventoryBatch.read(db, disputeKey(protocol, address, claim)) != null;
    }

    private Data identity(JSONObject row) throws JSONException {
        Data data = new Data();
        SQLiteDatabase db = registry.getReadableDatabase();
        String p = AssetRegistry.protocol(row.getString("src")),
                addr = AssetRegistry.address(p, row.getString("addr"));
        data.claim = LiveRegistry.claim(db, p, addr);
        data.display = displayClaim(row, data.claim, disputed(db, p, addr, data.claim));
        data.mark = LiveRegistry.classification(db, p, addr);
        long id = prefs.getLong("reference", 0);
        for (JSONObject ref : LiveRegistry.references(db))
            if (ref.optLong("id") == id) data.ref = ref;
        data.expected = data.ref != null && LiveRegistry.contains(db, id, p, addr);
        return data;
    }

    private Data load(JSONObject row) throws JSONException {
        Data data = identity(row);
        data.reading = SignalReading.held(row, buffer.earlierMeasurements(row));
        if ("wifi".equals(AssetRegistry.protocol(row.optString("src"))))
            data.family = family(row, data);
        return data;
    }

    private static String markLabel(JSONObject mark) {
        String name = mark.optString("label");
        return mark.optString("relationship") + (name.isEmpty() ? "" : " · " + name);
    }

    void locatorStatus(JSONObject row, Consumer<String> display) {
        read(
                () -> identity(row),
                data -> {
                    String summary = data.claimTitle();
                    if ("verified".equals(data.rank())) summary += " · verified";
                    if (data.mark != null)
                        summary += (summary.isEmpty() ? "" : "\n") + "Operator mark · " + markLabel(data.mark);
                    if (summary.isEmpty()) summary = "Unclassified";
                    if (data.ref != null)
                        summary +=
                                "\n"
                                        + (data.expected
                                                ? "Expected at "
                                                : "Outside expectation list · ")
                                        + LiveRegistry.title(data.ref);
                    display.accept(summary);
                });
    }

    void locatorSite(JSONObject row, Runnable updated) {
        read(
                () -> identity(row),
                data -> {
                    java.util.function.Consumer<JSONObject> add =
                            ref -> confirmSite(row, ref, updated);
                    if (data.ref == null) chooseSite(add);
                    else confirmSite(row, data.ref, updated);
                });
    }

    void classify(JSONObject row, Runnable updated) {
        read(
                () -> identity(row),
                data -> {
                    String p = AssetRegistry.protocol(row.optString("src"));
                    String address = row.optString("addr").toUpperCase(Locale.ROOT);
                    LinearLayout body = RegistryForms.form(owner);
                    RegistryForms.text(
                            body,
                            row.optString("src")
                                    + " · "
                                    + address
                                    + "\n"
                                    + AssetRegistry.scope(p, address));
                    if (data.claim != null) RegistryForms.text(body, data.claimTitle());
                    RegistryForms.text(body, "Relationship");
                    Spinner relationship =
                            RegistryForms.options(body, "Relationship", LiveRegistry.RELATIONSHIPS);
                    if (data.mark != null)
                        relationship.setSelection(
                                Arrays.asList(LiveRegistry.RELATIONSHIPS)
                                        .indexOf(data.mark.optString("relationship")));
                    EditText label =
                            RegistryForms.input(
                                    body,
                                    "Private label (optional)",
                                    data.mark == null ? "" : data.mark.optString("label"));
                    RegistryForms.text(
                            body,
                            "Your label applies to this exact identity. Other addresses need their"
                                + " own evidence.");
                    AlertDialog editor =
                            new AlertDialog.Builder(owner)
                                    .setTitle("Classify device")
                                    .setView(RegistryForms.scroll(owner, body))
                                    .setPositiveButton("Save classification", null)
                                    .setNegativeButton("Cancel", null)
                                    .create();
                    if (data.claim == null) {
                        action(
                                body,
                                "Add to existing device",
                                () -> {
                                    editor.dismiss();
                                    RegistryForms.chooseExisting(
                                            owner,
                                            registry,
                                            worker,
                                            asset -> assign(row, asset, updated));
                                });
                        action(
                                body,
                                "Register as new device",
                                () -> {
                                    editor.dismiss();
                                    assign(row, null, updated);
                                });
                    }
                    if (data.mark != null)
                        action(
                                body,
                                "Clear classification",
                                () -> {
                                    editor.dismiss();
                                    confirm(
                                            "Clear this classification?",
                                            markLabel(data.mark) + "\n" + address,
                                            "Clear classification",
                                            () ->
                                                    save(
                                                            row,
                                                            () -> {
                                                                LiveRegistry.familiarity(
                                                                        registry
                                                                                .getWritableDatabase(),
                                                                        p,
                                                                        address,
                                                                        false);
                                                                return true;
                                                            },
                                                            updated));
                                });
                    editor.show();
                    editor.getButton(AlertDialog.BUTTON_POSITIVE)
                            .setOnClickListener(
                                    v -> {
                                        final String title;
                                        try {
                                            title =
                                                    AssetRegistry.text(
                                                            label.getText().toString(), 80, false);
                                        } catch (JSONException invalid) {
                                            label.setError("Use up to 80 printable characters.");
                                            return;
                                        }
                                        String kind = relationship.getSelectedItem().toString();
                                        editor.dismiss();
                                        save(
                                                row,
                                                () -> {
                                                    LiveRegistry.classify(
                                                            registry.getWritableDatabase(),
                                                            p,
                                                            address,
                                                            kind,
                                                            title);
                                                    return true;
                                                },
                                                updated);
                                    });
                });
    }

    // Restrict this view to actually measured BSSIDs from recent successful scans.
    // Keep the latest sample and paired scan history per interface, including unnamed networks.
    private List<WifiFamily.Match> family(JSONObject selected, Data data)
            throws JSONException {
        long now = selected.getLong("at");
        String receiver = SignalHistory.receiver(selected);
        Map<String, JSONObject> latest = new LinkedHashMap<>();
        Map<String, Map<Long, Integer>> levels = new HashMap<>();
        try (Cursor c =
                buffer.getReadableDatabase()
                        .rawQuery(
                                "SELECT row FROM observation WHERE src=? AND"
                                    + " category='platform_update' AND t BETWEEN ? AND ? ORDER BY t"
                                    + " DESC,rowid DESC",
                                new String[] {
                                    RfEvidence.WIFI,
                                    Long.toString(now - RfEvidence.WINDOW),
                                    Long.toString(now)
                                })) {
            while (c.moveToNext()) {
                JSONObject e = new JSONObject(c.getString(0));
                if (!receiver.equals(SignalHistory.receiver(e))) continue;
                String address = e.getString("addr").toUpperCase(Locale.ROOT);
                latest.putIfAbsent(address, e);
                long batch = e.optLong("scan_batch_ms");
                if (batch > 0 && RfEvidence.signal(e.optDouble("rssi")))
                    levels.computeIfAbsent(address, k -> new HashMap<>())
                            .putIfAbsent(batch, e.getInt("rssi"));
            }
        }
        String address = selected.optString("addr").toUpperCase(Locale.ROOT);
        boolean managed = "platform_update".equals(selected.optString("class"));
        JSONObject origin = managed ? locatorRow(selected, data.display, data.mark) : latest.get(address);
        if (origin == null) return Collections.emptyList();
        JSONObject claim = managed || !"verified".equals(data.rank())
                ? data.display : displayClaim(origin, data.claim, false);
        SQLiteDatabase db = registry.getReadableDatabase();
        List<WifiFamily.Match> matches = new ArrayList<>();
        for (Map.Entry<String, JSONObject> peer : latest.entrySet()) {
            if (address.equals(peer.getKey())) continue;
            JSONObject other = LiveRegistry.claim(db, "wifi", peer.getKey());
            JSONObject peerClaim = displayClaim(peer.getValue(), other,
                    disputed(db, "wifi", peer.getKey(), other));
            WifiFamily.Match m =
                    WifiFamily.compare(
                            origin,
                            peer.getValue(),
                            claim,
                            peerClaim,
                            WifiFamily.correlated(
                                    levels.getOrDefault(address, Collections.emptyMap()),
                                    levels.getOrDefault(peer.getKey(), Collections.emptyMap())));
            if (m != null) matches.add(m);
        }
        matches.sort(
                Comparator.comparingInt((WifiFamily.Match m) -> -m.order)
                        .thenComparing(m -> m.row.optString("addr")));
        return matches;
    }

    void show(JSONObject row) {
        selection++;
        if (WifiRoles.wifi(row) && !WifiRoles.accessPoint(row)) {
            dismiss();
            ObservationGuide.show(owner, row);
            return;
        }
        read(() -> load(row), data -> render(row, data));
    }

    private void action(LinearLayout box, String text, Runnable work) {
        Button btn = new Button(owner);
        btn.setAllCaps(false);
        btn.setText(text);
        btn.setOnClickListener(v -> work.run());
        box.addView(btn);
    }

    static JSONObject locatorRow(JSONObject measured, JSONObject display, JSONObject mark)
            throws JSONException {
        JSONObject exact = new JSONObject(measured.toString());
        SignalHistory.clearClaim(exact);
        exact.remove("enrollment_change");
        String rank = display == null ? mark == null ? "unclassified" : "familiar"
                : display.optString("confidence");
        exact.put("registry_confidence", rank);
        if ("disputed".equals(rank)) return exact;
        if ("review".equals(rank))
            return exact.put("enrollment_change", display.optJSONArray("enrollment_change"));
        if (display != null)
            exact.put("asset_name", display.optString("name")).put("asset_id", display.optString("id"));
        if (mark != null)
            exact.put("relationship", mark.optString("relationship")).put("label", mark.optString("label"));
        return exact;
    }

    private void openCoverage() {
        dismiss();
        owner.startActivity(new android.content.Intent(owner, InventoryCoverage.class));
    }

    static final String REMOVE_CLAIM =
            "protocol=? AND addr=? AND asset_id=? AND confidence=? AND evidence=?"
                    + " AND NOT EXISTS (SELECT 1 FROM receipt WHERE name=?)";

    private boolean removeClaim(String p, String addr, JSONObject claim) throws JSONException {
        int changed = registry.getWritableDatabase().delete(
                "asset_identity", REMOVE_CLAIM,
                new String[] {p, addr, claim.getString("id"), claim.getString("confidence"),
                        claim.getString("evidence"), disputeKey(p, addr, claim)});
        if (changed != 1) throw new JSONException("Claim changed");
        return true;
    }

    private void render(JSONObject row, Data data) {
        dismiss();
        String p = AssetRegistry.protocol(row.optString("src")),
                addr = row.optString("addr").toUpperCase(Locale.ROOT);
        boolean wifi = "wifi".equals(p);
        LinearLayout body = RegistryForms.form(owner);
        // A held tap must stay attached to the selected sample, even if its address
        // has emitted a different format by the time the history query completes.
        JSONObject measured = row;
        boolean nativeBeacon = RfEvidence.NATIVE.equals(measured.optString("src"));
        String name = wifi ? WifiFamily.ssid(measured) : measured.optString("name");
        if (name.isEmpty() || "BLE advertisement".equals(name)) name = "Name unavailable";
        String title =
                data.claim != null
                        ? data.claimTitle()
                        : data.mark != null && !data.mark.optString("label").isEmpty()
                                ? data.mark.optString("label")
                                : name;
        String rank = data.rank();
        String registryStatus = "unclassified".equals(rank) ? "no registry match" : "registry · " + rank;
        RegistryForms.text(body, row.optString("src") + " · " + registryStatus);
        if (RadioLabel.applies(measured)) {
            com.digitaldropkick.radio.BroadcastFacts facts = RadioLabel.facts(measured);
            RegistryForms.text(body, facts.title() + " · " + facts.level() + " · " + facts.state()
                    + "\n" + RadioLabel.retention(measured));
        }
        RegistryForms.text(body, title);
        action(body,"Raw observation",()->ObservationGuide.show(owner,measured));
        if (SignalTrend.fresh(measured)) {
            SignalTrend recent = new SignalTrend(measured,data.reading.broadcasts,measured.optLong("at"),
                    SignalReviewActivity.seconds(owner,measured.optString("src")),Collections.emptyList());
            RegistryForms.text(body,"Held sample · "+recent.summary(System.currentTimeMillis()));
            if (measured.optBoolean("saved_frame"))
                action(body,"Signal trend and range",()->SignalReviewActivity.open(owner,measured));
            else RegistryForms.text(body,"Temporary history · no saved copy confirmed.");
        }
        if (wifi) {
            RegistryForms.text(body, WifiRoles.discoveryDetails(measured));
            action(body,"Who was connected? · AP reports",()->NetworkReviewActivity.forRadio(owner,measured));
            action(body, "Analyze BSSID history", () -> SavedResultsActivity.bssid(owner, addr));
        }
        if (row.has("review_status") && "unclassified".equals(rank))
            RegistryForms.text(body, row.optString("review_status")
                    + (IdentityReview.isNew(row) ? " · No earlier saved measurement of this exact identity before this visit. An address can rotate." : ""));
        if ("review".equals(rank)) {
            RegistryForms.text(body, "Saved enrollment conflicts with this observation.");
            JSONArray changes = data.display.optJSONArray("enrollment_change");
            for (int i = 0; changes != null && i < changes.length(); i++)
                RegistryForms.text(body, changes.optString(i));
        }
        if (data.mark != null) RegistryForms.text(body, "Operator mark · " + markLabel(data.mark));
        long time = measured.optLong("at");
        LinearLayout header = RegistryForms.form(owner);
        TextView address = RegistryForms.text(header, addr);
        address.setTextIsSelectable(true);
        address.setTypeface(android.graphics.Typeface.MONOSPACE,android.graphics.Typeface.BOLD);
        TextView measurement = RegistryForms.text(header, "");
        measurement.setSingleLine(false);
        measurement.setIncludeFontPadding(true);
        List<Double> samples = new ArrayList<>();
        for(JSONObject item:data.reading.history) samples.add(item.optDouble("rssi"));
        RegistryForms.text(header, (samples.isEmpty()?"No measured RSSI":
                "Median "+Advertisement.median(samples)+" dBm · n="+samples.size())
                + " · 5 min through selection" + (data.reading.limited ? " · capped" : "")
                +("ble".equals(p)?" · "+(!measured.has("bonded")?"Bond unknown":measured.optBoolean("bonded")?"Bonded":"No bond reported"):""));
        if (RadioLabel.applies(measured)) {
            com.digitaldropkick.radio.BroadcastFacts facts = RadioLabel.facts(measured);
            action(body,"Why this label?",()->RadioLabel.why(owner,measured,data.reading.broadcasts));
            action(body,"What would confirm it?",()->new AlertDialog.Builder(owner)
                    .setTitle("Confirm with your own equipment").setMessage(facts.confirm())
                    .setPositiveButton("Done",null).show());
        }
        String timestamp = DateFormat.getDateTimeInstance().format(new Date(time));
        ageTick =
                new Runnable() {
                    public void run() {
                        measurement.setText(
                                !RfEvidence.signal(
                                                measured.optString("src"),
                                                measured.optDouble("rssi"))
                                        ? "RSSI unavailable · " + timestamp
                                        : owner.getString(
                                                R.string.live_signal_reading,
                                                measured.optInt("rssi"),
                                                SignalReading.freshness(
                                                        measured.optString("src"),
                                                        time,
                                                        System.currentTimeMillis()),
                                                timestamp));
                        if (panel != null && panel.isShowing()) clock.postDelayed(this, 1000);
                    }
                };
        if (data.ref != null)
            RegistryForms.text(
                    body,
                    LiveRegistry.title(data.ref)
                            + " · "
                            + (data.expected
                                    ? "Expected here"
                                    : "Outside selected expectation list"));
        if (wifi && !data.family.isEmpty()) {
            WifiFamily.Match best = data.family.get(0);
            RegistryForms.text(
                    body,
                    best.level
                            + " · "
                            + data.family.size()
                            + " managed "
                            + (data.family.size() == 1 ? "candidate" : "candidates"));
        }
        action(
                body,
                "Compare with my device",
                () -> {
                    dismiss();
                    compareRecord(row);
                });
        action(body, "Baseline Manager", () -> BaselineManager.open(owner, row));
        action(
                body,
                data.expected ? "Remove from site baseline" : "Add to site baseline",
                () -> {
                    if (data.ref == null) chooseSite(ref -> confirmSite(row, ref));
                    else confirmSite(row, data.ref);
                });
        action(
                body,
                "Open signal locator",
                () -> {
                    dismiss();
                    try {
                        JSONObject exact = locatorRow(measured, data.display, data.mark);
                        locator.accept(exact);
                    } catch (JSONException invalid) {
                        RegistryForms.error(owner, "Measurement unavailable.");
                    }
                });
        if (data.ref != null)
            action(body, "Choose a different site baseline", () -> chooseSite(ref -> show(row)));
        if (data.claim == null) {
            action(
                    body,
                    "Add to existing device",
                    () ->
                            RegistryForms.chooseExisting(
                                    owner, registry, worker, asset -> assign(row, asset)));
            action(body, "Register as new device", () -> assign(row, null));
        } else if ("disputed".equals(rank)) {
            action(body, "Review disputed assignment", this::openCoverage);
        } else {
            action(
                    body,
                    "Remove device association",
                    () ->
                            confirm(
                                    "Remove association?",
                                    addr
                                            + " will be detached from "
                                            + data.claim.optString("name")
                                            + ". Other interfaces and site expectations stay"
                                            + " saved.",
                                    "Remove association",
                                    () -> save(row, () -> removeClaim(p, addr, data.claim))));
        }
        action(
                body,
                data.mark != null ? "Unmark familiar" : "Mark as familiar",
                () ->
                        save(
                                row,
                                () -> {
                                    LiveRegistry.familiarity(
                                            registry.getWritableDatabase(),
                                            p,
                                            addr,
                                            data.mark == null);
                                    return true;
                                }));
        action(body, "Classify device", () -> classify(row, () -> show(row)));
        String pin = ObservationWindow.identity(row);
        boolean pinned = pin.equals(prefs.getString("pin", ""));
        action(
                body,
                pinned ? "Unpin identity" : "Pin identity",
                () -> {
                    prefs.edit().putString("pin", pinned ? "" : pin).apply();
                    show(row);
                });
        if (wifi) {
            action(body, "Listen on this channel", () -> WifiRoles.listen(owner, addr, measured.optInt("mhz"), WifiRoles.center80(measured)));
        }
        if (wifi) action(body, "BSSID family · " + data.family.size(), () -> showFamily(row, data));
        StringBuilder proof =
                new StringBuilder("Advertised ").append(wifi ? "SSID · " : "name · ").append(name);
        if (wifi && !WifiRoles.accessPoint(measured)) proof.append("\n").append("AP relationship unknown.");
        if (data.reading.limited)
            proof.append("\nHistory limited to the latest ").append(SignalReading.LIMIT)
                    .append(" measurements through selection.");
        if (!nativeBeacon) proof.append("\nManufacturer clues through selection · ")
                .append(
                        data.reading.companies.isEmpty()
                                ? "Unavailable"
                                : String.join(", ", data.reading.companies));
        if ("ble".equals(p)) {
            proof.append("\nAdvertised services through selection · ")
                    .append(
                            data.reading.services.isEmpty()
                                    ? "Unavailable"
                                    : String.join(", ", data.reading.services));
            if (measured.has("bonded"))
                proof.append("\nLocal pairing · ")
                        .append(
                                measured.optBoolean("bonded")
                                        ? "Bonded"
                                        : "No saved bond reported");
        }
        if (wifi && !nativeBeacon) {
            proof.append("\nChannel · ")
                    .append(
                            measured.optInt("channel") > 0
                                    ? measured.optInt("channel")
                                    : "Unavailable")
                    .append("   Frequency · ")
                    .append(measured.optInt("mhz"))
                    .append(" MHz")
                    .append("\nSecurity capabilities · ")
                    .append(
                            measured.optString("capabilities").isEmpty()
                                    ? "Unavailable"
                                    : measured.optString("capabilities"))
                    .append("\nWi-Fi standard · ")
                    .append(WifiMetadata.standard(measured.optInt("wifi_standard")));
        }
        proof.append("\n").append(AssetRegistry.scope(p, addr));
        if (wifi) {
            JSONArray advertised = measured.optJSONArray("mbssid_profiles");
            if (advertised != null && advertised.length() > 0)
                proof.append("\nAdvertised profile addresses · ")
                        .append(advertised.length())
                        .append(" (only measured peers appear as family candidates)");
        }
        if (data.claim != null && !"disputed".equals(rank) && !"review".equals(rank)) {
            JSONObject evidence = data.claim.optJSONObject("evidence");
            try {
                if (evidence == null)
                    evidence = new JSONObject(data.claim.optString("evidence", "{}"));
            } catch (JSONException ignored) {
            }
            if (evidence != null && !evidence.optString("note").isEmpty())
                proof.append("\nOwner evidence · ").append(evidence.optString("note"));
        }
        RegistryForms.text(body, proof.toString());
        panel =
                new AlertDialog.Builder(owner)
                        .setCustomTitle(header)
                        .setView(RegistryForms.scroll(owner, body))
                        .setNegativeButton("Back to radar", null)
                        .show();
        ageTick.run();
    }

    void compareRecord(JSONObject row) {
        read(
                () -> identity(row),
                data -> {
                    String p = AssetRegistry.protocol(row.optString("src")),
                            addr = row.optString("addr");
                    if ("disputed".equals(data.rank())) {
                        new AlertDialog.Builder(owner)
                                .setTitle("Disputed assignment")
                                .setMessage(
                                        "Open Inventory → Asset coverage to review the conflicting"
                                            + " evidence for this address.")
                                .setPositiveButton("Review", (dialog, which) -> openCoverage())
                                .setNegativeButton("Cancel", null)
                                .show();
                        return;
                    }
                    LinearLayout body = RegistryForms.form(owner);
                    RegistryForms.text(body, row.optString("src") + " · " + addr);
                    RegistryForms.text(
                            body,
                            p.equals("wifi")
                                    ? "Read the BSSID for this band from your access point or an"
                                          + " associated client. A client MAC and an SSID identify"
                                          + " different things."
                                    : "Read the full identifier from your own equipment or an"
                                          + " existing record for this radio interface.");
                    Spinner source =
                            RegistryForms.options(
                                    body, "Independent record", ExactRecord.sources(p));
                    EditText independent =
                            RegistryForms.input(body, "Identifier from your device record", "");
                    independent.setInputType(
                            android.text.InputType.TYPE_CLASS_TEXT
                                    | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
                    TextView mismatch = RegistryForms.text(body, "");
                    mismatch.setVisibility(android.view.View.GONE);
                    mismatch.setAccessibilityLiveRegion(
                            android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
                    AlertDialog compare =
                            new AlertDialog.Builder(owner)
                                    .setTitle("Compare with my device")
                                    .setView(RegistryForms.scroll(owner, body))
                                    .setPositiveButton("Check match", null)
                                    .setNegativeButton("Cancel", null)
                                    .create();
                    compare.show();
                    compare.getButton(-1)
                            .setOnClickListener(
                                    v -> {
                                        String entered = independent.getText().toString();
                                        if (!ExactRecord.matches(p, addr, entered)) {
                                            mismatch.setText(
                                                    "No exact match. Check the address and radio"
                                                        + " role.");
                                            mismatch.setVisibility(android.view.View.VISIBLE);
                                            return;
                                        }
                                        String origin = source.getSelectedItem().toString();
                                        compare.dismiss();
                                        Consumer<JSONObject> choose =
                                                asset -> {
                                                    LinearLayout form = RegistryForms.form(owner);
                                                    RegistryForms.text(
                                                            form,
                                                            origin
                                                                    + "\n"
                                                                    + addr
                                                                    + " · exact match");
                                                    EditText name =
                                                            RegistryForms.input(
                                                                    form,
                                                                    "Friendly equipment name",
                                                                    asset == null
                                                                            ? ""
                                                                            : asset.optString(
                                                                                    "name"));
                                                    name.setEnabled(asset == null);
                                                    CheckBox mine = new CheckBox(owner);
                                                    mine.setText("This is my device");
                                                    boolean alreadyMine =
                                                            data.mark != null
                                                                    && "My device"
                                                                            .equals(
                                                                                    data.mark
                                                                                            .optString(
                                                                                                    "relationship"));
                                                    mine.setChecked(alreadyMine);
                                                    mine.setEnabled(!alreadyMine);
                                                    form.addView(mine);
                                                    if (data.mark != null && !alreadyMine)
                                                        RegistryForms.text(
                                                                form,
                                                                "Current relationship · "
                                                                        + data.mark.optString(
                                                                                "relationship"));
                                                    AlertDialog finish =
                                                            new AlertDialog.Builder(owner)
                                                                    .setTitle(
                                                                            "Verify exact identity")
                                                                    .setView(
                                                                            RegistryForms.scroll(
                                                                                    owner, form))
                                                                    .setPositiveButton(
                                                                            "Save verified match",
                                                                            null)
                                                                    .setNegativeButton(
                                                                            "Cancel", null)
                                                                    .create();
                                                    finish.show();
                                                    finish.getButton(-1)
                                                            .setOnClickListener(
                                                                    button -> {
                                                                        String label =
                                                                                name.getText()
                                                                                        .toString()
                                                                                        .trim();
                                                                        if (label.isEmpty()
                                                                                || label.length()
                                                                                        > 80) {
                                                                            name.setError(
                                                                                    "Enter a"
                                                                                        + " friendly"
                                                                                        + " name up"
                                                                                        + " to 80"
                                                                                        + " characters.");
                                                                            return;
                                                                        }
                                                                        boolean personal =
                                                                                mine.isChecked();
                                                                        finish.getButton(-1)
                                                                                .setEnabled(false);
                                                                        worker.execute(
                                                                                () -> {
                                                                                    try {
                                                                                        ExactRecord
                                                                                                .confirm(
                                                                                                        registry
                                                                                                                .getWritableDatabase(),
                                                                                                        p,
                                                                                                        addr,
                                                                                                        entered,
                                                                                                        origin,
                                                                                                        asset,
                                                                                                        label,
                                                                                                        data.claim,
                                                                                                        personal,
                                                                                                        row,
                                                                                                        System
                                                                                                                .currentTimeMillis());
                                                                                        owner
                                                                                                .runOnUiThread(
                                                                                                        () -> {
                                                                                                            if (!owner
                                                                                                                    .isDestroyed()) {
                                                                                                                finish
                                                                                                                        .dismiss();
                                                                                                                refresh
                                                                                                                        .accept(
                                                                                                                                row);
                                                                                                                Toast
                                                                                                                        .makeText(
                                                                                                                                owner,
                                                                                                                                "Verified"
                                                                                                                                    + " · "
                                                                                                                                        + label,
                                                                                                                                Toast
                                                                                                                                        .LENGTH_SHORT)
                                                                                                                        .show();
                                                                                                            }
                                                                                                        });
                                                                                    } catch (
                                                                                            Exception
                                                                                                    failure) {
                                                                                        owner
                                                                                                .runOnUiThread(
                                                                                                        () -> {
                                                                                                            if (!owner
                                                                                                                    .isDestroyed()) {
                                                                                                                finish.getButton(
                                                                                                                                -1)
                                                                                                                        .setEnabled(
                                                                                                                                true);
                                                                                                                RegistryForms
                                                                                                                        .error(
                                                                                                                                owner,
                                                                                                                                "Could"
                                                                                                                                    + " not save."
                                                                                                                                    + " Check"
                                                                                                                                    + " for an"
                                                                                                                                    + " existing"
                                                                                                                                    + " or disputed"
                                                                                                                                    + " assignment"
                                                                                                                                    + " and reopen"
                                                                                                                                    + " the signal.");
                                                                                                            }
                                                                                                        });
                                                                                    }
                                                                                });
                                                                    });
                                                };
                                        if (data.claim != null) choose.accept(data.claim);
                                        else
                                            RegistryForms.chooseAsset(
                                                    owner,
                                                    registry,
                                                    worker,
                                                    "Choose equipment for this exact match",
                                                    choose);
                                    });
                });
    }

    private void assign(JSONObject row, JSONObject asset) {
        assign(row, asset, () -> show(row));
    }

    private void assign(JSONObject row, JSONObject asset, Runnable updated) {
        RegistryForms.form(
                owner,
                registry,
                worker,
                asset,
                AssetRegistry.protocol(row.optString("src")),
                row.optString("addr").toUpperCase(Locale.ROOT),
                null,
                () -> {
                    refresh.accept(row);
                    updated.run();
                });
    }

    private void showFamily(JSONObject row, Data data) {
        LinearLayout box = RegistryForms.form(owner);
        RegistryForms.text(
                box,
                "Related interfaces · "
                        + row.optString("addr")
                        + "\n"
                        + "Managed scans in the five minutes through selection. Each row is a"
                        + " separately measured BSSID. Choose a peer to inspect or"
                        + " assign its exact address.");
        if (data.family.isEmpty())
            RegistryForms.text(
                    box, "No corroborated family suggestions in this five-minute window.");
        AlertDialog dialog =
                new AlertDialog.Builder(owner)
                        .setTitle("Possible BSSID family")
                        .setView(RegistryForms.scroll(owner, box))
                        .setNegativeButton("Back", null)
                        .create();
        for (WifiFamily.Match m : data.family) {
            action(
                    box,
                    m.level + " · " + WifiFamily.ssid(m.row) + "\n" + m.row.optString("addr"),
                    () -> {
                        dialog.dismiss();
                        show(m.row);
                    });
            RegistryForms.text(box, String.join("\n", m.clues));
        }
        dialog.show();
    }

    void reloadExpected() {
        long ref = prefs.getLong("reference", 0);
        worker.execute(
                () -> {
                    Set<String> entries = new HashSet<>();
                    try (Cursor c =
                            registry.getReadableDatabase()
                                    .rawQuery(
                                            "SELECT protocol,addr FROM site_expectation WHERE"
                                                    + " ref=?",
                                            new String[] {Long.toString(ref)})) {
                        while (c.moveToNext()) entries.add(c.getString(0) + "|" + c.getString(1));
                    } catch (RuntimeException fail) {
                        RegistryForms.error(owner, "Site expectations unavailable.");
                        return;
                    }
                    owner.runOnUiThread(
                            () -> {
                                if (!owner.isDestroyed()
                                        && !owner.isFinishing()
                                        && prefs.getLong("reference", 0) == ref)
                                    expectations.accept(entries);
                            });
                });
    }

    void selectSite() {
        chooseSite(this::reviewSite);
    }

    private void reviewSite(JSONObject ref) {
        read(
                () -> {
                    java.util.List<JSONObject> members = new java.util.ArrayList<>();
                    String query =
                            "SELECT"
                                + " x.protocol,x.addr,x.observed,coalesce(a.name,nullif(f.label,''))"
                                + " AS name, f.relationship FROM site_expectation x LEFT JOIN"
                                + " asset_identity i ON i.protocol=x.protocol AND i.addr=x.addr"
                                + " LEFT JOIN asset a ON a.id=i.asset_id LEFT JOIN"
                                + " familiar_identity f ON f.protocol=x.protocol AND f.addr=x.addr"
                                + " WHERE x.ref=? ORDER BY name COLLATE NOCASE,x.protocol,x.addr";
                    try (Cursor c =
                            registry.getReadableDatabase()
                                    .rawQuery(query, new String[] {ref.getString("id")})) {
                        while (c.moveToNext()) members.add(RfLedger.columns(c));
                    }
                    return members;
                },
                members -> {
                    String[] labels = new String[members.size()];
                    for (int i = 0; i < members.size(); i++) {
                        JSONObject m = members.get(i);
                        labels[i] =
                                (m.has("name") ? m.optString("name") + " · " : "")
                                        + (m.has("relationship")
                                                ? m.optString("relationship") + " · "
                                                : "")
                                        + m.optString("protocol")
                                        + " · "
                                        + m.optString("addr");
                    }
                    AlertDialog.Builder list =
                            new AlertDialog.Builder(owner)
                                    .setTitle(LiveRegistry.title(ref))
                                    .setNegativeButton("Back to radar", null);
                    if (labels.length == 0)
                        list.setMessage(
                                "The local expectation list is empty. Tap a measured symbol to add"
                                        + " it.");
                    else
                        list.setItems(
                                labels,
                                (dlg, idx) -> {
                                    JSONObject m = members.get(idx);
                                    confirm(
                                            "Remove this expectation?",
                                            labels[idx] + "\n" + LiveRegistry.title(ref),
                                            "Remove from baseline",
                                            () ->
                                                    read(
                                                            () -> {
                                                                LiveRegistry.expect(
                                                                        registry
                                                                                .getWritableDatabase(),
                                                                        ref.getLong("id"),
                                                                        m.getString("protocol"),
                                                                        m.getString("addr"),
                                                                        m.getLong("observed"),
                                                                        false);
                                                                return true;
                                                            },
                                                            done -> {
                                                                reloadExpected();
                                                                reviewSite(ref);
                                                            }));
                                });
                    list.show();
                });
    }

    private void chooseSite(Consumer<JSONObject> chosen) {
        read(
                () -> LiveRegistry.references(registry.getReadableDatabase()),
                refs -> LiveRegistry.chooseLocation(owner, "Choose site baseline", refs,
                        ref -> selected(ref,chosen), "Create local site baseline…", () -> createSite(chosen)));
    }

    private void selected(JSONObject ref, Consumer<JSONObject> chosen) {
        prefs.edit().putLong("reference", ref.optLong("id")).apply();
        reloadExpected();
        chosen.accept(ref);
    }

    private void createSite(Consumer<JSONObject> chosen) {
        LinearLayout form = RegistryForms.form(owner);
        EditText site = RegistryForms.input(form, "Site name", "");
        EditText name = RegistryForms.input(form, "Baseline name", "");
        RegistryForms.text(
                form,
                "Creates an empty local expectation list. Add each exact identity separately.");
        AlertDialog d =
                new AlertDialog.Builder(owner)
                        .setTitle("New site baseline")
                        .setView(RegistryForms.scroll(owner, form))
                        .setPositiveButton("Create", null)
                        .setNegativeButton("Cancel", null)
                        .create();
        d.setOnShowListener(
                v ->
                        d.getButton(-1)
                                .setOnClickListener(
                                        b -> {
                                            String s = site.getText().toString().trim(),
                                                    n = name.getText().toString().trim();
                                            try {
                                                AssetRegistry.text(s, 80, true);
                                                AssetRegistry.text(n, 80, true);
                                            } catch (JSONException invalid) {
                                                RegistryForms.error(
                                                        owner,
                                                        "Enter a site and baseline name, each up to"
                                                                + " 80 characters.");
                                                return;
                                            }
                                            read(
                                                    () -> {
                                                        long id =
                                                                LiveRegistry.reference(
                                                                        registry
                                                                                .getWritableDatabase(),
                                                                        s,
                                                                        n,
                                                                        "local");
                                                        return new JSONObject()
                                                                .put("id", id)
                                                                .put("site", s)
                                                                .put("name", n)
                                                                .put("origin", "local");
                                                    },
                                                    ref -> {
                                                        d.dismiss();
                                                        selected(ref, chosen);
                                                    });
                                        }));
        d.show();
    }

    private void confirmSite(JSONObject row, JSONObject ref) {
        confirmSite(row, ref, () -> show(row));
    }

    private void confirmSite(JSONObject row, JSONObject ref, Runnable updated) {
        long id = ref.optLong("id");
        String p = AssetRegistry.protocol(row.optString("src")),
                addr = row.optString("addr").toUpperCase(Locale.ROOT);
        read(
                () -> LiveRegistry.contains(registry.getReadableDatabase(), id, p, addr),
                member ->
                        new AlertDialog.Builder(owner)
                                .setTitle(
                                        member
                                                ? "Remove this expectation?"
                                                : "Expect this identity here?")
                                .setMessage(
                                        LiveRegistry.title(ref)
                                                + "\n"
                                                + row.optString("src")
                                                + " · "
                                                + addr
                                                + "\nOnly this exact identity is affected.")
                                .setNeutralButton(
                                        "Change site",
                                        (dlg, which) ->
                                                chooseSite(
                                                        other -> confirmSite(row, other, updated)))
                                .setNegativeButton("Cancel", null)
                                .setPositiveButton(
                                        member ? "Remove from baseline" : "Add to baseline",
                                        (dlg, which) ->
                                                save(
                                                        row,
                                                        () -> {
                                                            SQLiteDatabase db = registry.getWritableDatabase();
                                                            db.beginTransaction();
                                                            try {
                                                                LiveRegistry.expect(db, id, p, addr, row.getLong("at"), !member);
                                                                if (!member && RfEvidence.localRf(row))
                                                                    LiveRegistry.recordFrequency(db, id, p, addr, row.getLong("at"), row.optInt("mhz"));
                                                                db.setTransactionSuccessful();
                                                            } finally {
                                                                db.endTransaction();
                                                            }
                                                            return true;
                                                        },
                                                        updated))
                                .show());
    }

    private void save(JSONObject row, Job<Boolean> change) {
        save(row, change, () -> show(row));
    }

    private void save(JSONObject row, Job<Boolean> change, Runnable updated) {
        read(
                change,
                done -> {
                    refresh.accept(row);
                    reloadExpected();
                    updated.run();
                });
    }

    private void confirm(String title, String message, String positive, Runnable apply) {
        new AlertDialog.Builder(owner)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(positive, (d, w) -> apply.run())
                .setNegativeButton("Cancel", null)
                .show();
    }
}
