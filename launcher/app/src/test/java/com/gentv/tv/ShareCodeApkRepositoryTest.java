package com.gentv.tv;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class ShareCodeApkRepositoryTest {
    // Git blob ID for the three-byte fixture "abc".
    private static final ShareCodeApkRepository.Apk APK = new ShareCodeApkRepository.Apk(
            "test.apk", 3, "f2ba8f84ab5c1bce84a7b441cb1959cfc7093b7f");
    private static final String ABC_SHA256 =
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    @Rule public final TemporaryFolder cache = new TemporaryFolder();
    private File directory;

    @Before
    public void createDownloadDirectory() throws IOException {
        directory = cache.newFolder(ShareCodeApkRepository.CACHE_DIRECTORY);
    }

    @Test
    public void acceptsGitHubRepositoryUrls() {
        assertEquals("owner/my_apps",
                ShareCodeApkRepository.repositoryPath("https://github.com/owner/my_apps.git/"));
        assertEquals("owner/my-apps",
                ShareCodeApkRepository.repositoryPath("https://GITHUB.com/owner/my-apps?tab=readme"));
    }

    @Test
    public void resolvesGitHubCatalogAndApkPagesToTheirRepository() {
        String repo = "https://github.com/owner/apps";
        for (String path : Arrays.asList("/tree/main", "/tree/main/TV#readme", "/releases/", "/releases/latest",
                "/releases/tag/v1", "/releases/download/v1/app.apk", "/releases/latest/download/app.apk",
                "/blob/main/TV/app.APK?raw=true", "/raw/main/TV/my%20app.apk")) {
            assertEquals(path, "owner/apps", ShareCodeApkRepository.repositoryPath(repo + path));
        }
        assertEquals("owner/apps", ShareCodeApkRepository.repositoryPath(
                "https://raw.githubusercontent.com/owner/apps/main/TV/app.apk"));
    }

    @Test
    public void rejectsOtherHostsAndNonRepositoryPaths() {
        assertNull(ShareCodeApkRepository.repositoryPath("https://github.com.example.org/owner/apps"));
        assertNull(ShareCodeApkRepository.repositoryPath("https://github.com/owner"));
        assertNull(ShareCodeApkRepository.repositoryPath("https://github.com/owner/.."));
        assertNull(ShareCodeApkRepository.repositoryPath("https://github.com/owner/apps%2Farchive"));
        assertNull(ShareCodeApkRepository.repositoryPath("https://github.com:8443/owner/apps/tree/main"));
        assertNull(ShareCodeApkRepository.repositoryPath("https://github.com/owner/apps/tree/"));
        assertNull(ShareCodeApkRepository.repositoryPath("https://github.com/owner/apps/blob/main/live.m3u8"));
        assertNull(ShareCodeApkRepository.repositoryPath("https://github.com/owner/apps/releases/download/v1/vod.m3u"));
        assertNull(ShareCodeApkRepository.repositoryPath("https://raw.githubusercontent.com/owner/apps/main/live.m3u8"));
    }

    @Test
    public void listsUploadedApksFromTheFirstReleaseThatHasThem() throws Exception {
        JSONArray releases = new JSONArray()
                .put(new JSONObject().put("assets", new JSONArray().put(asset("notes.txt", 1, null))))
                .put(new JSONObject().put("assets", new JSONArray()
                        .put(asset("main.apk", 2, "sha256:" + ABC_SHA256))
                        .put(asset("legacy.APK", 3, null))))
                .put(new JSONObject().put("assets", new JSONArray().put(asset("old.apk", 4, null))));

        List<ShareCodeApkRepository.Apk> apks = ShareCodeApkRepository.releaseApks(releases);

        assertEquals(2, apks.size());
        assertEquals(ABC_SHA256, apks.get(0).cacheKey);
        assertEquals("release-3", apks.get(1).cacheKey);
        assertEquals("https://github.com/owner/apps/releases/download/v1/main.apk",
                apks.get(0).downloadUrl.toString());
        assertTrue(ShareCodeApkRepository.isCachedApkName(ABC_SHA256 + ".apk"));
        assertTrue(ShareCodeApkRepository.isCachedApkName("release-3.apk"));
        assertFalse(ShareCodeApkRepository.isCachedApkName("../release-3.apk"));
    }

    @Test
    public void verifiesReleaseSha256AcrossResumedResponses() throws Exception {
        ShareCodeApkRepository.Apk release = releaseApk("sha256:" + ABC_SHA256);
        File file = new File(directory, "test.apk");
        DownloadFixture fixture = new DownloadFixture(
                new Reply(200, null, "a", true),
                new Reply(206, "bytes 1-2/3", "bc", false));

        fixture.download(release, file);
        assertArrayEquals(bytes("abc"), Files.readAllBytes(file.toPath()));
        assertEquals(Arrays.asList(null, "bytes=1-"), fixture.ranges);

        DownloadFixture wrong = new DownloadFixture(new Reply(200, null, "xyz", false));
        assertThrows(IOException.class, () -> wrong.download(release, new File(directory, "wrong.apk")));
    }

    @Test
    public void rejectsReleaseWithoutChecksumWhenResponseIsNotAnApk() throws Exception {
        ShareCodeApkRepository.Apk release = releaseApk(null);
        File file = new File(directory, "test.apk");
        DownloadFixture fixture = new DownloadFixture(new Reply(200, null, "abc", false));

        assertThrows(IOException.class, () -> fixture.download(release, file));
        assertArrayEquals(new String[0], directory.list());
    }

    private static ShareCodeApkRepository.Apk releaseApk(String digest) throws Exception {
        JSONArray assets = new JSONArray().put(asset("test.apk", 1, digest));
        JSONArray releases = new JSONArray().put(new JSONObject().put("assets", assets));
        return ShareCodeApkRepository.releaseApks(releases).get(0);
    }

    private static JSONObject asset(String name, int id, String digest) throws Exception {
        return new JSONObject().put("name", name).put("id", id).put("size", 3)
                .put("state", "uploaded").put("digest", digest)
                .put("browser_download_url", "https://github.com/owner/apps/releases/download/v1/" + name);
    }

    @Test
    public void clearsStaleApksAndPartialDownloadsOnlyFromShareCodeCache() throws IOException {
        File partial = new File(directory, "download-active.part");
        File etag = new File(directory, "download-active.part.etag");
        File legacy = new File(directory, "download-old.apk");
        File completed = new File(directory, "finished.apk");
        File unrelated = new File(cache.getRoot(), "unrelated.apk");
        File metadata = new File(directory, "metadata.json");
        write(partial);
        write(etag);
        write(legacy);
        write(completed);
        write(unrelated);
        write(metadata);

        ShareCodeApkRepository.clearCache(cache.getRoot());

        assertFalse(partial.exists());
        assertFalse(etag.exists());
        assertFalse(legacy.exists());
        assertFalse(completed.exists());
        assertTrue(unrelated.isFile());
        assertTrue(metadata.isFile());
    }

    @Test
    public void resumesFromTheLastWrittenByteAfterTimeout() throws IOException {
        DownloadFixture fixture = new DownloadFixture(
                new Reply(200, null, "a", true),
                new Reply(206, "bytes 1-2/3", "bc", false));
        File apk = new File(directory, "test.apk");

        fixture.download(apk);

        assertEquals(Arrays.asList(null, "bytes=1-"), fixture.ranges);
        assertEquals(Arrays.asList(null, "\"version-1\""), fixture.validators);
        assertEquals(Arrays.asList(1), fixture.reconnects);
        assertArrayEquals(bytes("abc"), Files.readAllBytes(apk.toPath()));
        assertArrayEquals(new String[]{"test.apk"}, directory.list());
    }

    @Test
    public void keepsProgressWhenTheServerReturnsAFullResponseForAPinnedApk() throws IOException {
        DownloadFixture fixture = new DownloadFixture(
                new Reply(200, null, "a", true),
                new Reply(200, null, "abc", false));
        File apk = new File(directory, "test.apk");

        fixture.download(apk);

        assertEquals(Arrays.asList(null, "bytes=1-"), fixture.ranges);
        assertEquals(Arrays.asList(1L, 3L, 3L), fixture.progressBytes);
        assertArrayEquals(bytes("abc"), Files.readAllBytes(apk.toPath()));
    }

    @Test
    public void rejectsAnIncorrectRangeAndCleansThePartialFile() {
        DownloadFixture fixture = new DownloadFixture(
                new Reply(200, null, "a", true),
                new Reply(206, "bytes 0-1/3", "bc", false));
        File apk = new File(directory, "test.apk");

        IOException error = assertThrows(IOException.class, () -> fixture.download(apk));

        assertEquals("Unexpected APK Content-Range", error.getMessage());
        assertArrayEquals(new String[0], directory.list());
    }

    @Test
    public void verifiesTheCompleteBlobAfterResuming() {
        DownloadFixture fixture = new DownloadFixture(
                new Reply(200, null, "a", true),
                new Reply(206, "bytes 1-2/3", "zz", false));
        File apk = new File(directory, "test.apk");

        IOException error = assertThrows(IOException.class, () -> fixture.download(apk));

        assertEquals("APK does not match the GitHub listing", error.getMessage());
        assertArrayEquals(new String[0], directory.list());
    }

    @Test
    public void fallsBackToGitHubWhenTheMirrorCannotServeTheCatalog() throws IOException {
        DownloadFixture fixture = new DownloadFixture(new Reply(503, null, "", false),
                new Reply(200, null, "[]", false));
        assertEquals("[]", ShareCodeApkRepository.readCatalogResponse(Arrays.asList(fixture.mirror(), fixture.source())));
        assertEquals(Arrays.asList("mirror.test", "example.test"), fixture.hosts);
    }

    @Test
    public void onlyGitHubItselfCanSayACatalogIsMissing() throws IOException {
        DownloadFixture fixture = new DownloadFixture(new Reply(404, null, "", false),
                new Reply(200, null, "[]", false));
        assertEquals("[]", ShareCodeApkRepository.readCatalogResponse(Arrays.asList(fixture.mirror(), fixture.source())));
        assertEquals(Arrays.asList("mirror.test", "example.test"), fixture.hosts);
    }

    @Test
    public void keepsAGitHubNotFoundResponse() throws IOException {
        DownloadFixture fixture = new DownloadFixture(new Reply(404, null, "", false));
        assertNull(ShareCodeApkRepository.readCatalogResponse(Arrays.asList(fixture.source())));
        assertEquals(Arrays.asList("example.test"), fixture.hosts);
    }

    @Test
    public void ordersDownloadMirrorsBeforeGitHubOnlyWhenTheApkHasAChecksum() throws Exception {
        ShareCodeApkRepository.Apk release = releaseApk("sha256:" + ABC_SHA256);
        String source = release.downloadUrl.toString();
        assertEquals(Arrays.asList(
                        "https://ghfast.top/" + source, "https://ghproxy.com/" + source,
                        "https://ghproxy.net/" + source, source),
                ShareCodeApkRepository.downloadUrls(release).stream().map(URL::toString)
                        .collect(java.util.stream.Collectors.toList()));

        ShareCodeApkRepository.Apk legacy = releaseApk("");
        assertEquals(Arrays.asList(legacy.downloadUrl), ShareCodeApkRepository.downloadUrls(legacy));
    }

    @Test
    public void aRouteThatWasDeliveringResumesInsteadOfBeingDropped() throws Exception {
        DownloadFixture fixture = new DownloadFixture(new Reply(200, null, "a", true),
                new Reply(206, "bytes 1-2/3", "bc", false));
        File apk = new File(directory, "test.apk");
        ShareCodeApkRepository.download(releaseApk("sha256:" + ABC_SHA256), apk, fixture,
                Arrays.asList(fixture.fastMirror(), fixture.mirror(), fixture.source()));

        assertEquals(Arrays.asList("fast.test", "fast.test"), fixture.hosts);
        assertEquals(Arrays.asList(null, "bytes=1-"), fixture.ranges);
        assertEquals(Arrays.asList(null, null), fixture.validators);
        assertArrayEquals(bytes("abc"), Files.readAllBytes(apk.toPath()));
    }

    @Test
    public void resumesOnGitHubAfterBothMirrorsFail() throws Exception {
        DownloadFixture fixture = new DownloadFixture(new Reply(503, null, "", false),
                new Reply(503, null, "", false),
                new Reply(200, null, "abc", false));
        File apk = new File(directory, "test.apk");
        ShareCodeApkRepository.download(releaseApk("sha256:" + ABC_SHA256), apk, fixture,
                Arrays.asList(fixture.fastMirror(), fixture.mirror(), fixture.source()));

        assertEquals(Arrays.asList("fast.test", "mirror.test", "example.test"), fixture.hosts);
        assertArrayEquals(bytes("abc"), Files.readAllBytes(apk.toPath()));
    }

    @Test
    public void returnsToTheRouteThatWorkedWhenTheLaterRoutesFail() throws Exception {
        DownloadFixture fixture = new DownloadFixture(new Reply(200, null, "a", true),
                new Reply(503, null, "", false),
                new Reply(503, null, "", false),
                new Reply(200, null, "", true),
                new Reply(206, "bytes 1-2/3", "bc", false));
        File apk = new File(directory, "test.apk");
        ShareCodeApkRepository.download(releaseApk("sha256:" + ABC_SHA256), apk, fixture,
                Arrays.asList(fixture.fastMirror(), fixture.mirror(), fixture.source()));

        assertEquals(Arrays.asList("fast.test", "fast.test", "mirror.test", "example.test", "fast.test"), fixture.hosts);
        assertArrayEquals(bytes("abc"), Files.readAllBytes(apk.toPath()));
    }

    @Test
    public void picksTheFastestRouteSeen() {
        assertEquals(-1, ShareCodeApkRepository.bestRoute(new long[]{0, 0, 0}));
        assertEquals(2, ShareCodeApkRepository.bestRoute(new long[]{10, 0, 30}));
        assertEquals(0, ShareCodeApkRepository.bestRoute(new long[]{30, 30, 0}));
    }

    @Test
    public void retriesFromGitHubAfterTheMirrorReturnsTheWrongBytes() throws IOException {
        DownloadFixture fixture = new DownloadFixture(new Reply(200, null, "xyz", false),
                new Reply(200, null, "abc", false));
        File apk = new File(directory, "test.apk");
        ShareCodeApkRepository.download(APK, apk, fixture,
                Arrays.asList(fixture.fastMirror(), fixture.mirror(), fixture.source()));

        assertEquals(Arrays.asList("fast.test", "example.test"), fixture.hosts);
        assertEquals(Arrays.asList(null, null), fixture.ranges);
        assertArrayEquals(bytes("abc"), Files.readAllBytes(apk.toPath()));
    }

    @Test
    public void neverPublishesBytesThatFailThePinnedHashAfterFallback() {
        DownloadFixture fixture = new DownloadFixture(new Reply(200, null, "xyz", false),
                new Reply(200, null, "xyz", false));
        File apk = new File(directory, "test.apk");
        IOException error = assertThrows(IOException.class, () -> ShareCodeApkRepository.download(
                APK, apk, fixture, Arrays.asList(fixture.mirror(), fixture.source())));

        assertEquals("APK does not match the GitHub listing", error.getMessage());
        assertEquals(Arrays.asList("mirror.test", "example.test"), fixture.hosts);
        assertArrayEquals(new String[0], directory.list());
    }

    @Test
    public void resumesOnTheNextDownloadAfterAllReconnectsTimeOut() throws IOException {
        Reply timeout = new Reply(206, "bytes 1-2/3", "", true);
        DownloadFixture fixture = new DownloadFixture(
                new Reply(200, null, "a", true), timeout, timeout, timeout);
        File apk = new File(directory, "test.apk");

        assertThrows(SocketTimeoutException.class, () -> fixture.download(apk));

        assertEquals(Arrays.asList(1, 2, 3), fixture.reconnects);
        assertFalse(apk.exists());

        assertResumesSavedBytes(apk);
    }

    @Test
    public void resumesOnTheNextDownloadAfterCancellation() throws IOException {
        DownloadFixture fixture = new DownloadFixture(new Reply(200, null, "a", true));
        fixture.onReconnect = () -> Thread.currentThread().interrupt();
        File apk = new File(directory, "test.apk");

        try {
            assertThrows(InterruptedIOException.class, () -> fixture.download(apk));
            assertTrue(Thread.currentThread().isInterrupted());
            assertEquals(1, fixture.ranges.size());
            assertFalse(apk.exists());
        } finally {
            Thread.interrupted();
        }

        assertResumesSavedBytes(apk);
    }

    @Test
    public void keepsOtherDownloadsUntilTheListCloses() throws IOException {
        File partial = new File(directory, "other.part");
        File validator = new File(directory, "other.part.etag");
        File completed = new File(directory, "other.apk");
        write(partial);
        write(validator);
        write(completed);
        File apk = new File(directory, "test.apk");

        new DownloadFixture(new Reply(200, null, "abc", false)).download(apk);

        assertTrue(partial.isFile());
        assertTrue(validator.isFile());
        assertTrue(completed.isFile());
        assertArrayEquals(bytes("abc"), Files.readAllBytes(apk.toPath()));

        ShareCodeApkRepository.clearCache(cache.getRoot());

        assertArrayEquals(new String[0], directory.list());
    }

    @Test
    public void reusesAnApkSavedJustBeforeCancellation() throws IOException {
        File apk = new File(directory, "test.apk");
        new DownloadFixture(new Reply(200, null, "abc", false)).download(apk);

        DownloadFixture retry = new DownloadFixture();
        retry.download(apk);

        assertTrue(retry.ranges.isEmpty());
        assertEquals(Arrays.asList(3L), retry.progressBytes);
        assertArrayEquals(bytes("abc"), Files.readAllBytes(apk.toPath()));
    }

    @Test
    public void removesTheInstalledPlayerCopyAndKeepsAnUninstalledUpdate() throws IOException {
        File player = ShareCodeApkRepository.preparePlayerFile(cache.getRoot(), APK.cacheKey);
        File update = new File(player.getParentFile(), "release-3.apk");
        File partial = new File(player.getParentFile(), "release-4.part");
        File installed = cache.newFile("installed.apk");
        assertTrue(player.getParentFile().mkdir());
        Files.write(player.toPath(), bytes("abc"));
        Files.write(update.toPath(), bytes("xyz"));
        Files.write(partial.toPath(), bytes("abc"));
        Files.write(installed.toPath(), bytes("abc"));

        ShareCodeApkRepository.clearInstalledPlayerApk(cache.getRoot(), installed);

        assertFalse(player.exists());
        assertTrue(update.isFile());
        assertTrue(partial.isFile());
        assertTrue(installed.isFile());
    }

    @Test
    public void playerResumesAfterAServiceErrorAndDialogCleanup() throws IOException {
        File player = ShareCodeApkRepository.preparePlayerFile(cache.getRoot(), APK.cacheKey);
        DownloadFixture interrupted = new DownloadFixture(new Reply(200, null, "a", true),
                new Reply(503, null, "", false));
        assertThrows(IOException.class, () -> interrupted.download(player));

        ShareCodeApkRepository.clearCache(cache.getRoot());
        File sameRelease = ShareCodeApkRepository.preparePlayerFile(cache.getRoot(), APK.cacheKey);
        DownloadFixture retry = new DownloadFixture(new Reply(206, "bytes 1-2/3", "bc", false));
        retry.download(sameRelease);

        assertEquals(player, sameRelease);
        assertEquals(Arrays.asList("bytes=1-"), retry.ranges);
        assertArrayEquals(bytes("abc"), Files.readAllBytes(player.toPath()));
    }

    @Test
    public void playerKeepsItsSavedBytesWhenCancelledDuringAFullResponse() throws IOException {
        File player = ShareCodeApkRepository.preparePlayerFile(cache.getRoot(), APK.cacheKey);
        File partial = new File(player.getParentFile(), APK.cacheKey + ".part");
        Files.createDirectories(partial.toPath().getParent());
        Files.write(partial.toPath(), bytes("a"));
        DownloadFixture interrupted = new DownloadFixture(new Reply(200, null, "", true));
        interrupted.onReconnect = () -> Thread.currentThread().interrupt();

        try {
            assertThrows(InterruptedIOException.class, () -> interrupted.download(player));
        } finally {
            Thread.interrupted();
        }
        assertArrayEquals(bytes("a"), Files.readAllBytes(partial.toPath()));

        File sameRelease = ShareCodeApkRepository.preparePlayerFile(cache.getRoot(), APK.cacheKey);
        DownloadFixture retry = new DownloadFixture(new Reply(206, "bytes 1-2/3", "bc", false));
        retry.download(sameRelease);

        assertEquals(Arrays.asList("bytes=1-"), retry.ranges);
        assertEquals(Arrays.asList(1L, 3L, 3L), retry.progressBytes);
        assertArrayEquals(bytes("abc"), Files.readAllBytes(player.toPath()));
    }

    @Test
    public void keepsCompletedPlayerUntilAnotherReleaseIsSelected() throws IOException {
        File player = ShareCodeApkRepository.preparePlayerFile(cache.getRoot(), APK.cacheKey);
        new DownloadFixture(new Reply(200, null, "abc", false)).download(player);
        ShareCodeApkRepository.clearCache(cache.getRoot());

        File sameRelease = ShareCodeApkRepository.preparePlayerFile(cache.getRoot(), APK.cacheKey);
        DownloadFixture retry = new DownloadFixture();
        retry.download(sameRelease);
        assertTrue(retry.ranges.isEmpty());
        assertEquals(player, ShareCodeApkRepository.restoreInstallerFile(cache.getRoot(),
                ShareCodeApkRepository.installerFileName(player)));

        File shared = ShareCodeApkRepository.completedFile(cache.getRoot(), APK.cacheKey);
        write(shared);
        File nextRelease = ShareCodeApkRepository.preparePlayerFile(cache.getRoot(), ABC_SHA256);
        assertFalse(player.exists());
        assertEquals(player.getParentFile(), nextRelease.getParentFile());
        assertTrue(shared.isFile());
    }

    private void assertResumesSavedBytes(File apk) throws IOException {
        File partial = new File(directory, APK.cacheKey + ".part");
        assertArrayEquals(bytes("a"), Files.readAllBytes(partial.toPath()));
        DownloadFixture retry = new DownloadFixture(new Reply(206, "bytes 1-2/3", "bc", false));

        retry.download(apk);

        assertEquals(Arrays.asList("bytes=1-"), retry.ranges);
        assertEquals(Arrays.asList("\"version-1\""), retry.validators);
        assertEquals(Arrays.asList(1L, 3L, 3L), retry.progressBytes);
        assertArrayEquals(bytes("abc"), Files.readAllBytes(apk.toPath()));
        assertArrayEquals(new String[]{"test.apk"}, directory.list());
    }

    private static void write(File file) throws IOException {
        Files.write(file.toPath(), bytes("apk"));
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static final class Reply {
        final int status;
        final String range;
        final String body;
        final boolean timeout;

        Reply(int status, String range, String body, boolean timeout) {
            this.status = status;
            this.range = range;
            this.body = body;
            this.timeout = timeout;
        }
    }

    private static final class DownloadFixture extends URLStreamHandler implements ShareCodeApkRepository.Progress {
        final List<String> hosts = new ArrayList<>();
        final List<String> ranges = new ArrayList<>();
        final List<String> validators = new ArrayList<>();
        final List<Integer> reconnects = new ArrayList<>();
        final List<Long> progressBytes = new ArrayList<>();
        private final Reply[] replies;
        private int nextReply;
        Runnable onReconnect = () -> {};

        DownloadFixture(Reply... replies) {
            this.replies = replies;
        }

        void download(File file) throws IOException {
            download(APK, file);
        }

        void download(ShareCodeApkRepository.Apk apk, File file) throws IOException {
            ShareCodeApkRepository.download(apk, file, this, Arrays.asList(source()));
        }

        URL fastMirror() throws IOException {
            return new URL(null, "https://fast.test/test.apk", this);
        }

        URL source() throws IOException {
            return new URL(null, "https://example.test/test.apk", this);
        }

        URL mirror() throws IOException {
            return new URL(null, "https://mirror.test/test.apk", this);
        }

        @Override
        protected URLConnection openConnection(URL url) {
            hosts.add(url.getHost());
            Reply reply = replies[nextReply++];
            return new HttpURLConnection(url) {
                @Override public void connect() {}
                @Override public void disconnect() {}
                @Override public boolean usingProxy() { return false; }

                @Override
                public int getResponseCode() {
                    if (getRequestProperty("Cache-Control") == null) {
                        assertEquals("identity", getRequestProperty("Accept-Encoding"));
                        ranges.add(getRequestProperty("Range"));
                        validators.add(getRequestProperty("If-Range"));
                    } else {
                        assertEquals("no-cache", getRequestProperty("Cache-Control"));
                    }
                    return reply.status;
                }

                @Override
                public String getHeaderField(String name) {
                    if ("ETag".equals(name)) return "\"version-1\"";
                    if ("Content-Range".equals(name)) return reply.range;
                    return null;
                }

                @Override
                public InputStream getInputStream() {
                    return new FilterInputStream(new ByteArrayInputStream(bytes(reply.body))) {
                        @Override
                        public int read(byte[] bytes, int offset, int length) throws IOException {
                            int count = super.read(bytes, offset, length);
                            if (count == -1 && reply.timeout) throw new SocketTimeoutException();
                            return count;
                        }
                    };
                }
            };
        }

        @Override
        public void update(int percent, long received) {
            progressBytes.add(received);
        }

        @Override
        public void reconnecting(int attempt, int maximum) {
            assertEquals(3, maximum);
            reconnects.add(attempt);
            onReconnect.run();
        }
    }
}
