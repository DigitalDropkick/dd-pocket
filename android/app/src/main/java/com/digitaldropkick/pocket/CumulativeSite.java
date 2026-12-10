package com.digitaldropkick.pocket;

import java.time.*;
import java.util.*;

/** A site measurement projection. Source frequency and eligibility are evaluated independently. */
final class CumulativeSite {
  static final class Identity {
    final String id;
    final List<HistoricalSurveys.Survey> surveys = new ArrayList<>();
    final Set<String> methods = new TreeSet<>(),
        days = new TreeSet<>(),
        companies = new TreeSet<>(),
        services = new TreeSet<>(),
        configs = new TreeSet<>();
    final Set<Integer> channels = new TreeSet<>();
    final TreeMap<Integer, Long> medians = new TreeMap<>();
    final Map<String, int[]> presence = new HashMap<>();
    final Map<String, TreeMap<Integer, Long>> methodMedians = new TreeMap<>();
    final long[] hours = new long[24];
    long first = Long.MAX_VALUE, last, rows, samples;
    int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE, visits;
    String name = "", label = "";
    long nameTime;

    Identity(String id) {
      this.id = id;
    }

    double median() {
      return HistoricalSurveys.Stat.median(medians) / 2.0;
    }

    double deviation() {
      double mid = median();
      if (!Double.isFinite(mid)) return Double.NaN;
      List<Double> offsets = new ArrayList<>();
      for (Map.Entry<Integer, Long> e : medians.entrySet())
        for (long i = 0; i < e.getValue(); i++) offsets.add(Math.abs(e.getKey() / 2.0 - mid));
      return Advertisement.median(offsets);
    }
  }

  static final class Hint {
    final String level, why;

    Hint(String l, String w) {
      level = l;
      why = w;
    }

    public String toString() {
      return level + " · " + why;
    }
  }

  final HistoricalSurveys book;
  final LocationBook.State state;
  final String site;
  final Map<String, Identity> identities = new TreeMap<>();
  final List<HistoricalSurveys.Survey> assigned = new ArrayList<>(),
      contributing = new ArrayList<>();
  final Set<String> verifiedAssets = new HashSet<>(),
      ownedAssets = new HashSet<>(),
      days = new TreeSet<>();
  final Set<String> missing = new TreeSet<>(), insufficient = new TreeSet<>();
  final Map<String, Integer> classes = new TreeMap<>();
  final Map<String, Long> sources = new TreeMap<>();
  final long[] hours = new long[24];
  long rows, reportRows, excludedRows, duplicates, duplicateBle, snapshots, unresolvedLinks;
  int visits;

  CumulativeSite(
      HistoricalSurveys b,
      LocationBook.State s,
      String loc,
      Collection<HistoricalSurveys.Survey> selection) {
    book = b;
    state = s;
    site = loc;
    Set<String> expectations = expected(s, loc);
    for (HistoricalSurveys.Survey v : selection) {
      assigned.add(v);
      duplicates += v.duplicates;
      duplicateBle += v.duplicateBle;
      excludedRows += v.excluded;
      if (v.snapshot) {
        snapshots++;
        continue;
      }
      if (v.rows == 0) continue;
      long count = 0;
      for (Map.Entry<String, HistoricalSurveys.Stat> entry : v.identities.entrySet()) {
        String id = entry.getKey();
        HistoricalSurveys.Stat item = entry.getValue();
        if ("Excluded".equals(s.classify(loc, id))) {
          excludedRows += item.rows;
          continue;
        }
        Identity x = identities.computeIfAbsent(id, Identity::new);
        count += item.rows;
        reportRows += item.reportRows;
        x.rows += item.rows;
        x.samples += item.samples;
        x.surveys.add(v);
        x.first = Math.min(x.first, item.first);
        x.last = Math.max(x.last, item.last);
        x.days.addAll(item.days);
        days.addAll(item.days);
        x.low = Math.min(x.low, item.weakest);
        x.high = Math.max(x.high, item.strongest);
        double median = HistoricalSurveys.Stat.median(item.signals);
        if (Double.isFinite(median)) x.medians.merge((int) Math.round(2 * median), 1L, Long::sum);
        for (Map.Entry<String, TreeMap<Integer, Long>> method : item.signalsByMethod.entrySet()) {
          double mid = HistoricalSurveys.Stat.median(method.getValue());
          if (Double.isFinite(mid))
            x.methodMedians
                .computeIfAbsent(method.getKey(), k -> new TreeMap<>())
                .merge((int) Math.round(mid * 2), 1L, Long::sum);
        }
        x.channels.addAll(item.frequencies);
        x.services.addAll(item.services);
        x.companies.addAll(item.companies);
        x.configs.addAll(item.configs);
        if (!item.name.isEmpty() && item.nameTime >= x.nameTime) {
          x.name = item.name;
          x.nameTime = item.nameTime;
        }
        x.methods.addAll(item.methods);
        for (int hour = 0; hour < 24; hour++) {
          x.hours[hour] += item.byHour[hour];
          hours[hour] += item.byHour[hour];
        }
      }
      // Each normalized survey segment has a single receiver, except true combined sessions.
      for (Map.Entry<String, Long> entry : v.rowsBySource.entrySet()) {
        long n = entry.getValue();
        for (String id : v.idsBySource.getOrDefault(entry.getKey(), Collections.emptySet()))
          if ("Excluded".equals(s.classify(loc, id)))
            n -= v.countsBySource.get(entry.getKey()).getOrDefault(id, 0L);
        sources.merge(entry.getKey(), Math.max(0, n), Long::sum);
      }
      if (count > 0) {
        contributing.add(v);
        rows += count;
      }
    }
    visits = HistoricalSurveys.visits(contributing);
    for (Identity x : identities.values()) {
      x.visits = HistoricalSurveys.visits(x.surveys);
      String manual = s.classify(loc, x.id);
      x.label =
          !manual.isEmpty()
              ? manual
              : b.equipment.containsKey(x.id)
                  ? "Verified registry association"
                  : expectations.contains(x.id)
                      ? "Expected"
                      : b.familiar.containsKey(x.id)
                          ? "Familiar environmental"
                          : x.visits >= 3
                              ? "Recurring unidentified"
                              : x.visits >= 2 ? "Occasional" : "First observed in selection";
      if (b.asset.containsKey(x.id)) {
        verifiedAssets.add(b.asset.get(x.id));
        if ("Verified owned".equals(manual) || "My device".equals(b.familiar.get(x.id)))
          ownedAssets.add(b.asset.get(x.id));
      }
      classes.merge(x.label, 1, Integer::sum);
      for (String src : x.methods) {
        int in = 0, total = 0;
        for (HistoricalSurveys.Survey v : contributing)
          if (v.eligible(src, x.channels)) {
            total++;
            if (v.idsBySource.getOrDefault(src, Collections.emptySet()).contains(x.id)) in++;
          }
        x.presence.put(src, new int[] {in, total});
      }
    }
    for (String id : expectations)
      if (!identities.containsKey(id) && !"Excluded".equals(s.classify(loc, id))) {
        if (eligibleFor(id)) missing.add(id);
        else insufficient.add(id);
      }
    for (String id : union(s.assign.keySet(), s.inherited.keySet()))
      if (loc.equals(s.location(id)) && !b.surveys.containsKey(id)) unresolvedLinks++;
  }

  private static Set<String> union(Set<String> a, Set<String> b) {
    Set<String> r = new HashSet<>(a);
    r.addAll(b);
    return r;
  }

  boolean eligibleFor(String id) {
    String protocol = id.split("\\|", 2)[0];
    Set<Integer> frequencies = new HashSet<>();
    for (HistoricalSurveys.Survey v : book.surveys.values())
      if (v.identities.containsKey(id)) frequencies.addAll(v.identities.get(id).frequencies);
    for (HistoricalSurveys.Survey v : contributing)
      for (String src : HistoricalSurveys.METHODS)
        if (protocol.equals(AssetRegistry.protocol(src)) && v.eligible(src, frequencies))
          return true;
    return false;
  }

  static Set<String> expected(LocationBook.State s, String loc) {
    Set<String> ids = new HashSet<>(s.expected.getOrDefault(loc, Collections.emptySet()));
    String prefix = loc + "\n";
    for (Map.Entry<String, String> entry : s.classification.entrySet())
      if (entry.getKey().startsWith(prefix) && "Expected".equals(entry.getValue()))
        ids.add(entry.getKey().substring(prefix.length()));
    return ids;
  }

  static List<HistoricalSurveys.Survey> members(
      HistoricalSurveys book, LocationBook.State state, String site) {
    List<HistoricalSurveys.Survey> out = new ArrayList<>();
    for (HistoricalSurveys.Survey s : book.ordered())
      if (site.equals(book.location(state,s.id))) out.add(s);
    return out;
  }

  static Hint suggest(
      HistoricalSurveys.Survey s, HistoricalSurveys book, LocationBook.State state, String loc) {
    if (s.snapshot)
      return new Hint(
          "Insufficient evidence", "Snapshot membership can be attached by operator review");
    if (s.gpsUncertain.contains(loc))
      return new Hint("Uncertain", "Receiver accuracy overlaps the footprint boundary");
    if (s.gpsPlaces.contains(loc) && !s.gpsEdges.contains(loc))
      return new Hint("Strong match", "Accurate receiver GPS inside this footprint");
    if (s.gpsEdges.contains(loc) && s.gpsPlaces.contains(loc))
      return new Hint("Uncertain", "Receiver fixes cross the footprint");
    if (s.gpsEdges.contains(loc) && !s.gpsPlaces.contains(loc))
      return new Hint("Likely elsewhere", "Usable receiver fixes outside this footprint");
    Set<String> explicit = state.anchors.getOrDefault(loc, Collections.emptySet());
    Set<String> matching = new HashSet<>(s.identities.keySet());
    matching.retainAll(explicit);
    int aps = 0;
    for (String id : matching) if (id.startsWith("wifi|")) aps++;
    int fingerprint = 0;
    boolean overlaps = false;
    for (HistoricalSurveys.Survey ref : book.surveys.values()) {
      if (ref.id.equals(s.id)
          || ref.snapshot
          || ref.rows == 0
          || !loc.equals(book.location(state,ref.id))) continue;
      if (s.start() <= ref.end() && ref.start() <= s.end()) overlaps = true;
      int shared = 0;
      for (String id : s.identities.keySet())
        if (id.startsWith("wifi|") && ref.identities.containsKey(id)) shared++;
      fingerprint = Math.max(fingerprint, shared);
    }
    if (aps >= 2)
      return new Hint("Strong match", aps + " operator-confirmed stationary BSSIDs match");
    if (fingerprint >= 2 || matching.size() >= 2)
      return new Hint(
          "Probable match",
          fingerprint
              + " shared BSSIDs with a confirmed survey · "
              + matching.size()
              + " stationary identities");
    if (!s.hint.isEmpty() && s.hint.trim().equalsIgnoreCase(loc))
      return new Hint("Probable match", "Original operator site label matches");
    if (overlaps)
      return new Hint("Probable match", "Time overlaps a reviewed survey at this location");
    if (!matching.isEmpty() || fingerprint == 1)
      return new Hint("Uncertain", "One matching stationary identity or BSSID");
    return new Hint(
        "Insufficient evidence",
        s.gps == 0
            ? "No decisive fingerprint or usable receiver GPS"
            : "No decisive fingerprint for this place");
  }

  static List<String> differences(CumulativeSite old, CumulativeSite now) {
    List<String> lines = new ArrayList<>();
    for (Identity x : now.identities.values()) {
      Identity before = old.identities.get(x.id);
      String name = now.book.equipment.getOrDefault(x.id, x.name);
      if (before == null) {
        lines.add("New to reference · " + name + " · " + x.id);
        continue;
      }
      if (x.visits >= 3 && before.visits < 3) lines.add("Newly recurring · " + x.id);
      if (x.visits >= 3 && !now.book.asset.containsKey(x.id))
        lines.add("Persistent unidentified · " + x.id + " · " + x.visits + " visits");
      if (Double.isFinite(x.median())
          && Double.isFinite(before.median())
          && Math.abs(x.median() - before.median()) >= 10)
        lines.add(
            "Signal median changed · "
                + x.id
                + " · "
                + before.median()
                + " to "
                + x.median()
                + " dBm");
      if (!before.services.equals(x.services))
        lines.add("Advertised service evidence changed · " + x.id);
      if (!before.channels.equals(x.channels) || !before.configs.equals(x.configs))
        lines.add("Channel or announced configuration changed · " + x.id);
      if (!x.label.equals(before.label))
        lines.add("Classification changed · " + x.id + " · " + before.label + " → " + x.label);
    }
    for (String id : old.identities.keySet())
      if (!now.identities.containsKey(id) && expected(now.state, now.site).contains(id)) {
        lines.add(
            (now.eligibleFor(id)
                    ? "Expected, not observed in covered windows"
                    : "Expected, insufficient matching coverage")
                + " · "
                + id);
      }
    if (lines.isEmpty()) lines.add("No differences supported by these selections.");
    return lines;
  }
}
