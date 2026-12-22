package com.gentv.tv;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;

/** Owns the body as soon as headers arrive, including replies a caller will discard. Worker thread only. */
final class HttpResponse implements Closeable {
    private final HttpURLConnection connection;
    private InputStream body;
    private IOException bodyFailure;

    HttpResponse(HttpURLConnection connection) {
        this.connection = connection;
    }

    int status() throws IOException {
        int status = connection.getResponseCode();
        captureBody(status);
        return status;
    }

    static void discard(HttpURLConnection connection, int status) {
        try (HttpResponse response = new HttpResponse(connection)) {
            response.captureBody(status);
        }
    }

    private void captureBody(int status) {
        try {
            body = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
        } catch (IOException unavailable) {
            // Callers can still act on headers when they don't need a body.
            bodyFailure = unavailable;
        }
    }

    /** Transfers ownership to the caller, which must close the stream. */
    InputStream takeBody() throws IOException {
        if (bodyFailure != null) throw bodyFailure;
        if (body == null) throw new IOException("Missing HTTP response body");
        InputStream input = body;
        body = null;
        return input;
    }

    @Override public void close() {
        InputStream input = body;
        body = null;
        if (input != null) {
            try { input.close(); }
            catch (IOException | RuntimeException ignored) { /* The caller still disconnects. */ }
        }
    }
}
