package com.digitaldropkick.pocket;

/** Monotonic, local-only liveness. Silence on the air is never an error. */
final class UsbLiveness {
    enum Step { WAIT, SEND, REOPEN }
    static final long PERIOD_MS = 45_000, RESPONSE_MS = 12_000;
    private long next;
    private int attempts;

    void connected(long now) {
        next = now;
        attempts = 0;
    }

    Step poll(long now) {
        if (now < next) return Step.WAIT;
        if (attempts >= 2) return Step.REOPEN;
        ++attempts;
        next = now + RESPONSE_MS;
        return Step.SEND;
    }

    boolean queueStatus(long now) {
        if (attempts == 0) return false;
        attempts = 0;
        next = now + PERIOD_MS;
        return true;
    }

}
