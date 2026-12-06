package com.digitaldropkick.pocket;

/**
 * One physical feedback decision per newly measured, smoothed RSSI. Never runs on a timer alone.
 */
final class StrengthFeedback {
    private long observed, lastPulse;
    private double anchor = Double.NaN;
    private boolean armed;
    static final long MIN_PULSE_MS = 2500, MAX_GAP_MS = 120_000;
    static final double RISE_DB = 4;

    boolean update(boolean enabled, double dbm, long measured, long now, long monotonic) {
        if (!enabled
                || !Double.isFinite(dbm)
                || !RfEvidence.recent(measured, now, RfEvidence.FRESH)) {
            if (!enabled) {
                armed = false;
                anchor = Double.NaN;
            }
            return false;
        }
        if (!armed || measured < observed || measured - observed > MAX_GAP_MS) {
            armed = true;
            observed = measured;
            anchor = dbm;
            return false;
        }
        if (measured == observed) return false;
        observed = measured;
        if (dbm < anchor) {
            anchor = dbm;
            return false;
        }
        if (dbm - anchor < RISE_DB || (lastPulse > 0 && monotonic - lastPulse < MIN_PULSE_MS))
            return false;
        lastPulse = monotonic;
        anchor = dbm;
        return true;
    }
}
