package com.digitaldropkick.pocket;

import java.util.*;
import org.json.*;

/**
 * Bounded display evidence. Receivers and address roles are part of every series key. The durable
 * journal owns the original samples. Bins count dated measurement rows.
 */
final class SignalHistory {
  static final long KEEP = 900_000, STEP = 3_000;
  static final int MAX_TRACKS = 1024, MAX_BINS = 32_000;
  static final String LOCAL = "Pocket handset";
  final LinkedHashMap<String, Track> tracks = new LinkedHashMap<>(64, .75f, true);
  private int bins;
  private long trimmed, nextSweep;

  static String receiver(JSONObject e) {
    String direct = e.optString("receiver_id");
    if (!direct.isEmpty()) return direct;
    return RfEvidence.LORA.equals(e.optString("src"))
        ? e.optString("receiver_node", "USB receiver unspecified")
        : LOCAL;
  }

  static String key(JSONObject e) {
    String key = receiver(e) + "\n" + e.optString("src") + "\n" + ObservationWindow.identity(e);
    return aggregate(e) ? key + "\naggregate" : key;
  }

  static boolean aggregate(JSONObject e) {
    String kind = e.optString("class");
    return "dwell".equals(kind) || "dwell_summary".equals(kind) || "historical_import".equals(kind);
  }

  static final class Bin {
    final long time;
    long first, last, count;
    double sum, min, max;

    Bin(long time) {
      this.time = time;
    }

    void add(long t, double value) {
      if (count == 0) {
        first = last = t;
        min = max = value;
      }
      first = Math.min(first, t);
      last = Math.max(last, t);
      min = Math.min(min, value);
      max = Math.max(max, value);
      sum += value;
      count++;
    }

    double mean() {
      return sum / count;
    }
  }

  static final class Track {
    final String key, identity, source, receiver;
    final TreeMap<Long, Bin> bins = new TreeMap<>();
    JSONObject last;
    long episodeStart, episodeLast;

    Track(JSONObject e) {
      key = key(e);
      identity = ObservationWindow.identity(e);
      source = e.optString("src");
      receiver = receiver(e);
    }
  }

  void promote(JSONObject saved) {
    Track tr = tracks.get(key(saved));
    if (tr != null && tr.last != null && saved.optString("key").equals(tr.last.optString("key")))
      tr.last = saved;
  }

  void clear() {
    tracks.clear();
    bins = 0;
    trimmed = 0;
    nextSweep = 0;
  }

  void accept(JSONObject e, long now) {
    accept(e, now, false);
  }

  void accept(JSONObject e, long now, boolean replay) {
    String src = e.optString("src"), kind = e.optString("class");
    long t = e.optLong("at");
    if (!RfEvidence.recent(t, now, KEEP)
        || !RfEvidence.signal(src, e.optDouble("rssi"))
        || !(RfEvidence.localRf(e)
            || replay && ("historical_import".equals(kind) || "dwell_summary".equals(kind)))
        || !replay && "dwell".equals(kind)
        || e.optBoolean("via_mqtt")
        || AssetRegistry.protocol(src).isEmpty()) return;
    prune(now);
    String k = key(e);
    Track tr = tracks.get(k);
    if (tr == null) {
      tr = new Track(e);
      tracks.put(k, tr);
    }
    if (tr.last == null || t >= tr.episodeLast) {
      if (tr.last == null || t - tr.episodeLast > RfEvidence.freshFor(src)) tr.episodeStart = t;
      tr.last = e;
      tr.episodeLast = t;
    } else if (t < tr.episodeStart && tr.episodeStart - t <= RfEvidence.freshFor(src))
      tr.episodeStart = t;
    long start = t - t % STEP;
    Bin b = tr.bins.get(start);
    if (b == null) {
      b = new Bin(start);
      tr.bins.put(start, b);
      bins++;
    }
    b.add(t, e.optDouble("rssi"));
    while (tracks.size() > MAX_TRACKS || bins > MAX_BINS) {
      Iterator<Track> it = tracks.values().iterator();
      Track old = it.next();
      bins -= old.bins.size();
      it.remove();
      trimmed++;
    }
  }

  private void prune(long now) {
    if (now < nextSweep) return;
    nextSweep = now + STEP;
    for (Iterator<Track> it = tracks.values().iterator(); it.hasNext(); ) {
      Track tr = it.next();
      while (!tr.bins.isEmpty() && tr.bins.firstEntry().getValue().last <= now - KEEP) {
        tr.bins.pollFirstEntry();
        bins--;
      }
      if (tr.bins.isEmpty()) it.remove();
    }
  }

  static final class Lane {
    final String key, id, src, receiver;
    final JSONObject row;
    final long episodeStart;
    // Each immutable point is first time, last time, mean, min, max and count.
    final double[][] points;

    Lane(Track tr, JSONObject latest, double[][] points) {
      key = tr.key;
      id = tr.identity;
      src = tr.source;
      receiver = tr.receiver;
      episodeStart = tr.episodeStart;
      row = latest;
      this.points = points;
    }

    long last() {
      return (long) points[points.length - 1][1];
    }

    int start(long from) {
      int n = 0;
      while (n < points.length && points[n][0] <= from) n++;
      return n;
    }
  }

  static final class Frame {
    final long at, evicted;
    final List<Lane> lanes;

    Frame(long at, long evicted, List<Lane> lanes) {
      this.at = at;
      this.evicted = evicted;
      this.lanes = lanes;
    }
  }

  // Called on UI copies only. A private operator label must never mask a conflict in a radar label.
  static void clearClaim(JSONObject row) {
    for (String field : new String[] {"asset_name", "asset_id", "known_hostname",
        "relationship", "label", "host_candidates"}) row.remove(field);
  }

  Frame snapshot(long now, EnvironmentState state) throws JSONException {
    prune(now);
    List<Lane> out = new ArrayList<>();
    // Registry membership shares a BSSID. Advertised evidence belongs to one measured frame.
    Map<String, JSONObject> measurements = new HashMap<>();
    if (state != null)
      for (JSONObject e : state.measurements) measurements.put(key(e), e);
    for (Track tr : tracks.values()) {
      if (tr.bins.isEmpty()
          || tr.last.optLong("at") <= now - KEEP
          || !RfEvidence.recent(tr.last.optLong("at"), now, KEEP)) continue;
      JSONObject row = new JSONObject(tr.last.toString());
      if (state != null) {
        JSONObject evidence = measurements.get(tr.key);
        if (evidence != null
            && evidence.optLong("at") == row.optLong("at")
            && evidence.optString("key").equals(row.optString("key")))
          for (String f :
              new String[] {
                "asset_id",
                "asset_name",
                "label",
                "relationship",
                "registry_confidence",
                "enrollment_change",
                "site_expected",
                "review_status"
              }) if (evidence.has(f)) row.put(f, evidence.get(f));
        String rank = row.optString("registry_confidence");
        if (row.has("enrollment_change") || "review".equals(rank) || "disputed".equals(rank))
          clearClaim(row);
      }
      double[][] pts = new double[tr.bins.size()][];
      int n = 0;
      for (Bin b : tr.bins.values())
        pts[n++] = new double[] {b.first, b.last, b.mean(), b.min, b.max, b.count};
      out.add(new Lane(tr, row, pts));
    }
    out.sort(Comparator.comparing(l -> l.key));
    return new Frame(now, trimmed, out);
  }

  static final class Reading {
    final Lane lane;
    final int first;
    final String pattern;
    final long count;
    final double level, spread;
    final boolean fresh, persistent, arrived, pass, changing;
    final long gapLimit;

    Reading(Lane lane, long at, long window) {
      this.lane = lane;
      double[][] p = lane.points;
      first = lane.start(at - window);
      int n = p.length - first;
      gapLimit = Math.max(12_000, RfEvidence.freshFor(lane.src));
      fresh = RfEvidence.recent(lane.last(), at, RfEvidence.freshFor(lane.src));
      long span = n == 0 ? 0 : lane.last() - (long) p[first][0];
      arrived = n > 0 && RfEvidence.recent(lane.episodeStart, at, 30_000);
      long c = 0;
      double low = Double.POSITIVE_INFINITY, high = Double.NEGATIVE_INFINITY;
      boolean gap = false;
      double sm = Double.NaN;
      for (int i = first; i < p.length; i++) {
        double[] point = p[i];
        c += (long) point[5];
        low = Math.min(low, point[3]);
        high = Math.max(high, point[4]);
        boolean restart = i == first || point[0] - p[i - 1][1] > gapLimit;
        if (restart) {
          if (i > first) gap = true;
          sm = point[2];
        } else sm += .35 * (point[2] - sm);
      }
      count = c;
      level = sm;
      spread = n == 0 ? 0 : high - low;
      // A lone spike or two advertisements do not describe a trend.
      double change = 0, peak = Double.NEGATIVE_INFINITY, left = 0, right = 0;
      boolean enough = n >= 6 && span >= 15_000;
      if (enough) {
        left = median3(p[first][2], p[first + 1][2], p[first + 2][2]);
        right = median3(p[p.length - 1][2], p[p.length - 2][2], p[p.length - 3][2]);
        for (int i = first + 2; i < p.length - 2; i++)
          peak = Math.max(peak, median3(p[i - 1][2], p[i][2], p[i + 1][2]));
        change = right - left;
      }
      pass =
          !aggregate(lane.row) && enough && !gap && n >= 8 && peak - left >= 9 && peak - right >= 9;
      changing = !aggregate(lane.row) && enough && !gap && (pass || Math.abs(change) >= 6);
      persistent = n >= 3 && lane.last() - lane.episodeStart >= 120_000 && !gap;
      pattern =
          aggregate(lane.row)
              ? "Saved aggregate"
              : n < 2
                  ? "One measured interval"
                  : gap
                      ? "Intermittent"
                      : !enough
                          ? "Limited history"
                          : pass
                              ? "Rise then fall"
                              : change >= 6
                                  ? "Strengthening"
                                  : change <= -6
                                      ? "Weakening"
                                      : spread >= 12 ? "Fluctuating" : "Stable";
    }
  }

  static double median3(double a, double b, double c) {
    return a + b + c - Math.max(a, Math.max(b, c)) - Math.min(a, Math.min(b, c));
  }
}
