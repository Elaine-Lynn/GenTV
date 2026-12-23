package com.gentv.tv;

import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** A page's late UI callbacks must not submit work to an executor it already closed. */
final class PageWorker implements Executor {
    private static final AtomicInteger THREAD_ID = new AtomicInteger();
    private static final PageWorker CANCELLATIONS = bounded(4);
    private final ExecutorService executor;
    private volatile boolean closed;

    PageWorker(ExecutorService executor) { this.executor = executor; }

    /** A blocked platform operation cannot grow a queue or create more than this many threads. */
    static PageWorker bounded(int threads) {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(threads, threads, 30, TimeUnit.SECONDS,
                new SynchronousQueue<>(), daemonThreads("gentv-page"));
        executor.allowCoreThreadTimeOut(true);
        return new PageWorker(executor);
    }

    static ThreadFactory daemonThreads(String name) {
        return job -> {
            Thread thread = new Thread(job, name + '-' + THREAD_ID.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }

    static void cancel(Future<?> task, Runnable cancelProvider) {
        if (task != null) task.cancel(true);
        if (cancelProvider == null) return;
        try { CANCELLATIONS.execute(cancelProvider); }
        catch (RejectedExecutionException busy) {
            // All cancellation slots are busy. Request ownership and interruption still invalidate the work.
        }
    }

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
