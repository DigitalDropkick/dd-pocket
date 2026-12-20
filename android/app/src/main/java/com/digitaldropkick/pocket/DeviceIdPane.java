package com.digitaldropkick.pocket;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import org.json.JSONObject;

/** Current identities on the existing monitoring activity. Navigating tabs keeps its receivers. */
final class DeviceIdPane extends LinearLayout {
  private static final int PAGE_SIZE = 5;
  private final Activity owner;
  private final PocketUi ui;
  private final RfLedger ledger;
  private final Executor worker;
  private final Consumer<JSONObject> details, compare, find;
  private final LinearLayout list, pager;
  private final TextView status, heading, paging;
  private final EnumMap<DeviceRecognition.Group, TextView> counters =
      new EnumMap<>(DeviceRecognition.Group.class);
  private final Button mine, previous, next;
  private boolean mineOnly;
  private DeviceRecognition.Group selected = DeviceRecognition.Group.VERIFIED;
  private int page;
  private EnvironmentState state;
  private DeviceRecognition data;
  private final List<CardView> slots = new ArrayList<>();

  DeviceIdPane(
      Activity owner,
      PocketUi ui,
      RfLedger ledger,
      Executor worker,
      Consumer<JSONObject> details,
      Consumer<JSONObject> compare,
      Consumer<JSONObject> find,
      Runnable chooseAsset,
      Runnable guided,
      Runnable receivers) {
    super(owner);
    this.owner = owner;
    this.ledger = ledger;
    this.worker = worker;
    this.ui = ui;
    this.details = details;
    this.compare = compare;
    this.find = find;
    setOrientation(VERTICAL);
    ui.gap(this, 8);
    ui.button(this, "Find enrolled equipment", true, chooseAsset);
    ui.button(this, "Operator context", false, () -> OperatorContextActivity.open(owner));
    LinearLayout band = ui.row();
    addView(band);
    for (DeviceRecognition.Group g : DeviceRecognition.Group.values()) {
      TextView button = ui.text("", 15, g.ink, true);
      button.setGravity(Gravity.CENTER);
      button.setMinimumHeight(ui.dp(72));
      counters.put(g, button);
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
      lp.setMargins(ui.dp(2), 0, ui.dp(2), 0);
      band.addView(button, lp);
      button.setOnClickListener(
          v -> {
            selected = g;
            mineOnly = false;
            page = 0;
            drawCards();
          });
      button.setFocusable(true);
    }
    status = ui.info(this, "Waiting for a receiver update…");
    heading = ui.text("", 19, PocketUi.INK, true);
    heading.setAccessibilityHeading(true);
    ui.pad(heading, 0, 10, 0, 3);
    addView(heading);
    mine =
        ui.action(
            "My devices only",
            false,
            () -> {
              mineOnly = !mineOnly;
              page = 0;
              drawCards();
            });
    addView(mine);
    list = ui.column();
    addView(list);
    pager = ui.row();
    addView(pager);
    previous =
        ui.action(
            "Previous",
            false,
            () -> {
              if (page > 0) page--;
              drawCards();
            });
    pager.addView(previous);
    paging = ui.text("", 14, PocketUi.MUTED, false);
    paging.setGravity(Gravity.CENTER);
    pager.addView(paging, new LayoutParams(0, -2, 1));
    next =
        ui.action(
            "Next",
            false,
            () -> {
              page++;
              drawCards();
            });
    pager.addView(next);
    ui.gap(this, 8);
    ui.pair(this, "Guided BLE comparison", guided, "Receiver controls", receivers);
    ui.button(
        this,
        "Shared advertisement formats",
        false,
        () -> {
          if (data == null) {
            RegistryForms.error(owner, "Wait for a receiver update.");
            return;
          }
          List<String> lines = new ArrayList<>();
          for (Map.Entry<String, Integer> e : data.publicClues.entrySet())
            lines.add(e.getKey() + " · " + e.getValue() + " distinct advertising identities");
          String counts =
              lines.isEmpty()
                  ? "No current public company and format clues."
                  : String.join("\n\n", lines);
          new AlertDialog.Builder(owner)
              .setTitle("Shared advertisement formats")
              .setMessage(
                  counts
                      + "\n\nThese are public protocol clues. Each address retains its own record.")
              .setPositiveButton("Done", null)
              .show();
        });
    drawCards();
  }

  void restore(Bundle b) {
    for (DeviceRecognition.Group g : DeviceRecognition.Group.values())
      if (g.name().equals(b.getString("id.group"))) selected = g;
    page = Math.max(0, b.getInt("id.page"));
    mineOnly = b.getBoolean("id.mine");
  }

  void save(Bundle b) {
    b.putString("id.group", selected.name());
    b.putInt("id.page", page);
    b.putBoolean("id.mine", mineOnly);
  }

  void show(EnvironmentState s, String scope, String error) {
    state = s;
    data = s == null || !s.error.isEmpty() ? null : new DeviceRecognition(s, scope);
    String stamp =
        s == null ? "" : java.text.DateFormat.getTimeInstance().format(new Date(s.generated));
    status.setText(
        data == null
            ? (error == null || error.isEmpty()
                ? "Waiting for a complete receiver update…"
                : "Receiver update unavailable · " + error)
            : data.broadcastCounts()
                + "\nUpdated " + stamp
                + (data.site.isEmpty() ? "" : " · " + data.site));
    drawCards();
  }

  private void drawCards() {
    for (DeviceRecognition.Group g : DeviceRecognition.Group.values()) {
      TextView t = counters.get(g);
      int n = data == null ? 0 : data.cards.get(g).size();
      String shortName = g == DeviceRecognition.Group.VERIFIED ? "Verified" : g.title;
      t.setText((data == null ? "—" : Integer.toString(n)) + "\n" + shortName);
      t.setSelected(g == selected);
      t.setContentDescription(
          shortName + " group · " + (data == null ? "waiting" : n + " " + g.unit));
      t.setBackground(
          ui.shape(
              g == selected ? 0xff25353b : PocketUi.PANEL,
              10,
              g == selected ? g.ink : PocketUi.LINE));
    }
    List<DeviceRecognition.Card> rows = new ArrayList<>();
    if (data != null)
      for (DeviceRecognition.Card c : data.cards.get(selected))
        if (!mineOnly || c.personal) rows.add(c);
    heading.setText(mineOnly ? "My verified devices" : selected.title);
    mine.setVisibility(selected == DeviceRecognition.Group.VERIFIED ? VISIBLE : GONE);
    mine.setText(mineOnly ? "Show all verified equipment" : "My devices only");
    mine.setSelected(mineOnly);
    int pages = Math.max(1, (rows.size() + PAGE_SIZE - 1) / PAGE_SIZE);
    if (data != null) page = Math.min(page, pages - 1);
    int start = Math.min(rows.size(), page * PAGE_SIZE),
        end = Math.min(rows.size(), start + PAGE_SIZE);
    for (int i = 0; i < end - start; i++) {
      if (i >= slots.size()) {
        CardView card = new CardView();
        slots.add(card);
        list.addView(card);
      }
      CardView view = slots.get(i);
      view.setVisibility(VISIBLE);
      view.bind(rows.get(start + i));
    }
    for (int i = end - start; i < slots.size(); i++) slots.get(i).setVisibility(GONE);
    if (empty == null) {
      empty = ui.info(list, "");
      ui.pad(empty, 3, 10, 3, 10);
    }
    empty.setVisibility(rows.isEmpty() ? VISIBLE : GONE);
    if (rows.isEmpty())
      empty.setText(
          data == null
              ? "Waiting for fresh observations."
              : data.identities == 0
                  ? "No fresh observations from the enabled receivers."
                  : selected == DeviceRecognition.Group.VERIFIED
                      ? "No fresh match in this group. Tap To review to identify a signal, or"
                            + " choose enrolled equipment to start a search."
                      : "No current identities in this group.");
    pager.setVisibility(pages > 1 ? VISIBLE : GONE);
    previous.setEnabled(page > 0);
    next.setEnabled(page + 1 < pages);
    paging.setText((page + 1) + " / " + pages);
  }

  private TextView empty;

  private final class CardView extends LinearLayout {
    final TextView name, basis, metadata, reading;
    final Spark chart;
    final Button primary;
    DeviceRecognition.Card card;

    CardView() {
      super(owner);
      setOrientation(VERTICAL);
      setBackground(ui.shape(PocketUi.PANEL, 12, PocketUi.LINE));
      LayoutParams lp = new LayoutParams(-1, -2);
      lp.topMargin = ui.dp(8);
      setLayoutParams(lp);
      ui.pad(this, 12, 9, 12, 8);
      name = ui.text("", 19, PocketUi.INK, true);
      addView(name);
      basis = ui.info(this, "");
      LinearLayout strip = ui.row();
      strip.setGravity(Gravity.CENTER_VERTICAL);
      addView(strip);
      reading = ui.text("", 14, PocketUi.INK, true);
      strip.addView(reading, new LayoutParams(0, -2, 1));
      chart = new Spark();
      strip.addView(chart, new LayoutParams(ui.dp(86), ui.dp(38)));
      metadata = ui.info(this, "");
      LinearLayout actions = ui.row();
      addView(actions);
      primary = cardAction("", true, c ->
          pick(c, c.group == DeviceRecognition.Group.VERIFIED ? find : compare));
      actions.addView(primary, new LayoutParams(0, -2, 1));
      actions.addView(
          cardAction("Evidence", false, c -> pick(c, DeviceIdPane.this::evidence)),
          new LayoutParams(0, -2, 1));
    }

    private Button cardAction(String title, boolean main, Consumer<DeviceRecognition.Card> action) {
      // Slots are reused as priorities change. Hold a pressed card through the click.
      // Keyboard and accessibility clicks still use the currently displayed card.
      DeviceRecognition.Card[] held = new DeviceRecognition.Card[1];
      Runnable clear = () -> held[0] = null;
      Button button = ui.action(title, main, () -> {
        DeviceRecognition.Card selected = held[0] == null ? card : held[0];
        clear.run();
        if (selected != null) action.accept(selected);
      });
      button.setOnTouchListener((view, event) -> {
        switch (event.getActionMasked()) {
          case MotionEvent.ACTION_DOWN:
            view.removeCallbacks(clear);
            held[0] = card;
            break;
          case MotionEvent.ACTION_CANCEL:
            clear.run();
            break;
          case MotionEvent.ACTION_UP:
            // A drag outside the button may end without a click.
            view.postDelayed(clear, ViewConfiguration.getPressedStateDuration());
            break;
        }
        return false;
      });
      return button;
    }

    void bind(DeviceRecognition.Card c) {
      card = c;
      JSONObject row = c.readings.get(0);
      String src = row.optString("src");
      name.setText(c.title);
      basis.setText(c.group.symbol + "  " + c.basis());
      basis.setTextColor(c.group.ink);
      double dbm = row.optDouble("rssi");
      String value = RfEvidence.signal(src, dbm) ? Math.round(dbm) + " dBm" : "RSSI unavailable";
      String age = (Math.max(0, data.at - row.optLong("at")) / 1000) + " s ago";
      reading.setText(DeviceRecognition.shortSource(src) + " · " + value + " · " + age
          + RadioLabel.sampleInfo(row));
      List<double[]> series =
          state.histories.get(src + "|" + row.optString("addr").toUpperCase(Locale.ROOT));
      chart.bind(series, c.group.ink, src);
      String clues = DeviceRecognition.radioEvidence(row);
      String site = DeviceRecognition.siteEvidence(row, state);
      metadata.setText(
          row.optString("addr")
              + (clues.isEmpty() ? "" : "\n" + clues)
              + (c.sources.size() > 1 ? "\nReceivers · " + String.join(", ", c.sources) : "")
              + (site.isEmpty() ? "" : "\n" + site));
      if (c.group == DeviceRecognition.Group.REVIEW) {
        String reason = IdentityReconciliation.triageClue(row);
        if (!reason.isEmpty()) metadata.append("\n" + reason);
      }
      primary.setText(c.group == DeviceRecognition.Group.VERIFIED ? "Find" : "Compare record");
      primary.setContentDescription(primary.getText() + " · " + c.title);
    }
  }

  private void evidence(JSONObject row) {
    worker.execute(
        () -> {
          try {
            android.database.sqlite.SQLiteDatabase db = ledger.getReadableDatabase();
            String role = AssetRegistry.protocol(row.optString("src")),
                addr = row.getString("addr");
            JSONObject claim = LiveRegistry.claim(db, role, addr.toUpperCase(Locale.ROOT)),
                proof = null;
            if (claim != null) {
              try {
                proof = new JSONObject(claim.optString("evidence"));
              } catch (org.json.JSONException legacy) {
              }
            }
            JSONObject expected = IdentityReconciliation.remembered(proof);
            IdentityReconciliation.History h = IdentityReconciliation.history(db, row, expected);
            StringBuilder text =
                new StringBuilder(row.optString("src")).append(" · ").append(addr).append("\n");
            if (claim != null) {
              boolean disputed = InventoryBatch.read(db, InventoryBatch.DISPUTE + role + "/"
                  + addr.toUpperCase(Locale.ROOT) + "/" + claim.optString("id")) != null;
              String name = ShareableExport.reviewedName(row, claim, disputed);
              if (name.isEmpty()) text.append("Registry match unconfirmed · review evidence\n");
              else text.append(name).append(" · verified registry match\n");
            }
            text.append(RadioLabel.details(row));
            org.json.JSONArray hosts = row.optJSONArray("host_candidates");
            for (int i = 0; hosts != null && i < hosts.length(); i++) {
              JSONObject candidate = hosts.getJSONObject(i);
              text.append("Possible · ")
                  .append(candidate.optString("name"))
                  .append(" · exact address in ")
                  .append(
                      AssetRegistry.CONTROLLER.equals(candidate.optString("role"))
                          ? "local controller record"
                          : "host peripheral pairing record")
                  .append("\n");
            }
            if (proof != null && !proof.optString("note").isEmpty())
              text.append(proof.optString("note")).append("\n");
            JSONObject cycle = proof == null ? null : proof.optJSONObject("comparison");
            if (cycle != null)
              text.append(cycle.optString("pattern"))
                  .append(" · ")
                  .append(cycle.optInt("prior_matching_cycles"))
                  .append(" prior matching cycles\n");
            text.append("\nSaved history · ")
                .append(h.total)
                .append(" measurement rows · ")
                .append(h.sessions)
                .append(" identified sessions");
            if (h.first > 0) {
              java.text.DateFormat f = java.text.DateFormat.getDateTimeInstance();
              text.append("\nFirst ")
                  .append(f.format(new Date(h.first)))
                  .append("\nLast ")
                  .append(f.format(new Date(h.last)));
            }
            if (Double.isFinite(h.min))
              text.append("\nMeasured ")
                  .append(Math.round(h.min))
                  .append(" to ")
                  .append(Math.round(h.max))
                  .append(" dBm");
            if (h.cadencePairs > 0)
              text.append("\nMedian inter-observation gap · ")
                  .append(h.cadenceMs)
                  .append(" ms across ")
                  .append(h.cadencePairs)
                  .append(" consecutive pairs in the same session and receiver");
            if (!h.names.isEmpty())
              text.append("\nRecorded names · ").append(String.join(", ", h.names));
            Set<String> conflicts = new LinkedHashSet<>(h.comparisons);
            conflicts.addAll(IdentityReconciliation.differences(expected, row));
            for (String difference : conflicts) text.append("\nReview · ").append(difference);
            if (expected == null)
              text.append("\nNo saved comparison profile for advertised fields.");
            if (h.capped)
              text.append("\nNames and profile checks cover the latest 128 saved rows.");
            owner.runOnUiThread(
                () -> {
                  if (!owner.isDestroyed() && !owner.isFinishing())
                    new AlertDialog.Builder(owner)
                        .setTitle("Identity evidence")
                        .setMessage(text)
                        .setPositiveButton("Device details", (d, i) -> details.accept(row))
                        .setNegativeButton("Done", null)
                        .show();
                });
          } catch (Exception invalid) {
            RegistryForms.error(owner, "Historical evidence unavailable.");
          }
        });
  }

  private void pick(DeviceRecognition.Card c, Consumer<JSONObject> action) {
    if (c.readings.size() == 1) {
      action.accept(c.readings.get(0));
      return;
    }
    List<JSONObject> captured = new ArrayList<>(c.readings);
    String[] labels = new String[captured.size()];
    for (int i = 0; i < labels.length; i++) {
      JSONObject r = captured.get(i);
      labels[i] = r.optString("src") + "\n" + r.optString("addr");
    }
    new AlertDialog.Builder(owner)
        .setTitle("Choose measured interface")
        .setItems(labels, (d, i) -> action.accept(captured.get(i)))
        .setNegativeButton("Cancel", null)
        .show();
  }

  private final class Spark extends View {
    final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    List<double[]> points = Collections.emptyList();
    int ink;

    Spark() {
      super(owner);
      setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    void bind(List<double[]> history, int color, String src) {
      points = history == null ? Collections.emptyList() : history;
      ink = color;
      setContentDescription(src + " signal history · " + points.size() + " measured samples");
      invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
      super.onDraw(c);
      if (points.isEmpty()) return;
      double end = points.get(points.size() - 1)[0], start = end - 30_000;
      float x0 = 0, y0 = 0;
      boolean previous = false;
      pen.setColor(ink);
      pen.setStrokeWidth(ui.dp(2));
      for (double[] pt : points) {
        if (pt[0] < start || !Double.isFinite(pt[1])) continue;
        float x = 3 + (float) ((pt[0] - start) / 30_000) * (getWidth() - 6);
        float y =
            3 + (1 - Math.max(0, Math.min(1, (float) ((pt[1] + 120) / 90)))) * (getHeight() - 6);
        if (previous && x - x0 < getWidth() / 4f) c.drawLine(x0, y0, x, y, pen);
        c.drawCircle(x, y, ui.dp(2), pen);
        previous = true;
        x0 = x;
        y0 = y;
      }
    }
  }
}
