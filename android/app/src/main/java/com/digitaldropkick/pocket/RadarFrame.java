package com.digitaldropkick.pocket;

import android.database.Cursor;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Counts journal rows in the time window before limiting the number of distinct plot points. */
final class RadarFrame {
    final List<JSONObject> points = new ArrayList<>();
    long received, filtered, eligible, sequence, unfiltered;

    static RadarFrame read(
            RfLedger ledger,
            String sql,
            long now,
            String source,
            String session,
            int limit,
            int minimum,
            String confidence,
            long window)
            throws JSONException {
        RadarFrame frame = new RadarFrame();
        String[] args = {
            Long.toString(now - window),
            Long.toString(now),
            source,
            session,
            Integer.toString(limit),
            Integer.toString(minimum),
            confidence
        };
        try (Cursor c = ledger.getReadableDatabase().rawQuery(sql, args)) {
            while (c.moveToNext()) {
                frame.received = c.getLong(0);
                frame.filtered = frame.received - c.getLong(1);
                frame.eligible = c.getLong(2);
                if (!c.isNull(3))
                    frame.points.add(
                            new JSONObject(c.getString(3))
                                    .put("first", c.getLong(4))
                                    .put("label", c.getString(5))
                                    .put("registry_confidence", c.getString(6))
                                    .put("asset_name", c.getString(7))
                                    .put("known_hostname", c.getString(8))
                                    .put("relationship", c.getString(9)));
            }
        }
        return frame;
    }
}
