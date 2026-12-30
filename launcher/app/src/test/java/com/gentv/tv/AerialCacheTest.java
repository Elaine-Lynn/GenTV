package com.gentv.tv;

import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.net.*;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.Assert.*;

public class AerialCacheTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private static final String URL = "https://example.test/video.mov";
    private static final byte[] VIDEO = new byte[200_000];
    static { new Random(42).nextBytes(VIDEO); }

    @Test public void thirdFilmEvictsLeastRecentlyUsedAndCacheHitsDoNotRedownload() throws Exception {
        File dir = temp.newFolder();
        Fixture cache = new Fixture(dir, 1_000_000);
        File first = cache.download(URL, () -> false);
        assertTrue(first.setLastModified(1000));
        File second = cache.download(URL + "?second", () -> false);
        assertTrue(second.setLastModified(2000));
        assertEquals(first, cache.download(URL, () -> false));
        assertTrue(first.lastModified() > second.lastModified());
        assertEquals(second, cache.cached(URL + "?second")); // A catalogue probe isn't a playback.
        assertEquals(2, cache.requests);
        assertNotNull(cache.download(URL + "?third", () -> false));
        assertEquals(2, cache.count());
        assertTrue(first.exists());
        assertFalse(second.exists());
        assertNotNull(cache.cached(URL + "?third"));
    }

    private static class Fixture extends AerialCache {
        int requests, transferred, disconnects;
        RuntimeException responseFailure, bodyFailure;
        long declaredLength = VIDEO.length;
        boolean ignoreRange, wrongRange;
        String etag = "\"v1\"";
        AtomicBoolean interrupt;
        int interruptAt = 1;
        Map<String, String> headers;
        Fixture(File dir, long limit) { super(dir, limit); }
        @Override HttpURLConnection open(String url) throws IOException {
            requests++;
            headers = new HashMap<>();
            return new HttpURLConnection(new URL(url)) {
                public void disconnect() { disconnects++; }
                public boolean usingProxy() { return false; }
                public void connect() { }
                @Override public void setRequestProperty(String k, String v) { headers.put(k, v); }
                private int offset() {
                    String range = headers.get("Range");
                    return range == null || ignoreRange || !etag.equals(headers.get("If-Range")) ? 0
                            : Integer.parseInt(range.substring(6, range.length() - 1));
                }
                @Override public int getResponseCode() {
                    if (responseFailure != null) throw responseFailure;
                    return offset() > 0 ? 206 : 200;
                }
                @Override public long getContentLengthLong() { return declaredLength - offset(); }
                @Override public String getHeaderField(String name) {
                    if (name.equals("ETag")) return etag;
                    if (name.equals("Content-Range")) return "bytes " + (wrongRange ? 0 : offset()) + "-" + (VIDEO.length - 1) + "/" + VIDEO.length;
                    return null;
                }
                @Override public InputStream getInputStream() {
                    if (bodyFailure != null) throw bodyFailure;
                    return new ByteArrayInputStream(VIDEO, offset(), VIDEO.length - offset()) {
                        @Override public synchronized int read(byte[] b, int off, int len) {
                            int n = super.read(b, off, Math.min(len, 32000));
                            if (n > 0) { transferred += n; if (interrupt != null && transferred >= interruptAt) interrupt.set(true); }
                            return n;
                        }
                    };
                }
            };
        }
    }
    @Test public void completeCacheSurvivesRestartAndDoesNotRequestAgain() throws Exception {
        File dir = temp.newFolder(); Fixture cache = new Fixture(dir, 500_000);
        assertArrayEquals(VIDEO, Files.readAllBytes(cache.download(URL, () -> false).toPath()));
        Fixture restarted = new Fixture(dir, 500_000);
        assertNotNull(restarted.download(URL, () -> false));
        assertEquals(0, restarted.requests);
    }

    @Test public void vendorBoundsFailureBecomesDownloadFailureAndCanRetry() throws Exception {
        Fixture cache = new Fixture(temp.newFolder(), 500_000);
        RuntimeException vendor = new IndexOutOfBoundsException("vendor response stream");
        cache.bodyFailure = vendor;
        try { cache.download(URL, () -> false); fail("unchecked exception escaped"); }
        catch (IOException expected) { assertSame(vendor, expected.getCause()); }
        assertEquals(1, cache.disconnects);
        assertNull(cache.cached(URL));
        cache.bodyFailure = null;
        assertArrayEquals(VIDEO, Files.readAllBytes(cache.download(URL, () -> false).toPath()));
        assertEquals(2, cache.disconnects);
    }

    @Test public void vendorHeaderFailureClosesConnectionAndKeepsOtherCachedFilm() throws Exception {
        Fixture cache = new Fixture(temp.newFolder(), 500_000);
        File local = cache.download(URL, () -> false);
        cache.responseFailure = new ArrayIndexOutOfBoundsException("vendor header parser");
        try { cache.download(URL + "?next", () -> false); fail("unchecked exception escaped"); }
        catch (IOException expected) { assertSame(cache.responseFailure, expected.getCause()); }
        assertArrayEquals(VIDEO, Files.readAllBytes(local.toPath()));
        assertNull(cache.cached(URL + "?next"));
        assertEquals(2, cache.disconnects);
    }
    private Fixture interrupted(File dir) throws Exception {
        Fixture cache = new Fixture(dir, 500_000);
        AtomicBoolean stopped = new AtomicBoolean(); cache.interrupt = stopped;
        try { cache.download(URL, stopped::get); fail(); } catch (InterruptedIOException expected) { }
        assertTrue(cache.partial(URL)); assertNull(cache.cached(URL));
        assertEquals(32000, cache.transferred);
        return cache;
    }
    @Test public void interruptedTransferResumesAfterRestartWithoutDuplicateBytes() throws Exception {
        File dir = temp.newFolder(); interrupted(dir);
        Fixture next = new Fixture(dir, 500_000);
        assertArrayEquals(VIDEO, Files.readAllBytes(next.download(URL, () -> false).toPath()));
        assertEquals("bytes=32000-", next.headers.get("Range"));
        assertEquals("\"v1\"", next.headers.get("If-Range"));
        assertEquals(VIDEO.length - 32000, next.transferred);
    }

    @Test public void damagedResumeMetadataRestartsWithoutSplicingOrIndexingMissingFields() throws Exception {
        for (String saved : Arrays.asList("", "\n", "\"v1\"", "\"v1\"\n", "\"v1\"\n200000\nextra",
                "\"v1\"\n-1", "\"v1\"\n999999999999999999999999", "W/\"v1\"\n200000")) {
            File dir = temp.newFolder();
            interrupted(dir);
            File[] metadata = dir.listFiles((d, name) -> name.endsWith(".etag"));
            assertNotNull(metadata);
            Files.write(metadata[0].toPath(), saved.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            Fixture next = new Fixture(dir, 500_000);
            assertArrayEquals(VIDEO, Files.readAllBytes(next.download(URL, () -> false).toPath()));
            assertNull(next.headers.get("Range"));
            assertEquals(VIDEO.length, next.transferred);
        }
    }
    @Test public void serverIgnoringRangeRestartsRatherThanAppending() throws Exception {
        File dir = temp.newFolder(); interrupted(dir);
        Fixture next = new Fixture(dir, 500_000); next.ignoreRange = true;
        assertArrayEquals(VIDEO, Files.readAllBytes(next.download(URL, () -> false).toPath()));
    }
    @Test public void changedEtagRestartsRatherThanMixingVersions() throws Exception {
        File dir = temp.newFolder(); interrupted(dir);
        Fixture next = new Fixture(dir, 500_000); next.etag = "\"v2\"";
        assertArrayEquals(VIDEO, Files.readAllBytes(next.download(URL, () -> false).toPath()));
    }
    @Test public void invalidRangeCannotCorruptPartialFile() throws Exception {
        File dir = temp.newFolder(); interrupted(dir);
        Fixture next = new Fixture(dir, 500_000); next.wrongRange = true;
        try { next.download(URL, () -> false); fail(); } catch (IOException expected) { }
        assertEquals(0, next.transferred); assertNull(next.cached(URL));
    }
    @Test public void capacityEvictsOldestBeforeDownloading() throws Exception {
        Fixture cache = new Fixture(temp.newFolder(), 300_000);
        assertNotNull(cache.download(URL, () -> false));
        assertNotNull(cache.download(URL + "?second", () -> false));
        assertEquals(2 * VIDEO.length, cache.transferred);
        assertNull(cache.cached(URL));
        assertEquals(1, cache.count());
    }
    @Test public void interruptionAfterLastBytePromotesWithoutAnotherRequest() throws Exception {
        File dir = temp.newFolder(); Fixture cache = new Fixture(dir, 500_000);
        AtomicBoolean stopped = new AtomicBoolean(); cache.interrupt = stopped;
        cache.interruptAt = VIDEO.length;
        try { cache.download(URL, stopped::get); fail(); } catch (InterruptedIOException expected) { }
        Fixture next = new Fixture(dir, 500_000);
        assertArrayEquals(VIDEO, Files.readAllBytes(next.download(URL, () -> false).toPath()));
        assertEquals(0, next.requests);
    }
    @Test public void validatorMetadataCannotPushCacheAboveLimit() throws Exception {
        File dir = temp.newFolder(); Fixture cache = new Fixture(dir, VIDEO.length);
        assertNull(cache.download(URL, () -> false));
        assertEquals(0, cache.transferred);
        long bytes = 0; for (File file : Objects.requireNonNull(dir.listFiles())) bytes += file.length();
        assertTrue(bytes <= VIDEO.length);
    }
    @Test public void clearDeletesCompleteAndPartialThenAllowsNewDownload() throws Exception {
        File dir = temp.newFolder(); Fixture cache = new Fixture(dir, 500_000);
        cache.download(URL, () -> false);
        AtomicBoolean stopped = new AtomicBoolean(); cache.interrupt = stopped;
        try { cache.download(URL + "?second", stopped::get); fail(); } catch (InterruptedIOException expected) { }
        cache.clear(); assertEquals(0, Objects.requireNonNull(dir.list()).length);
        cache.interrupt = null;
        assertNotNull(cache.download(URL, () -> false)); assertEquals(3, cache.requests);
    }

    private File seed(File directory, String name, int bytes, long modified) throws Exception {
        File file = new File(directory, name);
        Files.write(file.toPath(), new byte[bytes]);
        assertTrue(file.setLastModified(modified));
        return file;
    }

    @Test public void upgradeTrimsFiveVideosToNewestTwoWithoutDownloading() throws Exception {
        File dir = temp.newFolder();
        for (int i = 0; i < 5; i++) seed(dir, i + ".mov", 100, 1000 + i);
        Fixture cache = new Fixture(dir, 1000);
        cache.trim();
        assertEquals(2, cache.count());
        assertEquals(0, cache.requests);
        assertTrue(new File(dir, "3.mov").exists());
        assertTrue(new File(dir, "4.mov").exists());
        assertEquals(2, Objects.requireNonNull(dir.list()).length);
    }

    @Test public void startupTrimEnforcesByteLimitAsWellAsVideoCount() throws Exception {
        File dir = temp.newFolder();
        File first = seed(dir, "first.mov", 200, 1000);
        File second = seed(dir, "second.mov", 200, 2000);
        new Fixture(dir, 300).trim();
        assertFalse(first.exists());
        assertTrue(second.exists());
    }

    @Test public void oversizedLegacyFilmIsRemovedWithoutReadingItsContents() throws Exception {
        File dir = temp.newFolder();
        File film = new File(dir, "oversized.mov");
        try (RandomAccessFile file = new RandomAccessFile(film, "rw")) {
            file.setLength(AerialCache.MAX_VIDEO_BYTES + 1);
        }
        new AerialCache(dir).trim();
        assertFalse(film.exists());
    }

    @Test public void oversizedResponseIsRejectedBeforeBodyAndDoesNotEvict() throws Exception {
        Fixture cache = new Fixture(temp.newFolder(), AerialCache.LIMIT);
        File first = cache.download(URL, () -> false);
        cache.declaredLength = AerialCache.MAX_VIDEO_BYTES + 1;
        assertNull(cache.download(URL + "?large", () -> false));
        assertEquals(VIDEO.length, cache.transferred);
        assertTrue(first.exists());
    }

    @Test public void playingFileIsNotEvictedAndBecomesEligibleAfterRelease() throws Exception {
        Fixture cache = new Fixture(temp.newFolder(), 1_000_000);
        File first = cache.download(URL, () -> false);
        assertTrue(first.setLastModified(1000));
        File playing = cache.pin(URL);
        try {
            assertNotNull(playing);
            assertTrue(first.lastModified() > 1000);
            assertTrue(first.setLastModified(1000)); // Even the oldest file must survive while pinned.
            File second = cache.download(URL + "?second", () -> false);
            assertNotNull(cache.download(URL + "?third", () -> false));
            assertTrue(first.exists());
            assertFalse(second.exists());
        } finally { cache.unpin(playing); }
        assertNotNull(cache.download(URL + "?fourth", () -> false));
        assertFalse(first.exists());
    }

    @Test public void trimAndClearRespectEveryPlayerUntilItsLastRelease() throws Exception {
        File dir = temp.newFolder();
        Fixture cache = new Fixture(dir, 1_000_000);
        File film = cache.download(URL, () -> false);
        File first = cache.pin(URL);
        File second = cache.pin(URL);
        try {
            new AerialCache(dir, 1).trim();
            assertTrue(film.exists());
            cache.unpin(first);
            cache.clear();
            assertTrue(film.exists());
        } finally {
            cache.unpin(second);
        }
        new AerialCache(dir, 1).trim();
        assertFalse(film.exists());
    }

    @Test public void allPinnedVideosRefuseNewBodyInsteadOfExceedingLimit() throws Exception {
        Fixture cache = new Fixture(temp.newFolder(), 1_000_000);
        cache.download(URL, () -> false);
        cache.download(URL + "?second", () -> false);
        File first = cache.pin(URL), second = cache.pin(URL + "?second");
        int transferred = cache.transferred;
        try {
            assertNull(cache.download(URL + "?third", () -> false));
            assertEquals(transferred, cache.transferred);
            assertEquals(2, cache.count());
        } finally { cache.unpin(first); cache.unpin(second); }
    }

    @Test public void impossibleReservationKeepsTheOldestFilmEvenWhenASlotIsNeeded() throws Exception {
        Fixture cache = new Fixture(temp.newFolder(), 450_000);
        File idle = cache.download(URL, () -> false);
        File playing = cache.download(URL + "?second", () -> false);
        assertTrue(idle.setLastModified(1000));
        assertEquals(playing, cache.pin(URL + "?second"));
        try {
            cache.declaredLength = 300_000; // Even after removing idle, only 250k would fit.
            int before = cache.transferred;
            assertNull(cache.download(URL + "?third", () -> false));
            assertEquals(before, cache.transferred);
            assertTrue(idle.exists());
            assertTrue(playing.exists());
        } finally {
            cache.unpin(playing);
        }
    }

    @Test public void changingDownloadKeepsOnlyOnePartialAndItsMetadata() throws Exception {
        File dir = temp.newFolder();
        interrupted(dir);
        Fixture cache = new Fixture(dir, 500_000);
        AtomicBoolean stopped = new AtomicBoolean(); cache.interrupt = stopped;
        try { cache.download(URL + "?second", stopped::get); fail(); }
        catch (InterruptedIOException expected) { }
        assertFalse(cache.partial(URL));
        assertTrue(cache.partial(URL + "?second"));
        assertEquals(2, Objects.requireNonNull(dir.list()).length);
    }

    @Test public void staleAndUnvalidatedPartialsAndOrphanMetadataAreRemoved() throws Exception {
        File dir = temp.newFolder();
        Fixture cache = interrupted(dir);
        File[] partials = dir.listFiles((d, name) -> name.endsWith(".part"));
        assertTrue(partials[0].setLastModified(1000));
        seed(dir, "unvalidated.part", 100, System.currentTimeMillis());
        seed(dir, "orphan.etag", 5, 1000);
        cache.trim();
        assertEquals(0, Objects.requireNonNull(dir.list()).length);
    }

    @Test public void completedVideoAndInterruptedCopyDoNotCoexistAfterPromotion() throws Exception {
        File dir = temp.newFolder();
        interrupted(dir);
        Fixture cache = new Fixture(dir, 500_000);
        assertNotNull(cache.download(URL, () -> false));
        assertEquals(1, Objects.requireNonNull(dir.list()).length);
        assertEquals(1, cache.count());
        cache.download(URL, () -> false);
        assertEquals(1, cache.requests);
    }
}
