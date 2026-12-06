package com.digitaldropkick.pocket;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;

/** Linear dBm scale matching the radar rings. Empty gray segments mean no fresh reading. */
final class SignalMeter extends View {
    static final int WEAK = -120, STRONG = -40;
    private static final int SEGMENTS = 16;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int color;
    private int fill = -1;

    // Built only by the locator, which supplies the selected observation's radio.
    @SuppressLint("ViewConstructor")
    SignalMeter(Context context, String source) {
        super(context);
        color = RfPlot.color(source);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setContentDescription(context.getString(R.string.locator_meter_description));
        setStateDescription(context.getString(R.string.locator_no_fresh));
    }

    static int level(double dbm) {
        if (!Double.isFinite(dbm)) return -1;
        return (int) Math.round(Math.min(1., Math.max(0., (dbm - WEAK) / (STRONG - WEAK))) * 100);
    }

    void setReading(double dbm) {
        int next = level(dbm);
        if (next == fill) return;
        fill = next;
        setStateDescription(
                fill < 0
                        ? getResources().getString(R.string.locator_no_fresh)
                        : getResources().getString(R.string.locator_meter_percent, fill));
        invalidate();
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName("android.widget.ProgressBar");
        if (fill >= 0)
            info.setRangeInfo(
                    AccessibilityNodeInfo.RangeInfo.obtain(
                            AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, 0, 100, fill));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float density = getResources().getDisplayMetrics().density;
        float gap = Math.min(3 * density, getWidth() / (SEGMENTS * 3f));
        float width = (getWidth() - (SEGMENTS - 1) * gap) / SEGMENTS;
        float height = getHeight() - 6 * density;
        if (width <= 0 || height <= 0) return;
        for (int n = 0; n < SEGMENTS; n++) {
            float left = n * (width + gap),
                    top = 0.55f * height * (1 - (n + 1f) / SEGMENTS) + 3 * density;
            paint.setColor(0xff30434f);
            canvas.drawRoundRect(
                    left, top, left + width, height + 3 * density, 2 * density, 2 * density, paint);
            float fraction = Math.min(1f, Math.max(0f, fill * SEGMENTS / 100f - n));
            if (fraction > 0) {
                paint.setColor(color);
                canvas.drawRoundRect(
                        left,
                        top,
                        left + width * fraction,
                        height + 3 * density,
                        2 * density,
                        2 * density,
                        paint);
            }
        }
    }
}
