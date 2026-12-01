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
    private static final long MAX_IMAGE_CACHE = 16L * 1024 * 1024;
    private static final Charset UTF8 = Charset.forName("UTF-8");

    static final class Shot {
        final String url, caption;
        Shot(String url, String caption) { this.url = url; this.caption = caption; }
    }

    static final class Entry {
        final String id, packageName, name, summary, description, author, versionName;
        final boolean official;
        final List<String> tags;
        final List<Shot> screenshots;

        Entry(String id, String packageName, boolean official, String name, String summary, String description,
              String author, String versionName, List<String> tags, List<Shot> screenshots) {
            this.id = id; this.packageName = packageName; this.official = official; this.name = name;
            this.summary = summary; this.description = description; this.author = author;
            this.versionName = versionName; this.tags = tags; this.screenshots = screenshots;
        }
    }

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
    List<Entry> refresh() throws Exception {
        if (!TvCloud.enabled()) throw new IOException("GenTV API is not configured");
        HttpURLConnection c = requests.open(base + "extensions");
        c.setRequestProperty("Accept-Encoding", "identity");
        byte[] bytes;
        try {
            if (c.getResponseCode() != 200) throw new IOException("Extensions HTTP " + c.getResponseCode());
            bytes = TvCloud.read(c.getInputStream(), MAX_CATALOG);
        } finally { requests.release(c); }
        List<Entry> entries = parse(new String(bytes, UTF8), base, chinese);
        write(new AtomicFile(cacheFile), bytes);
        return entries;
    }

    static List<Entry> parse(String json, String base, boolean chinese) throws Exception {
        JSONArray array = new JSONObject(json).getJSONArray("extensions");
        List<Entry> entries = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < array.length() && entries.size() < 100; i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            String id = item.optString("id", ""), pkg = item.optString("package", "");
            String source = item.optString("source", "");
            if (id.isEmpty() || pkg.isEmpty() || !seen.add(pkg)
                    || !("official".equals(source) || "community".equals(source))) continue;
            List<Shot> shots = new ArrayList<>();
            JSONArray rawShots = item.optJSONArray("screenshots");
            for (int s = 0; rawShots != null && s < rawShots.length() && shots.size() < 6; s++) {
                JSONObject shot = rawShots.optJSONObject(s);
                if (shot == null || !allowedImage(shot.optString("url", ""), base)) continue;
                shots.add(new Shot(shot.optString("url"), text(shot, "caption", chinese, 80)));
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
            String version = item.optString("versionName", "");
            entries.add(new Entry(id, pkg, "official".equals(source), name,
                    text(item, "summary", chinese, 120), text(item, "description", chinese, 600),
                    text(item, "author", chinese, 60), version.length() > 32 ? "" : version,
                    Collections.unmodifiableList(tags), Collections.unmodifiableList(shots)));
        }
        return entries;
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
        options.inPreferredConfig = Bitmap.Config.RGB_565;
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
        try {
            if (c.getResponseCode() != 200) throw new IOException("Screenshot HTTP " + c.getResponseCode());
            if (CompatApi.contentLength(c) > MAX_IMAGE) throw new IOException("Screenshot too large");
            data = TvCloud.read(c.getInputStream(), MAX_IMAGE);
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
