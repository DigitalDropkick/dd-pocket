package com.digitaldropkick.sweep;

import android.app.*;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/** Local, read-only browser for the recorder's same-signer journal and sealed archive. */
public final class BeaconActivity extends Activity {
  private static final int BG = 0xff0b151c, PANEL = 0xff19303b, ACCENT = 0xff70e2ca;
  private static final String NATIVE = "Native Wi-Fi";
  private final ExecutorService io = Executors.newSingleThreadExecutor();
  private final Deque<Long> previous = new ArrayDeque<>();
  private final List<JSONObject> rows = new ArrayList<>();
  private LinearLayout body, bar, controls;
  private ScrollView scroll;
  private TextView heading, note;
  private String folder, filter, source, key, sid, ref, expected;
  private String keyAddress;
  private long before = Long.MAX_VALUE;
  private int generation, frameNumber, rowNumber;
  private volatile BeaconCapture capture;
  private volatile boolean closed;
  private boolean frames;
  private boolean recovered;
  private int[] matches;
  private String archiveNote = "";

  private int px(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

  private LinearLayout column() {
    LinearLayout box = new LinearLayout(this);
    box.setOrientation(LinearLayout.VERTICAL);
    return box;
  }

  private TextView line(LinearLayout box, String value, int size, int color) {
    TextView t = new TextView(this);
    t.setTextSize(size);
    t.setTextColor(color);
    t.setText(value);
    t.setPadding(px(6), px(5), px(6), px(5));
    box.addView(t);
    return t;
  }

  private LinearLayout strip(LinearLayout parent) {
    HorizontalScrollView hsv = new HorizontalScrollView(this);
    LinearLayout row = new LinearLayout(this);
    hsv.addView(row);
    parent.addView(hsv);
    return row;
  }

  private Button button(LinearLayout parent, String title, Runnable action) {
    Button b = new Button(this);
    b.setText(title);
    b.setTextSize(14);
    b.setTextColor(ACCENT);
    b.setAllCaps(false);
    b.setMinWidth(0);
    b.setMinimumWidth(0);
    b.setMinHeight(px(46));
    b.setPadding(px(11), 0, px(11), 0);
    GradientDrawable background = new GradientDrawable();
    background.setColor(PANEL);
    background.setCornerRadius(px(8));
    b.setBackground(background);
    LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
    layout.setMargins(px(2), px(2), px(2), px(2));
    parent.addView(b, layout);
    b.setOnClickListener(v -> action.run());
    return b;
  }

  private void section(String title, String value, boolean code) {
    line(body, title, 16, ACCENT).setTypeface(Typeface.DEFAULT_BOLD);
    TextView t = line(body, value, code ? 12 : 15, SignalScope.TEXT);
    if (code) t.setTypeface(Typeface.MONOSPACE);
    t.setTextIsSelectable(true);
  }

  @Override public void onCreate(Bundle saved) {
    super.onCreate(saved);
    Intent i = getIntent();
    folder = extra(i, "folder");
    filter = extra(i, "address");
    keyAddress = filter;
    source = extra(i, "source");
    key = extra(i, "key");
    sid = extra(i, "session");
    ref = extra(i, "ref");
    expected = extra(i, "sha256");
    LinearLayout root = column();
    root.setPadding(px(10), px(8), px(10), px(5));
    root.setBackgroundColor(BG);
    getWindow().setStatusBarColor(BG);
    getWindow().setNavigationBarColor(BG);
    setContentView(root);
    heading = line(root, "", 21, SignalScope.TEXT);
    heading.setTypeface(Typeface.DEFAULT_BOLD);
    bar = strip(root);
    note = line(root, "", 14, SignalScope.MUTED);
    controls = strip(root);
    scroll = new ScrollView(this);
    body = column();
    scroll.addView(body);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    if (saved != null) {
      frameNumber = saved.getInt("frame", 0);
      rowNumber = saved.getInt("row", 0);
      before = saved.getLong("before", Long.MAX_VALUE);
      for (long cursor : saved.getLongArray("previous")) previous.addLast(cursor);
    }
    boolean preferFrames = !folder.isEmpty() && (filter.isEmpty() || ref.contains(".beacons.pcap@"));
    if (folder.isEmpty() && source.equals(NATIVE) && !key.isEmpty()
        && (saved == null || saved.getBoolean("frames"))) resolveSurvey();
    else if (saved != null ? saved.getBoolean("frames") : preferFrames) archive(saved == null);
    else journal();
  }

  private static String extra(Intent i, String name) {
    String value = i.getStringExtra(name);
    return value == null ? "" : value;
  }

  @Override protected void onSaveInstanceState(Bundle b) {
    super.onSaveInstanceState(b);
    b.putBoolean("frames", frames);
    b.putInt("frame", frameNumber);
    b.putInt("row", rowNumber);
    b.putLong("before", before);
    b.putLongArray("previous", previous.stream().mapToLong(Long::longValue).toArray());
  }

  @Override protected void onDestroy() {
    closed = true;
    io.shutdownNow();
    closeCapture();
    super.onDestroy();
  }

  private void closeCapture() {
    BeaconCapture current = capture;
    if (current != null) try { current.close(); } catch (IOException ignored) {}
  }

  private Uri.Builder uri(String path) {
    return new Uri.Builder().scheme("content").authority(BuildConfig.POCKET + ".sweep").appendPath(path);
  }

  private void view(boolean showFrames, String title) {
    frames = showFrames;
    controls.removeAllViews();
    body.removeAllViews();
    scroll.scrollTo(0, 0);
    heading.setText(title);
    note.setText("");
    bar.removeAllViews();
    button(bar, "‹ Back", this::finish);
    if (frames) button(bar, "Journal", this::journal);
    else if (!folder.isEmpty()) button(bar, "Full capture", () -> archive(false));
    if (!showFrames && !key.isEmpty()) button(bar, "Pocket history report", this::report);
  }

  private void report() {
    try {
      startActivity(new Intent().setClassName(BuildConfig.POCKET, "com.digitaldropkick.pocket.SweepAction")
          .putExtra("operation", "bssid-history").putExtra("src", source).putExtra("key", key));
    } catch (RuntimeException unavailable) {
      note.setText("Open Pocket to check access to the history report.");
    }
  }

  private String digest() throws Exception {
    if (!expected.isEmpty()) return expected;
    try (Cursor c = getContentResolver().query(uri("history").build(), null, null, null, null)) {
      while (c != null && c.moveToNext()) {
        JSONObject m = new JSONObject(c.getString(0));
        if (folder.equals(m.optString("folder"))) return m.optString("sha256");
      }
    }
    return "";
  }

  // Live and unfiltered Readings carry no folder. Match the saved observation key inside
  // the survey's ownership boundary, never infer a capture from the AP address or timestamp.
  private void resolveSurvey() {
    int request = ++generation;
    view(true, "Locating original beacon");
    note.setText("Checking saved survey membership…");
    io.execute(() -> {
      try (Cursor list = getContentResolver().query(uri("history").build(), null, null, null, null)) {
        while (!closed && list != null && list.moveToNext()) {
          JSONObject meta = new JSONObject(list.getString(0));
          if (!meta.has("sha256")) continue;
          String candidate = meta.getString("folder");
          Uri query = uri("records").appendQueryParameter("folder", candidate)
              .appendQueryParameter("src", NATIVE).appendQueryParameter("k", key).build();
          try (Cursor c = getContentResolver().query(query, null, null, null, null)) {
            if (c == null || !c.moveToFirst()) continue;
            JSONObject env = new JSONObject(c.getString(0)), row = env.getJSONObject("row");
            if (!key.equals(env.getString("k")) || !filter.equalsIgnoreCase(row.getString("addr"))
                || !row.optString("raw_ref").contains(".beacons.pcap@")) continue;
            runOnUiThread(() -> {
              if (closed || request != generation) return;
              folder = candidate;
              sid = env.optString("sid");
              ref = row.optString("raw_ref");
              expected = meta.optString("sha256");
              archive(true);
            });
            return;
          }
        }
      } catch (Exception unavailable) {
        // The journal and the recorder's Termux report are independent of the ZIP.
      }
      runOnUiThread(() -> {
        if (closed || request != generation) return;
        archiveNote = "No matching frame in a sealed Sweep survey. Check Pocket history report for other sources.";
        journal();
      });
    });
  }

  // Recovery is an optional local supplement. Never change or silently replace a sealed ZIP.
  private void recoverMissing(String parent) throws IOException {
    File dir = new File(getNoBackupFilesDir(), "recovered");
    File[] copies = dir.listFiles((d, name) -> name.matches(parent + "[.][0-9a-f]{64}[.]zip"));
    if (copies == null || copies.length == 0) return;
    if (copies.length != 1) throw new IOException("More than one recovery copy. Check originals.");
    File copy = copies[0];
    try (InputStream input = new FileInputStream(copy)) {
      BeaconCapture supplement = BeaconCapture.open(input, copy.getName().substring(65, 129), getCacheDir());
      closeCapture();
      capture = supplement;
      recovered = true;
    }
  }

  private void archive(boolean locate) {
    int request = ++generation;
    view(true, "Full beacon capture");
    note.setText("Verifying " + folder + " and indexing saved frames…");
    io.execute(() -> {
      try {
        if (capture == null) {
          String sha = digest();
          if (!sha.matches("[0-9a-fA-F]{64}")) throw new IOException("No sealed ZIP yet.");
          Uri u = uri("archive").appendPath(folder).build();
          try (InputStream input = getContentResolver().openInputStream(u)) {
            if (input == null) throw new IOException("Saved archive unavailable.");
            capture = BeaconCapture.open(input, sha, getCacheDir());
          }
          if (capture.parts.isEmpty() && !closed) recoverMissing(sha);
          if (closed) { closeCapture(); return; }
        }
        int index = locate && !ref.isEmpty() ? capture.find(sid, ref) : frameNumber;
        if (index >= 0 && index < capture.count && locate && !filter.isEmpty()
            && !filter.equalsIgnoreCase(capture.frame(index).address))
          throw new IOException("Original BSSID does not match the saved reading.");
        int[] selection = locate && !filter.isEmpty() && index >= 0 && index < capture.count
            ? capture.matching(index) : null;
        runOnUiThread(() -> {
          if (closed || request != generation) return;
          if (capture.count == 0 || index < 0) {
            archiveNote = index < 0 ? "The selected original frame was not found."
                : capture.parts.isEmpty() ? "No original beacon PCAP in this ZIP."
                : "No readable broadcast beacons. " + capture.firstIssue;
            journal();
          } else {
            matches = selection;
            showFrame(Math.min(index, capture.count - 1));
          }
        });
      } catch (Exception failure) {
        runOnUiThread(() -> {
          if (closed || request != generation) return;
          archiveNote = "Original unavailable · " + failure.getMessage();
          journal();
        });
      }
    });
  }

  private void showFrame(int index) {
    int request = ++generation;
    frameNumber = index;
    io.execute(() -> {
      try {
        BeaconFrame f = capture.frame(index);
        runOnUiThread(() -> {
          if (closed || request != generation) return;
          int pos = matches == null ? index : Arrays.binarySearch(matches, index);
          int size = matches == null ? capture.count : matches.length;
          view(true, "Beacon " + (pos + 1) + " of " + size + (matches == null ? "" : " · this BSSID"));
          note.setText(folder + (recovered ? " · verified recovery copy · " : " · ZIP verified · ")
              + capture.parts.size() + " PCAP files"
              + (capture.excluded == 0 ? "" : " · " + capture.excluded + " non-beacon or invalid")
              + (capture.issues == 0 ? "" : "\n" + capture.issues + " file issues · " + capture.firstIssue));
          if (pos > 0) button(controls, "‹ Previous", () -> showFrame(at(pos - 1)));
          if (pos + 1 < size) button(controls, "Next ›", () -> showFrame(at(pos + 1)));
          button(controls, "Jump", this::jump);
          if (matches == null) button(controls, "Channels", this::channels);
          button(bar, matches == null ? "This BSSID" : "All beacons", () -> {
            matches = matches == null ? capture.matching(index) : null;
            showFrame(index);
          });
          if (!key.isEmpty() && f.address.equalsIgnoreCase(keyAddress))
            button(bar, "Pocket history report", this::report);
          section(f.title, f.details, false);
          section("Information elements", f.elements, true);
          section("Original bytes · hex and ASCII", f.dump, true);
        });
      } catch (IOException failure) {
        runOnUiThread(() -> {
          if (!closed && request == generation) note.setText("Cannot read frame. Reopen the survey.");
        });
      }
    });
  }

  private int at(int position) { return matches == null ? position : matches[position]; }

  private void channels() {
    List<BeaconCapture.Part> files = new ArrayList<>();
    List<String> names = new ArrayList<>();
    for (BeaconCapture.Part p : capture.parts) if (p.count > 0) {
      files.add(p);
      names.add(p.file.substring(0, 4) + " MHz · " + p.count + " frames · #" + (p.first + 1));
    }
    new AlertDialog.Builder(this).setTitle("Jump to first frame")
        .setItems(names.toArray(new String[0]), (d, n) -> showFrame(files.get(n).first)).show();
  }

  private void jump() {
    EditText entry = new EditText(this);
    entry.setInputType(InputType.TYPE_CLASS_NUMBER);
    int size = matches == null ? capture.count : matches.length;
    entry.setHint("1 – " + size);
    AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Go to beacon")
        .setView(entry).setNegativeButton("Cancel", null).setPositiveButton("Go", null).show();
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
      try {
        int n = Integer.parseInt(entry.getText().toString());
        if (n > 0 && n <= size) { dialog.dismiss(); showFrame(at(n - 1)); return; }
      } catch (NumberFormatException ignored) {}
      entry.setError("Enter a frame number from 1 to " + size);
    });
  }

  private void journal() {
    int request = ++generation;
    view(false, filter.isEmpty() ? "Beacon journal" : "BSSID history");
    String target = filter.isEmpty() ? folder : filter;
    note.setText("Loading " + target + "…");
    Uri.Builder u = uri("records").appendQueryParameter("src", NATIVE)
        .appendQueryParameter("before", Long.toString(before));
    if (!filter.isEmpty()) u.appendQueryParameter("addr", filter.toUpperCase(Locale.ROOT));
    else u.appendQueryParameter("folder", folder);
    Uri query = u.build();
    io.execute(() -> {
      List<JSONObject> data = new ArrayList<>();
      try (Cursor c = getContentResolver().query(query, null, null, null, null)) {
        if (c == null) throw new IOException();
        while (c.moveToNext()) data.add(new JSONObject(c.getString(0)));
      } catch (Exception unavailable) {
        runOnUiThread(() -> {
          if (!closed && request == generation) note.setText("Journal unavailable. Reopen Pocket and retry.");
        });
        return;
      }
      runOnUiThread(() -> {
        if (closed || request != generation) return;
        rows.clear();
        rows.addAll(data);
        renderJournal(target);
      });
    });
  }

  private void renderJournal(String target) {
    int count = Math.min(40, rows.size());
    controls.removeAllViews();
    body.removeAllViews();
    scroll.scrollTo(0, 0);
    note.setText((archiveNote.isEmpty() ? "" : archiveNote + "\n") + target
        + (filter.isEmpty() ? " · saved journal" : " · all native Wi-Fi sessions"));
    if (count == 0) {
      line(body, "No native beacon readings in this selection. Android Wi-Fi scans do not contain raw beacon frames."
          + (key.isEmpty() ? "" : " Use Pocket history report for other retained sources."),
          16, SignalScope.TEXT);
      return;
    }
    rowNumber = Math.min(rowNumber, count - 1);
    if (rowNumber > 0 || !previous.isEmpty()) button(controls, "‹ Newer", () -> {
      if (rowNumber > 0) { rowNumber--; renderJournal(target); }
      else { before = previous.pop(); rowNumber = 39; journal(); }
    });
    if (rowNumber + 1 < count || rows.size() > 40) button(controls, "Older ›", () -> {
      if (rowNumber + 1 < count) { rowNumber++; renderJournal(target); }
      else { previous.push(before); before = rows.get(39).optLong("cursor"); rowNumber = 0; journal(); }
    });
    button(controls, "Choose reading", () -> {
      String[] labels = new String[count];
      for (int n = 0; n < count; n++) {
        JSONObject r = rows.get(n).optJSONObject("row");
        labels[n] = "#" + (previous.size() * 40 + n + 1) + "  " + r.optString("addr") + "  "
            + r.optString("mhz") + " MHz";
      }
      new AlertDialog.Builder(this).setItems(labels, (d, n) -> {
        rowNumber = n;
        renderJournal(target);
      }).show();
    });
    JSONObject env = rows.get(rowNumber), row = env.optJSONObject("row");
    if (row == null) return;
    if (filter.isEmpty()) {
      source = NATIVE;
      key = row.optString("key", env.optString("k"));
      keyAddress = row.optString("addr");
      viewReportButton();
    }
    section("Reading " + (previous.size() * 40 + rowNumber + 1) + " · " + row.optString("addr"),
        java.time.Instant.ofEpochMilli(env.optLong("t")).toString() + " · " + row.optString("mhz") + " MHz"
        + (row.has("rssi") ? " · " + row.optString("rssi") + " dBm" : ""), false);
    if (row.optString("raw_ref").contains(".beacons.pcap@")) {
      button(body, "Open this original frame", () -> {
        if (!filter.isEmpty()) {
          startActivity(new Intent(this, BeaconActivity.class).putExtra("source", NATIVE)
              .putExtra("key", env.optString("k")).putExtra("address", row.optString("addr")));
          return;
        }
        sid = env.optString("sid");
        ref = row.optString("raw_ref");
        archive(true);
      });
    }
    try {
      section("Complete saved record", env.toString(2), true);
    } catch (JSONException invalid) {
      section("Complete saved record", env.toString(), true);
    }
  }

  private void viewReportButton() {
    if (bar.getChildCount() == 2 && !key.isEmpty()) button(bar, "Pocket history report", this::report);
  }
}
