package com.gentv.tv;

/** Own the complete Home key stream only when the firmware has no separate long-press action. */
final class DesktopGuardHomeGesture {
    enum Action { NONE, HOME, RECENTS }
    private boolean held, second;
    private long previousUp = -1;

    static boolean supported(int longPress, int doubleTap) {
        return longPress == 0 && (doubleTap == 0 || doubleTap == 1);
    }

    boolean held() { return held; }

    void down(long time, boolean doubleTapRecents, long doubleTapTimeout) {
        if (held) return;
        held = true;
        second = doubleTapRecents && previousUp >= 0 && time >= previousUp
                && time - previousUp <= doubleTapTimeout;
        previousUp = -1;
    }

    Action up(long time, boolean canceled) {
        if (!held) return Action.NONE;
        held = false;
        if (canceled) { previousUp = -1; second = false; return Action.NONE; }
        if (second) { second = false; return Action.RECENTS; }
        previousUp = time;
        return Action.HOME;
    }
}
