package com.gentv.tv;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** A page-owned LAN receiver: streams to disk, publishes only complete files, closes with its screen. */
final class LanFileReceiver implements Closeable {
    interface Listener {
        void progress(String name, long received, long total);
        void received(File file);
        void failed(String name, String reason);
    }

    private static final Charset UTF8 = Charset.forName("UTF-8");
    // The page lives at the site root so the address people type is only the TV's IP and port.
    private static final String UPLOAD = "/upload";
    /** A short, memorable port; another four-digit one is used when something else already holds it. */
    static final int PREFERRED_PORT = 8686;
    private static final int PORT_ATTEMPTS = 16;
    private static final long ACCEPT_EXIT_MILLIS = 1000;
    private final ServerSocket server;
    private final ReceivedFiles files;
    private final byte[] page;
    private final String origin, session;
    private final Listener listener;
    private final Set<Socket> clients = Collections.synchronizedSet(new HashSet<>());
    private final Semaphore uploading = new Semaphore(1);
    private final ThreadPoolExecutor requests = new ThreadPoolExecutor(2, 2, 15, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(4), task -> {
                Thread thread = new Thread(task, "gentv-file-request");
                thread.setDaemon(true);
                return thread;
            });
    private volatile boolean closed;
    private volatile Thread accepting;

    LanFileReceiver(String address, ReceivedFiles files, byte[] page, Listener listener) throws IOException {
        InetAddress local = InetAddress.getByName(address);
        if (!local.isSiteLocalAddress() && !local.isLoopbackAddress()) throw new IOException("network");
        server = bind(local);
        this.files = files;
        this.listener = listener;
        origin = "http://" + address + ":" + server.getLocalPort();
        byte[] secret = new byte[16];
        new SecureRandom().nextBytes(secret);
        StringBuilder token = new StringBuilder();
        for (byte value : secret) token.append(String.format(Locale.ROOT, "%02x", value & 255));
        session = token.toString();
        this.page = new String(page, UTF8).replace("__SESSION_TOKEN__", session).getBytes(UTF8);
    }

    String url() { return origin; }

    /** Four digits keep the address short enough to type on a phone; never falls back to a five-digit port. */
    private static ServerSocket bind(InetAddress local) throws IOException {
        SecureRandom random = new SecureRandom();
        IOException last = null;
        for (int attempt = 0; attempt < PORT_ATTEMPTS; attempt++) {
            int port = attempt == 0 ? PREFERRED_PORT : 2000 + random.nextInt(8000);
            ServerSocket socket = new ServerSocket();
            try {
                // Reconnecting rebinds the same port at once, before the old socket's TIME_WAIT ends.
                socket.setReuseAddress(true);
                socket.bind(new InetSocketAddress(local, port), 4);
                return socket;
            } catch (IOException busy) {
                socket.close();
                last = busy;
            }
        }
        throw last;
    }

    void start() {
        Thread accept = new Thread(() -> {
            while (!closed) {
                try {
                    Socket socket = server.accept();
                    synchronized (clients) {
                        if (closed) { close(socket); break; }
                        clients.add(socket);
                    }
                    try { requests.execute(() -> serve(socket)); }
                    catch (java.util.concurrent.RejectedExecutionException full) {
                        clients.remove(socket);
                        close(socket);
                    }
                } catch (IOException unavailable) { if (closed) break; }
            }
        }, "gentv-file-receiver");
        accept.setDaemon(true);
        accepting = accept;
        accept.start();
    }

    private void serve(Socket socket) {
        try {
            socket.setSoTimeout(30_000);
            handle(new BufferedInputStream(socket.getInputStream(), 16 * 1024), socket.getOutputStream());
        } catch (IOException ignored) {
            // A disconnected browser may retry while the TV page remains open.
        } finally {
            clients.remove(socket);
            close(socket);
        }
    }

    void handle(InputStream input, OutputStream output) throws IOException {
        String first = line(input, 4096);
        if (first == null) return;
        String[] request = first.split(" ");
        if (request.length != 3 || !request[2].startsWith("HTTP/1.")) { reply(output, 400, "request"); return; }
        Map<String, String> headers = new HashMap<>();
        int bytes = 0;
        for (;;) {
            String header = line(input, 4096);
            if (header == null) return;
            if ((bytes += header.length() + 2) > 16 * 1024) { reply(output, 431, "headers"); return; }
            if (header.isEmpty()) break;
            int colon = header.indexOf(':');
            if (colon <= 0 || headers.put(header.substring(0, colon).toLowerCase(Locale.ROOT),
                    header.substring(colon + 1).trim()) != null) { reply(output, 400, "headers"); return; }
        }
        if (!origin.substring(7).equalsIgnoreCase(headers.get("host"))
                || headers.containsKey("origin") && !origin.equalsIgnoreCase(headers.get("origin"))) {
            reply(output, 403, "session"); return;
        }
        if ("GET".equals(request[0]) && same(request[1], "/")) {
            reply(output, 200, page, "text/html; charset=UTF-8"); return;
        }
        if (!"PUT".equals(request[0]) || !same(request[1], UPLOAD)) {
            reply(output, 404, "session"); return;
        }
        if (!same(headers.get("x-gentv-session"), session)) { reply(output, 403, "session"); return; }
        if (headers.containsKey("transfer-encoding") || headers.containsKey("content-encoding")) {
            reply(output, 400, "request"); return;
        }
        long length;
        try { length = Long.parseLong(headers.get("content-length")); }
        catch (RuntimeException invalid) { reply(output, 411, "length"); return; }
        if (length < 0 || length > ReceivedFiles.MAX_BYTES) { reply(output, 413, "large"); return; }
        String name;
        try { name = ReceivedFiles.checkedName(URLDecoder.decode(headers.get("x-file-name"), "UTF-8")); }
        catch (RuntimeException | IOException invalid) { reply(output, 400, "name"); return; }
        if (!files.hasSpace(length)) { reply(output, 507, "space"); return; }
        if (!uploading.tryAcquire()) { reply(output, 409, "busy"); return; }
        File partial = null;
        boolean completed = false;
        try {
            partial = files.begin();
            long received = 0, lastNotice = 0;
            listener.progress(name, 0, length);
            try (FileOutputStream target = new FileOutputStream(partial)) {
                byte[] buffer = new byte[64 * 1024];
                while (received < length) {
                    if (closed) throw new IOException("closed");
                    int count = input.read(buffer, 0, (int) Math.min(buffer.length, length - received));
                    if (count < 0) throw new IOException("incomplete");
                    target.write(buffer, 0, count);
                    received += count;
                    long now = System.nanoTime();
                    if (now - lastNotice >= 250_000_000L) {
                        if (!closed) listener.progress(name, received, length);
                        lastNotice = now;
                    }
                }
            }
            if (closed) throw new IOException("closed");
            File result = files.complete(partial, name);
            partial = null;
            if (!closed) listener.received(result);
            completed = true;
        } catch (IOException failure) {
            if (closed) return;
            listener.failed(name, "interrupted");
        } finally {
            try {
                if (partial != null) partial.delete();
            } finally {
                uploading.release();
            }
        }
        // The client may start its next upload as soon as it sees the response.
        if (completed) reply(output, 200, "received");
        else reply(output, 500, "interrupted");
    }

    private static boolean same(String a, String b) { return a != null && MessageDigest.isEqual(a.getBytes(UTF8), b.getBytes(UTF8)); }

    private static String line(InputStream input, int limit) throws IOException {
        StringBuilder value = new StringBuilder();
        for (int count = 0; count < limit; count++) {
            int next = input.read();
            if (next < 0) return null;
            if (next == '\n') return value.toString().replace("\r", "");
            value.append((char) next);
        }
        throw new IOException("headers");
    }

    private static void reply(OutputStream output, int status, String text) throws IOException {
        reply(output, status, text.getBytes(UTF8), "text/plain; charset=UTF-8");
    }

    private static void reply(OutputStream output, int status, byte[] content, String type) throws IOException {
        String headers = "HTTP/1.1 " + status + " " + (status == 200 ? "OK" : "Error") + "\r\n"
                + "Content-Type: " + type + "\r\nContent-Length: " + content.length
                + "\r\nConnection: close\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff"
                + "\r\nReferrer-Policy: no-referrer\r\nX-Frame-Options: DENY"
                + "\r\nContent-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'\r\n\r\n";
        output.write(headers.getBytes(UTF8));
        output.write(content);
        output.flush();
    }

    // Socket only implements Closeable from API 19; call close directly on older TVs.
    private static void close(Socket socket) { try { socket.close(); } catch (IOException ignored) { } }
    private static void close(ServerSocket socket) { try { socket.close(); } catch (IOException ignored) { } }

    @Override public void close() {
        closed = true;
        close(server);
        synchronized (clients) { for (Socket socket : clients) close(socket); }
        requests.shutdownNow();
        awaitAcceptExit();
    }

    /**
     * On Linux (and so Android) closing a ServerSocket while another thread is blocked in accept() only wakes
     * that thread; the kernel keeps the port listening until the thread leaves accept(). Wait for it, so a
     * closed receiver has really released its port and the next one can take the same short address.
     */
    private void awaitAcceptExit() {
        Thread accept = accepting;
        if (accept == null || accept == Thread.currentThread()) return;
        try { accept.join(ACCEPT_EXIT_MILLIS); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
    }
}
