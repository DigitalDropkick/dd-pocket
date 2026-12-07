package com.digitaldropkick.pocket;

import android.app.*;
import android.content.Context;
import android.graphics.*;
import android.view.MotionEvent;
import android.view.View;
import android.widget.*;
import java.util.*;
import org.json.*;

/** Private, manually drawn room plan. Color applies only to sampled points on one receiver. */
final class FinderRooms {
  static final String PREFS = "finder-room-measurements-v1";
  private final Activity a;
  private final android.content.SharedPreferences prefs;
  private final String target, source;
  String station = "";

  FinderRooms(Activity a, JSONObject identity) {
    this.a = a;
    source = identity.optString("src");
    target = ObservationWindow.identity(identity);
    prefs = a.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
  }

  private String key(String plan) {
    return "samples/"
        + android.net.Uri.encode(target)
        + "/"
        + android.net.Uri.encode(source)
        + "/"
        + android.net.Uri.encode(station)
        + "/"
        + android.net.Uri.encode(plan);
  }

  private String current() {
    String selected =
        a.getSharedPreferences("location-default", 0).getString("lastWorkspace", "").trim();
    return prefs.getString("last-plan", selected.isEmpty() ? "My plan" : selected);
  }

  private JSONArray array(String key) throws JSONException {
    return new JSONArray(prefs.getString(key, "[]"));
  }

  private String layoutKey(String plan) {
    return "layout/" + android.net.Uri.encode(plan);
  }

  private void error() {
    RegistryForms.error(a, "The local floor plan could not be read or saved.");
  }

  void open(FinderSignal.Result result, boolean sample, Runnable changed) {
    if (sample
        && (result == null
            || !result.reliable()
            || !Double.isFinite(result.sustained)
            || station.isEmpty())) {
      RegistryForms.error(
          a, "Wait for a fresh sustained reading before marking a receiver position.");
      return;
    }
    String plan = current();
    try {
      JSONArray layout = array(layoutKey(plan)), marks = array(key(plan));
      LinearLayout form = RegistryForms.form(a);
      RegistryForms.text(
          form,
          "Plan · "
              + plan
              + "\n"
              + "Tap a spot on the plan, or use the horizontal and vertical sliders. Positions"
              + " describe where you held the receiver.");
      PlanView map = new PlanView(a, layout, marks);
      form.addView(
          map,
          new LinearLayout.LayoutParams(
              -1, Math.round(205 * a.getResources().getDisplayMetrics().density)));
      LinearLayout xy = new LinearLayout(a);
      form.addView(xy);
      SeekBar x = slider(xy, "Horizontal position"), y = slider(xy, "Vertical position");
      map.moved =
          () -> {
            x.setProgress(map.x);
            y.setProgress(map.y);
          };
      SeekBar.OnSeekBarChangeListener move =
          new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar v) {}

            public void onStopTrackingTouch(SeekBar v) {}

            public void onProgressChanged(SeekBar v, int pos, boolean user) {
              if (user) {
                if (v == x) map.x = pos;
                else map.y = pos;
                map.position();
              }
            }
          };
      x.setOnSeekBarChangeListener(move);
      y.setOnSeekBarChangeListener(move);
      EditText room = RegistryForms.input(form, "Room or measurement point", "");
      if (layout.length() > 0) {
        String[] names = new String[layout.length()];
        for (int i = 0; i < names.length; i++) names[i] = layout.getJSONObject(i).getString("name");
        Button use = new Button(a);
        use.setAllCaps(false);
        use.setText("Choose a saved point");
        form.addView(use);
        use.setOnClickListener(
            v ->
                new AlertDialog.Builder(a)
                    .setTitle("Measured and planned points")
                    .setItems(
                        names,
                        (d, i) -> {
                          JSONObject point = layout.optJSONObject(i);
                          room.setText(point.optString("name"));
                          map.x = point.optInt("x");
                          map.y = point.optInt("y");
                          map.moved.run();
                          map.position();
                        })
                    .show());
      }
      if (!sample) {
        Button boundary = new Button(a);
        boundary.setAllCaps(false);
        boundary.setText("Draw room outline");
        form.addView(boundary);
        boundary.setOnClickListener(
            v ->
                drawRoom(
                    plan,
                    room.getText().toString(),
                    () -> {
                      try {
                        map.layout = array(layoutKey(plan));
                        map.invalidate();
                      } catch (JSONException bad) {
                        error();
                      }
                    }));
      }
      if (sample)
        RegistryForms.text(
            form,
            "Sustained receiver signal · "
                + Math.round(result.sustained)
                + " dBm · "
                + clock(result.last));
      RegistryForms.text(form, "Room comparison · median of saved stops");
      Map<String, List<Double>> values = new TreeMap<>();
      for (int i = 0; i < marks.length(); i++) {
        JSONObject m = marks.getJSONObject(i);
        values.computeIfAbsent(m.getString("room"), k -> new ArrayList<>()).add(m.getDouble("dbm"));
      }
      if (values.isEmpty())
        RegistryForms.text(form, "No measured stops on this plan for this receiver and interface.");
      for (Map.Entry<String, List<Double>> e : values.entrySet()) {
        double median = FinderSignal.quantile(e.getValue(), .5);
        RegistryForms.text(
            form,
            e.getKey() + " · " + Math.round(median) + " dBm · " + e.getValue().size() + " stops");
        ProgressBar bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(SignalMeter.level(median));
        form.addView(bar);
      }
      AlertDialog d =
          new AlertDialog.Builder(a)
              .setTitle(sample ? "Save measured stop" : "Indoor floor plan")
              .setView(RegistryForms.scroll(a, form))
              .setPositiveButton(sample ? "Save sample" : "Save plan point", null)
              .setNeutralButton("Switch plan", null)
              .setNegativeButton("Done", null)
              .create();
      d.show();
      d.getButton(-3)
          .setOnClickListener(
              v -> {
                d.dismiss();
                selectPlan(() -> open(result, sample, changed));
              });
      d.getButton(-1)
          .setOnClickListener(
              v -> {
                try {
                  String name = AssetRegistry.text(room.getText().toString(), 60, true);
                  if (name.isEmpty()) throw new JSONException("empty");
                  // Re-read immediately before applying so other dialog writes cannot be lost.
                  JSONArray latest = array(layoutKey(plan)), readings = array(key(plan));
                  boolean found = false;
                  for (int i = 0; i < latest.length(); i++) {
                    JSONObject pt = latest.getJSONObject(i);
                    if (pt.optString("name").equalsIgnoreCase(name)) {
                      if (sample && (map.x != pt.getInt("x") || map.y != pt.getInt("y"))) {
                        room.setError("Choose the saved point, or give this spot a separate name.");
                        return;
                      }
                      if (!sample) {
                        pt.put("x", map.x).put("y", map.y);
                      }
                      name = pt.getString("name");
                      found = true;
                      break;
                    }
                  }
                  if (!found)
                    latest.put(new JSONObject().put("name", name).put("x", map.x).put("y", map.y));
                  if (latest.length() > 512) {
                    room.setError("Plan limit is 512 named points.");
                    return;
                  }
                  if (sample) {
                    for (int i = 0; i < readings.length(); i++)
                      if (readings.getJSONObject(i).optLong("at") == result.last) {
                        room.setError("This receiver reading already has a saved position.");
                        return;
                      }
                    if (readings.length() >= 4096) {
                      room.setError("Plan limit is 4,096 saved stops for this signal.");
                      return;
                    }
                    readings.put(
                        new JSONObject()
                            .put("room", name)
                            .put("x", map.x)
                            .put("y", map.y)
                            .put("at", result.last)
                            .put("dbm", result.sustained)
                            .put("samples", result.samples)
                            .put("spread_low", result.low)
                            .put("spread_high", result.high)
                            .put("receiver", station)
                            .put("source", source)
                            .put("role", "receiver")
                            .put("schema", 1));
                  }
                  android.content.SharedPreferences.Editor edit =
                      prefs.edit().putString(layoutKey(plan), latest.toString());
                  if (sample) edit.putString(key(plan), readings.toString());
                  edit.apply();
                  d.dismiss();
                  changed.run();
                } catch (JSONException invalid) {
                  room.setError("Enter a room or measurement point name up to 60 characters.");
                }
              });
    } catch (JSONException invalid) {
      error();
    }
  }

  private void drawRoom(String plan, String initial, Runnable updated) {
    LinearLayout form = RegistryForms.form(a);
    EditText name = RegistryForms.input(form, "Room outline name", initial);
    RegistryForms.text(form, "Set opposite corners in percent of the plan width and height.");
    int[] initialBounds = {15, 15, 55, 55};
    try {
      JSONArray layout = array(layoutKey(plan));
      for (int i = 0; i < layout.length(); i++) {
        JSONObject pt = layout.getJSONObject(i);
        JSONArray rect = pt.optJSONArray("outline");
        if (pt.optString("name").equalsIgnoreCase(initial) && rect != null)
          for (int j = 0; j < 4; j++) initialBounds[j] = rect.getInt(j);
      }
    } catch (JSONException unreadable) {
      error();
      return;
    }
    String[] names = {"Left", "Top", "Right", "Bottom"};
    SeekBar[] controls = new SeekBar[4];
    for (int i = 0; i < 4; i++) {
      LinearLayout line = new LinearLayout(a);
      form.addView(line);
      TextView label = new TextView(a);
      line.addView(label);
      controls[i] = slider(line, names[i] + " boundary");
      final String axis = names[i];
      controls[i].setProgress(initialBounds[i]);
      label.setText(axis + " · " + initialBounds[i] + "%");
      controls[i].setOnSeekBarChangeListener(
          new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar s) {}

            public void onStopTrackingTouch(SeekBar s) {}

            public void onProgressChanged(SeekBar s, int n, boolean user) {
              label.setText(axis + " · " + n + "%");
            }
          });
    }
    AlertDialog d =
        new AlertDialog.Builder(a)
            .setTitle("Draw room outline")
            .setView(RegistryForms.scroll(a, form))
            .setPositiveButton("Save outline", null)
            .setNegativeButton("Cancel", null)
            .create();
    d.show();
    d.getButton(-1)
        .setOnClickListener(
            v -> {
              try {
                String label = AssetRegistry.text(name.getText().toString(), 60, true);
                int left = controls[0].getProgress(),
                    top = controls[1].getProgress(),
                    right = controls[2].getProgress(),
                    bottom = controls[3].getProgress();
                if (right <= left || bottom <= top) {
                  name.setError("Right and bottom must be beyond left and top.");
                  return;
                }
                JSONArray layout = array(layoutKey(plan));
                JSONObject room = null;
                for (int i = 0; i < layout.length(); i++)
                  if (layout.getJSONObject(i).optString("name").equalsIgnoreCase(label)) {
                    room = layout.getJSONObject(i);
                    break;
                  }
                if (room == null) {
                  if (layout.length() >= 512) {
                    name.setError("Plan limit reached.");
                    return;
                  }
                  room =
                      new JSONObject()
                          .put("name", label)
                          .put("x", (left + right) / 2)
                          .put("y", (top + bottom) / 2);
                  layout.put(room);
                }
                room.put("outline", new JSONArray().put(left).put(top).put(right).put(bottom));
                prefs.edit().putString(layoutKey(plan), layout.toString()).apply();
                d.dismiss();
                updated.run();
              } catch (JSONException invalid) {
                name.setError("Enter a room name up to 60 characters.");
              }
            });
  }

  private static SeekBar slider(LinearLayout row, String title) {
    SeekBar s = new SeekBar(row.getContext());
    s.setMax(100);
    s.setProgress(50);
    s.setContentDescription(title);
    s.setMinimumHeight(Math.round(48 * row.getResources().getDisplayMetrics().density));
    row.addView(s, new LinearLayout.LayoutParams(0, -2, 1));
    return s;
  }

  private void selectPlan(Runnable chosen) {
    LinearLayout form = RegistryForms.form(a);
    EditText field = RegistryForms.input(form, "Plan name", current());
    for (String k : new TreeSet<>(prefs.getAll().keySet()))
      if (k.startsWith("layout/")) {
        String label = android.net.Uri.decode(k.substring(7));
        Button b = new Button(a);
        b.setAllCaps(false);
        b.setText(label);
        form.addView(b);
        b.setOnClickListener(v -> field.setText(label));
      }
    AlertDialog d =
        new AlertDialog.Builder(a)
            .setTitle("Select or create floor plan")
            .setView(RegistryForms.scroll(a, form))
            .setPositiveButton("Use plan", null)
            .setNegativeButton("Cancel", null)
            .create();
    d.show();
    d.getButton(-1)
        .setOnClickListener(
            v -> {
              try {
                String name = AssetRegistry.text(field.getText().toString(), 60, true);
                prefs.edit().putString("last-plan", name).apply();
                d.dismiss();
                chosen.run();
              } catch (JSONException invalid) {
                field.setError("Enter a plan name.");
              }
            });
  }

  String best() {
    try {
      JSONArray points = array(key(current()));
      JSONObject best = null;
      for (int i = 0; i < points.length(); i++) {
        JSONObject pt = points.getJSONObject(i);
        if (best == null || pt.getDouble("dbm") > best.getDouble("dbm")) best = pt;
      }
      return best == null
          ? "No measured spot saved on " + current()
          : "Best measured spot · "
              + current()
              + " / "
              + best.getString("room")
              + " · "
              + Math.round(best.getDouble("dbm"))
              + " dBm · "
              + clock(best.getLong("at"));
    } catch (JSONException invalid) {
      return "Saved spot unavailable";
    }
  }

  private static String clock(long ms) {
    return java.text.DateFormat.getDateTimeInstance().format(new Date(ms));
  }

  private static final class PlanView extends View {
    final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    JSONArray layout;
    final JSONArray marks;
    int x = 50, y = 50;
    Runnable moved;

    PlanView(Context c, JSONArray l, JSONArray m) {
      super(c);
      layout = l;
      marks = m;
      setFocusable(true);
      position();
    }

    void position() {
      setContentDescription(
          "Indoor plan · selected position " + x + " percent across, " + y + " percent down");
      invalidate();
    }

    float px(double value) {
      return 16 + (getWidth() - 32) * (float) value / 100;
    }

    float py(double value) {
      return 16 + (getHeight() - 32) * (float) value / 100;
    }

    protected void onDraw(Canvas c) {
      c.drawColor(0xff101d23);
      pen.setStrokeWidth(1);
      pen.setColor(0xff293940);
      for (int n = 0; n <= 100; n += 10) {
        c.drawLine(px(n), py(0), px(n), py(100), pen);
        c.drawLine(px(0), py(n), px(100), py(n), pen);
      }
      for (int i = 0; i < layout.length(); i++) {
        JSONArray box = layout.optJSONObject(i).optJSONArray("outline");
        if (box == null || box.length() != 4) continue;
        pen.setStyle(Paint.Style.STROKE);
        pen.setColor(0xff9aafaf);
        pen.setStrokeWidth(3);
        c.drawRect(
            px(box.optDouble(0)),
            py(box.optDouble(1)),
            px(box.optDouble(2)),
            py(box.optDouble(3)),
            pen);
        pen.setStyle(Paint.Style.FILL);
      }
      // A cell represents a measured point. Empty floor space remains unmeasured.
      java.util.Map<Integer, List<Double>> cells = new HashMap<>();
      for (int i = 0; i < marks.length(); i++) {
        JSONObject m = marks.optJSONObject(i);
        int id = m.optInt("x") * 101 + m.optInt("y");
        cells.computeIfAbsent(id, k -> new ArrayList<>()).add(m.optDouble("dbm"));
      }
      for (Map.Entry<Integer, List<Double>> cell : cells.entrySet()) {
        int g = SignalMeter.level(FinderSignal.quantile(cell.getValue(), .5));
        pen.setColor(Color.rgb(72 + g, 85 + g, 172 - g));
        c.drawCircle(px(cell.getKey() / 101), py(cell.getKey() % 101), 12, pen);
      }
      pen.setTextSize(13 * getResources().getDisplayMetrics().scaledDensity);
      for (int i = 0; i < layout.length(); i++) {
        JSONObject pt = layout.optJSONObject(i);
        float a = px(pt.optInt("x")), b = py(pt.optInt("y"));
        pen.setColor(0xffe2f0f0);
        c.drawCircle(a, b, 3, pen);
        String n = pt.optString("name");
        c.drawText(
            n,
            Math.max(0, Math.min(a + 5, getWidth() - pen.measureText(n))),
            Math.max(pen.getTextSize(), b - 6),
            pen);
      }
      pen.setColor(Color.WHITE);
      pen.setStyle(Paint.Style.STROKE);
      pen.setStrokeWidth(2);
      c.drawCircle(px(x), py(y), 13, pen);
      pen.setStyle(Paint.Style.FILL);
    }

    public boolean onTouchEvent(MotionEvent e) {
      if (e.getAction() == MotionEvent.ACTION_UP) {
        x =
            Math.max(
                0, Math.min(100, Math.round(100 * (e.getX() - 16) / Math.max(1, getWidth() - 32))));
        y =
            Math.max(
                0,
                Math.min(100, Math.round(100 * (e.getY() - 16) / Math.max(1, getHeight() - 32))));
        position();
        if (moved != null) moved.run();
        performClick();
      }
      return true;
    }

    public boolean performClick() {
      super.performClick();
      return true;
    }
  }
}
