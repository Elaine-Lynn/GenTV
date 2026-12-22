package com.gentv.weather;

import org.junit.Test;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

import static org.junit.Assert.*;

public class WeatherHttpTest {
    private static final class Connection extends HttpURLConnection {
        final int status;
        final boolean failRead;
        int closes;
        boolean usedErrorStream, disconnected;

        Connection(int status, boolean failRead) throws Exception {
            super(new URL("http://127.0.0.1/fixture"));
            this.status = status;
            this.failRead = failRead;
        }

        @Override public int getResponseCode() { return status; }
        @Override public InputStream getInputStream() { return body(); }
        @Override public InputStream getErrorStream() { usedErrorStream = true; return body(); }
        @Override public boolean usingProxy() { return false; }
        @Override public void connect() { throw new AssertionError("Fixture must not connect"); }
        @Override public void disconnect() { assertEquals(1, closes); disconnected = true; }

        private InputStream body() {
            return new InputStream() {
                private final byte[] bytes = {'{', '}'};
                private int offset;
                @Override public int read() throws IOException {
                    if (failRead) throw new IOException("Broken connection");
                    return offset < bytes.length ? bytes[offset++] : -1;
                }
                @Override public void close() { closes++; }
            };
        }
    }

    @Test public void readsAndClosesSuccessBodyBeforeDisconnecting() throws Exception {
        Connection connection = new Connection(200, false);
        assertEquals("{}", WeatherApiClient.httpGet(connection));
        assertTrue(connection.disconnected);
        assertFalse(connection.usedErrorStream);
    }

    @Test public void closesErrorBodyAndDisconnectsOnRejectedStatus() throws Exception {
        Connection connection = new Connection(503, false);
        IOException failure = assertThrows(IOException.class, () -> WeatherApiClient.httpGet(connection));
        assertEquals("HTTP 503", failure.getMessage());
        assertTrue(connection.disconnected);
        assertTrue(connection.usedErrorStream);
    }

    @Test public void closesBodyAndDisconnectsAfterReadFailure() throws Exception {
        Connection connection = new Connection(200, true);
        assertThrows(IOException.class, () -> WeatherApiClient.httpGet(connection));
        assertTrue(connection.disconnected);
    }
}
