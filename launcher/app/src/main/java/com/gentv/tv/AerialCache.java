package com.gentv.tv;

import android.content.Context;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Two screensaver slots. Completed films and resumable transfers share the online video budget. */
class AerialCache {
    static final int MAX_VIDEOS = 2;
    static final long LIMIT = 480L * 1024 * 1024;
    static final long MAX_VIDEO_BYTES = 256L * 1024 * 1024 - 1024;
    static final long RESERVE_BYTES = 64L * 1024 * 1024;
    private static final long PART_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000;
    private static final Object LOCK = new Object();
    static final Object PLAYER_LOCK = new Object();
    private static final Map<File, Integer> PLAYING = new HashMap<>();
    private static final Pattern RANGE = Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)");
    private static final class Resume {
        final String validator;
        final long expected;
        Resume(String validator, long expected) { this.validator = validator; this.expected = expected; }
    }

    /** Damaged/old metadata starts a fresh transfer; do not index split fields from disk. */
    private Resume resume(File metadata) throws IOException {
        if (!metadata.isFile() || metadata.length() > 1024) return new Resume("", -1);
        String saved = new String(Files.readAllBytes(metadata.toPath()), Charset.forName("UTF-8"));
        int newline = saved.indexOf('\n');
        if (newline <= 0 || newline != saved.lastIndexOf('\n')) return new Resume("", -1);
        String validator = saved.substring(0, newline);
        try {
            long expected = Long.parseLong(saved.substring(newline + 1));
            if (strong(validator) && expected > 0 && expected <= MAX_VIDEO_BYTES && expected <= limit)
                return new Resume(validator, expected);
        } catch (NumberFormatException ignored) { }
        return new Resume("", -1);
    }
    private final File directory;
    private final Context app;
    private final long limit;
    private volatile HttpURLConnection connection;

    AerialCache(Context context) { this(context, LIMIT); }
    AerialCache(Context context, long limit) {
        this.app = context.getApplicationContext();
        this.directory = new File(app.getFilesDir(), "aerial-cache");
        this.limit = limit;
    }
    AerialCache(File directory) { this(directory, LIMIT); }
    AerialCache(File directory, long limit) { this.app = null; this.directory = directory; this.limit = limit; }

    private File file(String url, String suffix) throws IOException {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(url.getBytes(Charset.forName("UTF-8")));
            StringBuilder name = new StringBuilder();
            for (byte b : hash) name.append(String.format(Locale.ROOT, "%02x", b & 255));
            return new File(directory, name + suffix);
        } catch (java.security.NoSuchAlgorithmException e) { throw new IOException(e); }
    }
    File cached(String url) {
        try { File f = file(url, ".mov"); return f.isFile() && f.length() > 0 ? f : null; }
        catch (IOException e) { return null; }
    }
    /** A short lock, separate from network I/O, protects the file until the decoder is released. */
    File pin(String url) {
        synchronized (PLAYER_LOCK) {
            File file = cached(url);
            if (file != null) {
                PLAYING.put(file, PLAYING.getOrDefault(file, 0) + 1);
                file.setLastModified(System.currentTimeMillis());
            }
            return file;
        }
    }
    void unpin(File file) {
        if (file == null) return;
        synchronized (PLAYER_LOCK) {
            int count = PLAYING.getOrDefault(file, 0);
            if (count <= 1) {
                PLAYING.remove(file);
                if (app != null) WallpaperVideoCache.schedule(app);
            }
            else PLAYING.put(file, count - 1);
        }
    }
    boolean partial(String url) {
        try { return file(url, ".part").isFile(); } catch (IOException e) { return false; }
    }
    int count() {
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".mov"));
        return files == null ? 0 : files.length;
    }
    private long used() {
        long bytes = 0;
        File[] files = directory.listFiles();
        if (files != null) for (File f : files) bytes += f.length();
        return bytes;
    }
    private File[] oldest(String suffix) {
        File[] files = directory.listFiles((dir, name) -> name.endsWith(suffix));
        if (files == null) return new File[0];
        Arrays.sort(files, Comparator.comparingLong(File::lastModified).thenComparing(File::getName));
        return files;
    }
    static boolean pinned(File file) {
        synchronized (PLAYER_LOCK) { return PLAYING.containsKey(file); }
    }

    boolean remove(File file) throws IOException {
        synchronized (PLAYER_LOCK) {
            if (PLAYING.containsKey(file)) return false;
            if (file.exists() && !file.delete()) throw new IOException("Cannot trim screensaver cache");
            return true;
        }
    }
    private void discardPart(File part) throws IOException {
        remove(part);
        remove(new File(directory, part.getName().replace(".part", ".etag")));
    }
    /** Upgrade cleanup also runs without entering the screensaver. Keep only one resumable partial. */
    void trim() throws IOException {
        synchronized (LOCK) {
            if (app != null) UserWallpaper.cleanAbandonedStages(app.getFilesDir());
            File[] parts = oldest(".part");
            File keep = null;
            for (int i = parts.length - 1; i >= 0; i--) {
                File part = parts[i];
                File complete = new File(directory, part.getName().replace(".part", ".mov"));
                File metadata = new File(directory, part.getName().replace(".part", ".etag"));
                Resume saved = resume(metadata);
                if (keep == null && !complete.isFile() && saved.expected > 0 && part.length() <= saved.expected
                        && System.currentTimeMillis() - part.lastModified() <= PART_MAX_AGE_MS) keep = part;
                else discardPart(part);
            }
            for (File metadata : oldest(".etag")) {
                if (!new File(directory, metadata.getName().replace(".etag", ".part")).isFile()) remove(metadata);
            }
            for (File film : oldest(".mov")) {
                if (film.length() == 0 || film.length() > MAX_VIDEO_BYTES) remove(film);
            }
            // A partial occupies a video slot too: it must not become a third completed film.
            if (!makeRoom(0, keep != null && keep.isFile() ? 1 : 0, false) && keep != null) discardPart(keep);
        }
    }
    private boolean makeRoom(long extra, int slots, boolean reserving) throws IOException {
        File[] films = oldest(".mov");
        return WallpaperVideoCache.makeRoom(app, this, films, limit - used() - extra,
                Math.max(0, films.length + slots - MAX_VIDEOS), reserving);
    }
    void cancel() { ConnectionAbort.abort(connection); }
    void clear() throws IOException {
        synchronized (LOCK) {
            File[] files = directory.listFiles();
            if (files != null) for (File f : files) remove(f);
        }
    }

    /** Returns null when budget/free space prevents another film. Caller keeps local playback. */
    File download(String url, BooleanSupplier cancelled) throws IOException {
        try { return downloadChecked(url, cancelled); }
        catch (RuntimeException failure) {
            // Old vendor HTTP/file implementations can throw unchecked exceptions, including bounds failures.
            throw new IOException("Screensaver video transfer failed", failure);
        }
    }

    private File downloadChecked(String url, BooleanSupplier cancelled) throws IOException {
        synchronized (LOCK) {
            if (cancelled.getAsBoolean()) throw new InterruptedIOException();
            trim();
            File hit = cached(url);
            if (hit != null) {
                hit.setLastModified(System.currentTimeMillis());
                return hit;
            }
            if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Cache unavailable");
            File part = file(url, ".part"), metadata = file(url, ".etag");
            // There is a single active transfer. Never leave another URL's resumable copy behind.
            for (File other : oldest(".part")) if (!other.equals(part)) discardPart(other);
            Resume saved = resume(metadata);
            String validator = saved.validator;
            long expected = saved.expected;
            long offset = part.length();
            // A process may stop after writing the last byte but before renaming the file.
            if (offset > 0 && offset == expected && used() <= limit) {
                File result = file(url, ".mov");
                Files.move(part.toPath(), result.toPath(), StandardCopyOption.ATOMIC_MOVE);
                Files.deleteIfExists(metadata.toPath());
                return result;
            }
            // Without a strong validator, never splice potentially different representations.
            if (offset > 0 && !strong(validator)) {
                Files.deleteIfExists(part.toPath()); offset = 0;
            }
            if (directory.getUsableSpace() < RESERVE_BYTES) return null;
            HttpURLConnection c = open(url);
            connection = c;
            try (HttpResponse response = new HttpResponse(c)) {
                c.setRequestProperty("Accept-Encoding", "identity");
                if (offset > 0) {
                    c.setRequestProperty("Range", "bytes=" + offset + "-");
                    c.setRequestProperty("If-Range", validator);
                }
                int status = response.status();
                long total;
                if (status == 206 && offset > 0) {
                    Matcher m = RANGE.matcher(String.valueOf(c.getHeaderField("Content-Range")));
                    if (!m.matches()) throw new IOException("Invalid Content-Range");
                    try {
                        total = Long.parseLong(m.group(3));
                        if (Long.parseLong(m.group(1)) != offset || Long.parseLong(m.group(2)) != total - 1
                                || total <= offset || expected > 0 && total != expected) throw new IOException("Unexpected range");
                    } catch (NumberFormatException e) { throw new IOException(e); }
                    String etag = c.getHeaderField("ETag");
                    if (etag != null && !validator.equals(etag)) throw new IOException("Changed representation");
                } else if (status == 200) {
                    offset = 0;
                    Files.deleteIfExists(part.toPath());
                    Files.deleteIfExists(metadata.toPath());
                    total = CompatApi.contentLength(c);
                } else if (status == 416) {
                    Files.deleteIfExists(part.toPath()); Files.deleteIfExists(metadata.toPath());
                    throw new IOException("Stale partial transfer");
                } else throw new IOException("Video HTTP " + status);
                // Known length lets us reject oversized videos before consuming the body.
                if (total <= 0 || total > MAX_VIDEO_BYTES || total > limit) {
                    Files.deleteIfExists(part.toPath()); Files.deleteIfExists(metadata.toPath());
                    return null;
                }
                if (total - offset > directory.getUsableSpace() - RESERVE_BYTES) return null;
                String etag = c.getHeaderField("ETag");
                byte[] meta = strong(etag) ? (etag + "\n" + total).getBytes(Charset.forName("UTF-8")) : new byte[0];
                // Check metadata before writing it, so even partial transfers stay within budget.
                long extra = total + meta.length - part.length() - metadata.length();
                if (total + meta.length > limit || !makeRoom(extra, 1, true)) {
                    Files.deleteIfExists(part.toPath()); Files.deleteIfExists(metadata.toPath());
                    return null;
                }
                if (meta.length > 0) Files.write(metadata.toPath(), meta);
                try (InputStream in = response.takeBody(); FileOutputStream out = new FileOutputStream(part, offset > 0)) {
                    byte[] buffer = new byte[64 * 1024]; int n;
                    long received = offset;
                    while (true) {
                        if (cancelled.getAsBoolean()) throw new InterruptedIOException();
                        n = in.read(buffer); if (n == -1) break;
                        if (received + n > total) throw new IOException("Video exceeds declared length");
                        if (n > directory.getUsableSpace() - RESERVE_BYTES) throw new IOException("Low disk space");
                        out.write(buffer, 0, n); received += n;
                    }
                    if (received != total) throw new IOException("Incomplete video");
                    out.getFD().sync();
                }
                if (cancelled.getAsBoolean()) throw new InterruptedIOException();
                File result = file(url, ".mov");
                Files.move(part.toPath(), result.toPath(), StandardCopyOption.ATOMIC_MOVE);
                Files.deleteIfExists(metadata.toPath());
                return result;
            } finally { c.disconnect(); connection = null; }
        }
    }
    private static boolean strong(String etag) {
        return etag != null && etag.length() >= 2 && etag.startsWith("\"") && etag.endsWith("\"");
    }
    // Production catalogue already restricts addresses to Apple's HTTPS host. Kept overridable for HTTP fixtures.
    HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000); c.setReadTimeout(10000);
        return c;
    }
}
