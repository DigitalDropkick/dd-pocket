package com.digitaldropkick.pocket;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.*;
import android.provider.Settings;
import android.widget.*;
import java.nio.file.*;
import java.text.DateFormat;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/**
 * Operator controls for the existing recording service. Leaving this screen never confirms a stage.
 */
public final class HomeTrialActivity extends Activity {
  private PocketUi ui;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private TextView clock, counts;
  private String view = "", previous = "";
  private boolean querying;
  private JSONObject analysis;
  private String inspected = "";
  private final Runnable tick =
      new Runnable() {
        public void run() {
          draw();
          main.postDelayed(this, 1000);
        }
      };

  @Override
  public void onCreate(Bundle b) {
    super.onCreate(b);
    ui = new PocketUi(this, "Guided Home test", this::finish);
    HomeTrialController.channel(this);
    if (b != null) inspected = b.getString("inspected", "");
  }

  @Override
  public void onSaveInstanceState(Bundle b) {
    super.onSaveInstanceState(b);
    b.putString("inspected", inspected);
  }

  @Override
  public void onResume() {
    super.onResume();
    previous = "";
    main.post(tick);
  }

  @Override
  public void onPause() {
    main.removeCallbacks(tick);
    super.onPause();
  }

  @Override
  public void onDestroy() {
    worker.shutdown();
    super.onDestroy();
  }

  private void reset() {
    ui.body.removeAllViews();
    ui.body.addView(ui.title);
    clock = null;
    counts = null;
  }

  private void error(String msg) {
    if (!isFinishing() && !isDestroyed())
      new AlertDialog.Builder(this)
          .setTitle("Guided Home test")
          .setMessage(msg)
          .setPositiveButton("Close", null)
          .show();
  }

  private void help(String message) {
    ui.info(ui.body, message);
  }

  private void button(String text, boolean primary, Runnable r) {
    ui.button(ui.body, text, primary, r);
  }

  private void draw() {
    if (!view.isEmpty()) return;
    try {
      HomeTrialController.recoverOrphan(this);
      JSONObject t = HomeTrial.get(this);
      String token =
          t == null
              ? "none"
              : t.getString("id")
                  + t.getString("state")
                  + t.getInt("stage")
                  + t.getJSONArray("segments").length()
                  + t.getJSONArray("events").length();
      if (!previous.equals(token)) {
        previous = token;
        reset();
        if (t == null || HomeTrial.terminal(t)) {
          help(
              "Six confirmed stages · 40 minutes of measurement. Keep the OnePlus stationary on"
                  + " Home Wi-Fi.");
          if (t != null) {
            help("Last test · " + t.getString("state"));
            button("Stage comparisons and candidates", false, () -> report(t));
            button("Export private test ZIP", false, () -> export(t));
          }
          button("Start baseline", true, this::create);
          button("Test history", false, this::history);
          return;
        }
        int step = t.getInt("stage");
        boolean running = t.optString("state").equals("running");
        help("Stage " + (step + 1) + " of 6 · " + HomeTrial.NAMES[step]);
        help(HomeTrial.INSTRUCTIONS[step]);
        clock = ui.text("", 24, PocketUi.INK, true);
        ui.body.addView(clock);
        counts = ui.text("Reading stage totals…", 14, PocketUi.MUTED, false);
        ui.body.addView(counts);
        if (running) button("Pause and save", true, () -> operation(t, HomeTrial.PAUSE));
        else
          button(
              t.optString("state").equals("paused")
                  ? "Confirm and resume"
                  : "Confirm and start stage",
              true,
              () -> confirm(t));
        JSONArray events = t.getJSONArray("events");
        if (events.length() > 0)
          help(events.getJSONObject(events.length() - 1).optString("detail"));
        button("Review stages and priority signals", false, () -> report(t));
        button("Export private test ZIP", false, () -> export(t));
        button(
            "Abort test",
            false,
            () ->
                new AlertDialog.Builder(this)
                    .setTitle("Abort and save this test?")
                    .setMessage(
                        "All recorded segments stay available. Restore the original device states.")
                    .setPositiveButton("Abort and save", (d, i) -> operation(t, HomeTrial.ABORT))
                    .setNegativeButton("Keep test", null)
                    .show());
      }
      if (t != null && clock != null) {
        long s = (HomeTrial.remaining(t, SystemClock.elapsedRealtime()) + 999) / 1000;
        clock.setText(
            String.format(
                Locale.US,
                "%s · %d:%02d",
                t.optString("state").equals("running")
                    ? "Recording"
                    : t.optString("state").equals("paused") ? "Paused" : "Awaiting confirmation",
                s / 60,
                s % 60));
        totals(t, token);
      }
    } catch (Exception e) {
      if (!previous.equals("error")) {
        previous = "error";
        reset();
        help("Unable to read the saved test. " + e.getMessage());
      }
    }
  }

  private void totals(JSONObject t, String token) throws JSONException {
    if (querying) return;
    String stage = t.getInt("stage") + "";
    List<String> owners = new ArrayList<>();
    JSONArray a = t.getJSONArray("segments");
    for (int n = 0; n < a.length(); n++)
      if (stage.equals(a.getJSONObject(n).optString("stage")))
        owners.add(a.getJSONObject(n).getString("owner"));
    if (owners.isEmpty()) {
      counts.setText("No measurements in this stage yet.");
      return;
    }
    querying = true;
    worker.execute(
        () -> {
          String result;
          try (RfLedger store = new RfLedger(this, false)) {
            Map<String, Long> totals = new LinkedHashMap<>();
            SQLiteDatabase db = store.getReadableDatabase();
            for (String id : owners) {
              String prefix = HomeTrialReport.LINK + id + "/";
              try (Cursor c =
                  db.rawQuery(
                      "SELECT src,count(*) FROM observation WHERE sid IN (SELECT substr(name,?)"
                          + " FROM receipt WHERE name>=? AND name<?) AND category IN "
                          + ObservationWindow.MEASURED
                          + " GROUP BY src",
                      new String[] {
                        "" + (prefix.length() + 1),
                        prefix,
                        prefix.substring(0, prefix.length() - 1) + "0"
                      })) {
                while (c.moveToNext()) totals.merge(c.getString(0), c.getLong(1), Long::sum);
              }
            }
            result =
                "Saved RF measurements · BLE "
                    + totals.getOrDefault(RfEvidence.BLE, 0L)
                    + " · Wi-Fi "
                    + totals.getOrDefault(RfEvidence.WIFI, 0L)
                    + " · Classic "
                    + totals.getOrDefault(PhoneBluetooth.CLASSIC, 0L);
          } catch (Exception e) {
            result = "Stage totals unavailable · " + e.getClass().getSimpleName();
          }
          String msg = result;
          runOnUiThread(
              () -> {
                querying = false;
                if (!isDestroyed() && view.isEmpty() && previous.equals(token) && counts != null)
                  counts.setText(msg);
              });
        });
  }

  private void create() {
    EditText watch = new EditText(this);
    watch.setMinLines(3);
    watch.setHint("Optional exact addresses, one per line");
    new AlertDialog.Builder(this)
        .setTitle("Prepare Home baseline")
        .setMessage(
            "Enter any priority addresses. The next screen waits for confirmation before it"
                + " records.")
        .setView(watch)
        .setNegativeButton("Cancel", null)
        .setPositiveButton(
            "Prepare",
            (d, i) -> {
              try {
                JSONObject latest = HomeTrial.get(this);
                if (latest != null && !HomeTrial.terminal(latest)) return;
                JSONObject t =
                    HomeTrial.create(
                        System.currentTimeMillis(),
                        HomeTrial.priorities(watch.getText().toString()));
                HomeTrial.save(this, t);
                HomeTrialController.alert(this, HomeTrial.INSTRUCTIONS[0]);
                draw();
              } catch (Exception e) {
                error(e.getMessage());
              }
            })
        .show();
  }

  private void confirm(JSONObject t) {
    List<String> need = new ArrayList<>();
    for (String perm :
        new String[] {
          Manifest.permission.BLUETOOTH_SCAN,
          Manifest.permission.BLUETOOTH_CONNECT,
          Manifest.permission.ACCESS_FINE_LOCATION
        }) if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) need.add(perm);
    if (need.contains(Manifest.permission.ACCESS_FINE_LOCATION))
      need.add(Manifest.permission.ACCESS_COARSE_LOCATION);
    if (Build.VERSION.SDK_INT >= 33
        && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.POST_NOTIFICATIONS);
    if (!need.isEmpty()) {
      requestPermissions(need.toArray(new String[0]), 84);
      return;
    }
    NotificationManager n = getSystemService(NotificationManager.class);
    NotificationChannel channel = n.getNotificationChannel(HomeTrialController.CHANNEL);
    if (!n.areNotificationsEnabled()
        || channel.getImportance() == NotificationManager.IMPORTANCE_NONE) {
      new AlertDialog.Builder(this)
          .setTitle("Enable stage alerts")
          .setMessage("Enable notifications for Guided baseline actions, then return to confirm.")
          .setPositiveButton(
              "Notification settings",
              (d, i) ->
                  startActivity(
                      new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                          .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())
                          .putExtra(Settings.EXTRA_CHANNEL_ID, HomeTrialController.CHANNEL)))
          .setNegativeButton("Cancel", null)
          .show();
      return;
    }
    CheckBox classic = new CheckBox(this);
    classic.setText("Include an active Bluetooth Classic inquiry in the last 30 seconds of this segment. This pauses BLE.");
    new AlertDialog.Builder(this)
        .setView(classic)
        .setTitle("Confirm " + HomeTrial.NAMES[t.optInt("stage")])
        .setMessage(
            HomeTrial.INSTRUCTIONS[t.optInt("stage")]
                + "\n\n"
                + "Confirm Home Wi-Fi is independent of the iPhone. Phone sound, vibration and Do"
                + " Not Disturb settings control stage alerts.")
        .setPositiveButton("States confirmed", (d, i) -> operation(t, HomeTrial.START, classic.isChecked()))
        .setNegativeButton("Wait", null)
        .show();
  }

  private void operation(JSONObject t, String action) {
    operation(t, action, false);
  }

  private void operation(JSONObject t, String action, boolean classic) {
    try {
      startForegroundService(
          new Intent(this, FieldCaptureService.class)
              .setAction(action)
              .putExtra("classic", classic)
              .putExtra("trial", t.getString("id"))
              .putExtra("step", t.getInt("stage"))
              .putExtra("revision", t.getJSONArray("segments").length()));
    } catch (Exception e) {
      error("Android could not start the requested action. " + e.getMessage());
    }
  }

  private void history() {
    try {
      List<JSONObject> all = HomeTrial.history(this);
      if (all.isEmpty()) {
        error("No saved test yet.");
        return;
      }
      String[] labels = new String[all.size()];
      for (int i = 0; i < all.size(); i++)
        labels[i] =
            DateFormat.getDateTimeInstance().format(new Date(all.get(i).optLong("created_ms")))
                + " · "
                + all.get(i).optString("state");
      new AlertDialog.Builder(this)
          .setTitle("Saved Home tests")
          .setItems(labels, (d, i) -> report(all.get(i)))
          .setNegativeButton("Close", null)
          .show();
    } catch (Exception e) {
      error(e.getMessage());
    }
  }

  private void live() {
    view = "";
    previous = "";
    inspected = "";
    analysis = null;
    draw();
  }

  private void report(JSONObject t) {
    view = "report";
    inspected = t.optString("id");
    reset();
    help("Comparing the stage recordings and earlier exact-address history…");
    button("Back to test", false, this::live);
    worker.execute(
        () -> {
          try (RfLedger store = new RfLedger(this, false)) {
            JSONObject result = read(store, t, null);
            runOnUiThread(
                () -> {
                  if (!isDestroyed()
                      && view.equals("report")
                      && inspected.equals(t.optString("id"))) {
                    analysis = result;
                    showReport(t);
                  }
                });
          } catch (Exception e) {
            runOnUiThread(() -> error(e.getMessage()));
          }
        });
  }

  private static JSONObject read(RfLedger store, JSONObject t, Path output) throws Exception {
    SQLiteDatabase db = store.getReadableDatabase();
    db.beginTransactionNonExclusive();
    try {
      if (output != null) {
        HomeTrialExport.write(db, t, output);
        return null;
      }
      return HomeTrialReport.analyze(db, t, null);
    } finally {
      db.endTransaction();
    }
  }

  private void showReport(JSONObject t) {
    reset();
    button("Back to current test", false, this::live);
    help("Changes refer to exact radio identities and observed scanner windows.");
    JSONArray stages = analysis.optJSONArray("stages");
    for (int i = 0; i < stages.length(); i++) {
      JSONObject s = stages.optJSONObject(i);
      ui.tile(
          ui.body,
          s.optString("name"),
          s.optBoolean("has_measurement_window")
              ? s.optInt("unique_radio_identities")
                  + " identities · "
                  + s.optJSONArray("first_in_test").length()
                  + " first in test · "
                  + s.optJSONArray("returned").length()
                  + " returned"
              : "Awaiting recording",
          () -> stageView(s, t));
    }
    button(
        "Priority addresses and prior evidence",
        false,
        () -> {
          JSONArray list = new JSONArray(),
              all = analysis.optJSONArray("historical_before_trial"),
              priority = t.optJSONArray("priorities");
          for (int i = 0; i < all.length(); i++)
            for (int j = 0; j < priority.length(); j++)
              if (priority.optString(j).equals(all.optJSONObject(i).optString("address")))
                list.put(all.optJSONObject(i));
          browse("Priority history", list, 0, false, t);
        });
    button(
        "Review identity suggestions",
        false,
        () -> browse("Candidate review", analysis.optJSONArray("suggestions"), 0, true, t));
    button("Export private test ZIP", false, () -> export(t));
  }

  private void stageView(JSONObject stage, JSONObject trial) {
    reset();
    button("Back to comparisons", false, () -> showReport(trial));
    help(
        stage.optString("name")
            + " · "
            + (stage.optBoolean("completed")
                ? "completed"
                : stage.optBoolean("has_measurement_window")
                    ? "partial or recording"
                    : "awaiting confirmation"));
    if (!stage.optBoolean("has_measurement_window")) return;
    help(
        stage.optInt("unique_exact_addresses")
            + " exact addresses · "
            + stage.optInt("unique_radio_identities")
            + " radio identities");
    for (int i = 0; i < stage.optJSONArray("sources").length(); i++) {
      JSONObject src = stage.optJSONArray("sources").optJSONObject(i),
          stats = src.optJSONObject("statistics");
      long ms = src.optLong("recording_window_ms");
      String signal =
          stats == null || stats.isNull("median_dbm")
              ? ""
              : " · median " + stats.optDouble("median_dbm") + " dBm";
      help(
          src.optString("source")
              + " · "
              + src.optLong("observations")
              + " readings in "
              + ms / 1000
              + " s"
              + signal
              + (src.optBoolean("eligible_for_comparison") ? "" : " · limited coverage"));
    }
    help(
        "GPS fixes "
            + stage.optLong("gps_fixes")
            + " · local Bluetooth records "
            + stage.optLong("phone_local_events"));
    help(
        "First in test "
            + stage.optJSONArray("first_in_test").length()
            + " · returned "
            + stage.optJSONArray("returned").length()
            + " · not heard again "
            + stage.optJSONArray("not_reobserved").length());
    button(
        "Inspect measured identities",
        false,
        () -> browse("Stage readings", stage.optJSONArray("identities"), 0, false, trial));
    button("Sources, gaps and exact changes", false, () -> details(stage.optString("name"), stage));
  }

  private void details(String title, JSONObject data) {
    try {
      TextView text = new TextView(this);
      text.setTextIsSelectable(true);
      text.setText(data.toString(2));
      ScrollView scroll = new ScrollView(this);
      scroll.addView(text);
      new AlertDialog.Builder(this)
          .setTitle(title)
          .setView(scroll)
          .setPositiveButton("Close", null)
          .show();
    } catch (Exception e) {
      error(e.getMessage());
    }
  }

  private void browse(
      String heading, JSONArray rows, int page, boolean decisions, JSONObject trial) {
    if (rows.length() == 0) {
      error("No " + heading.toLowerCase(Locale.ROOT) + " entries with the current evidence.");
      return;
    }
    int start = page * 15, end = Math.min(rows.length(), start + 15);
    String[] labels = new String[end - start];
    for (int i = start; i < end; i++) {
      JSONObject j = rows.optJSONObject(i);
      labels[i - start] =
          j.optString("address")
              + " · "
              + j.optString("role")
              + "\n"
              + (decisions
                  ? j.optString("subject") + " · " + j.optString("candidate_confidence")
                  : j.has("measured")
                      ? j.optLong("measured") + " earlier measurements"
                      : j.optLong("records") + " stage measurements");
    }
    AlertDialog.Builder dialog =
        new AlertDialog.Builder(this)
            .setTitle(heading + " · " + (start + 1) + "–" + end + " of " + rows.length())
            .setItems(
                labels,
                (d, i) -> {
                  JSONObject item = rows.optJSONObject(start + i);
                  if (decisions) decide(item, trial);
                  else details("Exact-address evidence", item);
                })
            .setNegativeButton("Close", null);
    if (end < rows.length())
      dialog.setPositiveButton("Next", (d, i) -> browse(heading, rows, page + 1, decisions, trial));
    if (start > 0)
      dialog.setNeutralButton(
          "Previous", (d, i) -> browse(heading, rows, page - 1, decisions, trial));
    dialog.show();
  }

  private void decide(JSONObject item, JSONObject shown) {
    try {
      JSONObject latest = HomeTrial.get(this, shown.getString("id"));
      new AlertDialog.Builder(this)
          .setTitle(item.optString("address") + " · " + item.optString("subject"))
          .setMessage(
              item.optString("pattern")
                  + ". "
                  + item.optString("candidate_confidence")
                  + ". "
                  + item.optString("limitation")
                  + "\n\nReview status: "
                  + latest.getJSONObject("decisions").optString(item.getString("key"), "unreviewed")
                  + ". Accept saves a candidate. To verify ownership, open its radar detail and"
                  + " choose Compare with my device.")
          .setPositiveButton(
              "Accept candidate", (d, i) -> decision(shown, item, "accepted candidate"))
          .setNegativeButton("Reject", (d, i) -> decision(shown, item, "rejected"))
          .setNeutralButton("Defer", (d, i) -> decision(shown, item, "deferred"))
          .show();
    } catch (Exception e) {
      error(e.getMessage());
    }
  }

  private void decision(JSONObject shown, JSONObject item, String choice) {
    try {
      JSONObject latest = HomeTrial.get(this, shown.getString("id"));
      latest.getJSONObject("decisions").put(item.getString("key"), choice);
      HomeTrial.event(
          latest,
          "Candidate " + item.getString("key") + " · " + choice,
          System.currentTimeMillis());
      HomeTrial.updateSaved(this, latest);
      Toast.makeText(this, "Review saved", Toast.LENGTH_SHORT).show();
    } catch (Exception e) {
      error(e.getMessage());
    }
  }

  private void export(JSONObject t) {
    inspected = t.optString("id");
    new AlertDialog.Builder(this)
        .setTitle("Export complete private test?")
        .setMessage(
            "Includes exact radio addresses, metadata, registry labels, original stage rows and"
                + " receiver GPS if recorded. Choose local device storage.")
        .setPositiveButton(
            "Choose local file",
            (d, i) ->
                startActivityForResult(
                    new Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("application/zip")
                        .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                        .putExtra(Intent.EXTRA_TITLE, "DD-Pocket-Home-" + inspected + ".zip"),
                    85))
        .setNegativeButton("Cancel", null)
        .show();
  }

  @Override
  public void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request != 85 || result != RESULT_OK || data == null || data.getData() == null) return;
    final String selected = inspected;
    final android.net.Uri destination = data.getData();
    worker.execute(
        () -> {
          Path file = null;
          try (RfLedger store = new RfLedger(this, false)) {
            JSONObject t = HomeTrial.get(this, selected);
            file = Files.createTempFile(getCacheDir().toPath(), "guided-home-", ".zip");
            read(store, t, file);
            RetainedResults.writeLocal(this, destination, file);
            runOnUiThread(() -> error("Verified private ZIP saved to local storage."));
          } catch (Exception e) {
            runOnUiThread(
                () -> error("Export failed. Original records retained. " + e.getMessage()));
          } finally {
            if (file != null)
              try {
                Files.deleteIfExists(file);
              } catch (Exception ignored) {
              }
          }
        });
  }

  @Override
  public void onBackPressed() {
    if (!view.isEmpty()) live();
    else super.onBackPressed();
  }
}
