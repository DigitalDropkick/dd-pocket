package com.digitaldropkick.sweep;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.security.MessageDigest;
import java.text.DateFormat;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

public final class SweepActivity extends Activity {
  private static final String[] SOURCES = {
    "All",
    "Bluetooth LE",
    "Android Wi-Fi",
    "Native Wi-Fi",
    "Bluetooth Classic",
    "LoRa",
    "Phone Bluetooth",
    "GPS",
    "Receiver events"
  };
  private static final int BG = 0xff0b151c, PANEL = 0xff142630, ACCENT = 0xff70e2ca;
  private final ExecutorService feed = Executors.newSingleThreadExecutor(),
      files = Executors.newSingleThreadExecutor();
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final Runnable tick = this::poll;
  private final List<JSONObject> readings = new ArrayList<>(), points = new ArrayList<>();
  private final Deque<Long> pages = new ArrayDeque<>();
  private LinearLayout body, tabs;
  private TextView heading, info, status;
  private Button control, recovery, station;
  private SignalScope radar;
  private JSONObject state = new JSONObject();
  private String page = "Live",
      src = "All",
      folder = "",
      addr = "",
      pendingFile = "",
      pendingSha = "";
  private boolean visible, busy, canRead = false;
  private long before = Long.MAX_VALUE, requestId;

  private int px(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  private GradientDrawable surface(int fill, int radius) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(fill);
    d.setCornerRadius(px(radius));
    return d;
  }

  @Override
  public void onCreate(Bundle b) {
    super.onCreate(b);
    if (b != null) {
      page = b.getString("page", "Live");
      src = b.getString("src", "All");
      folder = b.getString("folder", "");
      addr = b.getString("addr", "");
      pendingFile = b.getString("file", "");
      pendingSha = b.getString("sha", "");
    }
    getWindow().setStatusBarColor(BG);
    getWindow().setNavigationBarColor(BG);
    layout();
  }

  @Override
  public void onSaveInstanceState(Bundle b) {
    super.onSaveInstanceState(b);
    b.putString("page", page);
    b.putString("src", src);
    b.putString("folder", folder);
    b.putString("addr", addr);
    b.putString("file", pendingFile);
    b.putString("sha", pendingSha);
  }

  @Override
  public void onResume() {
    super.onResume();
    visible = true;
    poll();
  }

  @Override
  public void onPause() {
    visible = false;
    requestId++;
    handler.removeCallbacks(tick);
    super.onPause();
  }

  @Override
  public void onDestroy() {
    feed.shutdown();
    files.shutdown();
    super.onDestroy();
  }

  private LinearLayout column() {
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(LinearLayout.VERTICAL);
    return l;
  }

  private TextView text(LinearLayout l, String s, int size, int color) {
    TextView t = new TextView(this);
    t.setTextSize(size);
    t.setTextColor(color);
    t.setText(s);
    t.setPadding(px(5), px(4), px(5), px(4));
    l.addView(t);
    return t;
  }

  private Button button(LinearLayout l, String s, Runnable r, boolean main) {
    Button b = new Button(this);
    b.setAllCaps(false);
    b.setText(s);
    b.setMinHeight(px(48));
    b.setMaxLines(3);
    b.setTextColor(main ? BG : SignalScope.TEXT);
    b.setBackground(surface(main ? ACCENT : PANEL, 10));
    b.setPadding(px(12), px(4), px(12), px(4));
    LinearLayout.LayoutParams p =
        new LinearLayout.LayoutParams(l.getOrientation() == LinearLayout.VERTICAL ? -1 : -2, -2);
    p.setMargins(px(2), px(3), px(2), px(3));
    l.addView(b, p);
    b.setOnClickListener(v -> r.run());
    return b;
  }

  private LinearLayout strip(LinearLayout l) {
    HorizontalScrollView s = new HorizontalScrollView(this);
    s.setHorizontalScrollBarEnabled(false);
    LinearLayout row = new LinearLayout(this);
    s.addView(row);
    l.addView(s);
    return row;
  }

  private void layout() {
    LinearLayout pageView = column();
    pageView.setBackgroundColor(BG);
    pageView.setPadding(px(11), px(8), px(11), px(4));
    setContentView(pageView);
    heading = text(pageView, "Pocket Sweep", 23, SignalScope.TEXT);
    heading.setTypeface(Typeface.DEFAULT_BOLD);
    status = text(pageView, "Reading collector status…", 14, ACCENT);
    LinearLayout controls = new LinearLayout(this);
    pageView.addView(controls);
    control = button(controls, "Start collection", this::toggle, true);
    control.setEnabled(false);
    button(controls, "Settings", () -> action("settings", null), false);
    LinearLayout shortcuts=strip(pageView);
    button(shortcuts, "LoRa survey", () -> {
      if (state.optBoolean("lora_quick_start")) action("lora", null);
      else if (!canRead) alert("Recorder access", "Waiting for DD Pocket. Check that both apps are installed with the same owner certificate.");
      else alert("Update DD Pocket", "LoRa quick start requires DD Pocket RC4.30 or later.");
    }, false);
    station=button(shortcuts,"Station setup",()->{
      if (state.optBoolean("active")||!state.optBoolean("station_configured")) action("station-settings",null);
      else action("station",null);
    },false);
    station.setEnabled(false);
    tabs = strip(pageView);
    for (String p : new String[] {"Live", "Readings", "Saved", "Baselines"})
      button(
          tabs,
          p,
          () -> {
            if (p.equals("Baselines")) {
              action("sites", null);
              return;
            }
            change(p, "All", "", "");
          },
          false);
    info = text(pageView, "", 13, SignalScope.MUTED);
    ScrollView scroll = new ScrollView(this);
    body = column();
    scroll.addView(body);
    pageView.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    draw();
  }

  private Uri.Builder uri(String p) {
    return new Uri.Builder()
        .scheme("content")
        .authority(BuildConfig.POCKET + ".sweep")
        .appendPath(p);
  }

  private List<JSONObject> query(Uri u) throws Exception {
    List<JSONObject> rows = new ArrayList<>();
    try (Cursor c = getContentResolver().query(u, null, null, null, null)) {
      if (c == null) throw new IOException("Pocket recorder unavailable");
      while (c.moveToNext()) rows.add(new JSONObject(c.getString(0)));
    }
    return rows;
  }

  private void action(String op, JSONObject row) {
    Intent i =
        new Intent()
            .setClassName(BuildConfig.POCKET, "com.digitaldropkick.pocket.SweepAction")
            .putExtra("operation", op)
            .putExtra("run", state.optString("run"))
            .putExtra("series", state.optString("station_series"))
            .putExtra("folder", folder);
    if (row != null) i.putExtra("src", row.optString("src")).putExtra("key", row.optString("key"));
    try {
      startActivity(i);
    } catch (RuntimeException e) {
      alert(
          "Recorder access",
          "Install Pocket and Sweep signed with the same owner certificate.");
    }
  }

  private void toggle() {
    if (!state.optBoolean("active")) action("start", null);
    else if (state.optBoolean("ours")) action("stop", null);
  }

  private void change(String p, String s, String f, String a) {
    page = p;
    src = s;
    folder = f;
    addr = a;
    before = Long.MAX_VALUE;
    pages.clear();
    readings.clear();
    requestId++;
    draw();
    poll();
  }

  private void poll() {
    handler.removeCallbacks(tick);
    if (!visible || isDestroyed()) return;
    if (busy) {
      handler.postDelayed(tick, 300);
      return;
    }
    busy = true;
    long id = requestId;
    String view = page, source = src, selected = folder, address = addr;
    long cursor = before;
    feed.execute(
        () -> {
          try {
            Uri.Builder statusQuery = uri("state");
            if (!view.equals("Live")) statusQuery.appendQueryParameter("summary", "1");
            List<JSONObject> live = query(statusQuery.build());
            if (live.isEmpty()) throw new IOException("Pocket status unavailable");
            List<JSONObject> list = Collections.emptyList();
            if (view.equals("Saved")) list = query(uri("history").build());
            if (view.equals("Readings")) {
              Uri.Builder u = uri("records").appendQueryParameter("before", Long.toString(cursor));
              if (!selected.isEmpty()) u.appendQueryParameter("folder", selected);
              if (source.equals("GPS") || source.equals("Receiver events")) {
                u.appendQueryParameter("type", "events");
                if (source.equals("GPS")) u.appendQueryParameter("kind", "fix");
              } else if (!source.equals("All")) u.appendQueryParameter("src", source);
              if (!address.isEmpty())
                u.appendQueryParameter("addr", address.toUpperCase(Locale.ROOT));
              list = query(u.build());
            }
            List<JSONObject> data = list;
            runOnUiThread(
                () -> {
                  busy = false;
                  if (!visible) return;
                  if (id != requestId) {
                    poll();
                    return;
                  }
                  boolean recovering = !canRead;
                  canRead = true;
                  state = live.get(0);
                  points.clear();
                  points.addAll(live.subList(1, live.size()));
                  boolean changed = !key(readings).equals(key(data));
                  readings.clear();
                  readings.addAll(data);
                  top();
                  if (recovering) draw();
                  else if (page.equals("Live")) liveUpdate();
                  else if (changed || body.getChildCount() == 0 || !populated) draw();
                  handler.postDelayed(tick, page.equals("Live") ? 900 : 2500);
                });
          } catch (Exception e) {
            runOnUiThread(
                () -> {
                  busy = false;
                  if (!visible) return;
                  if (id != requestId) {
                    poll();
                    return;
                  }
                  canRead = false;
                  state = new JSONObject();
                  points.clear();
                  // Discard stale radar hit targets and buttons, including any held touch.
                  // Saved pages remain available as historical evidence.
                  if (page.equals("Live")) draw();
                  status.setText("Pocket recorder unavailable");
                  info.setText(
                      "Live readings unavailable. Retrying Pocket’s local connection…");
                  control.setEnabled(false);
                  handler.postDelayed(tick, 3500);
                });
          }
        });
  }

  private String key(List<JSONObject> l) {
    StringBuilder b = new StringBuilder();
    for (JSONObject v : l)
      b.append(v.optLong("cursor"))
          .append(v.optString("folder"))
          .append(v.optString("status"))
          .append(v.optString("sha256"))
          .append('|');
    return b.toString();
  }

  private void top() {
    control.setText(
        state.optBoolean("active")
            ? (state.optBoolean("ours") ? "Stop and save" : "Pocket is recording")
            : "Start collection");
    control.setEnabled(canRead && (!state.optBoolean("active") || state.optBoolean("ours")));
    String statusText = canRead ? state.optString("status", "Ready") : "Waiting for Pocket recorder…";
    JSONObject health = state.optJSONObject("health");
    JSONObject device = health == null ? null : health.optJSONObject("Phone");
    if (canRead && state.optBoolean("active") && state.optBoolean("ours") && device != null) {
      statusText += "\n" + device.optString("detail").split("\\n", 2)[0]
          + " · " + device.optString("state");
    }
    station.setEnabled(canRead && state.optBoolean("station_available"));
    station.setText(state.optBoolean("active")?"Station details":
        state.optBoolean("station_configured")?"Start station":"Station setup");
    String delivery=state.optString("station_delivery");
    if (!delivery.isEmpty() && (!state.optBoolean("active") || state.optBoolean("station_running")))
      statusText+="\n"+delivery;
    status.setText(statusText);
    heading.setText(
        page.equals("Live")
            ? "Pocket Sweep"
            : page.equals("Saved") ? "Saved sweeps" : "Receiver readings");
  }

  private boolean populated;
  private LinearLayout list;
  private TextView totals, rootStatus;

  private void filters(boolean raw) {
    LinearLayout row = strip(body);
    for (String s : SOURCES) {
      if (!raw && (s.equals("GPS") || s.equals("Phone Bluetooth") || s.equals("Receiver events")))
        continue;
      button(row, s, () -> change(page, s, folder, ""), s.equals(src));
    }
  }

  private void draw() {
    body.removeAllViews();
    populated = false;
    top();
    if (page.equals("Live")) {
      info.setText("Recent transmitters · stronger signals toward the center");
      recovery = button(body, "Review Wi-Fi recovery", () -> action("wifi-recovery", null), false);
      recovery.setVisibility(View.GONE);
      filters(false);
      totals = text(body, "Waiting for receiver measurements", 17, SignalScope.TEXT);
      radar = new SignalScope(this, this::choosePoint);
      body.addView(
          radar,
          new LinearLayout.LayoutParams(
              -1, px(getResources().getConfiguration().orientation == 2 ? 190 : 275)));
      text(
          body,
          "Rings in dBm · angles arrange points · outlined = verified",
          13,
          SignalScope.MUTED);
      rootStatus = text(body, "", 14, ACCENT);
      button(body, "Receiver health and coverage", this::health, false);
      button(body, "What each receiver measures", () -> action("capabilities", null), false);
      list = column();
      body.addView(list);
      liveUpdate();
    } else if (page.equals("Saved")) {
      info.setText("Sequential survey folders · private until you export");
      if (readings.isEmpty())
        text(body, "Your first Sweep recording will appear here.", 16, SignalScope.MUTED);
      for (JSONObject m : readings) {
        String f = m.optString("folder");
        JSONObject n = m.optJSONObject("counts");
        button(
            body,
            f
                + " · "
                + m.optString("status")
                + "\n"
                + when(m.optLong("started"))
                + (n == null ? "" : " · " + n.optLong("observations") + " observations")
                + (m.optBoolean("powered_guard")
                    ? "\nPlanned save " + when(m.optLong("planned_stop_ms"))
                        + "\nEnded " + when(m.optLong("ended"))
                        + (m.optLong("supervised_ms")>0 ? "\nFirst cycle supervised" : "")
                        + "\n" + m.optString("outcome", "Stop reason unavailable")
                        + (m.has("guard_battery_deci_c") ? " · "
                          + m.optInt("guard_battery_deci_c")/10.0 + "°C at stop check" : "")
                    : ""),
            () -> saved(m),
            false).setMaxLines(Integer.MAX_VALUE);
      }
      populated = true;
    } else {
      info.setText(
          (folder.isEmpty() ? "Pocket’s saved journal" : folder)
              + (addr.isEmpty() ? "" : " · " + addr));
      filters(true);
      text(
          body,
          "All includes radio observations and local Bluetooth events. Select GPS for receiver"
              + " positions.",
          14,
          SignalScope.MUTED);
      button(body, "What each receiver measures", () -> action("capabilities", null), false);
      if (readings.isEmpty())
        text(body, "No saved records in this selection.", 16, SignalScope.MUTED);
      LinearLayout nav = strip(body);
      if (!pages.isEmpty())
        button(
            nav,
            "‹ Newer",
            () -> {
              before = pages.pop();
              requestId++;
              poll();
            },
            false);
      if (readings.size() > 40)
        button(
            nav,
            "Older ›",
            () -> {
              pages.push(before);
              before = readings.get(39).optLong("cursor");
              requestId++;
              poll();
            },
            false);
      for (int i = 0; i < Math.min(40, readings.size()); i++) {
        JSONObject e = readings.get(i), r = presented(e);
        if (r == null) continue;
        String label =
            e.has("src")
                ? e.optString("src") + " · " + pointLabel(r) + wifiLine(r)
                : e.optString("kind") + (r.has("radio_title") ? " · " + pointLabel(r) : "");
        button(
            body,
            when(e.optLong("t"))
                + " · "
                + label
                + (r.has("rssi") ? " · " + r.optInt("rssi") + " dBm" : ""),
            () -> detail(e, r),
            false).setMaxLines(wifi(r) ? Integer.MAX_VALUE : 3);
      }
      populated = true;
    }
  }

  private void liveUpdate() {
    List<JSONObject> visible = new ArrayList<>();
    int signals = 0;
    for (JSONObject o : points)
      if (src.equals("All") || src.equals(o.optString("src"))) {
        visible.add(o);
        if (o.has("rssi")) signals++;
      }
    radar.set(visible);
    totals.setText(canRead
        ? visible.size() + " recent interface identities · " + signals + " with signal strength"
        : "Waiting for receiver measurements");
    if (visible.stream().anyMatch(o -> "LoRa".equals(o.optString("src"))))
      totals.append(
          "\n"
              + "LoRa strength is measured on the last receiving link; the packet origin may be"
              + " farther away.");
    String review = state.optBoolean("active") ? "" : state.optString("recovery_review");
    recovery.setVisibility(review.isEmpty() ? View.GONE : View.VISIBLE);
    if (!review.isEmpty()) info.setText("Native Wi-Fi paused · previous recovery unverified");
    else info.setText("Recent transmitters · stronger signals toward the center");
    rootStatus.setText(state.optBoolean("active") ? state.optString("root") : review);
    if (state.has("managed_wait_s"))
      rootStatus.append("\nManaged window · at least " + state.optLong("managed_wait_s")
          + " s before native eligibility. Android may supply cached results.");
    if (state.optBoolean("active")
        && state.optBoolean("root_requested")
        && !state.optBoolean("report_folder"))
      rootStatus.append(
          "\nNative live feed needs the reports folder. Open Receiver health to link it.");
    // Keep a steady tap target when readings change. Data values update in the existing cells.
    visible.sort(Comparator.comparing(o -> o.optString("src") + o.optString("addr")));
    while (list.getChildCount() > visible.size()) list.removeViewAt(list.getChildCount() - 1);
    for (int i = 0; i < visible.size(); i++) {
      JSONObject o = visible.get(i);
      Button b;
      if (i < list.getChildCount()) b = (Button) list.getChildAt(i);
      else {
        b = button(list, "", () -> {}, false);
        JSONObject[] touched = new JSONObject[1];
        b.setOnTouchListener((v, e) -> {
          if (e.getActionMasked() == MotionEvent.ACTION_DOWN) touched[0] = (JSONObject)v.getTag();
          if (e.getActionMasked() == MotionEvent.ACTION_CANCEL) touched[0] = null;
          return false;
        });
        b.setOnClickListener(v -> {
          JSONObject selected = touched[0] == null ? (JSONObject)v.getTag() : touched[0];
          touched[0] = null;
          if (selected != null) point(selected);
        });
      }
      b.setTag(o);
      b.setText(
          pointLabel(o) + wifiLine(o)
              + "\n"
              + o.optString("src")
              + " · "
              + o.optString("registry_confidence", "unclassified")
              + " · "
              + (o.has("rssi") ? o.optInt("rssi") + " dBm" : "strength unavailable")
              + ("LoRa".equals(o.optString("src"))
                  ? " · receiving link · " + o.optString("path", "unknown path")
                  : "")
              + "\n" + liveEvidence(o));
      b.setMaxLines(Integer.MAX_VALUE);
    }
  }

  // Join the presentation for display only. Navigation and original JSON retain the source row.
  private static JSONObject presented(JSONObject record) {
    JSONObject row = record.optJSONObject("row"), display = record.optJSONObject("presentation");
    if (row == null || display == null) return row;
    try {
      JSONObject result = new JSONObject();
      for (JSONObject fields : new JSONObject[] {row, display}) {
        for (Iterator<String> keys = fields.keys(); keys.hasNext(); ) {
          String key = keys.next();
          result.put(key, fields.get(key));
        }
      }
      return result;
    } catch (JSONException unavailable) {
      return row;
    }
  }

  private static boolean wifi(JSONObject row) {
    return "Android Wi-Fi".equals(row.optString("src")) || "Native Wi-Fi".equals(row.optString("src"));
  }

  private static String wifiLine(JSONObject row) {
    if (!wifi(row)) return "";
    String kind = row.optString("wifi_class", row.optString("class", "Class unavailable").replace('_', ' '));
    String frequency = row.optString("wifi_frequency",
        row.optInt("mhz") > 0 ? row.optInt("mhz") + " MHz" : "Frequency unavailable");
    return "\n" + kind + " · " + frequency + "\n" + row.optString("addr");
  }

  private static String liveEvidence(JSONObject row) {
    String saved = !row.has("saved_frame") ? "Save status unknown"
        : row.optBoolean("saved_frame") ? "Saved" : "Temporary";
    long measured = row.optLong("at"), age = System.currentTimeMillis() - measured;
    String time = measured > 0 && age >= 0 ? age / 1000 + " s ago" : "Time unavailable";
    String median = row.has("window_median") ? " · median " + row.optDouble("window_median")
        + " dBm" + (row.has("window_rssi_samples") ? " · n=" + row.optInt("window_rssi_samples") : "") : "";
    return saved + " · " + time + median + (row.has("window_samples")
        ? " · " + row.optInt("window_samples") + " rows" : "");
  }

  private static String wifiEvidence(JSONObject row) {
    if (!wifi(row)) return "";
    String text = row.optString("wifi_details", row.optString("beacon_details"));
    String timing = row.has("wifi_dwell") ? "\n" + row.optString("wifi_dwell") : "";
    return (text.isEmpty() ? wifiLine(row) : "\n" + text) + timing;
  }

  // Match Pocket's DeviceRecognition.assetLabel even for older same-signer providers.
  static String assetLabel(String name, String rank, boolean changed) {
    if (name == null || changed || "disputed".equals(rank) || "review".equals(rank)) return "";
    name = name.replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").trim();
    if (name.isEmpty()) return "";
    if (name.length() > 120) name = name.substring(0, 120).trim();
    return "verified".equals(rank) ? name : "Possible · " + name;
  }

  private String pointLabel(JSONObject o) {
    if (wifi(o) && !o.optBoolean("wifi_ap",true))
      return o.optString("radio_title","Wi-Fi transmitter · AP role unverified");
    String asset = assetLabel(o.isNull("asset_name") ? "" : o.optString("asset_name"),
        o.optString("registry_confidence"), o.has("enrollment_change"));
    if (!asset.isEmpty()) return asset;
    if (!o.has("enrollment_change") && !"disputed".equals(o.optString("registry_confidence"))
        && !"review".equals(o.optString("registry_confidence")) && !o.optString("label").isEmpty())
      return o.optString("label");
    if (!o.optString("radio_title").isEmpty()) return o.optString("radio_title");
    if (!o.optString("wifi_network").isEmpty()) return o.optString("wifi_network");
    if (broadcast(o)) return com.digitaldropkick.radio.BroadcastFacts.from(o).title();
    for (String k : new String[] {"name", "addr"})
      if (!o.optString(k).isEmpty()) return o.optString(k);
    return "Unnamed identity";
  }

  private void choosePoint(List<JSONObject> hit) {
    if (hit.size() == 1) {
      point(hit.get(0));
      return;
    }
    new AlertDialog.Builder(this)
        .setTitle("Signals at this point")
        .setItems(
            hit.stream()
                .map(o -> pointLabel(o) + " · " + o.optString("addr"))
                .toArray(String[]::new),
            (d, n) -> point(hit.get(n)))
        .show();
  }

  private boolean broadcast(JSONObject o) {
    return o.optJSONObject("interpretation") != null
        || "Bluetooth LE".equals(o.optString("src")) && "advertisement".equals(o.optString("class"));
  }

  private com.digitaldropkick.radio.BroadcastFacts facts(JSONObject o) {
    com.digitaldropkick.radio.BroadcastFacts facts =
        com.digitaldropkick.radio.BroadcastFacts.projection(o.optJSONObject("interpretation"));
    return facts != null ? facts : com.digitaldropkick.radio.BroadcastFacts.from(o);
  }

  private String interpretation(JSONObject o) {
    if (!broadcast(o)) return "";
    com.digitaldropkick.radio.BroadcastFacts facts = facts(o);
    return "\nWhy this label?\n"+facts.explain()+"\nWhat would confirm it?\n"+facts.confirm()
        +("Bluetooth LE".equals(o.optString("src"))
            ? "\nThe same address can advertise several formats." : "");
  }

  private void point(JSONObject o) {
    if (!canRead) return;
    boolean wifi = wifi(o), ap = wifi && o.optBoolean("wifi_ap", true);
    String point = o.optString("src") + " · " + o.optString("addr") + "\n" + when(o.optLong("at"))
        + (o.has("rssi") ? " · " + o.optInt("rssi") + " dBm" : "") + "\n" + liveEvidence(o);
    if (o.has("saved_frame") && !o.optBoolean("saved_frame")) {
      alert(pointLabel(o), "Temporary · no saved copy confirmed\n" + point
          + wifiEvidence(o) + interpretation(o));
      return;
    }
    Map<String, Runnable> actions = new LinkedHashMap<>();
    actions.put("Raw observation", () -> action("raw", o));
    if (o.has("rssi") && (!wifi || ap)
            && java.util.Arrays.asList("advertisement","platform_update","beacon","classic_response")
                .contains(o.optString("class")))
      actions.put("Signal trend and range", () -> action("signal-trend", o));
    if (wifi && ap) actions.put("Who was connected? · AP reports", () -> action("ap-clients", o));
    if (wifi) actions.put("Wi-Fi evidence",
        () -> alert(pointLabel(o), liveEvidence(o) + wifiEvidence(o)));
    if (broadcast(o)) {
      actions.put("Why this label?", () -> alert(pointLabel(o), point + "\n" + facts(o).explain()));
      actions.put("What would confirm it?", () -> alert(pointLabel(o), facts(o).confirm()));
    }
    actions.put("All readings for this transmitter",
        () -> change("Readings", o.optString("src"), "", o.optString("addr")));
    actions.put("Explain the original fields", () -> action("fields", o));
    if (!wifi || ap) {
      actions.put("Enroll exact interface", () -> action("enroll", o));
      actions.put("Add to site baseline", () -> action("baseline", o));
    }
    if (ap) actions.put("Analyze BSSID history", () -> analyze(o, ""));
    String[] choices = actions.keySet().toArray(new String[0]);
    TextView heading = new TextView(this);
    heading.setText(pointLabel(o) + "\n" + point);
    heading.setTextIsSelectable(true);
    heading.setPadding(px(16), px(12), px(16), px(4));
    new AlertDialog.Builder(this).setCustomTitle(heading)
        .setItems(choices, (d, n) -> actions.get(choices[n]).run()).show();
  }

  private void analyze(JSONObject row, String survey) {
    startActivity(new Intent(this, BeaconActivity.class)
        .putExtra("folder", survey)
        .putExtra("address", row.optString("addr"))
        .putExtra("source", row.optString("src"))
        .putExtra("key", row.optString("key"))
        .putExtra("session", row.optString("session"))
        .putExtra("ref", row.optString("raw_ref")));
  }

  private void detail(JSONObject env, JSONObject row) {
    try {
      JSONObject original = new JSONObject(env,
          new String[] {"cursor","src","k","sid","identity","kind","t","row"});
      AlertDialog.Builder b =
          new AlertDialog.Builder(this)
              .setTitle(
                  env.optString("src", env.optString("kind")) + " · " + when(env.optLong("t")))
              .setMessage("Saved reading · " + pointLabel(row) + wifiEvidence(row)
                  + interpretation(row) + "\n\n" + original.toString(2))
              .setNegativeButton("Close", null);
      if (wifi(row) && row.optBoolean("wifi_ap", true))
        b.setNeutralButton("Analyze BSSID history", (d,w)->analyze(row, folder));
      if (env.has("src")) b.setPositiveButton("Field meanings", (d, w) -> action("fields", row));
      b.show();
    } catch (JSONException e) {
      alert("Reading", e.getMessage());
    }
  }

  private void health() {
    StringBuilder details = new StringBuilder();
    details
        .append(state.optString("root"))
        .append("\n")
        .append(state.optString("usb"))
        .append("\n")
        .append(state.optString("gps"));
    if (state.has("pass_timing")) details.append("\n\n").append(state.optString("pass_timing"));
    JSONObject h = state.optJSONObject("health");
    if (h != null)
      for (Iterator<String> it = h.keys(); it.hasNext(); ) {
        String k = it.next();
        JSONObject r = h.optJSONObject(k);
        if (r != null)
          details
              .append("\n\n")
              .append(k)
              .append(" · ")
              .append(r.optString("state", "No status"))
              .append("\n")
              .append(r.optString("detail"));
      }
    details
        .append("\n\nProjection ")
        .append(state.optLong("sequence"))
        .append(" · pending rows ")
        .append(state.optLong("backlog"));
    new AlertDialog.Builder(this)
        .setTitle("Receiver health")
        .setMessage(details)
        .setPositiveButton("Done", null)
        .setNegativeButton("Report folder", (d, w) -> action("integration", null))
        .setNeutralButton(
            "Original status",
            (d, w) -> {
              try {
                alert("Status fields", state.toString(2));
              } catch (JSONException ignored) {
              }
            })
        .show();
  }

  private void saved(JSONObject m) {
    String f = m.optString("folder");
    boolean saved = m.has("sha256");
    String[] items =
        saved
            ? new String[] {
              "View full beacon capture",
              "Browse readings",
              "Export complete ZIP",
              "Coverage and integrity",
              "Export a saved run by source",
              "Rebuild from originals"
            }
            : new String[] {"Browse readings", "Coverage and integrity", "Retry save"};
    new AlertDialog.Builder(this)
        .setTitle(f)
        .setItems(
            items,
            (d, n) -> {
              if (saved && n == 0) {
                startActivity(new Intent(this, BeaconActivity.class)
                    .putExtra("folder", f).putExtra("sha256", m.optString("sha256")));
                return;
              }
              if (n == (saved ? 1 : 0)) {
                change("Readings", "All", f, "");
                return;
              }
              if (saved && n == 2) {
                pendingFile = f;
                pendingSha = m.optString("sha256");
                startActivityForResult(
                    new Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .setType("application/zip")
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .putExtra(Intent.EXTRA_TITLE, f + ".zip"),
                    42);
                return;
              }
              if (n == (saved ? 3 : 1)) {
                try {
                  alert("Survey evidence", m.toString(2));
                } catch (JSONException ignored) {
                }
                return;
              }
              folder = f;
              action(saved && n == 4 ? "run-export" : "rebuild", null);
            })
        .show();
  }

  @Override
  public void onActivityResult(int req, int result, Intent data) {
    super.onActivityResult(req, result, data);
    if (req != 42 || result != RESULT_OK || data == null || data.getData() == null) return;
    String name = pendingFile, expected = pendingSha;
    Uri dest = data.getData();
    files.execute(
        () -> {
          boolean sourceChecked=false;
          try {
            if(!expected.matches("[0-9a-f]{64}"))throw new IOException();
            MessageDigest hash=MessageDigest.getInstance("SHA-256");
            try (InputStream in =
                     getContentResolver().openInputStream(uri("archive").appendPath(name).build());
                 OutputStream out = getContentResolver().openOutputStream(dest, "wt")) {
              if(in==null||out==null)throw new IOException();
              byte[] buf=new byte[65536];
              int n;
              while((n=in.read(buf))!=-1){hash.update(buf,0,n);out.write(buf,0,n);}
            }
            if(!hex(hash.digest()).equals(expected))throw new IOException();
            sourceChecked=true;
            // Some document providers expose the previous size briefly after close. Never
            // rewrite the destination on verification failure. Reopen the same URI read-only.
            for(int delay:new int[]{0,300,1200}){
              if(delay>0)Thread.sleep(delay);
              hash.reset();
              try(InputStream file=getContentResolver().openInputStream(dest)){
                if(file==null)continue;
                byte[] buf=new byte[65536];
                int n;
                while((n=file.read(buf))!=-1)hash.update(buf,0,n);
                if(!hex(hash.digest()).equals(expected))continue;
              }catch(IOException|SecurityException retry){continue;}
              runOnUiThread(()->alert("Export verified",name+" · SHA-256\n"+expected));
              return;
            }
            runOnUiThread(()->alert("Copy unconfirmed",
                name+" · protected source verified. The destination could not be verified after three reads. "
                +"Keep both files. Check the exported ZIP independently before importing.\nExpected SHA-256\n"+expected));
          }catch(Exception problem){
            boolean originalConfirmed=sourceChecked;
            runOnUiThread(()->alert(originalConfirmed?"Copy unconfirmed":"Export incomplete",
              name+" · "+(originalConfirmed?"Destination readback interrupted.":"Could not finish a verified write.")
              +" The protected survey is still available. Preserve any destination file and retry to a new local file."));
          }
        });
  }

  private static String hex(byte[] bytes) {
    StringBuilder value=new StringBuilder();
    for(byte b:bytes)value.append(String.format(Locale.ROOT,"%02x",b&255));
    return value.toString();
  }

  private String when(long t) {
    return t <= 0
        ? "Time unavailable"
        : DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(new Date(t));
  }

  private void alert(String t, String m) {
    if (!isFinishing() && !isDestroyed())
      new AlertDialog.Builder(this)
          .setTitle(t)
          .setMessage(m)
          .setPositiveButton("Done", null)
          .show();
  }

  @Override
  public void onBackPressed() {
    if (!page.equals("Live") || !src.equals("All")) change("Live", "All", "", "");
    else super.onBackPressed();
  }
}
