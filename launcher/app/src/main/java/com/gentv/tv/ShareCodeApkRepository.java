package com.gentv.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.util.AtomicFile;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.ProtocolException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

import javax.net.ssl.SSLException;

/** Reads the remote APK catalog and prepares verified APKs for the system installer. */
final class ShareCodeApkRepository {
    static final String CACHE_DIRECTORY = "share-code";
    static final String DEFAULT_REPOSITORY = "https://github.com/Archmage83/Android_apk";

    private static final String TAG = "ShareCodeApkRepository";
    private static final String PACKAGE_PREFS = "share_code_packages";
    private static final String CATALOG_CACHE_DIRECTORY = "share-code-catalogs";
    private static final String PLAYER_CACHE_DIRECTORY = "player";
    private static final String API_URL = "https://api.github.com/repos/";
    private static final String PLAYTV_REPOSITORY = "earthpanda/Tivplay";
    private static final String PLAYTV_API = API_URL + PLAYTV_REPOSITORY;
    private static final String PLAYTV_ASSETS = PLAYTV_API + "/releases/assets/";
    private static final String RAW_URL = "https://raw.githubusercontent.com/";
    private static final Charset UTF_8 = Charset.forName("UTF-8");
    private static final int MAX_RECONNECTS = 3;
    private static final int RELEASE_PAGE_SIZE = 30;
    static final long PARALLEL_MIN_BYTES = 4L * 1024 * 1024;
    static final int PARALLEL_WORKERS = 4;
    static final long PARALLEL_CHUNK_SMALL = 2L * 1024 * 1024;
    static final long PARALLEL_CHUNK_LARGE = 4L * 1024 * 1024;
    private static final int CHUNK_STATE_MAGIC = 0x47544348; // "GTCH"
    private static final int CHUNK_STATE_VERSION = 1;
    private static final Pattern GITHUB_URL_PREFIX = Pattern.compile(
            "^(?:(https?|htps):/{1,2})?(?:www\\.)?(github\\.com|raw\\.githubusercontent\\.com)(?=/|:\\d+/)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PASTED_URL_WRAPPERS = Pattern.compile("^[\"“”<]+|[\"“”>]+$");
    private static final Pattern REPOSITORY_PATH =
            Pattern.compile("/([A-Za-z0-9-]+)/([A-Za-z0-9_.-]+)(/.*)?");
    private static final Pattern CATALOG_PAGE = Pattern.compile(
            "/(?:tree/[^/]+(?:/.*)?|releases(?:/?|/latest/?|/tag/[^/].*))");
    private static final Pattern APK_PAGE = Pattern.compile(
            "/(?:(?:blob|raw)/[^/]+/|releases/(?:latest/download/|download/[^/]+/)).+(?i:\\.apk)");
    private static final Pattern RAW_APK_PATH = Pattern.compile("/[^/]+/.+(?i:\\.apk)");
    private static final Pattern OBJECT_ID = Pattern.compile("[a-f0-9]{40}");
    private static final Pattern RELEASE_DIGEST = Pattern.compile("sha256:([a-f0-9]{64})");
    private static final Pattern CACHE_KEY = Pattern.compile("[a-f0-9]{40}|[a-f0-9]{64}|release-[1-9][0-9]*");
    private static final Pattern CONTENT_RANGE = Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)");
    private static final Pattern APK_ABI = Pattern.compile(
            "(?<![a-z0-9])(arm64-v8a|armeabi-v7a|armeabi|x86_64|x86|riscv64)(?![a-z0-9])");
    private static volatile long catalogRetryAt;

    private ShareCodeApkRepository() {}

    static String normalizeGitHubUrl(String url) {
        String trimmed = url.trim();
        String unwrapped = PASTED_URL_WRAPPERS.matcher(trimmed).replaceAll("").trim();
        Matcher prefix = GITHUB_URL_PREFIX.matcher(unwrapped);
        if (!prefix.find()) return trimmed;
        String scheme = "http".equalsIgnoreCase(prefix.group(1)) ? "http" : "https";
        return scheme + "://" + prefix.group(2).toLowerCase(Locale.ROOT) + unwrapped.substring(prefix.end());
    }

    static String repositoryPath(String url) {
        try {
            URI uri = new URI(url);
            String scheme = uri.getScheme();
            boolean raw = "raw.githubusercontent.com".equalsIgnoreCase(uri.getHost());
            if (!("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))
                    || !(raw || "github.com".equalsIgnoreCase(uri.getHost())) || uri.getUserInfo() != null) {
                return null;
            }
            int defaultPort = "https".equalsIgnoreCase(scheme) ? 443 : 80;
            if (uri.getPort() != -1 && uri.getPort() != defaultPort) return null;
            Matcher path = REPOSITORY_PATH.matcher(uri.getRawPath());
            if (!path.matches()) return null;
            String suffix = path.group(3);
            if (raw) {
                if (suffix == null || !RAW_APK_PATH.matcher(suffix).matches()) return null;
            } else if (suffix != null && !"/".equals(suffix)
                    && !CATALOG_PAGE.matcher(suffix).matches() && !APK_PAGE.matcher(suffix).matches()) {
                return null;
            }
            String name = path.group(2);
            if (name.endsWith(".git")) name = name.substring(0, name.length() - 4);
            if (name.isEmpty() || ".".equals(name) || "..".equals(name)) return null;
            return path.group(1) + "/" + name;
        } catch (URISyntaxException error) {
            return null;
        }
    }

    static Catalog loadCatalog(Context context, String repository) throws IOException, JSONException {
        AtomicFile cache = new AtomicFile(new File(new File(context.getCacheDir(), CATALOG_CACHE_DIRECTORY),
                repository.toLowerCase(Locale.ROOT) + ".json"));
        try {
            List<Apk> apks = list(repository);
            checkInterrupted();
            saveCatalog(cache, apks);
            return new Catalog(apks, 0);
        } catch (CatalogRateLimit error) {
            checkInterrupted();
            List<Apk> apks = readCachedCatalog(cache);
            if (apks.isEmpty()) throw error;
            return new Catalog(apks, error.retryAt);
        }
    }

    private static synchronized List<Apk> readCachedCatalog(AtomicFile cache) {
        try {
            return decodeCatalog(new JSONArray(new String(cache.readFully(), UTF_8)));
        } catch (FileNotFoundException missing) {
            return Collections.emptyList();
        } catch (IOException | JSONException error) {
            Log.w(TAG, "Could not read the cached APK catalog", error);
            cache.delete();
            return Collections.emptyList();
        }
    }

    private static synchronized void saveCatalog(AtomicFile cache, List<Apk> apks) {
        // Catalog metadata is independent of the APK files removed when the list closes.
        if (apks.isEmpty()) {
            cache.delete();
            return;
        }
        FileOutputStream output = null;
        try {
            byte[] data = encodeCatalog(apks).toString().getBytes(UTF_8);
            output = cache.startWrite();
            output.write(data);
            cache.finishWrite(output);
        } catch (IOException | JSONException error) {
            if (output != null) cache.failWrite(output);
            Log.w(TAG, "Could not save the APK catalog", error);
        }
    }

    static JSONArray encodeCatalog(List<Apk> apks) throws JSONException {
        JSONArray catalog = new JSONArray();
        for (Apk apk : apks) {
            catalog.put(new JSONObject().put("path", apk.path).put("size", apk.size)
                    .put("key", apk.cacheKey).put("url", apk.downloadUrl.toString()));
        }
        return catalog;
    }

    static List<Apk> decodeCatalog(JSONArray catalog) throws IOException, JSONException {
        List<Apk> apks = new ArrayList<>();
        for (int index = 0; index < catalog.length(); index++) {
            JSONObject item = catalog.getJSONObject(index);
            String path = item.getString("path");
            long size = item.getLong("size");
            String key = item.getString("key");
            URL url = new URL(item.getString("url"));
            if (!path.toLowerCase(Locale.ROOT).endsWith(".apk") || size <= 0
                    || !CACHE_KEY.matcher(key).matches() || !"https".equals(url.getProtocol())
                    || url.getUserInfo() != null) throw new IOException("Invalid cached APK entry");
            Checksum checksum = null;
            if (!key.startsWith("release-")) checksum = key.length() == 40 ? Checksum.GIT_BLOB : Checksum.SHA256;
            apks.add(new Apk(path, size, key, url, checksum));
        }
        return apks;
    }

    private static List<Apk> list(String repository) throws IOException, JSONException {
        String api = API_URL + repository;
        List<Apk> apks = listTree(repository, api);
        if (apks.isEmpty()) apks = listReleases(api, null);
        if (apks.size() > 1) {
            Collections.sort(apks, Comparator.comparing((Apk apk) -> apk.fileName, String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(apk -> apk.path));
        }
        return apks;
    }

    @SuppressWarnings("deprecation")
    static Apk findPlayTvApk() throws IOException, JSONException {
        String[] deviceAbis = Build.VERSION.SDK_INT >= 21 ? Build.SUPPORTED_ABIS
                : new String[]{Build.CPU_ABI, Build.CPU_ABI2};
        // Prefer published builds, then check for APKs committed to the repository.
        Apk release = selectPlayerApk(listReleases(PLAYTV_API, PLAYTV_ASSETS), deviceAbis);
        return release != null ? release : selectPlayerApk(listTree(PLAYTV_REPOSITORY, PLAYTV_API), deviceAbis);
    }

    static Apk selectPlayerApk(List<Apk> apks, String[] deviceAbis) {
        Apk best = null;
        int bestRank = Integer.MAX_VALUE;
        for (Apk apk : apks) {
            Matcher abi = APK_ABI.matcher(apk.fileName.toLowerCase(Locale.ROOT));
            if (!abi.find()) return apk;
            for (int index = 0; index < deviceAbis.length && index < bestRank; index++) {
                if (abi.group(1).equals(deviceAbis[index])) {
                    best = apk;
                    bestRank = index;
                    break;
                }
            }
        }
        return best;
    }

    private static List<Apk> listTree(String repository, String api) throws IOException, JSONException {
        // GitHub lists commits from the default branch when no branch is specified.
        String latest = readCatalogResponse(api + "/commits?per_page=1");
        if (latest == null) return Collections.emptyList();
        JSONArray commits = new JSONArray(latest);
        if (commits.length() == 0) return Collections.emptyList();
        JSONObject head = commits.getJSONObject(0);
        String revision = head.getString("sha");
        String treeId = head.getJSONObject("commit").getJSONObject("tree").getString("sha");
        if (!OBJECT_ID.matcher(revision).matches() || !OBJECT_ID.matcher(treeId).matches()) {
            throw new IOException("Invalid GitHub revision");
        }
        String listing = readCatalogResponse(api + "/git/trees/" + treeId + "?recursive=1");
        if (listing == null) return Collections.emptyList();
        JSONObject tree = new JSONObject(listing);
        if (tree.getBoolean("truncated")) throw new IOException("GitHub returned a partial APK listing");
        // Pin raw downloads to the same commit as the listing and blob IDs.
        String raw = RAW_URL + repository + "/" + revision + "/";
        JSONArray entries = tree.getJSONArray("tree");
        List<Apk> apks = new ArrayList<>();
        for (int index = 0; index < entries.length(); index++) {
            JSONObject entry = entries.getJSONObject(index);
            String path = entry.getString("path");
            if ("blob".equals(entry.getString("type")) && path.toLowerCase(Locale.ROOT).endsWith(".apk")) {
                long size = entry.getLong("size");
                String sha = entry.getString("sha");
                if (size > 0 && OBJECT_ID.matcher(sha).matches()) {
                    apks.add(new Apk(path, size, sha, new URL(raw + Uri.encode(path, "/"))));
                }
            }
        }
        return apks;
    }

    private static List<Apk> listReleases(String api, String assetApi) throws IOException, JSONException {
        for (int page = 1; ; page++) {
            String json = readCatalogResponse(api + "/releases?per_page=" + RELEASE_PAGE_SIZE + "&page=" + page);
            if (json == null) return Collections.emptyList();
            JSONArray releases = new JSONArray(json);
            List<Apk> apks = releaseApks(releases, assetApi);
            if (!apks.isEmpty() || releases.length() < RELEASE_PAGE_SIZE) return apks;
        }
    }

    static List<Apk> releaseApks(JSONArray releases) throws JSONException, IOException {
        return releaseApks(releases, null);
    }

    // Show the first release with APKs so older versions do not duplicate the same apps.
    private static List<Apk> releaseApks(JSONArray releases, String assetApi) throws JSONException, IOException {
        List<Apk> apks = new ArrayList<>();
        for (int index = 0; index < releases.length(); index++) {
            JSONObject release = releases.getJSONObject(index);
            if (release.optBoolean("draft")) continue;
            JSONArray assets = release.getJSONArray("assets");
            for (int assetIndex = 0; assetIndex < assets.length(); assetIndex++) {
                JSONObject asset = assets.getJSONObject(assetIndex);
                String name = asset.optString("name");
                long id = asset.optLong("id");
                long size = asset.optLong("size");
                if (!name.toLowerCase(Locale.ROOT).endsWith(".apk") || id <= 0 || size <= 0
                        || !"uploaded".equals(asset.optString("state"))) continue;
                URL publicUrl = new URL(asset.getString("browser_download_url"));
                if (!isPublicGitHubUrl(publicUrl) || !"github.com".equalsIgnoreCase(publicUrl.getHost())
                        || !publicUrl.getPath().contains("/releases/download/")) continue;
                URL url = assetApi == null ? publicUrl : new URL(assetApi + id);
                Matcher digest = RELEASE_DIGEST.matcher(asset.optString("digest").toLowerCase(Locale.ROOT));
                if (digest.matches()) {
                    apks.add(new Apk(name, size, digest.group(1), url, Checksum.SHA256, publicUrl));
                } else {
                    apks.add(new Apk(name, size, "release-" + id, url, null, null));
                }
            }
            if (!apks.isEmpty()) break;
        }
        return apks;
    }

    private static String readCatalogResponse(String url) throws IOException {
        return readCatalogResponse(GitHubMirrors.routes(new URL(url)));
    }

    /** Tries each route in turn; the last one is GitHub itself, whose rate limit and "not found" are final. */
    static String readCatalogResponse(List<URL> routes) throws IOException {
        checkInterrupted();
        long retryAt = catalogRetryAt;
        if (retryAt != 0 && retryAt > SystemClock.elapsedRealtime()) throw new CatalogRateLimit(retryAt);
        for (int i = 0; ; i++) {
            boolean official = i == routes.size() - 1;
            try {
                return fetchCatalogResponse(routes.get(i), official);
            } catch (IOException error) {
                checkInterrupted();
                if (official || !canUseMirror(error)) throw error;
            }
        }
    }

    private static String fetchCatalogResponse(URL url, boolean official) throws IOException {
        HttpURLConnection connection = connect(url);
        connection.setRequestProperty("Cache-Control", "no-cache");
        try (HttpResponse response = new HttpResponse(connection)) {
            int status = response.status();
            if (status == HttpURLConnection.HTTP_NOT_FOUND || status == HttpURLConnection.HTTP_CONFLICT) {
                // Only GitHub itself can say a repository is missing; a proxy's 404 means try the next route.
                if (!official) throw new GitHubUnavailable("Mirror catalog HTTP " + status);
                return null;
            }
            if (status != HttpURLConnection.HTTP_OK) {
                long delay = catalogRetryDelay(status, connection.getHeaderField("X-RateLimit-Remaining"),
                        connection.getHeaderField("X-RateLimit-Reset"), connection.getHeaderField("Retry-After"),
                        connection.getHeaderFieldDate("Date", System.currentTimeMillis()));
                if (official && delay > 0) throw rememberCatalogRateLimit(delay);
                throw githubHttpError("catalog", status);
            }
            if (isHtml(connection.getContentType())) throw new GitHubUnavailable("Unexpected GitHub catalog response");
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    response.takeBody(), UTF_8))) {
                StringBuilder json = new StringBuilder();
                char[] buffer = new char[8192];
                int count;
                while ((count = reader.read(buffer)) != -1) {
                    checkInterrupted();
                    json.append(buffer, 0, count);
                }
                return json.toString();
            }
        } finally {
            connection.disconnect();
        }
    }

    static long catalogRetryDelay(int status, String remaining, String reset, String retryAfter, long serverTime) {
        boolean exhausted = "0".equals(remaining);
        boolean forbiddenByLimit = status == HttpURLConnection.HTTP_FORBIDDEN && (exhausted || retryAfter != null);
        if (status != 429 && !forbiddenByLimit) return 0;
        // The response Date avoids a wrong TV clock skewing GitHub's reset time.
        long resetDelay = exhausted ? headerMilliseconds(reset) - serverTime : 0;
        long delay = Math.max(resetDelay, headerMilliseconds(retryAfter));
        return delay > 0 ? delay + 1000 : TimeUnit.MINUTES.toMillis(1);
    }

    private static long headerMilliseconds(String seconds) {
        if (seconds == null) return 0;
        try {
            return TimeUnit.SECONDS.toMillis(Math.max(0, Integer.parseInt(seconds.trim())));
        } catch (NumberFormatException invalid) {
            return 0;
        }
    }

    private static synchronized CatalogRateLimit rememberCatalogRateLimit(long delay) {
        // The same anonymous quota applies to every public repository request.
        catalogRetryAt = Math.max(catalogRetryAt, SystemClock.elapsedRealtime() + delay);
        return new CatalogRateLimit(catalogRetryAt);
    }

    /**
     * An APK whose size and SHA-256 a reviewed catalogue pins. A public GitHub release asset may then also come
     * through the download mirrors, since the final hash decides whatever route supplied the bytes.
     */
    static Apk pinned(String fileName, long size, String sha256, URL url) {
        return new Apk(fileName, size, sha256, url, Checksum.SHA256, url);
    }

    static void download(Apk apk, File apkFile, Progress progress) throws IOException {
        download(apk, apkFile, progress, downloadUrls(apk));
    }

    static List<URL> downloadUrls(Apk apk) throws IOException {
        // Only use third-party download routes when the final APK can be checked against a pinned hash.
        if (apk.checksum == null || apk.mirrorSource == null || !isPublicGitHubUrl(apk.mirrorSource)) {
            return Collections.singletonList(apk.downloadUrl);
        }
        List<URL> urls = new ArrayList<>(GitHubMirrors.routes(apk.mirrorSource));
        // A release asset listed through the API downloads from its API address once the public routes fail.
        if (!urls.contains(apk.downloadUrl)) {
            urls.remove(apk.mirrorSource);
            urls.add(apk.downloadUrl);
        }
        return urls;
    }

    static void download(Apk apk, File apkFile, Progress progress, List<URL> urls) throws IOException {
        download(apk, apkFile, progress, urls, PARALLEL_MIN_BYTES, 0);
    }

    static void download(Apk apk, File apkFile, Progress progress, List<URL> urls,
                         long parallelMinBytes, long chunkBytes) throws IOException {
        checkInterrupted();
        File directory = apkFile.getParentFile();
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
            throw new IOException("Cannot create the share-code download directory");
        }
        File partial = new File(directory, apk.cacheKey + ".part");
        File etagFile = new File(directory, partial.getName() + ".etag");
        File chunksFile = new File(directory, partial.getName() + ".chunks");
        File chunksTmpFile = new File(directory, chunksFile.getName() + ".tmp");
        if (apkFile.isFile()) {
            // Cancellation may happen after the APK has been verified and saved.
            if (apkFile.length() == apk.size && (apk.checksum == null ? hasManifest(apkFile)
                    : apk.cacheKey.equals(readHash(apkFile, apk.size, apk.checksum)))) {
                deleteCachedApk(partial);
                deleteCachedApk(etagFile);
                deleteChunkFiles(chunksFile, chunksTmpFile);
                progress.update(100, apk.size);
                return;
            }
            deleteCachedApk(apkFile);
        }
        boolean[] parallelActive = new boolean[1];
        try {
            try {
                boolean hasSequentialPartial = partial.isFile() && partial.length() > 0 && !chunksFile.isFile();
                long effectiveChunk = chooseChunkSize(apk.size, chunkBytes);
                long chunkCount = (apk.size + effectiveChunk - 1) / effectiveChunk;
                if (!hasSequentialPartial && canDownloadParallel(apk, urls, parallelMinBytes)
                        && chunkCount >= 2 && chunkCount <= Integer.MAX_VALUE) {
                    transferParallel(apk, partial, chunksFile, chunksTmpFile, progress, urls.get(0),
                            effectiveChunk, (int) chunkCount, parallelActive);
                } else {
                    transfer(apk, partial, etagFile, progress, urls);
                }
            } catch (InvalidApk error) {
                if (urls.size() == 1) throw error;
                // A failed integrity check cannot identify which source supplied the bad bytes.
                if (!partial.delete() && partial.exists()) throw error;
                deleteCachedApk(etagFile);
                deleteChunkFiles(chunksFile, chunksTmpFile);
                progress.update(0, 0);
                transfer(apk, partial, etagFile, progress, Collections.singletonList(urls.get(urls.size() - 1)));
            }
        } catch (IOException error) {
            // Player downloads keep their prefix across network errors, even after the dialog closes.
            boolean canResume = error instanceof InterruptedIOException || canUseMirror(error)
                    || (PLAYER_CACHE_DIRECTORY.equals(directory.getName()) && !(error instanceof InvalidApk));
            if (parallelActive[0] || chunksFile.isFile() || chunksTmpFile.isFile()) {
                if (!canResume || error instanceof InvalidApk || !hasCompletedChunks(chunksFile, apk.size)) {
                    deleteCachedApk(partial);
                    deleteCachedApk(etagFile);
                    deleteChunkFiles(chunksFile, chunksTmpFile);
                } else {
                    deleteCachedApk(chunksTmpFile);
                }
            } else if (!canResume || partial.length() == 0) {
                deleteCachedApk(partial);
                deleteCachedApk(etagFile);
            }
            throw error;
        }
        checkInterrupted();
        // Publish the .apk path only after the complete download has been verified.
        if (!partial.renameTo(apkFile)) throw new IOException("Cannot save the verified APK");
        deleteCachedApk(etagFile);
        deleteChunkFiles(chunksFile, chunksTmpFile);
        progress.update(100, apk.size);
    }

    private static boolean canDownloadParallel(Apk apk, List<URL> urls, long parallelMinBytes) {
        return apk.checksum != null && parallelMinBytes > 0 && apk.size >= parallelMinBytes
                && urls.size() == 1 && !GitHubMirrors.isMirror(urls.get(0).toString());
    }

    private static long chooseChunkSize(long size, long requestedChunkBytes) {
        if (requestedChunkBytes > 0) return requestedChunkBytes;
        if (size > 64L * 1024 * 1024) return PARALLEL_CHUNK_LARGE;
        if (size >= 8L * 1024 * 1024) return PARALLEL_CHUNK_SMALL;
        return Math.max(1024L * 1024L, (size + PARALLEL_WORKERS - 1) / PARALLEL_WORKERS);
    }

    private static void deleteChunkFiles(File chunksFile, File chunksTmpFile) {
        deleteCachedApk(chunksFile);
        deleteCachedApk(chunksTmpFile);
    }

    static File completedFile(File cache, String key) {
        return new File(new File(cache, CACHE_DIRECTORY), key + ".apk");
    }

    static File preparePlayerFile(File cache, String key) throws InterruptedIOException {
        checkInterrupted();
        File directory = playerCache(cache);
        // The release digest or asset ID changes when a new APK is published.
        clearDownloads(directory, key);
        return new File(directory, key + ".apk");
    }

    private static File playerCache(File cache) {
        return new File(new File(cache, CACHE_DIRECTORY), PLAYER_CACHE_DIRECTORY);
    }

    static void clearInstalledPlayerApk(File cache, File installed) throws InterruptedIOException {
        long size = installed.length();
        if (size == 0) return;
        File[] candidates = playerCache(cache).listFiles(file ->
                isCachedApkName(file.getName()) && file.isFile() && file.length() == size);
        if (candidates == null || candidates.length == 0) return;
        String installedHash = readHash(installed, size, Checksum.SHA256);
        if (installedHash == null) return;
        for (File candidate : candidates) {
            if (installedHash.equals(readHash(candidate, size, Checksum.SHA256))) {
                deleteCachedApk(candidate);
            }
        }
    }

    static String installerFileName(File file) {
        String name = file.getName();
        return PLAYER_CACHE_DIRECTORY.equals(file.getParentFile().getName())
                ? PLAYER_CACHE_DIRECTORY + "/" + name : name;
    }

    static File restoreInstallerFile(File cache, String name) {
        if (name == null) return null;
        File directory = new File(cache, CACHE_DIRECTORY);
        String prefix = PLAYER_CACHE_DIRECTORY + "/";
        if (name.startsWith(prefix)) {
            directory = new File(directory, PLAYER_CACHE_DIRECTORY);
            name = name.substring(prefix.length());
        }
        return isCachedApkName(name) ? new File(directory, name) : null;
    }

    static boolean isCachedApkName(String name) {
        return name != null && name.endsWith(".apk")
                && CACHE_KEY.matcher(name.substring(0, name.length() - 4)).matches();
    }

    /** Removes APKs and download fragments when the shared app list is closed. */
    static void clearCache(File cache) {
        clearDownloads(new File(cache, CACHE_DIRECTORY), null);
    }

    private static void clearDownloads(File directory, String keepKey) {
        File[] files = directory.listFiles((parent, name) ->
                (keepKey == null || !name.startsWith(keepKey + "."))
                        && (name.endsWith(".apk") || name.endsWith(".part") || name.endsWith(".part.etag")
                        || name.endsWith(".part.chunks") || name.endsWith(".part.chunks.tmp")));
        if (files == null) return;
        for (File file : files) deleteCachedApk(file);
    }

    static void deleteCachedApk(File file) {
        if (file.isFile() && !file.delete() && file.isFile()) {
            Log.w(TAG, "Could not delete cached APK: " + file.getName());
        }
    }

    static Map<String, String> resolvePackageNames(Context context, List<Apk> apks)
            throws InterruptedIOException {
        SharedPreferences known = context.getSharedPreferences(PACKAGE_PREFS, Context.MODE_PRIVATE);
        Map<String, String> names = new HashMap<>();
        Map<Checksum, Map<Long, Set<String>>> unknown = new EnumMap<>(Checksum.class);
        for (Apk apk : apks) {
            checkInterrupted();
            String name = known.getString(apk.cacheKey, null);
            if (name != null) {
                names.put(apk.cacheKey, name);
            } else if (apk.checksum != null) {
                unknown.computeIfAbsent(apk.checksum, checksum -> new HashMap<>())
                        .computeIfAbsent(apk.size, size -> new HashSet<>()).add(apk.cacheKey);
            }
        }
        if (unknown.isEmpty()) return names;

        // Compare a hash only when the installed file has the same size as a catalog entry.
        SharedPreferences.Editor changes = known.edit();
        for (ApplicationInfo app : context.getPackageManager().getInstalledApplications(0)) {
            checkInterrupted();
            if (app.sourceDir == null) continue;
            File source = new File(app.sourceDir);
            long size = source.length();
            for (Map.Entry<Checksum, Map<Long, Set<String>>> group : unknown.entrySet()) {
                Set<String> candidates = group.getValue().get(size);
                if (candidates == null) continue;
                String hash = readHash(source, size, group.getKey());
                if (hash == null || !candidates.remove(hash)) continue;
                names.put(hash, app.packageName);
                changes.putString(hash, app.packageName);
                if (candidates.isEmpty()) group.getValue().remove(size);
            }
        }
        changes.apply();
        return names;
    }

    static ApplicationInfo inspectDownload(Context context, Apk apk, File file) {
        PackageInfo archive = context.getPackageManager().getPackageArchiveInfo(file.getPath(), 0);
        if (archive == null || archive.applicationInfo == null) return null;
        // Keep the package mapping after the temporary APK has been deleted.
        context.getSharedPreferences(PACKAGE_PREFS, Context.MODE_PRIVATE)
                .edit().putString(apk.cacheKey, archive.packageName).apply();
        ApplicationInfo app = archive.applicationInfo;
        app.sourceDir = file.getPath();
        app.publicSourceDir = file.getPath();
        return app;
    }

    @SuppressWarnings("deprecation")
    static Bitmap readArchiveIcon(Context context, ApplicationInfo app) {
        if (app == null || app.icon == 0) return null;
        try {
            Drawable icon = context.getPackageManager().getResourcesForApplication(app).getDrawable(app.icon);
            // Draw into a small bitmap so the icon survives deletion of the temporary APK.
            int size = 96;
            Bitmap preview = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            icon.setBounds(0, 0, size, size);
            icon.draw(new Canvas(preview));
            return preview;
        } catch (PackageManager.NameNotFoundException | RuntimeException | OutOfMemoryError error) {
            Log.w(TAG, "Could not read the downloaded APK icon", error);
            return null;
        }
    }

    private static String readHash(File file, long size, Checksum checksum) throws InterruptedIOException {
        try {
            MessageDigest digest = checksum.start(size);
            return hashFile(file, size, digest, new byte[64 * 1024])
                    ? UpdatePackage.hex(digest.digest()) : null;
        } catch (InterruptedIOException error) {
            throw error;
        } catch (IOException error) {
            return null;
        }
    }

    /** The SHA-256 of a file of this size, or null when it cannot be read. */
    static String sha256(File file, long size) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return hashFile(file, size, digest, new byte[64 * 1024]) ? UpdatePackage.hex(digest.digest()) : null;
        } catch (IOException | NoSuchAlgorithmException unreadable) {
            return null;
        }
    }

    private static boolean hashFile(File file, long size, MessageDigest digest, byte[] buffer)
            throws IOException {
        try (InputStream input = new FileInputStream(file)) {
            long received = 0;
            int count;
            while ((count = input.read(buffer)) != -1) {
                checkInterrupted();
                received += count;
                if (received > size) return false;
                digest.update(buffer, 0, count);
            }
            return received == size;
        }
    }

    private static void transferParallel(Apk apk, File file, File chunksFile, File chunksTmpFile,
                                         Progress progress, URL url, long chunkSize, int chunkCount,
                                         boolean[] parallelActive) throws IOException {
        ChunkState state = null;
        if (chunksFile.isFile() && file.isFile() && file.length() == apk.size) {
            ChunkState saved = readChunkState(chunksFile);
            if (saved != null && saved.matches(apk.size, chunkSize, chunkCount)) {
                state = saved;
            }
        }
        if (state == null && (chunksFile.isFile() || chunksTmpFile.isFile() || file.isFile())) {
            deleteCachedApk(file);
            deleteChunkFiles(chunksFile, chunksTmpFile);
        }

        long chunk0End = Math.min(chunkSize, apk.size);
        HttpURLConnection probeConnection = null;
        HttpResponse probeResponse = null;
        long probeEnd = 0;
        boolean startedFromProbe = false;
        try {
            if (state == null) {
                int probeReconnects = 0;
                while (true) {
                    checkInterrupted();
                    HttpURLConnection connection = null;
                    HttpResponse response = null;
                    boolean keepOpen = false;
                    try {
                        connection = connect(url);
                        connection.setRequestProperty("Accept-Encoding", "identity");
                        if (url.toString().startsWith(PLAYTV_ASSETS)) {
                            connection.setRequestProperty("Accept", "application/octet-stream");
                        }
                        connection.setRequestProperty("Range", "bytes=0-" + (chunk0End - 1));
                        response = new HttpResponse(connection);
                        int status = response.status();
                        if (status == HttpURLConnection.HTTP_OK) {
                            String contentType = connection.getContentType();
                            if (isHtml(contentType) || (contentType != null && contentType.contains("json"))) {
                                throw new GitHubUnavailable("Download returned a page or metadata instead of an APK");
                            }
                            MessageDigest digest = apk.checksum.start(apk.size);
                            byte[] buffer = new byte[64 * 1024];
                            try (InputStream input = response.takeBody();
                                 FileOutputStream output = new FileOutputStream(file, false)) {
                                copyResponse(input, output, digest, buffer, 0, apk.size, apk.size, progress);
                            }
                            checkInterrupted();
                            if (file.length() != apk.size
                                    || !apk.cacheKey.equals(UpdatePackage.hex(digest.digest()))) {
                                throw new InvalidApk("APK does not match the GitHub listing");
                            }
                            return;
                        }
                        if (status == HttpURLConnection.HTTP_PARTIAL) {
                            long end = rangeEndWithin(connection.getHeaderField("Content-Range"), 0, chunk0End, apk.size);
                            if (end < 0) throw new InvalidApk("Unexpected APK Content-Range");
                            String contentType = connection.getContentType();
                            if (isHtml(contentType) || (contentType != null && contentType.contains("json"))) {
                                throw new GitHubUnavailable("Download returned a page or metadata instead of an APK");
                            }
                            String etag = strongEtag(connection.getHeaderField("ETag"));
                            parallelActive[0] = true;
                            try (RandomAccessFile raf = new RandomAccessFile(file, "rw")) {
                                raf.setLength(apk.size);
                            }
                            state = new ChunkState(apk.size, chunkSize, chunkCount, etag);
                            writeChunkState(chunksFile, chunksTmpFile, state);
                            probeConnection = connection;
                            probeResponse = response;
                            probeEnd = end;
                            startedFromProbe = true;
                            keepOpen = true;
                            break;
                        }
                        if (status == HttpURLConnection.HTTP_CLIENT_TIMEOUT
                                || status == HttpURLConnection.HTTP_GATEWAY_TIMEOUT) {
                            throw new SocketTimeoutException("APK download HTTP " + status);
                        }
                        throw githubHttpError("APK download", status);
                    } catch (IOException error) {
                        checkInterrupted();
                        if (parallelActive[0] || probeReconnects >= MAX_RECONNECTS || !isReconnectable(error)) {
                            throw error;
                        }
                    } finally {
                        if (!keepOpen) {
                            if (response != null) response.close();
                            if (connection != null) connection.disconnect();
                        }
                    }
                    progress.reconnecting(++probeReconnects, MAX_RECONNECTS);
                    sleepBackoff(probeReconnects);
                }
            } else {
                parallelActive[0] = true;
            }

            long[] chunkHighWater = new long[chunkCount];
            long completedBytes = 0;
            ConcurrentLinkedQueue<Integer> queue = new ConcurrentLinkedQueue<>();
            for (int i = 0; i < chunkCount; i++) {
                long len = chunkEnd(i, chunkSize, apk.size) - chunkStart(i, chunkSize);
                if (state.done[i] == 1) {
                    chunkHighWater[i] = len;
                    completedBytes += len;
                } else if (!startedFromProbe || i != 0) {
                    queue.add(i);
                }
            }
            AtomicLong totalReceived = new AtomicLong(completedBytes);
            AtomicInteger lastPercent = new AtomicInteger(-1);
            if (completedBytes > 0) {
                publishParallelProgress(completedBytes, apk.size, lastPercent, progress);
            }

            if (startedFromProbe || !queue.isEmpty()) {
                ParallelContext ctx = new ParallelContext(apk, file, chunksFile, chunksTmpFile, url,
                        state, chunkHighWater, totalReceived, lastPercent, progress, queue);
                int maxWorkers = startedFromProbe
                        ? Math.min(PARALLEL_WORKERS - 1, Math.max(0, chunkCount - 1))
                        : Math.min(PARALLEL_WORKERS - 1, Math.max(0, queue.size() - 1));
                ExecutorService executor = maxWorkers > 0 ? Executors.newFixedThreadPool(maxWorkers) : null;
                List<Future<?>> futures = new ArrayList<>(maxWorkers);
                try {
                    if (executor != null) {
                        for (int w = 0; w < maxWorkers; w++) {
                            futures.add(executor.submit(() -> {
                                try {
                                    drainChunks(ctx);
                                } catch (IOException error) {
                                    ctx.fail(error, executor);
                                } catch (RuntimeException error) {
                                    ctx.fail(new IOException("Parallel chunk download failed", error), executor);
                                }
                            }));
                        }
                    }

                    if (startedFromProbe) {
                        ctx.activeConnections.add(probeConnection);
                        try {
                            long written = 0;
                            IOException probeReadError = null;
                            try (RandomAccessFile raf = new RandomAccessFile(file, "rw");
                                 InputStream input = probeResponse.takeBody()) {
                                written = copyRange(input, raf, 0, probeEnd, 0, chunk0End, ctx);
                            } catch (IOException error) {
                                probeReadError = error;
                                written = ctx.chunkHighWater[0];
                            } finally {
                                ctx.activeConnections.remove(probeConnection);
                                probeResponse.close();
                                probeResponse = null;
                                probeConnection.disconnect();
                                probeConnection = null;
                            }
                            if (probeReadError != null) {
                                if (ctx.cancelled.get() || Thread.currentThread().isInterrupted()
                                        || !isReconnectable(probeReadError)) {
                                    throw probeReadError;
                                }
                            }
                            if (written < chunk0End) {
                                downloadChunk(ctx, 0, written, chunk0End);
                            } else {
                                ctx.markDone(0);
                            }
                        } catch (IOException error) {
                            ctx.fail(error, executor);
                            throw error;
                        }
                    }

                    drainChunks(ctx);

                    for (Future<?> future : futures) {
                        try {
                            future.get();
                        } catch (ExecutionException error) {
                            Throwable cause = error.getCause();
                            if (cause instanceof IOException) ctx.fail((IOException) cause, executor);
                            else ctx.fail(new IOException("Parallel chunk download failed", cause), executor);
                        } catch (InterruptedException error) {
                            Thread.currentThread().interrupt();
                            ctx.abort(executor);
                        }
                    }
                    if (Thread.currentThread().isInterrupted()) {
                        throw new InterruptedIOException();
                    }
                    IOException failed = ctx.firstError.get();
                    if (failed != null) throw failed;
                } catch (IOException error) {
                    ctx.fail(error, executor);
                    if (Thread.currentThread().isInterrupted()) {
                        throw new InterruptedIOException();
                    }
                    IOException failed = ctx.firstError.get();
                    throw failed != null ? failed : error;
                } finally {
                    ctx.abortConnections();
                    if (executor != null) {
                        executor.shutdownNow();
                        try {
                            executor.awaitTermination(5, TimeUnit.SECONDS);
                        } catch (InterruptedException ignored) {
                            Thread.currentThread().interrupt();
                        }
                    }
                }
            }
        } finally {
            if (probeResponse != null) probeResponse.close();
            if (probeConnection != null) probeConnection.disconnect();
        }

        checkInterrupted();
        if (file.length() != apk.size
                || !apk.cacheKey.equals(readHash(file, apk.size, apk.checksum))) {
            throw new InvalidApk("APK does not match the GitHub listing");
        }
    }

    private static void drainChunks(ParallelContext ctx) throws IOException {
        Integer index;
        while ((index = ctx.queue.poll()) != null) {
            if (ctx.cancelled.get() || Thread.currentThread().isInterrupted()) {
                throw new InterruptedIOException();
            }
            long start = chunkStart(index, ctx.state.chunkSize);
            long end = chunkEnd(index, ctx.state.chunkSize, ctx.apk.size);
            downloadChunk(ctx, index, start, end);
        }
    }

    private static void downloadChunk(ParallelContext ctx, int index, long pos, long chunkEnd) throws IOException {
        long chunkStart = chunkStart(index, ctx.state.chunkSize);
        int reconnects = 0;
        try (RandomAccessFile raf = new RandomAccessFile(ctx.file, "rw")) {
            while (pos < chunkEnd) {
                if (ctx.cancelled.get() || Thread.currentThread().isInterrupted()) {
                    throw new InterruptedIOException();
                }
                long before = pos;
                HttpURLConnection connection = null;
                HttpResponse response = null;
                try {
                    connection = connect(ctx.url);
                    ctx.activeConnections.add(connection);
                    connection.setRequestProperty("Accept-Encoding", "identity");
                    if (ctx.url.toString().startsWith(PLAYTV_ASSETS)) {
                        connection.setRequestProperty("Accept", "application/octet-stream");
                    }
                    connection.setRequestProperty("Range", "bytes=" + pos + "-" + (chunkEnd - 1));
                    if (ctx.state.etag != null) {
                        connection.setRequestProperty("If-Range", ctx.state.etag);
                    }
                    response = new HttpResponse(connection);
                    int status = response.status();
                    if (status == HttpURLConnection.HTTP_OK) {
                        throw new InvalidApk("APK changed during download");
                    }
                    if (status == HttpURLConnection.HTTP_PARTIAL) {
                        long expectedEnd = rangeEndWithin(connection.getHeaderField("Content-Range"),
                                pos, chunkEnd, ctx.apk.size);
                        if (expectedEnd < 0) {
                            throw new InvalidApk("Unexpected APK Content-Range");
                        }
                        String etag = connection.getHeaderField("ETag");
                        if (ctx.state.etag != null && etag != null && !ctx.state.etag.equals(etag)) {
                            throw new InvalidApk("APK changed during download");
                        }
                        String contentType = connection.getContentType();
                        if (isHtml(contentType) || (contentType != null && contentType.contains("json"))) {
                            throw new GitHubUnavailable("Download returned a page or metadata instead of an APK");
                        }
                        try (InputStream input = response.takeBody()) {
                            pos = copyRange(input, raf, pos, expectedEnd, chunkStart, chunkEnd, ctx);
                        }
                        if (pos > before) reconnects = 0;
                        continue;
                    }
                    if (status == HttpURLConnection.HTTP_CLIENT_TIMEOUT
                            || status == HttpURLConnection.HTTP_GATEWAY_TIMEOUT) {
                        throw new SocketTimeoutException("APK download HTTP " + status);
                    }
                    throw githubHttpError("APK download", status);
                } catch (IOException error) {
                    if (ctx.cancelled.get() || Thread.currentThread().isInterrupted()) {
                        throw new InterruptedIOException();
                    }
                    pos = chunkStart + ctx.chunkHighWater[index];
                    if (pos > before) reconnects = 0;
                    if (reconnects >= MAX_RECONNECTS || !isReconnectable(error)) {
                        throw error;
                    }
                } finally {
                    if (response != null) response.close();
                    if (connection != null) {
                        ctx.activeConnections.remove(connection);
                        connection.disconnect();
                    }
                }
                if (ctx.cancelled.get() || Thread.currentThread().isInterrupted()) {
                    throw new InterruptedIOException();
                }
                ctx.progress.reconnecting(++reconnects, MAX_RECONNECTS);
                sleepBackoff(reconnects);
            }
        }
        ctx.markDone(index);
    }

    private static long copyRange(InputStream input, RandomAccessFile raf, long startPos, long expectedEnd,
                                  long chunkStart, long chunkEnd, ParallelContext ctx) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        int chunkIndex = (int) (chunkStart / ctx.state.chunkSize);
        long pos = startPos;
        raf.seek(pos);
        while (true) {
            if (ctx.cancelled.get() || Thread.currentThread().isInterrupted()) {
                throw new InterruptedIOException();
            }
            int count = input.read(buffer);
            if (count == -1) {
                if (pos != expectedEnd) throw new EOFException("Incomplete APK response");
                return pos;
            }
            if (ctx.cancelled.get() || Thread.currentThread().isInterrupted()) {
                throw new InterruptedIOException();
            }
            if (count > expectedEnd - pos || count > chunkEnd - pos) {
                throw new InvalidApk("APK response exceeds the expected length");
            }
            raf.write(buffer, 0, count);
            pos += count;
            ctx.advanceChunk(chunkIndex, pos - chunkStart);
        }
    }

    private static void publishParallelProgress(long received, long size, AtomicInteger lastPercent,
                                                Progress progress) {
        int percent = downloadPercent(received, size);
        while (true) {
            int previous = lastPercent.get();
            if (percent <= previous) return;
            if (lastPercent.compareAndSet(previous, percent)) {
                progress.update(percent, Math.min(size, received));
                return;
            }
        }
    }

    private static long chunkStart(int index, long chunkSize) {
        return index * chunkSize;
    }

    private static long chunkEnd(int index, long chunkSize, long totalSize) {
        return Math.min(totalSize, (index + 1L) * chunkSize);
    }

    private static void sleepBackoff(int reconnects) throws InterruptedIOException {
        try {
            Thread.sleep(500L << (reconnects - 1));
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException();
        }
    }

    private static final class ParallelContext {
        final Apk apk;
        final File file;
        final File chunksFile;
        final File chunksTmpFile;
        final URL url;
        final ChunkState state;
        final long[] chunkHighWater;
        final AtomicLong totalReceived;
        final AtomicInteger lastPercent;
        final Progress progress;
        final ConcurrentLinkedQueue<Integer> queue;
        final Set<HttpURLConnection> activeConnections = Collections.newSetFromMap(new ConcurrentHashMap<>());
        final AtomicBoolean cancelled = new AtomicBoolean();
        final AtomicReference<IOException> firstError = new AtomicReference<>();
        private final Object stateLock = new Object();
        private final Object progressLock = new Object();

        ParallelContext(Apk apk, File file, File chunksFile, File chunksTmpFile, URL url, ChunkState state,
                        long[] chunkHighWater, AtomicLong totalReceived, AtomicInteger lastPercent,
                        Progress progress, ConcurrentLinkedQueue<Integer> queue) {
            this.apk = apk;
            this.file = file;
            this.chunksFile = chunksFile;
            this.chunksTmpFile = chunksTmpFile;
            this.url = url;
            this.state = state;
            this.chunkHighWater = chunkHighWater;
            this.totalReceived = totalReceived;
            this.lastPercent = lastPercent;
            this.progress = progress;
            this.queue = queue;
        }

        void advanceChunk(int index, long bytesInChunk) {
            synchronized (progressLock) {
                long prev = chunkHighWater[index];
                if (bytesInChunk > prev) {
                    chunkHighWater[index] = bytesInChunk;
                    long total = totalReceived.addAndGet(bytesInChunk - prev);
                    publishParallelProgress(total, apk.size, lastPercent, progress);
                }
            }
        }

        void markDone(int index) throws IOException {
            synchronized (stateLock) {
                if (firstError.get() instanceof InvalidApk) return;
                state.done[index] = 1;
                writeChunkState(chunksFile, chunksTmpFile, state);
            }
        }

        void fail(IOException error, ExecutorService executor) {
            firstError.compareAndSet(null, error);
            abort(executor);
        }

        void abort(ExecutorService executor) {
            cancelled.set(true);
            if (executor != null) executor.shutdownNow();
            abortConnections();
        }

        void abortConnections() {
            for (HttpURLConnection connection : activeConnections) {
                try {
                    connection.disconnect();
                } catch (RuntimeException ignored) {
                    // Best-effort abort to wake blocked reads.
                }
            }
        }
    }

    private static final class ChunkState {
        final long size;
        final long chunkSize;
        final int chunkCount;
        final String etag;
        final byte[] done;

        ChunkState(long size, long chunkSize, int chunkCount, String etag) {
            this(size, chunkSize, chunkCount, etag, new byte[chunkCount]);
        }

        ChunkState(long size, long chunkSize, int chunkCount, String etag, byte[] done) {
            this.size = size;
            this.chunkSize = chunkSize;
            this.chunkCount = chunkCount;
            this.etag = etag;
            this.done = done;
        }

        boolean matches(long expectedSize, long expectedChunkSize, int expectedChunkCount) {
            return size == expectedSize && chunkSize == expectedChunkSize && chunkCount == expectedChunkCount;
        }

        boolean hasCompleted() {
            for (byte flag : done) {
                if (flag == 1) return true;
            }
            return false;
        }
    }

    private static boolean hasCompletedChunks(File chunksFile, long expectedSize) {
        ChunkState state = readChunkState(chunksFile);
        return state != null && state.size == expectedSize && state.hasCompleted();
    }

    private static ChunkState readChunkState(File file) {
        if (!file.isFile()) return null;
        try (DataInputStream input = new DataInputStream(new FileInputStream(file))) {
            int magic = input.readInt();
            int version = input.readInt();
            long size = input.readLong();
            long chunkSize = input.readLong();
            int chunkCount = input.readInt();
            String rawEtag = input.readUTF();
            if (magic != CHUNK_STATE_MAGIC || version != CHUNK_STATE_VERSION
                    || size <= 0 || chunkSize <= 0 || chunkCount < 2) {
                return null;
            }
            long expectedCount = (size + chunkSize - 1) / chunkSize;
            if (expectedCount != chunkCount) return null;
            byte[] done = new byte[chunkCount];
            input.readFully(done);
            for (byte flag : done) {
                if (flag != 0 && flag != 1) return null;
            }
            return new ChunkState(size, chunkSize, chunkCount, strongEtag(rawEtag), done);
        } catch (IOException error) {
            return null;
        }
    }

    private static void writeChunkState(File target, File temp, ChunkState state) throws IOException {
        try (DataOutputStream output = new DataOutputStream(new FileOutputStream(temp, false))) {
            output.writeInt(CHUNK_STATE_MAGIC);
            output.writeInt(CHUNK_STATE_VERSION);
            output.writeLong(state.size);
            output.writeLong(state.chunkSize);
            output.writeInt(state.chunkCount);
            output.writeUTF(state.etag == null ? "" : state.etag);
            output.write(state.done);
            output.flush();
        }
        if (!temp.renameTo(target)) {
            target.delete();
            if (!temp.renameTo(target)) {
                deleteCachedApk(temp);
                throw new IOException("Cannot save chunk download state");
            }
        }
    }

    private static void transfer(Apk apk, File file, File etagFile, Progress progress, List<URL> urls)
            throws IOException {
        MessageDigest digest = apk.checksum == null ? null : apk.checksum.start(apk.size);
        byte[] buffer = new byte[64 * 1024];
        long offset = file.length();
        if (offset > apk.size) throw new InvalidApk("Cached APK exceeds the expected length");
        // ETags belong to one origin. A pinned hash validates bytes across download routes.
        boolean useEtag = urls.size() == 1;
        String validator = offset > 0 && useEtag ? readEtag(etagFile) : null;
        // Older release assets may lack a hash. Resume those only with a strong HTTP validator.
        if (offset > 0 && digest == null && validator == null) {
            if (!file.delete() && file.exists()) throw new IOException("Cannot restart unverified APK download");
            offset = 0;
        }
        if (offset > 0) progress.update(downloadPercent(offset, apk.size), offset);
        // Rebuild the hash from the saved prefix before appending any new bytes.
        if (offset > 0 && digest != null && !hashFile(file, offset, digest, buffer)) {
            throw new InvalidApk("Cached APK changed during download");
        }
        int reconnects = 0;
        int sourceIndex = 0;
        int returns = 0;
        // Bytes per second each route managed; the best one is where a download returns to.
        long[] rates = new long[urls.size()];
        RouteMeter meter = new RouteMeter();
        while ((offset = file.length()) < apk.size) {
            checkInterrupted();
            URL url = urls.get(sourceIndex);
            boolean hasFallback = sourceIndex < urls.size() - 1;
            int best = bestRoute(rates);
            meter.start(best >= 0 && best != sourceIndex ? rates[best] : 0);
            logRoute("APK route " + (sourceIndex + 1) + "/" + urls.size() + " from " + offset + ": " + url.getHost());
            HttpURLConnection connection = null;
            HttpResponse response = null;
            try {
                connection = connect(url);
                connection.setRequestProperty("Accept-Encoding", "identity");
                if (url.toString().startsWith(PLAYTV_ASSETS)) {
                    // Request the binary so GitHub can redirect directly to its release asset host.
                    connection.setRequestProperty("Accept", "application/octet-stream");
                }
                boolean requestRange = offset > 0 && (digest != null || validator != null);
                if (requestRange) {
                    connection.setRequestProperty("Range", "bytes=" + offset + "-");
                    if (validator != null) connection.setRequestProperty("If-Range", validator);
                }
                response = new HttpResponse(connection);
                int status = response.status();
                long end;
                boolean append = status == HttpURLConnection.HTTP_PARTIAL && requestRange;
                String etag = connection.getHeaderField("ETag");
                if (append) {
                    end = rangeEnd(connection.getHeaderField("Content-Range"), offset, apk.size);
                    if (end < 0) {
                        String message = "Unexpected APK Content-Range";
                        if (hasFallback) throw new GitHubUnavailable(message);
                        throw new InvalidApk(message);
                    }
                    if (validator != null && etag != null && !validator.equals(etag)) {
                        throw new InvalidApk("APK changed during download");
                    }
                } else if (status == HttpURLConnection.HTTP_OK) {
                    end = apk.size;
                } else if (status == HttpURLConnection.HTTP_CLIENT_TIMEOUT
                        || status == HttpURLConnection.HTTP_GATEWAY_TIMEOUT) {
                    throw new SocketTimeoutException("APK download HTTP " + status);
                } else if (hasFallback) {
                    throw new GitHubUnavailable("APK download HTTP " + status);
                } else {
                    throw githubHttpError("APK download", status);
                }
                String contentType = connection.getContentType();
                if (isHtml(contentType) || (contentType != null && contentType.contains("json"))) {
                    throw new GitHubUnavailable("Download returned a page or metadata instead of an APK");
                }

                try (InputStream input = response.takeBody()) {
                    if (!append && offset > 0 && digest != null) {
                        // Keep the saved bytes if the server ignores Range. The final hash verifies
                        // the saved prefix and the newly downloaded suffix together.
                        discardResponsePrefix(input, buffer, offset);
                        append = true;
                    }
                    try (FileOutputStream output = new FileOutputStream(file, append)) {
                        if (useEtag && (!append || validator == null)) {
                            validator = strongEtag(etag);
                            writeEtag(etagFile, validator);
                        }
                        if (!append && offset > 0) {
                            progress.update(0, 0);
                            offset = 0;
                        }
                        copyResponse(input, output, digest, buffer, offset, end, apk.size, progress, meter);
                    }
                }
                continue;
            } catch (IOException error) {
                checkInterrupted();
                if (!canUseMirror(error)) throw error;
                if (file.length() == apk.size) break;
                boolean delivered = meter.bytes > 0;
                rates[sourceIndex] = Math.max(rates[sourceIndex], meter.rate());
                best = bestRoute(rates);
                logRoute("APK route " + url.getHost() + " stopped after " + meter.bytes + " bytes at "
                        + meter.rate() + " B/s: " + error);
                if (error instanceof SlowRoute) {
                    // A clearly faster route worked earlier in this download: go back to it.
                    sourceIndex = best;
                    reconnects = 0;
                    continue;
                }
                // A route that was delivering bytes resumes where it stopped instead of being dropped for good.
                if (delivered) reconnects = 0;
                if (!(delivered && reconnects < MAX_RECONNECTS && isReconnectable(error))) {
                    if (hasFallback) {
                        // Moving to the next route is not a retry: the last route keeps its full reconnect budget.
                        sourceIndex++;
                        continue;
                    }
                    if (best >= 0 && best != sourceIndex && returns < MAX_RECONNECTS) {
                        // The later routes failed too; try again from the route that did best.
                        returns++;
                        sourceIndex = best;
                        continue;
                    }
                    if (reconnects >= MAX_RECONNECTS || !isReconnectable(error)) throw error;
                }
            } finally {
                if (response != null) response.close();
                if (connection != null) connection.disconnect();
            }
            progress.reconnecting(++reconnects, MAX_RECONNECTS);
            try {
                Thread.sleep(500L << (reconnects - 1));
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException();
            }
        }
        checkInterrupted();
        if (file.length() != apk.size || (digest == null ? !hasManifest(file)
                : !apk.cacheKey.equals(UpdatePackage.hex(digest.digest())))) {
            throw new InvalidApk("APK does not match the GitHub listing");
        }
    }

    /** Returns the exclusive end offset, or -1 when the response is incompatible with the saved bytes. */
    private static long rangeEnd(String contentRange, long offset, long size) {
        return rangeEndWithin(contentRange, offset, size, size);
    }

    /** Returns the exclusive end offset within {@code maxEndExclusive}, or -1 when incompatible. */
    private static long rangeEndWithin(String contentRange, long offset, long maxEndExclusive, long size) {
        Matcher range = CONTENT_RANGE.matcher(String.valueOf(contentRange));
        if (range.matches()) {
            try {
                long end = Long.parseLong(range.group(2));
                if (Long.parseLong(range.group(1)) == offset && end >= offset && end < maxEndExclusive
                        && Long.parseLong(range.group(3)) == size) {
                    return end + 1;
                }
            } catch (NumberFormatException ignored) {
                // Reject lengths outside the supported range.
            }
        }
        return -1;
    }

    private static String strongEtag(String value) {
        return value != null && value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")
                ? value : null;
    }

    private static String readEtag(File file) {
        try (DataInputStream input = new DataInputStream(new FileInputStream(file))) {
            return strongEtag(input.readUTF());
        } catch (IOException ignored) {
            // The file hash can validate a resumed download when no HTTP validator is available.
            return null;
        }
    }

    private static void writeEtag(File file, String etag) throws IOException {
        try (DataOutputStream output = new DataOutputStream(new FileOutputStream(file))) {
            output.writeUTF(etag == null ? "" : etag);
        }
    }

    private static void discardResponsePrefix(InputStream input, byte[] buffer, long remaining)
            throws IOException {
        while (remaining > 0) {
            checkInterrupted();
            int count = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
            if (count == -1) throw new EOFException("Incomplete APK response");
            remaining -= count;
        }
        checkInterrupted();
    }

    private static void copyResponse(InputStream input, FileOutputStream output, MessageDigest digest,
                                     byte[] buffer, long received, long end, long size, Progress progress)
            throws IOException {
        copyResponse(input, output, digest, buffer, received, end, size, progress, new RouteMeter());
    }

    private static void copyResponse(InputStream input, FileOutputStream output, MessageDigest digest,
                                     byte[] buffer, long received, long end, long size, Progress progress,
                                     RouteMeter meter) throws IOException {
        int lastPercent = -1;
        while (true) {
            checkInterrupted();
            int count = input.read(buffer);
            if (count == -1) {
                if (received != end) throw new EOFException("Incomplete APK response");
                return;
            }
            checkInterrupted();
            if (count > end - received) throw new InvalidApk("APK response exceeds the expected length");
            output.write(buffer, 0, count);
            if (digest != null) digest.update(buffer, 0, count);
            received += count;
            meter.add(count);
            // Reserve 100% for the verified APK and post updates only when the percentage changes.
            int percent = downloadPercent(received, size);
            if (percent != lastPercent) {
                lastPercent = percent;
                progress.update(percent, received);
            }
        }
    }

    /** The route with the highest measured rate, or -1 before any route has delivered. */
    static int bestRoute(long[] rates) {
        int best = -1;
        for (int i = 0; i < rates.length; i++) {
            if (rates[i] > 0 && (best < 0 || rates[i] > rates[best])) best = i;
        }
        return best;
    }

    /**
     * Measures one connection. When an earlier route in the same download was clearly faster, a connection that
     * stays below {@link #SLOW_ROUTE_BYTES_PER_SECOND} for {@link #SLOW_ROUTE_GRACE_NANOS} gives way to it.
     */
    private static final class RouteMeter {
        private long started;
        private long faster;
        long bytes;

        void start(long fasterRate) {
            started = System.nanoTime();
            faster = fasterRate;
            bytes = 0;
        }

        long rate() {
            long elapsed = System.nanoTime() - started;
            return elapsed <= 0 ? 0 : bytes * 1_000_000_000L / Math.max(elapsed, 1_000_000_000L);
        }

        void add(int count) throws SlowRoute {
            bytes += count;
            if (faster >= 2 * SLOW_ROUTE_BYTES_PER_SECOND && System.nanoTime() - started > SLOW_ROUTE_GRACE_NANOS
                    && rate() < SLOW_ROUTE_BYTES_PER_SECOND) {
                throw new SlowRoute("Route below " + SLOW_ROUTE_BYTES_PER_SECOND + " B/s");
            }
        }
    }

    private static final long SLOW_ROUTE_BYTES_PER_SECOND = 64 * 1024;
    private static final long SLOW_ROUTE_GRACE_NANOS = 12_000_000_000L;

    private static void logRoute(String message) {
        try {
            Log.i(TAG, message);
        } catch (RuntimeException unitTest) {
            // android.util.Log is not available to the JVM unit tests.
        }
    }

    private static int downloadPercent(long received, long size) {
        return (int) Math.min(99, received * 100 / size);
    }

    private static boolean hasManifest(File file) {
        try (ZipFile archive = new ZipFile(file)) {
            return archive.getEntry("AndroidManifest.xml") != null;
        } catch (IOException error) {
            return false;
        }
    }

    private static HttpURLConnection connect(URL url) throws IOException {
        HttpURLConnection connection = TvHttp.open(url);
        // A proxy that redirects elsewhere (to its home page, say) has failed; go to the next route instead.
        if (GitHubMirrors.isMirror(url.toString())) connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setConnectTimeout(12_000);
        connection.setReadTimeout(15_000);
        return connection;
    }

    private static boolean isPublicGitHubUrl(URL url) {
        String host = url.getHost().toLowerCase(Locale.ROOT);
        return "https".equals(url.getProtocol()) && url.getUserInfo() == null && url.getRef() == null
                && (url.getPort() == -1 || url.getPort() == 443)
                && ("api.github.com".equals(host) || "github.com".equals(host) || "raw.githubusercontent.com".equals(host));
    }

    private static boolean isHtml(String contentType) {
        return contentType != null && contentType.startsWith("text/html");
    }

    private static IOException githubHttpError(String request, int status) {
        String message = "GitHub " + request + " HTTP " + status;
        return status == 403 || status == 404 || status == 408 || status == 429 || status >= 500
                ? new GitHubUnavailable(message) : new IOException(message);
    }

    private static boolean canUseMirror(IOException error) {
        return isReconnectable(error) || error instanceof GitHubUnavailable
                || error instanceof UnknownHostException || error instanceof SSLException;
    }

    private static boolean isReconnectable(IOException error) {
        return error instanceof SocketTimeoutException || error instanceof SocketException
                || error instanceof EOFException || error instanceof ProtocolException;
    }

    private static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
    }

    interface Progress {
        void update(int percent, long received);

        default void reconnecting(int attempt, int maximum) {}
    }

    static final class Catalog {
        final List<Apk> apks;
        final long retryAt;

        Catalog(List<Apk> apks, long retryAt) {
            this.apks = apks;
            this.retryAt = retryAt;
        }
    }

    static final class CatalogRateLimit extends IOException {
        final long retryAt;

        CatalogRateLimit(long retryAt) {
            super("GitHub catalog rate limit reached");
            this.retryAt = retryAt;
        }
    }

    private static final class InvalidApk extends IOException {
        InvalidApk(String message) {
            super(message);
        }
    }

    /** A route far slower than one that already worked in this download. */
    private static final class SlowRoute extends GitHubUnavailable {
        SlowRoute(String message) {
            super(message);
        }
    }

    private static class GitHubUnavailable extends IOException {
        GitHubUnavailable(String message) {
            super(message);
        }
    }

    private enum Checksum {
        GIT_BLOB, SHA256;

        MessageDigest start(long size) throws IOException {
            try {
                MessageDigest digest = MessageDigest.getInstance(this == GIT_BLOB ? "SHA-1" : "SHA-256");
                if (this == GIT_BLOB) {
                    // Git blob IDs include a header with the type and length.
                    digest.update(("blob " + size + "\0").getBytes(UTF_8));
                }
                return digest;
            } catch (NoSuchAlgorithmException error) {
                throw new IOException(error);
            }
        }
    }

    static final class Apk {
        final String path;
        final String fileName;
        final long size;
        final String cacheKey;
        final URL downloadUrl;
        private final Checksum checksum;
        private final URL mirrorSource;

        Apk(String path, long size, String sha) {
            this(path, size, sha, null);
        }

        Apk(String path, long size, String sha, URL downloadUrl) {
            this(path, size, sha, downloadUrl, Checksum.GIT_BLOB);
        }

        private Apk(String path, long size, String cacheKey, URL downloadUrl, Checksum checksum) {
            this(path, size, cacheKey, downloadUrl, checksum, downloadUrl);
        }

        private Apk(String path, long size, String cacheKey, URL downloadUrl, Checksum checksum, URL mirrorSource) {
            this.path = path;
            this.fileName = path.substring(path.lastIndexOf('/') + 1);
            this.size = size;
            this.cacheKey = cacheKey;
            this.downloadUrl = downloadUrl;
            this.checksum = checksum;
            this.mirrorSource = mirrorSource;
        }
    }
}
