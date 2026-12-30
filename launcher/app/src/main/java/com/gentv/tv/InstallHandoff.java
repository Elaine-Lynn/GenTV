package com.gentv.tv;

import java.util.function.Consumer;

/** Main-thread install UI handoff. Downloads may finish while their page is in the background. */
final class InstallHandoff {
    private boolean resumed, closed;
    private int generation;
    private Runnable pending, discard;

    interface Dispatcher extends Consumer<Runnable> {
        void dispatch(Runnable action, Runnable discarded);
        @Override default void accept(Runnable action) { dispatch(action, null); }
    }

    void resume() {
        resumed = true;
        drain();
    }

    void pause() { resumed = false; }

    void whenResumed(Runnable action) {
        dispatcher().accept(action);
    }

    /** Bind asynchronous URI preparation to this install, so cancellation cannot revive its screen. */
    Dispatcher dispatcher() {
        int current = generation;
        return (action, discarded) -> {
            if (closed || current != generation) {
                if (discarded != null) discarded.run();
                return;
            }
            if (discard != null) discard.run();
            pending = action;
            discard = discarded;
            drain();
        };
    }

    void cancel() {
        generation++;
        pending = null;
        if (discard != null) discard.run();
        discard = null;
    }

    void close() {
        closed = true;
        cancel();
    }

    private void drain() {
        if (!resumed || closed || pending == null) return;
        Runnable action = pending;
        pending = null;
        discard = null;
        action.run();
    }
}
