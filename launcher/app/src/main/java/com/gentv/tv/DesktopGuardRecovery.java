package com.gentv.tv;

/** Finite, restartable recovery. Closing a session also invalidates a delayed service re-add. */
final class DesktopGuardRecovery {
    interface Queue { void post(Runnable work, long delay); void cancel(Runnable work); }
    interface Platform {
        boolean enabled(); boolean unlocked(); boolean interactive(); boolean bound();
        void ensure(); boolean canRebind(); boolean remove(); void add(); void cancelledRebind();
    }
    private static final long[] DELAYS = {5000, 5000, 10000, 15000, 30000, 60000};
    private final Queue queue;
    private final Platform platform;
    private Runnable check, readd;
    private int generation, attempts;
    private boolean active;
    private boolean removed;

    DesktopGuardRecovery(Queue queue, Platform platform) { this.queue = queue; this.platform = platform; }
    void start() { stop(); active = true; attempts = 0; schedule(0); }
    void stop() {
        active = false; generation++;
        if (check != null) queue.cancel(check);
        if (readd != null) queue.cancel(readd);
        if (removed) { removed = false; platform.cancelledRebind(); }
        check = readd = null;
    }
    boolean active() { return active; }
    int attempts() { return attempts; }

    private void schedule(long delay) {
        int token = generation;
        check = () -> tick(token);
        queue.post(check, delay);
    }
    private boolean current(int token) { return active && generation == token && platform.enabled(); }
    private void tick(int token) {
        if (!current(token)) { if (generation == token) stop(); return; }
        if (platform.bound() || attempts >= DELAYS.length) { stop(); return; }
        if (platform.unlocked()) {
            platform.ensure();
            if (!current(token)) return;
            if (platform.bound()) { stop(); return; }
            if (attempts == 2 && platform.interactive() && platform.canRebind() && platform.remove()) {
                removed = true;
                readd = () -> {
                    if (current(token) && platform.unlocked() && platform.interactive()) {
                        platform.add();
                        removed = false;
                    }
                };
                queue.post(readd, 1000);
            }
        }
        if (current(token)) schedule(DELAYS[attempts++]);
    }
}
