package com.digitaldropkick.pocket;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.function.Consumer;
import org.json.*;

/** At-a-glance counters and selectable time-aligned lanes in the existing scope. */
final class SignalPanel extends LinearLayout {
  final Activity owner;
  final TextView summary, siteNote, pageLabel;
  final LinearLayout list;
  final Button back, forward, detail;
  final SharedPreferences prefs;
  final Runnable changed;
  final Consumer<JSONObject> inspect;
  int window, trail, page;
  String filter, radio, selected = "";
  SignalDisplay display;
  SignalHistory.Frame frame;
  String structure = "";
  static final int PAGE = 6;
  private final boolean replay;

  android.os.Bundle controls() {
    android.os.Bundle b = new android.os.Bundle();
    b.putString("radio", radio);
    b.putString("filter", filter);
    b.putString("selected", selected);
    b.putInt("page", page);
    return b;
  }

  void restoreControls(android.os.Bundle b) {
    if (b == null) return;
    filter = b.getString("filter", "All identities");
    radio = b.getString("radio", "All radios");
    selected = b.getString("selected", "");
    page = b.getInt("page");
    for (LinearLayout group : choiceGroups)
      for (int i = 0; i < group.getChildCount(); i++) {
        Button button = (Button) group.getChildAt(i);
        boolean on = button.getText().equals(filter) || button.getText().equals(radio);
        button.setSelected(on);
        button.setTextColor(on ? RfPlot.GREEN : RfPlot.TEXT);
      }
  }

  private final List<LinearLayout> choiceGroups = new ArrayList<>();

  SignalPanel(Activity owner, boolean replay, Runnable changed, Consumer<JSONObject> inspect) {
    super(owner);
    this.owner = owner;
    this.changed = changed;
    this.inspect = inspect;
    this.replay = replay;
    prefs = owner.getSharedPreferences("signal-display", 0);
    window = Math.max(0, Math.min(3, prefs.getInt("window", 1)));
    trail = Math.max(0, Math.min(2, prefs.getInt("trail", 1)));
    filter = "All identities";
    radio = "All radios";
    setOrientation(VERTICAL);
    summary = text("Waiting for dated measurements", 18);
    summary.setTypeface(Typeface.DEFAULT_BOLD);
    siteNote = text("", 13);
    LinearLayout filters = strip();
    choices(filters, SignalDisplay.FILTERS, true);
    choices(strip(), SignalDisplay.RADIOS, false);
    LinearLayout settings = strip();
    Button win = button(settings, "", () -> {}), tail = button(settings, "", () -> {});
    win.setText(windows()[window]);
    tail.setText(SignalDisplay.TRAILS[trail] + " s trail");
    win.setContentDescription("Signal history window");
    tail.setContentDescription("Radar trail duration");
    win.setOnClickListener(
        v ->
            new AlertDialog.Builder(owner)
                .setTitle("Signal history window")
                .setSingleChoiceItems(
                    windows(),
                    window,
                    (d, i) -> {
                      window = i;
                      page = 0;
                      win.setText(windows()[i]);
                      prefs.edit().putInt("window", i).apply();
                      d.dismiss();
                      changed.run();
                    })
                .show());
    tail.setOnClickListener(
        v ->
            new AlertDialog.Builder(owner)
                .setTitle("Radar trail")
                .setSingleChoiceItems(
                    new String[] {"15 seconds", "30 seconds", "60 seconds"},
                    trail,
                    (d, i) -> {
                      trail = i;
                      tail.setText(SignalDisplay.TRAILS[i] + " s trail");
                      prefs.edit().putInt("trail", i).apply();
                      d.dismiss();
                      changed.run();
                    })
                .show());
    button(
        settings,
        "Reading the display",
        () ->
            new AlertDialog.Builder(owner)
                .setTitle("Reading the signal history")
                .setMessage(
                    "Position on a ring shows smoothed received power in dBm. Angle keeps each"
                        + " identity in a stable slot. The trail shows earlier strength.\n\n"
                        + "Each horizontal lane belongs to one receiver, source and exact"
                        + " advertising identity. The line is mean RSSI, the vertical band is"
                        + " measured min–max, and brighter cells contain more records. Empty"
                        + " intervals have no measurement. Totals use complete three-second bins"
                        + " inside the window.\n\n"
                        + "Green marks verified personal equipment. Blue marks familiar equipment."
                        + " Yellow means newly heard, orange means persistent unknown, purple means"
                        + " a measured rise and fall, and gray means earlier. Registered equipment"
                        + " without a personal relationship keeps its own label.\n\n"
                        + "Receiver movement, obstructions or interference can change RSSI."
                        + " Addresses can rotate. A rise and fall can resemble a passing signal."
                        + " Scanning gaps can make a device appear to depart.")
                .setPositiveButton("Close", null)
                .show());
    pageLabel = text("Signal waterfall", 15);
    list = new LinearLayout(owner);
    list.setOrientation(VERTICAL);
    addView(list);
    LinearLayout pages = strip();
    back =
        button(
            pages,
            "Previous",
            () -> {
              page--;
              changed.run();
            });
    forward =
        button(
            pages,
            "Next",
            () -> {
              page++;
              changed.run();
            });
    detail = button(this, "Selected signal details", null);
    onEntryClick(detail, this::selectedEntry, e -> inspect.accept(e.reading.lane.row));
    detail.setEnabled(false);
  }

  private SignalDisplay.Entry selectedEntry() {
    if (display != null)
      for (SignalDisplay.Entry e : display.lanes)
        if (e.reading.lane.key.equals(selected)) return e;
    return null;
  }

  private void onEntryClick(View view, java.util.function.Supplier<SignalDisplay.Entry> current,
                            Consumer<SignalDisplay.Entry> action) {
    RfPlot.HeldTap<SignalDisplay.Entry> press = new RfPlot.HeldTap<>();
    Runnable clear = press::clear;
    view.setOnTouchListener((v, event) -> {
      int kind = event.getActionMasked();
      if (kind == MotionEvent.ACTION_DOWN) {
        v.removeCallbacks(clear);
        press.down(event.getX(), event.getY(), current.get());
      } else if (kind == MotionEvent.ACTION_CANCEL) {
        press.clear();
      } else if (kind == MotionEvent.ACTION_POINTER_DOWN) {
        press.discard();
      } else if (kind == MotionEvent.ACTION_MOVE || kind == MotionEvent.ACTION_UP) {
        press.move(event.getX(), event.getY(), ViewConfiguration.get(owner).getScaledTouchSlop());
        // Let Android deliver the click first. A drag may end without one.
        if (kind == MotionEvent.ACTION_UP)
          v.postDelayed(clear, ViewConfiguration.getPressedStateDuration());
      }
      return false;
    });
    view.setOnClickListener(v -> {
      SignalDisplay.Entry chosen = press.take(current.get());
      if (chosen != null) action.accept(chosen);
    });
  }

  private String[] windows() {
    return new String[] {"30 seconds", "1 minute", "5 minutes", "15 minutes"};
  }

  int dp(float v) {
    return Math.round(v * getResources().getDisplayMetrics().density);
  }

  TextView text(String s, int n) {
    TextView t = new TextView(owner);
    t.setTextColor(RfPlot.TEXT);
    t.setTextSize(n);
    t.setText(s);
    t.setPadding(dp(5), dp(3), dp(5), dp(3));
    addView(t);
    return t;
  }

  LinearLayout strip() {
    HorizontalScrollView s = new HorizontalScrollView(owner);
    s.setHorizontalScrollBarEnabled(true);
    LinearLayout row = new LinearLayout(owner);
    s.addView(row);
    addView(s);
    return row;
  }

  Button button(LinearLayout l, String s, Runnable act) {
    Button b = new Button(owner);
    b.setAllCaps(false);
    b.setText(s);
    b.setMinHeight(dp(48));
    if (act != null) b.setOnClickListener(v -> act.run());
    l.addView(b);
    return b;
  }

  private void choices(LinearLayout row, String[] labels, boolean isFilter) {
    choiceGroups.add(row);
    for (String label : labels) {
      Button b = button(row, label, () -> {});
      b.setSelected(label.equals(isFilter ? filter : radio));
      b.setTextColor(b.isSelected() ? RfPlot.GREEN : RfPlot.TEXT);
      b.setOnClickListener(
          v -> {
            if (isFilter) filter = label;
            else radio = label;
            page = 0;
            for (int i = 0; i < row.getChildCount(); i++) {
              Button other = (Button) row.getChildAt(i);
              other.setSelected(other == b);
              other.setTextColor(other == b ? RfPlot.GREEN : RfPlot.TEXT);
            }
            changed.run();
          });
    }
  }

  void show(
      SignalHistory.Frame next,
      SignalSite site,
      String enabled,
      int floor,
      long age,
      String rank,
      String expectedMessage) {
    frame = next;
    long period = SignalDisplay.WINDOWS[window];
    display = new SignalDisplay(next, site, period, radio, filter, enabled, floor, age, rank);
    String counts =
        (replay ? "REPLAY" : "Heard now")
            + "  "
            + display.current.size()
            + " identities   ·   "
            + display.recognized.size()
            + " recognized\n"
            + (display.current.size() - display.recognized.size())
            + " unfamiliar   ·   "
            + display.arrivals.size()
            + " arrivals   ·   "
            + display.changing.size()
            + " changing   ·   "
            + display.earlier.size()
            + " earlier";
    summary.setText(counts);
    String comparison =
        replay
            ? "Historical playhead · current saved identity labels"
            : site == null
                ? "Site comparison unavailable"
                : site.site
                    + " · "
                    + (!site.note.isEmpty()
                        ? site.note
                        : site.methods.isEmpty()
                            ? "Insufficient comparable site coverage"
                            : display.changes.size() + " outside comparable site history");
    siteNote.setText(
        comparison
            + (expectedMessage.isEmpty() ? "" : "\n" + expectedMessage)
            + (next.evicted > 0 ? " · " + next.evicted + " display lanes trimmed" : ""));
    page = Math.max(0, Math.min(page, Math.max(0, display.lanes.size() - 1) / PAGE));
    int start = page * PAGE, end = Math.min(display.lanes.size(), start + PAGE);
    StringBuilder k = new StringBuilder();
    for (int i = start; i < end; i++)
      k.append(display.lanes.get(i).reading.lane.key).append('\u0000');
    detail.setEnabled(selectedEntry() != null);
    if (!k.toString().equals(structure)) {
      structure = k.toString();
      list.removeAllViews();
      for (int i = start; i < end; i++) list.addView(new LaneView());
    }
    for (int i = start; i < end; i++)
      ((LaneView) list.getChildAt(i - start)).set(display.lanes.get(i));
    pageLabel.setText(
        end == 0
            ? "No signal lanes match this view"
            : ("Signal waterfall   "
                + (start + 1)
                + "–"
                + end
                + " of "
                + display.lanes.size()
                + "    ·    "
                + windows()[window]));
    back.setEnabled(page > 0);
    forward.setEnabled(end < display.lanes.size());
  }

  List<JSONObject> radarRows(int limit) throws JSONException {
    if (display == null) return Collections.emptyList();
    List<JSONObject> rows = new ArrayList<>();
    List<SignalDisplay.Entry> order = new ArrayList<>(display.lanes);
    order.sort(
        Comparator.<SignalDisplay.Entry>comparingInt(
                e -> e.reading.lane.key.equals(selected) ? 0 : e.reading.fresh ? 1 : 2)
            .thenComparingLong(e -> -e.reading.lane.last()));
    for (SignalDisplay.Entry e : order) {
      SignalHistory.Reading v = e.reading;
      SignalHistory.Lane lane = v.lane;
      if (rows.size() >= limit) break;

      if (!v.fresh
          && frame.at - lane.last()
              > RfEvidence.freshFor(lane.src) + SignalDisplay.TRAILS[trail] * 1000L) continue;
      JSONObject row =
          new JSONObject(lane.row.toString())
              .put("signal_lane", lane.key)
              .put("signal_ink", e.group.color)
              .put("signal_group", e.caption())
              .put("signal_highlight", lane.key.equals(selected))
              .put("plot_rssi", v.level)
              .put("signal_pattern", v.pattern)
              .put("signal_earlier", !v.fresh);
      if (replay) row.put("replay_only", true);
      if ("dwell".equals(row.optString("class"))
          || "dwell_summary".equals(row.optString("class"))
          || "historical_import".equals(row.optString("class")))
        row.put("signal_pattern", "Saved aggregate");
      JSONArray path = new JSONArray();
      double smooth = Double.NaN;
      long prev = 0, from = frame.at - SignalDisplay.TRAILS[trail] * 1000L;
      for (int i = v.first; i < lane.points.length; i++) {
        double[] b = lane.points[i];
        boolean gap = prev == 0 || b[0] - prev > v.gapLimit;
        smooth = gap ? b[2] : smooth + .35 * (b[2] - smooth);
        prev = (long) b[1];
        if (prev >= from) path.put(new JSONArray().put(prev).put(smooth).put(gap));
      }
      row.put("signal_trail", path).put("trail_ms", SignalDisplay.TRAILS[trail] * 1000L);
      rows.add(row);
    }
    return rows;
  }

  private final class LaneView extends LinearLayout {
    final TextView name, note;
    final Trace trace;
    SignalDisplay.Entry entry;

    LaneView() {
      super(owner);
      setOrientation(VERTICAL);
      setPadding(dp(7), dp(4), dp(7), dp(5));
      setFocusable(true);
      setClickable(true);
      name = new TextView(owner);
      name.setTextSize(16);
      addView(name);
      note = new TextView(owner);
      note.setTextSize(13);
      note.setTextColor(RfPlot.DIM);
      addView(note);
      trace = new Trace();
      addView(trace, new LayoutParams(-1, dp(29)));
      onEntryClick(this, () -> entry,
          chosen -> {
            if (chosen.reading.lane.key.equals(selected)) {
              inspect.accept(chosen.reading.lane.row);
              return;
            }
            selected = chosen.reading.lane.key;
            changed.run();
            if (!chosen.reading.fresh
                && frame.at - chosen.reading.lane.last()
                    > RfEvidence.freshFor(chosen.reading.lane.src)
                        + SignalDisplay.TRAILS[trail] * 1000L)
              android.widget.Toast.makeText(
                      owner,
                      "Historical trace selected · radar marker expired",
                      android.widget.Toast.LENGTH_SHORT)
                  .show();
          });
    }

    void set(SignalDisplay.Entry e) {
      entry = e;
      SignalHistory.Reading r = e.reading;
      boolean focus = selected.equals(r.lane.key);
      boolean rx = RfEvidence.LORA.equals(r.lane.src);
      name.setText((focus ? "◆  " : "") + e.label() + "  ·  " + e.caption());
      name.setTextColor(e.group.color);
      String kind = r.lane.row.optString("class");
      String pattern =
          ("dwell".equals(kind) || "dwell_summary".equals(kind) || "historical_import".equals(kind))
              ? "Saved aggregate"
              : r.pattern;
      boolean link = rx && !"direct".equals(r.lane.row.optString("path"));
      note.setText(
          r.lane.src
              + " · "
              + pattern
              + " · "
              + "smoothed "
              + Math.round(r.level)
              + " dBm · "
              + r.count
              + " readings"
              + (focus ? " · Tap again for details" : "")
              + (rx
                  ? (link ? " · last-hop RSSI, sender path uncertain" : " · receiving link")
                  : ""));
      setBackgroundColor(focus ? 0xff253b49 : RfPlot.PANEL);
      setContentDescription(
          "Signal lane · "
              + e.label()
              + " · "
              + e.caption()
              + " · "
              + r.pattern
              + " · "
              + r.lane.src
              + (focus ? " · Highlighted" : ""));
      trace.invalidate();
    }

    final class Trace extends View {
      final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

      Trace() {
        super(owner);
      }

      protected void onDraw(Canvas c) {
        if (entry == null) return;
        SignalHistory.Reading r = entry.reading;
        long width = SignalDisplay.WINDOWS[window], left = frame.at - width;
        float w = getWidth(), h = getHeight(), px = 0, py = 0;
        long previous = 0;
        int col = entry.group.color;
        paint.setColor(RfPlot.GRID);
        paint.setStrokeWidth(dp(1));
        for (int n = 0; n <= 4; n++) c.drawLine(w * n / 4, 0, w * n / 4, h, paint);
        for (int i = r.first; i < r.lane.points.length; i++) {
          double[] p = r.lane.points[i];
          float x = (float) ((p[1] - left) * w / width), y = y(p[2], h);
          int intensity = (int) Math.min(235, 75 + 40 * Math.log1p(p[5]));
          paint.setColor(col);
          paint.setAlpha(intensity);
          paint.setStrokeWidth(dp(2));
          c.drawLine(x, y(p[3], h), x, y(p[4], h), paint);
          if (previous > 0 && p[0] - previous <= SignalHistory.STEP * 1.5)
            c.drawLine(px, py, x, y, paint);
          c.drawCircle(x, y, dp(1.5f), paint);
          px = x;
          py = y;
          previous = (long) p[1];
        }
      }

      float y(double value, float h) {
        return (float) (2 + (h - 4) * Math.max(0, Math.min(1, (-30 - value) / 90)));
      }
    }
  }
}
