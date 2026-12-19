package com.digitaldropkick.radio;

import java.util.*;
import org.json.*;

import static com.digitaldropkick.radio.RadioCatalog.*;

/** Single-observation interpretation. No names, addresses, identifiers or payload fragments
 * are retained in this projection. Offsets are into the combined Android scan record. */
public final class BroadcastFacts {
    public static final String REVISION = VERSION;
    private static final int MAX_BYTES = 1650, MAX_FACTS = 64;
    private final List<Hit> hits = new ArrayList<>();
    private final Set<String> issues = new HashSet<>();
    private Rule best;

    private static final class Hit {
        final String id;
        final int pos, length;
        Hit(String id, int pos, int length) {
            this.id = id;
            this.pos = pos;
            this.length = length;
        }
    }

    private void fact(String id, int pos, int length) {
        if (hits.size() >= MAX_FACTS) {
            issues.add("truncated");
            return;
        }
        Rule rule = RULES.get(id);
        if (rule == null) throw new IllegalArgumentException("Missing local rule");
        hits.add(new Hit(id, pos, length));
        if (best == null || best.priority < rule.priority) best = rule;
    }

    private static byte[] bytes(String hex) {
        if (hex.length() > MAX_BYTES * 2 || hex.length() % 2 != 0)
            throw new IllegalArgumentException("Invalid hex length");
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            char a = hex.charAt(2*i), b = hex.charAt(2*i + 1);
            int hi = Character.digit(a,16), lo = Character.digit(b,16);
            if (a > 127 || b > 127 || hi < 0 || lo < 0)
                throw new IllegalArgumentException("Invalid hex");
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    private static int le16(byte[] b, int i) {
        return (b[i] & 255) | ((b[i+1] & 255) << 8);
    }

    private void company(int code, byte[] data, int pos) {
        int n = data == null ? 0 : data.length;
        fact(code == 76 ? "apple.company" : "ble.company", pos, n);
        if (data == null) {
            issues.add("withheld");
            return;
        }
        if (code != 76) {
            issues.add("unknown");
            return;
        }
        for (int i = 0; i < n;) {
            if (n - i < 2) {
                issues.add("truncated");
                break;
            }
            int offset = pos >= 0 ? pos + i : -1;
            int tag = data[i++] & 255, size = data[i++] & 255;
            if (size > n - i) {
                issues.add("truncated");
                break;
            }
            if (tag == 7 && size == 25) {
                fact("apple.pair", offset, size);
                if (data[i] == 1 && le16(data,i+1) == 0x2010)
                    fact("apple.flex", offset, size);
            } else if (tag == 16 && size >= 2) {
                fact("apple.nearby", offset, size);
            } else if (tag == 18 && (size == 2 || size == 25)) {
                fact(size == 2 ? "apple.find-short" : "apple.find-long", offset, size);
            } else {
                fact("apple.other", offset, size);
                issues.add(tag == 7 || tag == 16 || tag == 18 ? "unsupported" : "unknown");
            }
            i += size;
        }
    }

    private void service(int uuid, byte[] data, int pos) {
        fact(uuid == 0x1828 ? "mesh.proxy" : "ble.service", pos, data == null ? 0 : data.length);
    }

    private void field(int tag, byte[] b, int pos) {
        int n = b.length;
        if (tag == 255) {
            if (n < 2) issues.add("malformed");
            else company(le16(b, 0), Arrays.copyOfRange(b,2,n), pos+2);
        } else if (tag == 43) {
            if (n == 22 && b[0] == 1) fact("mesh.secure", pos, n);
            else if (n > 0 && b[0] != 1) {
                fact("mesh.other", pos, n);
                issues.add("unsupported");
            } else issues.add("malformed");
        } else if (tag == 1) {
            if (n == 1) fact("ble.flags", pos, n);
            else issues.add("malformed");
        } else if (tag == 2 || tag == 3 || tag == 22) {
            if (n < 2 || (tag != 22 && n % 2 != 0)) issues.add("malformed");
            else for (int j=0; j < (tag == 22 ? 2 : n); j+=2)
                service(le16(b,j), tag == 22 ? Arrays.copyOfRange(b,2,n) : null, pos+j);
        } else {
            fact("ble.other", pos, n);
            issues.add("unsupported");
        }
    }

    private void scan(byte[] data) {
        int n = Math.min(MAX_BYTES, data.length);
        if (n < data.length) issues.add("truncated");
        for (int i=0; i<n;) {
            int size = data[i] & 255;
            if (size == 0) return;
            int end = i + size + 1;
            if (end > n) {
                issues.add("truncated");
                return;
            }
            field(data[i+1] & 255, Arrays.copyOfRange(data,i+2,end), i+2);
            i = end;
        }
    }

    private void status(JSONObject meta) {
        if (meta.optInt("data_status") == 2 || meta.optBoolean("truncated"))
            issues.add("truncated");
        if (meta.optBoolean("malformed_ad")) issues.add("malformed");
    }

    /** Older archives may have only the platform's manufacturer map and UUID list. */
    private void metadata(JSONObject meta) throws JSONException {
        status(meta);
        if (meta.has("raw_hex")) {
            scan(bytes(meta.getString("raw_hex")));
        } else if (meta.has("record_available") && !meta.optBoolean("record_available")) {
            issues.add("unavailable");
        } else {
            JSONArray values = meta.optJSONArray("companies");
            for (int i=0; values!=null && i<values.length(); i++) {
                JSONObject item = values.getJSONObject(i);
                int id = item.optInt("id",-1);
                if (!(item.opt("id") instanceof Integer || item.opt("id") instanceof Long)
                        || id < 0 || item.optLong("id") > 65535) {
                    issues.add("malformed");
                    continue;
                }
                company(id,item.has("hex") ? bytes(item.getString("hex")) : null,-1);
            }
            values = meta.optJSONArray("services");
            for (int i=0; values!=null && i<values.length(); i++) {
                JSONObject item = values.getJSONObject(i);
                String uid = item.optString("uuid").toLowerCase(Locale.ROOT);
                int code = -1;
                if (uid.matches("(0000)?[0-9a-f]{4}(-0000-1000-8000-00805f9b34fb)?")) {
                    String h = uid.split("-")[0];
                    code = Integer.parseInt(h.substring(h.length()-4),16);
                }
                service(code, item.has("data_hex") ? bytes(item.getString("data_hex")) : null,-1);
            }
            values = meta.optJSONArray("ad_fields");
            for (int i=0; values!=null && i<values.length(); i++) {
                if (values.getJSONObject(i).optInt("type")==43) {
                    fact("mesh.other",-1,0);
                    issues.add("withheld");
                }
            }
            if (hits.isEmpty() && values != null && values.length() > 0) issues.add("withheld");
        }
    }

    public static BroadcastFacts live(JSONObject meta, byte[] raw) {
        BroadcastFacts f = new BroadcastFacts();
        if (raw != null) {
            f.status(meta);
            f.scan(raw);
        } else f.interpret(meta);
        return f;
    }

    private void interpret(JSONObject meta) {
        if (meta == null) {
            issues.add("unavailable");
            return;
        }
        try {
            metadata(meta);
        } catch (IllegalArgumentException | JSONException malformed) {
            issues.add("malformed");
        }
    }

    /** Only consume allow-listed facts created for a volatile, payload-free Live row. */
    public static BroadcastFacts projection(JSONObject projection) {
        if (projection == null) return null;
        BroadcastFacts f = new BroadcastFacts();
        try {
            if (!VERSION.equals(projection.optString("v"))) return null;
            JSONArray a = projection.getJSONArray("facts");
            for (int i=0; i<a.length() && i<MAX_FACTS; i++) {
                JSONArray item = a.getJSONArray(i);
                int pos = item.getInt(1), size = item.getInt(2);
                if (pos < -1 || pos > MAX_BYTES || size < 0 || size > MAX_BYTES) return null;
                f.fact(item.getString(0),pos,size);
            }
            JSONArray errors = projection.getJSONArray("issues");
            for (String issue : ISSUES)
                for (int i=0; i<errors.length(); i++)
                    if (issue.equals(errors.optString(i))) f.issues.add(issue);
            return f;
        } catch (IllegalArgumentException | JSONException malformed) {
            return null;
        }
    }

    public static BroadcastFacts from(JSONObject row) {
        BroadcastFacts f = new BroadcastFacts();
        if (row == null) f.issues.add("withheld");
        else if ("Bluetooth LE".equals(row.optString("src"))
                && "advertisement".equals(row.optString("class"))) {
            JSONObject meta = row.optJSONObject("metadata");
            if (meta != null && !meta.has("raw_hex") && "passive".equals(row.optString("session"))
                    && meta.optJSONObject("interpretation") != null) {
                BroadcastFacts live = projection(meta.optJSONObject("interpretation"));
                if (live != null) return live;
            }
            f.interpret(meta);
        } else f.issues.add("unsupported");
        return f;
    }

    public String state() {
        for (String issue : ISSUES) if (issues.contains(issue)) return issue;
        return hits.isEmpty() ? "absent" : "complete";
    }

    public String title() { return best == null ? "No classification" : best.label; }
    public String level() { return best == null ? "unknown" : best.level; }
    public String confirm() {
        return best == null ? "Compare one owned item at a time in two independent isolation trials." : best.check;
    }

    public String explain() {
        StringBuilder text = new StringBuilder(VERSION).append(" · ").append(level())
                .append(" · ").append(state());
        for (String issue : ISSUES)
            if (issues.contains(issue) && !issue.equals(state())) text.append(" · ").append(issue);
        for (Hit h : hits) {
            Rule r = RULES.get(h.id);
            text.append("\n").append(r.label).append(" · ").append(h.id)
                .append("\n").append(r.basis)
                .append(h.pos < 0 ? " · parsed field" : " · byte " + h.pos);
        }
        return text.toString();
    }

    public JSONObject json() throws JSONException {
        JSONArray facts = new JSONArray(), errors = new JSONArray();
        for (Hit h : hits) facts.put(new JSONArray().put(h.id).put(h.pos).put(h.length));
        for (String issue : ISSUES) if (issues.contains(issue)) errors.put(issue);
        if (hits.isEmpty() && issues.isEmpty()) errors.put("absent");
        return new JSONObject().put("v",VERSION).put("state",state())
                .put("facts",facts).put("issues",errors);
    }
}
