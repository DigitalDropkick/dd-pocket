package com.digitaldropkick.pocket;

import android.net.wifi.ScanResult;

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
        try {
            for (ScanResult.InformationElement element : result.getInformationElements()) {
                int id = element.getId();
                if (id != 0 && id != 71 && id != 3 && id != 61 && id != 221) continue;
                ByteBuffer bytes = element.getBytes().duplicate();
                if (bytes.remaining() > 255) continue;
                byte[] value = new byte[bytes.remaining()];
                bytes.get(value);
                if (id == 3 && value.length == 1 && value[0] != 0) primary.put("DS Parameter Set", value[0] & 255);
                if (id == 61 && value.length >= 22 && value[0] != 0) primary.put("HT Operation", value[0] & 255);
                if (id == 221 && value.length >= 4) {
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
            }
        } catch (RuntimeException withheld) {
            /* Frequency, RSSI and prior clues still apply. */
        }
        row.put("ssid_state", state)
                .put("scan_batch_ms", batch)
                .put(
                        "channel",
                        ScanResult.convertFrequencyMhzToChannelIfSupported(result.frequency))
                .put("wifi_standard", result.getWifiStandard());
        row.put("channel_evidence", primary).put("setup_clues", new JSONArray(clues));
        if (!profiles.isEmpty()) row.put("mbssid_profiles", new JSONArray(profiles));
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
