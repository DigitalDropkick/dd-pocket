package com.digitaldropkick.pocket;

import org.json.*;

import java.util.*;

/**
 * RF measurements in the receiver frame. Times are Unix milliseconds, except in backend receipts.
 */
final class RfEvidence {
    static final String LORA = "LoRa",
            NATIVE = "Native Wi-Fi",
            WIFI = "Android Wi-Fi",
            BLE = "Bluetooth LE";
    static final String[] SOURCES = {LORA, NATIVE, WIFI, BLE, PhoneBluetooth.CLASSIC};
    static final long FRESH = 30_000, WINDOW = 300_000;

    static long freshFor(String source) {
        if (WIFI.equals(source)) return 90_000;
        if (LORA.equals(source)) return 120_000;
        if (NATIVE.equals(source)) return 20_000;
        if (PhoneBluetooth.CLASSIC.equals(source)) return 45_000;
        return FRESH;
    }

    static boolean recent(long time, long now, long span) {
        return time > 0 && time <= now && now - time <= span;
    }

    static boolean signal(double n) {
        return Double.isFinite(n) && n >= -160 && n <= 0;
    }

    static boolean signal(String src, double n) {
        if (BLE.equals(src) || PhoneBluetooth.CLASSIC.equals(src))
            return Double.isFinite(n) && n >= -127 && n <= 126;
        return signal(n);
    }

    static long ms(JSONObject obj, String key) {
        double s = obj.optDouble(key, 0);
        return Double.isFinite(s) && s > 0 && s < 1e11 ? (long) (s * 1000) : 0;
    }

    static String clean(String s) {
        return s.replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").trim();
    }

    static String bounded(String s) {
        String c = clean(s);
        return c.substring(0, Math.min(120, c.length()));
    }

    static JSONObject event(
            String src,
            String key,
            String addr,
            String name,
            long at,
            String kind,
            double rssi,
            int samples)
            throws JSONException {
        if (at <= 0 || key.isEmpty() || addr.isEmpty() || samples < 1)
            throw new JSONException("Invalid observation");
        JSONObject e =
                new JSONObject()
                        .put("src", src)
                        .put("key", key)
                        .put("addr", bounded(addr))
                        .put("name", bounded(name))
                        .put("at", at)
                        .put("class", kind)
                        .put("samples", samples);
        if (signal(src, rssi)) e.put("rssi", rssi);
        return e;
    }

    static JSONObject packet(JSONObject p, String sid) throws JSONException {
        String addr = p.getString("source"), kind = p.getString("class");
        if (!sid.matches("[a-f0-9]{32}") || !addr.matches("![0-9a-f]{8}") || p.getLong("seq") <= 0)
            throw new JSONException("Invalid packet identity");
        long received = ms(p, "time"), rx = ms(p, "rx_time");
        JSONObject e =
                event(
                                LORA,
                                sid + "/" + p.getLong("seq"),
                                addr,
                                "Mesh packet",
                                rx > 0 ? rx : received,
                                kind,
                                p.optDouble("rssi"),
                                1)
                        .put("path", p.optString("path", "unknown"))
                        .put("measurement_scope", "receiving radio link")
                        .put("coordinate_role", "receiver")
                        .put("via_mqtt", p.optBoolean("via_mqtt"))
                        .put("gps_reason", p.optString("gps_reason", "unrecorded"))
                        .put("received", received)
                        .put("rx_time", rx)
                        .put("session", sid)
                        .put("transport", p.optInt("transport"))
                        .put("packet_id", p.optLong("packet_id"))
                        .put("hop_start", p.opt("hop_start"))
                        .put("hop_limit", p.opt("hop_limit"));
        for (String key :
                new String[] {
                    "receiver_node", "destination", "relay_node", "next_hop", "arrival_phase"
                }) if (p.has(key) && !p.isNull(key)) e.put(key, p.get(key));
        double snr = p.optDouble("snr");
        if (Double.isFinite(snr) && Math.abs(snr) <= 128) e.put("snr", snr);
        JSONObject fix = p.optJSONObject("observer_gps");
        if (kind.equals("fresh")
                && validFix(fix)
                && rx > 0
                && Math.abs(ms(fix, "time") - rx) <= 15000) e.put("fix", fix);
        return e;
    }

    static boolean validFix(JSONObject f) {
        return f != null
                && Math.abs(f.optDouble("lat")) <= 90
                && Math.abs(f.optDouble("lon")) <= 180
                && Double.isFinite(f.optDouble("accuracy_m"))
                && f.optDouble("accuracy_m") >= 0
                && ms(f, "time") > 0;
    }

    static boolean localRf(JSONObject e) {
        String kind = e.optString("class");
        return kind.equals("fresh")
                || kind.equals("beacon")
                || kind.equals("dwell")
                || kind.equals("advertisement")
                || kind.equals("platform_update")
                || kind.equals("classic_response");
    }

    static JSONObject stationRecord(JSONObject p, String sid, String antenna) throws JSONException {
        JSONObject e = packet(p, sid);
        if (!"fresh".equals(e.optString("class"))
                || !e.has("rssi")
                || ms(p, "rx_time") == 0
                || p.optBoolean("via_mqtt")
                || p.optInt("transport") < 1
                || p.optInt("transport") > 4) return null;
        JSONObject measurements =
                new JSONObject()
                        .put("rssi", e.get("rssi"))
                        .put("snr", e.opt("snr"))
                        .put("antenna_label", bounded(antenna))
                        .put("survey_id", sid);
        return new JSONObject()
                .put("record_type", "observation")
                .put("ident", "ddp/" + e.getString("key"))
                .put("node", e.getString("addr"))
                .put("kind", "packet")
                .put("observed", p.getDouble("time"))
                .put("measurement_time", p.getDouble("rx_time"))
                .put("measurements", measurements)
                .put(
                        "evidence",
                        new JSONObject()
                                .put("transport", p.getInt("transport"))
                                .put("via_mqtt", false)
                                .put("receiver", "dd-pocket")
                                .put("antenna", bounded(antenna))
                                .put("hop_start", p.opt("hop_start"))
                                .put("hop_limit", p.opt("hop_limit")));
    }

    static JSONObject receiverPosition(JSONObject packet, JSONObject session, boolean consent)
            throws JSONException {
        if (!consent || session.optInt("gps") != 1) return null;
        String receiver = session.optString("node"), sid = session.optString("id");
        JSONObject fix = packet.optJSONObject("observer_gps");
        if (!receiver.matches("![0-9a-f]{8}")
                || !validFix(fix)
                || stationRecord(packet, sid, session.optString("antenna")) == null) return null;
        long t = ms(fix, "time"), rx = ms(packet, "rx_time"), delivery = ms(packet, "time");
        if (Math.abs(rx - t) > 15000 || delivery < t || delivery - t > 15000) return null;
        JSONObject pos =
                new JSONObject()
                        .put("latitude", fix.getDouble("lat"))
                        .put("longitude", fix.getDouble("lon"));
        return new JSONObject()
                .put("record_type", "observation")
                .put("ident", "ddp/" + sid + "/receiver/" + t)
                .put("node", receiver)
                .put("kind", "position")
                .put("observed", fix.getDouble("time"))
                .put("measurement_time", fix.getDouble("time"))
                .put(
                        "measurements",
                        new JSONObject()
                                .put("position", pos)
                                .put("accuracy_m", fix.getDouble("accuracy_m"))
                                .put("antenna_label", bounded(session.optString("antenna")))
                                .put("survey_id", sid))
                .put(
                        "evidence",
                        new JSONObject()
                                .put("kind", "position")
                                .put("label", "Co-located handset receiver GPS"));
    }

    static String state(
            String src,
            JSONObject health,
            List<JSONObject> rows,
            long now,
            boolean demo,
            boolean linked) {
        if (demo) return "Simulated";
        JSONObject h = health.optJSONObject(src);
        String s = h == null ? "" : h.optString("state");
        if ((src.equals(LORA) || src.equals(NATIVE)) && (h == null || !h.optBoolean("native"))) {
            if (!linked
                    || !health.optBoolean(
                            src.equals(LORA) ? "lora_readable" : "wifi_readable", true))
                return h == null ? "Unavailable" : "Cached";
        }
        if (src.equals(LORA) && s.equals("gps_only")) return "GPS only";
        if (src.equals(LORA)
                && Arrays.asList(
                                "disconnected",
                                "wrong_radio",
                                "failed",
                                "unavailable",
                                "paused",
                                "stopped",
                                "interrupted",
                                "insufficient",
                                "complete",
                                "awaiting_usb",
                                "handshake")
                        .contains(s))
            return s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1).replace('_', ' ');
        if (Arrays.asList(
                        "failed",
                        "interrupted",
                        "stopped",
                        "complete",
                        "partial",
                        "screen_off",
                        "insufficient",
                        "unavailable",
                        "low_battery",
                        "recovery_unverified")
                .contains(s))
            return s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1).replace('_', ' ');
        boolean history = false, held = false;
        for (JSONObject e : rows)
            if (src.equals(e.optString("src"))) {
                history = true;
                held |= e.optString("class").equals("platform_cache");
                boolean same =
                        h != null
                                && (src.equals(NATIVE)
                                        ? h.optString("session").equals(e.optString("survey"))
                                                || h.optString("session")
                                                        .equals(e.optString("session"))
                                        : h.optString("session").equals(e.optString("session")));
                if (same
                        && localRf(e)
                        && recent(e.optLong("at"), now, freshFor(src))
                        && h != null
                        && recent(h.optLong("at"), now, FRESH)
                        && (s.equals("listening") || s.equals("dwell") || s.equals("collecting")))
                    return "Live";
            }
        if (h != null
                && recent(h.optLong("at"), now, FRESH)
                && (s.equals("listening") || s.equals("collecting"))) return "Listening";
        if (s.equals("collecting")) return "Interrupted";
        if (held) return "Cached";
        return history ? "Historical" : h == null ? "Unavailable" : "Idle";
    }

    static String addressKey(JSONObject e) {
        return e.optString("src")
                + "|"
                + e.optString("addr")
                + "|"
                + e.optString("site")
                + "|"
                + e.optInt("mhz");
    }

    static String provenance(JSONObject e, JSONObject site) {
        if (!e.optString("label").isEmpty())
            return "Operator labeled this exact identity: " + bounded(e.optString("label"));
        if (BLE.equals(e.optString("src")) && e.optBoolean("bonded"))
            return "Locally bonded · Android bond table";
        if (site != null
                && e.optString("src").equals(NATIVE)
                && !e.optString("site").isEmpty()
                && e.optString("site").equals(site.optString("site"))) {
            JSONArray eq = site.optJSONArray("equipment");
            for (int i = 0; eq != null && i < eq.length(); i++) {
                JSONObject item = eq.optJSONObject(i);
                if (item != null && e.optString("addr").equalsIgnoreCase(item.optString("bssid")))
                    return "Operator labeled · " + bounded(item.optString("name"));
            }
        }
        return "Unfamiliar · no equipment approval";
    }

    static String baseline(JSONObject e, JSONObject site) {
        JSONObject cmp = site == null ? null : site.optJSONObject("comparison"),
                ref = cmp == null ? null : cmp.optJSONObject("rf_reference");
        if (ref == null
                || !e.optString("src").equals(NATIVE)
                || e.optString("site").isEmpty()
                || !e.optString("site").equals(cmp.optString("site")))
            return "Outside reference scope";
        String cutoff = ref.optString("through"), survey = e.optString("survey");
        if (!cutoff.matches("[0-9]{8}-[0-9]{6}")
                || survey.length() < 15
                || survey.substring(0, 15).compareTo(cutoff) <= 0)
            return "Outside later comparison window";
        int mhz = e.optInt("mhz");
        JSONArray freqs = ref.optJSONArray("frequencies");
        boolean covered = false;
        for (int i = 0; freqs != null && i < freqs.length(); i++) covered |= freqs.optInt(i) == mhz;
        if (!covered) return "Limited reference coverage";
        JSONArray pairs = ref.optJSONArray("pairs");
        for (int i = 0; pairs != null && i < pairs.length(); i++) {
            JSONArray p = pairs.optJSONArray(i);
            if (p != null
                    && p.optInt(1) == mhz
                    && p.optString(0).equalsIgnoreCase(e.optString("addr")))
                return "Seen in frozen reference";
        }
        return ref.optBoolean("complete") ? "New to frozen reference" : "Reference list incomplete";
    }
}
