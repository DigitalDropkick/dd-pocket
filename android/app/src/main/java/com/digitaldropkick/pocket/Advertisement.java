package com.digitaldropkick.pocket;

import android.bluetooth.le.*;
import android.os.*;

import org.json.*;

import java.util.*;

/**
 * UUID normalization, protocol-family and Remote ID framing adapted from N0RMA by Ryan Davis (MIT).
 * See assets/licenses/N0RMA.txt and docs/rc4/upstream.md for the pinned source and changes.
 */
final class Advertisement {
    static final String SUFFIX = "-0000-1000-8000-00805f9b34fb";

    static String alias(String uuid) {
        String s = uuid.toLowerCase(Locale.ROOT);
        return s.matches("0000[0-9a-f]{4}" + SUFFIX) ? s.substring(4, 8) : s;
    }

    static String family(String uuid) {
        switch (alias(uuid)) {
            case "feed":
            case "fd84":
                return "Tile service signature";
            case "fd5a":
                return "Samsung accessory service signature";
            case "fe33":
            case "fe65":
                return "Chipolo service signature";
            case "fcb2":
            case "fd44":
                return "Find My accessory service signature";
            case "fe2c":
                return "Fast Pair service signature";
            case "fffa":
                return "Remote ID service identifier";
            default:
                return AssignedNumbers.SERVICES.getOrDefault(uuid, "Unassigned in local reference");
        }
    }

    static boolean remoteEnvelope(byte[] b) {
        if (b == null || b.length < 27 || (b[0] & 255) != 13) return false;
        int type = (b[2] & 255) >>> 4;
        if (type != 15) return type <= 5 && b.length == 27;
        return b.length >= 5
                && (b[3] & 255) == 25
                && (b[4] & 255) >= 1
                && (b[4] & 255) <= 9
                && b.length == 5 + 25 * (b[4] & 255);
    }

    static JSONObject metadata(ScanResult result, boolean includePayload, boolean temporary) throws JSONException {
        JSONObject out =
                new JSONObject()
                        .put("connectable", result.isConnectable())
                        .put("legacy", result.isLegacy())
                        .put("platform_rssi", result.getRssi())
                        .put("primary_phy", result.getPrimaryPhy())
                        .put("secondary_phy", result.getSecondaryPhy())
                        .put("data_status", result.getDataStatus());
        if (result.getAdvertisingSid() != ScanResult.SID_NOT_PRESENT)
            out.put("sid", result.getAdvertisingSid());
        if (result.getTxPower() != ScanResult.TX_POWER_NOT_PRESENT)
            out.put("tx_dbm", result.getTxPower());
        if (result.getPeriodicAdvertisingInterval() != ScanResult.PERIODIC_INTERVAL_NOT_PRESENT)
            out.put("periodic_interval_1_25ms", result.getPeriodicAdvertisingInterval());
        ScanRecord r = result.getScanRecord();
        if (r == null) return out.put("record_available", false);
        byte[] raw = r.getBytes();
        JSONArray ads = new JSONArray(), companies = new JSONArray(), services = new JSONArray();
        if (raw != null) {
            int n = Math.min(raw.length, 1650);
            out.put("raw_bytes", raw.length).put("truncated", n < raw.length);
            if (includePayload) out.put("raw_hex", SurveyExports.hex(Arrays.copyOf(raw, n)));
            for (int i = 0; i < n; ) {
                int size = raw[i++] & 255;
                if (size == 0) break;
                if (i + size > n) {
                    out.put("malformed_ad", true);
                    break;
                }
                ads.put(new JSONObject().put("type", raw[i] & 255).put("bytes", size - 1));
                i += size;
            }
        }
        if (r.getTxPowerLevel() != Integer.MIN_VALUE)
            out.put("advertised_tx_dbm", r.getTxPowerLevel());
        if (r.getAdvertiseFlags() >= 0) out.put("flags", r.getAdvertiseFlags());
        android.util.SparseArray<byte[]> m = r.getManufacturerSpecificData();
        for (int i = 0; m != null && i < m.size(); i++) {
            int code = m.keyAt(i);
            byte[] data = m.valueAt(i);
            JSONObject item =
                    new JSONObject()
                            .put("id", code)
                            .put(
                                    "company",
                                    AssignedNumbers.COMPANIES.getOrDefault(
                                            code, "Unknown in local reference"));
            if (includePayload) item.put("hex", SurveyExports.hex(data));
            if (code == 76
                    && data.length >= 2
                    && (data[0] & 255) == 0x12
                    && (data[1] & 255) == data.length - 2)
                item.put("format", "Apple type 0x12 advertising frame");
            companies.put(item);
        }
        Set<ParcelUuid> ids = new LinkedHashSet<>();
        if (r.getServiceUuids() != null) ids.addAll(r.getServiceUuids());
        if (r.getServiceData() != null) ids.addAll(r.getServiceData().keySet());
        for (ParcelUuid id : ids) {
            byte[] b = r.getServiceData(id);
            JSONObject item =
                    new JSONObject()
                            .put("uuid", id.toString())
                            .put("signature", family(id.toString()));
            if (b != null) {
                if (includePayload) item.put("data_hex", SurveyExports.hex(b));
                if (alias(id.toString()).equals("fffa"))
                    item.put("valid_remote_id_envelope", remoteEnvelope(b));
            }
            services.put(item);
        }
        if (r.getServiceSolicitationUuids() != null)
            out.put("solicited_services", new JSONArray(r.getServiceSolicitationUuids()));
        out.put("record_available", true)
                .put("ad_fields", ads)
                .put("companies", companies)
                .put("services", services);
        // The controller buffer is still available here. Only the transient projection
        // carries rule IDs. The private journal remains the original evidence.
        if (temporary && !includePayload)
            out.put("interpretation", com.digitaldropkick.radio.BroadcastFacts.live(out,raw).json());
        return out;
    }

    static double median(List<Double> values) {
        if (values.isEmpty()) return Double.NaN;
        List<Double> x = new ArrayList<>(values);
        Collections.sort(x);
        int n = x.size();
        return (x.get((n - 1) / 2) + x.get(n / 2)) / 2.;
    }

    static double spread(List<Double> values) {
        double mid = median(values);
        List<Double> deltas = new ArrayList<>();
        for (double v : values) deltas.add(Math.abs(v - mid));
        return median(deltas);
    }

    /** N0RMA FindAid.best / versusBest, expressed as a relative signal measurement. */
    static String relative(List<Double> samples) {
        if (samples.isEmpty()) return "No measured RSSI";
        double best = Collections.max(samples), gap = best - samples.get(0);
        return gap == 0
                ? "At strongest observed RSSI"
                : gap <= 3
                        ? "Within 3 dB of strongest RSSI"
                        : String.format(Locale.US, "%.0f dB below strongest RSSI", gap);
    }

    static String perimeter(List<Double> values, double reference, double refSpread) {
        if (values.size() < 5 || !Double.isFinite(reference)) return "Uncalibrated / insufficient";
        double delta = median(values) - reference,
                margin = Math.max(6, 2 * (spread(values) + refSpread));
        if (delta > margin) return "Stronger than boundary";
        if (delta < -margin) return "Weaker than boundary";
        return "Boundary overlap";
    }
}
