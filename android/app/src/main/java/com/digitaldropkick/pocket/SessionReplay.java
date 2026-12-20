package com.digitaldropkick.pocket;

import android.app.*;
import android.database.Cursor;
import android.os.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.Executor;
import org.json.*;

/**
 * Historical playhead. All database handles are read-only queries and the renderer is shared with
 * Live.
 */
final class SessionReplay {
  private final Activity owner;
  private final RfLedger db;
  private final Executor worker;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final String sid;
  private FinderWorkspace finder;
  private final long first, last;
  private long position, tickAt;
  private int speed = 1, request, seekGeneration;
  private boolean playing, closed, reading, again;
  private RfPlot plot;
  private TextView label;
  private SeekBar time;
  private Button play;
  private SurveyTimeline strip;

  private void seek(long at) {
    seekGeneration++;
    position = Math.max(first, Math.min(last, at));
    tickAt = SystemClock.elapsedRealtime();
    time.setProgress((int) ((position - first) * 1000 / Math.max(1, last - first)));
    refresh();
  }

  private SignalPanel lanes;
  private SignalHistory.Frame shown;
  private final SignalHistory playback = new SignalHistory();
  private long loadedThrough = Long.MIN_VALUE;
  private final Map<String, JSONObject> labels = new HashMap<>();
  private final Map<String, JSONObject> profiles = new HashMap<>();
  private boolean labelsLoaded;

  private void loadLabels() throws JSONException {
    if (labelsLoaded) return;
    labels.clear();
    profiles.clear();
    try (Cursor c =
        db.getReadableDatabase()
            .rawQuery(
                "SELECT i.protocol,i.addr,a.name,CASE WHEN d.name IS NULL THEN i.confidence"
                    + " ELSE 'disputed' END,a.id,i.evidence FROM asset_identity i JOIN asset"
                    + " a ON a.id=i.asset_id LEFT JOIN receipt d ON"
                    + " d.name=?||i.protocol||'/'||i.addr||'/'||i.asset_id",
                new String[] {InventoryBatch.DISPUTE})) {
      while (c.moveToNext()) {
        String id = c.getString(0) + "|" + c.getString(1);
        if ("verified".equals(c.getString(3))) {
          JSONObject profile = SignalReading.remembered(c.getString(5));
          if (profile != null) profiles.put(id, profile);
        }
        labels.put(
            id,
            new JSONObject()
                .put("asset_name", c.getString(2))
                .put("registry_confidence", c.getString(3))
                .put("asset_id", c.getString(4)));
      }
    }
    try (Cursor c =
        db.getReadableDatabase()
            .rawQuery("SELECT protocol,addr,relationship,label FROM familiar_identity", null)) {
      while (c.moveToNext())
        labels
            .computeIfAbsent(c.getString(0) + "|" + c.getString(1), k -> new JSONObject())
            .put("relationship", c.getString(2))
            .put("label", c.getString(3));
    }
    labelsLoaded = true;
  }

  // Apply today's registry to a fresh display copy. This never changes the journal or the track.
  static void annotate(JSONObject row, JSONObject metadata, JSONObject profile) throws JSONException {
    if (metadata == null) return;
    SignalHistory.clearClaim(row);
    row.remove("enrollment_change");
    if (WifiRoles.wifi(row) && !WifiRoles.accessPoint(row)) {
      row.remove("registry_confidence");
      return;
    }
    String rank = metadata.optString("registry_confidence", "familiar");
    if ("disputed".equals(rank)) {
      row.put("registry_confidence", rank);
      return;
    }
    List<String> changes = IdentityReconciliation.differences(profile, row);
    if (!changes.isEmpty()) {
      row.put("enrollment_change", new JSONArray(changes)).put("registry_confidence", "review");
      return;
    }
    row.put("registry_confidence", rank);
    for (String field : new String[] {"asset_id", "asset_name", "relationship", "label"})
      if (metadata.has(field)) row.put(field, metadata.get(field));
  }

  static String registryContext(JSONObject lane) {
    if (!lane.has("registry_confidence")) return "";
    String label = DeviceRecognition.assetLabel(lane);
    if ("familiar".equals(lane.optString("registry_confidence"))) label = lane.optString("label");
    StringBuilder context = new StringBuilder("Registry at replay open · ")
        .append(SignalReading.evidence(lane));
    if (!label.isEmpty()) context.append(" · ").append(label);
    JSONArray changes = lane.optJSONArray("enrollment_change");
    for (int i = 0; changes != null && i < changes.length(); i++)
      context.append("\n").append(changes.optString(i));
    return context.append("\n").toString();
  }

  private long shownAt;
  private boolean failed;

  private void render() {
    if (shown == null || closed) return;
    lanes.show(shown, null, "All", -200, SignalHistory.KEEP, "All", "");
    try {
      List<JSONObject> rows = lanes.radarRows(1024);
      plot.set(rows, shownAt, false, true, 1024);
      label.setText(
          failed
              ? "Stored measurements unavailable."
              : "REPLAY · "
                  + java.text.DateFormat.getDateTimeInstance().format(new Date(shownAt))
                  + "\n"
                  + shown.lanes.size()
                  + " receiver/source lanes in retained window · "
                  + rows.size()
                  + " RSSI symbols"
                  + (rows.size() == 1024 ? " · display limit" : "")
                  + "\nDevice labels from registry at replay open");
    } catch (JSONException invalid) {
      label.setText("Stored signal history unavailable.");
    }
  }

  private void inspect(JSONObject lane) {
    final String source = lane.optString("src"), key = lane.optString("key");
    worker.execute(
        () -> {
          try (Cursor c =
              db.getReadableDatabase()
                  .rawQuery(
                      "SELECT t,row FROM observation WHERE sid=? AND src=? AND k=?",
                      new String[] {sid, source, key})) {
            if (!c.moveToFirst()) throw new IllegalStateException("Missing observation");
            long at = c.getLong(0);
            JSONObject original = new JSONObject(c.getString(1));
            String label = RadioLabel.title(original);
            String summary =
                registryContext(lane)
                    + (label.isEmpty() ? "" : label + "\n")
                    + source
                    + " · "
                    + original.optString("addr")
                    + "\n"
                    + java.text.DateFormat.getDateTimeInstance().format(new Date(at))
                    + "\n"
                    + original.optDouble("rssi")
                    + " dBm · "
                    + original.optString("class") + RadioLabel.details(original)
                    + (RfEvidence.LORA.equals(source)
                        ? "\nRSSI measured at the receiving radio."
                        : "");
            main.post(
                () -> {
                  if (closed || owner.isDestroyed()) return;
                  new AlertDialog.Builder(owner)
                      .setTitle("Recorded observation")
                      .setMessage(summary)
                      .setNegativeButton(
                          "Find replay",
                          (v, which) -> {
                            playing = false;
                            play.setText("Play");
                            main.removeCallbacks(step);
                            if (finder != null) finder.dismiss();
                            finder = new FinderWorkspace(owner, db, worker, lane, sid, first, last, at);
                          })
                      .setNeutralButton(
                          "Explain fields", (v, which) -> ObservationGuide.show(owner, original))
                      .setPositiveButton("Done", null)
                      .show();
                });
          } catch (Exception unavailable) {
            main.post(
                () -> {
                  if (!closed && !owner.isDestroyed())
                    RegistryForms.error(owner, "Original recorded measurement unavailable.");
                });
          }
        });
  }

  static void choose(Activity a, RfLedger db, Executor worker) {
    worker.execute(
        () -> {
          List<String> ids = new ArrayList<>(), titles = new ArrayList<>();
          List<long[]> bounds = new ArrayList<>();
          try (Cursor c =
              db.getReadableDatabase()
                  .rawQuery(
                      "SELECT"
                          + " sid,min(t),max(t),count(*),group_concat(DISTINCT"
                          + " src) FROM observation WHERE sid<>'' GROUP BY"
                          + " sid ORDER BY max(t) DESC",
                      null)) {
            while (c.moveToNext()) {
              ids.add(c.getString(0));
              bounds.add(new long[] {c.getLong(1), c.getLong(2)});
              titles.add(
                  c.getString(4)
                      + " · "
                      + java.text.DateFormat.getDateTimeInstance(
                              java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                          .format(new Date(c.getLong(1)))
                      + " · "
                      + c.getLong(3)
                      + " records");
            }
            a.runOnUiThread(
                () -> {
                  if (a.isDestroyed()) return;
                  AlertDialog.Builder d =
                      new AlertDialog.Builder(a).setTitle("Replay a retained session");
                  if (ids.isEmpty()) d.setMessage("No dated sessions in the observation journal.");
                  else
                    d.setItems(
                        titles.toArray(new String[0]),
                        (v, i) -> new SessionReplay(a, db, worker, ids.get(i), bounds.get(i)));
                  d.setNegativeButton("Close", null).show();
                });
          } catch (Exception e) {
            RegistryForms.error(a, "Stored sessions unavailable.");
          }
        });
  }

  private SessionReplay(Activity a, RfLedger db, Executor worker, String sid, long[] b) {
    owner = a;
    this.db = db;
    this.worker = worker;
    this.sid = sid;
    first = b[0];
    last = b[1];
    position = first;
    LinearLayout form = RegistryForms.form(a);
    TextView overview = new TextView(a);
    overview.setTextSize(16);
    overview.setText("Reading whole survey…");
    form.addView(overview);
    Button context = new Button(a);
    context.setText("Operator context for this recording");
    context.setOnClickListener(v -> OperatorContextActivity.open(a, first, last + 1, sid));
    form.addView(context);
    strip = new SurveyTimeline(a, this::seek);
    form.addView(strip);
    Button peak = new Button(a);
    peak.setText("Jump to most active interval");
    peak.setEnabled(false);
    form.addView(peak);
    worker.execute(
        () -> {
          try {
            SurveyTimeline.Summary summary =
                SurveyTimeline.Summary.read(db.getReadableDatabase(), sid, first, last);
            String delivery = CaptureMetrics.sessionDeliveries(db.getReadableDatabase(), sid);
            main.post(
                () -> {
                  if (closed || owner.isDestroyed()) return;
                  strip.set(summary);
                  overview.setText(
                      "Whole survey · "
                          + summary.total
                          + " dated records · "
                          + summary.measured
                          + " measured RF rows\n"
                          + "Color shows received RF. Gray includes other retained records. Each"
                          + " source uses its own scale."
                          + (delivery.isEmpty() ? "" : "\n" + delivery));
                  peak.setEnabled(summary.measured > 0);
                  peak.setOnClickListener(v -> seek(summary.peakTime()));
                });
          } catch (Exception ex) {
            main.post(() -> overview.setText("Whole-survey counts unavailable"));
          }
        });
    label = new TextView(a);
    form.addView(label);
    plot = new RfPlot(a, "scope", this::inspect);
    form.addView(
        plot,
        new LinearLayout.LayoutParams(
            -1, Math.round(285 * a.getResources().getDisplayMetrics().density)));
    lanes = new SignalPanel(a, true, this::render, this::inspect);
    time = new SeekBar(a);
    time.setMax(1000);
    time.setContentDescription("Historical session timeline");
    form.addView(time);
    time.setOnSeekBarChangeListener(
        new SeekBar.OnSeekBarChangeListener() {
          public void onStartTrackingTouch(SeekBar bar) {}

          public void onStopTrackingTouch(SeekBar bar) {}

          public void onProgressChanged(SeekBar bar, int n, boolean user) {
            if (user) {
              seekGeneration++;
              position = first + (last - first) * n / 1000;
              tickAt = SystemClock.elapsedRealtime();
              refresh();
            }
          }
        });
    LinearLayout buttons = new LinearLayout(a);
    form.addView(buttons);
    play = new Button(a);
    buttons.addView(play);
    play.setText("Play");
    Button rate = new Button(a);
    buttons.addView(rate);
    rate.setText("1×");
    rate.setOnClickListener(
        v -> {
          speed = speed == 1 ? 2 : speed == 2 ? 4 : 1;
          rate.setText(speed + "×");
        });
    play.setOnClickListener(
        v -> {
          playing = !playing;
          play.setText(playing ? "Pause" : "Play");
          if (playing && position >= last) {
            position = first;
            seekGeneration++;
          }
          tickAt = SystemClock.elapsedRealtime();
          main.removeCallbacks(step);
          step.run();
        });
    Button rewind = new Button(a);
    rewind.setText("Rewind 15 s");
    buttons.addView(rewind);
    rewind.setOnClickListener(
        v -> {
          seekGeneration++;
          position = Math.max(first, position - 15000);
          tickAt = SystemClock.elapsedRealtime();
          time.setProgress((int) ((position - first) * 1000 / Math.max(1, last - first)));
          refresh();
        });
    form.addView(lanes);
    AlertDialog dialog =
        new AlertDialog.Builder(a)
            .setTitle("Historical replay")
            .setView(RegistryForms.scroll(a, form))
            .setNegativeButton("Done", null)
            .create();
    dialog.setOnDismissListener(
        v -> {
          closed = true;
          if (finder != null) finder.dismiss();
          main.removeCallbacks(step);
        });
    dialog.show();
    refresh();
  }

  private final Runnable step =
      new Runnable() {
        public void run() {
          if (closed || owner.isDestroyed() || !playing) return;
          long now = SystemClock.elapsedRealtime();
          position = Math.min(last, position + Math.max(0, now - tickAt) * speed);
          tickAt = now;
          time.setProgress((int) ((position - first) * 1000 / Math.max(1, last - first)));
          refresh();
          if (position < last) main.postDelayed(this, 350);
          else {
            playing = false;
            play.setText("Play");
          }
        }
      };

  private void refresh() {
    strip.playhead(position);
    request++;
    if (reading) {
      again = true;
      return;
    }
    reading = true;
    int ticket = request;
    long at = position;
    final int generation = seekGeneration;
    worker.execute(
        () -> {
          long low = at - SignalHistory.KEEP;
          if (at < loadedThrough || loadedThrough <= low) playback.clear();
          else low = loadedThrough;
          boolean ok = true;
          try (Cursor c =
              db.getReadableDatabase()
                  .rawQuery(
                      "SELECT row FROM observation WHERE sid=? AND t>? AND t<=? AND signal IS NOT"
                          + " NULL AND category IN"
                          + " ('advertisement','platform_update','beacon','classic_response','fresh','historical_import','dwell_summary','dwell')"
                          + " ORDER BY t,rowid",
                      new String[] {sid, Long.toString(low), Long.toString(at)})) {
            while (c.moveToNext()) {
              JSONObject e = new JSONObject(c.getString(0));
              playback.accept(e, at, true);
            }
            loadedThrough = at;
          } catch (Exception error) {
            ok = false;
            playback.clear();
            loadedThrough = Long.MIN_VALUE;
          }
          SignalHistory.Frame built;
          try {
            built = playback.snapshot(at, null);
            loadLabels();
            for (SignalHistory.Lane lane : built.lanes)
              annotate(lane.row, labels.get(lane.id), profiles.get(lane.id));
          } catch (Exception ex) {
            ok = false;
            built = new SignalHistory.Frame(at, 0, Collections.emptyList());
          }
          SignalHistory.Frame history = built;
          boolean success = ok;
          main.post(
              () -> {
                reading = false;
                if (closed || owner.isDestroyed()) return;
                if (generation == seekGeneration && (ticket == request || playing || !again)) {
                  shown = history;
                  shownAt = at;
                  failed = !success;
                  render();
                }
                if (again) {
                  again = false;
                  refresh();
                }
              });
        });
  }
}
