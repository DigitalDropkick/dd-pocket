package com.digitaldropkick.pocket;

import android.content.Context;
import android.graphics.*;
import android.view.View;

import org.json.*;

import java.util.*;

final class MeshSignalChart extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String field;
    private List<JSONObject> rows = Collections.emptyList();

    private long windowStart, windowEnd;

    MeshSignalChart(Context c, String field) {
        super(c);
        this.field = field;
    }

    void window(List<JSONObject> rows, long now) {
        windowStart = now - MeshSweep.GRAPH_MS;
        windowEnd = now;
        values(rows);
    }

    void values(List<JSONObject> rows) {
        this.rows = rows;
        int n = 0;
        for (JSONObject r : rows) if (r.has(field)) n++;
        setContentDescription(
                (field.equals("rssi") ? "Received link RSSI, dBm" : "Received link SNR, dB")
                        + " · "
                        + n
                        + " plotted samples, ordered by packet time");
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        float density = getResources().getDisplayMetrics().density, margin = 42 * density;
        double low = Double.POSITIVE_INFINITY, high = Double.NEGATIVE_INFINITY;
        long begin = Long.MAX_VALUE, end = 0;
        for (JSONObject r : rows) {
            double v = r.optDouble(field);
            if (!Double.isFinite(v)) continue;
            low = Math.min(low, v);
            high = Math.max(high, v);
            begin = Math.min(begin, r.optLong("at"));
            end = Math.max(end, r.optLong("at"));
        }
        if (windowEnd > windowStart) {
            begin = windowStart;
            end = windowEnd;
        }
        paint.setTextSize(11 * density);
        paint.setColor(0xffaebdca);
        if (!Double.isFinite(low)) {
            c.drawText("No measured " + field.toUpperCase(Locale.ROOT), 4, h / 2f, paint);
            return;
        }
        c.drawText(String.format(Locale.ROOT, "%.1f", high), 2, 15 * density, paint);
        c.drawText(String.format(Locale.ROOT, "%.1f", low), 2, h - 4, paint);
        paint.setColor(0xff354854);
        c.drawLine(margin, h - 5, w, h - 5, paint);
        c.drawLine(margin, 5, margin, h - 5, paint);
        paint.setColor(field.equals("rssi") ? 0xff58e6a4 : 0xff72cee6);
        for (JSONObject r : rows) {
            double v = r.optDouble(field);
            if (!Double.isFinite(v)) continue;
            float x =
                    margin
                            + (w - margin - 5)
                                    * (r.optLong("at") - begin)
                                    / (float) Math.max(1, end - begin);
            float y = (float) (h - 6 - (h - 18) * (high == low ? .5 : (v - low) / (high - low)));
            c.drawCircle(x, y, 2.7f * density, paint);
        }
    }
}
