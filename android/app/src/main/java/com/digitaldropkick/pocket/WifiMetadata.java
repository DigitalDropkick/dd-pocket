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
        try {
            for (ScanResult.InformationElement element : result.getInformationElements()) {
                int id = element.getId();
                if (id != 0 && id != 71) continue;
                ByteBuffer bytes = element.getBytes().duplicate();
                if (bytes.remaining() > 255) continue;
                byte[] value = new byte[bytes.remaining()];
                bytes.get(value);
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
