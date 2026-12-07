package com.digitaldropkick.pocket;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.view.View;

/**
 * Normalized received power on a fixed dBm scale, with empirical spread and labeled reference
 * marks.
 */
final class FinderGauge extends View {
  private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final int ink;
  private FinderSignal.Result frame = new FinderSignal.Result();
  private double baseline = Double.NaN, best = Double.NaN, display = Double.NaN;
  private ValueAnimator animator;

  FinderGauge(Context c, String src) {
    super(c);
    ink = RfPlot.color(src);
    setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
  }

  void set(FinderSignal.Result result, double base, double strongest, boolean animate) {
    frame = result;
    baseline = base;
    best = strongest;
    double next = result.reliable() ? result.fast : Double.NaN;
    if (animator != null) animator.cancel();
    if (animate
        && Double.isFinite(display)
        && Double.isFinite(next)
        && Math.abs(display - next) > .25
        && ValueAnimator.areAnimatorsEnabled()) {
      animator = ValueAnimator.ofFloat((float) display, (float) next);
      animator.setDuration(260);
      animator.addUpdateListener(
          a -> {
            display = (float) a.getAnimatedValue();
            invalidate();
          });
      animator.start();
    } else {
      display = next;
      invalidate();
    }
  }

  protected void onDetachedFromWindow() {
    if (animator != null) animator.cancel();
    super.onDetachedFromWindow();
  }

  private static float angle(double dbm) {
    return (float) (145 + 250 * Math.max(0, Math.min(1, (dbm + 120) / 90)));
  }

  @Override
  protected void onDraw(Canvas canvas) {
    super.onDraw(canvas);
    float scale = Math.min(getWidth() / 310f, getHeight() / 185f);
    canvas.save();
    canvas.translate((getWidth() - 310 * scale) / 2, (getHeight() - 185 * scale) / 2);
    canvas.scale(scale, scale);
    float cx = 155, cy = 119, r = 91;
    RectF ring = new RectF(cx - r, cy - r, cx + r, cy + r);
    p.setStyle(Paint.Style.STROKE);
    p.setStrokeCap(Paint.Cap.ROUND);
    p.setStrokeWidth(12);
    p.setColor(0xff34454e);
    canvas.drawArc(ring, 145, 250, false, p);
    if (Double.isFinite(display)) {
      p.setColor(ink);
      canvas.drawArc(ring, 145, angle(display) - 145, false, p);
      p.setStrokeWidth(5);
      p.setColor(0xffdde9ea);
      canvas.drawArc(
          new RectF(cx - r - 12, cy - r - 12, cx + r + 12, cy + r + 12),
          angle(frame.low),
          angle(frame.high) - angle(frame.low),
          false,
          p);
    }
    marker(canvas, cx, cy, r, baseline, 0xffa9bfd0, false);
    marker(canvas, cx, cy, r, best, 0xffffcf7c, true);
    p.setStyle(Paint.Style.FILL);
    p.setTextAlign(Paint.Align.CENTER);
    p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    p.setTextSize(38);
    p.setColor(0xffeef5f5);
    canvas.drawText(
        Double.isFinite(display) ? Long.toString(Math.round(display)) : "—", cx, cy - 3, p);
    p.setTextSize(16);
    p.setColor(0xffbccecf);
    canvas.drawText("dBm", cx, cy + 18, p);
    p.setTextSize(12);
    canvas.drawText("−120", 59, 175, p);
    canvas.drawText("−30", 251, 175, p);
    canvas.restore();
  }

  private void marker(Canvas c, float x, float y, float r, double value, int color, boolean outer) {
    if (!Double.isFinite(value)) return;
    double a = Math.toRadians(angle(value));
    float dx = (float) Math.cos(a), dy = (float) Math.sin(a);
    p.setStyle(Paint.Style.STROKE);
    p.setColor(color);
    p.setStrokeWidth(outer ? 4 : 2);
    float from = outer ? r + 4 : r - 13, to = outer ? r + 16 : r + 5;
    c.drawLine(x + from * dx, y + from * dy, x + to * dx, y + to * dy, p);
  }
}
