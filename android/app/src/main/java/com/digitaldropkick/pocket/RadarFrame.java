package com.digitaldropkick.pocket;

import android.database.Cursor;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONException;
import org.json.JSONObject;

/** Counts journal rows in the time window before limiting the number of distinct plot points. */
final class RadarFrame {
    final List<JSONObject> points = new ArrayList<>();
    long received, filtered, eligible;

    static RadarFrame read(RfLedger ledger, String sql, long now, String source, String session,
                           int limit, int minimum) throws JSONException {
        RadarFrame frame = new RadarFrame();
        String[] args = {Long.toString(now - RfEvidence.WINDOW), Long.toString(now), source,
                session, Integer.toString(limit), Integer.toString(minimum)};
        try (Cursor c = ledger.getReadableDatabase().rawQuery(sql, args)) {
            while (c.moveToNext()) {
                frame.received = c.getLong(0);
                frame.filtered = frame.received - c.getLong(1);
                frame.eligible = c.getLong(2);
                if (!c.isNull(3)) frame.points.add(new JSONObject(c.getString(3))
                        .put("first", c.getLong(4)).put("label", c.getString(5)));
            }
        }
        return frame;
    }
}
