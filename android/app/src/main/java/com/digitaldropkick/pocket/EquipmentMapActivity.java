package com.digitaldropkick.pocket;

import android.app.*;
import android.content.Intent;
import android.location.Location;
import android.os.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import org.json.*;

/**
 * An operator's station log for equipment they can physically confirm. All coordinates stay local.
 */
public final class EquipmentMapActivity extends Activity {
  static void open(Activity owner, String asset) {
    owner.startActivity(new Intent(owner, EquipmentMapActivity.class).putExtra("asset", asset));
  }

  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private final Handler main = new Handler(Looper.getMainLooper());
  private final Consumer<EnvironmentState> signals = this::signals;
  private final Runnable poll =
      new Runnable() {
        public void run() {
          if (visible) {
            refresh();
            main.postDelayed(this, 5000);
          }
        }
      };
  private EnvironmentEngine engine;
  private PocketUi ui;
  private TextView title, status, heard, latest, difference, chartCaption;
  private LinearLayout history;
  private RfPlot map;
  private SpotHistory trail;
  private String listed = "";
  private Button rest, carry, stop, undo;
  private boolean visible, busy;
  private String asset = "", name = "", ownSession = "";
  private long started;
  private List<JSONObject> entries = Collections.emptyList(), plotted = Collections.emptyList();

  @Override
  public void onCreate(Bundle saved) {
    super.onCreate(saved);
    engine = EnvironmentEngine.get(this);
    asset = saved == null ? getIntent().getStringExtra("asset") : saved.getString("asset", "");
    if (asset == null) asset = "";
    ui = new PocketUi(this, "Equipment map", this::finish);
    LinearLayout panel = ui.panel(ui.body);
    title = ui.text("Choose equipment", 21, PocketUi.INK, true);
    panel.addView(title);
    ui.button(
        panel,
        "Choose registered equipment",
        true,
        () ->
            RegistryForms.chooseExisting(
                this,
                engine.disk,
                worker,
                row -> {
                  asset = row.optString("id");
                  name = row.optString("name");
                  entries = Collections.emptyList();
                  clear();
                  refresh();
                }));
    heard = ui.info(panel, "");
    chartCaption = ui.info(panel, "");
    map = new RfPlot(this, "map", this::mapDetail);
    panel.addView(map, new LinearLayout.LayoutParams(-1, ui.dp(260)));
    trail = new SpotHistory(this);
    panel.addView(trail);
    latest = ui.info(panel, "");
    difference = ui.info(panel, "");
    rest = ui.button(panel, "Confirm resting spot", true, () -> confirmRest());
    carry = ui.button(panel, "Start carrying this equipment", false, () -> startCarry());
    stop = ui.button(panel, "End carried route", false, () -> finishCarry());
    status = ui.info(panel, "");
    ui.button(
        panel,
        "GPS recording controls",
        false,
        () ->
            startActivity(new Intent(this, CommandActivity.class).putExtra("gps_controls", true)));
    ui.section(ui.body, "Position history");
    history = ui.column();
    ui.body.addView(history);
    undo = ui.button(ui.body, "Withdraw latest position", false, () -> withdraw());
    clear();
  }

  @Override
  public void onSaveInstanceState(Bundle b) {
    super.onSaveInstanceState(b);
    b.putString("asset", asset);
  }

  @Override
  public void onStart() {
    super.onStart();
    visible = true;
    engine.attach(this, signals);
    main.post(poll);
  }

  @Override
  public void onStop() {
    visible = false;
    main.removeCallbacks(poll);
    engine.detach(this, signals);
    super.onStop();
  }

  @Override
  public void onDestroy() {
    worker.shutdown();
    super.onDestroy();
  }

  private void clear() {
    ownSession = "";
    started = 0;
    plotted = Collections.emptyList();
    if (map == null) return;
    map.set(plotted, System.currentTimeMillis(), false, true, 0);
    chartCaption.setText(
        "Select a confirmed spot for an indoor room label or a point with receiver GPS.");
    latest.setText("");
    difference.setText("");
    history.removeAllViews();
    listed = "";
    trail.show(Collections.emptyList());
    heard.setText("");
    rest.setEnabled(false);
    carry.setEnabled(false);
    stop.setEnabled(false);
    undo.setEnabled(false);
    status.setText("Choose an asset you own or manage.");
  }

  private static String clock(long t) {
    return java.text.DateFormat.getDateTimeInstance().format(new Date(t));
  }

  private void signals(EnvironmentState state) {
    if (heard == null || asset.isEmpty()) return;
    List<String> lines = EquipmentPositions.signals(state, asset, System.currentTimeMillis());
    heard.setText(
        lines.isEmpty()
            ? "No fresh exact verified radio measurement"
            : "Currently heard\n" + String.join("\n", lines));
  }

  private void refresh() {
    if (asset.isEmpty() || busy || !visible) return;
    busy = true;
    String target = asset;
    worker.execute(
        () -> {
          try {
            List<JSONObject> rows =
                EquipmentPositions.activeEntries(
                    EquipmentPositions.history(engine.disk.getReadableDatabase(), target));
            String titleName;
            try (android.database.Cursor c =
                engine
                    .disk
                    .getReadableDatabase()
                    .rawQuery("SELECT name FROM asset WHERE id=?", new String[] {target})) {
              titleName = c.moveToFirst() ? c.getString(0) : "";
            }
            String gps = EquipmentPositions.currentGps(engine.disk.getReadableDatabase());
            List<JSONObject> points = new ArrayList<>(), rests = new ArrayList<>();
            JSONObject interval = null;
            for (JSONObject row : rows) {
              if ("rest".equals(row.optString("kind"))) {
                rests.add(row);
                JSONObject fix = row.optJSONObject("fix");
                if (fix != null)
                  points.add(
                      new JSONObject(fix.toString())
                          .put("operator_spot", true)
                          .put("spot_label", row.optString("label"))
                          .put("spot_at", row.optLong("at")));
              } else if ("carry".equals(row.optString("kind"))) interval = row;
            }
            long now = System.currentTimeMillis(), begin = 0;
            String active = "";
            int fixes = 0;
            if (interval != null) {
              begin = interval.getLong("at");
              String session = interval.getString("session"), id = interval.getString("id");
              long end = begin + EquipmentPositions.MAX_CARRY;
              for (JSONObject row : rows)
                if ("end".equals(row.optString("kind")) && id.equals(row.optString("target")))
                  end = Math.min(end, row.optLong("at"));
              List<JSONObject> route =
                  EquipmentPositions.route(
                      engine.disk.getReadableDatabase(), begin, Math.min(end, now), session);
              fixes = route.size();
              points.addAll(route);
              if (now >= begin && now < end && session.equals(gps)) active = session;
            }
            points.sort((a, b) -> Long.compare(RfEvidence.ms(b, "time"), RfEvidence.ms(a, "time")));
            final String activeSession = active;
            final long since = begin;
            final int count = fixes;
            runOnUiThread(
                () -> {
                  busy = false;
                  if (!visible || isDestroyed()) return;
                  if (!asset.equals(target)) {
                    refresh();
                    return;
                  }
                  name = titleName;
                  ownSession = activeSession;
                  started = since;
                  entries = rows;
                  plotted = points;
                  render(rests, count, intervalExists(rows), gps);
                });
          } catch (Exception e) {
            runOnUiThread(
                () -> {
                  busy = false;
                  if (visible && !isDestroyed())
                    status.setText(
                        "Could not read local equipment evidence · "
                            + e.getClass().getSimpleName());
                });
          }
        });
  }

  private static boolean intervalExists(List<JSONObject> rows) {
    for (JSONObject e : rows) if (e.optString("kind").equals("carry")) return true;
    return false;
  }

  private void render(List<JSONObject> rests, int fixes, boolean hasRoute, String gps) {
    title.setText(name.isEmpty() ? "Equipment unavailable" : name);
    rest.setEnabled(!name.isEmpty());
    carry.setEnabled(!name.isEmpty() && ownSession.isEmpty());
    stop.setEnabled(!ownSession.isEmpty());
    undo.setEnabled(!rests.isEmpty());
    signals(engine.latest);
    map.set(plotted, System.currentTimeMillis(), false, true, 0);
    map.setContentDescription(
        rests.size()
            + " confirmed resting spots; "
            + fixes
            + " GPS fixes in the latest declared carried route");
    chartCaption.setText(
        "◇ Confirmed spot     ● Phone GPS     ○ Accuracy\n"
            + (plotted.isEmpty()
                ? "No verified coordinates yet. Room labels appear below."
                : "Tap a marker for its evidence."));
    latest.setText(
        rests.isEmpty()
            ? "No confirmed resting spot"
            : "Last confirmed · "
                + rests.get(rests.size() - 1).optString("label")
                + " · "
                + clock(rests.get(rests.size() - 1).optLong("at")));
    difference.setText("");
    if (rests.size() >= 2) {
      JSONObject a = rests.get(rests.size() - 2), b = rests.get(rests.size() - 1);
      String labels = a.optString("label") + " → " + b.optString("label");
      String evidence =
          a.has("fix") && b.has("fix")
              ? EquipmentPositions.shift(a.optJSONObject("fix"), b.optJSONObject("fix"))
              : "Room labels confirmed by the operator";
      difference.setText(labels + "\n" + evidence + " · route between spots unobserved");
    }
    status.setText(
        !ownSession.isEmpty()
            ? "Carried route active since " + clock(started) + " · " + fixes + " displayed fixes"
            : hasRoute
                ? "Latest carried route · " + fixes + " displayed fixes"
                : gps.isEmpty()
                    ? "Continuous route requires a running receiver GPS recording."
                    : "Receiver GPS recording available for a carried route.");
    if (hasRoute)
      status.append(" · up to " + EquipmentPositions.FIX_LIMIT + " recent GPS records inspected");
    String last =
        rests.size() + "/" + (rests.isEmpty() ? "" : rests.get(rests.size() - 1).optString("id"));
    if (last.equals(listed)) return;
    listed = last;
    trail.show(rests);
    history.removeAllViews();
    if (rests.size() > 30) ui.info(history, "Showing the latest 30 confirmed spots");
    for (int i = rests.size() - 1; i >= Math.max(0, rests.size() - 30); i--) {
      JSONObject spot = rests.get(i);
      ui.button(
          history,
          spot.optString("label") + " · " + clock(spot.optLong("at")),
          false,
          () -> {
            JSONObject f = spot.optJSONObject("fix");
            String detail =
                "Operator confirmed the equipment at this spot on "
                    + clock(spot.optLong("at"))
                    + ".";
            if (f != null) detail += "\nPhone GPS ±" + Math.round(f.optDouble("accuracy_m")) + " m";
            else detail += "\nRoom label only";
            RegistryForms.error(this, detail);
          });
    }
  }

  private void mapDetail(JSONObject point) {
    String s =
        point.has("spot_label")
            ? "Operator-confirmed · " + point.optString("spot_label")
            : "Receiver GPS during the owner-declared carried interval";
    new AlertDialog.Builder(this)
        .setTitle("Position evidence")
        .setMessage(
            s
                + "\n"
                + clock(RfEvidence.ms(point, "time"))
                + " · ±"
                + Math.round(point.optDouble("accuracy_m"))
                + " m")
        .setPositiveButton("Close", null)
        .show();
  }

  private void confirmRest() {
    EditText label = new EditText(this);
    label.setSingleLine(true);
    label.setHint("Room or spot name");
    label.setContentDescription("Resting spot name");
    AlertDialog d =
        new AlertDialog.Builder(this)
            .setTitle("Confirm " + name + " here")
            .setMessage(
                "Stand beside the equipment. A recent receiver GPS fix, when available, records"
                    + " where the phone was. Indoors a named room is sufficient.")
            .setView(label)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save confirmed spot", null)
            .create();
    d.show();
    d.getButton(-1)
        .setOnClickListener(
            v -> {
              String s = label.getText().toString().trim();
              if (s.isEmpty() || s.length() > 80) {
                label.setError("Enter 1–80 characters");
                return;
              }
              try {
                JSONObject row = new JSONObject().put("kind", "rest").put("label", s);
                Location l = ReceiverPlace.lastGPS(this);
                if (l != null)
                  row.put(
                      "fix",
                      new JSONObject()
                          .put("lat", l.getLatitude())
                          .put("lon", l.getLongitude())
                          .put("time", l.getTime() / 1000d)
                          .put("accuracy_m", l.getAccuracy())
                          .put("provider", "gps")
                          .put("mock", false));
                d.dismiss();
                write(row);
              } catch (JSONException e) {
                RegistryForms.error(this, "Could not prepare this position.");
              }
            });
  }

  private void startCarry() {
    new AlertDialog.Builder(this)
        .setTitle("Carry " + name + " with the phone?")
        .setMessage(
            "Confirm you are taking this equipment with the recording handset. The map uses the current"
                + " Pocket GPS recording for up to one hour. End the carried route when you put the"
                + " equipment down.")
        .setNegativeButton("Cancel", null)
        .setPositiveButton(
            "I am carrying it",
            (d, w) -> {
              String target = asset;
              worker.execute(
                  () -> {
                    try {
                      String session =
                          EquipmentPositions.currentGps(engine.disk.getReadableDatabase());
                      if (session.isEmpty())
                        throw new JSONException(
                            "Start a receiver GPS recording from Home, then return here.");
                      EquipmentPositions.save(
                          engine.disk.getWritableDatabase(),
                          target,
                          new JSONObject().put("kind", "carry").put("session", session));
                      runOnUiThread(this::refresh);
                    } catch (Exception e) {
                      notifyError(e);
                    }
                  });
            })
        .show();
  }

  private void finishCarry() {
    for (int i = entries.size() - 1; i >= 0; i--) {
      JSONObject r = entries.get(i);
      if ("carry".equals(r.optString("kind")) && ownSession.equals(r.optString("session"))) {
        try {
          write(new JSONObject().put("kind", "end").put("target", r.getString("id")));
        } catch (JSONException e) {
          notifyError(e);
        }
        return;
      }
    }
  }

  private void withdraw() {
    for (int i = entries.size() - 1; i >= 0; i--) {
      JSONObject r = entries.get(i);
      if (!"rest".equals(r.optString("kind"))) continue;
      new AlertDialog.Builder(this)
          .setTitle("Withdraw " + r.optString("label") + "?")
          .setMessage("Keep an audit entry for this correction. The GPS journal remains available.")
          .setNegativeButton("Cancel", null)
          .setPositiveButton(
              "Withdraw spot",
              (d, w) -> {
                try {
                  write(new JSONObject().put("kind", "withdraw").put("target", r.getString("id")));
                } catch (JSONException e) {
                  notifyError(e);
                }
              })
          .show();
      return;
    }
  }

  private void write(JSONObject row) {
    String target = asset;
    worker.execute(
        () -> {
          try {
            EquipmentPositions.save(engine.disk.getWritableDatabase(), target, row);
            runOnUiThread(this::refresh);
          } catch (Exception e) {
            notifyError(e);
          }
        });
  }

  private void notifyError(Exception e) {
    runOnUiThread(
        () -> {
          if (!isFinishing() && !isDestroyed()) RegistryForms.error(this, e.getMessage());
        });
  }
}
