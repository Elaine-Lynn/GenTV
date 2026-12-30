package com.gentv.tv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The reviewed Gen Extensions catalogue from {@code GET /tv/extensions} and its screenshots.
 * The last good response is kept on disk so the page still lists real entries offline; there is no
 * built-in fallback list. Every call does network or disk work and must run off the main thread.
 */
final class ExtensionCatalog {
    static final int MAX_CATALOG = 256 * 1024;
    static final int MAX_IMAGE = 2 * 1024 * 1024;
    private static final long MAX_EXTENSION_APK_BYTES = 256L * 1024 * 1024;
    private static final long MAX_IMAGE_CACHE = 16L * 1024 * 1024;
    private static final Charset UTF8 = Charset.forName("UTF-8");

    static final class Shot {
        final String url, caption;
        enum Surface { HOME, APP, UNKNOWN }
        final Surface surface;

        Shot(String url, String caption, Surface surface) {
            this.url = url;
            this.caption = caption;
            this.surface = surface;
        }

        // Older published catalogues identify the surface in their bilingual captions only.
        static Surface surface(JSONObject shot) {
            String kind = shot.optString("surface");
            if ("home".equals(kind)) return Surface.HOME;
            if ("app".equals(kind)) return Surface.APP;
            String zh = shot.optString("caption"), en = shot.optString("captionEn");
            if (zh.startsWith("应用内") || en.startsWith("In the app")) return Surface.APP;
            if (zh.startsWith("桌面内容") || zh.startsWith("GenTV 首页")
                    || en.startsWith("On Home") || en.contains("GenTV Home")) return Surface.HOME;
            return Surface.UNKNOWN;
        }

        static int preferred(List<Shot> shots) {
            for (int i = 0; i < shots.size(); i++) if (shots.get(i).surface == Surface.HOME) return i;
            return 0;
        }
    }

    /** A community app's public GitHub repository; the counts are absent while the server could not read GitHub. */
    static final class Repository {
        final String url, fullName, description, license, pushedAt;
        final int stars, forks;
        final boolean detailed;

        Repository(String fullName, String description, String license, String pushedAt, int stars, int forks,
                   boolean detailed) {
            this.url = "https://github.com/" + fullName; this.fullName = fullName; this.description = description;
            this.license = license; this.pushedAt = pushedAt; this.stars = stars; this.forks = forks;
            this.detailed = detailed;
        }
    }

    /** The APK the TV may download for an entry, with the hash and signer it must match. */
    static final class Apk {
        final String url, fileName, versionName, publishedAt, sha256, certificate;
        final long size;
        /** 0 when the catalogue does not say, as in one saved by an earlier GenTV. */
        final int versionCode, minSdk;

        Apk(String url, String fileName, String versionName, int versionCode, int minSdk, String publishedAt, long size,
            String sha256, String certificate) {
            this.url = url; this.fileName = fileName; this.versionName = versionName; this.publishedAt = publishedAt;
            this.size = size; this.sha256 = sha256; this.certificate = certificate; this.versionCode = versionCode;
            this.minSdk = minSdk;
        }

        boolean supportsSdk(int deviceSdk) { return minSdk <= deviceSdk; }

        enum Check { VERIFIED, UNSUPPORTED_ANDROID, INVALID }

        /** The download's size and hash are already pinned. Older archive readers can return null
         *  for a newer SDK, so establish compatibility before asking for a signing certificate. */
        Check check(int deviceSdk, int manifestSdk, java.util.function.BooleanSupplier matchesCertificate) {
            if (!supportsSdk(deviceSdk) || manifestSdk > deviceSdk) return Check.UNSUPPORTED_ANDROID;
            return matchesCertificate.getAsBoolean() ? Check.VERIFIED : Check.INVALID;
        }
    }

    /** How the catalogue presents an entry. Every part is optional and the TV has no text or art of its own for it. */
    static final class Presentation {
        static final Presentation NONE = new Presentation("", "", "", "", "");
        /** A headline and intro for the preview, a requirement to show until installation, a notice to always show. */
        final String category, headline, intro, requirement, notice;

        Presentation(String category, String headline, String intro, String requirement, String notice) {
            this.category = category; this.headline = headline; this.intro = intro;
            this.requirement = requirement; this.notice = notice;
        }
    }

    static final class Entry {
        final String id, packageName, name, summary, description, author, versionName, iconUrl;
        final Presentation presentation;
        final boolean official;
        final List<String> tags;
        /** What the app shows on Home while its icon is focused, as short phrases; may be empty. */
        final List<String> homeShows;
        final List<Shot> screenshots;
        final Repository repository;
        final Apk apk;

        Entry(String id, String packageName, boolean official, String name, String summary, String description,
              String author, String versionName, String iconUrl, List<String> tags, List<String> homeShows,
              List<Shot> screenshots, Repository repository, Apk apk, Presentation presentation) {
            this.presentation = presentation;
            this.id = id; this.packageName = packageName; this.official = official; this.name = name;
            this.summary = summary; this.description = description; this.author = author;
            this.versionName = versionName; this.iconUrl = iconUrl; this.tags = tags; this.homeShows = homeShows;
            this.screenshots = screenshots; this.repository = repository; this.apk = apk;
        }
    }

    private static final java.util.regex.Pattern REPOSITORY =
            java.util.regex.Pattern.compile("[A-Za-z0-9][A-Za-z0-9-]{0,38}/[A-Za-z0-9._-]{1,100}");
    private static final java.util.regex.Pattern SHA256 = java.util.regex.Pattern.compile("[0-9a-f]{64}");
    private static final java.util.regex.Pattern HOST_VERSION = java.util.regex.Pattern.compile(
            "(0|[1-9][0-9]{0,5})\\.(0|[1-9][0-9]{0,5})\\.(0|[1-9][0-9]{0,5})");

    private final File cacheFile, imageDirectory;
    private final String base;
    private final boolean chinese;
    private final PageConnections requests = new PageConnections(TvCloud::open);

    void close() { requests.close(); }

    ExtensionCatalog(Context context, boolean chinese) {
        Context app = context.getApplicationContext();
        cacheFile = new File(app.getFilesDir(), "gen-extensions.json");
        imageDirectory = new File(app.getCacheDir(), "gen-extensions");
        base = TvCloud.BASE;
        this.chinese = chinese;
    }

    /** The catalogue saved by the last successful refresh, or null when there is none. */
    List<Entry> saved() {
        try {
            byte[] bytes = new AtomicFile(cacheFile).readFully();
            if (bytes.length == 0 || bytes.length > MAX_CATALOG) return null;
            return parse(new String(bytes, UTF8), base, chinese);
        } catch (Exception absent) {
            return null;
        }
    }

    /** Fetches the current catalogue and saves it for offline use. */
    List<Entry> refresh(NewBadges.Catalog badges) throws Exception {
        long request = badges.beginRequest();
        try {
            byte[] bytes = fetch(requests, base);
            JSONArray array = catalogItems(bytes);
            List<Entry> entries = parse(array, base, chinese, BuildConfig.VERSION_NAME);
            Set<String> ids = ids(array);
            write(new AtomicFile(cacheFile), bytes);
            badges.pageLoaded(request, ids);
            return entries;
        } catch (Exception unavailable) {
            badges.failed(request);
            throw unavailable;
        }
    }

    static Set<String> fetchIds() throws Exception {
        return ids(catalogItems(fetch(new PageConnections(TvCloud::open), TvCloud.BASE)));
    }

    private static JSONArray catalogItems(byte[] bytes) throws Exception {
        return new JSONObject(new String(bytes, UTF8)).getJSONArray("extensions");
    }

    static Set<String> ids(JSONArray array) throws IOException {
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            Object id = item == null ? null : item.opt("id");
            if (id instanceof String && !((String) id).isEmpty()) ids.add((String) id);
        }
        if (array.length() > 0 && ids.isEmpty()) throw new IOException("No valid extension IDs");
        return ids;
    }

    private static byte[] fetch(PageConnections requests, String base) throws Exception {
        if (!TvCloud.enabled()) throw new IOException("GenTV API is not configured");
        HttpURLConnection c = requests.open(base + "extensions");
        c.setRequestProperty("Accept-Encoding", "identity");
        try (HttpResponse response = new HttpResponse(c)) {
            int status = response.status();
            if (status != 200) throw new IOException("Extensions HTTP " + status);
            return TvCloud.read(response.takeBody(), MAX_CATALOG);
        } finally { requests.release(c); }
    }

    static List<Entry> parse(String json, String base, boolean chinese) throws Exception {
        return parse(json, base, chinese, BuildConfig.VERSION_NAME);
    }

    /** Both network responses and saved catalogues must respect the installed host version. */
    static List<Entry> parse(String json, String base, boolean chinese, String hostVersion) throws Exception {
        return parse(new JSONObject(json).getJSONArray("extensions"), base, chinese, hostVersion);
    }

    private static List<Entry> parse(JSONArray array, String base, boolean chinese, String hostVersion) {
        List<Entry> entries = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < array.length() && entries.size() < 100; i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null || !supportsHost(item, hostVersion)) continue;
            String id = item.optString("id", ""), pkg = item.optString("package", "");
            String source = item.optString("source", "");
            if (id.isEmpty() || pkg.isEmpty() || !seen.add(pkg)
                    || !("official".equals(source) || "community".equals(source))) continue;
            List<Shot> shots = new ArrayList<>();
            JSONArray rawShots = item.optJSONArray("screenshots");
            for (int s = 0; rawShots != null && s < rawShots.length() && shots.size() < 6; s++) {
                JSONObject shot = rawShots.optJSONObject(s);
                if (shot == null || !allowedImage(shot.optString("url", ""), base)) continue;
                shots.add(new Shot(shot.optString("url"), text(shot, "caption", chinese, 80), Shot.surface(shot)));
            }
            String name = text(item, "name", chinese, 40);
            if (name.isEmpty() || shots.isEmpty()) continue;
            List<String> tags = new ArrayList<>();
            JSONArray rawTags = item.optJSONArray(chinese ? "tags" : "tagsEn");
            if (rawTags == null) rawTags = item.optJSONArray("tags");
            for (int t = 0; rawTags != null && t < rawTags.length() && tags.size() < 6; t++) {
                String tag = rawTags.optString(t, "").trim();
                if (!tag.isEmpty() && tag.length() <= 24) tags.add(tag);
            }
            List<String> shows = phrases(item, "homeShows", chinese, 3, 24);
            String version = item.optString("versionName", "");
            String iconUrl = item.optString("icon", "");
            if (!allowedImage(iconUrl, base)) iconUrl = "";
            Repository repository = repository(item.optJSONObject("repository"));
            Apk apk = apk(item.optJSONObject("apk"), base, repository);
            if (apk != null && !apk.versionName.isEmpty()) version = apk.versionName;
            entries.add(new Entry(id, pkg, "official".equals(source), name,
                    text(item, "summary", chinese, 120), text(item, "description", chinese, 600),
                    text(item, "author", chinese, 60), version.length() > 32 ? "" : version, iconUrl,
                    Collections.unmodifiableList(tags), shows, Collections.unmodifiableList(shots), repository, apk,
                    new Presentation(item.optString("category", ""), text(item, "headline", chinese, 40),
                            text(item, "intro", chinese, 120), text(item, "requirement", chinese, 80),
                            text(item, "notice", chinese, 80))));
        }
        return entries;
    }

    private static boolean supportsHost(JSONObject item, String hostVersion) {
        if (!item.has("minHostVersion")) return true;
        Object minimum = item.opt("minHostVersion");
        int[] required = version(minimum instanceof String ? (String) minimum : null);
        int[] current = version(hostVersion);
        if (required == null || current == null) return false;
        for (int i = 0; i < required.length; i++) {
            if (current[i] != required[i]) return current[i] > required[i];
        }
        return true;
    }

    private static int[] version(String value) {
        if (value == null) return null;
        java.util.regex.Matcher match = HOST_VERSION.matcher(value);
        if (!match.matches()) return null;
        return new int[]{Integer.parseInt(match.group(1)), Integer.parseInt(match.group(2)),
                Integer.parseInt(match.group(3))};
    }

    /** A list of short phrases in the TV's language (falling back to the primary one), longer ones left out. */
    private static List<String> phrases(JSONObject item, String key, boolean chinese, int max, int limit) {
        // Other languages take only the English phrases: without them the card falls back to its summary, which has
        // an English version, rather than showing Chinese phrases.
        JSONArray raw = item.optJSONArray(chinese ? key : key + "En");
        List<String> result = new ArrayList<>();
        for (int i = 0; raw != null && i < raw.length() && result.size() < max; i++) {
            String value = raw.optString(i, "").trim();
            if (!value.isEmpty() && value.length() <= limit) result.add(value);
        }
        return Collections.unmodifiableList(result);
    }

    static Repository repository(JSONObject raw) {
        if (raw == null) return null;
        String fullName = raw.optString("fullName", "");
        if (!REPOSITORY.matcher(fullName).matches() || !("https://github.com/" + fullName).equals(raw.optString("url"))) {
            return null;
        }
        boolean detailed = raw.has("stars");
        return new Repository(fullName, clip(raw.optString("description", ""), 200), clip(raw.optString("license", ""), 40),
                clip(raw.optString("pushedAt", ""), 32), Math.max(0, raw.optInt("stars", 0)),
                Math.max(0, raw.optInt("forks", 0)), detailed);
    }

    /**
     * Only two download places are accepted: a single file under {@code <API>/releases/}, or a release asset of the
     * entry's own GitHub repository. Either way the hash and signing certificate are pinned by the catalogue.
     */
    static Apk apk(JSONObject raw, String base, Repository repository) {
        if (raw == null) return null;
        String url = raw.optString("url", ""), sha = raw.optString("sha256", "");
        String certificate = raw.optString("signingCertificateSha256", "");
        long size = raw.optLong("size", 0);
        if (!SHA256.matcher(sha).matches() || !SHA256.matcher(certificate).matches()
                || size <= 0 || size > MAX_EXTENSION_APK_BYTES) return null;
        if (!allowedApk(url, base, repository)) return null;
        String fileName = clip(raw.optString("fileName", ""), 120);
        if (fileName.isEmpty()) fileName = url.substring(url.lastIndexOf('/') + 1);
        Object minimum = raw.opt("minSdk");
        int sdk = minimum instanceof Integer ? (Integer) minimum : 0;
        return new Apk(url, fileName, clip(raw.optString("versionName", ""), 32),
                Math.max(0, raw.optInt("versionCode", 0)), sdk >= 1 && sdk <= 10000 ? sdk : 0,
                clip(raw.optString("publishedAt", ""), 32), size, sha, certificate);
    }

    static boolean allowedApk(String value, String base, Repository repository) {
        try {
            URI uri = new URI(value);
            if (value.length() > 1024 || !"https".equals(uri.getScheme()) || uri.getUserInfo() != null
                    || uri.getRawQuery() != null || uri.getFragment() != null || uri.getPath() == null) return false;
            String path = uri.getPath();
            if (repository != null && "github.com".equalsIgnoreCase(uri.getHost()) && uri.getPort() == -1) {
                String prefix = "/" + repository.fullName + "/releases/download/";
                if (!path.startsWith(prefix)) return false;
                String rest = path.substring(prefix.length());
                return rest.matches("[A-Za-z0-9._+-]{1,64}/[A-Za-z0-9._+-]{1,120}\\.apk") && !rest.contains("..");
            }
            URI root = new URI(base);
            if (base.isEmpty() || !root.getHost().equalsIgnoreCase(uri.getHost()) || root.getPort() != uri.getPort()) {
                return false;
            }
            String prefix = root.getPath() + "releases/";
            return path.startsWith(prefix) && path.substring(prefix.length()).matches("[a-z0-9][a-z0-9._-]{0,94}\\.apk");
        } catch (Exception invalid) {
            return false;
        }
    }

    private static String clip(String value, int limit) {
        value = value.trim();
        return value.length() > limit ? value.substring(0, limit) : value;
    }

    private static String text(JSONObject item, String key, boolean chinese, int limit) {
        String value = chinese ? "" : item.optString(key + "En", "");
        if (value.trim().isEmpty()) value = item.optString(key, "");
        value = value.trim();
        return value.length() > limit ? value.substring(0, limit) : value;
    }

    /** Screenshots must be single files directly under {@code <API>/extensions/}, optionally versioned. */
    static boolean allowedImage(String value, String base) {
        try {
            URI uri = new URI(value), root = new URI(base);
            if (base.isEmpty() || value.length() > 1024 || !"https".equals(uri.getScheme())
                    || uri.getUserInfo() != null || uri.getFragment() != null
                    || !root.getHost().equalsIgnoreCase(uri.getHost()) || root.getPort() != uri.getPort()) return false;
            String query = uri.getRawQuery();
            if (query != null && !query.matches("v=[0-9a-f]{8,64}")) return false;
            String prefix = root.getPath() + "extensions/", path = uri.getPath();
            if (path == null || !path.startsWith(prefix)) return false;
            return path.substring(prefix.length()).matches("[a-z0-9][a-z0-9._-]{0,94}\\.(?:jpg|jpeg|png|webp)");
        } catch (Exception invalid) {
            return false;
        }
    }

    /** A screenshot decoded to roughly {@code width} pixels wide, from the disk cache when present. */
    Bitmap screenshot(String url, int width) throws Exception {
        return decodeBitmap(url, width, Bitmap.Config.RGB_565);
    }

    /** An extension cover or icon decoded with alpha preserved, from the disk cache when present. */
    Bitmap icon(String url, int width) throws Exception {
        return decodeBitmap(url, width, Bitmap.Config.ARGB_8888);
    }

    private Bitmap decodeBitmap(String url, int width, Bitmap.Config config) throws Exception {
        if (!allowedImage(url, base)) throw new IOException("Unexpected screenshot URL");
        File file = image(url);
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), options);
        if (options.outWidth <= 0 || options.outHeight <= 0 || options.outWidth > 8192 || options.outHeight > 8192) {
            file.delete();
            throw new IOException("Invalid screenshot");
        }
        int sample = 1;
        while (options.outWidth / (sample * 2) >= Math.max(1, width)) sample *= 2;
        options.inJustDecodeBounds = false;
        options.inSampleSize = sample;
        options.inPreferredConfig = config;
        Bitmap bitmap = BitmapFactory.decodeFile(file.getPath(), options);
        if (bitmap == null) throw new IOException("Undecodable screenshot");
        return bitmap;
    }

    private File image(String url) throws Exception {
        imageDirectory.mkdirs();
        String hash = UpdatePackage.hex(MessageDigest.getInstance("SHA-256").digest(url.getBytes(UTF8)));
        File file = new File(imageDirectory, hash + ".image");
        if (file.isFile() && file.length() > 0 && file.length() <= MAX_IMAGE) {
            file.setLastModified(System.currentTimeMillis());
            return file;
        }
        HttpURLConnection c = requests.open(url);
        c.setRequestProperty("Accept-Encoding", "identity");
        byte[] data;
        try (HttpResponse response = new HttpResponse(c)) {
            int status = response.status();
            if (status != 200) throw new IOException("Screenshot HTTP " + status);
            if (CompatApi.contentLength(c) > MAX_IMAGE) throw new IOException("Screenshot too large");
            data = TvCloud.read(response.takeBody(), MAX_IMAGE);
            long expected = CompatApi.contentLength(c);
            if (expected >= 0 && expected != data.length) throw new IOException("Incomplete screenshot");
        } finally { requests.release(c); }
        File[] files = imageDirectory.listFiles((dir, name) -> name.endsWith(".image"));
        if (files != null) {
            java.util.Arrays.sort(files, java.util.Comparator.comparingLong(File::lastModified));
            long size = data.length;
            for (File cached : files) size += cached.length();
            for (File cached : files) if (size > MAX_IMAGE_CACHE) {
                long length = cached.length();
                if (cached.delete()) size -= length;
            }
        }
        write(new AtomicFile(file), data);
        return file;
    }

    private static void write(AtomicFile target, byte[] bytes) throws IOException {
        FileOutputStream stream = target.startWrite();
        try { stream.write(bytes); target.finishWrite(stream); }
        catch (IOException error) { target.failWrite(stream); throw error; }
    }
}
