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
    private int firstCompany=-1;
    private boolean repeated, mixed;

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
        if (firstCompany>=0 && !repeated) {
            fact("ble.repeat",pos,0);
            repeated=true;
        }
        if (firstCompany>=0 && firstCompany!=code && !mixed) {
            fact("ble.multiple",pos,0);
            mixed=true;
        }
        if (firstCompany<0) firstCompany=code;
        fact(COMPANIES.getOrDefault(code,"ble.company"),pos,n);
        if (data == null) {
            issues.add("withheld");
            return;
        }
        if (code==6) {
            if (n==27 && data[0]==1 && (data[2]==32 || data[2]==33)) {
                int version=(data[1]&255)>>5, type=data[1]&31;
                if (version==1) {
                    fact("ms.cdp",pos,n);
                    if(CDP_TYPES.containsKey(type)) fact(CDP_TYPES.get(type),pos,n);
                    else issues.add("unknown");
                } else if (version==0) {
                    fact("ms.variant",pos,n);
                    issues.add("unsupported");
                } else issues.add("unsupported");
            } else issues.add("unsupported");
            return;
        }
        if (code!=76) {
            if (!COMPANIES.containsKey(code)) issues.add("unknown");
            else if (n>0) issues.add("unsupported");
            return;
        }
        // The 17-byte type 01 record is opaque, not a series of length-delimited fields.
        if(n==17 && data[0]==1) {
            fact("apple.opaque",pos,n);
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
            } else if (tag==2 && size==21) {
                fact("apple.beacon",offset,size);
            } else if (tag==12 && size==14) {
                fact("apple.handoff",offset,size);
            } else if (tag == 16 && (size==2 || size==5 || size==6 || size==7)) {
                fact("apple.nearby", offset, size);
            } else if (tag == 18 && (size == 2 || size == 25)) {
                fact(size == 2 ? "apple.find-short" : "apple.find-long", offset, size);
            } else {
                fact("apple.other", offset, size);
                issues.add(tag == 2 || tag == 7 || tag==12 || tag == 16 || tag == 18 ? "unsupported" : "unknown");
            }
            i += size;
        }
    }

    private static int uuidCode(String digits) {
        if (MESH_UUID.equals(digits)) return -2;
        if (digits.length()==32 && digits.endsWith(BASE)) digits=digits.substring(0,8);
        if (digits.length()!=4 && digits.length()!=8) return -1;
        long value=Long.parseLong(digits,16);
        return value<=65535 ? (int)value : -1;
    }

    private static int uuid(byte[] bytes, int i, int width) {
        if (width==2) return le16(bytes,i);
        if (width==4) return le16(bytes,i+2)==0 ? le16(bytes,i) : -1;
        char[] rev=new char[width*2];
        for (int k=0;k<width;k++) {
            int v=bytes[i+width-1-k]&255;
            rev[2*k]=Character.forDigit(v>>4,16);
            rev[2*k+1]=Character.forDigit(v&15,16);
        }
        return uuidCode(new String(rev));
    }

    /** Only test the framing. Never resolve identifiers, process communications or open URLs. */
    public static boolean remoteEnvelope(byte[] b) {
        if (b == null || b.length < 27 || (b[0] & 255) != 13) return false;
        int type = (b[2] & 255) >>> 4;
        if (type != 15) return type <= 5 && b.length == 27;
        return b[3]==25 && b[4]>=1 && b[4]<=9 && b.length==5+25*b[4];
    }

    private void service(int uuid, byte[] data, int pos) {
        int n=data==null?0:data.length;
        String key=uuid==-2 ? "meshtastic.service" : SERVICES.getOrDefault(uuid,"ble.service");
        fact(key,pos,n);
        if ("ble.service".equals(key)) issues.add("unknown");
        if (data==null) return;
        int type=n>0?data[0]&255:-1;
        if (uuid==0x1828) {
            if (type==0 && n==9 || type>=1 && type<=3 && n==17)
                fact("mesh.proxy-data",pos,n);
            else issues.add(type>3?"unsupported":"malformed");
        } else if (uuid==0xfe2c) {
            int size=n>=2?(data[1]&255)>>4:0;
            int kind=n>=2?data[1]&15:-1;
            if (n==3) fact("google.fast-model",pos,n);
            else if (n>=6 && type==0 && (kind==0 || kind==2) && size>0
                    && n==5+size && data[2+size]==0x21)
                fact("google.fast-filter",pos,n);
            else issues.add("unsupported");
        } else if (uuid==0xfeaa) {
            if (type==0 && (n==18 || n==20 && data[18]==0 && data[19]==0))
                fact("beacon.uid",pos,n);
            else if (type==16 && n>=4 && n<=20 && (data[2]&255)<=3)
                fact("beacon.url",pos,n);
            else if (type==32 && n==14 && data[1]==0) fact("beacon.tlm",pos,n);
            else if (type==48 && n==10) fact("beacon.eid",pos,n);
            else issues.add("unsupported");
        } else if (uuid==0xfffa) {
            if (remoteEnvelope(data)) fact("remote.envelope",pos,n);
            else issues.add("unsupported");
        }
    }

    private static boolean validName(byte[] b) {
        int n=b.length;
        while(n>0 && b[n-1]==0)n--;
        if(n==0)return false;
        try {
            java.nio.CharBuffer name=java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                    .decode(java.nio.ByteBuffer.wrap(b,0,n));
            for (int i=0;i<name.length();i++)
                if(Character.isISOControl(name.charAt(i))) return false;
            return true;
        } catch (java.nio.charset.CharacterCodingException badName) {
            return false;
        }
    }

    private void field(int tag, byte[] b, int pos) {
        int n=b.length;
        if (tag==255) {
            if (n<2) issues.add("malformed");
            else company(le16(b,0),Arrays.copyOfRange(b,2,n),pos+2);
        } else if (tag==43) {
            int type=n==0?-1:b[0]&255;
            if (type==0 && (n==19 || n==23)) fact("mesh.unprovisioned",pos,n);
            else if (type==1 && n==22) fact("mesh.secure",pos,n);
            else if (type==2 && n==27) fact("mesh.private",pos,n);
            else if (type>2) {
                fact("mesh.other",pos,n);
                issues.add("unsupported");
            } else issues.add("malformed");
        } else if (tag==42) {
            if (14<=n && n<=29) fact("mesh.network",pos,n);
            else issues.add("malformed");
        } else if (tag==1 || tag==10 || tag==27 || tag==18) {
            if (tag==1 && n==1) fact("ble.flags",pos,n);
            else if (tag==10 && n==1) fact("ble.power",pos,n);
            else if (tag==27 && n==7) fact("ble.address",pos,n);
            else if (tag==18 && n==4) fact("ble.interval",pos,n);
            else issues.add("malformed");
        } else if (tag==8 || tag==9) {
            if (validName(b)) fact(tag==8?"ble.short":"ble.name",pos,n);
            else issues.add("malformed");
        } else if (tag==25) {
            if (n!=2) issues.add("malformed");
            else {
                int code=le16(b,0);
                fact(APPEARANCES.getOrDefault(code,"ble.appearance"),pos,n);
                if (!APPEARANCES.containsKey(code)) issues.add("unknown");
            }
        } else if (UUID_WIDTH.containsKey(tag)) {
            int width=UUID_WIDTH.get(tag);
            boolean serviceData=tag==22 || tag==32 || tag==33;
            if (n<width || !serviceData && n%width!=0) issues.add("malformed");
            else if(tag==20 || tag==21 || tag==31) fact("ble.solicit",pos,n);
            else {
                if (serviceData) fact("ble.data",pos,n);
                else if(width>2) fact(width==4?"ble.uuid32":"ble.uuid128",pos,n);
                for(int j=0;j<(serviceData?width:n);j+=width)
                    service(uuid(b,j,width), serviceData?Arrays.copyOfRange(b,width,n):null,pos+j);
            }
        } else {
            fact("ble.other",pos,n);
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
        if (meta.has("data_status") && !integer(meta.opt("data_status"))) issues.add("malformed");
        for (String key : new String[]{"truncated","malformed_ad","record_available"})
            if (meta.has(key) && !(meta.opt(key) instanceof Boolean)) issues.add("malformed");
        if ((integer(meta.opt("data_status")) && meta.optLong("data_status") == 2)
                || Boolean.TRUE.equals(meta.opt("truncated"))) issues.add("truncated");
        if (Boolean.TRUE.equals(meta.opt("malformed_ad"))) issues.add("malformed");
    }

    private static byte[] encoded(JSONObject value, String key) {
        if (!(value.opt(key) instanceof String)) throw new IllegalArgumentException("Invalid hex type");
        return bytes(value.optString(key));
    }

    private JSONArray entries(JSONObject meta, String key) {
        JSONArray values=meta.optJSONArray(key);
        if (meta.has(key) && values==null) issues.add("malformed");
        return values;
    }

    /** Older archives may have only the platform's manufacturer map and UUID list. */
    private void metadata(JSONObject meta) throws JSONException {
        status(meta);
        if (Boolean.FALSE.equals(meta.opt("record_available"))) {
            if (meta.has("raw_hex")) issues.add("malformed");
            issues.add("unavailable");
        } else if (meta.has("raw_hex")) {
            scan(encoded(meta,"raw_hex"));
        } else {
            JSONArray values = entries(meta,"companies");
            for (int i=0; values!=null && i<values.length(); i++) {
                JSONObject item = values.getJSONObject(i);
                long id = item.optLong("id",-1);
                if (!integer(item.opt("id")) || id < 0 || id > 65535) {
                    issues.add("malformed");
                    continue;
                }
                company((int)id,item.has("hex") ? encoded(item,"hex") : null,-1);
            }
            values = entries(meta,"services");
            for (int i=0; values!=null && i<values.length(); i++) {
                JSONObject item = values.getJSONObject(i);
                String uid = item.optString("uuid").toLowerCase(Locale.ROOT);
                if (!(item.opt("uuid") instanceof String) || !uid.matches("[0-9a-f]{4}|[0-9a-f]{8}|[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) {
                    issues.add("malformed");
                    continue;
                }
                int code=uuidCode(uid.replace("-",""));
                service(code, item.has("data_hex") ? encoded(item,"data_hex") : null,-1);
            }
            values = entries(meta,"ad_fields");
            for (int i=0; values!=null && i<values.length(); i++) {
                JSONObject item=values.getJSONObject(i);
                long type=item.optLong("type",-1);
                if (!integer(item.opt("type")) || type < 0 || type > 255) issues.add("malformed");
                else if (type==43) {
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

    private static String role(String source, String category) {
        if ("USB receiving radio".equals(source)) return "usb.packet";
        if ("LoRa".equals(source)) return "lora.copy";
        return ROLES.get(source+"/"+category);
    }

    public static boolean supported(String source, String category) {
        return "Bluetooth LE".equals(source) && "advertisement".equals(category)
                || role(source,category)!=null;
    }

    private static boolean integer(Object value) {
        return value instanceof Integer || value instanceof Long;
    }

    private void wifi(JSONObject row) {
        if ("hidden".equals(row.optString("ssid_state"))) fact("wifi.hidden",-1,0);
        JSONObject ad=row.optJSONObject("advertisement");
        if (ad!=null) {
            JSONObject product=ad.optJSONObject("wps_product");
            if (product!=null)
                for (String key : new String[]{"manufacturer","model_name","model_number","device_type"})
                    if (product.opt(key) instanceof String && !product.optString(key).trim().isEmpty()) {
                        fact("wifi.wps",-1,0);
                        break;
                    }
            if (integer(row.opt("mhz")) && integer(ad.opt("advertised_primary_channel"))) {
                long f=row.optLong("mhz"), c=ad.optLong("advertised_primary_channel");
                long heard=f==2484?14:f>=2412 && f<=2472 && (f-2407)%5==0?(f-2407)/5
                        : f>=5005 && f<=5895 && f%5==0?(f-5000)/5:0;
                if (c>0 && heard>0 && c!=heard) fact("wifi.mismatch",-1,0);
            }
        }
        if (integer(row.opt("requested_seconds")) && integer(row.opt("listening_ms"))) {
            long asked=row.optLong("requested_seconds"), logged=row.optLong("listening_ms");
            if (asked>0 && asked<=7200 && logged>=0 && logged<asked*1000L)
                fact("wifi.short",-1,0);
        }
    }

    public static BroadcastFacts from(JSONObject row) {
        return row==null ? new BroadcastFacts().missing()
                : from(row,row.optString("src"),row.optString("class"));
    }

    private BroadcastFacts missing() {
        issues.add("withheld");
        return this;
    }

    public static BroadcastFacts from(JSONObject row, String source, String category) {
        BroadcastFacts f = new BroadcastFacts();
        if (row == null) f.issues.add("withheld");
        else if ("Bluetooth LE".equals(source) && "advertisement".equals(category)) {
            JSONObject meta = row.optJSONObject("metadata");
            if (meta != null && !meta.has("raw_hex") && "passive".equals(row.optString("session"))
                    && meta.optJSONObject("interpretation") != null) {
                BroadcastFacts live = projection(meta.optJSONObject("interpretation"));
                if (live != null) return live;
            }
            f.interpret(meta);
        } else {
            String key=role(source,category);
            if (key==null) f.issues.add("unsupported");
            else {
                if (key.startsWith("wifi.")) {
                    String role=row.isNull("role")?"":row.optString("role");
                    String addr=row.isNull("address_role")?"":row.optString("address_role");
                    if (!row.isNull("role") && !(row.opt("role") instanceof String)
                            || !row.isNull("address_role") && !(row.opt("address_role") instanceof String)
                            || !row.isNull("bssid") && !(row.opt("bssid") instanceof String)) {
                        key="wifi.ambiguous";
                        f.issues.add("malformed");
                    } else if ("client_heard".equals(role) && "access point BSSID".equals(addr)
                            || "advertising_wifi".equals(role) && "network_client".equals(addr))
                        key="wifi.ambiguous";
                    else if ("client_heard".equals(role) || "network_client".equals(addr))
                        key=row.isNull("bssid") || row.optString("bssid").isEmpty()?"wifi.search":"wifi.client";
                    else if (!role.isEmpty() && !"advertising_wifi".equals(role)
                            || !addr.isEmpty() && !"access point BSSID".equals(addr))
                        key="wifi.ambiguous";
                }
                f.fact(key,-1,0);
                if (key.equals("wifi.update") || key.equals("wifi.cache") || key.equals("wifi.beacon")
                        || key.equals("wifi.dwell")) f.wifi(row);
            }
        }
        return f;
    }

    public String state() {
        for (String issue : ISSUES) if (issues.contains(issue)) return issue;
        return hits.isEmpty() ? "absent" : "complete";
    }

    public String title() { return best == null ? "No classification" : best.label; }
    public String level() { return best == null ? "unknown" : best.level; }
    /** Distinct public rule labels across all fields, including weaker evidence under a model. */
    public Set<String> labelsAt(String... levels) {
        Set<String> labels = new LinkedHashSet<>();
        for (Hit h : hits) {
            Rule r = RULES.get(h.id);
            for (String level : levels) if (level.equals(r.level)) labels.add(r.label);
        }
        return labels;
    }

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
