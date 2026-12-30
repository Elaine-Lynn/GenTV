package com.gentv.tv;

import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Orders Home and foreground manifest checks and owns a foreground check's cancellable work. */
final class UpdateCheck {
    private static final ExecutorService WORK = Executors.newCachedThreadPool(PageWorker.daemonThreads("gentv-update-check"));
    // Both entry points issue checks and apply their results on the main thread.
    private static long issued, delivered;
    private final long generation = ++issued;
    private volatile boolean cancelled;
    private HttpURLConnection connection;
    private Future<?> task;

    // The activity starts, finishes and cancels a check on the UI thread.
    void start(Runnable load) { task = WORK.submit(load); }

    boolean isCancelled() { return cancelled; }

    /** Claim the result immediately before updating the cache and UI. Cancelled checks never supersede a result. */
    boolean acceptResult() {
        if (cancelled || generation <= delivered) return false;
        delivered = generation;
        return true;
    }

    void throwIfCancelled() throws InterruptedIOException {
        if (cancelled) throw new InterruptedIOException("Update check cancelled");
    }

    synchronized void attach(HttpURLConnection connection) throws InterruptedIOException {
        throwIfCancelled();
        this.connection = connection;
    }

    synchronized void detach() { connection = null; }

    void cancel() {
        HttpURLConnection active;
        synchronized (this) {
            cancelled = true;
            active = connection;
            connection = null;
        }
        PageWorker.cancel(task, active == null ? null : active::disconnect);
    }
}
