package com.digitaldropkick.radio;

/** Wi-Fi Alliance MBO/OCE public Association Disallowed notice. No join attempt. */
public final class ApAdmission {
    public static final String REVISION = "ap-association/1";
    private static final String[] REASON = {
        "", "reason unspecified", "station limit", "air interference",
        "authentication server load", "low received signal"
    };
    private boolean malformed, conflict, seen;
    private int reason = -1;

    public void vendor(byte[] value) {
        if (value == null || value.length < 4 || value[0] != 0x50 || value[1] != 0x6f
                || value[2] != (byte) 0x9a || value[3] != 0x16) return;
        seen = true;
        for (int i = 4; i < value.length; ) {
            if (value.length - i < 2) { malformed = true; return; }
            int field = value[i++] & 255, length = value[i++] & 255;
            if (length > value.length - i || (field == 4 && length != 1)) {
                malformed = true;
                return;
            }
            if (field == 4) {
                int code = value[i] & 255;
                if (reason != -1 && code != reason) conflict = true;
                reason = code;
            }
            i += length;
        }
    }

    public String state(boolean complete) {
        if (!complete) return "incomplete";
        if (malformed) return "malformed";
        if (conflict) return "conflict";
        if (reason == -1) return seen ? "unspecified" : "absent";
        return reason >= 1 && reason < REASON.length ? "disallowed" : "unknown";
    }

    public int reason() { return reason; }

    public static String describe(String state, int code) {
        if ("disallowed".equals(state) && code > 0 && code < REASON.length)
            return "New clients · AP advertised a restriction (" + REASON[code] + ", MBO " + code
                    + "). Applies at the observation time.";
        String why;
        switch (state) {
            case "absent": case "unspecified": why = "no restriction notice in these elements"; break;
            case "malformed": case "conflict": case "incomplete": why = state + " evidence"; break;
            case "unknown": why = "unsupported reason"; break;
            default: why = "notice unavailable";
        }
        return "New clients · unknown (" + why + "). Joining was not tested.";
    }
}
