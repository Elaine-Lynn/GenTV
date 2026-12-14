package com.gentv.tv;

/** A session's handoff to the system UI; late results must not cancel its screen fallback. */
final class InstallSessionState {
    private int id = -1;
    private boolean ended, away, confirmation;

    int id() { return id; }
    boolean ended() { return ended; }
    boolean committed(int value) {
        id = value;
        return waiting();
    }
    boolean result(int value, boolean pending) {
        if (ended || id < 0 || id != value) return false;
        id = value;
        if (pending) confirmation = true;
        else ended = true;
        return true;
    }
    boolean waiting() { return !ended && !away && id >= 0; }
    boolean returnedFromConfirmation() { return !ended && away && confirmation; }
    void pause() { away = true; }
    void resume() { if (!confirmation) away = false; }
    boolean fallback() {
        if (ended || away) return false;
        ended = true;
        return true;
    }
    boolean close() {
        boolean abandon = !ended && !away;
        ended = true;
        return abandon;
    }
}
