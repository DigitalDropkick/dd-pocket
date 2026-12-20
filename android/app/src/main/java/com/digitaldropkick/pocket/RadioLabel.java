package com.digitaldropkick.pocket;

import android.app.Activity;
import android.app.AlertDialog;
import com.digitaldropkick.radio.BroadcastFacts;
import java.text.DateFormat;
import java.util.*;
import org.json.JSONObject;

/** Labels describe the tapped measurement. Registry and history are separate evidence. */
final class RadioLabel {
    static boolean applies(JSONObject row) {
        return BroadcastFacts.supported(row.optString("src"), row.optString("class"));
    }

    static BroadcastFacts facts(JSONObject row) { return BroadcastFacts.from(row); }

    static String title(JSONObject row) {
        String name = row.optString("name").trim();
        if (!applies(row)) return name;
        BroadcastFacts f = facts(row);
        String src=row.optString("src");
        if (RfEvidence.WIFI.equals(src) || RfEvidence.NATIVE.equals(src)) {
            if (!WifiRoles.accessPoint(row)) return f.title();
            return f.title()+" · "+(row.has("ssid_state")?WifiFamily.ssid(row):name);
        }
        if (!RfEvidence.BLE.equals(src)) return name.isEmpty()?f.title():name+" · "+f.title();
        String label = "unknown".equals(f.level()) ? "BLE · " + f.state() : f.title();
        return name.isEmpty() || name.equals("BLE advertisement") ? label : label + " · advertises " + name;
    }

    static boolean contested(JSONObject row) {
        String rank = row.optString("registry_confidence");
        return row.has("enrollment_change") || "disputed".equals(rank) || "review".equals(rank)
                || WifiRoles.wifi(row) && !WifiRoles.accessPoint(row);
    }

    static String display(JSONObject row) {
        if (contested(row)) return title(row);
        String asset = DeviceRecognition.assetLabel(row);
        if (!asset.isEmpty()) return asset;
        if (!row.optString("label").isEmpty()) return row.optString("label");
        return title(row);
    }

    static String retention(JSONObject row) {
        if (row.optBoolean("saved_frame")) return "Saved reading";
        return row.has("saved_frame") || "passive".equals(row.optString("session"))
                ? "Temporary · no committed copy confirmed" : "Saved history";
    }

    static String sampleInfo(JSONObject row) {
        return (row.has("window_median") ? " · median " + row.optDouble("window_median")
                + " dBm · n=" + row.optInt("window_rssi_samples", row.optInt("window_samples")) : "") + "\n" + retention(row);
    }

    static String details(JSONObject row) {
        if (!applies(row)) return "";
        BroadcastFacts f = facts(row);
        return "\nWhy this label?\n" + f.explain() + "\nWhat would confirm it?\n" + f.confirm()
                + "\nBroadcast evidence alone cannot verify identity, ownership or tracking state.\n";
    }

    static void why(Activity owner, JSONObject row, List<JSONObject> history) {
        DateFormat time = DateFormat.getTimeInstance();
        StringBuilder text = new StringBuilder(time.format(new Date(row.optLong("at"))))
                .append(" · ").append(row.optString("src")).append(" · ").append(row.optString("addr"))
                .append(details(row)).append("\nEarlier formats on this address");
        Set<String> seen = new LinkedHashSet<>();
        for (JSONObject earlier : history) {
            if (earlier.optLong("at") >= row.optLong("at")
                    || !row.optString("src").equals(earlier.optString("src"))
                    || !row.optString("addr").equalsIgnoreCase(earlier.optString("addr"))
                    || !row.optString("receiver_node").equals(earlier.optString("receiver_node"))
                    || !row.optString("session").equals(earlier.optString("session"))
                    || !row.optString("class").equals(earlier.optString("class"))) continue;
            String name = facts(earlier).title();
            if (seen.add(name)) text.append("\n").append(time.format(new Date(earlier.optLong("at"))))
                    .append(" · ").append(name);
            if (seen.size() >= 6) break;
        }
        if (seen.isEmpty()) text.append("\nNo earlier sample in this window");
        new AlertDialog.Builder(owner).setTitle(facts(row).title()).setMessage(text)
                .setPositiveButton("Done", null).show();
    }
}
