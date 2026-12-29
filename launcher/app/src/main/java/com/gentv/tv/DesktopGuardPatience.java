package com.gentv.tv;

/**
 * Another installed launcher can have a guard of its own. Two guards would take the screen from each other forever, so
 * this one gives up after a few returns in a row and starts again with the next Home press, or once the other is gone.
 */
final class DesktopGuardPatience {
    static final int RETURNS = 6;
    static final long QUIET_MS = 60_000;
    private int returns;
    private long lastSeen;
    private boolean exhaustedReported;

    /** The other launcher is on screen: whether to return from it once more. */
    boolean allows(long now) {
        if (now < lastSeen || now - lastSeen > QUIET_MS) {
            returns = 0;
            exhaustedReported = false;
        }
        lastSeen = now;
        return returns < RETURNS;
    }

    /** Reports patience exhaustion at most once per backoff window until reset or quiet expiry. */
    boolean consumeExhaustedReport() {
        if (exhaustedReported) return false;
        exhaustedReported = true;
        return true;
    }

    void returned() { returns++; }

    void reset() {
        returns = 0;
        exhaustedReported = false;
    }
}
