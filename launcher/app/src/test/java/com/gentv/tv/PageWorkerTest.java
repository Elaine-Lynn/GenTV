package com.gentv.tv;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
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

    @Test public void cancellationInterruptsWorkBeforeCallingTheProviderOffThread() throws Exception {
        PageWorker worker = PageWorker.bounded(1);
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch unblock = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        CountDownLatch called = new CountDownLatch(1);
        AtomicReference<Thread> cancellationThread = new AtomicReference<>();
        AtomicBoolean canceledBeforeProvider = new AtomicBoolean();
        try {
            Future<?> task = worker.submit(() -> {
                running.countDown();
                try { unblock.await(); }
                catch (InterruptedException stopped) { interrupted.countDown(); }
            });
            assertTrue(running.await(5, TimeUnit.SECONDS));
            PageWorker.cancel(task, () -> {
                canceledBeforeProvider.set(task.isCancelled());
                cancellationThread.set(Thread.currentThread());
                called.countDown();
            });
            assertTrue(interrupted.await(5, TimeUnit.SECONDS));
            assertTrue(called.await(5, TimeUnit.SECONDS));
            assertTrue(canceledBeforeProvider.get());
            assertNotSame(Thread.currentThread(), cancellationThread.get());
        } finally {
            unblock.countDown();
            worker.close();
        }
    }

    @Test public void oneStalledTaskLeavesCapacityAndSaturationDoesNotQueueMoreWork() throws Exception {
        PageWorker worker = PageWorker.bounded(2);
        CountDownLatch first = new CountDownLatch(1);
        CountDownLatch second = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            worker.submit(() -> {
                first.countDown();
                await(release);
            });
            assertTrue(first.await(5, TimeUnit.SECONDS));
            worker.submit(() -> {
                second.countDown();
                await(release);
            });
            assertTrue(second.await(5, TimeUnit.SECONDS));
            assertThrows(RejectedExecutionException.class, () -> worker.submit(() -> fail("over capacity")));
        } finally {
            release.countDown();
            worker.close();
        }
    }

    @Test public void twoUninterruptibleTasksLeaveTwoDaemonReplacementSlots() throws Exception {
        PageWorker worker = PageWorker.bounded(4);
        CountDownLatch blocked = new CountDownLatch(2);
        CountDownLatch interrupted = new CountDownLatch(2);
        CountDownLatch replacements = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean allDaemon = new AtomicBoolean(true);
        try {
            Runnable ignoreInterrupt = () -> {
                blocked.countDown();
                while (true) {
                    try { release.await(); return; }
                    catch (InterruptedException stopped) { interrupted.countDown(); }
                }
            };
            Future<?> first = worker.submit(ignoreInterrupt);
            Future<?> second = worker.submit(ignoreInterrupt);
            assertTrue(blocked.await(5, TimeUnit.SECONDS));
            first.cancel(true);
            second.cancel(true);
            assertTrue(interrupted.await(5, TimeUnit.SECONDS));
            Runnable replacement = () -> {
                if (!Thread.currentThread().isDaemon()) allDaemon.set(false);
                replacements.countDown();
                await(release);
            };
            worker.submit(replacement);
            worker.submit(replacement);
            assertTrue(replacements.await(5, TimeUnit.SECONDS));
            assertTrue(allDaemon.get());
            assertThrows(RejectedExecutionException.class, () -> worker.submit(() -> fail("over capacity")));
        } finally {
            release.countDown();
            worker.close();
        }
    }

    private static void await(CountDownLatch latch) {
        try { latch.await(); }
        catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
    }
}
