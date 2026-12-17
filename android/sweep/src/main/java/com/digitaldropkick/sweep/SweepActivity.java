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
  private Button control;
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
    button(pageView, "LoRa survey", () -> {
      if (state.optBoolean("lora_quick_start")) action("lora", null);
      else if (!canRead) alert("Recorder access", "Waiting for DD Pocket. Check that both apps are installed with the same owner certificate.");
      else alert("Update DD Pocket", "LoRa quick start requires DD Pocket RC4.30 or later.");
    }, false);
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
            List<JSONObject> live = query(uri("state").build());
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
                  canRead = true;
                  state = live.get(0);
                  points.clear();
                  points.addAll(live.subList(1, live.size()));
                  boolean changed = !key(readings).equals(key(data));
                  readings.clear();
                  readings.addAll(data);
                  top();
                  if (page.equals("Live")) liveUpdate();
                  else if (changed || body.getChildCount() == 0 || !populated) draw();
                  handler.postDelayed(tick, page.equals("Live") ? 900 : 2500);
                });
          } catch (Exception e) {
            runOnUiThread(
                () -> {
                  busy = false;
                  if (!visible) return;
                  canRead = false;
                  status.setText("Pocket recorder unavailable");
                  info.setText(
                      "Install both owner-signed apps. Pocket RC4.29 provides the shared local"
                          + " journal.");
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
    status.setText(state.optString("status", "Ready"));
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
                + (n == null ? "" : " · " + n.optLong("observations") + " observations"),
            () -> saved(m),
            false);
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
        JSONObject e = readings.get(i), r = e.optJSONObject("row");
        if (r == null) continue;
        String label =
            e.has("src")
                ? e.optString("src") + " · " + r.optString("name", r.optString("addr"))
                : e.optString("kind");
        button(
            body,
            when(e.optLong("t"))
                + " · "
                + label
                + (r.has("rssi") ? " · " + r.optInt("rssi") + " dBm" : ""),
            () -> detail(e, r),
            false);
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
    totals.setText(
        visible.size() + " recent interface identities · " + signals + " with signal strength");
    if (visible.stream().anyMatch(o -> "LoRa".equals(o.optString("src"))))
      totals.append(
          "\n"
              + "LoRa strength is measured on the last receiving link; the packet origin may be"
              + " farther away.");
    rootStatus.setText(state.optBoolean("active") ? state.optString("root") : "");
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
      else b = button(list, "", () -> {}, false);
      b.setText(
          pointLabel(o)
              + "\n"
              + o.optString("src")
              + " · "
              + o.optString("registry_confidence", "unclassified")
              + " · "
              + (o.has("rssi") ? o.optInt("rssi") + " dBm" : "strength unavailable")
              + ("LoRa".equals(o.optString("src"))
                  ? " · receiving link · " + o.optString("path", "unknown path")
                  : ""));
      b.setOnClickListener(v -> point(o));
    }
  }

  private String pointLabel(JSONObject o) {
    for (String k : new String[] {"asset_name", "label", "name", "addr"})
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

  private void point(JSONObject o) {
    boolean wifi = o.optString("src").endsWith("Wi-Fi");
    java.util.List<String> actions = new java.util.ArrayList<>(java.util.Arrays.asList(
            o.optString("src") + " · " + o.optString("addr") + "\n" + when(o.optLong("at"))
                + (o.has("beacon_details") ? "\n" + o.optString("beacon_details") : ""),
            "All readings for this transmitter", "Explain the original fields", "Enroll exact interface", "Add to site baseline"));
    if (wifi) actions.add("Analyze BSSID history");
    new AlertDialog.Builder(this)
        .setTitle(pointLabel(o))
        .setItems(
            actions.toArray(new String[0]),
            (d, n) -> {
              if (n == 0 || n == 2) action("fields", o);
              if (n == 1) change("Readings", o.optString("src"), "", o.optString("addr"));
              if (n == 3) action("enroll", o);
              if (n == 4) action("baseline", o);
              if (n == 5) analyze(o, "");
            })
        .show();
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
      AlertDialog.Builder b =
          new AlertDialog.Builder(this)
              .setTitle(
                  env.optString("src", env.optString("kind")) + " · " + when(env.optLong("t")))
              .setMessage(env.toString(2))
              .setNegativeButton("Close", null);
      if (row.optString("src").endsWith("Wi-Fi"))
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
              action("rebuild", null);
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
          try {
            try (InputStream in =
                    getContentResolver().openInputStream(uri("archive").appendPath(name).build());
                OutputStream out = getContentResolver().openOutputStream(dest, "wt")) {
              if (in == null || out == null)
                throw new IOException("Could not open the selected document");
              byte[] buf = new byte[65536];
              int n;
              while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            }
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream verify = getContentResolver().openInputStream(dest)) {
              if (verify == null) throw new IOException("Could not reopen saved file");
              byte[] buf = new byte[65536];
              int n;
              while ((n = verify.read(buf)) != -1) md.update(buf, 0, n);
            }
            StringBuilder sha = new StringBuilder();
            for (byte b : md.digest()) sha.append(String.format(Locale.ROOT, "%02x", b & 255));
            if (!sha.toString().equals(expected))
              throw new IOException("Saved ZIP failed SHA-256 verification");
            runOnUiThread(() -> alert("Export verified", name + " · SHA-256\n" + expected));
          } catch (Exception e) {
            runOnUiThread(
                () ->
                    alert(
                        "Export incomplete",
                        e.getMessage() + ". The protected survey is available for retry."));
          }
        });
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
