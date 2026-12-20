package com.digitaldropkick.pocket;

import org.json.*;

import java.util.*;

/** Pairwise clues between AP interfaces. A suggestion never writes an equipment claim. */
final class WifiFamily {
    static long mac(String text) {
        if (!text.matches("(?i)(?:[0-9a-f]{2}:){5}[0-9a-f]{2}")) return -1;
        return Long.parseLong(text.replace(":", ""), 16);
    }

    static String printable(long mac) {
        String h = String.format(Locale.ROOT, "%012X", mac);
        return String.join(
                ":",
                h.substring(0, 2),
                h.substring(2, 4),
                h.substring(4, 6),
                h.substring(6, 8),
                h.substring(8, 10),
                h.substring(10, 12));
    }

    // Element 71 contains a max-BSSID indicator and TLV subelements. Only fully
    // contained nontransmitted profiles with an SSID, capability and valid index qualify.
    static Set<String> profiles(String transmitter, byte[] data) {
        Set<String> result = new LinkedHashSet<>();
        long base = mac(transmitter);
        if (base < 0 || data.length < 3 || (base & 0x010000000000L) != 0) return result;
        int bits = data[0] & 255;
        if (bits < 1 || bits > 8) return result;
        int mask = (1 << bits) - 1;
        for (int i = 1; i + 2 <= data.length; ) {
            int sub = data[i++] & 255, len = data[i++] & 255, end = i + len;
            if (end > data.length) break;
            if (sub == 0) {
                int index = 0, pos = i;
                boolean capability = false, ssid = false, duplicate = false;
                while (pos + 2 <= end) {
                    int tag = data[pos++] & 255, size = data[pos++] & 255;
                    if (pos + size > end) {
                        pos = end + 1;
                        break;
                    }
                    if (tag == 83 && size == 2) capability = true;
                    if (tag == 0 && size <= 32) ssid = true;
                    if (tag == 85 && (size == 1 || size == 3)) {
                        if (index != 0) duplicate = true;
                        index = data[pos] & 255;
                    }
                    pos += size;
                }
                if (pos == end && !duplicate && capability && ssid && index > 0 && index <= mask)
                    result.add(printable((base & ~((long) mask)) | ((base + index) & mask)));
            }
            i = end;
        }
        return result;
    }

    static String ssid(JSONObject row) {
        return switch (row.optString("ssid_state", "unavailable")) {
            case "hidden" -> "Hidden SSID";
            case "named" -> row.optString("name");
            case "nontext" -> "SSID present · text unavailable";
            default -> "SSID unavailable";
        };
    }

    static boolean containsProfile(JSONObject row, String addr) {
        JSONArray list = row.optJSONArray("mbssid_profiles");
        for (int i = 0; list != null && i < list.length(); i++)
            if (addr.equalsIgnoreCase(list.optString(i))) return true;
        return false;
    }

    static String stem(String val) {
        return val.toLowerCase(Locale.ROOT)
                .replaceFirst("[-_ .](guest|iot|2[.]?4g(hz)?|5g(hz)?|6g(hz)?)$", "");
    }

    static Set<String> security(String caps) {
        Set<String> tokens = new TreeSet<>();
        java.util.regex.Matcher m =
                java.util.regex.Pattern.compile("\\[([^\\]]+)\\]")
                        .matcher(caps.toUpperCase(Locale.ROOT));
        while (m.find()) {
            String s = m.group(1);
            if (s.matches(".*(WPA|RSN|WEP|SAE|OWE|EAP|DPP|WAPI|PSK|SUITE_B).*")) tokens.add(s);
        }
        return tokens;
    }

    // Only match distinct, simultaneous completed Android scan deliveries. A single
    // close reading or a flat sequence cannot establish correlated signal changes.
    static int correlated(Map<Long, Integer> a, Map<Long, Integer> b) {
        double x = 0, y = 0, xx = 0, yy = 0, xy = 0;
        int n = 0;
        for (Map.Entry<Long, Integer> pair : a.entrySet()) {
            Integer mate = b.get(pair.getKey());
            if (mate == null) continue;
            double av = pair.getValue(), bv = mate;
            x += av;
            y += bv;
            xx += av * av;
            yy += bv * bv;
            xy += av * bv;
            n++;
        }
        if (n < 4) return 0;
        double vx = xx - x * x / n, vy = yy - y * y / n;
        return vx >= n * 4 && vy >= n * 4 && (xy - x * y / n) / Math.sqrt(vx * vy) >= 0.8 ? n : 0;
    }

    static final class Match {
        final JSONObject row;
        final String level;
        final List<String> clues;
        final int order;

        Match(JSONObject row, String level, List<String> clues, int order) {
            this.row = row;
            this.level = level;
            this.clues = clues;
            this.order = order;
        }
    }

    private static boolean contested(JSONObject claim) {
        if (claim == null) return false;
        String rank = claim.optString("confidence");
        return rank.equals("disputed") || rank.equals("review") || claim.has("enrollment_change");
    }

    static Match compare(
            JSONObject a, JSONObject b, JSONObject first, JSONObject second, int correlations) {
        String aa = a.optString("addr"), ba = b.optString("addr");
        long x = mac(aa), y = mac(ba);
        if (x < 0 || y < 0 || x == y || ((x | y) & 0x010000000000L) != 0) return null;
        boolean sameAsset =
                first != null
                        && second != null
                        && !first.optString("id").isEmpty()
                        && first.optString("id").equals(second.optString("id"));
        boolean contested =
                contested(first) || contested(second)
                        || a.has("enrollment_change") || b.has("enrollment_change");
        boolean registryLink = sameAsset && !contested;
        boolean confirmed =
                registryLink
                        && "verified".equals(first.optString("confidence"))
                        && "verified".equals(second.optString("confidence"));
        boolean advertised = containsProfile(a, ba) || containsProfile(b, aa);
        long ul = 0x020000000000L, diff = x ^ y;
        boolean near =
                ((x & ~ul) >>> 8) == ((y & ~ul) >>> 8) && Math.abs((x & 255) - (y & 255)) <= 15;
        boolean localBit = (diff & ul) != 0;
        // Radios can encode the virtual interface index in a high nibble of the first
        // octet. Require exact equality across all five remaining octets.
        boolean indexVariant =
                (x & 0xffffffffffL) == (y & 0xffffffffffL) && (diff & 0x0d0000000000L) == 0;
        long baseDelta = diff & ~ul;
        boolean oneIndexOctet = false;
        if (baseDelta != 0 && Long.bitCount(baseDelta) <= 2) {
            int shift = 8 * (Long.numberOfTrailingZeros(baseDelta) / 8);
            oneIndexOctet = (baseDelta & ~(255L << shift)) == 0;
        }
        if (!registryLink && !advertised && !near && !indexVariant && !oneIndexOctet) return null;
        List<String> clues = new ArrayList<>();
        if (registryLink)
            clues.add(
                    "Registry · "
                            + first.optString("name")
                            + " ("
                            + first.optString("confidence")
                            + " / "
                            + second.optString("confidence")
                            + ")");
        if (advertised)
            clues.add("Advertised Multiple BSSID profile names this exact peer address");
        if (near || indexVariant || oneIndexOctet)
            clues.add(
                    diff == ul
                            ? "Addresses differ only in the local/global bit"
                            : indexVariant
                                    ? "Five ending octets match; first-octet interface pattern"
                                    : !near
                                            ? "Five octets match after local/global normalization;"
                                                  + " one interface-index octet differs"
                                            : "Same address block; last octets differ by "
                                                    + Math.abs((x & 255) - (y & 255))
                                                    + (localBit
                                                            ? ", local/global bit also differs"
                                                            : ""));
        int support = 0;
        boolean cochannel = a.optInt("mhz") > 0 && a.optInt("mhz") == b.optInt("mhz");
        if (cochannel) {
            clues.add("Same measured frequency · " + a.optInt("mhz") + " MHz");
            support++;
        }
        boolean named =
                "named".equals(a.optString("ssid_state"))
                        && "named".equals(b.optString("ssid_state"));
        if (named
                && !stem(a.optString("name")).isEmpty()
                && stem(a.optString("name")).equals(stem(b.optString("name")))) {
            clues.add("Same or similarly named SSIDs");
            support++;
        }
        Set<String> security = security(a.optString("capabilities"));
        if (!security.isEmpty() && security.equals(security(b.optString("capabilities")))) {
            clues.add("Matching advertised security capabilities");
            support++;
        }
        if (correlations > 0) {
            clues.add("RSSI moved together across " + correlations + " paired scans");
            support += 2;
        }
        if (!advertised && !registryLink && support < 1) {
            if (diff != ul && !near && !indexVariant) return null;
            clues.add("Address pattern only. Independent corroboration unavailable.");
        }
        boolean conflict = first != null && second != null && !sameAsset;
        if (conflict) {
            if (!advertised) return null;
            clues.add(
                    "Registry assigns these interfaces to different assets. Review the evidence.");
        }
        if (contested)
            clues.add("A registry assignment is disputed or its advertised evidence changed.");
        if (!cochannel && !registryLink) clues.add("Different measured frequencies");
        String level =
                conflict || contested
                        ? "Conflicting evidence"
                        : confirmed
                                ? "Registry confirmed"
                                : advertised
                                        ? "Advertised family"
                                        : support >= 3 && cochannel
                                                ? "Probable family"
                                                : "Possible family";
        return new Match(
                b,
                level,
                clues,
                conflict || contested ? 0 : confirmed ? 4 : advertised ? 3 : support >= 3 && cochannel ? 2 : 1);
    }
}
