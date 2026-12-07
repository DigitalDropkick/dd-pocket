package com.digitaldropkick.pocket;

import java.util.*;

/** Signal evidence at one receiver for one exact interface. All times use the observation clock. */
final class FinderSignal {
  enum State {
    STRONGER("Stronger"),
    WEAKER("Weaker"),
    STABLE("Stable"),
    INSUFFICIENT("Insufficient evidence"),
    LOST("Signal lost");
    final String label;

    State(String label) {
      this.label = label;
    }
  }

  static final class Sample {
    final long at;
    final double dbm;

    Sample(long at, double dbm) {
      this.at = at;
      this.dbm = dbm;
    }
  }

  static final class Result {
    State state = State.INSUFFICIENT;
    double raw = Double.NaN,
        fast = Double.NaN,
        slow = Double.NaN,
        low = Double.NaN,
        high = Double.NaN,
        baseline = Double.NaN,
        best = Double.NaN,
        sustained = Double.NaN;
    long last, first, bestAt;
    int samples, bins;
    String quality = "Waiting for measurements";

    boolean reliable() {
      return state != State.INSUFFICIENT && state != State.LOST;
    }
  }

  static long binMs(String src) {
    if (RfEvidence.WIFI.equals(src)) return 5000;
    if (RfEvidence.LORA.equals(src)) return 3000;
    return 1000;
  }

  static long horizon(String src) {
    return Math.max(60000, 2 * RfEvidence.freshFor(src));
  }

  static double quantile(List<Double> values, double p) {
    List<Double> sorted = new ArrayList<>(values);
    Collections.sort(sorted);
    double idx = (sorted.size() - 1) * p;
    int lo = (int) idx, hi = (int) Math.ceil(idx);
    return sorted.get(lo) + (sorted.get(hi) - sorted.get(lo)) * (idx - lo);
  }

  private static final class Bin {
    final List<Double> values = new ArrayList<>();
    long at;
  }

  static Result at(String src, List<Sample> ordered, long now, long from) {
    Result out = new Result();
    TreeMap<Long, Bin> bins = new TreeMap<>();
    long step = binMs(src), fresh = RfEvidence.freshFor(src);
    for (Sample s : ordered) {
      if (s.at <= 0 || s.at > now || s.at < from || !RfEvidence.signal(src, s.dbm)) continue;
      Bin bin = bins.computeIfAbsent(s.at / step, k -> new Bin());
      bin.values.add(s.dbm);
      bin.at = Math.max(bin.at, s.at);
      if (s.at >= out.last) {
        out.last = s.at;
        out.raw = s.dbm;
      }
    }
    if (bins.isEmpty()) return out;
    List<Double> recent = new ArrayList<>();
    long previous = 0;
    int direction = 0, confirmations = 0, active = 0;
    for (Bin b : bins.values()) {
      long dt = b.at - previous;
      if (previous == 0 || dt > fresh) {
        out.fast = Double.NaN;
        out.slow = Double.NaN;
        out.first = b.at;
        out.bins = 0;
        out.samples = 0;
        out.sustained = Double.NaN;
        out.low = out.high = Double.NaN;
        recent.clear();
        active = direction = confirmations = 0;
      }
      previous = b.at;
      out.bins++;
      out.samples += b.values.size();
      double med = quantile(b.values, .5);
      recent.add(med);
      if (recent.size() > 7) recent.remove(0);
      double mid = quantile(recent, .5);
      List<Double> deviations = new ArrayList<>();
      for (double d : recent) deviations.add(Math.abs(d - mid));
      double spread = 1.4826 * quantile(deviations, .5);
      // Within-bin scatter matters too when a dense receiver delivers a burst.
      spread = Math.max(spread, (quantile(b.values, .75) - quantile(b.values, .25)) / 1.349);
      double fastTau = step * (2.2 + Math.min(4, spread / 2.5));
      if (!Double.isFinite(out.fast)) {
        out.fast = out.slow = med;
      } else {
        out.fast += (1 - Math.exp(-dt / fastTau)) * (med - out.fast);
        out.slow += (1 - Math.exp(-dt / (step * 14.0))) * (med - out.slow);
      }
      double uncertainty = Math.max(1.5, spread) + Math.min(5, Math.max(0, dt / (double) step - 1));
      out.low = out.fast - uncertainty;
      out.high = out.fast + uncertainty;
      if (out.bins >= 3 && b.at - out.first >= 2 * step) {
        out.sustained = quantile(recent.subList(recent.size() - 3, recent.size()), .5);
        if (!Double.isFinite(out.baseline)) out.baseline = out.sustained;
        if (!Double.isFinite(out.best) || out.sustained > out.best) {
          out.best = out.sustained;
          out.bestAt = b.at;
        }
        double diff = out.fast - out.slow, threshold = Math.max(4, Math.min(12, spread * 1.5));
        int vote = diff >= threshold ? 1 : diff <= -threshold ? -1 : 0;
        confirmations = (vote != 0 && vote == direction) ? confirmations + 1 : (vote == 0 ? 0 : 1);
        direction = vote;
        if (confirmations >= 2) active = vote;
        if (active != 0 && active * diff < threshold * .5) active = 0;
      }
    }
    long age = now - out.last;
    if (age > fresh) {
      out.state = State.LOST;
      out.quality = "No fresh measurements";
      return out;
    }
    if (out.bins < 3 || out.last - out.first < 2 * step) {
      out.quality = "Need three separate measurement intervals";
      return out;
    }
    if (age > fresh / 2) {
      out.quality = "Last reading is aging";
      return out;
    }
    double density = Math.min(1., out.bins / (1. + (out.last - out.first) / (double) step));
    double width =
        (out.high - out.low) / 2 + Math.min(5, age / (double) step * .35) + (1 - density) * 4;
    out.low = out.fast - width;
    out.high = out.fast + width;
    out.state = active > 0 ? State.STRONGER : active < 0 ? State.WEAKER : State.STABLE;
    out.quality =
        width <= 4 && density >= .5 && out.bins >= 5
            ? "Consistent readings"
            : width >= 8 || density < .25 ? "Variable or sparse readings" : "Moderate consistency";
    return out;
  }

  private FinderSignal() {}
}
