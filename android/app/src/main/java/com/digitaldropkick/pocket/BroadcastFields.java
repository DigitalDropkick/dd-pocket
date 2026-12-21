package com.digitaldropkick.pocket;

import org.json.*;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Immutable byte copies at the Android boundary. Decoder support never gates retention. */
final class BroadcastFields {
    static final class Element {
        final int id;
        final byte[] bytes;

        Element(int id, ByteBuffer supplied) {
            this.id = id;
            ByteBuffer value = supplied.duplicate();
            bytes = new byte[value.remaining()];
            value.get(bytes);
        }
    }

    static final class Wifi {
        final List<Element> values = new ArrayList<>();
        final JSONArray fields = new JSONArray();
        int count = -1, missing;

        void add(int id, int extension, ByteBuffer supplied) throws JSONException {
            Element item = new Element(id, supplied);
            JSONObject entry =
                    new JSONObject()
                            .put("id", id)
                            .put("bytes", item.bytes.length)
                            .put("hex", SurveyExports.hex(item.bytes));
            // Android reports the extension separately from the value buffer.
            if (id == 255) entry.put("extension", extension);
            fields.put(entry);
            values.add(item);
        }

        void unavailable(int id) throws JSONException {
            JSONObject entry = new JSONObject().put("state", "unavailable");
            if (id >= 0) entry.put("id", id);
            fields.put(entry);
            missing++;
        }

        boolean complete() {
            return count >= 0 && count == values.size() && missing == 0;
        }

        JSONObject json() throws JSONException {
            JSONObject result =
                    new JSONObject()
                            .put("version", "android-ie/1")
                            .put(
                                    "state",
                                    count < 0
                                            ? "unavailable"
                                            : !complete()
                                                    ? "partial"
                                                    : count == 0 ? "empty" : "retained")
                            .put("fields", fields)
                            .put("retained", values.size());
            if (count >= 0) result.put("supplied", count);
            return result;
        }
    }

    static void advertisement(JSONObject out, byte[] raw, boolean keep) throws JSONException {
        if (raw == null) {
            out.put("byte_state", "unavailable");
            return;
        }
        out.put("raw_bytes", raw.length)
                .put("truncated", false)
                .put("byte_state", keep ? (raw.length == 0 ? "empty" : "retained") : "temporary");
        if (keep) out.put("raw_hex", SurveyExports.hex(raw));
        JSONArray fields = new JSONArray();
        for (int i = 0; i < raw.length; ) {
            int size = raw[i++] & 255;
            if (size == 0) break;
            if (size > raw.length - i) {
                out.put("malformed_ad", true);
                break;
            }
            fields.put(new JSONObject().put("type", raw[i] & 255).put("bytes", size - 1));
            i += size;
        }
        out.put("ad_fields", fields);
    }

    // Same public assignments as the native frame inspector. Unknown IDs remain visible.
    static String meaning(int id, int ext, String data) {
        if (id == 51) {
            if (data.length() < 4) return "Incomplete AP channel report";
            StringBuilder list =
                    new StringBuilder("AP channel report · operating class ")
                            .append(Integer.parseInt(data.substring(0, 2), 16))
                            .append(" · listed channels ");
            for (int i = 2; i < data.length(); i += 2) {
                if (i > 2) list.append(", ");
                list.append(Integer.parseInt(data.substring(i, i + 2), 16));
            }
            return list.append(" · advertised only").toString();
        }
        if (id == 255) {
            switch (ext) {
                case 35:
                    return "HE capabilities";
                case 36:
                    return "HE operation";
                case 38:
                    return "Multi-user EDCA parameters";
                case 39:
                    return "Spatial reuse parameters";
                case 106:
                    return "EHT operation";
                case 107:
                    return "Multi-link element";
                case 108:
                    return "EHT capabilities";
                case 110:
                    return "Multi-link traffic indication";
                default:
                    return "Unrecognized extension";
            }
        }
        switch (id) {
            case 0:
                return "Network name (SSID)";
            case 1:
                return "Supported rates";
            case 3:
                return "DS primary channel";
            case 5:
                return "Traffic indication map (TIM)";
            case 7:
                return "Country";
            case 11:
                return "BSS load";
            case 32:
                return "Power constraint";
            case 35:
                return "Transmit power control report";
            case 37:
                return "Channel switch announcement";
            case 42:
                return "ERP information";
            case 45:
                return "HT capabilities";
            case 48:
                return "RSN security";
            case 50:
                return "Extended supported rates";
            case 54:
                return "Mobility domain";
            case 59:
                return "Supported operating classes";
            case 60:
                return "Extended channel switch";
            case 61:
                return "HT operation";
            case 70:
                return "Radio measurement capabilities";
            case 71:
                return "Multiple BSSID";
            case 74:
                return "Overlapping BSS scan parameters";
            case 107:
                return "Interworking";
            case 108:
                return "Advertisement protocol";
            case 111:
                return "Roaming consortium";
            case 127:
                return "Extended capabilities";
            case 191:
                return "VHT capabilities";
            case 192:
                return "VHT operation";
            case 195:
                return "Transmit power envelope";
            case 199:
                return "Operating mode notification";
            case 201:
                return "Reduced neighbor report";
            case 221:
                return "Vendor-specific";
            case 240:
                return "Fast initial link setup indication";
            case 244:
                return "RSN extension";
            default:
                return "Unrecognized element";
        }
    }

    static String describe(JSONObject row) {
        String source = row.optString("src");
        if (RfEvidence.WIFI.equals(source)) {
            JSONObject list = row.optJSONObject("wifi_elements");
            if (list == null)
                return "No element buffers in this reading. Older Android summaries cannot"
                        + " reconstruct the frame.";
            JSONArray fields = list.optJSONArray("fields");
            StringBuilder out =
                    new StringBuilder("Android element buffers · ")
                            .append(list.optString("state", "unknown"))
                            .append(
                                    "\n"
                                        + "In supplied order. Extension IDs are separate. Android"
                                        + " can omit fields.");
            for (int i = 0; fields != null && i < fields.length(); i++) {
                JSONObject f = fields.optJSONObject(i);
                out.append("\n\n#").append(i + 1).append(" · ID ");
                if (f == null) {
                    out.append("unknown · unreadable");
                    continue;
                }
                out.append(f.optString("id", "unknown"));
                if (f.has("extension")) out.append(" · ext ").append(f.optInt("extension"));
                if (!f.has("hex")) {
                    out.append(" · unavailable");
                    continue;
                }
                String value = f.optString("hex");
                int count = f.optInt("bytes", -1);
                out.append(" · ").append(count).append(" bytes");
                if (count < 0 || value.length() != 2L * count || !value.matches("[a-fA-F0-9]*"))
                    out.append(" · malformed or partial");
                else
                    out.append(" · ")
                            .append(meaning(f.optInt("id", -1), f.optInt("extension", -1), value));
                out.append("\n").append(value);
            }
            return out.toString();
        }
        if (RfEvidence.NATIVE.equals(source)) {
            JSONObject ad = row.optJSONObject("advertisement");
            return "Native Wi-Fi · element IDs "
                    + (ad == null ? "unavailable" : ad.optString("element_ids", "unavailable"))
                    + "\n"
                    + "Use Inspect original frames for the captured bytes when a verified PCAP is"
                    + " present. A list of IDs cannot recreate them.";
        }
        if (!RfEvidence.BLE.equals(source)) return "";
        JSONObject m = row.optJSONObject("metadata");
        if (m == null || !m.has("raw_hex"))
            return "No original scan record in this reading. Check the saved survey for retained"
                    + " data.";
        String hex = m.optString("raw_hex");
        StringBuilder out =
                new StringBuilder("BLE · Android scan record · ")
                        .append(hex.length() / 2)
                        .append(" bytes");
        if (m.optBoolean("truncated")
                || m.optInt("raw_bytes", hex.length() / 2) * 2L != hex.length())
            out.append(" · incomplete storage");
        if (m.optInt("data_status", -1) == 2) out.append(" · truncated by controller");
        if (hex.length() % 2 != 0 || !hex.matches("[a-fA-F0-9]*"))
            return out.append("\nInvalid hex · see Original JSON").toString();
        for (int i = 0; i < hex.length(); ) {
            int size = Integer.parseInt(hex.substring(i, i + 2), 16);
            out.append("\n\nOffset ").append(i / 2);
            if (size == 0) {
                out.append(" · terminator and remainder\n").append(hex.substring(i));
                break;
            }
            i += 2;
            if (size > (hex.length() - i) / 2) {
                out.append(" · incomplete · declared ")
                        .append(size)
                        .append(" bytes including type\n")
                        .append(hex.substring(i));
                break;
            }
            out.append(" · type 0x")
                    .append(hex.substring(i, i + 2).toUpperCase(Locale.ROOT))
                    .append(" · ")
                    .append(size - 1)
                    .append(" bytes\n")
                    .append(hex, i + 2, i + 2 * size);
            i += 2 * size;
        }
        return out.toString();
    }
}
