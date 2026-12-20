package com.digitaldropkick.sweep;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import java.util.*;
import java.util.function.Consumer;
import org.json.*;

/** Angle is a stable layout choice. Only radial position encodes a receiver measurement. */
final class SignalScope extends View {
  static final int TEXT = 0xffe3edf2, MUTED = 0xffa8bbc4;
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Consumer<List<JSONObject>> pick;
  private final List<JSONObject> dots = new ArrayList<>();
  private final List<PointF> positions = new ArrayList<>();
  private final List<JSONObject> drawn = new ArrayList<>();
  private final List<JSONObject> held = new ArrayList<>();
  private float downX, downY;
  private float unit;

  SignalScope(Context c, Consumer<List<JSONObject>> pick) {
    super(c);
    this.pick = pick;
    unit = getResources().getDisplayMetrics().density;
    setFocusable(true);
    setContentDescription("Signal strength rings. Each point also appears in the selectable list.");
  }

  static int color(String source) {
    switch (source) {
      case "Bluetooth LE":
        return 0xffc69afe;
      case "Bluetooth Classic":
        return 0xfff6c278;
      case "Android Wi-Fi":
        return 0xff60d7ff;
      case "Native Wi-Fi":
        return 0xff90acff;
      default:
        return 0xff69dfaa;
    }
  }

  void set(List<JSONObject> rows) {
    dots.clear();
    for (JSONObject r : rows) if (r.has("rssi")) dots.add(r);
    invalidate();
  }

  @Override
  protected void onDraw(Canvas c) {
    super.onDraw(c);
    positions.clear();
    drawn.clear();
    float x = getWidth() / 2f, y = getHeight() / 2f;
    float r = Math.min(x - 26 * unit, y - 18 * unit);
    if (r < 1) return;
    paint.setTextSize(11 * unit);
    paint.setStrokeWidth(unit);
    for (int i = 1; i <= 4; i++) {
      paint.setStyle(Paint.Style.STROKE);
      paint.setColor(0xff304853);
      c.drawCircle(x, y, r * i / 4, paint);
      paint.setStyle(Paint.Style.FILL);
      paint.setColor(MUTED);
      c.drawText(Integer.toString(-30 - 20 * i), x + 3 * unit, y - r * i / 4 + 12 * unit, paint);
    }
    paint.setColor(0xff496473);
    c.drawLine(x - r, y, x + r, y, paint);
    c.drawLine(x, y - r, x, y + r, paint);
    paint.setColor(TEXT);
    c.drawCircle(x, y, 2 * unit, paint);
    for (JSONObject o : dots) {
      String src = o.optString("src");
      long key = Integer.toUnsignedLong((src + "/" + o.optString("addr")).hashCode());
      double a = (key * .61803398875 % 1) * Math.PI * 2;
      float v = (float) o.optDouble("plot_rssi", o.optDouble("rssi"));
      float d = r * Math.max(.035f, Math.min(1, (-30 - v) / 80));
      float px = x + (float) Math.cos(a) * d, py = y + (float) Math.sin(a) * d;
      positions.add(new PointF(px, py));
      drawn.add(o);
      paint.setColor(color(src));
      paint.setStyle(Paint.Style.FILL);
      float size = 4.5f * unit;
      if (src.contains("Wi-Fi")) c.drawRect(px - size, py - size, px + size, py + size, paint);
      else if (src.equals("LoRa")) {
        Path p = new Path();
        p.moveTo(px, py - size * 1.4f);
        p.lineTo(px + size, py + size);
        p.lineTo(px - size, py + size);
        p.close();
        c.drawPath(p, paint);
      } else c.drawCircle(px, py, size, paint);
      if (o.optString("registry_confidence").equals("verified") && !o.has("enrollment_change")) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(TEXT);
        c.drawCircle(px, py, size + 3 * unit, paint);
        paint.setStyle(Paint.Style.FILL);
      }
    }
  }

  @Override
  public boolean performClick() {
    super.performClick();
    return true;
  }

  @Override
  public boolean onTouchEvent(MotionEvent e) {
    int action = e.getActionMasked();
    if (action == MotionEvent.ACTION_DOWN) {
      held.clear();
      downX = e.getX();
      downY = e.getY();
      for (int i = 0; i < positions.size(); i++) {
        PointF p = positions.get(i);
        if (Math.hypot(downX - p.x, downY - p.y) < 22 * unit) held.add(drawn.get(i));
      }
    } else if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN
        || Math.hypot(e.getX() - downX, e.getY() - downY)
            > ViewConfiguration.get(getContext()).getScaledTouchSlop()) {
      held.clear();
    } else if (action == MotionEvent.ACTION_UP) {
      performClick();
      if (!held.isEmpty()) pick.accept(new ArrayList<>(held));
      held.clear();
    }
    return true;
  }
}
