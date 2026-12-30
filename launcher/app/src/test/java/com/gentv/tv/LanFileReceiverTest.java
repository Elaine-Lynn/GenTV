package com.gentv.tv;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.Socket;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class LanFileReceiverTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private final ArrayBlockingQueue<File> received = new ArrayBlockingQueue<>(5);
    private final CountDownLatch started = new CountDownLatch(1);

    private LanFileReceiver receiver() throws Exception {
        LanFileReceiver receiver = new LanFileReceiver("127.0.0.1", new ReceivedFiles(temporary.getRoot()),
                "<!doctype html><meta name='session' content='__SESSION_TOKEN__'><input type=file multiple>".getBytes(StandardCharsets.UTF_8), new LanFileReceiver.Listener() {
            @Override public void progress(String name, long current, long total) { started.countDown(); }
            @Override public void received(File file) { received.offer(file); }
            @Override public void failed(String name, String reason) { }
        });
        receiver.start();
        return receiver;
    }

    private int upload(LanFileReceiver receiver, String name, byte[] bytes) throws Exception {
        String session = session(receiver);
        HttpURLConnection connection = (HttpURLConnection) new URL(receiver.url() + "/upload").openConnection();
        connection.setConnectTimeout(2000);
        connection.setReadTimeout(3000);
        connection.setRequestMethod("PUT");
        connection.setDoOutput(true);
        connection.setFixedLengthStreamingMode(bytes.length);
        connection.setRequestProperty("X-File-Name", URLEncoder.encode(name, "UTF-8"));
        connection.setRequestProperty("X-GenTV-Session", session);
        try {
            try (java.io.OutputStream output = connection.getOutputStream()) { output.write(bytes); }
            return connection.getResponseCode();
        } finally { connection.disconnect(); }
    }

    private byte[] request(URL url, String session, String method, String target, String extra, long length) {
        return (method + " " + target + " HTTP/1.1\r\nHost: " + url.getAuthority()
                + "\r\nX-GenTV-Session: " + session + "\r\nX-File-Name: file.txt\r\nContent-Length: " + length
                + "\r\n" + extra + "\r\n").getBytes(StandardCharsets.US_ASCII);
    }

    private Socket raw(LanFileReceiver receiver, String method, String target, String extra, long length) throws Exception {
        URL url = new URL(receiver.url());
        byte[] headers = request(url, session(receiver), method, target, extra, length);
        Socket socket = new Socket(url.getHost(), url.getPort());
        socket.setSoTimeout(3000);
        socket.getOutputStream().write(headers);
        socket.getOutputStream().flush();
        return socket;
    }

    private String session(LanFileReceiver receiver) throws Exception {
        HttpURLConnection page = (HttpURLConnection) new URL(receiver.url()).openConnection();
        try {
            String html = new String(TestSupport.readFully(page.getInputStream()), StandardCharsets.UTF_8);
            java.util.regex.Matcher match = java.util.regex.Pattern.compile("content='([a-f0-9]{32})'").matcher(html);
            assertTrue("Session marker missing", match.find());
            return match.group(1);
        } finally { page.disconnect(); }
    }

    private String response(Socket socket) throws Exception {
        StringBuilder result = new StringBuilder();
        for (int b; (b = socket.getInputStream().read()) >= 0 && b != '\n'; ) result.append((char) b);
        return result.toString();
    }

    @Test public void addressUsesAFourDigitPortAndFallsBackWhenItIsTaken() throws Exception {
        try (LanFileReceiver first = receiver(); LanFileReceiver second = receiver()) {
            int a = new URL(first.url()).getPort(), b = new URL(second.url()).getPort();
            assertTrue(a >= 1000 && a <= 9999);
            assertTrue(b >= 1000 && b <= 9999);
            assertNotEquals(a, b);
        }
        try (java.net.ServerSocket taken = new java.net.ServerSocket()) {
            taken.bind(new java.net.InetSocketAddress("127.0.0.1", LanFileReceiver.PREFERRED_PORT));
            try (LanFileReceiver receiver = receiver()) {
                int port = new URL(receiver.url()).getPort();
                assertNotEquals(LanFileReceiver.PREFERRED_PORT, port);
                assertTrue(port >= 1000 && port <= 9999);
            }
        } catch (java.net.BindException preferredAlreadyInUse) {
            // Another process on this machine holds the preferred port; the first block already covered fallback.
        }
    }

    @Test public void pageIsServedAtTheShortRootAddress() throws Exception {
        try (LanFileReceiver receiver = receiver()) {
            assertEquals("", new URL(receiver.url()).getPath());
            HttpURLConnection connection = (HttpURLConnection) new URL(receiver.url()).openConnection();
            assertEquals(200, connection.getResponseCode());
            assertTrue(connection.getContentType().startsWith("text/html"));
            assertEquals("no-store", connection.getHeaderField("Cache-Control"));
            assertTrue(connection.getHeaderField("Content-Security-Policy").contains("frame-ancestors 'none'"));
            connection.disconnect();
            try (Socket wrong = raw(receiver, "GET", "/file_upload", "", 0)) { assertTrue(response(wrong).contains("404")); }
        }
    }

    @Test public void fixedAddressDoesNotAllowBlindUploadsWithoutThePageSession() throws Exception {
        try (LanFileReceiver receiver = receiver()) {
            HttpURLConnection request = (HttpURLConnection) new URL(receiver.url() + "/upload").openConnection();
            request.setRequestMethod("PUT");
            request.setDoOutput(true);
            request.setFixedLengthStreamingMode(0);
            request.setRequestProperty("X-File-Name", "test.txt");
            try {
                request.getOutputStream().close();
                assertEquals(403, request.getResponseCode());
            } finally { request.disconnect(); }
            assertTrue(new ReceivedFiles(temporary.getRoot()).recent().isEmpty());
        }
    }

    @Test public void receivesBinaryFilesWithUnicodeNamesWithoutChangingBytes() throws Exception {
        try (LanFileReceiver receiver = receiver()) {
            byte[] payload = new byte[1024 * 1024 + 731];
            new Random(17).nextBytes(payload);
            assertEquals(200, upload(receiver, "测试 + data.zip", payload));
            File file = received.poll(3, TimeUnit.SECONDS);
            assertNotNull(file);
            assertEquals("测试 + data.zip", file.getName());
            assertArrayEquals(payload, Files.readAllBytes(file.toPath()));
        }
    }

    @Test public void acceptsEmptyFilesAndAddsDuplicatesWithoutOverwriting() throws Exception {
        try (LanFileReceiver receiver = receiver()) {
            assertEquals(200, upload(receiver, "empty.txt", new byte[0]));
            assertEquals(200, upload(receiver, "empty.txt", new byte[]{9}));
            assertEquals("empty.txt", received.poll(2, TimeUnit.SECONDS).getName());
            File second = received.poll(2, TimeUnit.SECONDS);
            assertEquals("empty (1).txt", second.getName());
            assertEquals(1, second.length());
        }
    }

    @Test public void nextUploadCanStartAtTheFirstByteOfTheResponse() throws Exception {
        try (LanFileReceiver receiver = receiver()) {
            URL url = new URL(receiver.url());
            String session = session(receiver);
            byte[] empty = request(url, session, "PUT", "/upload", "", 0);
            assertImmediateUpload(receiver, empty, 200, empty);
            // A missing body also exercises the interrupted upload response.
            byte[] interrupted = request(url, session, "PUT", "/upload", "", 1);
            assertImmediateUpload(receiver, interrupted, 500, empty);
        }
    }

    private void assertImmediateUpload(LanFileReceiver receiver, byte[] upload, int status, byte[] nextUpload) throws IOException {
        ByteArrayOutputStream first = new ByteArrayOutputStream();
        ByteArrayOutputStream next = new ByteArrayOutputStream();
        receiver.handle(new ByteArrayInputStream(upload), new FilterOutputStream(first) {
            @Override public void write(int b) throws IOException {
                if (first.size() == 0) receiver.handle(new ByteArrayInputStream(nextUpload), next);
                super.write(b);
            }
        });
        assertEquals(String.valueOf(status), first.toString("US-ASCII").split(" ", 3)[1]);
        assertEquals("200", next.toString("US-ASCII").split(" ", 3)[1]);
    }

    @Test public void rejectsOtherOriginsAndInvalidNamesWithoutCreatingFiles() throws Exception {
        try (LanFileReceiver receiver = receiver()) {
            URL url = new URL(receiver.url());
            try (Socket crossSite = raw(receiver, "PUT", url.getPath() + "/upload", "Origin: https://example.test\r\n", 0)) {
                assertTrue(response(crossSite).contains("403"));
            }
            assertEquals(400, upload(receiver, "../escape.txt", new byte[0]));
            assertTrue(new ReceivedFiles(temporary.getRoot()).recent().isEmpty());
        }
    }

    @Test public void refusesOversizedRequestsBeforeReadingTheirBody() throws Exception {
        try (LanFileReceiver receiver = receiver()) {
            try (Socket socket = raw(receiver, "PUT", new URL(receiver.url()).getPath() + "/upload", "", ReceivedFiles.MAX_BYTES + 1)) {
                assertTrue(response(socket).contains("413"));
            }
            assertEquals(0, temporary.getRoot().list().length);
        }
    }

    @Test public void interruptedUploadIsNotPublishedAndItsPartialIsDeleted() throws Exception {
        try (LanFileReceiver receiver = receiver()) {
            try (Socket socket = raw(receiver, "PUT", new URL(receiver.url()).getPath() + "/upload", "", 100_000)) {
                socket.getOutputStream().write(new byte[]{1, 2, 3});
                socket.shutdownOutput();
                assertTrue(response(socket).contains("500"));
            }
            assertEquals(0, temporary.getRoot().list().length);
            assertTrue(received.isEmpty());
        }
    }

    @Test public void closingThePageCancelsBlockedTransfersAndClosesThePort() throws Exception {
        LanFileReceiver receiver = receiver();
        URL url = new URL(receiver.url());
        try (Socket socket = raw(receiver, "PUT", url.getPath() + "/upload", "", 100_000)) {
            assertTrue(started.await(2, TimeUnit.SECONDS));
            receiver.close();
            receiver.close();
            awaitEmpty();
            assertTrue(received.isEmpty());
            try (Socket closed = new Socket(url.getHost(), url.getPort())) { fail("Receiver port remains open"); }
            catch (IOException expected) { }
        } finally { receiver.close(); }
    }

    @Test public void aSecondUploaderGetsBusyWhileTheFirstIsStillTransferring() throws Exception {
        try (LanFileReceiver receiver = receiver();
             Socket first = raw(receiver, "PUT", new URL(receiver.url()).getPath() + "/upload", "", 100_000)) {
            assertTrue(started.await(2, TimeUnit.SECONDS));
            assertEquals(409, upload(receiver, "other.txt", new byte[0]));
        }
    }

    private void awaitEmpty() throws Exception {
        for (int i = 0; i < 100 && temporary.getRoot().list().length != 0; i++) Thread.sleep(20);
        assertEquals(Arrays.toString(temporary.getRoot().list()), 0, temporary.getRoot().list().length);
    }
}
