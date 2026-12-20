package com.digitaldropkick.pocket;

import java.util.ArrayDeque;
import org.json.JSONObject;

/** Short-lived, one-to-one evidence of delivery through both Android scan registrations. */
final class BleOverlap {
    static final int VERSION = 1;
    static final long MAX_SKEW_NS = 5_000_000L;
    static final long MAX_DELIVERY_NS = 250_000_000L;
    private static final int LIMIT = 128;
    private final ArrayDeque<Delivery> pending = new ArrayDeque<>();

    private static final class Delivery {
        final String address, packet;
        final long measured, delivered;
        final boolean filtered;

        Delivery(String address, String packet, long measured, long delivered, boolean filtered) {
            this.address = address;
            this.packet = packet;
            this.measured = measured;
            this.delivered = delivered;
            this.filtered = filtered;
        }
    }

    // The exact journal key is authoritative. Consume its opposite delivery too, so
    // a slightly later, independent reading cannot reuse that first half of a pair.
    void exact(String address, long measured, boolean filtered) {
        pending.removeIf(d -> d.filtered != filtered && d.measured == measured
                && d.address.equals(address));
    }

    // Use only complete private scan records, after successful projection. Never
    // suppress a reading based on the display state, a company ID or a generic name.
    private static String packet(JSONObject m) {
        if (m == null || !m.optBoolean("record_available") || m.optBoolean("truncated", true)
                || m.optBoolean("malformed_ad") || m.optInt("data_status", -1) != 0
                || m.optJSONArray("ad_fields") == null || m.optJSONArray("ad_fields").length() == 0)
            return null;
        String hex = m.optString("raw_hex", "");
        int n = m.optInt("raw_bytes", -1);
        if (n < 2 || n > 1650 || hex.length() != n * 2) return null;
        try {
            return hex + "/" + m.getInt("platform_rssi") + "/" + m.getInt("primary_phy")
                    + "/" + m.getInt("secondary_phy") + "/" + m.getBoolean("legacy")
                    + "/" + m.getBoolean("connectable") + "/" + m.optInt("sid", -1)
                    + "/" + m.optInt("tx_dbm", Integer.MIN_VALUE)
                    + "/" + m.optInt("periodic_interval_1_25ms", -1);
        } catch (Exception unavailable) {
            return null;
        }
    }

    /** Returns the absolute measurement skew of a probable mirror, or -1 to save this reading. */
    long pair(String address, long measured, long delivered, boolean filtered, JSONObject metadata) {
        while (!pending.isEmpty() && delivered - pending.peekFirst().delivered > MAX_DELIVERY_NS)
            pending.removeFirst();
        String key = packet(metadata);
        if (key == null) return -1;
        Delivery match = null;
        boolean ambiguous = false;
        for (Delivery prior : pending) {
            if (prior.filtered == filtered || Math.abs(prior.measured - measured) > MAX_SKEW_NS
                    || Math.abs(prior.delivered - delivered) > MAX_DELIVERY_NS
                    || !prior.address.equals(address) || !prior.packet.equals(key)) continue;
            if (match != null) {
                ambiguous = true;
                break;
            }
            match = prior;
        }
        if (match != null && !ambiguous) {
            pending.remove(match);
            return Math.abs(match.measured - measured);
        }
        if (pending.size() >= LIMIT) pending.removeFirst();
        pending.addLast(new Delivery(address, key, measured, delivered, filtered));
        return -1;
    }
}
