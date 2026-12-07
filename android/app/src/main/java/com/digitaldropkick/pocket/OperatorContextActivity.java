package com.digitaldropkick.pocket;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.widget.*;
import java.io.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

public final class OperatorContextActivity extends Activity {
  static final int IMPORT = 68;
  private final ExecutorService io = Executors.newSingleThreadExecutor();
  private static final int PAGE = 10;
  private final ZoneId zone = ZoneId.systemDefault();
  private PocketUi ui;
  private long first, end;
  private String session = "", feedback = "";
  private boolean candidates;
  private int offset, generation;
  private List<JSONObject> preview;
  private Uri previewUri;

  static void open(Activity a) {
    open(a, 0, Long.MAX_VALUE, "");
  }

  static void open(Activity a, long first, long end, String sid) {
    a.startActivity(
        new Intent(a, OperatorContextActivity.class)
            .putExtra("from", first)
            .putExtra("end", end)
            .putExtra("session", sid));
  }

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    ui = new PocketUi(this, "Operator context", this::finish);
    first = getIntent().getLongExtra("from", 0);
    end = getIntent().getLongExtra("end", Long.MAX_VALUE);
    String s = getIntent().getStringExtra("session");
    session = s == null ? "" : s;
    if (saved != null) {
      candidates = saved.getBoolean("candidates");
      offset = saved.getInt("page");
      String uri = saved.getString("preview");
      if (uri != null) {
        previewUri = Uri.parse(uri);
        importFile(previewUri);
        return;
      }
    }
    refresh();
  }

  @Override
  protected void onSaveInstanceState(Bundle b) {
    super.onSaveInstanceState(b);
    b.putBoolean("candidates", candidates);
    b.putInt("page", offset);
    if (previewUri != null) b.putString("preview", previewUri.toString());
  }

  @Override
  protected void onDestroy() {
    io.shutdown();
    super.onDestroy();
  }

  private boolean alive() {
    return !isFinishing() && !isDestroyed();
  }

  private void clear() {
    ui.body.removeAllViews();
    ui.body.addView(ui.title);
    ui.gap(ui.body, 8);
  }

  private void failure(Exception error) {
    runOnUiThread(
        () -> {
          if (alive()) {
            feedback = "Could not complete this action. " + error.getMessage();
            refresh();
          }
        });
  }

  private void refresh() {
    preview = null;
    previewUri = null;
    int version = ++generation;
    clear();
    ui.info(ui.body, "Reading local context…");
    io.execute(
        () -> {
          try {
            List<JSONObject> rows = OperatorContext.list(this, first, end, session);
            runOnUiThread(
                () -> {
                  if (alive() && version == generation) display(rows);
                });
          } catch (Exception e) {
            runOnUiThread(
                () -> {
                  if (alive() && version == generation) {
                    clear();
                    ui.info(ui.body, "Context unavailable. " + e.getMessage());
                  }
                });
          }
        });
  }

  private void display(List<JSONObject> rows) {
    clear();
    ui.info(
        ui.body,
        first == 0
            ? "All collection intervals"
            : "Context overlapping this collection interval · "
                + stamp(first, zone)
                + " – "
                + stamp(end - 1, zone));
    if (!feedback.isEmpty()) ui.info(ui.body, feedback);
    ui.button(ui.body, "Add annotation", true, this::edit);
    Button cycle =
        ui.button(ui.body, "Start collection cycle", false, () -> RoundControls.openFrom(this, ui));
    RoundControls.labelShortcut(this, cycle);
    ui.pair(
        ui.body,
        "Import context",
        () ->
            startActivityForResult(
                new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*")
                    .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                    .putExtra(
                        DocumentsContract.EXTRA_INITIAL_URI,
                        DocumentsContract.buildDocumentUri(
                            "com.android.externalstorage.documents",
                            "primary:Download/DD-Pocket-Context")),
                IMPORT),
        candidates ? "Show all entries" : "Show candidate associations",
        () -> {
          candidates = !candidates;
          offset = 0;
          refresh();
        });
    List<JSONObject> chosen = new ArrayList<>();
    for (JSONObject n : rows)
      if (!candidates || n.optString("kind").equals("candidate")) chosen.add(n);
    if (chosen.isEmpty()) {
      ui.info(
          ui.body,
          candidates
              ? "No candidate associations in this view."
              : "No operator annotations in this view.");
      return;
    }
    offset = Math.min(offset, (chosen.size() - 1) / PAGE);
    ui.info(
        ui.body,
        chosen.size()
            + " entries · page "
            + (offset + 1)
            + " of "
            + ((chosen.size() + PAGE - 1) / PAGE));
    for (int i = offset * PAGE; i < Math.min(chosen.size(), (offset + 1) * PAGE); i++) {
      JSONObject n = chosen.get(i);
      ui.button(ui.body, summary(n), false, () -> detail(n));
    }
    if (chosen.size() > PAGE) {
      ui.button(
              ui.body,
              "Previous page",
              false,
              () -> {
                offset--;
                refresh();
              })
          .setEnabled(offset > 0);
      ui.button(
              ui.body,
              "Next page",
              false,
              () -> {
                offset++;
                refresh();
              })
          .setEnabled((offset + 1) * PAGE < chosen.size());
    }
  }

  private static String stamp(long t, ZoneId z) {
    return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z", Locale.ROOT)
        .format(Instant.ofEpochMilli(t).atZone(z));
  }

  private static String when(JSONObject n) {
    ZoneId z = ZoneId.of(n.optString("zone"));
    long t = n.optLong("from_ms");
    if ("date".equals(n.optString("precision")))
      return Instant.ofEpochMilli(t).atZone(z).toLocalDate() + " · exact times unknown";
    if ("event".equals(n.optString("precision"))) return stamp(t, z);
    return stamp(t, z) + " – " + stamp(n.optLong("to_ms"), z) + " (end exclusive)";
  }

  private static String summary(JSONObject n) {
    boolean candidate = "candidate".equals(n.optString("kind"));
    String label =
        candidate
            ? n.optString("confidence")
                + " candidate · "
                + n.optString("role").replace('_', ' ')
                + " · "
                + n.optString("address")
            : OperatorContext.label(n.optString("state"));
    return n.optString("subject") + " · " + label + "\n" + when(n);
  }

  private static String evidence(JSONObject n) {
    boolean isCandidate = n.optString("kind").equals("candidate");
    return summary(n)
        + "\n"
        + (isCandidate
            ? "Owner-nominated hypothesis · verification pending"
            : "Owner-reported circumstance")
        + "\nLocation · "
        + (n.optString("site").isEmpty() ? "Unspecified" : n.optString("site"))
        + (n.optString("session").isEmpty() ? "" : "\nRecorded session · " + n.optString("session"))
        + "\nEntered "
        + stamp(n.optLong("recorded_ms"), ZoneId.of(n.optString("zone")))
        + (n.optString("note").isEmpty() ? "" : "\n" + n.optString("note"));
  }

  private void detail(JSONObject n) {
    AlertDialog dialog =
        new AlertDialog.Builder(this)
            .setTitle("Context evidence")
            .setMessage(evidence(n))
            .setNegativeButton("Close", null)
            .setNeutralButton(
                "Remove entry",
                (dlg, w) ->
                    new AlertDialog.Builder(this)
                        .setTitle("Remove this context entry?")
                        .setMessage("This removes only the selected annotation or hypothesis.")
                        .setNegativeButton("Keep", null)
                        .setPositiveButton(
                            "Remove",
                            (d, i) ->
                                io.execute(
                                    () -> {
                                      try {
                                        OperatorContext.remove(this, n.getString("id"));
                                        done("Context entry removed.");
                                      } catch (Exception e) {
                                        failure(e);
                                      }
                                    }))
                        .show())
            .show();
    String asset = n.optString("asset_id");
    if (!asset.isEmpty())
      io.execute(
          () -> {
            String association = "Referenced equipment is unavailable in this registry.";
            try (RfLedger db = new RfLedger(this, false);
                android.database.Cursor row =
                    db.getReadableDatabase()
                        .rawQuery("SELECT name FROM asset WHERE id=?", new String[] {asset})) {
              if (row.moveToFirst())
                association = "Referenced registry equipment · " + row.getString(0);
            } catch (RuntimeException e) {
              association = "Could not read the referenced registry equipment.";
            }
            String message = evidence(n) + "\n" + association;
            runOnUiThread(
                () -> {
                  if (alive() && dialog.isShowing()) dialog.setMessage(message);
                });
          });
  }

  private void done(String message) {
    runOnUiThread(
        () -> {
          if (alive()) {
            offset = 0;
            feedback = message;
            refresh();
          }
        });
  }

  private String suggestedSite() {
    if (first != 0) return "";
    String site = getSharedPreferences(SurveyLocation.PREF, 0).getString("selected", "");
    return site.equals(SurveyLocation.GPS) || site.equals("Suggest automatically") ? "" : site;
  }

  private void edit() {
    LinearLayout f = RegistryForms.form(this);
    Spinner state = RegistryForms.options(f, "Owner-reported state", OperatorContext.LABELS);
    EditText subject = RegistryForms.input(f, "Equipment or experiment name", "");
    String[] ref = {"", ""};
    ui.button(
        f,
        "Choose registered equipment",
        false,
        () -> {
          io.execute(
              () -> {
                try (RfLedger db = new RfLedger(this, false)) {
                  List<JSONObject> assets = AssetRegistry.assets(db.getReadableDatabase());
                  if (assets.isEmpty()) {
                    RegistryForms.error(
                        this, "No saved equipment. You can enter the equipment name here.");
                    return;
                  }
                  String[] names = new String[assets.size()];
                  for (int i = 0; i < names.length; i++) names[i] = assets.get(i).getString("name");
                  runOnUiThread(
                      () -> {
                        if (alive())
                          new AlertDialog.Builder(this)
                              .setTitle("Select existing device")
                              .setItems(
                                  names,
                                  (d, i) -> {
                                    ref[0] = assets.get(i).optString("id");
                                    ref[1] = names[i];
                                    subject.setText(names[i]);
                                  })
                              .setNegativeButton("Cancel", null)
                              .show();
                      });
                } catch (Exception e) {
                  failure(e);
                }
              });
        });
    EditText site = RegistryForms.input(f, "Location (optional)", suggestedSite());
    EditText note = RegistryForms.input(f, "Supporting detail (optional)", "");
    note.setSingleLine(false);
    long now = System.currentTimeMillis();
    long[] times = {first == 0 ? now : first, first == 0 ? now + 60000 : end};
    String[] scopes = {"Event", "Time interval", "Date only · exact times unknown"};
    Spinner precision = RegistryForms.options(f, "Time precision", scopes);
    precision.setSelection(first == 0 ? 0 : 1);
    Button start = ui.button(f, "", false, () -> {}), stop = ui.button(f, "", false, () -> {});
    Runnable labels =
        () -> {
          int mode = precision.getSelectedItemPosition();
          start.setText(
              (mode == 2 ? "Date · " : "Start · ")
                  + (mode == 2
                      ? Instant.ofEpochMilli(times[0]).atZone(zone).toLocalDate()
                      : stamp(times[0], zone)));
          stop.setText("End · " + stamp(times[1], zone));
          stop.setVisibility(mode == 1 ? android.view.View.VISIBLE : android.view.View.GONE);
        };
    precision.setOnItemSelectedListener(
        new android.widget.AdapterView.OnItemSelectedListener() {
          public void onNothingSelected(android.widget.AdapterView<?> v) {}

          public void onItemSelected(
              android.widget.AdapterView<?> v, android.view.View w, int pos, long id) {
            labels.run();
          }
        });
    start.setOnClickListener(v -> pick(times, 0, precision.getSelectedItemPosition() != 2, labels));
    stop.setOnClickListener(v -> pick(times, 1, true, labels));
    labels.run();
    TextView error = RegistryForms.text(f, "");
    AlertDialog dialog =
        new AlertDialog.Builder(this)
            .setTitle("Add operator annotation")
            .setView(RegistryForms.scroll(this, f))
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save annotation", null)
            .create();
    dialog.show();
    dialog
        .getButton(-1)
        .setOnClickListener(
            v -> {
              try {
                String name = subject.getText().toString().trim();
                int m = precision.getSelectedItemPosition();
                long a = times[0], b = m == 0 ? a + 1 : times[1];
                if (m == 2) {
                  LocalDate day = Instant.ofEpochMilli(a).atZone(zone).toLocalDate();
                  a = day.atStartOfDay(zone).toInstant().toEpochMilli();
                  b = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
                }
                JSONObject n =
                    OperatorContext.checked(
                        OperatorContext.entry(
                            OperatorContext.STATES[state.getSelectedItemPosition()],
                            name,
                            name.equals(ref[1]) ? ref[0] : "",
                            site.getText().toString(),
                            session,
                            new String[] {"event", "interval", "date"}[m],
                            zone,
                            a,
                            b,
                            note.getText().toString()));
                if (first != 0 && !OperatorContext.overlaps(n, first, end, session))
                  throw new JSONException("Choose a time overlapping this recording.");
                dialog.getButton(-1).setEnabled(false);
                io.execute(
                    () -> {
                      try {
                        OperatorContext.merge(this, Collections.singletonList(n), true);
                        runOnUiThread(
                            () -> {
                              if (alive()) {
                                dialog.dismiss();
                                done("Annotation saved.");
                              }
                            });
                      } catch (Exception e) {
                        runOnUiThread(
                            () -> {
                              if (alive()) {
                                dialog.getButton(-1).setEnabled(true);
                                error.setText(e.getMessage());
                              }
                            });
                      }
                    });
              } catch (Exception e) {
                error.setText(e.getMessage());
              }
            });
  }

  private void pick(long[] times, int i, boolean clock, Runnable changed) {
    ZonedDateTime origin = Instant.ofEpochMilli(times[i]).atZone(zone);
    new DatePickerDialog(
            this,
            (dp, y, m, d) -> {
              LocalDate date = LocalDate.of(y, m + 1, d);
              if (!clock) {
                times[i] = date.atStartOfDay(zone).toInstant().toEpochMilli();
                changed.run();
                return;
              }
              new TimePickerDialog(
                      this,
                      (v, h, min) -> {
                        LocalDateTime t = date.atTime(h, min);
                        List<ZoneOffset> offsets = zone.getRules().getValidOffsets(t);
                        if (offsets.size() != 1) {
                          RegistryForms.error(
                              this,
                              "Choose an unambiguous local time across the daylight-saving"
                                  + " change.");
                          return;
                        }
                        times[i] = t.toInstant(offsets.get(0)).toEpochMilli();
                        changed.run();
                      },
                      origin.getHour(),
                      origin.getMinute(),
                      true)
                  .show();
            },
            origin.getYear(),
            origin.getMonthValue() - 1,
            origin.getDayOfMonth())
        .show();
  }

  @Override
  protected void onActivityResult(int req, int result, Intent data) {
    super.onActivityResult(req, result, data);
    if (req == IMPORT && result == RESULT_OK && data != null && data.getData() != null)
      importFile(data.getData());
  }

  private void importFile(Uri uri) {
    previewUri = uri;
    int version = ++generation;
    clear();
    ui.info(ui.body, "Checking context document…");
    io.execute(
        () -> {
          try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("Selected document is unavailable.");
            List<JSONObject> rows =
                new ArrayList<>(OperatorContext.decode(OperatorContext.readText(in)).values());
            int added = OperatorContext.merge(this, rows, false);
            runOnUiThread(
                () -> {
                  if (alive() && version == generation) {
                    preview = rows;
                    showPreview(added, 0);
                  }
                });
          } catch (Exception e) {
            failure(e);
          }
        });
  }

  private void showPreview(int added, int page) {
    clear();
    ui.info(
        ui.body,
        "Import preview · " + added + " new · " + (preview.size() - added) + " already saved");
    ui.info(
        ui.body,
        "Candidate entries stay in review. Importing this document grants no equipment verification"
            + " or site membership.");
    ui.pair(
        ui.body,
        "Import reviewed entries",
        () -> {
          final List<JSONObject> rows = preview;
          preview = null;
          ++generation;
          clear();
          ui.info(ui.body, "Saving context…");
          io.execute(
              () -> {
                try {
                  int n = OperatorContext.merge(this, rows, true);
                  done(n + " new context entries saved.");
                } catch (Exception e) {
                  failure(e);
                }
              });
        },
        "Cancel import",
        this::refresh);
    for (int i = page * PAGE; i < Math.min(preview.size(), (page + 1) * PAGE); i++)
      ui.info(ui.body, evidence(preview.get(i)));
    if (page > 0)
      ui.button(ui.body, "Previous preview page", false, () -> showPreview(added, page - 1));
    if ((page + 1) * PAGE < preview.size())
      ui.button(ui.body, "Next preview page", false, () -> showPreview(added, page + 1));
  }
}
