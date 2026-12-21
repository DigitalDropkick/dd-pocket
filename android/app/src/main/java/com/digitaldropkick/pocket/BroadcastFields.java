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
