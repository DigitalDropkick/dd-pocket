package com.digitaldropkick.pocket;

import android.net.wifi.ScanResult;
import com.digitaldropkick.radio.BssLoad;
import com.digitaldropkick.radio.ApAdmission;

import org.json.*;

import java.nio.ByteBuffer;
import java.util.*;

final class WifiMetadata {
    static void add(JSONObject row, ScanResult result, long batch) throws JSONException {
        String name = result.SSID;
        boolean named =
                name != null
                        && !name.isEmpty()
                        && !"<unknown ssid>".equalsIgnoreCase(name)
                        && !name.chars().allMatch(c -> c == 0);
        String state = named ? "named" : "unavailable";
        Set<String> profiles = new LinkedHashSet<>();
        JSONObject primary = new JSONObject();
        Set<String> clues = new LinkedHashSet<>();
        if (named && name.toLowerCase(Locale.ROOT).matches("^(tapo[_-]|direct-).*"))
            clues.add("SSID prefix suggests setup or Wi-Fi Direct; name only");
        ManagedProduct product=new ManagedProduct();
        ApAdmission policy=new ApAdmission();
        int reports = 0;
        byte[] first = null;
        BroadcastFields.Wifi input = new BroadcastFields.Wifi();
        try {
            List<ScanResult.InformationElement> supplied = result.getInformationElements();
            input.count = supplied.size();
            for (int n = 0; n < input.count; n++) {
                int id = -1;
                try {
                    ScanResult.InformationElement field = supplied.get(n);
                    id = field.getId();
                    input.add(id, id == 255 ? field.getIdExt() : -1, field.getBytes());
                } catch (RuntimeException unavailable) {
                    input.unavailable(id);
                }
            }
        } catch (RuntimeException withheld) {
            // The platform may omit the entire list.
        }
        row.put("wifi_elements",input.json());
        boolean available = input.complete();
        for (BroadcastFields.Element element : input.values) {
            try {
                int id = element.id;
                byte[] value = element.bytes;
                if (id == 11) {
                    reports++;
                    if (reports == 1 && value.length == 5) first = value;
                    continue;
                }
                if (value.length > 255) continue;
                if (id == 3 && value.length == 1 && value[0] != 0) primary.put("DS Parameter Set", value[0] & 255);
                if (id == 61 && value.length >= 22 && value[0] != 0) primary.put("HT Operation", value[0] & 255);
                if (id == 221 && value.length >= 4) {
                    policy.vendor(value);
                    product.vendor(value);
                    int vendor = ByteBuffer.wrap(value).getInt();
                    if (vendor == 0x0050f204) clues.add("WPS vendor element");
                    if (vendor == 0x506f9a09) clues.add("Wi-Fi Direct (P2P) vendor element");
                }
                if (id == 71) profiles.addAll(WifiFamily.profiles(result.BSSID, value));
                if (id == 0) {
                    boolean blank = true;
                    for (byte b : value)
                        if (b != 0) {
                            blank = false;
                            break;
                        }
                    if (blank && !named) state = "hidden";
                    else if (!named) state = "nontext";
                }
            } catch (RuntimeException malformed) {
                available = false;
                row.put("wifi_decode_incomplete", true);
            }
        }
        // Android supplies a subset of the original elements. An omission cannot establish absence.
        BssLoad load = available && reports > 0 ? BssLoad.decode(first, reports, true)
                : BssLoad.missing("unavailable");
        JSONObject fact = new JSONObject().put("version", BssLoad.VERSION).put("state", load.state);
        if ("reported".equals(load.state)) {
            fact.put("stations", load.stations).put("utilization_255", load.busy)
                    .put("utilization_percent", load.percent()).put("admission_32us_per_s", load.admission);
        }
        row.put("bss_load", fact);
        JSONObject wps=product.result(available);
        if(wps!=null) row.put("wps_type",wps);
        String stateOfPolicy=available ? policy.state(true) : "unavailable";
        if ("absent".equals(stateOfPolicy)) stateOfPolicy="unavailable";
        JSONObject restriction=new JSONObject().put("revision",ApAdmission.REVISION).put("state",stateOfPolicy);
        if ("disallowed".equals(stateOfPolicy) || "unknown".equals(stateOfPolicy))
            restriction.put("reason",policy.reason());
        row.put("association_policy",restriction);
        row.put("ssid_state", state)
                .put("scan_batch_ms", batch)
                .put(
                        "channel",
                        ScanResult.convertFrequencyMhzToChannelIfSupported(result.frequency))
                .put("wifi_standard", result.getWifiStandard());
        row.put("channel_evidence", primary).put("setup_clues", new JSONArray(clues));
        if (!profiles.isEmpty()) row.put("mbssid_profiles", new JSONArray(profiles));
    }

    static String loadDetails(JSONObject row) {
        JSONObject ad = row.optJSONObject("advertisement");
        JSONObject load = (ad == null ? row : ad).optJSONObject("bss_load");
        String state = load != null && BssLoad.VERSION.equals(load.optString("version"))
                ? load.optString("state") : "summary";
        BssLoad report = BssLoad.missing(state);
        if ("reported".equals(state)) {
            report = BssLoad.values(integer(load, "stations"), integer(load, "utilization_255"),
                    integer(load, "admission_32us_per_s"));
        }
        JSONObject field=ad==null?row:ad;
        boolean partial=ad!=null && ad.has("information_elements_complete") && !ad.optBoolean("information_elements_complete");
        if(partial)report=BssLoad.missing("truncated");
        JSONObject policy=field.optJSONObject("association_policy");
        String notice=policy!=null && ApAdmission.REVISION.equals(policy.optString("revision"))
                ?policy.optString("state"):"unavailable";
        String text = report.describe()+"\n"+ApAdmission.describe(partial?"incomplete":notice,
                policy==null?-1:integer(policy,"reason"));
        if ("platform_cache".equals(row.optString("class"))) text = "Cached · " + text;
        JSONObject neighbors = ad == null ? null : ad.optJSONObject("neighbor_report");
        if (neighbors != null && "reported".equals(neighbors.optString("state"))
                && neighbors.optInt("six_ghz_references") > 0) {
            text += "\n6 GHz neighbor references · " + neighbors.optInt("six_ghz_references")
                    + " · advertised only. Direct reception unknown.";
        }
        return text;
    }

    private static int integer(JSONObject load, String key) {
        Object value = load.opt(key);
        return value instanceof Integer ? (Integer) value : -1;
    }

    static String standard(int id) {
        return switch (id) {
            case 1 -> "802.11a/b/g (legacy)";
            case 4 -> "802.11n";
            case 5 -> "802.11ac";
            case 6 -> "802.11ax";
            case 7 -> "802.11ad";
            case 8 -> "802.11be";
            default -> "Unavailable";
        };
    }
}
