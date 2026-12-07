package com.digitaldropkick.pocket;

import android.content.Context;
import android.view.Gravity;
import android.widget.*;
import java.util.List;
import org.json.JSONObject;

/** A chronological indoor diagram with room names supplied by the operator. */
final class SpotHistory extends HorizontalScrollView {
  final LinearLayout rooms;

  SpotHistory(Context c) {
    super(c);
    rooms = new LinearLayout(c);
    rooms.setGravity(Gravity.CENTER_VERTICAL);
    addView(rooms);
  }

  void show(List<JSONObject> stops) {
    rooms.removeAllViews();
    int first = Math.max(0, stops.size() - 6);
    for (int i = first; i < stops.size(); i++) {
      TextView t = new TextView(getContext());
      t.setText((i == first ? "" : "   ›   ") + (i + 1) + "  " + stops.get(i).optString("label"));
      t.setTextSize(17);
      t.setTextColor(i == stops.size() - 1 ? RfPlot.GREEN : RfPlot.TEXT);
      int pad = Math.round(getResources().getDisplayMetrics().density * 7);
      t.setPadding(pad, pad, pad, pad);
      rooms.addView(t);
    }
    setContentDescription("Operator-confirmed room history in time order");
    post(() -> fullScroll(FOCUS_RIGHT));
  }
}
