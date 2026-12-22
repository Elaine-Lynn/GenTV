package com.gentv.tv;

import java.util.function.Consumer;

/** Deadline for binding, receiving and validating a provider's first snapshot. Main thread only. */
final class HomeContentTimeout {
    static final long TIMEOUT_MS = 2_000;

    interface Queue { void post(Runnable work, long delay); }

    private final Queue queue;
    private final Consumer<Runnable> remove;
    private Runnable pending;

    HomeContentTimeout(Queue queue, Consumer<Runnable> remove) {
        this.queue = queue;
        this.remove = remove;
    }

    void start(Runnable failure) {
        cancel();
        pending = new Runnable() {
            @Override public void run() {
                if (pending != this) return;
                pending = null;
                failure.run();
            }
        };
        queue.post(pending, TIMEOUT_MS);
    }

    void cancel() {
        if (pending == null) return;
        remove.accept(pending);
        pending = null;
    }
}
