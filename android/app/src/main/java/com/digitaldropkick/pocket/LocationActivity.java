package com.digitaldropkick.pocket;

import android.app.*;
import android.content.*;
import android.os.*;
import android.text.*;
import android.widget.*;
import java.time.*;
import java.time.format.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/**
 * One location workspace for original survey evidence and explicit, reversible operator decisions.
 */
public final class LocationActivity extends Activity {
  static void open(Activity a) {
    a.startActivity(new Intent(a, LocationActivity.class));
  }

  final ExecutorService worker = Executors.newSingleThreadExecutor();
  PocketUi ui;
  LinearLayout body;
  RfLedger db;
  boolean busy;
  int ticket;
  HistoricalSurveys data;
  LocationBook.State state;
  CumulativeSite base;
  String loc = "", page = "home";
  final Set<String> selected = new LinkedHashSet<>();
  final Map<String, CumulativeSite.Hint> suggestions = new HashMap<>();
  List<HistoricalSurveys.Survey> filtered = new ArrayList<>();
  int offset;
  String method = "All methods",
      assigned = "All locations",
      search = "",
      dateFrom = "",
      dateTo = "",
      timeFrom = "",
      timeTo = "",
      confidence = "All suggestions";
  long calculated;
  PlaceControls places;
  static final int PAGE = 15;
  static final java.text.DateFormat WHEN =
      java.text.DateFormat.getDateTimeInstance(
          java.text.DateFormat.SHORT, java.text.DateFormat.SHORT);

  static String when(long t) {
    return t <= 0 ? "time unavailable" : WHEN.format(new Date(t));
  }

  @Override
  public void onCreate(Bundle saved) {
    super.onCreate(saved);
    db = new RfLedger(this, false);
    ui = new PocketUi(this, "Locations / Baselines", this::back);
    body = ui.body;
    places = new PlaceControls(this, ui);
    setContentView(ui.root);
    loc =
        getSharedPreferences("location-default", 0)
            .getString(
                "lastWorkspace",
                getSharedPreferences("location-default", 0).getString("selected", ""));
    if (saved != null) {
      loc = saved.getString("loc", loc);
      page = saved.getString("page", "home");
      ArrayList<String> restored = saved.getStringArrayList("chosen");
      if (restored != null) selected.addAll(restored);
    }
    load(true);
  }

  @Override
  protected void onSaveInstanceState(Bundle b) {
    super.onSaveInstanceState(b);
    b.putString("loc", loc);
    b.putString("page", page);
    b.putStringArrayList("chosen", new ArrayList<>(selected));
  }

  @Override
  protected void onDestroy() {
    ticket++;
    places.close();
    worker.shutdownNow();
    new Thread(
            () -> {
              try {
                worker.awaitTermination(1, TimeUnit.MINUTES);
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
              db.close();
            },
            "location-close")
        .start();
    super.onDestroy();
  }

  void back() {
    if ("catalog".equals(page)) {
      page = "home";
      selected.clear();
      render();
    } else finish();
  }

  @Override
  public void onBackPressed() {
    back();
  }

  void load(boolean rebuild) {
    busy = true;
    int token = ++ticket;
    body.removeAllViews();
    TextView progress = ui.info(body, "Reading local surveys and receiver coverage…");
    final String requested = loc;
    final HistoricalSurveys old = data;
    final ArrayList<ReceiverPlace> places = new ArrayList<>();
    for (String name : ReceiverPlace.names(this)) {
      ReceiverPlace p = ReceiverPlace.read(this, name);
      if (p != null) places.add(p);
    }
    worker.execute(
        () -> {
          try {
            LocationBook.State state = LocationBook.read(db.getReadableDatabase(), Long.MAX_VALUE);
            String site =
                state.labels.containsKey(requested)
                    ? requested
                    : state.labels.containsKey("home")
                        ? "home"
                        : state.labels.keySet().stream().findFirst().orElse("");
            HistoricalSurveys b = old;
            if (b == null || rebuild) {
              long total =
                  android.database.DatabaseUtils.longForQuery(
                      db.getReadableDatabase(),
                      "SELECT count(*) FROM observation WHERE src IN (?,?,?,?)",
                      HistoricalSurveys.METHODS.toArray(new String[0]));
              int skipped = LegacySiteSurveys.existing(getApplicationContext(), db);
              b = new HistoricalSurveys();
              b.unreadableReports = skipped;
              b.progress =
                  rows ->
                      runOnUiThread(
                          () -> {
                            if (!isDestroyed() && token == ticket && busy)
                              progress.setText(
                                  "Reading saved history · "
                                      + java.text.NumberFormat.getIntegerInstance().format(rows)
                                      + " of "
                                      + java.text.NumberFormat.getIntegerInstance().format(total)
                                      + " rows checked");
                          });
              b.load(db.getReadableDatabase(), places);
              b.progress = null;
              runOnUiThread(
                  () -> {
                    if (!isDestroyed() && token == ticket && busy)
                      progress.setText(
                          "Saved rows read · calculating survey coverage and matches…");
                  });
            }
            CumulativeSite summary =
                new CumulativeSite(b, state, site, CumulativeSite.members(b, state, site));
            Map<String, CumulativeSite.Hint> hints = new HashMap<>();
            for (HistoricalSurveys.Survey s : b.surveys.values())
              hints.put(s.id, CumulativeSite.suggest(s, b, state, site));
            final HistoricalSurveys catalog = b;
            runOnUiThread(
                () -> {
                  if (isDestroyed() || token != ticket) return;
                  busy = false;
                  this.state = state;
                  loc = site;
                  if (!site.isEmpty())
                    getSharedPreferences("location-default", 0)
                        .edit()
                        .putString("lastWorkspace", site)
                        .apply();
                  data = catalog;
                  base = summary;
                  suggestions.clear();
                  suggestions.putAll(hints);
                  calculated = System.currentTimeMillis();
                  render();
                });
          } catch (Exception e) {
            runOnUiThread(
                () -> {
                  if (isDestroyed() || token != ticket) return;
                  busy = false;
                  body.removeAllViews();
                  ui.info(
                      body,
                      "Location evidence unavailable · "
                          + (e.getMessage() == null
                              ? e.getClass().getSimpleName()
                              : e.getMessage()));
                  ui.button(body, "Retry", false, () -> load(true));
                });
          }
        });
  }

  void render() {
    if (busy || base == null) return;
    body.removeAllViews();
    if ("catalog".equals(page)) catalog();
    else dashboard();
  }

  String place() {
    return LocationBook.display(state, loc);
  }

  void dashboard() {
    LinearLayout head = ui.panel(body);
    ui.section(head, loc.isEmpty() ? "Choose a location" : place());
    ui.info(
        head,
        "Cumulative environmental baseline · "
            + base.visits
            + " overlapping-window visits · "
            + base.days.size()
            + " local days");
    ui.button(head,"Select location",false,this::selectPlace);
    if (loc.isEmpty()) return;
    ui.button(head, "Add existing surveys to baseline", true, () -> openCatalog(false));
    ui.pair(head,"New to this baseline",this::newToSite,"Original references",this::originals);
    ui.button(head, "Automatic GPS matching", false, this::gpsSettings);
    if (!state.canonical && "home".equals(loc))
      ui.button(head, "Consolidate locations into Home", false, this::consolidate);
    ui.pair(
        head, "Find surveys likely taken here", () -> openCatalog(true), "Compare", this::compare);
    long latest = 0;
    for (HistoricalSurveys.Survey survey : base.contributing)
      latest = Math.max(latest, survey.last);
    ui.info(
        head,
        "Calculated "
            + when(calculated)
            + " · last location edit "
            + when(state.updated)
            + " · most recent contributing measurement "
            + when(latest));
    ui.pair(head, "Baseline integrity", this::integrity, "Notes and revisions", this::settings);
    ui.pair(
        body,
        "Contributing surveys · " + base.contributing.size(),
        () -> showSurveys(base.contributing),
        "Identities · " + base.identities.size(),
        () -> identities("All"));
    ui.pair(
        body,
        "Verified assets · " + base.verifiedAssets.size(),
        () -> identities("Verified"),
        "Expected · " + CumulativeSite.expected(state, loc).size(),
        () -> idList("Expected identities", CumulativeSite.expected(state, loc)));
    ui.pair(
        body,
        "Verified owned assets · " + base.ownedAssets.size(),
        () -> identities("Owned assets"),
        "Coverage · " + base.contributing.size() + " / " + base.assigned.size(),
        this::integrity);
    ui.pair(
        body,
        "Familiar · " + base.classes.getOrDefault("Familiar environmental", 0),
        () -> identities("Familiar environmental"),
        "Recurring unidentified · " + base.classes.getOrDefault("Recurring unidentified", 0),
        () -> identities("Recurring unidentified"));
    ui.pair(
        body,
        "First observed · " + base.classes.getOrDefault("First observed in selection", 0),
        () -> identities("First observed in selection"),
        "Expected unobserved · " + base.missing.size(),
        () -> idList("Covered, expected and unobserved", base.missing));
    ui.pair(
        body,
        "Insufficient coverage · " + base.insufficient.size(),
        () -> idList("Insufficient matching receiver coverage", base.insufficient),
        "Measurements · " + base.rows,
        this::integrity);
    ui.pair(
        body,
        "Presence and coverage charts",
        this::charts,
        "Trusted references",
        () -> BaselineManager.open(this));
    ui.button(body, "Refresh from saved observations", false, () -> load(true));
  }

  void originals() {
    String site=loc;
    worker.execute(()->{
      try {
        android.database.sqlite.SQLiteDatabase sql=db.getReadableDatabase();
        JSONObject mapping=CanonicalSites.receipt(sql);
        StringBuilder out=new StringBuilder();
        if(mapping!=null){
          JSONArray aliases=mapping.getJSONArray("originals");
          for(int i=0;i<aliases.length();i++){
            JSONObject r=aliases.getJSONObject(i);
            if(!site.equals(r.optString("destination")))continue;
            String id=r.getString("id");
            out.append(r.optString("site")).append(" / ").append(r.optString("name"))
                .append(" · reference ").append(id).append("\n").append(r.optString("evidence"));
            for(String table:new String[]{"site_survey","site_expectation","site_edit","site_revision","site_wifi_frequency"})
              out.append("\n").append(table.replace("site_","")).append(" · ").append(android.database.DatabaseUtils.longForQuery(sql,"SELECT count(*) FROM "+table+" WHERE ref=?",new String[]{id}));
            try(android.database.Cursor note=sql.rawQuery("SELECT note FROM site_note WHERE ref=?",new String[]{id})){
              if(note.moveToFirst()&&!note.getString(0).isEmpty())out.append("\nNote · ").append(note.getString(0));
            }
            for(String table:new String[]{"site_edit","site_revision"}){
              try(android.database.Cursor timeline=sql.rawQuery("SELECT t,body FROM "+table+" WHERE ref=? ORDER BY t DESC LIMIT 10",new String[]{id})){
                while(timeline.moveToNext())out.append("\n").append(when(timeline.getLong(0))).append(" · ")
                  .append(table.equals("site_edit")?"Membership edit":"Frozen revision").append(" · ").append(timeline.getString(1));
              }
            }
            out.append("\n\n");
          }
          out.append(mapping.getJSONArray("unmapped").length()).append(" unassigned original references retained.");
        }
        runOnUiThread(()->{if(!isDestroyed())showText("Original reference evidence",out.toString());});
      }catch(Exception e){runOnUiThread(()->error(e));}
    });
  }

  void newToSite() {
    List<String> keys=new ArrayList<>();
    Map<String,String> reasons=new HashMap<>();
    Set<String> elsewhere=new HashSet<>();
    for(HistoricalSurveys.Survey s:data.surveys.values()){
      String other=data.location(state,s.id);
      if(CanonicalSites.KEYS.contains(other)&&!loc.equals(other))elsewhere.addAll(s.identities.keySet());
    }
    for(CumulativeSite.Identity x:base.identities.values()){
      if(CumulativeSite.expected(state,loc).contains(x.id))continue;
      String why=elsewhere.contains(x.id)?"Known elsewhere":x.visits>1?"Seen here before":"First recorded here";
      if(!state.notes.getOrDefault("review/"+loc+"/"+x.id,"").isEmpty())why="Reviewed here";
      reasons.put(x.id,why);keys.add(x.id);
    }
    keys.sort((a,b)->Long.compare(base.identities.get(b).last,base.identities.get(a).last));
    entryList("New to this baseline · exact radio identities",keys,id->reasons.get(id)+" · "+id+
        " · "+base.identities.get(id).surveys.size()+" surveys",this::device);
  }

  void selectPlace() {
    entryList(
        "Select default location",
        new ArrayList<>(state.labels.keySet()),
        k -> LocationBook.display(state, k),
        k -> {
          loc = k;
          getSharedPreferences("location-default", 0).edit().putString("lastWorkspace", k).apply();
          // Viewing a location must not silently replace the recording's GPS matching mode.
          android.content.SharedPreferences prefs = getSharedPreferences(SurveyLocation.PREF, 0);
          if (!SurveyLocation.GPS.equals(prefs.getString("selected", "")))
            prefs.edit().putString("selected", k).apply();
          selected.clear();
          load(false);
        });
  }

  void newPlace() {
    EditText entry = new EditText(this);
    entry.setSingleLine(true);
    entry.setHint("Home, Car, office or custom name");
    new AlertDialog.Builder(this)
        .setTitle("Create location")
        .setView(entry)
        .setNegativeButton("Cancel", null)
        .setPositiveButton(
            "Save",
            (d, w) -> {
              try {
                String name = entry.getText().toString().trim(), k = LocationBook.key(name);
                if (state.labels.containsKey(k) || state.groups.containsKey(k)) {
                  RegistryForms.error(this, "That location already exists. Use Select location.");
                  return;
                }
                JSONArray edit = new JSONArray();
                LocationBook.change(edit, state, "location", k, name);
                loc = k;
                getSharedPreferences("location-default", 0)
                    .edit()
                    .putString("selected", k)
                    .putString("lastWorkspace", k)
                    .apply();
                save(edit, "Create location");
              } catch (Exception e) {
                error(e);
              }
            })
        .show();
  }

  void openCatalog(boolean find) {
    page = "catalog";
    selected.clear();
    offset = 0;
    confidence =
        find
            ? getSharedPreferences("location-default", 0)
                .getString("suggestion/" + loc, "Suggested")
            : "All suggestions";
    assigned = "Unassigned";
    render();
  }

  void consolidate() {
    List<String> names = new ArrayList<>(state.labels.keySet());
    names.remove("home");
    names.remove("car");
    if (names.isEmpty()) {
      StringBuilder details = new StringBuilder();
      for (String source : state.groups.keySet()) {
        details
            .append(source)
            .append(" → Home · ")
            .append(state.expected.getOrDefault(source, Collections.emptySet()).size())
            .append(" identities in original expectations\n");
        String note = state.notes.getOrDefault(source, "");
        if (!note.isEmpty()) details.append("Saved note · ").append(note).append("\n");
      }
      showText(
          "Home location groups",
          details.length() == 0
              ? "There are no other saved locations to group."
              : details
                  + "\n"
                  + "Open Trusted references to inspect an original membership. Notes and revisions"
                  + " shows the grouping edit.");
      return;
    }
    boolean[] checked = new boolean[names.size()];
    String[] labels = new String[names.size()];
    for (int i = 0; i < labels.length; i++) labels[i] = LocationBook.display(state, names.get(i));
    new AlertDialog.Builder(this)
        .setTitle("Choose locations to group into Home")
        .setMultiChoiceItems(labels, checked, (d, i, on) -> checked[i] = on)
        .setNegativeButton("Cancel", null)
        .setPositiveButton(
            "Review",
            (d, w) -> {
              Set<String> sources = new TreeSet<>();
              for (int i = 0; i < checked.length; i++) if (checked[i]) sources.add(names.get(i));
              if (sources.isEmpty()) {
                RegistryForms.error(this, "Select a location first.");
                return;
              }
              try {
                JSONArray edits = LocationBook.consolidateHome(state, sources);
                LocationBook.State preview = new LocationBook.State();
                preview.assign.putAll(state.assign);
                preview.inherited.putAll(state.inherited);
                preview.groups.putAll(state.groups);
                LocationBook.apply(preview, new JSONObject().put("changes", edits));
                int incoming = 0, conflicts = 0, missing = 0;
                long measured = 0;
                Set<String> keys = new HashSet<>(state.assign.keySet());
                keys.addAll(state.inherited.keySet());
                for (String key : keys) {
                  String before = state.location(key), after = preview.location(key);
                  if (before.equals(after)) continue;
                  if (after.equals("home")) {
                    HistoricalSurveys.Survey item = data.surveys.get(key);
                    if (item == null) missing++;
                    else {
                      incoming++;
                      measured += item.rows;
                    }
                  } else if (after.startsWith("(")) conflicts++;
                }
                new AlertDialog.Builder(this)
                    .setTitle("Review Home consolidation")
                    .setMessage(
                        String.join(", ", sources)
                            + " → Home\n"
                            + incoming
                            + " additional catalog items · "
                            + measured
                            + " eligible measurement rows\n"
                            + missing
                            + " unresolved links · "
                            + conflicts
                            + " conflicting links held for review\n\n"
                            + "Car and unassigned surveys keep their location. Each original"
                            + " trusted reference keeps its own expectations. Undo this edit in"
                            + " Notes and revisions.")
                    .setNegativeButton("Back", (b, n) -> consolidate())
                    .setPositiveButton(
                        "Group into Home", (b, n) -> save(edits, "Consolidate locations into Home"))
                    .show();
              } catch (Exception failure) {
                error(failure);
              }
            })
        .show();
  }

  void catalog() {
    ui.section(body, place() + " · historical surveys");
    ui.info(
        body,
        "Review original measurements, field recordings and snapshot membership. Suggestions"
            + " require confirmation.");
    ui.pair(
        body,
        "Filters",
        this::filters,
        "Clear filters",
        () -> {
          method = "All methods";
          assigned = "All locations";
          confidence = "All suggestions";
          search = dateFrom = dateTo = timeFrom = timeTo = "";
          offset = 0;
          render();
        });
    filtered = matches();
    TextView selectedCount =
        ui.info(
            body,
            filtered.size()
                + " matching / "
                + data.surveys.size()
                + " available · "
                + selected.size()
                + " selected");
    ui.pair(
        body,
        "Select all filtered",
        () -> {
          for (HistoricalSurveys.Survey s : filtered) selected.add(s.id);
          render();
        },
        "Select all",
        () -> {
          selected.addAll(data.surveys.keySet());
          render();
        });
    ui.pair(body, "Review assignment", () -> review(false), "Review removal", () -> review(true));
    ui.pair(
        body,
        "Clear selection",
        () -> {
          selected.clear();
          render();
        },
        "Undo last edit",
        this::undo);
    if (filtered.isEmpty()) {
      ui.info(body, "No surveys match these filters.");
      return;
    }
    offset = Math.min(offset, (filtered.size() - 1) / PAGE * PAGE);
    ui.pair(
        body,
        "Previous page",
        () -> {
          offset = Math.max(0, offset - PAGE);
          render();
        },
        "Next page",
        () -> {
          offset = Math.min((filtered.size() - 1) / PAGE * PAGE, offset + PAGE);
          render();
        });
    ui.info(body, "Showing " + (offset + 1) + "–" + Math.min(offset + PAGE, filtered.size()));
    for (HistoricalSurveys.Survey s :
        filtered.subList(offset, Math.min(offset + PAGE, filtered.size()))) {
      LinearLayout row = ui.panel(body);
      CheckBox check = new CheckBox(this);
      check.setText(when(s.start()) + " · " + s.title());
      check.setTextColor(PocketUi.INK);
      check.setChecked(selected.contains(s.id));
      row.addView(check);
      check.setOnCheckedChangeListener(
          (b, on) -> {
            if (on) selected.add(s.id);
            else selected.remove(s.id);
            selectedCount.setText(
                filtered.size()
                    + " matching / "
                    + data.surveys.size()
                    + " available · "
                    + selected.size()
                    + " selected");
          });
      ui.info(
          row,
          shortInfo(s)
              + "\n"
              + LocationBook.display(state, data.location(state,s.id))
              + " · "
              + suggestions.get(s.id));
      ui.button(row, "Survey evidence", false, () -> survey(s));
    }
  }

  List<HistoricalSurveys.Survey> matches() {
    ArrayList<HistoricalSurveys.Survey> out = new ArrayList<>();
    for (HistoricalSurveys.Survey s : data.ordered()) {
      String here = data.location(state,s.id);
      if ("Unassigned".equals(assigned) && !here.isEmpty()
          || "This location".equals(assigned) && !loc.equals(here)) continue;
      if (!"All locations".equals(assigned)
          && !"Unassigned".equals(assigned)
          && !"This location".equals(assigned)
          && !assigned.equals(here)) continue;
      if (!"All methods".equals(method)
          && !("Snapshots".equals(method) ? s.snapshot : s.methods.contains(method))) continue;
      CumulativeSite.Hint hint = suggestions.get(s.id);
      if ("Suggested".equals(confidence)
          && !("Strong match".equals(hint.level) || "Probable match".equals(hint.level))) continue;
      if (!"Suggested".equals(confidence)
          && !"All suggestions".equals(confidence)
          && !confidence.equals(hint.level)) continue;
      if (!(s.title() + " " + s.id + " " + s.hint + " " + here + " " + s.status)
          .toLowerCase(Locale.ROOT)
          .contains(search.toLowerCase(Locale.ROOT))) continue;
      LocalDateTime first = Instant.ofEpochMilli(s.start()).atZone(data.zone).toLocalDateTime(),
          last = Instant.ofEpochMilli(s.end()).atZone(data.zone).toLocalDateTime();
      if (!dateFrom.isEmpty() && last.toLocalDate().compareTo(LocalDate.parse(dateFrom)) < 0
          || !dateTo.isEmpty() && first.toLocalDate().compareTo(LocalDate.parse(dateTo)) > 0)
        continue;
      if (!clockMatch(first, last)) continue;
      out.add(s);
    }
    return out;
  }

  boolean clockMatch(LocalDateTime first, LocalDateTime last) {
    if (timeFrom.isEmpty() && timeTo.isEmpty()) return true;
    LocalTime begin = timeFrom.isEmpty() ? LocalTime.MIN : LocalTime.parse(timeFrom),
        finish = timeTo.isEmpty() ? LocalTime.MAX : LocalTime.parse(timeTo);
    if (java.time.Duration.between(first, last).toDays() >= 1) return true;
    for (LocalDate day = first.toLocalDate().minusDays(1);
        !day.isAfter(last.toLocalDate());
        day = day.plusDays(1)) {
      LocalDateTime lo = day.atTime(begin),
          hi = (finish.isBefore(begin) ? day.plusDays(1) : day).atTime(finish);
      if (!hi.isBefore(first) && !lo.isAfter(last)) return true;
    }
    return false;
  }

  Spinner spinner(LinearLayout f, String name, List<String> values, String current) {
    ui.info(f, name);
    Spinner sp = RegistryForms.options(f, name, values.toArray(new String[0]));
    sp.setSelection(Math.max(0, values.indexOf(current)));
    return sp;
  }

  void filters() {
    LinearLayout f = RegistryForms.form(this);
    ArrayList<String> kinds = new ArrayList<>(Arrays.asList("All methods", "Snapshots"));
    kinds.addAll(HistoricalSurveys.METHODS);
    kinds.add(LegacySiteSurveys.FIELDKIT);
    Spinner m = spinner(f, "Collection method", kinds, method);
    List<String> sites =
        new ArrayList<>(Arrays.asList("All locations", "This location", "Unassigned"));
    sites.addAll(state.labels.keySet());
    Spinner a = spinner(f, "Existing location", sites, assigned),
        c =
            spinner(
                f,
                "Location evidence",
                Arrays.asList(
                    "All suggestions",
                    "Suggested",
                    "Strong match",
                    "Probable match",
                    "Uncertain",
                    "Likely elsewhere",
                    "Insufficient evidence"),
                confidence);
    EditText q = RegistryForms.input(f, "Search survey name or identifier", search),
        df = RegistryForms.input(f, "From date · YYYY-MM-DD", dateFrom),
        dt = RegistryForms.input(f, "Through date · YYYY-MM-DD", dateTo),
        tf = RegistryForms.input(f, "From local time · HH:MM", timeFrom),
        tt = RegistryForms.input(f, "Through local time · HH:MM", timeTo);
    AlertDialog dlg =
        new AlertDialog.Builder(this)
            .setTitle("Filter historical surveys")
            .setView(RegistryForms.scroll(this, f))
            .setPositiveButton("Apply", null)
            .setNegativeButton("Cancel", null)
            .create();
    dlg.show();
    dlg.getButton(-1)
        .setOnClickListener(
            v -> {
              try {
                String from = val(df), to = val(dt), lo = val(tf), hi = val(tt);
                if (!from.isEmpty()) LocalDate.parse(from);
                if (!to.isEmpty()) LocalDate.parse(to);
                if (!from.isEmpty() && !to.isEmpty() && from.compareTo(to) > 0)
                  throw new IllegalArgumentException();
                if (!lo.isEmpty()) LocalTime.parse(lo);
                if (!hi.isEmpty()) LocalTime.parse(hi);
                dateFrom = from;
                dateTo = to;
                timeFrom = lo;
                timeTo = hi;
                search = val(q);
                method = m.getSelectedItem().toString();
                assigned = a.getSelectedItem().toString();
                confidence = c.getSelectedItem().toString();
                offset = 0;
                dlg.dismiss();
                render();
              } catch (Exception input) {
                RegistryForms.error(this, "Check the local date and time formats.");
              }
            });
  }

  static String val(EditText e) {
    return e.getText().toString().trim();
  }

  static String shortInfo(HistoricalSurveys.Survey s) {
    return s.rows
        + " measurement rows · "
        + s.identities.size()
        + " identities · "
        + HistoricalSurveys.minutes(s.end() - s.start())
        + " · "
        + (s.strongest == Integer.MIN_VALUE ? "RSSI unavailable" : s.strongest + " dBm strongest")
        + " · "
        + s.status
        + " · "
        + (s.gps > 0 ? "GPS paired" : "GPS unconfirmed")
        + (s.limitation.isEmpty() ? "" : " · " + s.limitation);
  }

  void gpsSettings() {
    final String target = loc;
    ReceiverPlace p = ReceiverPlace.forSite(this, target);
    android.content.SharedPreferences prefs = getSharedPreferences(SurveyLocation.PREF, 0);
    boolean enabled = prefs.getBoolean(GpsSurveyLocation.OPT_IN + target, false);
    LinearLayout f = RegistryForms.form(this);
    ui.info(
        f,
        p == null
            ? "Save this location’s receiver coordinates and radius first."
            : "Receiver footprint · "
                + p.name
                + " · "
                + (int) p.radius
                + " m · automatic matching "
                + (enabled ? "on" : "off"));
    ui.info(
        f,
        "When every measured part of a completed survey has recent GPS inside one enabled place,"
            + " Pocket adds the survey to its location history. A gap, boundary crossing or"
            + " overlapping match leaves it for review. Trusted references require separate"
            + " approval.");
    ui.info(
        f,
        "For future recordings choose Location → Match saved GPS places. In a coverage cycle select"
            + " Record receiver GPS. Other recorders can use the phone’s concurrently recorded"
            + " GPS.");
    AlertDialog d =
        new AlertDialog.Builder(this)
            .setTitle("Automatic GPS matching · " + place())
            .setView(RegistryForms.scroll(this, f))
            .setNegativeButton("Close", null)
            .create();
    if (p != null)
      ui.button(
          f,
          "View GPS-matched readings",
          false,
          () -> {
            d.dismiss();
            places.period(p);
          });
    if (p == null)
      ui.button(
          f,
          "Define this GPS footprint",
          true,
          () -> {
            d.dismiss();
            places.define(target, this::gpsSettings);
          });
    if (p != null)
      ui.button(
          f,
          "Change footprint radius",
          false,
          () -> {
            d.dismiss();
            places.radius(p, this::gpsSettings);
          });
    if (p != null || enabled)
      ui.button(
          f,
          enabled ? "Turn off automatic GPS matching" : "Enable for future recordings",
          true,
          () -> {
            SharedPreferences.Editor changes =
                prefs.edit().putBoolean(GpsSurveyLocation.OPT_IN + target, !enabled);
            if (!enabled)
              changes.putString("selected", SurveyLocation.GPS).putBoolean("auto", false);
            changes.apply();
            d.dismiss();
            android.widget.Toast.makeText(
                    this,
                    enabled
                        ? "GPS matching disabled for this location"
                        : "Future recordings default to matching saved GPS places",
                    android.widget.Toast.LENGTH_LONG)
                .show();
          });
    d.show();
  }

  void survey(HistoricalSurveys.Survey s) {
    String description=when(s.start())
            + " – "
            + when(s.end())
            + "\n"
            + s.id
            + "\n"
            + shortInfo(s)
            + "\n"
            + s.rowsBySource
            + "\nMeasured frequencies (MHz) · "
            + s.coverage
            + "\n"
            + s.snapshotMembers
            + " snapshot members · "
            + s.duplicates
            + " overlapping summaries · "
            + s.excluded
            + " cached or non-measured rows\n"
            + suggestions.get(s.id)
            + (s.gpsDecision.isEmpty() ? "" : "\nGPS contribution · " + s.gpsDecision)
            + (s.snapshot
                ? "\nSnapshot membership evidence\n" + String.join("\n", s.snapshotIds)
                : "");
    AlertDialog.Builder detail=new AlertDialog.Builder(this).setTitle(s.title()).setMessage(description).setNegativeButton("Close",null);
    if(s.id.startsWith("survey/") && s.end()>s.start())
      detail.setPositiveButton("Assign time segment",(dialog,w)->segment(s));
    detail.show();
  }

  void segment(HistoricalSurveys.Survey s){
    LinearLayout f=RegistryForms.form(this);
    ui.info(f,"Seconds from the start of this survey. The end is exclusive. Original timestamps and other intervals stay intact.");
    EditText start=new EditText(this),end=new EditText(this);
    start.setHint("Start offset (seconds)");end.setHint("End offset (seconds)");
    start.setInputType(2);end.setInputType(2);f.addView(start);f.addView(end);
    String[] sites={"Home","Car","Brightview"};Spinner pick=spinner(f,"Destination",Arrays.asList(sites),LocationBook.display(state,loc));
    new AlertDialog.Builder(this).setTitle("Review a time segment").setView(f).setNegativeButton("Cancel",null)
      .setPositiveButton("Review",(dialog,w)->{try{
        long left=Long.parseLong(start.getText().toString()),right=Long.parseLong(end.getText().toString());
        if(left<0||right<=left||right>(s.end()-s.start())/1000+1)throw new IllegalArgumentException("Enter a time range within this survey.");
        long lo=s.start()+1000*left,hi=Math.min(s.end()+1,s.start()+1000*right);
        String key="segment/"+s.id.substring(7)+"/"+lo+"/"+hi,site=sites[pick.getSelectedItemPosition()].toLowerCase(Locale.ROOT);
        LocationBook.checkSegment(state,key,site);
        new AlertDialog.Builder(this).setTitle("Assign this interval to "+CanonicalSites.display(site)+"?")
          .setMessage(when(lo)+" – "+when(hi)).setNegativeButton("Cancel",null).setPositiveButton("Assign",(other,index)->{
             data=null;single("assignment",key,site,"Reviewed survey time segment");
          }).show();
      }catch(Exception e){error(e);}}).show();
  }

  void review(boolean remove) {
    JSONArray edits = new JSONArray();
    StringBuilder notes = new StringBuilder();
    try {
      for (String k : selected) {
        HistoricalSurveys.Survey s = data.surveys.get(k);
        if (s == null || remove && !loc.equals(data.location(state,k))) continue;
        String target = remove ? "" : loc;
        if (data.location(state,k).equals(target)) continue;
        LocationBook.change(edits, state, "assignment", k, target);
        notes
            .append(when(s.start()))
            .append(" · ")
            .append(s.title())
            .append("\n")
            .append(LocationBook.display(state, data.location(state,k)))
            .append(" → ")
            .append(LocationBook.display(state, target))
            .append(" · ")
            .append(suggestions.get(k))
            .append("\n\n");
      }
    } catch (Exception e) {
      error(e);
      return;
    }
    if (edits.length() == 0) {
      RegistryForms.error(this, "No membership changes selected.");
      return;
    }
    new AlertDialog.Builder(this)
        .setTitle("Review " + edits.length() + " survey changes")
        .setMessage(notes.toString())
        .setNegativeButton("Back", null)
        .setPositiveButton(
            "Confirm changes", (d, w) -> save(edits, remove ? "Bulk remove" : "Bulk assign"))
        .show();
  }

  void save(JSONArray edits, String reason) {
    long expected = state.revision;
    busy = true;
    worker.execute(
        () -> {
          try {
            LocationBook.commit(db.getWritableDatabase(), expected, edits, reason);
            runOnUiThread(
                () -> {
                  if (isDestroyed()) return;
                  selected.clear();
                  load(false);
                });
          } catch (Exception e) {
            runOnUiThread(
                () -> {
                  busy = false;
                  error(e);
                  load(false);
                });
          }
        });
  }

  void settings() {
    LinearLayout f = RegistryForms.form(this);
    EditText note =
        RegistryForms.input(f, "Local operator note", state.notes.getOrDefault(loc, ""));
    ui.info(f, "Revision " + state.revision + " · original trusted references are retained");
    String target = loc;
    AlertDialog d =
        new AlertDialog.Builder(this)
            .setTitle("Location notes and revisions")
            .setView(RegistryForms.scroll(this, f))
            .setNegativeButton("Close", null)
            .create();
    ui.button(
        f,
        "Save note",
        false,
        () -> {
          try {
            JSONArray e = new JSONArray();
            LocationBook.change(e, state, "note", target, val(note));
            d.dismiss();
            save(e, "Edit location note");
          } catch (Exception ex) {
            error(ex);
          }
        });
    ui.button(
        f,
        "Suggestion confidence",
        false,
        () -> {
          d.dismiss();
          String[] modes = {"Strong and probable", "Strong only"};
          new AlertDialog.Builder(this)
              .setTitle("Minimum evidence to suggest a survey")
              .setItems(
                  modes,
                  (sheet, i) ->
                      getSharedPreferences("location-default", 0)
                          .edit()
                          .putString("suggestion/" + target, i == 0 ? "Suggested" : "Strong match")
                          .apply())
              .setNegativeButton("Cancel", null)
              .show();
        });
    ui.button(
        f,
        "Receiver GPS footprints",
        false,
        () -> {
          d.dismiss();
          places.open();
        });
    ui.button(
        f,
        "Rename location",
        false,
        () -> {
          d.dismiss();
          EditText name = new EditText(this);
          name.setSingleLine(true);
          name.setText(place());
          new AlertDialog.Builder(this)
              .setTitle("Location display name")
              .setView(name)
              .setPositiveButton(
                  "Save",
                  (di, w) -> {
                    try {
                      String label = val(name);
                      LocationBook.key(label);
                      for (String other : state.labels.keySet())
                        if (!other.equals(target)
                            && state.labels.get(other).equalsIgnoreCase(label))
                          throw new IllegalArgumentException("Choose a distinct location name");
                      single("location", target, label, "Rename location");
                    } catch (Exception e) {
                      error(e);
                    }
                  })
              .setNegativeButton("Cancel", null)
              .show();
        });
    ui.button(
        f,
        "Export location history",
        false,
        () -> {
          d.dismiss();
          historyFile(true);
        });
    ui.button(
        f,
        "Restore location history",
        false,
        () -> {
          d.dismiss();
          historyFile(false);
        });
    ui.button(
        f,
        "Review revision history",
        false,
        () -> {
          d.dismiss();
          revisions(false);
        });
    ui.button(
        f,
        "Undo last edit",
        false,
        () -> {
          d.dismiss();
          undo();
        });
    d.show();
  }

  private static final int EXPORT_HISTORY = 231, RESTORE_HISTORY = 232;

  private void historyFile(boolean exporting) {
    Intent intent =
        new Intent(exporting ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/json");
    if (exporting)
      intent.putExtra(
          Intent.EXTRA_TITLE, "dd-pocket-location-history-" + System.currentTimeMillis() + ".json");
    startActivityForResult(intent, exporting ? EXPORT_HISTORY : RESTORE_HISTORY);
  }

  @Override
  protected void onActivityResult(int request, int result, Intent reply) {
    super.onActivityResult(request, result, reply);
    if ((request != EXPORT_HISTORY && request != RESTORE_HISTORY)
        || result != RESULT_OK
        || reply == null) return;
    android.net.Uri uri = reply.getData();
    if (!LocationArchive.local(uri)) {
      RegistryForms.error(
          this, "Choose internal storage or Downloads for this private location file.");
      return;
    }
    worker.execute(
        () -> {
          try {
            if (request == EXPORT_HISTORY) {
              byte[] original = LocationArchive.export(db.getReadableDatabase());
              try (java.io.OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new java.io.IOException("Could not create local file");
                out.write(original);
              }
              if (!Arrays.equals(
                  original, LocationArchive.read(getContentResolver().openInputStream(uri))))
                throw new java.io.IOException("Export readback differs");
              runOnUiThread(
                  () -> {
                    if (!isDestroyed())
                      showText(
                          "Export verified",
                          "Read back "
                              + original.length
                              + " bytes of location history. Original surveys and trusted"
                              + " references stay in the database.");
                  });
            } else {
              byte[] file = LocationArchive.read(getContentResolver().openInputStream(uri));
              int pending = LocationArchive.restore(db.getWritableDatabase(), file, false);
              runOnUiThread(
                  () -> {
                    if (isDestroyed()) return;
                    if (pending == 0) {
                      showText("History checked", "All of these revisions are already present.");
                      return;
                    }
                    new AlertDialog.Builder(this)
                        .setTitle("Restore " + pending + " missing revisions?")
                        .setMessage(
                            "Shared revisions match this installation. Restore appends the reviewed"
                                + " history transactionally. Raw observations come from the"
                                + " original database backup.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton(
                            "Restore revisions",
                            (d, w) ->
                                worker.execute(
                                    () -> {
                                      try {
                                        LocationArchive.restore(
                                            db.getWritableDatabase(), file, true);
                                        runOnUiThread(
                                            () -> {
                                              if (!isDestroyed()) load(true);
                                            });
                                      } catch (Exception e) {
                                        runOnUiThread(
                                            () -> {
                                              if (!isDestroyed()) error(e);
                                            });
                                      }
                                    }))
                        .show();
                  });
            }
          } catch (Exception e) {
            runOnUiThread(
                () -> {
                  if (!isDestroyed()) error(e);
                });
          }
        });
  }

  void undo() {
    try {
      JSONArray changes = LocationBook.inverse(state);
      if (changes.length() == 0) {
        RegistryForms.error(this, "No cumulative edits to undo.");
        return;
      }
      JSONObject r = state.revisions.get(state.revisions.size() - 1);
      new AlertDialog.Builder(this)
          .setTitle("Undo " + r.optString("reason") + "?")
          .setMessage(
              "Revision "
                  + r.optLong("revision")
                  + " · "
                  + changes.length()
                  + " changes across the locations in this edit.")
          .setPositiveButton(
              "Undo revision", (d, w) -> save(changes, "Undo revision " + state.revision))
          .setNegativeButton("Cancel", null)
          .show();
    } catch (Exception e) {
      error(e);
    }
  }

  void integrity() {
    StringBuilder s =
        new StringBuilder()
            .append(base.assigned.size())
            .append(" assigned surveys and snapshots\n")
            .append(base.contributing.size())
            .append(" surveys with contributing measurements\n")
            .append(base.snapshots)
            .append(" linked snapshots (membership only)\n")
            .append(base.rows - base.reportRows)
            .append(" measured journal rows\n")
            .append(base.reportRows)
            .append(" additional retained-report aggregates\n")
            .append(base.visits)
            .append(" distinct overlapping collection windows\n")
            .append(base.duplicates)
            .append(" native summaries suppressed where original beacons exist\n")
            .append(base.duplicateBle)
            .append(" BLE aggregates suppressed by exact local archive/session evidence\n")
            .append(base.excludedRows)
            .append(" excluded or cached rows\n")
            .append(base.unresolvedLinks)
            .append(" unresolved assignment links · ")
            .append(data.unresolvedRows)
            .append(" environmental rows with no resolvable survey\n")
            .append(data.unreadableReports)
            .append(" local reports could not be projected\n")
            .append("Calculated ")
            .append(when(calculated))
            .append("\n");
    for (String src : HistoricalSurveys.METHODS) {
      Set<String> ids = new HashSet<>();
      for (CumulativeSite.Identity x : base.identities.values())
        if (x.methods.contains(src)) ids.add(x.id);
      s.append("\n")
          .append(src)
          .append(" · ")
          .append(base.sources.getOrDefault(src, 0L))
          .append(" observations · ")
          .append(ids.size())
          .append(" exact identities");
    }
    Map<String, Set<String>> protocolIds = new TreeMap<>();
    for (CumulativeSite.Identity id : base.identities.values()) {
      int split = id.id.indexOf('|');
      if (split > 0)
        protocolIds.computeIfAbsent(id.id.substring(0, split), k -> new HashSet<>()).add(id.id);
    }
    for (Map.Entry<String, Set<String>> e : protocolIds.entrySet())
      s.append("\n")
          .append(e.getKey())
          .append(" · ")
          .append(e.getValue().size())
          .append(" distinct protocol identities");
    for (HistoricalSurveys.Survey v : base.assigned)
      if (!base.contributing.contains(v)) {
        s.append("\n\n")
            .append(v.title())
            .append(" · ")
            .append(
                v.snapshot
                    ? "snapshot membership only"
                    : v.rows == 0
                        ? v.status + " · no measured rows · " + v.limitation
                        : "all identities excluded");
      }
    s.append(
        "\n\n"
            + "Complete source windows only enter presence denominators. Monitor windows also need"
            + " measured matching frequency coverage.");
    showText("Baseline integrity", s.toString());
  }

  void identities(String type) {
    List<String> ids = new ArrayList<>();
    for (CumulativeSite.Identity x : base.identities.values())
      if ("All".equals(type)
          || ("Verified".equals(type)
              ? data.equipment.containsKey(x.id)
              : "Owned assets".equals(type)
                  ? base.ownedAssets.contains(data.asset.get(x.id))
                  : x.label.equals(type))) ids.add(x.id);
    idList(type, ids);
  }

  void idList(String title, Collection<String> ids) {
    entryList(
        title,
        new ArrayList<>(ids),
        id ->
            data.equipment.getOrDefault(
                    id, base.identities.containsKey(id) ? base.identities.get(id).name : "")
                + " · "
                + id,
        this::device);
  }

  void device(String id) {
    CumulativeSite.Identity x = base.identities.get(id);
    LinearLayout f = RegistryForms.form(this);
    ui.info(f, id);
    ui.button(f,"Leave unclassified · mark reviewed",false,()->
        single("note","review/"+loc+"/"+id,"reviewed","Reviewed exact identity at this location"));
    String[] radio=id.split("\\|",2);
    if(x!=null && radio.length==2 && !CumulativeSite.expected(state,loc).contains(id))
      ui.button(f,"Mark expected at "+place(),false,()->new AlertDialog.Builder(this)
        .setTitle("Expect this exact interface at "+place()+"?")
        .setMessage(id+"\nFuture observations will use this site expectation.")
        .setNegativeButton("Cancel",null).setPositiveButton("Mark expected",(dialog,which)->{
          String site=loc;
          worker.execute(()->{
            try{
              android.database.sqlite.SQLiteDatabase sql=db.getWritableDatabase();
              long ref=CanonicalSites.receipt(sql).getJSONObject("canonical").getLong(site);
              JSONArray changes=SiteChanges.diff(SiteChanges.members(sql,ref),Collections.singletonMap(id,x.last),Collections.emptySet());
              if(changes.length()>0)SiteChanges.apply(sql,ref,changes,false,0);
              runOnUiThread(()->{if(!isDestroyed()){EnvironmentEngine.get(this).invalidate();load(false);}});
            }catch(Exception e){runOnUiThread(()->error(e));}
          });
        }).show());
    if(radio.length==2)ui.button(f,"Link to known equipment",false,()->
        RegistryForms.assign(this,db,worker,radio[0],radio[1],new JSONObject(),()->load(true)));

    if (x != null) {
      ui.info(
          f,
          x.label
              + " · "
              + x.rows
              + " rows · "
              + x.samples
              + " samples · "
              + x.surveys.size()
              + " surveys · "
              + x.visits
              + " visits · "
              + x.days.size()
              + " days\n"
              + when(x.first)
              + " – "
              + when(x.last)
              + "\n"
              + (x.high == Integer.MIN_VALUE
                  ? "No signal measurements"
                  : "Median of survey medians "
                      + x.median()
                      + " dBm · "
                      + x.low
                      + " to "
                      + x.high
                      + " dBm · median absolute deviation "
                      + x.deviation()
                      + " dB"));
      for (String src : x.methods) {
        int[] n = x.presence.get(src);
        ui.info(
            f,
            src
                + " · covered in "
                + n[0]
                + " of "
                + n[1]
                + " eligible surveys"
                + (n[1] == 0
                    ? " · insufficient coverage"
                    : " · " + Math.round(100.0 * n[0] / n[1]) + "%"));
      }
      for (Map.Entry<String, TreeMap<Integer, Long>> method : x.methodMedians.entrySet())
        ui.info(
            f,
            method.getKey()
                + " · median of survey medians "
                + HistoricalSurveys.Stat.median(method.getValue()) / 2.0
                + " dBm");
      List<String> hours = new ArrayList<>();
      for (int h = 0; h < 24; h++)
        if (x.hours[h] > 0)
          hours.add(String.format(Locale.getDefault(), "%02d:00 (%d)", h, x.hours[h]));
      ui.info(f, "Local observation hours and row counts · " + String.join(", ", hours));
      ui.info(
          f,
          "Equipment association · "
              + data.equipment.getOrDefault(id, "Unclassified")
              + " · "
              + data.familiar.getOrDefault(id, "No familiarity declaration")
              + " · "
              + (CumulativeSite.expected(state, loc).contains(id)
                  ? "Expected here"
                  : "No site expectation"));
      ui.info(
          f,
          "Manufacturer clues · "
              + x.companies
              + "\nAdvertised services · "
              + x.services
              + "\nObserved MHz · "
              + x.channels);
    } else ui.info(f, "No contributing measurement in the selected location.");
    AlertDialog d =
        new AlertDialog.Builder(this)
            .setTitle(data.equipment.getOrDefault(id, "Identity evidence"))
            .setView(RegistryForms.scroll(this, f))
            .setNegativeButton("Close", null)
            .create();
    if (x != null)
      ui.button(
          f,
          "Every contributing survey",
          false,
          () -> {
            d.dismiss();
            showSurveys(x.surveys);
          });
    ui.button(
        f,
        "Set local classification",
        false,
        () -> {
          d.dismiss();
          classify(id);
        });
    if (id.startsWith("wifi|") || id.startsWith("ble|"))
      ui.button(
          f,
          state.anchors.getOrDefault(loc, Collections.emptySet()).contains(id)
              ? "Remove stationary evidence"
              : "Confirm this fixed installation",
          false,
          () -> {
            d.dismiss();
            String k = loc + "\n" + id;
            String val = LocationBook.before(state, "stationary", k).isEmpty() ? "yes" : "";
            new AlertDialog.Builder(this)
                .setTitle("Stationary location evidence")
                .setMessage(
                    "Use only an exact identity independently verified as a fixed installation at "
                        + place()
                        + ".")
                .setPositiveButton(
                    "Confirm",
                    (di, w) -> single("stationary", k, val, "Review stationary evidence"))
                .setNegativeButton("Cancel", null)
                .show();
          });
    d.show();
  }

  void classify(String id) {
    String[] choices = {
      "Inherit registry and history",
      "Verified owned",
      "Authorized",
      "Expected",
      "Familiar environmental",
      "Excluded"
    };
    new AlertDialog.Builder(this)
        .setTitle("Operator classification at " + place())
        .setItems(
            choices,
            (d, i) ->
                single(
                    "classification",
                    loc + "\n" + id,
                    i == 0 ? "" : choices[i],
                    "Classify site identity"))
        .setNegativeButton("Cancel", null)
        .show();
  }

  void single(String type, String key, String value, String why) {
    try {
      JSONArray edits = new JSONArray();
      LocationBook.change(edits, state, type, key, value);
      save(edits, why);
    } catch (Exception e) {
      error(e);
    }
  }

  void showSurveys(Collection<HistoricalSurveys.Survey> rows) {
    entryList(
        "Contributing evidence",
        new ArrayList<>(rows),
        s -> when(s.start()) + " · " + s.title() + " · " + s.rows + " rows",
        this::survey);
  }

  <T> void entryList(
      String title,
      List<T> items,
      java.util.function.Function<T, String> label,
      java.util.function.Consumer<T> tap) {
    if (items.isEmpty()) {
      showText(title, "No matching evidence.");
      return;
    }
    String[] labels = new String[items.size()];
    for (int i = 0; i < labels.length; i++) labels[i] = label.apply(items.get(i));
    new AlertDialog.Builder(this)
        .setTitle(title)
        .setItems(labels, (d, i) -> tap.accept(items.get(i)))
        .setNegativeButton("Back", null)
        .show();
  }

  void showText(String title, String msg) {
    new AlertDialog.Builder(this)
        .setTitle(title)
        .setMessage(msg)
        .setPositiveButton("Done", null)
        .show();
  }

  void error(Exception e) {
    showText(
        "Location action could not finish",
        e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
  }

  void revisions(boolean comparison) {
    entryList(
        "Cumulative revisions",
        state.revisions,
        r ->
            "Revision "
                + r.optLong("revision")
                + " · "
                + when(r.optLong("at"))
                + " · "
                + r.optString("reason"),
        r -> {
          if (!comparison) {
            showText("Revision " + r.optLong("revision"), r.optJSONArray("changes").toString());
            return;
          }
          entryList(
              "Compare with revision",
              state.revisions,
              q -> "Revision " + q.optLong("revision") + " · " + q.optString("reason"),
              q -> runCompare("revisions", r.optLong("revision"), q.optLong("revision"), null));
        });
  }

  void compare() {
    String[] modes = {
      "Live versus location",
      "Selected survey versus location",
      "Today versus previous history",
      "Daytime versus nighttime",
      "Last 24 hours versus previous seven days",
      "Last seven days versus previous 30 days",
      "Compare cumulative revisions"
    };
    new AlertDialog.Builder(this)
        .setTitle("Compare " + place())
        .setItems(
            modes,
            (d, i) -> {
              if (i == 6) {
                revisions(true);
                return;
              }
              if (i == 1) {
                entryList(
                    "Choose held-out survey",
                    data.ordered(),
                    s -> when(s.start()) + " · " + s.title(),
                    s -> runCompare("survey", 0, 0, s));
                return;
              }
              runCompare(
                  new String[] {"live", "", "today", "daynight", "day", "week"}[i], 0, 0, null);
            })
        .setNegativeButton("Cancel", null)
        .show();
  }

  void runCompare(String mode, long r1, long r2, HistoricalSurveys.Survey picked) {
    if (busy) return;
    if ("live".equals(mode)) {
      busy = true;
      int pending = ++ticket;
      body.removeAllViews();
      ui.info(body, "Requesting a current receiver frame…");
      EnvironmentEngine.get(this)
          .freeze(
              held -> {
                if (isDestroyed() || pending != ticket) return;
                busy = false;
                if (held == null
                    || !RfEvidence.recent(
                        held.state.generated, System.currentTimeMillis(), 15000)) {
                  render();
                  showText(
                      "Live comparison",
                      "A current receiver frame is unavailable. Open Live and check receiver"
                          + " health.");
                  return;
                }
                compareFrame(mode, r1, r2, picked, held.state);
              });
      return;
    }
    compareFrame(mode, r1, r2, picked, null);
  }

  private void compareFrame(
      String mode, long r1, long r2, HistoricalSurveys.Survey picked, EnvironmentState live) {
    List<HistoricalSurveys.Survey> all = CumulativeSite.members(data, state, loc);
    busy = true;
    int token = ++ticket;
    body.removeAllViews();
    ui.info(body, "Comparing original measurement windows…");
    worker.execute(
        () -> {
          try {
            CumulativeSite past, current;
            String note = "";
            long now = System.currentTimeMillis();
            long day = 86400000L;
            if ("revisions".equals(mode)) {
              LocationBook.State a = LocationBook.read(db.getReadableDatabase(), r1),
                  b = LocationBook.read(db.getReadableDatabase(), r2);
              HistoricalSurveys first = new HistoricalSurveys(), second = new HistoricalSurveys();
              first.indexedUntil = a.updated;
              second.indexedUntil = b.updated;
              first.load(
                  db.getReadableDatabase(),
                  Collections.emptyList(),
                  0,
                  Long.MAX_VALUE,
                  0,
                  a.watermark, a);
              second.load(
                  db.getReadableDatabase(),
                  Collections.emptyList(),
                  0,
                  Long.MAX_VALUE,
                  0,
                  b.watermark, b);
              past = new CumulativeSite(first, a, loc, CumulativeSite.members(first, a, loc));
              current = new CumulativeSite(second, b, loc, CumulativeSite.members(second, b, loc));
              note =
                  "Membership, site expectations and original journal rows as of each revision."
                      + " Equipment labels reflect the current registry.";
            } else if ("survey".equals(mode) || "live".equals(mode)) {
              HistoricalSurveys.Survey active = picked;
              if ("live".equals(mode)) {
                if (live == null || !RfEvidence.recent(live.generated, now, 15000))
                  throw new IllegalStateException(
                      "Open Live and receive current measurements first.");
                active = liveSurvey(live);
                if (active.rows == 0)
                  throw new IllegalStateException(
                      "No fresh environmental measurements are available. Start a receiver from"
                          + " Live and retry.");
                note = "Live receiver snapshot. Absence requires independent coverage.";
              }
              final HistoricalSurveys.Survey held = active;
              all.removeIf(
                  s ->
                      s.id.equals(held.id) || (s.start() <= held.end() && held.start() <= s.end()));
              past = new CumulativeSite(data, state, loc, all);
              current = new CumulativeSite(data, state, loc, Collections.singletonList(active));
            } else {
              long edge =
                  "today".equals(mode)
                      ? LocalDate.now().atStartOfDay(data.zone).toInstant().toEpochMilli()
                      : now - ("week".equals(mode) ? 7 : 1) * day;
              long start = "today".equals(mode) ? 0 : edge - ("week".equals(mode) ? 30 : 7) * day;
              HistoricalSurveys a = new HistoricalSurveys(), b = new HistoricalSurveys();
              if ("daynight".equals(mode)) {
                a.load(db.getReadableDatabase(), Collections.emptyList(), 0, now, 2);
                b.load(db.getReadableDatabase(), Collections.emptyList(), 0, now, 1);
                note = "Receiver local hours. Daytime 07:00–18:59. Nighttime 19:00–06:59.";
              } else {
                a.load(db.getReadableDatabase(), Collections.emptyList(), start, edge, 0);
                b.load(db.getReadableDatabase(), Collections.emptyList(), edge, now + 1, 0);
              }
              past = new CumulativeSite(a, state, loc, CumulativeSite.members(a, state, loc));
              current = new CumulativeSite(b, state, loc, CumulativeSite.members(b, state, loc));
            }
            List<String> diff = CumulativeSite.differences(past, current);
            String t =
                note
                    + "\nReference "
                    + past.rows
                    + " measured rows · comparison "
                    + current.rows
                    + " rows";
            runOnUiThread(
                () -> {
                  if (isDestroyed() || token != ticket) return;
                  busy = false;
                  render();
                  entryList(t, diff, x -> x, x -> showText("Comparison evidence", x));
                });
          } catch (Exception e) {
            runOnUiThread(
                () -> {
                  if (isDestroyed() || token != ticket) return;
                  busy = false;
                  render();
                  error(e);
                });
          }
        });
  }

  static HistoricalSurveys.Survey liveSurvey(EnvironmentState e) {
    HistoricalSurveys.Survey s = new HistoricalSurveys.Survey("live");
    s.status = "current frame";
    s.first = e.generated;
    s.last = e.generated;
    for (List<JSONObject> readings : e.sourcesByIdentity.values())
      for (JSONObject r : readings) {
        String src = r.optString("src");
        if (!HistoricalSurveys.METHODS.contains(src)) continue;
        String id =
            AssetRegistry.protocol(src) + "|" + r.optString("addr").toUpperCase(Locale.ROOT);
        long at = r.optLong("at");
        s.first = Math.min(s.first, at);
        s.methods.add(src);
        HistoricalSurveys.Stat x = s.identities.computeIfAbsent(id, HistoricalSurveys.Stat::new);
        ZonedDateTime t = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault());
        x.add(
            at,
            r.has("rssi") ? r.optDouble("rssi") : null,
            t.toLocalDate().toString(),
            t.getHour());
        x.sourceSignal(src, r.has("rssi") ? r.optDouble("rssi") : null);
        x.methods.add(src);
        x.samples++;
        s.rows++;
        s.samples++;
        x.name = r.optString("name");
        if (r.has("mhz")) x.frequencies.add(r.optInt("mhz"));
        s.idsBySource.computeIfAbsent(src, k -> new HashSet<>()).add(id);
        s.countsBySource.computeIfAbsent(src, k -> new HashMap<>()).merge(id, 1L, Long::sum);
        s.rowsBySource.merge(src, 1L, Long::sum);
      }
    return s;
  }

  void charts() {
    String[] modes = {
      "Hourly measurements",
      "Survey coverage and presence",
      "Survey RSSI peaks",
      "New and familiar identities",
      "Changes since previous revision"
    };
    new AlertDialog.Builder(this)
        .setTitle("Location charts")
        .setItems(
            modes,
            (d, i) -> {
              if (i == 4) {
                if (state.revisions.size() < 2) {
                  showText(modes[i], "Two saved revisions are required.");
                  return;
                }
                runCompare("revisions", state.revision - 1, state.revision, null);
                return;
              }
              LinearLayout f = RegistryForms.form(this);
              ui.info(f, place() + " · tap a bar for supporting survey or identity evidence.");
              List<String> names = new ArrayList<>();
              List<Long> nums = new ArrayList<>();
              List<Runnable> actions = new ArrayList<>();
              if (i == 0) {
                for (int h = 0; h < 24; h++) {
                  int hour = h;
                  names.add(String.format(Locale.ROOT, "%02d:00", h));
                  nums.add(base.hours[h]);
                  actions.add(
                      () -> {
                        List<HistoricalSurveys.Survey> s = new ArrayList<>();
                        for (HistoricalSurveys.Survey v : base.contributing)
                          if (v.hour[hour] > 0) s.add(v);
                        showSurveys(s);
                      });
                }
              } else if (i == 3) {
                for (Map.Entry<String, Integer> row : base.classes.entrySet()) {
                  names.add(row.getKey());
                  nums.add(row.getValue().longValue());
                  actions.add(() -> identities(row.getKey()));
                }
              } else
                for (HistoricalSurveys.Survey s : base.contributing) {
                  if (i == 2 && s.strongest == Integer.MIN_VALUE) continue;
                  names.add(when(s.start()) + " · " + s.title());
                  nums.add(i == 1 ? (long) s.identities.size() : (long) s.strongest);
                  actions.add(() -> survey(s));
                }
              long max = 1;
              for (long n : nums) max = Math.max(max, i == 2 ? n + 160 : n);
              for (int n = 0; n < names.size(); n++) {
                long val = nums.get(n);
                ui.button(
                    f, names.get(n) + " · " + val + (i == 2 ? " dBm" : ""), false, actions.get(n));
                ProgressBar bar =
                    new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
                bar.setMax(100);
                bar.setProgress((int) ((i == 2 ? val + 160 : val) * 100 / max));
                f.addView(bar);
              }
              new AlertDialog.Builder(this)
                  .setTitle(modes[i])
                  .setView(RegistryForms.scroll(this, f))
                  .setPositiveButton("Close", null)
                  .show();
            })
        .setNegativeButton("Back", null)
        .show();
  }
}
