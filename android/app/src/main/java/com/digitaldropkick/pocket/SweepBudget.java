package com.digitaldropkick.pocket;

/** Duration advice for handset Sweep. This does not authorize or schedule a native slot. */
final class SweepBudget {
    final int groups, dwell, pauses, fixedWait, floor, budget;

    private SweepBudget(int groups, int channels, int dwell, int reserved) {
        this.groups = groups;
        this.dwell = dwell;
        // monscan waits 3 s twice at mode entry plus 2 s after each selected tune. These waits
        // are already inside the backend deadline. Only the minimum needs them added explicitly.
        fixedWait = groups * 6 + channels * 2;
        pauses = (groups - 1) * (int) (ManagedWifi.SURVEY_INTERVAL / 1000);
        floor = 10 + dwell + pauses + fixedWait;
        budget = 10 + reserved + pauses;
    }

    static SweepBudget estimate(String profile, int size) {
        BeaconPlan preset = BeaconPlan.fromId(profile);
        if (preset != null) {
            int channels = switch (preset) {
                case QUICK -> 2;
                case BAND_2G -> 4;
                case BAND_5G -> 8;
                case DUAL, DUAL_10, DUAL_15 -> 12;
            };
            return new SweepBudget(1, channels, channels * preset.dwellSeconds,
                    (int) (RoundNative.reserve(profile) / 1000));
        }
        CustomBeaconPlan plan = CustomBeaconPlan.parse(profile);
        if (size != 0 && Rotation.choice(Rotation.GROUPS, size) == 0)
            throw new IllegalArgumentException("Unsupported group size");
        int groups = size == 0 ? 1 : (plan.count + size - 1) / size;
        int reserved = 0;
        for (int i = 0; i < groups; i++)
            reserved += (int) (RoundNative.reserve(Rotation.group(profile, size, i)) / 1000);
        return new SweepBudget(groups, plan.count, plan.total, reserved);
    }

    static String timedWarning(String profile, int groupSize, long availableMs) {
        if (availableMs <= 0) return "";
        try {
            SweepBudget plan = estimate(profile, groupSize);
            if (availableMs < plan.floor * 1000L)
                return "\nToo little time for a full native pass. Choose a later stop for every channel.";
            if (availableMs < plan.budget * 1000L)
                return "\nBelow the full pass budget. Groups without time for recovery will be skipped.";
        } catch (IllegalArgumentException invalid) {
            return "\nReview native timing before starting.";
        }
        return "";
    }

    static String describe(String profile, int groupSize) {
        try {
            SweepBudget b = estimate(profile, groupSize);
            return "Full native pass · " + CustomBeaconPlan.duration(b.dwell) + " requested"
                    + (b.groups > 1 ? " in " + b.groups + " groups · "
                        + CustomBeaconPlan.duration(b.pauses) + " managed between groups" : "")
                    + "\nMinimum plan time " + CustomBeaconPlan.duration(b.floor)
                    + " including setup waits · budget " + CustomBeaconPlan.duration(b.budget)
                    + " with reserves. Checks, recovery and holds can add time.";
        } catch (IllegalArgumentException invalid) {
            return "Pass timing unavailable · check the selected plan";
        }
    }
}
