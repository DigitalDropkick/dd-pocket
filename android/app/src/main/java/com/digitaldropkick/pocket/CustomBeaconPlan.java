package com.digitaldropkick.pocket;

/** Local-only plan. Values follow the validated tuning order; zero skips a frequency. */
final class CustomBeaconPlan {
    static final int[] MHZ = {2412, 2427, 2437, 2462, 5180, 5200, 5220, 5240, 5745, 5765, 5785, 5805};
    static final String DEFAULT = "custom-180-180-180-180-180-180-180-180-180-180-180-180";
    final int[] seconds;
    final int total, count;
    final String profile;

    CustomBeaconPlan(String[] entries) {
        if (entries.length != MHZ.length) throw new IllegalArgumentException("Invalid channel list.");
        seconds = new int[entries.length];
        int time = 0, selected = 0;
        StringBuilder id = new StringBuilder("custom");
        for (int i = 0; i < entries.length; i++) {
            String s = entries[i];
            if (!s.matches("0|[1-9][0-9]{0,2}")) throw invalid(i);
            int n = Integer.parseInt(s);
            if (n > 900 || (n > 0 && n < 5)) throw invalid(i);
            seconds[i] = n;
            if (n > 0) selected++;
            time += n;
            id.append('-').append(n);
        }
        if (selected == 0) throw new IllegalArgumentException("Select at least one channel.");
        if (time > 7200) throw new IllegalArgumentException("Choose at most 120 minutes of total listening.");
        total = time;
        count = selected;
        profile = id.toString();
    }

    static CustomBeaconPlan parse(String id) {
        if (id == null || !id.startsWith("custom-")) throw new IllegalArgumentException("Invalid custom plan.");
        return new CustomBeaconPlan(id.substring(7).split("-", -1));
    }

    static String channel(int i) {
        int mhz = MHZ[i];
        return "Ch " + (mhz < 3000 ? (mhz - 2407) / 5 : (mhz - 5000) / 5) + " · " + mhz + " MHz";
    }

    private static IllegalArgumentException invalid(int i) {
        return new IllegalArgumentException(channel(i) + " needs 5–900 whole seconds, or 0 to skip.");
    }

    static String duration(int n) {
        if (n < 60) return n + " s";
        return n / 60 + " min" + (n % 60 == 0 ? "" : " " + n % 60 + " s");
    }

    int deadlineSeconds() { return Math.max(300, total + 120 + count * 15); }

    String summary() {
        return duration(total) + " of listening across " + count + (count == 1 ? " channel" : " channels");
    }

    static String timing(org.json.JSONObject row) {
        if(!row.has("requested_seconds")) return "";
        String state=row.optString("dwell_state", "");
        String measured=row.has("listening_ms")
                ? String.format(java.util.Locale.ROOT,"%.1f s measured",row.optLong("listening_ms")/1000.0)
                : "timing unavailable";
        return " · " + measured + " / " + row.optInt("requested_seconds") + " s requested"
                +(state.isEmpty() ? "" : " · " + state.replace('_',' '));
    }

    String schedule() {
        StringBuilder out = new StringBuilder(summary());
        out.append("\n");
        for (int i = 0; i < seconds.length; i++) {
            if (seconds[i] > 0) out.append("\n").append(channel(i)).append(" · ").append(duration(seconds[i]));
        }
        return out.toString();
    }
}
