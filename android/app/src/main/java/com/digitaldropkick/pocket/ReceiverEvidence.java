package com.digitaldropkick.pocket;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/** Pure presentation rules. A receipt, a live callback and an active owner are separate evidence. */
final class ReceiverEvidence {
    static final long HEARTBEAT = 15_000;
    static final class Card {
        final String title, summary, detail;
        Card(String title, String summary, String detail) {
            this.title = title;
            this.summary = summary;
            this.detail = detail;
        }
    }

    static String age(long then, long now) {
        if (then <= 0) return "unavailable";
        if (then > now) return "clock changed";
        long s = (now - then) / 1000;
        return (s < 60 ? s + " s" : s < 3600 ? s / 60 + " min"
                : s < 86400 ? s / 3600 + " h" : s / 86400 + " d") + " ago";
    }

    static String instant(long time) {
        return time <= 0 ? "unknown" : new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date(time));
    }

    static String temporary(JSONObject live, long now) {
        if (live == null || !live.optString("session").isEmpty()
                || !RfEvidence.recent(live.optLong("at"), now, HEARTBEAT)) return "";
        String state = live.optString("state");
        if (state.isEmpty() || "Off".equals(state) || "Using the persistent recorder".equals(state)) return "";
        return "Temporary Live · " + state;
    }

    static String intervals(JSONObject m) {
        JSONArray a = m.optJSONArray("intervals");
        if (a == null || a.length() == 0) return "No registered interval reported";
        StringBuilder text = new StringBuilder("Registered intervals · local time");
        int start = Math.max(0, a.length() - 6);
        long older = start + m.optLong("omitted_intervals");
        if (older > 0) text.append(" · ").append(older).append(" earlier");
        for (int i = start; i < a.length(); i++) {
            JSONArray span = a.optJSONArray(i);
            if (span == null || span.length() != 3) continue;
            text.append("\n").append(instant(span.optLong(0))).append(" – ")
                    .append(span.isNull(1) ? "open at snapshot" : instant(span.optLong(1)))
                    .append(" · ").append(span.optLong(2) / 1000).append(" s");
        }
        return text.toString();
    }

    static Card android(String source, String hardware, String owner, String lease,
                        JSONObject live, JSONObject m, long lastLegacy, long now) {
        String temp = temporary(live, now);
        String summary = temp.isEmpty() ? "No active recorder indicated" : "Temporary Live";
        boolean same = !lease.isEmpty() && lease.equals(m.optString("session")) && m.optInt("version") == 1;
        boolean current = same && RfEvidence.recent(m.optLong("updated_ms"), now, HEARTBEAT);
        if (!lease.isEmpty()) {
            summary = owner + " · " + (current ? m.optString("state", "unknown")
                    : same ? "stale receipt" : "awaiting receipt");
        }
        StringBuilder text = new StringBuilder(hardware);
        if (!temp.isEmpty()) text.append("\n").append(temp);
        if (m.optInt("version") != 1) {
            text.append("\nRecorder timing unavailable");
            if (lastLegacy > 0) text.append("\nLast saved measurement ").append(age(lastLegacy, now));
        } else {
            long t = m.optLong("committed_measurement_ms");
            if (current) summary += t > 0 ? " · saved " + age(t, now) : " · no fresh save yet";
            long measured = m.optLong("last_measured_ms");
            String freshness = measured <= 0 ? "unobserved"
                    : RfEvidence.recent(measured, now, RfEvidence.freshFor(source)) ? "fresh"
                    : measured > now ? "clock changed" : "stale";
            text.append(current ? "\n\nRecorder" : "\n\nPrevious recorder receipt")
                    .append(" · ").append(age(m.optLong("updated_ms"), now)).append("\n")
                    .append(CaptureMetrics.describe(m, now, current))
                    .append("\nLatest measurement ").append(freshness);
            if (measured > 0) text.append(" · ").append(age(measured, now));
            text.append(" · ").append(m.optLong("accepted")).append(" accepted")
                    .append("\n").append(intervals(m));
            if (m.optLong("commit_lag_count") > 0)
                text.append("\nMean write delay ").append(m.optLong("commit_lag_total_ms")
                        / m.optLong("commit_lag_count")).append(" ms · peak ")
                        .append(m.optLong("max_commit_lag_ms")).append(" ms");
            if (RfEvidence.BLE.equals(source))
                text.append("\n").append(m.optLong("filtered_callbacks")).append(" filtered callbacks")
                        .append(" · results can overlap the unfiltered scan");
        }
        return new Card(source, summary, text.toString());
    }

    static String nativeMeasurements(JSONObject stream, JSONObject saved, long now) {
        if (stream.length() == 0) return "No native journal receipt";
        JSONObject drops = stream.optJSONObject("drops_by_mhz");
        long known = 0;
        int channels = 0;
        if (drops != null) for (java.util.Iterator<String> i = drops.keys(); i.hasNext();) {
            long n = drops.optLong(i.next(), -1);
            if (n >= 0) { known += n; channels++; }
        }
        return "Stream " + stream.optString("state", "unknown").replace('_', ' ')
                + " · update " + age(stream.optLong("at"), now)
                + (stream.has("ingested") ? "\n" + stream.optLong("ingested") + " journal rows · "
                    + stream.optLong("backlog") + " pending import" : "\nImport count unknown")
                + (stream.has("frequency_mhz") ? "\nBackend frequency " + stream.optInt("frequency_mhz") + " MHz" : "")
                + "\nLatest committed beacon " + age(saved.optLong("at"), now)
                + (saved.has("mhz") ? " · " + saved.optInt("mhz") + " MHz" : "")
                + (stream.has("rejected") ? "\nRejected " + stream.optLong("rejected")
                    + " · other frequency " + stream.optLong("other_frequency") : "")
                + "\nReported capture drops " + (channels == 0 ? "unknown" : known + " across " + channels + " channels")
                + "\nRF loss and callback delay unknown";
    }

    static String dwells(JSONObject result) {
        JSONObject recovery = result.optJSONObject("recovery");
        StringBuilder text = new StringBuilder("Recovery ")
                .append(recovery == null ? "unconfirmed" : recovery.optString("outcome", "unknown"));
        JSONArray channels = result.optJSONArray("channels");
        if (channels == null || channels.length() == 0) return text.append(" · dwell timing unavailable").toString();
        text.append("\n").append("channel_hold".equals(result.optString("profile"))
                ? "Channel hold" : "Recorded channels");
        for (int i = 0; i < Math.min(channels.length(), 24); i++) {
            JSONObject c = channels.optJSONObject(i);
            if (c == null) continue;
            text.append("\n").append(c.optString("frequency_mhz", "?")).append(" MHz")
                    .append(" · ").append(c.optString("status", "unknown").replace('_', ' '));
            if (c.has("requested_seconds")) text.append(CustomBeaconPlan.timing(c));
            else text.append(" · dwell timing unavailable");
        }
        return text.toString();
    }

    static String owner(JSONObject session, String run, String roundName, long now) {
        if (session.length() == 0) return "No saved receiver session";
        if (!session.isNull("ended") || !RfEvidence.recent(RfEvidence.ms(session, "heartbeat"), now, HEARTBEAT))
            return "Previous session · " + age(RfEvidence.ms(session, "heartbeat"), now);
        String holder = session.optString("round_owner");
        String owner = holder.isEmpty() ? session.optBoolean("automatic") ? "Remembered USB" : "Receiver service"
                : holder.equals(run) ? roundName : "Prior cycle";
        return owner + " · " + session.optString("state", "unknown").replace('_', ' ');
    }

    static String usb(JSONObject session, long now) {
        JSONObject health = session.optJSONObject("usb_health");
        if (health == null) return "USB timing and counts unavailable";
        JSONObject counts = health.optJSONObject("counts"), last = health.optJSONObject("last");
        if (counts == null || last == null) return "USB timing and counts unavailable";
        return "Last frame " + age(RfEvidence.ms(last, "frame"), now)
                + " · last packet " + age(RfEvidence.ms(last, "packet"), now)
                + "\nFresh RF arrivals " + counts.optLong("packet_fresh")
                + " · last received " + age(RfEvidence.ms(last, "fresh_rf"), now)
                + "\nHistorical " + counts.optLong("packet_historical")
                + " · MQTT " + counts.optLong("packet_mqtt") + " · local " + counts.optLong("packet_local")
                + "\nHandshake overflow " + counts.optLong("handshake_packet_overflow")
                + " · RF loss unknown";
    }

    static String gnss(JSONObject session, JSONObject fix, long now) {
        if (session.optInt("gps") != 1) return "No GNSS session indicated";
        if (!session.isNull("ended") || !RfEvidence.recent(RfEvidence.ms(session, "heartbeat"), now, HEARTBEAT))
            return "Previous GNSS session";
        if (session.optBoolean("paused") || "paused".equals(session.optString("state"))) return "GNSS paused";
        long t = RfEvidence.ms(fix, "time");
        if (!RfEvidence.validFix(fix)) return "GPS requested · no verified fix yet";
        return (fix.optBoolean("mock") ? "Mock fix" : "Saved fix") + " · " + age(t, now);
    }

    static String cells(int serving, int other, long latest, long elapsed) {
        String age = latest > 0 && latest <= elapsed ? age(latest, elapsed) : "unavailable";
        return serving + " registered · " + other + " other infrastructure records"
                + "\nNewest modem cache entry " + age + " · cache may be stale";
    }
}
