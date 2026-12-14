package com.gentv.tv;

import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;

/** A page's late UI callbacks must not submit work to an executor it already closed. */
final class PageWorker implements Executor {
    private final ExecutorService executor;
    private volatile boolean closed;

    PageWorker(ExecutorService executor) { this.executor = executor; }

    @Override public void execute(Runnable task) {
        if (closed) { cancel(task); return; }
        try {
            executor.execute(new Work(task));
        } catch (RejectedExecutionException rejected) {
            cancel(task);
            if (!closed && !executor.isShutdown()) throw rejected;
        }
    }

    Future<?> submit(Runnable task) {
        FutureTask<Void> future = new FutureTask<>(task, null);
        execute(future);
        return future;
    }

    private static void cancel(Runnable task) {
        if (task instanceof Future<?>) ((Future<?>) task).cancel(false);
    }

    private final class Work implements Runnable {
        final Runnable task;
        Work(Runnable task) { this.task = task; }
        @Override public void run() { if (closed) cancel(task); else task.run(); }
    }

    void close() {
        closed = true;
        for (Runnable pending : executor.shutdownNow()) {
            if (pending instanceof PageWorker.Work) cancel(((Work) pending).task);
        }
    }
}
