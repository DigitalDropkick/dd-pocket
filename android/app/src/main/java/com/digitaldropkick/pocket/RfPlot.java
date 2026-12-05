package com.digitaldropkick.pocket;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.view.*;

import org.json.*;

import java.util.*;

/** The scope angle is a stable layout slot. Only the map uses geographic coordinates. */
final class RfPlot extends View {
    static final int BG = 0xff0b111b,
            PANEL = 0xff101c29,
            GRID = 0xff263c48,
            TEXT = 0xffe3f0f3,
            DIM = 0xffa5bbc3,
            GREEN = 0xff65e5a6,
            CYAN = 0xff64d8f8,
            VIOLET = 0xffc09dff,
            AMBER = 0xffffc36e,
            RED = 0xffff8987;

    interface Pick {
        void show(JSONObject row);
    }

    final String mode;
    final Pick pick;
    final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    List<JSONObject> rows = Collections.emptyList();
    final List<PointF> points = new ArrayList<>();
    final List<JSONObject> hits = new ArrayList<>();
    long now;
    boolean motion, frozen;
    int density = 36;
    java.util.function.IntConsumer onRendered;
    private boolean framePending, labelsDirty = true;
    private final List<RectF> labelBoxes = new ArrayList<>(6);
    private final List<String> assetLabels = new ArrayList<>(6);
    private final android.text.TextPaint labelPaint =
            new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);

    RfPlot(Context c, String mode, Pick pick) {
        super(c);
        this.mode = mode;
        this.pick = pick;
        setFocusable(true);
        setClickable(pick != null);
    }

    static int color(String source) {
        return source.equals(RfEvidence.LORA)
                ? GREEN
                : source.equals(RfEvidence.BLE) ? VIOLET : CYAN;
    }

    void set(List<JSONObject> list, long t, boolean motion, boolean frozen, int density) {
        this.rows = list;
        this.now = t;
        this.motion = motion;
        this.frozen = frozen;
        this.density = density;
        framePending = true;
        labelsDirty = true;
        invalidate();
    }

    private float d(float n) {
        return n * getResources().getDisplayMetrics().density;
    }

    private void line(Canvas c, float a, float b, float x, float y, int col, float w) {
        p.setStyle(Paint.Style.STROKE);
        p.setColor(col);
        p.setStrokeWidth(w);
        c.drawLine(a, b, x, y, p);
    }

    private void circle(Canvas c, float x, float y, float r, int col, boolean fill, float stroke) {
        p.setColor(col);
        p.setStyle(fill ? Paint.Style.FILL : Paint.Style.STROKE);
        p.setStrokeWidth(stroke);
        c.drawCircle(x, y, r, p);
    }

    private void text(Canvas c, String s, float x, float y, int col, int size) {
        p.setColor(col);
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(Typeface.MONOSPACE);
        p.setTextSize(d(size));
        c.drawText(s, x, y, p);
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        points.clear();
        hits.clear();
        c.drawColor(PANEL);
        if (mode.equals("scope")) {
            scope(c);
            if (framePending && onRendered != null) {
                framePending = false;
                onRendered.accept(hits.size());
            }
        }
        else if (mode.equals("map")) map(c);
        else chart(c);
    }

    private void grid(Canvas c) {
        float w = getWidth(), h = getHeight();
        for (float x = d(15); x < w; x += d(22))
            for (float y = d(15); y < h; y += d(22)) circle(c, x, y, d(.7f), GRID, true, 1);
    }

    private void scope(Canvas c) {
        grid(c);
        float cx = getWidth() / 2f, cy = getHeight() / 2f, r = Math.min(cx - d(25), cy - d(11));
        for (int i = 1; i <= 4; i++) {
            circle(c, cx, cy, r * i / 4, i == 4 ? 0xff416471 : GRID, false, d(i == 4 ? 1.25f : 1));
        }
        line(c, cx - r, cy, cx + r, cy, GRID, d(1));
        line(c, cx, cy - r, cx, cy + r, GRID, d(1));
        for (int i = 0; i < 60; i++) {
            double a = i * Math.PI / 30;
            float co = (float) Math.cos(a), si = (float) Math.sin(a);
            line(
                    c,
                    cx + (r - d(i % 5 == 0 ? 6 : 2)) * co,
                    cy + (r - d(i % 5 == 0 ? 6 : 2)) * si,
                    cx + r * co,
                    cy + r * si,
                    i % 5 == 0 ? DIM : GRID,
                    d(1));
        }
        boolean animate =
                motion
                        && !frozen
                        && ValueAnimator.areAnimatorsEnabled()
                        && getWindowVisibility() == VISIBLE
                        && isShown();
        if (animate) {
            float angle = (SystemClock.elapsedRealtime() % 9000) * 360f / 9000;
            p.setStyle(Paint.Style.FILL);
            p.setShader(
                    new SweepGradient(
                            cx,
                            cy,
                            new int[] {0x002bcaa3, 0x002bcaa3, 0x303ddab0},
                            new float[] {0, .89f, 1}));
            c.save();
            c.rotate(angle, cx, cy);
            c.drawCircle(cx, cy, r, p);
            p.setShader(null);
            line(c, cx, cy, cx + r, cy, 0x6877d9bb, d(1));
            c.restore();
            postInvalidateDelayed(80);
        }
        Set<String> seen = new HashSet<>();
        for (JSONObject e : rows) {
            if (hits.size() >= density) break;
            if (!RfEvidence.localRf(e)
                    || !RfEvidence.signal(e.optString("src"), e.optDouble("rssi"))
                    || !RfEvidence.recent(e.optLong("at"), now, RfEvidence.WINDOW)) continue;
            String k = RfEvidence.addressKey(e);
            if (!seen.add(k)) continue;
            float rad = (float) Math.max(.065, Math.min(.975, (-e.optDouble("rssi") - 40) / 80));
            double a =
                    (Integer.toUnsignedLong(k.hashCode() * 0x9e3779b9) % 36000) * Math.PI / 18000;
            float x = cx + (float) Math.cos(a) * r * rad, y = cy + (float) Math.sin(a) * r * rad;
            int col = color(e.optString("src"));
            long age = now - e.optLong("at");
            int alpha = (int) (255 - 130f * age / RfEvidence.WINDOW);
            int ink = (col & 0xffffff) | (alpha << 24);
            String confidence = SignalReading.evidence(e);
            if (confidence.equals("Verified") || confidence.equals("Familiar"))
                circle(c, x, y, d(7), TEXT, false, d(1.5f));
            else if (confidence.equals("Probable")) circle(c, x, y, d(7), AMBER, false, d(1.5f));
            else if (confidence.equals("Advertised clue"))
                circle(c, x, y, d(6), 0xff94aab7, false, d(1));
            if (RfEvidence.recent(e.optLong("first"), now, RfEvidence.FRESH))
                circle(c, x, y, d(8), AMBER, false, d(1));
            if (animate && age < 4000) {
                float wave = (SystemClock.elapsedRealtime() % 1400) / 1400f;
                circle(
                        c,
                        x,
                        y,
                        d(6 + 8 * wave),
                        (col & 0xffffff) | ((int) (100 * (1 - wave)) << 24),
                        false,
                        d(1));
            }
            String src = e.optString("src");
            p.setColor(ink);
            p.setStyle(Paint.Style.FILL);
            if (src.equals(RfEvidence.LORA)) circle(c, x, y, d(3.7f), ink, true, 1);
            else if (src.equals(RfEvidence.BLE)) {
                Path path = new Path();
                path.moveTo(x, y - d(5));
                path.lineTo(x + d(4), y + d(3));
                path.lineTo(x - d(4), y + d(3));
                path.close();
                c.drawPath(path, p);
            } else c.drawRect(x - d(3), y - d(3), x + d(3), y + d(3), p);
            if (e.optBoolean("evidence_mark"))
                line(c, x + d(5), y - d(4), x + d(8), y - d(7), TEXT, d(2));
            points.add(new PointF(x, y));
            hits.add(e);
        }
        circle(c, cx, cy, d(3), TEXT, false, d(1));
        text(c, "−60", cx + d(3), cy - r / 4 + d(8), DIM, 9);
        text(c, "−80", cx + d(3), cy - r / 2 + d(8), DIM, 9);
        text(c, "−100", cx + d(3), cy - 3 * r / 4 + d(8), DIM, 9);
        text(c, "dBm", d(10), getHeight() - d(9), DIM, 10);
        labelAssets(c);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        labelsDirty = true;
    }

    private void labelAssets(Canvas c) {
        if (labelsDirty) {
            labelsDirty = false;
            labelBoxes.clear();
            assetLabels.clear();
            labelPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            labelPaint.setTextSize(
                    android.util.TypedValue.applyDimension(
                            android.util.TypedValue.COMPLEX_UNIT_SP,
                            11,
                            getResources().getDisplayMetrics()));
            float height = labelPaint.descent() - labelPaint.ascent() + d(4);
            for (int i = 0; i < hits.size() && labelBoxes.size() < 6; i++) {
                String name = hits.get(i).optString("asset_name");
                if (name.isEmpty()) continue;
                String shown =
                        android.text.TextUtils.ellipsize(
                                        name,
                                        labelPaint,
                                        getWidth() * .42f,
                                        android.text.TextUtils.TruncateAt.END)
                                .toString();
                float width = labelPaint.measureText(shown) + d(8);
                PointF point = points.get(i);
                float x = Math.max(d(2), Math.min(getWidth() - width - d(2), point.x + d(8)));
                float bottom =
                        Math.max(height + d(2), Math.min(getHeight() - d(2), point.y - d(2)));
                RectF box = new RectF(x, bottom - height, x + width, bottom);
                boolean free = true;
                for (RectF other : labelBoxes)
                    if (RectF.intersects(other, box)) {
                        free = false;
                        break;
                    }
                if (free) {
                    labelBoxes.add(box);
                    assetLabels.add(shown);
                }
            }
        }
        for (int i = 0; i < labelBoxes.size(); i++) {
            RectF box = labelBoxes.get(i);
            labelPaint.setColor(0xe8142633);
            c.drawRoundRect(box, d(3), d(3), labelPaint);
            labelPaint.setColor(TEXT);
            c.drawText(
                    assetLabels.get(i),
                    box.left + d(4),
                    box.bottom - d(2) - labelPaint.descent(),
                    labelPaint);
        }
    }

    private void map(Canvas c) {
        grid(c);
        float w = getWidth(), h = getHeight();
        text(c, "N ↑", d(12), d(21), DIM, 11);
        List<JSONObject> geo = new ArrayList<>();
        for (JSONObject f : rows) if (RfEvidence.validFix(f)) geo.add(f);
        if (geo.isEmpty()) {
            text(c, "Awaiting receiver fixes", d(20), h * .54f, DIM, 13);
            return;
        }
        double lat0 = geo.get(0).optDouble("lat"), lon0 = geo.get(0).optDouble("lon");
        double east = 111195 * Math.max(.000001, Math.cos(Math.toRadians(lat0))),
                minX = 0,
                maxX = 0,
                minY = 0,
                maxY = 0;
        double[] xx = new double[geo.size()], yy = xx.clone();
        for (int i = 0; i < geo.size(); i++) {
            JSONObject f = geo.get(i);
            xx[i] = ((f.optDouble("lon") - lon0 + 540) % 360 - 180) * east;
            yy[i] = (f.optDouble("lat") - lat0) * 111195;
            minX = Math.min(minX, xx[i]);
            maxX = Math.max(maxX, xx[i]);
            minY = Math.min(minY, yy[i]);
            maxY = Math.max(maxY, yy[i]);
        }
        double scale =
                Math.min(
                        (w - d(72)) / Math.max(50, maxX - minX),
                        (h - d(88)) / Math.max(50, maxY - minY));
        for (int i = 1; i < geo.size(); i++) {
            JSONObject older = geo.get(i), newer = geo.get(i - 1);
            long gap = RfEvidence.ms(newer, "time") - RfEvidence.ms(older, "time");
            if (older.has("signal") || newer.has("signal") || gap <= 0 || gap > 20000) continue;
            float x1 = w / 2 + (float) ((xx[i] - (minX + maxX) / 2) * scale),
                    x2 = w / 2 + (float) ((xx[i - 1] - (minX + maxX) / 2) * scale);
            float y1 = h / 2 - (float) ((yy[i] - (minY + maxY) / 2) * scale),
                    y2 = h / 2 - (float) ((yy[i - 1] - (minY + maxY) / 2) * scale);
            line(c, x1, y1, x2, y2, 0xff427567, d(1));
        }
        for (int i = geo.size() - 1; i >= 0; i--) {
            JSONObject f = geo.get(i);
            float x = (float) (w / 2 + (xx[i] - (minX + maxX) / 2) * scale),
                    y = (float) (h / 2 - (yy[i] - (minY + maxY) / 2) * scale);
            float acc = (float) Math.min(Math.max(w, h), f.optDouble("accuracy_m") * scale);
            circle(c, x, y, acc, 0x244fcf9a, true, 1);
            if (f.has("signal")) {
                p.setColor(AMBER);
                p.setStyle(Paint.Style.FILL);
                c.save();
                c.rotate(45, x, y);
                c.drawRect(x - d(3), y - d(3), x + d(3), y + d(3), p);
                c.restore();
            } else circle(c, x, y, d(2.7f), GREEN, true, 1);
            if (i == 0) circle(c, x, y, d(8), TEXT, false, d(1));
            points.add(new PointF(x, y));
            hits.add(f);
        }
        double raw = d(72) / scale,
                magnitude = Math.pow(10, Math.floor(Math.log10(raw))),
                unit = raw / magnitude,
                bar = (unit >= 5 ? 5 : unit >= 2 ? 2 : 1) * magnitude;
        line(c, d(12), h - d(12), d(12) + (float) (bar * scale), h - d(12), TEXT, d(2));
        text(c, String.format(Locale.ROOT, "%.0f m", bar), d(12), h - d(19), TEXT, 10);
    }

    private void chart(Canvas c) {
        float w = getWidth(), h = getHeight(), top = d(14), bottom = h - d(17);
        int bins = 24;
        int[] counts = new int[bins];
        double[] sums = new double[bins];
        int max = 1;
        boolean snr = mode.equals("snr"), rssi = mode.equals("rssi");
        for (JSONObject e : rows) {
            long age = now - e.optLong("at");
            if (age < 0
                    || age >= RfEvidence.WINDOW
                    || !RfEvidence.localRf(e)
                    || (rssi && !e.has("rssi"))
                    || (snr && (!e.has("snr") || !e.optString("src").equals(RfEvidence.LORA))))
                continue;
            int b = bins - 1 - (int) (age * bins / RfEvidence.WINDOW);
            counts[b]++;
            sums[b] += e.optDouble(rssi ? "rssi" : "snr", 0);
            max = Math.max(max, counts[b]);
        }
        for (int j = 0; j <= 2; j++)
            line(
                    c,
                    d(8),
                    top + (bottom - top) * j / 2,
                    w - d(8),
                    top + (bottom - top) * j / 2,
                    GRID,
                    d(1));
        float bw = (w - d(18)) / bins;
        for (int i = 0; i < bins; i++)
            if (counts[i] > 0) {
                float x = d(9) + i * bw;
                if (snr || rssi) {
                    float y =
                            bottom
                                    - (float)
                                                    Math.min(
                                                            1,
                                                            Math.max(
                                                                    0,
                                                                    (sums[i] / counts[i]
                                                                                    + (rssi
                                                                                            ? 120
                                                                                            : 30))
                                                                            / (rssi ? 100 : 50)))
                                            * (bottom - top);
                    circle(c, x + bw / 2, y, d(2.6f), GREEN, true, 1);
                } else {
                    p.setStyle(Paint.Style.FILL);
                    p.setColor(CYAN);
                    c.drawRect(
                            x, bottom - (bottom - top) * counts[i] / max, x + bw - d(2), bottom, p);
                }
            }
        text(c, "−5 min", d(8), h - d(3), DIM, 9);
        text(c, "now", w - d(28), h - d(3), DIM, 9);
        text(
                c,
                rssi ? "−20 … −120 dBm" : snr ? "+20 … −30 dB" : "peak " + max + " rows/bin",
                d(10),
                d(10),
                DIM,
                9);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (pick == null) return false;
        if (e.getAction() == MotionEvent.ACTION_UP) {
            performClick();
            float best = d(23);
            JSONObject hit = null;
            for (int i = 0; i < points.size(); i++) {
                float dist =
                        (float) Math.hypot(points.get(i).x - e.getX(), points.get(i).y - e.getY());
                if (dist < best) {
                    hit = hits.get(i);
                    best = dist;
                }
            }
            if (hit != null) pick.show(hit);
        }
        return true;
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }
}
