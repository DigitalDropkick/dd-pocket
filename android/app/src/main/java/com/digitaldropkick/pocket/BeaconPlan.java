package com.digitaldropkick.pocket;

/** Append plans to preserve the Home selector positions saved by earlier releases. */
enum BeaconPlan {
    QUICK("quick", 2, 5, "two channels, dual band"),
    BAND_2G("2g", 4, 5, "four 2.4 GHz channels"),
    BAND_5G("5g", 8, 5, "eight 5 GHz channels"),
    DUAL("dual", 12, 5, "twelve channels, dual band"),
    DUAL_10("dual-10", 12, 10, "twelve channels, dual band"),
    DUAL_15("dual-15", 12, 15, "twelve channels, dual band");

    final String id, label;
    final int dwellSeconds;

    BeaconPlan(String id, int channels, int dwellSeconds, String coverage) {
        this.id = id;
        this.dwellSeconds = dwellSeconds;
        int seconds = channels * dwellSeconds;
        String duration = seconds > 60 ? (seconds / 60) + " minutes" : seconds + " seconds";
        this.label = duration + " · " + coverage;
    }

    static String[] labels() {
        BeaconPlan[] plans = values();
        String[] labels = new String[plans.length];
        for (int i = 0; i < plans.length; i++) labels[i] = plans[i].label;
        return labels;
    }

    static BeaconPlan fromId(String id) {
        for (BeaconPlan plan : values()) if (plan.id.equals(id)) return plan;
        return null;
    }
}
