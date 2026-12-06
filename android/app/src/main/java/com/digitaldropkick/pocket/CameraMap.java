package com.digitaldropkick.pocket;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Projected positions are positions of the receiver. No radio bearing or range is calculated. */
final class CameraMap extends View {
    static final class Marker {
        final int id, samples, visitSamples;
        final float x, y;
        final double median;
        final long last;

        Marker(CameraTrail.Spot spot, float x, float y) {
            id = spot.id;
            samples = spot.samples;
            visitSamples = spot.visitSamples;
            median = spot.median();
            last = spot.last;
            this.x = x;
            this.y = y;
        }

        String details() {
            long seconds = Math.max(0, SystemClock.elapsedRealtimeNanos() - last) / 1_000_000_000L;
            return String.format(
                    Locale.ROOT,
                    "Spot %d · %.1f dBm\n%d samples this visit · %d total · last heard %d s ago",
                    id,
                    median,
                    visitSamples,
                    samples,
                    seconds);
        }
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrow = new Path();
    private List<Marker> markers = Collections.emptyList();
    private float angle = Float.NaN;
    private final float scale;
    private final java.util.function.Consumer<Marker> detail;

    @android.annotation.SuppressLint(
            "ViewConstructor") // Constructed only inside the camera dialog.
    CameraMap(Context c, java.util.function.Consumer<Marker> detail) {
        super(c);
        this.detail = detail;
        scale = getResources().getDisplayMetrics().density;
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        paint.setTextAlign(Paint.Align.CENTER);
        setContentDescription("Camera view of places sampled by this phone");
        setClickable(true);
    }

    void update(List<Marker> points, float heading) {
        markers = points;
        angle = heading;
        invalidate();
    }

    List<Marker> markers() {
        return markers;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        paint.setTextSize(14 * getResources().getDisplayMetrics().scaledDensity);
        for (Marker m : markers) {
            if (!Float.isFinite(m.x)) continue;
            float x = m.x * getWidth(), y = m.y * getHeight();
            paint.setColor(0xde101923);
            canvas.drawCircle(x, y, 18 * scale, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(3 * scale);
            paint.setColor(m.median >= -65 ? 0xfffbc46d : 0xffc6a8ff);
            canvas.drawCircle(x, y, 17 * scale, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xffffffff);
            canvas.drawText(
                    String.valueOf(m.id), x, y - (paint.ascent() + paint.descent()) / 2, paint);
        }
        if (Float.isFinite(angle)) {
            canvas.save();
            canvas.translate(getWidth() / 2f, getHeight() / 2f);
            canvas.rotate(angle);
            arrow.reset();
            arrow.moveTo(0, -31 * scale);
            arrow.lineTo(16 * scale, 15 * scale);
            arrow.lineTo(0, 8 * scale);
            arrow.lineTo(-16 * scale, 15 * scale);
            arrow.close();
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(5 * scale);
            paint.setColor(0xff111921);
            canvas.drawPath(arrow, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xff92efd2);
            canvas.drawPath(arrow, paint);
            canvas.restore();
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_UP) {
            performClick();
            Marker selected = null;
            double min = 30 * scale;
            for (Marker m : markers) {
                double d =
                        Math.hypot(
                                m.x * getWidth() - event.getX(), m.y * getHeight() - event.getY());
                if (d < min) {
                    min = d;
                    selected = m;
                }
            }
            if (selected != null) detail.accept(selected);
        }
        return true;
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }
}
