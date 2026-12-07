package com.digitaldropkick.pocket;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.*;
import org.json.JSONObject;

/** One entry per observed protocol/address. Receiver windows and boundary evidence are independent. */
final class NearbySignals {
    enum Group { NOW, EARLIER, NEW, STRONGER, OVERLAP, WEAKER, UNRESOLVED }

    private final EnumMap<Group,List<JSONObject>> groups = new EnumMap<>(Group.class);
    final Set<String> verifiedAssets = new HashSet<>();
    final int metres;

    NearbySignals(int metres) {
        this.metres = metres;
        for (Group group : Group.values()) groups.put(group, new ArrayList<>());
    }

    List<JSONObject> rows(Group group) { return groups.get(group); }
    int count(Group group) { return rows(group).size(); }

    static String distance(int metres) {
        return metres + " m / " + Math.round(metres * 3.28084) + " ft";
    }

    static Map<String,double[]> references(SQLiteDatabase registry, int metres) {
        Map<String,double[]> result = new HashMap<>();
        try (Cursor c = registry.rawQuery("SELECT identity,rssi,spread FROM proximity WHERE metres=? AND n>=5",
                new String[]{String.valueOf(metres)})) {
            while (c.moveToNext()) {
                if (!c.isNull(1) && !c.isNull(2) && c.getDouble(2)>=0)
                    result.put(c.getString(0), new double[]{c.getDouble(1), c.getDouble(2)});
            }
        }
        return result;
    }

    static NearbySignals project(EnvironmentState state, int metres, Map<String,double[]> references) {
        NearbySignals view = new NearbySignals(metres);
        for (Map.Entry<String,JSONObject> item : state.current.entrySet()) {
            JSONObject row = item.getValue();
            if (!state.observed.contains(item.getKey())) {
                view.rows(Group.EARLIER).add(row);
                continue;
            }
            view.rows(Group.NOW).add(row);
            String source = row.optString("src");
            if ("verified".equals(row.optString("registry_confidence")) && !row.optString("asset_id").isEmpty())
                view.verifiedAssets.add(row.optString("asset_id"));
            if (IdentityReview.isNew(row)) view.rows(Group.NEW).add(row);
            Group boundary = Group.UNRESOLVED;
            if (RfEvidence.BLE.equals(source)) {
                double[] ref = references.get(RfEvidence.addressKey(row));
                List<double[]> history = state.boundaryHistories.get(source + "|" + row.optString("addr").toUpperCase(Locale.ROOT));
                if (ref != null && history != null && RfEvidence.signal(source, ref[0])) {
                    List<Double> values = new ArrayList<>();
                    long first = Long.MAX_VALUE, last = 0;
                    for (double[] sample : history) {
                        long at = (long)sample[0];
                        if (RfEvidence.recent(at,state.generated,RfEvidence.freshFor(source))
                                && RfEvidence.signal(source,sample[1])) {
                            values.add(sample[1]); first = Math.min(first,at); last = Math.max(last,at);
                        }
                    }
                    if (values.size() >= 5 && last-first >= 3000) {
                        String band = Advertisement.perimeter(values,ref[0],ref[1]);
                        if ("Stronger than boundary".equals(band)) boundary=Group.STRONGER;
                        else if ("Boundary overlap".equals(band)) boundary=Group.OVERLAP;
                        else if ("Weaker than boundary".equals(band)) boundary=Group.WEAKER;
                    }
                }
            }
            view.rows(boundary).add(row);
        }
        return view;
    }
}
