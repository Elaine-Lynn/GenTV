package com.gentv.tv;

import org.junit.Test;

import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

public class PageConnectionsTest {
    private static final class Connection extends HttpURLConnection {
        int disconnects;
        Connection() throws Exception { super(new URL("https://example.test/poster")); }
        @Override public void disconnect() { disconnects++; }
        @Override public boolean usingProxy() { return false; }
        @Override public void connect() { }
    }

    @Test public void destroyingPageDisconnectsAllPendingRequests() throws Exception {
        Connection catalog = new Connection(), poster = new Connection();
        PageConnections requests = new PageConnections(url -> url.equals("catalog") ? catalog : poster);
        requests.open("catalog");
        requests.open("poster");
        requests.close();
        requests.close();
        assertEquals(1, catalog.disconnects);
        assertEquals(1, poster.disconnects);
    }

    @Test public void completedRequestsAreNotRetainedUntilPageDestruction() throws Exception {
        Connection connection = new Connection();
        PageConnections requests = new PageConnections(url -> connection);
        requests.release(requests.open("poster"));
        requests.close();
        assertEquals(1, connection.disconnects);
    }

    @Test public void destroyedPageCannotStartNewRequests() throws Exception {
        PageConnections requests = new PageConnections(url -> { throw new AssertionError("Opened after close"); });
        requests.close();
        try { requests.open("poster"); fail("Expected cancellation"); }
        catch (InterruptedIOException expected) { }
    }

    @Test public void destructionDuringOpenAlsoDisconnectsTheNewConnection() throws Exception {
        Connection connection = new Connection();
        CountDownLatch opening = new CountDownLatch(1), finishOpen = new CountDownLatch(1);
        PageConnections requests = new PageConnections(url -> {
            opening.countDown();
            try { if (!finishOpen.await(5, TimeUnit.SECONDS)) throw new AssertionError("Timed out"); }
            catch (InterruptedException interrupted) { throw new InterruptedIOException(); }
            return connection;
        });
        AtomicReference<Throwable> result = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try { requests.open("poster"); }
            catch (Throwable failure) { result.set(failure); }
        });
        worker.start();
        try {
            assertTrue(opening.await(5, TimeUnit.SECONDS));
            requests.close();
        } finally { finishOpen.countDown(); }
        worker.join(5000);
        assertFalse(worker.isAlive());
        assertTrue(result.get() instanceof InterruptedIOException);
        assertEquals(1, connection.disconnects);
    }
}
