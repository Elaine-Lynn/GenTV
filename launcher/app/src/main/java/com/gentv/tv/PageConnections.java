package com.gentv.tv;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.util.HashSet;
import java.util.Set;

/** Requests owned by a page: disconnect blocked reads when that page is destroyed. */
final class PageConnections {
    interface Opener { HttpURLConnection open(String url) throws IOException; }

    private final Opener opener;
    private final Set<HttpURLConnection> active = new HashSet<>();
    private boolean closed;

    PageConnections(Opener opener) { this.opener = opener; }

    HttpURLConnection open(String url) throws IOException {
        synchronized (this) {
            if (closed) throw new InterruptedIOException("Page closed");
        }
        HttpURLConnection connection = opener.open(url);
        synchronized (this) {
            if (!closed) {
                active.add(connection);
                return connection;
            }
        }
        // Destruction can race the factory, before this connection can be registered.
        connection.disconnect();
        throw new InterruptedIOException("Page closed");
    }

    void release(HttpURLConnection connection) {
        if (connection == null) return;
        synchronized (this) { active.remove(connection); }
        connection.disconnect();
    }

    void close() {
        HttpURLConnection[] connections;
        synchronized (this) {
            closed = true;
            connections = active.toArray(new HttpURLConnection[0]);
            active.clear();
        }
        for (HttpURLConnection connection : connections) ConnectionAbort.abort(connection);
    }
}
