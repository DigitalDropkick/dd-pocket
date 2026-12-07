package com.digitaldropkick.pocket;

import android.app.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.Executor;
import org.json.JSONObject;

/**
 * The selected-identity locator in Find mode. Replay supplies a session clock to the same engine.
 */
final class FinderWorkspace {
  private final Activity owner;
  private final RfLedger ledger;
  private final Executor worker;
  private final JSONObject target;
  private final String src, session;
  private String station;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final long first, last;
  private long position, lastTick, feedbackAt, lastCue;
  private int speed = 1, epoch;
  private boolean pending, paused, closed;
  private FinderSignal.Result result;
  private boolean wasLimited;
  private double baseline = Double.NaN, best = Double.NaN;
  private final AlertDialog dialog;
  Runnable onClosed;
  private final FinderGauge gauge;
  private final TextView state, counts, markers, guide, where;
  private final Button pause, mark;
  private SeekBar timeline;
  private final FinderRooms rooms;
  private CheckBox buzz, audible;
  private android.media.ToneGenerator speaker;
  private final Runnable refresh = this::poll;

  FinderWorkspace(
      Activity owner,
      RfLedger ledger,
      Executor worker,
      JSONObject target,
      String session,
      long first,
      long last,
      long start) {
    this.owner = owner;
    this.ledger = ledger;
    this.worker = worker;
    this.target = target;
    this.session = session;
    this.first = first;
    this.last = last;
    src = target.optString("src");
    position = start;
    station =
        (RfEvidence.LORA.equals(src) && !target.has("receiver_node") && !target.has("receiver_id"))
            ? ""
            : SignalHistory.receiver(target);
    rooms = new FinderRooms(owner, target);
    rooms.station = station;
    paused = session != null;
    LinearLayout body = RegistryForms.form(owner);
    body.setBackgroundColor(PocketUi.BG);
    String name = DeviceRecognition.assetLabel(target);
    if (name.isEmpty()) name = DeviceRecognition.title(target, DeviceRecognition.Group.REVIEW);
    text(body, (session == null ? "Find · " : "Find replay · ") + name, 24, PocketUi.INK);
    text(
        body,
        src
            + " · "
            + target.optString("addr")
            + "\n"
            + (session == null ? "Live receiver" : "Recorded session")
            + " · "
            + SignalReading.evidence(target),
        15,
        PocketUi.MUTED);
    state = text(body, "Insufficient evidence", 31, PocketUi.INK);
    state.setAccessibilityHeading(true);
    gauge = new FinderGauge(owner, src);
    body.addView(gauge, new LinearLayout.LayoutParams(-1, dp(195)));
    markers = text(body, "Waiting for signal", 16, PocketUi.INK);
    counts = text(body, "Waiting for the selected interface", 14, PocketUi.MUTED);
    guide = text(body, "", 16, PocketUi.ACCENT);
    if (RfEvidence.LORA.equals(src))
      text(
          body,
          "RSSI describes the receiving link. Relayed and unresolved paths cannot guide a search"
              + " for the originating node.",
          15,
          PocketUi.AMBER);
    where = text(body, "", 16, PocketUi.INK);
    if (session != null) {
      where.setVisibility(View.GONE);
      timeline = new SeekBar(owner);
      timeline.setMax(1000);
      timeline.setContentDescription("Finder replay position");
      timeline.setProgress((int) ((start - first) * 1000 / Math.max(1, last - first)));
      body.addView(timeline);
      timeline.setOnSeekBarChangeListener(
          new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar s) {}

            public void onStopTrackingTouch(SeekBar s) {}

            public void onProgressChanged(SeekBar s, int n, boolean user) {
              if (user) {
                position = first + (last - first) * n / 1000;
                epoch++;
                lastTick = SystemClock.elapsedRealtime();
                request();
              }
            }
          });
    }
    LinearLayout controls = new LinearLayout(owner);
    body.addView(controls);
    pause =
        button(
            controls,
            session == null ? "Pause display" : "Play",
            () -> {
              paused = !paused;
              epoch++;
              pauseChanged();
              if (!paused || session != null) request();
            });
    if (session != null) {
      mark =
          button(
              controls,
              "1×",
              () -> {
                speed = speed == 1 ? 2 : speed == 2 ? 4 : 1;
                markSpeed();
              });
    } else {
      mark =
          button(controls, "Sample this spot", () -> rooms.open(result, true, this::spotChanged));
      mark.setEnabled(false);
      LinearLayout tools = new LinearLayout(owner);
      body.addView(tools);
      button(tools, "Rooms & floor plan", () -> rooms.open(null, false, this::spotChanged));
      button(
          tools,
          "Set signal baseline",
          () -> {
            if (result != null && result.reliable() && fresh(result)) {
              baseline = result.sustained;
              draw(result, System.currentTimeMillis(), wasLimited);
            } else RegistryForms.error(owner, "A fresh sustained sample is required.");
          });
      buzz = new CheckBox(owner);
      buzz.setText("Vibrate with stronger reception");
      body.addView(buzz);
      audible = new CheckBox(owner);
      audible.setText("Sound with stronger reception");
      body.addView(audible);
      audible.setOnCheckedChangeListener(
          (b, on) -> {
            if (speaker != null) {
              speaker.release();
              speaker = null;
            }
            if (on)
              try {
                speaker =
                    new android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 35);
              } catch (RuntimeException unavailable) {
                b.setChecked(false);
              }
          });
    }
    ScrollView scroll = RegistryForms.scroll(owner, body);
    scroll.setFillViewport(true);
    button(body, "Back", () -> dismiss());
    dialog =
        new AlertDialog.Builder(owner, android.R.style.Theme_Material_NoActionBar)
            .setView(scroll)
            .create();
    dialog.setOnDismissListener(
        d -> {
          closed = true;
          epoch++;
          main.removeCallbacks(refresh);
          if (onClosed != null) onClosed.run();
          if (speaker != null) {
            speaker.release();
            speaker = null;
          }
        });
    dialog.show();
    Window window = dialog.getWindow();
    if (window != null) {
      window.setLayout(-1, -1);
      window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(PocketUi.BG));
    }
    scroll.setBackgroundColor(PocketUi.BG);
    spotChanged();
    lastTick = SystemClock.elapsedRealtime();
    poll();
  }

  private int dp(int n) {
    return Math.round(n * owner.getResources().getDisplayMetrics().density);
  }

  private TextView text(LinearLayout l, String value, int size, int color) {
    TextView t = RegistryForms.text(l, value);
    t.setTextSize(size);
    t.setTextColor(color);
    t.setPadding(0, dp(3), 0, dp(3));
    return t;
  }

  private Button button(LinearLayout line, String label, Runnable act) {
    Button b = new Button(owner);
    b.setText(label);
    b.setAllCaps(false);
    b.setMinimumHeight(dp(48));
    line.addView(
        b,
        line.getOrientation() == LinearLayout.VERTICAL
            ? new LinearLayout.LayoutParams(-1, -2)
            : new LinearLayout.LayoutParams(0, -2, 1));
    b.setOnClickListener(v -> act.run());
    return b;
  }

  private void spotChanged() {
    if (session == null) where.setText(rooms.best());
  }

  private void markSpeed() {
    mark.setText(speed + "×");
  }

  private void pauseChanged() {
    lastTick = SystemClock.elapsedRealtime();
    pause.setText(
        session == null
            ? (paused ? "Resume display" : "Pause display")
            : (paused ? "Play" : "Pause"));
    if (session == null && paused) {
      state.setText("Paused");
      guide.setText("The display is held. The receiver continues listening.");
    }
  }

  boolean showing() {
    return !closed && dialog.isShowing();
  }

  void dismiss() {
    dialog.dismiss();
  }

  private void request() {
    main.removeCallbacks(refresh);
    if (!pending) poll();
  }

  private boolean fresh(FinderSignal.Result r) {
    return RfEvidence.recent(r.last, System.currentTimeMillis(), RfEvidence.freshFor(src) / 2);
  }

  private void poll() {
    if (closed
        || owner.isFinishing()
        || owner.isDestroyed()
        || pending
        || session == null && paused) return;
    long mono = SystemClock.elapsedRealtime();
    if (session != null && !paused) {
      position = Math.min(last, position + (mono - lastTick) * speed);
      if (position == last) {
        paused = true;
        pauseChanged();
      }
      timeline.setProgress((int) ((position - first) * 1000 / Math.max(1, last - first)));
    }
    lastTick = mono;
    long now = session == null ? System.currentTimeMillis() : position;
    long from = Math.max(session == null ? 0 : first, now - FinderSignal.horizon(src));
    int generation = epoch;
    String chosen = station;
    pending = true;
    worker.execute(
        () -> {
          try {
            FinderHistory h =
                FinderHistory.read(
                    ledger.getReadableDatabase(), target, session, chosen, from, now);
            FinderSignal.Result next = FinderSignal.at(src, h.samples, now, from);
            main.post(
                () -> {
                  pending = false;
                  if (closed || owner.isDestroyed()) return;
                  if (generation != epoch) {
                    request();
                    return;
                  }
                  if (!h.receiver.isEmpty() && !h.receiver.equals(station)) {
                    station = h.receiver;
                    rooms.station = station;
                    spotChanged();
                  }
                  if (next.last == 0 && session == null && result != null && result.last > 0) {
                    next.last = result.last;
                    next.state = FinderSignal.State.LOST;
                    next.quality = "No fresh measurements";
                  }
                  result = next;
                  wasLimited = h.limited;
                  draw(next, now, h.limited);
                  if (session == null || !paused)
                    main.postDelayed(refresh, session == null ? 800 : 350);
                });
          } catch (Exception failure) {
            main.post(
                () -> {
                  pending = false;
                  if (closed || owner.isDestroyed()) return;
                  result = null;
                  gauge.set(new FinderSignal.Result(), Double.NaN, Double.NaN, false);
                  state.setText("Receiver history unavailable");
                  counts.setText("Local query failed. Retrying.");
                  markers.setText("");
                  guide.setText("");
                  if (session == null) mark.setEnabled(false);
                  main.postDelayed(refresh, 2000);
                });
          }
        });
  }

  private static String power(double db) {
    return Double.isFinite(db) ? Math.round(db) + " dBm" : "—";
  }

  private void draw(FinderSignal.Result r, long now, boolean limited) {
    boolean replay = session != null;
    if (replay) {
      baseline = r.baseline;
      best = r.best;
    } else if (r.reliable()) {
      if (!Double.isFinite(baseline)) baseline = r.sustained;
      if (!Double.isFinite(best) || r.sustained > best) best = r.sustained;
    }
    state.setText(r.state.label);
    state.setTextColor(
        r.state == FinderSignal.State.STRONGER
            ? PocketUi.ACCENT
            : r.state == FinderSignal.State.LOST ? PocketUi.AMBER : PocketUi.INK);
    gauge.set(r, baseline, best, !replay);
    markers.setText(
        "Measured "
            + power(r.raw)
            + "   ·   Baseline "
            + power(baseline)
            + "\nStrongest sustained "
            + power(best)
            + (replay ? " · displayed window" : " · this search"));
    String age =
        r.last == 0 ? "No measurement" : (now - r.last) / 1000 + " s since last measurement";
    counts.setText(
        (replay ? "REPLAY · " : "")
            + age
            + " · "
            + r.samples
            + " samples · "
            + r.bins
            + " intervals\n"
            + r.quality
            + (r.reliable() ? " · signal band " + power(r.low) + " to " + power(r.high) : "")
            + (Double.isFinite(r.fast)
                ? "\nShort trend " + power(r.fast) + " · long trend " + power(r.slow)
                : "")
            + (limited ? "\nHigh rate · latest " + FinderHistory.LIMIT + " records inspected" : "")
            + (!station.isEmpty() ? "\nReceiver · " + station : ""));
    guide.setText(
        replay
            ? "Recorded receiver signal · "
                + java.text.DateFormat.getDateTimeInstance().format(new Date(now))
            : r.state == FinderSignal.State.LOST
                ? "Pause here and wait for another transmission, or return to a saved measured"
                      + " spot."
                : r.state == FinderSignal.State.INSUFFICIENT
                    ? "Hold the phone steady and let separate observations arrive."
                    : "Walk to another spot, pause for several readings, then save a sample to"
                          + " compare rooms.");
    if (!replay) {
      mark.setEnabled(r.reliable());
      feedback(r, now);
    }
  }

  private void feedback(FinderSignal.Result r, long now) {
    if (!r.reliable() || r.last <= feedbackAt || !fresh(r)) return;
    feedbackAt = r.last;
    if (r.state == FinderSignal.State.WEAKER || !buzz.isChecked() && !audible.isChecked()) return;
    long cadence = 4700 - 32L * SignalMeter.level(r.fast);
    if (now - lastCue < cadence) return;
    lastCue = now;
    if (buzz.isChecked()) buzz.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
    if (speaker != null) speaker.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 65);
  }
}
