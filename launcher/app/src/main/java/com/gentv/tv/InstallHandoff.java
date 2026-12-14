package com.gentv.tv;

import java.util.function.Consumer;

/** Main-thread install UI handoff. Downloads may finish while their page is in the background. */
final class InstallHandoff {
    private boolean resumed, closed;
    private int generation;
    private Runnable pending;

    void resume() {
        resumed = true;
        drain();
    }

    void pause() { resumed = false; }

    void whenResumed(Runnable action) {
        if (closed) return;
        pending = action;
        drain();
    }

    /** Bind asynchronous URI preparation to this install, so cancellation cannot revive its screen. */
    Consumer<Runnable> dispatcher() {
        int current = generation;
        return action -> {
            if (current == generation) whenResumed(action);
        };
    }

    void cancel() {
        generation++;
        pending = null;
    }

    void close() {
        closed = true;
        cancel();
    }

    private void drain() {
        if (!resumed || closed || pending == null) return;
        Runnable action = pending;
        pending = null;
        action.run();
    }
}
