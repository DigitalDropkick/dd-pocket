package com.digitaldropkick.pocket;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.*;
import android.view.*;
import java.util.*;
import java.util.function.LongConsumer;

/**
 * Journal record counts by measured timestamp. Fixed horizontal scale across every receiver lane.
 */
final class SurveyTimeline extends View {
  static final int BINS = 72;

  static final class Summary {
    final long first, last;
    final Map<String, long[][]> series = new TreeMap<>();
    long total, measured;

    Summary(long first, long last) {
      this.first = first;
      this.last = last;
    }

    int column(long at) {
      return (int)
          Math.max(
              0, Math.min(BINS - 1, (double) (at - first) * BINS / Math.max(1, last - first + 1)));
    }

    void add(String src, int index, long all, long rf) {
      long[][] bins = series.computeIfAbsent(src, k -> new long[BINS][2]);
      bins[index][0] += all;
      bins[index][1] += rf;
      total += all;
      measured += rf;
    }

    long peakTime() {
      int best = 0;
      long max = 0;
      for (int i = 0; i < BINS; i++) {
        long n = 0;
        for (long[][] bins : series.values()) n += bins[i][1];
        if (n > max) {
          max = n;
          best = i;
        }
      }
      return first + (long) ((last - first) * (best + .5) / BINS);
    }

    static Summary read(SQLiteDatabase db, String sid, long first, long last) {
      Summary s = new Summary(first, last);
      String query =
          "SELECT src,min(71,cast((t-?1)*72.0/?2 as integer)) b,count(*),sum(case when category in "
              + ObservationWindow.MEASURED
              + " then 1 else 0 end) FROM observation WHERE sid=?3 AND t between ?1 and ?4 GROUP BY"
              + " src,b";
      try (Cursor c =
          db.rawQuery(
              query,
              new String[] {"" + first, "" + Math.max(1, last - first + 1), sid, "" + last})) {
        while (c.moveToNext()) s.add(c.getString(0), c.getInt(1), c.getLong(2), c.getLong(3));
      }
      return s;
    }
  }

  final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
  final LongConsumer seek;
  Summary summary;
  long cursor;

  SurveyTimeline(Context c, LongConsumer seek) {
    super(c);
    this.seek = seek;
    setFocusable(true);
    setClickable(true);
    setContentDescription(
        "Whole survey activity timeline. Use the historical session slider to seek.");
  }

  float d(float v) {
    return v * getResources().getDisplayMetrics().density;
  }

  void set(Summary s) {
    summary = s;
    requestLayout();
    invalidate();
  }

  void playhead(long at) {
    cursor = at;
    invalidate();
  }

  protected void onMeasure(int w, int h) {
    setMeasuredDimension(
        MeasureSpec.getSize(w),
        (int) d(24 + 24 * (summary == null ? 1 : Math.max(1, summary.series.size()))));
  }

  protected void onDraw(Canvas c) {
    c.drawColor(RfPlot.PANEL);
    if (summary == null || summary.series.isEmpty()) return;
    int idx = 0;
    float label = Math.min(d(94), getWidth() * .4f), step = (getWidth() - label) / BINS;
    p.setTextSize(d(11));
    p.setTypeface(Typeface.MONOSPACE);
    for (Map.Entry<String, long[][]> e : summary.series.entrySet()) {
      long[][] bins = e.getValue();
      long max = 1;
      for (long[] b : bins) max = Math.max(max, b[0]);
      float y = d(8 + 24 * idx++);
      p.setColor(RfPlot.TEXT);
      c.drawText(e.getKey().replace("Bluetooth ", "BT "), d(3), y + d(13), p);
      for (int i = 0; i < BINS; i++) {
        long[] b = bins[i];
        if (b[0] == 0) continue;
        float x = label + i * step;
        p.setColor(RfPlot.DIM);
        p.setAlpha(130);
        c.drawRect(
            x,
            y + d(17) * (1 - (float) (Math.log1p(b[0]) / Math.log1p(max))),
            x + step,
            y + d(17),
            p);
        if (b[1] > 0) {
          p.setColor(RfPlot.color(e.getKey()));
          c.drawRect(
              x,
              y + d(17) * (1 - (float) (Math.log1p(b[1]) / Math.log1p(max))),
              x + step,
              y + d(17),
              p);
        }
      }
    }
    float x = label + step * summary.column(cursor);
    p.setColor(RfPlot.TEXT);
    p.setStrokeWidth(d(2));
    c.drawLine(x, 0, x, getHeight(), p);
  }

  public boolean performClick() {
    super.performClick();
    return true;
  }

  public boolean onTouchEvent(MotionEvent e) {
    if (e.getAction() == MotionEvent.ACTION_UP && summary != null) {
      float label = Math.min(d(94), getWidth() * .4f);
      if (e.getX() >= label) {
        float f = Math.max(0, Math.min(1, (e.getX() - label) / Math.max(1, getWidth() - label)));
        seek.accept(summary.first + (long) (f * (summary.last - summary.first)));
      }
      performClick();
    }
    return true;
  }
}
