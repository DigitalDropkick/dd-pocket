package com.digitaldropkick.pocket;

import android.content.Context;
import android.graphics.*;
import android.view.View;

import java.util.Arrays;

/** Five measured minute buckets. Each protocol has its own scale. */
final class ActivitySpark extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String source;
    private int[] bins = new int[5];

    ActivitySpark(Context c, String s) {
        super(c);
        source = s;
        paint.setColor(
                RfEvidence.LORA.equals(s)
                        ? 0xff5cdda4
                        : RfEvidence.BLE.equals(s) ? 0xffca9cff : 0xff70d7ed);
    }

    void show(int[] values) {
        bins = values == null ? new int[5] : values;
        setContentDescription(
                source + " measured rows by minute, oldest first " + Arrays.toString(bins));
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float max = 1;
        for (int n : bins) max = Math.max(max, n);
        float w = getWidth() / 5f, h = getHeight() - 4;
        for (int i = 0; i < 5; i++) {
            float height = h * bins[i] / max;
            c.drawRoundRect(i * w + 2, h - Math.max(1, height), (i + 1) * w - 2, h, 2, 2, paint);
        }
    }
}
