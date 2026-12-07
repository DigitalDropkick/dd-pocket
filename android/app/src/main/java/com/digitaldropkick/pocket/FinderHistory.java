package com.digitaldropkick.pocket;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.*;
import org.json.*;

/** Indexed source/address lookup, scoped to the receiving station and, for replay, the session. */
final class FinderHistory {
  static final int LIMIT = 4096;
  final List<FinderSignal.Sample> samples = new ArrayList<>();
  boolean limited;
  String receiver;

  static FinderHistory read(
      SQLiteDatabase db, JSONObject row, String session, String station, long from, long until)
      throws JSONException {
    FinderHistory h = new FinderHistory();
    h.receiver = station;
    String src = row.getString("src");
    List<String> args =
        new ArrayList<>(
            Arrays.asList(
                src,
                row.getString("addr").toUpperCase(Locale.ROOT),
                Long.toString(from),
                Long.toString(until)));
    String sid = "";
    if (session != null) {
      sid = " AND sid=?";
      args.add(session);
    }
    String sql =
        "SELECT row FROM observation WHERE src=? AND radio_addr=? AND t BETWEEN ? AND ?"
            + sid
            + " AND signal IS NOT NULL AND category IN"
            + " ('advertisement','platform_update','beacon','classic_response','fresh') ORDER BY t"
            + " DESC,rowid DESC LIMIT "
            + (LIMIT + 1);
    try (Cursor c = db.rawQuery(sql, args.toArray(new String[0]))) {
      int n = 0;
      while (c.moveToNext()) {
        if (n++ == LIMIT) {
          h.limited = true;
          break;
        }
        JSONObject r = new JSONObject(c.getString(0));
        if (r.optBoolean("via_mqtt")
            || !RfEvidence.localRf(r)
            || !RfEvidence.signal(src, r.optDouble("rssi"))) continue;
        if (RfEvidence.LORA.equals(src)
            && !Arrays.asList("no_hop_decrement", "direct").contains(r.optString("path"))) continue;
        String receiver = SignalHistory.receiver(r);
        if (h.receiver.isEmpty()) h.receiver = receiver;
        if (receiver.equals(h.receiver))
          h.samples.add(new FinderSignal.Sample(r.getLong("at"), r.getDouble("rssi")));
      }
    }
    Collections.reverse(h.samples);
    return h;
  }
}
