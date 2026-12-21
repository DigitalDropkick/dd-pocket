package com.digitaldropkick.radio;

import java.util.Locale;

/** One public BSS Load element. Zero is valid and missing bytes cannot supply an implied value. */
public final class BssLoad {
    public static final String VERSION = "bss-load/1";
    public final String state;
    public final int stations, busy, admission;

    private BssLoad(String state, int stations, int busy, int admission) {
        this.state = state;
        this.stations = stations;
        this.busy = busy;
        this.admission = admission;
    }

    public static BssLoad missing(String state) {
        return new BssLoad(state, -1, -1, -1);
    }

    public static BssLoad values(int stations, int busy, int admission) {
        if (stations < 0 || stations > 65535 || busy < 0 || busy > 255
                || admission < 0 || admission > 31250) return missing("malformed");
        return new BssLoad("reported", stations, busy, admission);
    }

    public static BssLoad decode(byte[] first, int count, boolean complete) {
        if (count > 1) return missing("ambiguous");
        if (!complete) return missing("truncated");
        if (count == 0) return missing("absent");
        if (first == null || first.length != 5 || count != 1) return missing("malformed");
        return values((first[0]&255) | ((first[1]&255)<<8), first[2]&255,
                (first[3]&255) | ((first[4]&255)<<8));
    }

    public double percent() {
        return Math.round(busy * 10000.0 / 255) / 100.0;
    }

    public String describe() {
        if ("summary".equals(state)) return "BSS load unavailable · summary only. Check the original frame.";
        if ("unavailable".equals(state)) return "BSS load unavailable from Android.";
        if ("absent".equals(state)) return "BSS load absent from this frame.";
        if (!"reported".equals(state)) return "BSS load · " + state + " · no usable values";
        return String.format(Locale.ROOT,
                "AP-reported BSS load · %d associated stations · %.2f%% busy (%d/255)"
                + "\nThe count belongs to this BSSID. Channel use includes other transmitters. Traffic volume and client names are unknown."
                + "\nAdmission capacity · %d × 32 µs/s of reservable airtime. Repeated reports can share a measurement window.",
                stations, percent(), busy, admission);
    }
}
