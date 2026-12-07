package com.digitaldropkick.pocket;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.text.InputFilter;
import android.widget.*;

import org.json.*;

import java.util.*;

final class FieldControls {
    final CommandActivity a;
    private boolean match;
    private String pending = "", action = "";

    FieldControls(CommandActivity a) {
        this.a = a;
    }

    private LinearLayout form() {
        LinearLayout v = new LinearLayout(a);
        v.setOrientation(LinearLayout.VERTICAL);
        int d = a.ui.dp(18);
        v.setPadding(d, d / 2, d, 0);
        return v;
    }

    private Spinner options(LinearLayout v, String caption, String[] values, int selected) {
        a.ui.label(v, caption, 15, RfPlot.TEXT);
        Spinner s = new Spinner(a);
        s.setContentDescription(caption);
        ArrayAdapter<String> ad =
                new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, values);
        s.setAdapter(ad);
        s.setSelection(selected);
        v.addView(s);
        return s;
    }

    void androidSession() {
        if (a.demo) {
            a.notice("Simulated view · hardware controls are disabled.");
            return;
        }
        if (activeAndroid()) {
            new AlertDialog.Builder(a)
                    .setTitle("Stop Android observations?")
                    .setMessage("Collected rows stay in local history.")
                    .setPositiveButton(
                            "Stop session",
                            (d, w) ->
                                    a.startService(
                                            new Intent(a, FieldCaptureService.class)
                                                    .setAction("stopAndroid")))
                    .setNegativeButton("Keep collecting", null)
                    .show();
            return;
        }
        LinearLayout f = form();
        SurveyLocation location=new SurveyLocation(a,f);
        int[] secs = {30, 120, 300, 900, 1800};
        Spinner duration =
                options(
                        f,
                        "Duration",
                        new String[] {
                            "30 seconds", "2 minutes", "5 minutes", "15 minutes", "30 minutes"
                        },
                        a.pref.getInt("androidPreset", 1));
        CheckBox ble = new CheckBox(a);
        ble.setText("Bluetooth LE advertisements");
        ble.setChecked(a.pref.getBoolean("preferBle", true));
        f.addView(ble);
        CheckBox wifi = new CheckBox(a);
        wifi.setText("Managed Android Wi-Fi discovery");
        wifi.setChecked(a.pref.getBoolean("preferWifi", true));
        f.addView(wifi);
        a.ui.label(
                f,
                "DD Pocket requests a managed scan about once a minute. Android controls scan"
                    + " completion. Screen-off BLE uses a bounded set of advertising data types."
                    + " Run native monitor Wi-Fi separately.",
                14,
                RfPlot.DIM);
        new AlertDialog.Builder(a)
                .setTitle("Android observation session")
                .setView(RegistryForms.scroll(a, f))
                .setNegativeButton("Cancel", null)
                .setPositiveButton(
                        "Start",
                        (d, w) -> {
                            if (!ble.isChecked() && !wifi.isChecked()) {
                                a.notice("Select a source.");
                                return;
                            }
                            List<String> required =
                                    new ArrayList<>(
                                            Arrays.asList(
                                                    Manifest.permission.ACCESS_COARSE_LOCATION,
                                                    Manifest.permission.ACCESS_FINE_LOCATION));
                            if (ble.isChecked()) {
                                required.add(Manifest.permission.BLUETOOTH_SCAN);
                                required.add(Manifest.permission.BLUETOOTH_CONNECT);
                            }
                            if (Build.VERSION.SDK_INT >= 33)
                                required.add(Manifest.permission.POST_NOTIFICATIONS);
                            List<String> missing = new ArrayList<>();
                            for (String p : required)
                                if (a.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED)
                                    missing.add(p);
                            int n = duration.getSelectedItemPosition();
                            a.pref.edit()
                                    .putInt("androidPreset", n)
                                    .putBoolean("preferBle", ble.isChecked())
                                    .putBoolean("preferWifi", wifi.isChecked())
                                    .apply();
                            if (!missing.isEmpty()) {
                                a.requestPermissions(required.toArray(new String[0]), 71);
                                a.notice("Review permissions, then start the session.");
                                return;
                            }
                            try {
                                a.startForegroundService(
                                        new Intent(a, FieldCaptureService.class)
                                                .setAction("observe").putExtra("locationChoice",location.token())
                                                .putExtra("seconds", secs[n])
                                                .putExtra("wifi", wifi.isChecked())
                                                .putExtra("ble", ble.isChecked()));
                                a.notice(
                                        "Start requested · collector receipts appear under"
                                                + " Radios.");
                            } catch (RuntimeException e) {
                                a.notice("Android declined the foreground session.");
                            }
                        })
                .show();
    }

    boolean activeAndroid() {
        return FieldCaptureService.observing
                && a.getSharedPreferences(FieldCaptureService.PREF, 0).getLong("androidEnd", 0)
                        > SystemClock.elapsedRealtime();
    }

    void startLora() {
        a.panel.receiver(false);
    }

    void legacyLora() {
        JSONObject current = a.session();
        if (!a.demo
                && current != null
                && current.isNull("ended")
                && RfEvidence.recent(RfEvidence.ms(current, "heartbeat"), a.clock, 30000)) {
            a.notice("A survey already owns USB. Use its pause or stop control.");
            return;
        }
        LinearLayout f = form();
        int[] durations = {30, 120, 300, 900, 1800, 3600};
        Spinner length =
                options(
                        f,
                        "Bounded duration",
                        new String[] {
                            "30 seconds",
                            "2 minutes",
                            "5 minutes",
                            "15 minutes",
                            "30 minutes",
                            "1 hour"
                        },
                        a.pref.getInt("loraPreset", 2));
        a.ui.label(f, "Antenna / setup label", 15, RfPlot.TEXT);
        EditText antenna = new EditText(a);
        antenna.setSingleLine();
        antenna.setContentDescription("Antenna label");
        antenna.setFilters(new InputFilter[] {new InputFilter.LengthFilter(40)});
        antenna.setText(a.pref.getString("antenna", "mobile"));
        f.addView(antenna);
        CheckBox gps = new CheckBox(a);
        gps.setText("Record this receiver’s GPS for this survey");
        f.addView(gps);
        a.ui.label(
                f,
                "One USB radio. Android may ask for USB access. Pauses and reconnects count toward"
                        + " the time limit.",
                14,
                RfPlot.DIM);
        new AlertDialog.Builder(a)
                .setTitle("New LoRa survey")
                .setView(RegistryForms.scroll(a, f))
                .setNegativeButton("Cancel", null)
                .setPositiveButton(
                        "Review start",
                        (d, w) -> {
                            String label = antenna.getText().toString().trim();
                            if (!label.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,39}")) {
                                a.notice(
                                        "Use a short antenna label with letters, numbers, _ or -.");
                                return;
                            }
                            int n = length.getSelectedItemPosition();
                            a.pref.edit()
                                    .putString("antenna", label)
                                    .putInt("loraPreset", n)
                                    .apply();
                            command(
                                    "start",
                                    UUID.randomUUID().toString().replace("-", ""),
                                    Integer.toString(durations[n]),
                                    label,
                                    gps.isChecked() ? "1" : "0");
                        })
                .show();
    }

    void check() {
        if (a.demo) {
            a.notice("Training mode · the backend is simulated.");
            return;
        }
        match = false;
        EditText paste = new EditText(a);
        paste.setSingleLine();
        paste.setHint("Optional status line from Termux");
        paste.setFilters(new InputFilter[] {new InputFilter.LengthFilter(160)});
        new AlertDialog.Builder(a)
                .setTitle("Verify installed backend")
                .setMessage(
                        "Request the read-only fingerprint or paste the output of dd-pocket-backend"
                                + " status. Direct Termux access requires Android permission and"
                                + " allow-external-apps.")
                .setView(paste)
                .setPositiveButton(
                        "Request check", (d, w) -> send(new String[] {"status"}, "status"))
                .setNeutralButton(
                        "Check pasted line",
                        (d, w) -> {
                            match = DashboardActivity.matchesBackend(paste.getText().toString());
                            a.notice(
                                    match
                                            ? "Fingerprint matches this build."
                                            : "Fingerprint differs or is missing.");
                        })
                .setNegativeButton("Cancel", null)
                .show();
    }

    String guard() {
        return match ? "Verified this visit" : "Verification required";
    }

    void command(String op, String sid, String... options) {
        if (a.demo) {
            a.notice("Simulated view · USB commands are disabled.");
            return;
        }
        if (!sid.matches("[0-9a-f]{32}")) {
            a.notice("No verified survey ID.");
            return;
        }
        ArrayList<String> args =
                new ArrayList<>(Arrays.asList("lora", BuildConfig.BACKEND_ID, op, sid));
        Collections.addAll(args, options);
        String cmd = "dd-pocket-backend " + String.join(" ", args);
        AlertDialog.Builder b =
                new AlertDialog.Builder(a)
                        .setTitle("Review USB " + op)
                        .setMessage(
                                (op.equals("start")
                                                ? "Bounded passive reception · "
                                                        + options[0]
                                                        + " s · "
                                                        + options[1]
                                                        + " · GPS "
                                                        + (options[2].equals("1")
                                                                ? "enabled"
                                                                : "off")
                                                : "Session " + sid)
                                        + "\n\n"
                                        + (match
                                                ? "Termux rechecks the bundled fingerprint. Direct"
                                                      + " integration grants broad command access."
                                                : "Verify the backend to enable direct run. The"
                                                        + " copied command also checks its"
                                                        + " fingerprint."))
                        .setNegativeButton("Cancel", null)
                        .setNeutralButton(
                                "Copy command",
                                (d, w) -> {
                                    a.getSystemService(ClipboardManager.class)
                                            .setPrimaryClip(
                                                    ClipData.newPlainText(
                                                            "DD Pocket reviewed command", cmd));
                                    a.notice("Review and run the copied command in local Termux.");
                                });
        if (match)
            b.setPositiveButton(
                    "Run " + op,
                    (d, w) -> {
                        if (send(args.toArray(new String[0]), op)
                                && (op.equals("start") || op.equals("resume"))) {
                            int seconds =
                                    op.equals("start")
                                            ? Integer.parseInt(options[0])
                                            : a.remaining();
                            if (seconds > 0)
                                try {
                                    a.startForegroundService(
                                            new Intent(a, FieldCaptureService.class)
                                                    .setAction("lora")
                                                    .putExtra("sid", sid)
                                                    .putExtra(
                                                            "seconds",
                                                            Math.min(3600, Math.max(15, seconds))));
                                } catch (RuntimeException e) {
                                    a.notice(
                                            "USB request submitted · Android power lease"
                                                    + " unavailable.");
                                }
                        }
                    });
        else b.setPositiveButton("Verify backend", (d, w) -> check());
        b.show();
    }

    private boolean send(String[] args, String kind) {
        if (!kind.equals("status") && !match) return false;
        if (a.checkSelfPermission("com.termux.permission.RUN_COMMAND")
                != PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(new String[] {"com.termux.permission.RUN_COMMAND"}, 72);
            a.notice("Review the Termux permission, then retry.");
            return false;
        }
        Intent i =
                new Intent("com.termux.RUN_COMMAND")
                        .setClassName("com.termux", "com.termux.app.RunCommandService");
        i.putExtra(
                "com.termux.RUN_COMMAND_PATH",
                "/data/data/com.termux/files/usr/bin/dd-pocket-backend");
        i.putExtra("com.termux.RUN_COMMAND_ARGUMENTS", args);
        i.putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home");
        i.putExtra("com.termux.RUN_COMMAND_BACKGROUND", true);
        if (!kind.equals("start")) {
            pending = TermuxResult.prepare(a, i, kind);
            action = kind;
        }
        try {
            if (a.startService(i) == null) throw new IllegalStateException();
            a.notice("Request sent · waiting for Termux evidence.");
            return true;
        } catch (RuntimeException e) {
            pending = "";
            a.notice("Termux unavailable. The reviewed copy command remains available.");
            return false;
        }
    }

    void results() {
        if (pending.isEmpty()) return;
        SharedPreferences p = a.getSharedPreferences(TermuxResult.PREF, 0);
        if (pending.equals(p.getString("returned", ""))) {
            pending = "";
            boolean ok = p.getBoolean("ok", false);
            if (action.equals("status")) {
                match = ok;
                a.notice(
                        ok ? "Backend fingerprint verified." : "Backend mismatch or failed check.");
            } else
                a.notice(
                        ok
                                ? "Termux accepted " + action + " · see the session receipt."
                                : "Termux rejected " + action + ".");
        } else if (SystemClock.elapsedRealtime() - p.getLong("since", 0) > 60000) {
            pending = "";
            a.notice("Termux result timed out · inspect its local receipt.");
        }
    }
}
