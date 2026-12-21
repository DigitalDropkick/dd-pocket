package com.digitaldropkick.pocket;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.InetAddress;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Comparison of explicitly imported client lists and scoped survey summaries. */
final class NetworkReports {
    static final String AP = "dd-pocket-ap-clients-v1";

    static JSONObject verified(java.nio.file.Path path) throws Exception {
        String file = path.getFileName().toString();
        if (!java.nio.file.Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                || !file.matches("[a-f0-9]{64}\\.json")
                || java.nio.file.Files.size(path) > 1024 * 1024)
            throw new JSONException("Choose an original local report up to 1 MiB.");
        byte[] bytes = java.nio.file.Files.readAllBytes(path);
        String digest = SurveyExports.hex(
                java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        if (!file.equals(digest + ".json"))
            throw new JSONException("Saved report checksum changed. Review the original.");
        return new JSONObject(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
    }
    static final String WIFI = "private-home-review-v1";

    static boolean numericIp(String s) {
        if (s.contains(":") && s.matches("[0-9a-fA-F:.]+")) {
            try {
                InetAddress.getByName(s);
                return true;
            } catch (java.net.UnknownHostException invalid) {
                return false;
            }
        }
        String[] parts = s.split("\\.", -1);
        if (parts.length != 4) return false;
        for (String part : parts)
            if (!part.matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(part) > 255) return false;
        return true;
    }

    static String medium(String value) {
        if ("wifi".equals(value)) return "Wi-Fi client";
        if ("ethernet".equals(value)) return "Ethernet";
        return "Network client · medium unreported";
    }

    static String approval(JSONObject identity) {
        return identity.optJSONObject("evidence") != null
                        && identity.optJSONObject("evidence").optBoolean("allowed")
                        && "verified".equals(identity.optString("confidence"))
                ? "Owner-approved client"
                : "Recorded client";
    }

    static Instant captured(JSONObject doc) throws JSONException {
        try {
            return OffsetDateTime.parse(AssetRegistry.fieldText(doc, "observed_at", 64, true))
                    .toInstant();
        } catch (java.time.DateTimeException invalid) {
            throw new JSONException("Use a timestamp with timezone");
        }
    }

    private static String fieldBssid(JSONObject doc) throws JSONException {
        return AssetRegistry.fieldText(doc,"bssid",17,true);
    }

    static String associatedSummary(JSONObject doc, String address, String band, long now)
            throws JSONException {
        if (!AP.equals(doc.optString("schema")) || !WifiRoles.unicast(address)
                || !address.equalsIgnoreCase(doc.optString("bssid"))) return "";
        long at=captured(doc).toEpochMilli();
        if (at<=0 || at>now) return "";
        int links=0;
        for(JSONObject row:snapshotRows(doc).values()) {
            if (!"associated".equals(row.optString("state"))) continue;
            if (!SignalTrend.UNKNOWN.equals(band) && !row.optString("band").isEmpty()
                    && !band.equals(row.optString("band"))) return "";
            links++;
        }
        return doc.getString("ap")+" · "+doc.getString("site")+"\n"
                +links+" associated clients listed · "+(doc.getBoolean("complete")?"complete list":"partial list")
                +"\n"+doc.getString("observed_at")+" · "+ReviewLog.age(at,now);
    }

    static boolean sameScope(JSONObject a, JSONObject b) {
        return AP.equals(b.optString("schema"))
                && a.optString("site").equals(b.optString("site"))
                && a.optString("ap").equals(b.optString("ap"))
                && a.optString("ssid").equals(b.optString("ssid"))
                && a.optString("bssid").equalsIgnoreCase(b.optString("bssid"));
    }

    static JSONObject manual(
            String site, String ap, String ssid, String at, boolean complete, String text)
            throws JSONException {
        JSONArray clients = new JSONArray();
        for (String line : text.split("\\r?\\n")) {
            if (line.trim().isEmpty()) continue;
            String[] fields = line.split("[,\\t]", -1);
            if (fields.length < 2 || fields.length > 5)
                throw new JSONException(
                        "Use MAC, state, optional band, IP and AP RSSI on each line");
            JSONObject row =
                    new JSONObject()
                            .put("client_mac", fields[0].trim())
                            .put("state", fields[1].trim());
            if (fields.length >= 3) row.put("band", fields[2].trim());
            if (fields.length >= 4) row.put("ip", fields[3].trim());
            if (fields.length == 5 && !fields[4].trim().isEmpty()) {
                try { row.put("rssi_dbm",Integer.parseInt(fields[4].trim())); }
                catch (NumberFormatException bad) { throw new JSONException("AP RSSI must be an integer"); }
            }
            clients.put(row);
        }
        return new JSONObject()
                .put("schema", AP)
                .put("source_kind", "ap_client_list")
                .put("site", site.trim())
                .put("ap", ap.trim())
                .put("ssid", ssid.trim())
                .put("observed_at", at.trim())
                .put("complete", complete)
                .put("clients", clients);
    }

    // Deltas only from one AP's per-association byte counters. Never derive
    // application traffic or client membership from airtime, DHCP or beacons.
    static String counterChange(JSONObject doc, JSONObject row, JSONObject prior, JSONObject before)
            throws JSONException {
        if (!row.has("ap_tx_bytes")) return "";
        String total="\nAP counters · sent "+row.getLong("ap_tx_bytes")+" B to client · received "
                +row.getLong("ap_rx_bytes")+" B from client";
        if (before==null || prior==null || !doc.optBoolean("complete") || !prior.optBoolean("complete")
                || !WifiRoles.unicast(doc.optString("bssid")) || !sameScope(doc,prior)
                || !before.has("ap_tx_bytes") || !before.has("ap_rx_bytes")
                || !"associated".equals(before.optString("state"))
                || !"associated".equals(row.optString("state"))
                || !row.optString("client_mac").equalsIgnoreCase(before.optString("client_mac"))
                || !row.optString("ssid",doc.optString("ssid")).equals(before.optString("ssid",prior.optString("ssid")))
                || !row.optString("band").equals(before.optString("band"))
                || row.optString("counter_epoch").isEmpty()
                || !row.optString("counter_epoch").equals(before.optString("counter_epoch")))
            return total+"\nChange unknown · need two matching complete AP lists in one counter interval.";
        long dt=java.time.Duration.between(captured(prior),captured(doc)).toMillis();
        long to=row.getLong("ap_tx_bytes")-before.getLong("ap_tx_bytes");
        long from=row.getLong("ap_rx_bytes")-before.getLong("ap_rx_bytes");
        if (dt<=0 || to<0 || from<0) return total+"\nChange unknown · counter reset or invalid time.";
        return total+String.format(java.util.Locale.ROOT,
                "\nOver %.1f s · %d B to client · %d B from client · %.3f Mbit/s combined average."
                +" These are AP counter differences, not current throughput or Internet traffic.",
                dt/1000.,to,from,(to+(double)from)*.008/dt);
    }

    static Map<String, JSONObject> snapshotRows(JSONObject doc) throws JSONException {
        AssetRegistry.fieldText(doc, "site", 80, true);
        AssetRegistry.fieldText(doc, "ap", 100, true);
        AssetRegistry.fieldText(doc, "ssid", 32, false);
        captured(doc);
        if (!AP.equals(doc.optString("schema"))
                || !"ap_client_list".equals(doc.optString("source_kind"))
                || !(doc.get("complete") instanceof Boolean))
            throw new JSONException("Expected a dated AP client list with explicit coverage");
        if (doc.has("bssid") && !WifiRoles.unicast(fieldBssid(doc)))
            throw new JSONException("Use one exact BSSID from the authorized AP report");
        JSONArray rows = doc.getJSONArray("clients");
        if (rows.length() > 4096) throw new JSONException("Too many client rows");
        Map<String, JSONObject> result = new LinkedHashMap<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            String mac =
                    AssetRegistry.address(
                            AssetRegistry.CLIENT,
                            AssetRegistry.fieldText(row, "client_mac", 17, true));
            String state = AssetRegistry.fieldText(row, "state", 20, true);
            if (!Arrays.asList("associated", "wired", "offline", "unknown", "dhcp").contains(state))
                throw new JSONException("Unknown AP client state");
            AssetRegistry.fieldText(row, "ssid", 32, false);
            String band = AssetRegistry.fieldText(row, "band", 16, false);
            if (!band.isEmpty() && !Arrays.asList("2.4 GHz", "5 GHz", "6 GHz").contains(band))
                throw new JSONException("Enter band as 2.4 GHz, 5 GHz or 6 GHz");
            String ip = AssetRegistry.fieldText(row, "ip", 45, false);
            if (!ip.isEmpty() && !numericIp(ip)) throw new JSONException("Invalid client IP");
            if (row.has("rssi_dbm") && (!state.equals("associated")
                    || !(row.opt("rssi_dbm") instanceof Integer)
                    || row.optInt("rssi_dbm") < -127 || row.optInt("rssi_dbm") >= 0))
                throw new JSONException("Only associated clients support AP-measured RSSI (-127 to -1 dBm)");
            if (row.has("ap_tx_bytes") || row.has("ap_rx_bytes") || row.has("counter_epoch")) {
                if (!"associated".equals(state)) throw new JSONException("AP counters require an associated client");
                for(String key:new String[]{"ap_tx_bytes","ap_rx_bytes"}) {
                    Object v=row.opt(key);
                    if (!(v instanceof Integer || v instanceof Long) || row.getLong(key)<0)
                        throw new JSONException("Use both nonnegative, whole AP byte counters");
                }
                if (row.has("counter_epoch")) AssetRegistry.fieldText(row,"counter_epoch",64,true);
            }
            if (result.put(mac, row) != null)
                throw new JSONException("Duplicate client MAC in one AP list");
        }
        return result;
    }

    static ReportModel snapshot(JSONObject doc, JSONObject registry, JSONObject prior)
            throws JSONException {
        Map<String, JSONObject> rows = snapshotRows(doc), previous = null;
        if (prior != null
                && sameScope(doc, prior)
                && prior.optBoolean("complete")
                && captured(prior).isBefore(captured(doc))) previous = snapshotRows(prior);
        Map<String, JSONObject> identities = new HashMap<>();
        Map<String, String> names = new HashMap<>();
        JSONArray assets = registry.getJSONArray("assets");
        for (int a = 0; a < assets.length(); a++) {
            JSONObject asset = assets.getJSONObject(a);
            JSONArray members = asset.getJSONArray("identities");
            for (int j = 0; j < members.length(); j++) {
                JSONObject id = members.getJSONObject(j);
                if (!AssetRegistry.CLIENT.equals(id.optString("protocol"))) continue;
                String mac = AssetRegistry.address(AssetRegistry.CLIENT, id.getString("address"));
                identities.put(mac, id);
                names.put(mac, asset.getString("name"));
            }
        }
        ReportModel model = new ReportModel();
        model.title = "AP client comparison";
        model.subtitle =
                doc.getString("site")
                        + " · "
                        + doc.getString("ap")
                        + (doc.has("bssid")?" · "+doc.getString("bssid"):"")
                        + " · "
                        + ReportModel.timestamp(doc.getString("observed_at"));
        int connected = 0, unmatched = 0, changes = 0;
        for (Map.Entry<String, JSONObject> entry : rows.entrySet()) {
            String mac = entry.getKey();
            JSONObject row = entry.getValue(), identity = identities.get(mac);
            String state = row.getString("state"),
                    band = row.optString("band"),
                    ssid = row.optString("ssid", doc.optString("ssid"));
            boolean active = state.equals("associated") || state.equals("wired");
            String category = active ? ReportModel.KNOWN : ReportModel.RECORD;
            String label =
                    state.equals("associated")
                            ? "Wireless association"
                            : state.equals("wired")
                                    ? "Wired connection"
                                    : state.equals("offline")
                                            ? "Offline history"
                                            : state.equals("dhcp") ? "DHCP assignment only"
                                            : "Connection state unverified";
            String check = "";
            if (active) {
                connected++;
                if (identity == null || !"Owner-approved client".equals(approval(identity))) {
                    unmatched++;
                    category = ReportModel.CHANGE;
                    check = "No exact owner-approved interface match.";
                }
                if (previous != null) {
                    JSONObject before = previous.get(mac);
                    if (before == null
                            || !Arrays.asList("associated", "wired")
                                    .contains(before.optString("state"))) {
                        changes++;
                        check += " Newly connected compared with the previous complete AP list.";
                        category = ReportModel.CHANGE;
                    }
                }
            }
            if (identity != null && state.equals("associated")) {
                JSONObject proof = identity.getJSONObject("evidence");
                if ("ethernet".equals(proof.optString("medium"))) {
                    check += " Recorded Ethernet interface reported as wireless.";
                    category = ReportModel.CHANGE;
                }
                if (!proof.optString("network").isEmpty()
                        && !ssid.isEmpty()
                        && !proof.optString("network").equals(ssid)) {
                    check += " Outside the recorded network scope.";
                    category = ReportModel.CHANGE;
                }
                if (!proof.optString("expected_band").isEmpty()
                        && !band.isEmpty()
                        && !proof.optString("expected_band").equals(band)) {
                    check += " Outside the expected band.";
                    category = ReportModel.CHANGE;
                }
            }
            model.rows.add(
                    new ReportModel.Row(
                            names.getOrDefault(mac, mac),
                            category,
                            label + (check.isEmpty() ? "" : " · " + check.trim()),
                            "Client MAC  "
                                    + mac + counterChange(doc,row,prior,previous==null?null:previous.get(mac))
                                    + "\nSSID  "
                                    + (ssid.isEmpty() ? "Unreported" : ssid)
                                    + "\nBand  "
                                    + (band.isEmpty() ? "Unreported" : band)
                                    + "\nIP reported by AP  "
                                    + ReportModel.value(row, "ip", "Unreported")
                                    + (row.has("rssi_dbm") ? "\nSignal measured at this AP  "
                                        + row.optInt("rssi_dbm") + " dBm" : "")
                                    + "\nEquipment record  "
                                    + (identity == null
                                            ? "Unmatched"
                                            : identity.getJSONObject("evidence").optString("label")
                                                    + " · "
                                                    + approval(identity)),
                            0));
        }
        model.note =
                connected
                        + (connected == 1 ? " current client · " : " current clients · ")
                        + unmatched
                        + " without an approved exact match.\n"
                        + (doc.getBoolean("complete")
                                ? "Operator marked this AP list complete."
                                : "Partial AP list. Other clients may be outside this snapshot.")
                        + "\n"
                        + (previous == null
                                ? "No earlier complete list for this AP and scope was available for"
                                        + " comparison."
                                : changes
                                        + " newly connected relative to "
                                        + ReportModel.timestamp(prior.getString("observed_at"))
                                        + ".")
                        + "\n"
                        + "Ownership uses the current local client registry. An address match"
                        + " supplies no system-access evidence.";
        if (rows.isEmpty() && !doc.getBoolean("complete"))
            model.note =
                    "Insufficient observations. An empty partial list cannot establish connected"
                            + " client counts.";
        return model;
    }

    static ReportModel wifi(JSONObject doc) throws JSONException {
        if (!WIFI.equals(doc.optString("schema")))
            throw new JSONException("Unsupported survey review");
        ReportModel m = new ReportModel();
        m.title = "Wi-Fi signal review";
        m.subtitle = AssetRegistry.fieldText(doc, "site", 80, true);
        JSONObject wifi = doc.getJSONObject("wifi");
        JSONArray surveys = wifi.getJSONArray("surveys"), flags = wifi.getJSONArray("flags");
        if (surveys.length() > 1024 || flags.length() > 4096)
            throw new JSONException("Review exceeds supported size");
        Map<String, Set<String>> signalSurveys = new HashMap<>();
        Set<String> means = new HashSet<>(), peaks = new HashSet<>(), ids = new HashSet<>();
        for (int i = 0; i < surveys.length(); i++) {
            JSONObject s = surveys.getJSONObject(i);
            String id = String.valueOf(s.get("survey_id"));
            int v = s.getInt("verified"),
                    n = s.getInt("requested"),
                    beacons = s.getInt("valid_beacons");
            if (!ids.add(id) || v < 0 || n < 1 || v > n || beacons < 0)
                throw new JSONException("Invalid survey coverage");
            List<String> gaps = new ArrayList<>();
            JSONObject cov = s.getJSONObject("coverage");
            int observed = 0;
            for (java.util.Iterator<String> it = cov.keys(); it.hasNext(); ) {
                String freq = it.next(), state = cov.getString(freq);
                if (!freq.matches("[1-9][0-9]{2,4}"))
                    throw new JSONException("Invalid coverage frequency");
                if ("observed".equals(state)) observed++;
                else gaps.add(freq + " MHz · " + ReportModel.human(state));
            }
            if (cov.length() != n || observed != v)
                throw new JSONException("Coverage map and counts disagree");
            JSONObject missing = s.getJSONObject("missing_references");
            for (java.util.Iterator<String> it = missing.keys(); it.hasNext(); ) {
                String band = it.next();
                JSONArray names = missing.getJSONArray(band);
                if (names.length() > 0) gaps.add(band + " missing references: " + names.join(", "));
            }
            m.rows.add(
                    new ReportModel.Row(
                            "Survey " + id,
                            gaps.isEmpty() ? ReportModel.RECORD : ReportModel.LIMIT,
                            v + "/" + n + " frequencies verified · " + beacons + " valid beacons",
                            "Survey start (receiver local)  "
                                    + s.getString("captured_device_local")
                                    + "\n"
                                    + String.join("\n", gaps),
                            beacons));
        }
        for (int i = 0; i < flags.length(); i++) {
            JSONObject r = flags.getJSONObject(i);
            String sid = String.valueOf(r.get("survey_id"));
            if (!ids.contains(sid)) throw new JSONException("Unknown survey in observation");
            String mac = AssetRegistry.address("wifi", r.getString("bssid"));
            JSONArray reasons = r.getJSONArray("reasons");
            List<String> words = new ArrayList<>();
            boolean reportedMean = false, reportedPeak = false;
            for (int j = 0; j < reasons.length(); j++) {
                String why = reasons.getString(j);
                if ("comparable_mean".equals(why)) reportedMean = true;
                if ("comparable_peak".equals(why)) reportedPeak = true;
                words.add(ReportModel.human(why));
            }
            double mean = r.getDouble("mean_dbm"), peak = r.getDouble("peak_dbm");
            int samples = r.getInt("samples");
            if (!Double.isFinite(mean)
                    || !Double.isFinite(peak)
                    || mean < -127
                    || mean > peak
                    || peak > 0
                    || samples < 1) throw new JSONException("Invalid signal measurement");
            StringBuilder home = new StringBuilder();
            JSONObject refs = r.getJSONObject("home");
            boolean metMean = false, metPeak = false;
            for (java.util.Iterator<String> it = refs.keys(); it.hasNext(); ) {
                String name = it.next();
                JSONObject ref = refs.getJSONObject(name);
                double avg = ref.getDouble("mean_dbm"), high = ref.getDouble("peak_dbm");
                if (!Double.isFinite(avg)
                        || !Double.isFinite(high)
                        || avg < -127
                        || avg > high
                        || high > 0) throw new JSONException("Invalid reference RSSI");
                metMean |= mean >= avg;
                metPeak |= peak >= high;
                home.append("\n")
                        .append(name)
                        .append(" average / peak  ")
                        .append(avg)
                        .append(" / ")
                        .append(high)
                        .append(" dBm");
            }
            if (reportedMean != metMean || reportedPeak != metPeak)
                throw new JSONException("Comparison flags disagree with same-band references");
            if (metMean || metPeak)
                signalSurveys.computeIfAbsent(mac, k -> new HashSet<>()).add(sid);
            if (metMean) means.add(mac);
            if (metPeak) peaks.add(mac);
            m.rows.add(
                    new ReportModel.Row(
                            ReportModel.value(r, "ssid", "Unnamed network"),
                            ReportModel.CHANGE,
                            "Survey "
                                    + sid
                                    + " · "
                                    + r.getInt("frequency_mhz")
                                    + " MHz · "
                                    + mean
                                    + " / "
                                    + peak
                                    + " dBm",
                            "BSSID  "
                                    + mac
                                    + "\nAverage / peak RSSI  "
                                    + mean
                                    + " / "
                                    + peak
                                    + " dBm\n"
                                    + samples
                                    + " beacons · "
                                    + String.join(", ", words)
                                    + "\nSame-survey home references"
                                    + home,
                            samples));
        }
        Set<String> peakOnly = new HashSet<>(peaks);
        peakOnly.removeAll(means);
        long repeated = signalSurveys.values().stream().filter(s -> s.size() > 1).count();
        m.note =
                means.size()
                        + " other BSSIDs met a home average · "
                        + peakOnly.size()
                        + " additional peak-only · "
                        + repeated
                        + " repeated across surveys.\n"
                        + "Receiver measurements use the same survey and band. A setup-style name,"
                        + " a strong signal or a newly heard address is a review clue. Network"
                        + " membership requires a client record.";
        JSONArray incomplete = wifi.optJSONArray("insufficient_reference");
        if (incomplete != null && incomplete.length() > 0) {
            m.note +=
                    "\n"
                            + incomplete.length()
                            + " observation rows lacked at least one same-band reference.";
        }
        if (surveys.length() == 0) m.note += "\nInsufficient survey coverage.";
        return m;
    }
}
