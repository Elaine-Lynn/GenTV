package com.gentv.tv;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

import static org.junit.Assert.*;

public class HttpResponseTest {
    private static final class Body extends ByteArrayInputStream {
        int closes;
        Body() { super(new byte[]{1, 2}); }
        @Override public void close() { closes++; }
    }

    private static final class Connection extends HttpURLConnection {
        final Body input = new Body();
        final Body error = new Body();
        final int status;
        int reads;
        boolean disconnected;

        Connection(int status) throws Exception {
            super(new URL("http://127.0.0.1/fixture"));
            this.status = status;
        }

        @Override public int getResponseCode() { reads++; return status; }
        @Override public InputStream getInputStream() { return input; }
        @Override public InputStream getErrorStream() { return error; }
        @Override public void connect() { throw new AssertionError("Fixture must not connect"); }
        @Override public boolean usingProxy() { return false; }
        @Override public void disconnect() {
            assertEquals(1, (status >= 400 ? error : input).closes);
            disconnected = true;
        }
    }

    @Test public void callerClosesTransferredSuccessBodyBeforeReleasingConnection() throws Exception {
        Connection connection = new Connection(200);
        PageConnections requests = new PageConnections(url -> connection);
        HttpURLConnection opened = requests.open("fixture");
        try (HttpResponse response = new HttpResponse(opened)) {
            assertEquals(200, response.status());
            assertArrayEquals(new byte[]{1, 2}, TvCloud.read(response.takeBody(), 2));
        } finally {
            requests.release(opened);
        }
        assertTrue(connection.disconnected);
        assertEquals(0, connection.error.closes);
        assertEquals(1, connection.reads);
    }

    @Test public void errorStreamClosesWhenStatusIsRejected() throws Exception {
        Connection connection = new Connection(404);
        assertThrows(IOException.class, () -> {
            try (HttpResponse response = new HttpResponse(connection)) {
                if (response.status() != 200) throw new IOException("Rejected");
            } finally {
                connection.disconnect();
            }
        });
        assertTrue(connection.disconnected);
        assertEquals(0, connection.input.closes);
    }

    @Test public void discardedBodiesCloseForRedirectNotModifiedAndOversize() throws Exception {
        for (int status : new int[]{302, 304, 200}) {
            Connection connection = new Connection(status);
            if (status == 302) {
                HttpResponse.discard(connection, connection.getResponseCode());
            } else {
                try (HttpResponse response = new HttpResponse(connection)) {
                    assertEquals(status, response.status());
                }
            }
            connection.disconnect();
            assertEquals(1, connection.reads);
        }
    }

    @Test public void readFailureClosesTheTransferredStream() throws Exception {
        Connection connection = new Connection(200);
        assertThrows(IOException.class, () -> {
            try (HttpResponse response = new HttpResponse(connection)) {
                response.status();
                TvCloud.read(response.takeBody(), 1);
            } finally {
                connection.disconnect();
            }
        });
        assertTrue(connection.disconnected);
    }
}
