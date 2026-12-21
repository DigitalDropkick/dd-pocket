package com.digitaldropkick.pocket;

import android.app.*;
import android.content.*;
import android.os.*;
import android.widget.*;

import com.digitaldropkick.radio.StationEndpoint;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

/** Local, explicit consent. No external intent or QR link can change the destination. */
public final class StationSettings extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private TextView state;
    private SharedPreferences settings;
    private final SharedPreferences.OnSharedPreferenceChangeListener updates = (p, k) -> refresh();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        settings = StationMode.settings(this);
        settings.registerOnSharedPreferenceChangeListener(updates);
        draw();
    }

    private void refresh() {
        String s = StationMode.status(this);
        if (s.isEmpty()) s = "Choose how to save station runs.";
        if (settings.contains("lastFolder"))
            s +=
                    "\nLast confirmed · "
                            + settings.getString("lastFolder", "")
                            + " · "
                            + settings.getLong("lastCount", 0)
                            + " rows";
        state.setText(s);
    }

    private void draw() {
        PocketUi ui = new PocketUi(this, "Station · every 15 minutes", this::finish);
        LinearLayout p = ui.body;
        state = ui.info(p, "");
        state.setTextColor(PocketUi.ACCENT);
        refresh();
        ui.section(p, "One-tap collection");
        ui.info(
                p,
                "Start station in Sweep records BLE and Android Wi-Fi until stopped. Each 15-minute"
                    + " interval and the final partial run save separately. No GPS, motion hints,"
                    + " Classic, native listening, USB radio or automatic site contribution.");
        ui.info(
                p,
                "Can run on battery. Stops at 5%, 39°C, a thermal warning, missing safety readings"
                        + " or under 1 GiB free. After reboot or a safety stop, check the phone and"
                        + " start again.");
        ui.section(p, "Private delivery");
        ui.info(
                p,
                "A linked station sends these new runs only, including broadcast identifiers,"
                    + " signal readings and original scan bytes. Both ZIPs stay on this phone. A"
                    + " network outage or Android sleep can delay receipt. Stop and save closes the"
                    + " current run. Pending uploads continue until paused.");
        boolean active = Rounds.active(this);
        ui.section(p, "Screen-off BLE");
        boolean alternate = StationFilters.selected(this);
        ui.info(
                p,
                alternate
                        ? "Compatibility selected · the second scan requests up to eight public"
                              + " company codes and two services. Other broadcasts can be absent"
                              + " with the screen off. The general scan remains enabled."
                        : "Standard · broad advertising type filters. If Android suspends this"
                              + " request, try compatibility. It favors Apple, Microsoft, Samsung,"
                              + " recent company codes, battery service and Mesh proxy.");
        ui.button(
                        p,
                        alternate ? "Use standard BLE filters" : "Try compatibility filters",
                        false,
                        () -> {
                            if (alternate) {
                                StationFilters.preferences(this)
                                        .edit()
                                        .putBoolean(StationFilters.KEY, false)
                                        .apply();
                                draw();
                            } else
                                worker.execute(
                                        () -> {
                                            try {
                                                StationFilters.enable(this);
                                                runOnUiThread(
                                                        () -> {
                                                            if (!isFinishing() && !isDestroyed())
                                                                draw();
                                                        });
                                            } catch (Exception failure) {
                                                runOnUiThread(
                                                        () ->
                                                                message(
                                                                        "Unable to prepare"
                                                                            + " compatibility"
                                                                            + " filters."));
                                            }
                                        });
                        })
                .setEnabled(!active);
        boolean linked =
                StationMode.valid(StationMode.target(this))
                        && !StationMode.LOCAL.equals(StationMode.target(this));
        ui.button(
                        p,
                        "Load station profile",
                        true,
                        () -> {
                            Intent pick =
                                    new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                            .setType("*/*")
                                            .addCategory(Intent.CATEGORY_OPENABLE)
                                            .putExtra(Intent.EXTRA_LOCAL_ONLY, true);
                            try {
                                startActivityForResult(pick, 17);
                            } catch (ActivityNotFoundException e) {
                                message("Choose a local file manager.");
                            }
                        })
                .setEnabled(!active);
        if (linked) {
            boolean paused = settings.getBoolean("paused", false);
            ui.button(
                    p,
                    paused ? "Resume delivery" : "Pause delivery",
                    false,
                    () -> {
                        settings.edit().putBoolean("paused", !paused).apply();
                        if (paused) StationOutbox.retry(this);
                        else message("An upload already in progress may finish.");
                        draw();
                    });
            ui.button(
                            p,
                            "Retry pending uploads",
                            false,
                            () -> {
                                StationOutbox.retry(this);
                                message("Checking saved runs.");
                            })
                    .setEnabled(!paused);
        }
        if (!StationMode.LOCAL.equals(StationMode.target(this)))
            ui.button(p, "Use local archives only", false, () -> save(null, null))
                    .setEnabled(!active);
        if (active) ui.info(p, "Finish the current recording to change the destination.");
        if (linked)
            ui.info(
                    p,
                    "Changing destinations holds older uploads. Restore their original profile to"
                            + " send them.");
        ui.button(p, "Back to Sweep", false, this::finish);
    }

    private void message(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    @Override
    protected void onActivityResult(int request, int code, Intent data) {
        super.onActivityResult(request, code, data);
        if (request != 17 || code != RESULT_OK || data == null || data.getData() == null) return;
        worker.execute(
                () -> {
                    try (InputStream in = getContentResolver().openInputStream(data.getData());
                            RfLedger db = new RfLedger(this, false)) {
                        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                        byte[] part = new byte[2048];
                        int n;
                        while ((n = in.read(part)) != -1) {
                            if (bytes.size() + n > 12288) throw new IOException();
                            bytes.write(part, 0, n);
                        }
                        String raw = bytes.toString(StandardCharsets.UTF_8.name()).trim();
                        StationEndpoint site = new StationEndpoint(raw, BuildConfig.DEBUG);
                        StationOutbox.authorize(site, db);
                        runOnUiThread(
                                () -> {
                                    if (isFinishing() || isDestroyed()) return;
                                    new AlertDialog.Builder(this)
                                            .setTitle("Link " + site.name + "?")
                                            .setMessage(
                                                    "Confirm this private station on the Acer.\n\n"
                                                            + "Certificate SHA-256\n"
                                                            + site.fingerprint
                                                            + "\n\n"
                                                            + "Only new station runs will send"
                                                            + " their original recordings here."
                                                            + " Start station separately in Sweep.")
                                            .setPositiveButton(
                                                    "Link station", (d, w) -> save(raw, site))
                                            .setNegativeButton("Cancel", null)
                                            .show();
                                });
                    } catch (Exception unavailable) {
                        runOnUiThread(
                                () ->
                                        message(
                                                "Check the station certificate, date and phone"
                                                        + " profile."));
                    }
                });
    }

    private void save(String raw, StationEndpoint site) {
        if (Rounds.active(this)) return;
        try {
            String target = site == null ? StationMode.LOCAL : site.binding();
            SharedPreferences.Editor edit = settings.edit();
            if (!target.equals(StationMode.target(this))) edit.clear();
            edit.putString("target", target)
                    .putString("profile", raw)
                    .putString("label", site == null ? "Local" : site.name)
                    .apply();
            if (site != null) StationOutbox.retry(this);
            message("Saved. Tap Start station in Sweep.");
            finish();
        } catch (Exception failure) {
            message("Station setup unavailable.");
        }
    }

    @Override
    protected void onDestroy() {
        if (settings != null) settings.unregisterOnSharedPreferenceChangeListener(updates);
        worker.shutdownNow();
        super.onDestroy();
    }
}
