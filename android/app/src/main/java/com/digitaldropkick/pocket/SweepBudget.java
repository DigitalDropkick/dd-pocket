package com.digitaldropkick.pocket;

/** Duration advice for handset Sweep. This does not authorize or schedule a native slot. */
final class SweepBudget {
    final int groups, dwell, pauses, floor, budget;

    private SweepBudget(int groups, int dwell, int reserved) {
        this.groups = groups;
        this.dwell = dwell;
        // Earliest local preflight is 10 s after start. Recovery and checks take additional time.
        pauses = (groups - 1) * (int) (ManagedWifi.SURVEY_INTERVAL / 1000);
        floor = 10 + dwell + pauses;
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
            return new SweepBudget(1, channels * preset.dwellSeconds,
                    (int) (RoundNative.reserve(profile) / 1000));
        }
        CustomBeaconPlan plan = CustomBeaconPlan.parse(profile);
        if (size != 0 && Rotation.choice(Rotation.GROUPS, size) == 0)
            throw new IllegalArgumentException("Unsupported group size");
        int groups = size == 0 ? 1 : (plan.count + size - 1) / size;
        int reserved = 0;
        for (int i = 0; i < groups; i++)
            reserved += (int) (RoundNative.reserve(Rotation.group(profile, size, i)) / 1000);
        return new SweepBudget(groups, plan.total, reserved);
    }

    static String describe(String profile, int groupSize) {
        try {
            SweepBudget b = estimate(profile, groupSize);
            return "Full pass · " + CustomBeaconPlan.duration(b.dwell) + " listening"
                    + (b.groups > 1 ? " in " + b.groups + " groups · "
                        + CustomBeaconPlan.duration(b.pauses) + " managed between groups" : "")
                    + "\nEarliest finish " + CustomBeaconPlan.duration(b.floor)
                    + " from start · budget " + CustomBeaconPlan.duration(b.budget)
                    + " with recovery reserves. Checks, retries and holds can add time.";
        } catch (IllegalArgumentException invalid) {
            return "Pass timing unavailable · check the selected plan";
        }
    }
}
