package com.gentv.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class UpdateCheckTest {
    @Test public void onlyTheFirstDeliveryOfANewerCheckCanSupersedePreviousResults() {
        UpdateCheck older = new UpdateCheck();
        UpdateCheck newer = new UpdateCheck();
        assertTrue(newer.acceptResult());
        assertFalse(older.acceptResult());
        assertFalse(newer.acceptResult());
        assertTrue(new UpdateCheck().acceptResult());
    }

    @Test public void cancelledCheckDoesNotSuppressAnOutstandingResult() {
        UpdateCheck outstanding = new UpdateCheck();
        UpdateCheck cancelled = new UpdateCheck();
        cancelled.cancel();
        assertFalse(cancelled.acceptResult());
        assertTrue(outstanding.acceptResult());
    }

    @Test public void cancelInterruptsAndDisconnectsWhileReopenStartsBesideTheOldWorker() throws Exception {
        UpdateCheck old = new UpdateCheck();
        UpdateCheck reopened = new UpdateCheck();
        Connection connection = new Connection();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        CountDownLatch replacement = new CountDownLatch(1);
        old.attach(connection);
        old.start(() -> {
            started.countDown();
            try {
                while (true) {
                    try {
                        release.await();
                        return;
                    } catch (InterruptedException ignored) {
                        // Some network operations keep running after an interrupt.
                        interrupted.countDown();
                    }
                }
            } finally {
                finished.countDown();
            }
        });
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            old.cancel();
            reopened.start(replacement::countDown);
            assertTrue(replacement.await(5, TimeUnit.SECONDS));
            assertTrue(interrupted.await(5, TimeUnit.SECONDS));
            assertTrue(connection.disconnected.await(5, TimeUnit.SECONDS));
            assertEquals(1L, finished.getCount());
            assertTrue(old.isCancelled());
            assertFalse(reopened.isCancelled());
        } finally {
            release.countDown();
            reopened.cancel();
            old.cancel();
        }
    }

    @Test public void cancelledRequestRejectsFutureConnections() throws Exception {
        UpdateCheck request = new UpdateCheck();
        request.cancel();
        assertThrows(InterruptedIOException.class, () -> request.attach(new Connection()));
        assertThrows(InterruptedIOException.class, request::throwIfCancelled);
    }

    private static final class Connection extends HttpURLConnection {
        final CountDownLatch disconnected = new CountDownLatch(1);

        Connection() throws Exception { super(new URL("https://example.invalid/")); }

        @Override public void disconnect() { disconnected.countDown(); }
        @Override public boolean usingProxy() { return false; }
        @Override public void connect() { }
    }
}
