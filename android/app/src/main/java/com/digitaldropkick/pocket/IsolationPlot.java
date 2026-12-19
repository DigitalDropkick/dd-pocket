package com.digitaldropkick.pocket;

import android.content.Context;
import android.graphics.*;
import android.view.View;

import java.util.*;

/** Three phase medians in measurement order. A hole breaks the line. Text accompanies the plot. */
final class IsolationPlot extends View {
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<Isolation.Window[]> traces;
    private final float density;
    private int low = -100, high = -30;
    static final int[] COLORS = {0xffffc14a, 0xff73dafa, 0xff82eab7, 0xffff91a4, 0xffb9afff};

    IsolationPlot(Context context, IsolationTrials.Trial trial) {
        super(context);
        traces = new ArrayList<>(trial.overlay.values());
        density = getResources().getDisplayMetrics().density;
        setMinimumHeight(Math.round(156 * density));
        setBackgroundColor(0xff112030);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        for (Isolation.Window[] trace : traces)
            for (Isolation.Window w : trace)
                if (w.count > 0) {
                    high = Math.max(high, (int) Math.ceil(w.median / 10) * 10);
                    low = Math.min(low, (int) Math.floor(w.median / 10) * 10);
                }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float top = 13 * density, bottom = getHeight() - 28 * density, left = 54 * density;
        float step = Math.max(0, getWidth() - left - 38 * density) / 2;
        ink.setColor(0xffd3dcec);
        ink.setTextSize(12 * density);
        ink.setTextAlign(Paint.Align.CENTER);
        ink.setStrokeWidth(density);
        String[] labels = {"Before", "Away", "Back"};
        for (int i = 0; i < 3; i++) {
            float x = left + step * i;
            canvas.drawText(labels[i], x, getHeight() - 7 * density, ink);
            ink.setAlpha(90);
            canvas.drawLine(x, top, x, bottom, ink);
            ink.setAlpha(255);
        }
        ink.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(Integer.toString(high), 5 * density, top + 3 * density, ink);
        canvas.drawText("dBm", 5 * density, (top + bottom) / 2, ink);
        canvas.drawText(Integer.toString(low), 5 * density, bottom + 3 * density, ink);
        for (int i = traces.size() - 1; i >= 0; i--) {
            Isolation.Window[] trace = traces.get(i);
            ink.setColor(COLORS[i % COLORS.length]);
            ink.setStrokeWidth((i == 0 ? 3 : 1.5f) * density);
            float previous = Float.NaN;
            for (int m = 0; m < trace.length; m++) {
                if (trace[m].count == 0) {
                    previous = Float.NaN;
                    continue;
                }
                float x = left + step * m;
                float y = top + (float) ((high - trace[m].median) / (high - low)) * (bottom - top);
                if (Float.isFinite(previous)) canvas.drawLine(x - step, previous, x, y, ink);
                if (i == 0) canvas.drawCircle(x, y, 4 * density, ink);
                else
                    canvas.drawRect(
                            x - 3 * density,
                            y - 3 * density,
                            x + 3 * density,
                            y + 3 * density,
                            ink);
                previous = y;
            }
        }
    }
}
