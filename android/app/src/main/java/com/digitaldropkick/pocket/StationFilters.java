package com.digitaldropkick.pocket;

import android.bluetooth.le.ScanFilter;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.os.ParcelUuid;

import org.json.*;

import java.util.*;

/** Optional older Android criteria for handsets that suspend AD-type-only registration. */
final class StationFilters {
    static final String KEY = "stationProtocolFilters";

    static SharedPreferences preferences(Context c) {
        return c.getSharedPreferences("station-reception", 0);
    }

    static boolean selected(Context c) {
        return preferences(c).getBoolean(KEY, false);
    }

    // Count public company codes only. No name, address, service payload or equipment association.
    static void companies(Map<Integer, Integer> counts, JSONObject row) {
        JSONObject meta = row.optJSONObject("metadata");
        JSONArray list = meta == null ? null : meta.optJSONArray("companies");
        if (list == null || !"advertisement".equals(row.optString("class"))) return;
        Set<Integer> seen = new HashSet<>();
        for (int i = 0; i < list.length(); i++) {
            JSONObject company = list.optJSONObject(i);
            int k = company == null ? -1 : company.optInt("id", -1);
            if (k >= 0 && k < 65535 && seen.add(k)) counts.merge(k, 1, Integer::sum);
        }
    }

    static List<Integer> select(Map<Integer, Integer> counts) {
        List<Integer> order = new ArrayList<>(counts.keySet());
        order.sort(
                Comparator.<Integer>comparingInt(counts::get).reversed().thenComparingInt(x -> x));
        Set<Integer> result = new LinkedHashSet<>(Arrays.asList(76, 6, 117));
        for (int id : order) if (result.size() < 8 && id >= 0 && id < 65535) result.add(id);
        return new ArrayList<>(result);
    }

    static void enable(Context c) throws Exception {
        Map<Integer, Integer> counts = new HashMap<>();
        try (RfLedger ledger = new RfLedger(c, false);
                Cursor rows =
                        ledger.getReadableDatabase()
                                .rawQuery(
                                        "SELECT row FROM (SELECT row,src FROM observation ORDER BY"
                                            + " t DESC LIMIT 2048) WHERE src=? LIMIT 1000",
                                        new String[] {RfEvidence.BLE})) {
            while (rows.moveToNext()) companies(counts, new JSONObject(rows.getString(0)));
        }
        preferences(c)
                .edit()
                .putString("companies", new JSONArray(select(counts)).toString())
                .putBoolean(KEY, true)
                .apply();
    }

    static String add(Context c, List<ScanFilter> filters) {
        try {
            JSONArray ids = new JSONArray(preferences(c).getString("companies", "[]"));
            if (ids.length() < 1 || ids.length() > 8) throw new IllegalArgumentException();
            for (int i = 0; i < ids.length(); i++) {
                filters.add(
                        new ScanFilter.Builder()
                                .setManufacturerData(ids.getInt(i), new byte[0])
                                .build());
            }
            for (String service : new String[] {"180f", "1828"}) {
                ParcelUuid uuid =
                        ParcelUuid.fromString("0000" + service + "-0000-1000-8000-00805f9b34fb");
                filters.add(new ScanFilter.Builder().setServiceUuid(uuid).build());
            }
            return "Compatibility request · company IDs "
                    + ids
                    + " · services 180F and 1828 · selected formats only";
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
    }
}
