package com.digitaldropkick.pocket;

import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.widget.*;
import java.nio.file.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/** One local export form. A successful readback is the only path that advances the cursor. */
public final class AnalysisExportActivity extends Activity {
  private static final int SAVE = 73;
  private static final String[] MODES = {"complete", "incremental", "diagnostic", "period"};
  private static final int[] MODE_IDS = {
    R.id.analysis_complete,
    R.id.analysis_incremental,
    R.id.analysis_diagnostic,
    R.id.analysis_period
  };
  private static final int[] BITS = {
    AnalysisExport.GPS,
    AnalysisExport.ADDRESS,
    AnalysisExport.NAMES,
    AnalysisExport.CONTEXT,
    AnalysisExport.ORIGINALS,
    AnalysisExport.BACKEND,
    AnalysisExport.PCAP
  };
  private static final String[] FIELDS = {
    "Precise receiver GPS",
    "Radio addresses and node IDs",
    "Names, SSIDs and antenna labels",
    "Private registry, baseline and operator context",
    "Original phone records and archived reports",
    "Linked Termux surveys and diagnostics",
    "Original PCAP files (may contain private traffic)"
  };
  private final ExecutorService io = Executors.newSingleThreadExecutor();
  private final Handler main = new Handler(Looper.getMainLooper());
  private final CheckBox[] fields = new CheckBox[BITS.length];
  private RadioGroup modes;
  private Spinner duration;
  private Button periodSave;
  private long periodEnd;
  private int selectedHours;
  private String periodFileName = "";
  private PocketUi ui;
  private TextView status;
  private Button create;
  private RfLedger db;
  private boolean working;
  private String request = "", selectedMode = "";
  private int selectedOptions;
  private long upper;
  private Path staged;

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    db = new RfLedger(this, false);
    ui = new PocketUi(this, "Analysis export", this::finish);
    ui.info(
        ui.body, "Save a verified local ZIP for analysis. Original records stay on this phone.");
    ui.button(ui.body,"Export a saved run by source",false,()->RunExportActivity.open(this,""));
    modes = new RadioGroup(this);
    ui.body.addView(modes);
    String[] labels = {
      "Complete · retained evidence",
      "Incremental · since verified export",
      "Diagnostic · counts and writer health",
      "Time window · rolling measurements"
    };
    for (int i = 0; i < labels.length; i++) {
      RadioButton b = new RadioButton(this);
      b.setId(MODE_IDS[i]);
      b.setText(labels[i]);
      modes.addView(b);
    }
    boolean quick = getIntent().getBooleanExtra("period", false);
    modes.check(quick ? R.id.analysis_period : R.id.analysis_complete);
    duration = ui.options(ui.body, "Export time window", ExportPeriod.LABELS, 2);
    periodSave = ui.button(ui.body, "Save time-window ZIP", true, this::start);
    duration.setOnItemSelectedListener(
        new AdapterView.OnItemSelectedListener() {
          public void onNothingSelected(AdapterView<?> parent) {}

          public void onItemSelected(
              AdapterView<?> parent, android.view.View v, int index, long id) {
            update();
          }
        });
    ui.section(ui.body, "Include private fields");
    ui.info(
        ui.body,
        "Defaults hide identifiers and coordinates. Original records, personal context and Termux"
            + " bundles require all three private fields. Each selection has its own incremental"
            + " cursor.");
    for (int i = 0; i < BITS.length; i++) {
      CheckBox b = new CheckBox(this);
      fields[i] = b;
      b.setText(FIELDS[i]);
      ui.body.addView(b);
      b.setOnCheckedChangeListener((button, on) -> update());
    }
    ui.pair(
        ui.body,
        "Shareable fields",
        () -> preset(false),
        "Full private fields",
        () -> preset(true));
    create = ui.button(ui.body, "Create analysis ZIP", true, this::start);
    status =
        ui.info(
            ui.body,
            "ZIPs save to your survey folder (Downloads/DDK-Surveys by default). Start a recording"
                + " on Home to keep future readings. Temporary Live readings expire. Shareable"
                + " aliases let you compare the same exact identity across ZIPs.");
    ui.body.removeView(status);
    ui.body.addView(status, ui.body.indexOfChild(periodSave) + 1);
    if (quick)
      status.setText(
          getSharedPreferences("analysis-period", 0)
              .getString("last", status.getText().toString()));
    if (state != null) {
      modes.check(state.getInt("mode", R.id.analysis_complete));
      int mask = state.getInt("mask");
      for (int i = 0; i < BITS.length; i++) fields[i].setChecked((mask & BITS[i]) != 0);
      request = state.getString("request", "");
      selectedMode = state.getString("selectedMode", "");
      selectedOptions = state.getInt("selectedOptions");
      selectedHours = state.getInt("hours");
      periodEnd = state.getLong("periodEnd");
      periodFileName = state.getString("periodFileName", "");
      duration.setSelection(state.getInt("duration", 2));
      upper = state.getLong("upper");
      String name = state.getString("staged", "");
      if (name.matches("analysis-[0-9A-Za-z-]+\\.zip")) {
        staged = getCacheDir().toPath().resolve(name);
        working = Files.isRegularFile(staged);
      }
      working |= !request.isEmpty();
      status.setText(state.getString("status", "Ready."));
      if (!working && state.getBoolean("working"))
        status.setText("Export interrupted. Retry from the last verified cursor.");
    }
    modes.setOnCheckedChangeListener((g, id) -> update());
    update();
  }

  private void preset(boolean personal) {
    if (working || modes.getCheckedRadioButtonId() == R.id.analysis_diagnostic) return;
    for (int i = 0; i < BITS.length; i++)
      fields[i].setChecked(personal && fields[i].isEnabled() && BITS[i] != AnalysisExport.PCAP);
  }

  private int mask() {
    int n = 0;
    for (int i = 0; i < BITS.length; i++) if (fields[i].isChecked()) n |= BITS[i];
    return n;
  }

  private void update() {
    if (create == null || fields[BITS.length - 1] == null) return;
    boolean diagnostic = modes.getCheckedRadioButtonId() == R.id.analysis_diagnostic;
    boolean privateFields =
        !diagnostic && (mask() & AnalysisExport.PRIVATE) == AnalysisExport.PRIVATE;
    boolean linked =
        RfFeed.allowed(FieldDashboard.linkedTree(this))
            && checkSelfPermission(MonitorBridge.PERMISSION) == PackageManager.PERMISSION_GRANTED;
    for (int i = 0; i < BITS.length; i++) {
      boolean permitted =
          !diagnostic
              && (i < 3 || privateFields)
              && (i < 5 || linked)
              && (i != 6 || fields[5].isChecked());
      if (!permitted && fields[i].isChecked()) fields[i].setChecked(false);
      fields[i].setEnabled(!working && permitted);
    }
    for (int i = 0; i < modes.getChildCount(); i++) modes.getChildAt(i).setEnabled(!working);
    boolean period = modes.getCheckedRadioButtonId() == R.id.analysis_period;
    duration.setVisibility(period ? android.view.View.VISIBLE : android.view.View.GONE);
    periodSave.setVisibility(duration.getVisibility());
    duration.setEnabled(!working);
    periodSave.setEnabled(!working);
    int index = duration.getSelectedItemPosition();
    if (index >= 0) periodSave.setText("Save " + ExportPeriod.LABELS[index] + " ZIP");
    create.setVisibility(period ? android.view.View.GONE : android.view.View.VISIBLE);
    create.setEnabled(!working);
  }

  private void start() {
    if (working) return;
    selectedMode = MODES[modes.indexOfChild(modes.findViewById(modes.getCheckedRadioButtonId()))];
    selectedOptions = mask();
    selectedHours = ExportPeriod.HOURS[duration.getSelectedItemPosition()];
    periodEnd = System.currentTimeMillis();
    periodFileName =
        "DD-Pocket-"
            + selectedHours
            + "h-"
            + java.time.Instant.ofEpochMilli(periodEnd).toString().replace(':', '-')
            + "-"
            + java.util.UUID.randomUUID().toString().substring(0, 8)
            + ".zip";
    working = true;
    update();
    if ((selectedOptions & AnalysisExport.BACKEND) != 0) {
      try {
        request =
            MonitorBridge.send(
                this,
                "bundle",
                "all",
                (selectedOptions & AnalysisExport.PCAP) != 0 ? "originals" : "metadata");
        status.setText("Preparing linked Termux results…");
        main.postDelayed(poll, 500);
      } catch (Exception e) {
        failed("Termux could not start. Check the report-folder grant and backend setup.");
      }
    } else build(null);
  }

  private final Runnable poll =
      new Runnable() {
        public void run() {
          if (request.isEmpty() || isFinishing() || isDestroyed()) return;
          SharedPreferences p = MonitorBridge.prefs(AnalysisExportActivity.this);
          if (MonitorBridge.pending(p, "bundle")) {
            main.postDelayed(this, 500);
            return;
          }
          JSONObject receipt = MonitorBridge.result(p, "bundle");
          if (!request.equals(p.getString("completed_id.bundle", "")) || receipt.has("error")) {
            failed("Termux bundle unavailable. Retry or clear the linked results selection.");
            return;
          }
          request = "";
          build(receipt);
        }
      };

  private boolean alive() {
    return !isFinishing() && !isDestroyed();
  }

  private void build(JSONObject receipt) {
    status.setText("Reading saved evidence and calculating checksums…");
    final String mode = selectedMode;
    final int opts = selectedOptions;
    io.execute(
        () -> {
          Path file = null;
          String stage = "read saved evidence";
          try {
            Path backend = receipt == null ? null : new RetainedResults(this).receive(receipt);
            file = Files.createTempFile(getCacheDir().toPath(), "analysis-", ".zip");
            ExportPeriod period =
                mode.equals("period") ? new ExportPeriod(selectedHours, periodEnd) : null;
            JSONObject m = AnalysisExport.write(this, db, file, mode, opts, backend, period);
            if (period != null) {
              String target = SurveyExports.target(this);
              stage = "write and verify your selected local folder";
              AnalysisExport.savePeriod(this, file, target, periodFileName);
              remove(file);
              String location =
                  SurveyExports.DOWNLOADS.equals(target)
                      ? "Downloads/DDK-Surveys"
                      : "your selected survey folder";
              String saved =
                  "Time-window ZIP verified locally · "
                      + m.getLong("records_exported")
                      + " journal rows\n"
                      + location
                      + "/"
                      + periodFileName;
              getSharedPreferences("analysis-period", 0).edit().putString("last", saved).apply();
              runOnUiThread(() -> failed(saved));
              return;
            }
            Path done = file;
            runOnUiThread(
                () -> {
                  if (!alive()) {
                    remove(done);
                    return;
                  }
                  staged = done;
                  upper = m.optLong("through_cursor");
                  Intent pick =
                      new Intent(Intent.ACTION_CREATE_DOCUMENT)
                          .addCategory(Intent.CATEGORY_OPENABLE)
                          .setType("application/zip")
                          .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                          .putExtra(
                              Intent.EXTRA_TITLE,
                              "DD-Pocket-analysis-"
                                  + mode
                                  + "-"
                                  + System.currentTimeMillis()
                                  + ".zip");
                  try {
                    startActivityForResult(pick, SAVE);
                    status.setText("Choose a local destination.");
                  } catch (RuntimeException unavailable) {
                    remove(staged);
                    staged = null;
                    failed("Local document picker unavailable. Retry after enabling Files.");
                  }
                });
          } catch (Exception e) {
            remove(file);
            String reason =
                "Could not "
                    + stage
                    + " ("
                    + e.getClass().getSimpleName()
                    + "). Check available storage and folder access, then retry. Verified cursor"
                    + " preserved.";
            runOnUiThread(() -> failed(reason));
          }
        });
  }

  private static void remove(Path path) {
    if (path != null)
      try {
        Files.deleteIfExists(path);
      } catch (java.io.IOException ignored) {
      }
  }

  private void failed(String message) {
    if (!alive()) return;
    request = "";
    working = false;
    status.setText(message);
    update();
  }

  @Override
  protected void onActivityResult(int code, int result, Intent data) {
    super.onActivityResult(code, result, data);
    if (code != SAVE) return;
    Path file = staged;
    if (result != RESULT_OK || data == null || data.getData() == null || file == null) {
      remove(file);
      staged = null;
      failed("Export cancelled. Verified cursor preserved.");
      return;
    }
    status.setText("Verifying the saved copy…");
    final int opts = selectedOptions;
    final long watermark = upper;
    final boolean diagnostic = selectedMode.equals("diagnostic");
    io.execute(
        () -> {
          String message;
          try {
            RetainedResults.writeLocal(this, data.getData(), file);
            if (!diagnostic) AnalysisExport.confirm(db.getWritableDatabase(), opts, watermark);
            message =
                diagnostic
                    ? "Diagnostic export verified locally."
                    : "Local export verified through cursor " + watermark + ".";
          } catch (Exception e) {
            message =
                "Verification failed. Retry to create a complete local copy. Verified cursor"
                    + " preserved.";
          } finally {
            remove(file);
          }
          String outcome = message;
          runOnUiThread(
              () -> {
                staged = null;
                failed(outcome);
              });
        });
  }

  @Override
  protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    state.putInt("mode", modes.getCheckedRadioButtonId());
    state.putInt("mask", mask());
    state.putString("request", request);
    state.putString("selectedMode", selectedMode);
    state.putInt("selectedOptions", selectedOptions);
    state.putInt("duration", duration.getSelectedItemPosition());
    state.putInt("hours", selectedHours);
    state.putLong("periodEnd", periodEnd);
    state.putString("periodFileName", periodFileName);
    state.putLong("upper", upper);
    state.putBoolean("working", working);
    state.putString("status", status.getText().toString());
    if (staged != null) state.putString("staged", staged.getFileName().toString());
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (!request.isEmpty()) main.post(poll);
  }

  @Override
  protected void onPause() {
    main.removeCallbacks(poll);
    super.onPause();
  }

  @Override
  protected void onDestroy() {
    main.removeCallbacks(poll);
    io.execute(db::close);
    io.shutdown();
    super.onDestroy();
  }
}
