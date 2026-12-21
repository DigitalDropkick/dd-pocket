package com.digitaldropkick.pocket;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** Primary Device Type is a claim by the transmitter. It never verifies inventory. */
final class WpsClaim {
    static final String REVISION = "wps-type/1";
    static final String[] TYPES = {"", "Computer", "Input device", "Printer", "Camera",
        "Storage", "Network infrastructure", "Display", "Multimedia", "Gaming", "Telephone", "Audio"};
    private static final Pattern SAVED = Pattern.compile("([^()]+) \\(([0-9]{1,5})/([0-9]{1,5})\\)");

    static String label(int c, int s) {
        if (c < 1 || c >= TYPES.length || s < 0 || s > 65535) return "";
        String[] names;
        switch (c) {
            case 3: names = new String[]{"Printer or print server","Scanner","Fax","Copier","All-in-one printer"}; break;
            case 4: names = new String[]{"Digital still camera","Video camera","Web camera","Security camera"}; break;
            case 6: names = new String[]{"Access point","Router","Switch","Gateway","Bridge"}; break;
            case 7: names = new String[]{"Television","Picture frame","Projector","Monitor"}; break;
            default: return TYPES[c];
        }
        return s > 0 && s <= names.length ? names[s-1] : TYPES[c];
    }

    final String state, description, revision;
    final boolean camera;
    final long when;
    private WpsClaim(String status, String text, String rev, long at, boolean candidate) {
        state = status;
        description = text;
        revision = rev;
        when = at;
        camera = candidate;
    }

    /** Incoming rows are newest first. Cite the actual camera claim, even after a different report. */
    static final class Review {
        private JSONObject candidate;
        private String first;
        private boolean mixed;

        void include(JSONObject row) {
            WpsClaim claim = read(row);
            if ("conflict".equals(claim.state)) mixed = true;
            if (!"reported".equals(claim.state) && !"summary".equals(claim.state)) return;
            if (first == null) first = claim.description;
            if (!first.equals(claim.description)) mixed = true;
            if (candidate == null && claim.camera) candidate = row;
        }

        JSONObject camera() throws org.json.JSONException {
            return candidate == null ? null : new JSONObject(candidate.toString()).put("mixed",mixed);
        }
    }

    static WpsClaim read(JSONObject row) {
        JSONObject ad = row.optJSONObject("advertisement");
        long at = row.optLong("advertisement_at_ms", row.optLong("at"));
        JSONObject product = ad == null ? null : ad.optJSONObject("wps_product");
        String legacy = product == null ? "" : product.optString("device_type", "");
        boolean managed=ad==null && "Android Wi-Fi".equals(row.optString("src"));
        JSONObject claim = managed?row.optJSONObject("wps_type"):ad == null ? null : ad.optJSONObject("wps_type");
        String rev = claim == null ? "saved summary · revision unavailable" : claim.optString("revision");
        JSONObject history = row.optJSONObject("product_evidence");
        JSONArray variants = history == null ? null : history.optJSONArray("device_type");
        String state;
        int c = -1, s = -1;
        if (variants != null && variants.length() > 1) state = "conflict";
        else if (!managed && (ad == null || !ad.has("information_elements_complete"))) state = "missing";
        else if (!managed && !ad.optBoolean("information_elements_complete")) state = "incomplete";
        else if (claim != null && !REVISION.equals(rev)) state = "unknown";
        else if (claim != null) {
            state = claim.optString("state");
            c = claim.optInt("category", -1);
            s = claim.optInt("subtype", -1);
            if ("reported".equals(state) && (!(claim.opt("category") instanceof Integer)
                    || !(claim.opt("subtype") instanceof Integer) || label(c,s).isEmpty()
                    || !label(c,s).equals(claim.optString("label")))) state = "malformed";
        } else state = product == null ? "missing" : legacy.isEmpty() ? "absent" : "summary";
        if (!legacy.isEmpty() && ("reported".equals(state) || "summary".equals(state) || "absent".equals(state))) {
            Matcher m = SAVED.matcher(legacy);
            if (!m.matches()) state = "malformed";
            else {
                int a = Integer.parseInt(m.group(2)), b = Integer.parseInt(m.group(3));
                if ("absent".equals(state) || "reported".equals(state) && (a != c || b != s))
                    state = "conflict";
                else if (label(a,b).isEmpty()) state = "unknown";
                else if (!m.group(1).equals(TYPES[a]) && !m.group(1).equals(label(a,b))) state = "conflict";
                else { c = a; s = b; }
            }
        }
        String text;
        switch (state) {
            case "reported":
            case "summary":
                text = "Self-reported · " + label(c,s) + " (" + c + "/" + s + ")";
                if (c == 4 && s != 4) text += " · security use unverified";
                break;
            case "missing": text = "Type unavailable · no original elements here"; break;
            case "incomplete": text = "Type unavailable · partial frame"; break;
            case "absent": text = "Type unknown · complete frame without a usable type"; break;
            case "conflict": text = "Conflicting type claims · review originals"; break;
            case "malformed": text = "Malformed WPS field · type withheld"; break;
            default: text = "Type unknown · unsupported format or revision";
        }
        return new WpsClaim(state, text, rev, at,
                c == 4 && ("reported".equals(state) || "summary".equals(state)));
    }

    String explain(JSONObject row, long now) {
        String ref = row.optString("raw_ref", "");
        return description + ("Android Wi-Fi".equals(row.optString("src"))?
                "\nAndroid-supplied WPS subset · ":"\nTransmitter WPS · ") + revision + " · " + WifiRoles.stamp(when)
                + (when > now ? " · check clock" : when > 0 && now-when > 300000 ? " · historical" : "")
                + (ref.isEmpty() ? "\nNo original frame link here" : "\nFrame · " + ref)
                + "\nThis describes the advertising interface. Check Known equipment for approved links.";
    }
}
