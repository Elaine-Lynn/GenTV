package com.gentv.tv;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import static org.junit.Assert.*;

public class PageWorkerTest {
    static final class Queue extends AbstractExecutorService {
        boolean shutdown, reject;
        final List<Runnable> tasks = new ArrayList<>();
        public void shutdown() { shutdown = true; }
        public List<Runnable> shutdownNow() { shutdown(); return new ArrayList<>(tasks); }
        public boolean isShutdown() { return shutdown; }
        public boolean isTerminated() { return shutdown; }
        public boolean awaitTermination(long timeout, TimeUnit unit) { return shutdown; }
        public void execute(Runnable task) {
            if (shutdown || reject) throw new RejectedExecutionException();
            tasks.add(task);
        }
    }

    @Test public void callbackAfterDestroyDoesNotSubmitToClosedExecutor() {
        Queue queue = new Queue();
        PageWorker worker = new PageWorker(queue);
        worker.close();
        worker.execute(() -> fail("late task ran"));
        assertTrue(queue.tasks.isEmpty());
    }

    @Test public void queuedCallbackCannotRunAfterDestroy() {
        Queue queue = new Queue();
        PageWorker worker = new PageWorker(queue);
        worker.execute(() -> fail("destroyed page's work ran"));
        worker.close();
        queue.tasks.get(0).run();
    }

    @Test public void executorShutdownRacingSubmissionDoesNotCrashPage() {
        Queue queue = new Queue();
        PageWorker worker = new PageWorker(queue);
        queue.shutdown();
        worker.execute(() -> fail("shut-down executor ran"));
    }

    @Test(expected = RejectedExecutionException.class)
    public void unrelatedCapacityRejectionIsNotHidden() {
        Queue queue = new Queue();
        PageWorker worker = new PageWorker(queue);
        queue.reject = true;
        worker.execute(() -> { });
    }

    @Test public void submittedDownloadAfterCloseReturnsCancelledFuture() {
        Queue queue = new Queue();
        PageWorker worker = new PageWorker(queue);
        worker.close();
        java.util.concurrent.Future<?> future = worker.submit(() -> fail("late download ran"));
        assertTrue(future.isDone());
        assertTrue(future.isCancelled());
    }

    @Test public void queuedDownloadIsCancelledWhenPageCloses() {
        Queue queue = new Queue();
        PageWorker worker = new PageWorker(queue);
        java.util.concurrent.Future<?> future = worker.submit(() -> fail("queued download ran"));
        worker.close();
        assertTrue(future.isCancelled());
    }

    @Test public void cancellingDownloadBeforeWorkerRunsPreventsTransfer() {
        Queue queue = new Queue();
        PageWorker worker = new PageWorker(queue);
        java.util.concurrent.Future<?> future = worker.submit(() -> fail("cancelled download ran"));
        future.cancel(true);
        queue.tasks.get(0).run();
        assertTrue(future.isCancelled());
    }

    @Test public void activePageStillRunsDownloadAndCompletesItsFuture() throws Exception {
        Queue queue = new Queue();
        PageWorker worker = new PageWorker(queue);
        boolean[] ran = {false};
        java.util.concurrent.Future<?> future = worker.submit(() -> ran[0] = true);
        queue.tasks.get(0).run();
        future.get();
        assertTrue(ran[0]);
    }
}
