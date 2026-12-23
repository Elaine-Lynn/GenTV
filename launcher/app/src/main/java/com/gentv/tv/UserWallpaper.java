package com.gentv.tv;

import android.content.Context;
import android.content.ContentResolver;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.provider.MediaStore;
import android.util.Log;

import java.io.File;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.Closeable;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/** User-picked wallpapers live in private storage; the two original filenames remain readable. */
final class UserWallpaper {
    static final String IMAGE_ID = "user_image";
    static final String VIDEO_ID = "user_video";
    private static final Object COVER_LOCK = new Object();
    private static long coverRevision;
    private static final ScheduledThreadPoolExecutor COVER_TIMER = new ScheduledThreadPoolExecutor(1);
    private static final AtomicBoolean CLEANED_STAGING = new AtomicBoolean();
    private static final PageWorker PREVIEWS = PageWorker.bounded(2);
    private static final PageWorker INPUT_CLOSES = PageWorker.bounded(4);
    private static final Executor TEMP_CLEANUP =
            Executors.newSingleThreadExecutor(PageWorker.daemonThreads("gentv-wallpaper-cleanup"));
    private static final long PREVIEW_TIMEOUT_MS = 8_000;
    private static final long IMAGE_LIMIT = 20L * 1024 * 1024;
    private static final long VIDEO_LIMIT = 100L * 1024 * 1024;
    private static final int HEADER_LIMIT = 512;
    private static final int FTYP = 0x66747970;
    private static final int FREE = 0x66726565;
    private static final int SKIP = 0x736b6970;
    private static final int WIDE = 0x77696465;

    private record IsoBox(int type, int header, long size) {
        long length(long remaining) { return size == 0 ? remaining : size; }
        boolean padding() { return type == FREE || type == SKIP || type == WIDE; }
    }

    enum ImportError { READ, IMAGE_SIZE, VIDEO_SIZE, FORMAT }

    static final class ImportFailure extends IOException {
        final ImportError reason;

        ImportFailure(ImportError reason, String message, Throwable cause) {
            super(message, cause);
            this.reason = reason;
        }
    }

    private UserWallpaper() { }

    static boolean isImage(String id) { return IMAGE_ID.equals(id) || valid(id, IMAGE_ID); }
    static boolean isVideo(String id) { return VIDEO_ID.equals(id) || valid(id, VIDEO_ID); }

    private static boolean valid(String id, String prefix) {
        return id != null && id.matches(prefix + "_[0-9a-f]{32}");
    }

    private static File directory(File filesDir) { return new File(filesDir, "user_wallpapers"); }
    static File image(Context context) { return image(context, IMAGE_ID); }
    static File video(Context context) { return video(context, VIDEO_ID); }
    static File videoPreview(Context context) { return videoPreview(context, VIDEO_ID); }

    static File image(Context context, String id) {
        if (IMAGE_ID.equals(id)) return new File(context.getFilesDir(), "user_wallpaper.image");
        if (!isImage(id)) throw new IllegalArgumentException("Invalid image wallpaper ID");
        return new File(directory(context.getFilesDir()), id + ".image");
    }

    static File video(Context context, String id) {
        if (VIDEO_ID.equals(id)) return new File(context.getFilesDir(), "user_wallpaper.mp4");
        if (!isVideo(id)) throw new IllegalArgumentException("Invalid video wallpaper ID");
        File folder = directory(context.getFilesDir());
        for (String extension : new String[]{".mp4", ".webm", ".mkv"}) {
            File candidate = new File(folder, id + extension);
            if (candidate.isFile()) return candidate;
        }
        return new File(folder, id + ".mp4");
    }

    static File videoPreview(Context context, String id) {
        if (VIDEO_ID.equals(id)) return new File(context.getFilesDir(), "user_wallpaper_preview.jpg");
        if (!isVideo(id)) throw new IllegalArgumentException("Invalid video wallpaper ID");
        return new File(directory(context.getFilesDir()), id + ".preview.jpg");
    }

    static List<String> ids(Context context) { return ids(context.getFilesDir()); }

    static List<String> ids(File filesDir) {
        List<File> files = new ArrayList<>();
        File[] stored = directory(filesDir).listFiles();
        if (stored != null) for (File file : stored) {
            String name = file.getName();
            String id = name.endsWith(".image") ? name.substring(0, name.length() - 6)
                    : name.endsWith(".mp4") || name.endsWith(".mkv")
                    ? name.substring(0, name.length() - 4)
                    : name.endsWith(".webm") ? name.substring(0, name.length() - 5) : "";
            if (file.isFile() && file.length() > 0 && (isImage(id) || isVideo(id))) files.add(file);
        }
        File oldImage = new File(filesDir, "user_wallpaper.image");
        File oldVideo = new File(filesDir, "user_wallpaper.mp4");
        if (oldImage.isFile() && oldImage.length() > 0) files.add(oldImage);
        if (oldVideo.isFile() && oldVideo.length() > 0) files.add(oldVideo);
        Collections.sort(files, (first, second) -> Long.compare(second.lastModified(), first.lastModified()));
        List<String> ids = new ArrayList<>();
        for (File file : files) {
            String name = file.getName();
            ids.add(name.equals("user_wallpaper.image") ? IMAGE_ID
                    : name.equals("user_wallpaper.mp4") ? VIDEO_ID
                    : name.substring(0, name.lastIndexOf('.')));
        }
        return ids;
    }

    static Staged stageFile(Context context, String path, String root, Uri uri, CancellationSignal signal,
                            Runnable check, TempOutput temp, AtomicReference<InputStream> inputRef) throws IOException {
        File filesDir = context.getFilesDir();
        check.run();
        cleanAbandonedStages(filesDir);
        SourceOpen local = path == null || root == null ? null : () -> {
            File selected = new File(path);
            try { return new Source(openLocal(new File(root), selected), selected.getName(), null); }
            catch (IOException | SecurityException unavailable) {
                throw new ImportFailure(ImportError.READ, "Cannot open selected file", unavailable);
            }
        };
        SourceOpen backup = uri != null && ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())
                ? () -> openContent(context.getContentResolver(), uri, signal, check) : null;
        return stageSources(filesDir, local, backup, file -> verifyImage(file, check),
                file -> verifyVideo(file, check), check, temp, inputRef);
    }

    record Source(InputStream input, String name, String mime) { }
    interface SourceOpen { Source open() throws IOException; }

    static Staged stageSources(File filesDir, SourceOpen local, SourceOpen backup, MediaCheck imageCheck,
                               MediaCheck videoCheck, Runnable check, TempOutput temp,
                               AtomicReference<InputStream> inputRef) throws IOException {
        if (local != null) {
            try {
                return stageSource(filesDir, local, imageCheck, videoCheck, check, temp, inputRef);
            } catch (ImportFailure failure) {
                Throwable cause = failure.getCause();
                if (backup == null || failure.reason != ImportError.READ
                        || !(cause instanceof IOException || cause instanceof SecurityException)) throw failure;
            }
        }
        check.run();
        if (backup == null) throw new ImportFailure(ImportError.READ, "Missing selected file", null);
        return stageSource(filesDir, backup, imageCheck, videoCheck, check, temp, inputRef);
    }

    private static Staged stageSource(File filesDir, SourceOpen source, MediaCheck imageCheck, MediaCheck videoCheck,
                                      Runnable check, TempOutput temp, AtomicReference<InputStream> inputRef) throws IOException {
        check.run();
        Source selected = source.open();
        inputRef.set(selected.input());
        try (Closeable close = () -> closeInput(inputRef)) {
            check.run();
            BufferedInputStream buffered = new BufferedInputStream(selected.input());
            String detected = pickedMime(buffered, selected.name(), selected.mime(), check);
            return stageLocalStream(filesDir, buffered, detected, imageCheck, videoCheck, check, temp);
        } catch (Throwable failure) {
            temp.clearAttempt();
            throw failure;
        }
    }

    private static Source openContent(ContentResolver resolver, Uri uri, CancellationSignal signal, Runnable check)
            throws ImportFailure {
        String name = uri.getLastPathSegment();
        String mime = null;
        check.run();
        try (Cursor cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.MIME_TYPE}, null, null, null, signal)) {
            if (cursor != null && cursor.moveToFirst()) {
                if (cursor.getString(0) != null) name = cursor.getString(0);
                if (cursor.getColumnCount() > 1) mime = cursor.getString(1);
            }
        } catch (OperationCanceledException canceled) {
            throw canceled;
        } catch (RuntimeException unavailable) { check.run(); }
        check.run();
        return new Source(openSelected(resolver, uri, signal), name, mime);
    }

    static InputStream openLocal(File root, File selected) throws IOException {
        File canonical = WallpaperVolumes.checkedChild(root, selected);
        if (!canonical.isFile()) throw new IOException("Selected path is not a regular file");
        FileInputStream input = new FileInputStream(canonical);
        try {
            if (!canonical.equals(WallpaperVolumes.checkedChild(root, selected)))
                throw new IOException("Selected path changed while opening");
            return input;
        } catch (IOException | RuntimeException error) {
            try { input.close(); } catch (IOException ignored) { }
            throw error;
        }
    }

    static void closeInput(AtomicReference<InputStream> inputRef) throws IOException {
        InputStream input = inputRef.getAndSet(null);
        if (input != null) input.close();
    }

    static void closeInputAsync(AtomicReference<InputStream> inputRef) {
        if (inputRef.get() == null) return;
        try {
            INPUT_CLOSES.execute(() -> {
                try { closeInput(inputRef); }
                catch (IOException ignored) { }
            });
        } catch (RejectedExecutionException busy) {
            // The import worker still closes its source in finally if the read returns.
        }
    }

    private static InputStream openSelected(ContentResolver resolver, Uri uri, CancellationSignal signal) throws ImportFailure {
        try {
            if (Build.VERSION.SDK_INT >= 19 && ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
                AssetFileDescriptor asset = resolver.openTypedAssetFileDescriptor(uri, "*/*", null, signal);
                if (asset != null) {
                    try { return asset.createInputStream(); }
                    catch (IOException | RuntimeException error) {
                        try { asset.close(); } catch (IOException ignored) { }
                        throw error;
                    }
                }
            } else {
                InputStream input = resolver.openInputStream(uri);
                if (input != null) return input;
            }
        } catch (OperationCanceledException canceled) {
            throw canceled;
        } catch (IOException | RuntimeException unavailable) {
            throw new ImportFailure(ImportError.READ, "Cannot open selected file", unavailable);
        }
        throw new ImportFailure(ImportError.READ, "Cannot open selected file", null);
    }

    static String fileMime(String name) {
        if (name == null) return null;
        int dot = name.lastIndexOf('.');
        if (dot < 0) return null;
        return switch (name.substring(dot + 1).toLowerCase(Locale.ROOT)) {
            case "jpg", "jpeg", "jpe" -> "image/jpeg";
            case "png" -> "image/png";
            case "webp" -> "image/webp";
            case "bmp" -> "image/bmp";
            case "gif" -> "image/gif";
            case "heic", "heif" -> "image/heif";
            case "avif" -> "image/avif";
            case "mp4", "m4v" -> "video/mp4";
            case "webm" -> "video/webm";
            case "mkv" -> "video/x-matroska";
            default -> null;
        };
    }

    static boolean supportsMedia(String name, String mime) {
        return fileMime(name) != null || supportedMime(mime) != null;
    }

    private static String supportedMime(String mime) {
        if (mime == null) return null;
        String normalized = mime.toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "image/jpeg", "image/png", "image/webp", "image/bmp", "image/gif", "image/heif",
                    "image/heic", "image/avif", "video/mp4", "video/webm", "video/x-matroska" -> normalized;
            case "image/x-ms-bmp" -> "image/bmp";
            case "video/x-m4v" -> "video/mp4";
            default -> null;
        };
    }

    static String pickedMime(BufferedInputStream input, String name, String reported) throws ImportFailure {
        return pickedMime(input, name, reported, () -> { });
    }

    private static String pickedMime(BufferedInputStream input, String name, String reported, Runnable check) throws ImportFailure {
        byte[] header = new byte[HEADER_LIMIT];
        int length = 0;
        input.mark(HEADER_LIMIT);
        try {
            while (length < header.length) {
                check.run();
                int count = input.read(header, length, header.length - length);
                if (count <= 0) break;
                length += count;
            }
            input.reset();
        } catch (OperationCanceledException canceled) {
            throw canceled;
        } catch (IOException | RuntimeException unavailable) {
            throw new ImportFailure(ImportError.READ, "Cannot read selected file", unavailable);
        }
        String named = fileMime(name);
        String mime = named != null ? named : supportedMime(reported);
        if (length >= 3 && (header[0] & 255) == 255 && (header[1] & 255) == 216 && (header[2] & 255) == 255)
            return "image/jpeg";
        if (length >= 8 && (header[0] & 255) == 137 && hasTag(header, length, 1, "PNG\r\n\u001a\n"))
            return "image/png";
        if (hasTag(header, length, 0, "GIF87a") || hasTag(header, length, 0, "GIF89a")) return "image/gif";
        if (hasTag(header, length, 0, "BM")) return "image/bmp";
        if (hasTag(header, length, 0, "RIFF") && hasTag(header, length, 8, "WEBP")) return "image/webp";
        String iso = isoMime(header, length, mime);
        if (iso != null) return iso;
        if (length >= 4 && (header[0] & 255) == 26 && (header[1] & 255) == 69
                && (header[2] & 255) == 223 && (header[3] & 255) == 163) {
            for (int index = 4; index < length; index++) {
                if (hasTag(header, length, index, "webm")) return "video/webm";
                if (hasTag(header, length, index, "matroska")) return "video/x-matroska";
            }
            if ("video/webm".equals(mime) || "video/x-matroska".equals(mime)) return mime;
        }
        if (length > 0 && mime != null && mime.startsWith("image/")) return mime;
        throw new ImportFailure(ImportError.FORMAT, "Unsupported or empty wallpaper file", null);
    }

    private static String isoMime(byte[] data, int length, String hint) {
        int offset = 0;
        boolean padding = false;
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(data, 0, length))) {
            while (length - offset >= 8) {
                IsoBox box = readIsoBox(input);
                long size = box.length(length - offset);
                if (box.type() == FTYP) {
                    if (size < box.header() + 8) return null;
                    int brand = offset + box.header();
                    int end = offset + (int) Math.min(length - offset, size);
                    if (end - brand < 8) return length == HEADER_LIMIT ? provisionalIsoMime(hint) : null;
                    for (int index = brand; index + 4 <= end; index += index == brand ? 8 : 4) {
                        if (hasTag(data, end, index, "avif") || hasTag(data, end, index, "avis")) return "image/avif";
                        if (hasTag(data, end, index, "heic") || hasTag(data, end, index, "heix")
                                || hasTag(data, end, index, "mif1") || hasTag(data, end, index, "msf1")) return "image/heif";
                    }
                    return "video/mp4";
                }
                if (!box.padding() || box.size() == 0) return null;
                padding = true;
                if (size > length - offset) break;
                input.skipBytes((int) size - box.header());
                offset += (int) size;
            }
        } catch (EOFException incompleteProbe) {
            return padding && length == HEADER_LIMIT ? provisionalIsoMime(hint) : null;
        } catch (IOException malformed) {
            return null;
        }
        // Large padding may place ftyp beyond the buffered probe. Validate the whole staged video before saving.
        return padding && length == HEADER_LIMIT ? provisionalIsoMime(hint) : null;
    }

    private static String provisionalIsoMime(String hint) {
        return hint != null && hint.startsWith("image/") ? hint : "video/mp4";
    }

    private static IsoBox readIsoBox(DataInput input) throws IOException {
        long size = input.readInt() & 0xffffffffL;
        int type = input.readInt();
        int header = 8;
        if (size == 1) {
            size = input.readLong();
            header = 16;
            if (size < header) throw new IOException("Invalid extended MP4 box size");
        } else if (size != 0 && size < header) {
            throw new IOException("Invalid MP4 box size");
        }
        return new IsoBox(type, header, size);
    }

    private static boolean hasTag(byte[] data, int length, int offset, String tag) {
        if (offset + tag.length() > length) return false;
        for (int index = 0; index < tag.length(); index++) {
            if ((data[offset + index] & 255) != tag.charAt(index)) return false;
        }
        return true;
    }

    static String importStaged(Context context, File file, String mime) throws IOException {
        try (InputStream input = new FileInputStream(file)) {
            return importStream(context, input, mime);
        }
    }

    /** A downloaded wallpaper (the wallpaper gallery): an MP4 video or a still image. */
    static String importDownload(Context context, InputStream input, boolean video) throws IOException {
        try (InputStream source = input) {
            return importStream(context, source, video ? "video/mp4" : "image/*");
        }
    }

    interface MediaCheck { void check(File source) throws IOException; }
    interface VideoPreview { void save(File source, File preview) throws IOException; }

    interface VideoTracks {
        int count();
        String mime(int track);
        boolean hasSample(int track);
    }

    private static void verifyImage(File source, Runnable check) throws IOException {
        check.run();
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(source.getAbsolutePath(), bounds);
        check.run();
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IOException("Cannot decode selected image");
        BitmapFactory.Options sample = new BitmapFactory.Options();
        int longestEdge = Math.max(bounds.outWidth, bounds.outHeight);
        sample.inSampleSize = Integer.highestOneBit(Math.max(1, longestEdge / 256));
        Bitmap decoded = BitmapFactory.decodeFile(source.getAbsolutePath(), sample);
        if (decoded == null) throw new IOException("Cannot decode selected image");
        decoded.recycle();
    }

    private static String importStream(Context context, InputStream input, String mime) throws IOException {
        return importStream(context.getFilesDir(), input, mime, source -> verifyImage(source, () -> { }),
                (source, still) -> {
                    try { saveVideoPreview(source, () -> new FileOutputStream(still), () -> { }); }
                    catch (IOException | RuntimeException | OutOfMemoryError unavailable) {
                        Log.w("GenTV.Wallpaper", "Video preview unavailable; keeping the downloaded video", unavailable);
                        throw new IOException("Video preview unavailable", unavailable);
                    }
                });
    }

    static String importStream(File filesDir, InputStream input, String mime,
                               MediaCheck imageCheck, VideoPreview videoPreview) throws IOException {
        TempOutput temp = new TempOutput();
        File preview = null;
        boolean saved = false;
        try {
            Staged staged = stageStream(filesDir, input, mime, imageCheck, null, () -> { }, temp, "wallpaper-");
            if (isVideo(staged.id()) && videoPreview != null) {
                preview = new File(staged.target().getParentFile(), staged.id() + ".preview.jpg");
                try { videoPreview.save(temp.file(), preview); }
                catch (IOException unavailable) { preview.delete(); }
            }
            String id = staged.commit(() -> { });
            saved = true;
            return id;
        } finally {
            if (!saved && preview != null) preview.delete();
            temp.clearAttempt();
        }
    }

    record Staged(String id, File target, TempOutput temp) {
        String commit(Runnable check) throws IOException {
            temp.commit(target, check);
            return id;
        }
        void discard() { temp.discard(); }
    }

    /** Cancellation detaches a private file atomically, without waiting for any file operation. */
    static final class TempOutput {
        private enum State { DISCARDED, COMMITTING }

        private final AtomicReference<Object> owned = new AtomicReference<>();
        private final Executor cleanup;

        TempOutput() { this(TEMP_CLEANUP); }
        TempOutput(Executor cleanup) { this.cleanup = cleanup; }

        File create(File folder, String prefix) throws IOException {
            check();
            File created = File.createTempFile(prefix, ".tmp", folder);
            if (owned.compareAndSet(null, created)) return created;
            created.delete();
            throw new InterruptedIOException("Wallpaper request ended");
        }

        void check() throws InterruptedIOException {
            if (owned.get() == State.DISCARDED) throw new InterruptedIOException("Wallpaper request ended");
        }

        File file() { return owned.get() instanceof File file ? file : null; }

        FileOutputStream open() throws IOException { return open(FileOutputStream::new); }

        interface OpenOutput { FileOutputStream open(File file) throws IOException; }

        FileOutputStream open(OpenOutput opener) throws IOException {
            File file = file();
            if (file == null) throw new InterruptedIOException("Wallpaper request ended");
            try {
                FileOutputStream stream = opener.open(file);
                if (owned.get() == file) return stream;
                file.delete();
                stream.close();
                throw new InterruptedIOException("Wallpaper request ended");
            } finally {
                // A late open can recreate the pathname after the cleanup thread has unlinked it.
                if (owned.get() == State.DISCARDED) file.delete();
            }
        }

        void commit(File target, Runnable guard) throws IOException {
            File file = file();
            guard.run();
            if (file == null || !owned.compareAndSet(file, State.COMMITTING))
                throw new InterruptedIOException("Wallpaper request ended");
            boolean saved = false;
            try {
                // The same private directory makes rename atomic on all supported Android versions.
                if (!file.renameTo(target)) throw new IOException("Cannot save wallpaper");
                saved = true;
            } finally {
                owned.compareAndSet(State.COMMITTING, null);
                if (!saved) cleanup.execute(file::delete);
            }
        }

        void clearAttempt() {
            File file = file();
            if (file != null && owned.compareAndSet(file, null)) file.delete();
        }

        void deleteIfDiscarded(File file) {
            if (file != null && owned.get() == State.DISCARDED) file.delete();
        }

        void discard() {
            Object previous = owned.getAndSet(State.DISCARDED);
            if (previous instanceof File file) cleanup.execute(file::delete);
        }
    }

    private static void cleanAbandonedStages(File filesDir) {
        if (!CLEANED_STAGING.compareAndSet(false, true)) return;
        long cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1_000L;
        File[] stale = directory(filesDir).listFiles(file -> file.getName().endsWith(".tmp")
                && (file.getName().startsWith("local-wallpaper-") || file.getName().startsWith("wallpaper-cover-"))
                && file.lastModified() < cutoff);
        if (stale != null) for (File file : stale) file.delete();
    }

    static Staged stageLocalStream(File filesDir, InputStream input, String mime, MediaCheck imageCheck,
                                   MediaCheck videoCheck, Runnable check, TempOutput temp) throws IOException {
        InputStream selected = new FilterInputStream(input) {
            @Override public int read(byte[] bytes, int offset, int count) throws IOException {
                try { return super.read(bytes, offset, count); }
                catch (OperationCanceledException canceled) { throw canceled; }
                catch (IOException | RuntimeException unavailable) {
                    throw new ImportFailure(ImportError.READ, "Cannot read selected file", unavailable);
                }
            }
        };
        try {
            return stageStream(filesDir, selected, mime, imageCheck, videoCheck, check, temp, "local-wallpaper-");
        } catch (Throwable failure) {
            temp.clearAttempt();
            throw failure;
        }
    }

    private static Staged stageStream(File filesDir, InputStream input, String mime, MediaCheck imageCheck,
                                      MediaCheck videoCheck, Runnable check, TempOutput temp, String prefix) throws IOException {
        check.run();
        boolean image = mime != null && mime.startsWith("image/");
        boolean video = mime != null && mime.startsWith("video/");
        if (!image && !video) throw new ImportFailure(ImportError.FORMAT, "Unsupported wallpaper format", null);
        File folder = directory(filesDir);
        if (!folder.isDirectory() && !folder.mkdirs() && !folder.isDirectory())
            throw new IOException("Cannot create wallpaper folder");
        String id = (image ? IMAGE_ID : VIDEO_ID) + "_" + UUID.randomUUID().toString().replace("-", "");
        String extension = "video/webm".equals(mime) ? ".webm"
                : "video/x-matroska".equals(mime) ? ".mkv" : ".mp4";
        File target = new File(folder, id + (image ? ".image" : extension));
        File temporary = temp.create(folder, prefix);
        try {
            try (FileOutputStream output = temp.open()) {
                if (input == null) throw new ImportFailure(ImportError.READ, "Cannot open selected file", null);
                byte[] buffer = new byte[64 * 1024];
                long total = 0;
                while (true) {
                    check.run();
                    int count = input.read(buffer);
                    check.run();
                    if (count < 0) break;
                    if (count == 0) throw new IOException("Selected stream made no progress");
                    total += count;
                    if (total > (image ? IMAGE_LIMIT : VIDEO_LIMIT)) {
                        throw new ImportFailure(image ? ImportError.IMAGE_SIZE : ImportError.VIDEO_SIZE,
                                "Wallpaper file is too large", null);
                    }
                    output.write(buffer, 0, count);
                }
                if (total == 0) throw new ImportFailure(ImportError.FORMAT, "Selected file is empty", null);
            }
            check.run();
            MediaCheck validator = image ? imageCheck : videoCheck;
            if (validator != null) {
                try { validator.check(temporary); }
                catch (OperationCanceledException canceled) { throw canceled; }
                catch (IOException | RuntimeException invalid) {
                    throw new ImportFailure(ImportError.FORMAT,
                            image ? "Cannot decode selected image" : "Cannot read a video track from selected file", invalid);
                }
            }
            check.run();
            return new Staged(id, target, temp);
        } finally {
            temp.deleteIfDiscarded(temporary);
        }
    }

    static void requireVideoSample(VideoTracks tracks) throws IOException {
        for (int track = 0; track < tracks.count(); track++) {
            String mime = tracks.mime(track);
            if (mime != null && mime.startsWith("video/") && tracks.hasSample(track)) return;
        }
        throw new IOException("No readable video samples");
    }

    private static void verifyVideo(File file, Runnable check) throws IOException {
        checkMp4BoxBounds(file, check);
        check.run();
        MediaExtractor extractor = new MediaExtractor();
        try (FileInputStream input = new FileInputStream(file)) {
            long size = file.length();
            extractor.setDataSource(input.getFD(), 0, size);
            check.run();
            requireVideoSample(new VideoTracks() {
                @Override public int count() { return extractor.getTrackCount(); }
                @Override public String mime(int track) {
                    check.run();
                    return extractor.getTrackFormat(track).getString(MediaFormat.KEY_MIME);
                }
                @Override public boolean hasSample(int track) {
                    check.run();
                    extractor.selectTrack(track);
                    try {
                        extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                        while (extractor.getSampleTrackIndex() == track) {
                            check.run();
                            if (readableSample(extractor, track, (int) size, check)) return true;
                            if (!extractor.advance()) break;
                        }
                        return false;
                    }
                    finally { extractor.unselectTrack(track); }
                }
            });
        } finally {
            extractor.release();
        }
    }

    static void checkMp4BoxBounds(File file) throws IOException {
        checkMp4BoxBounds(file, () -> { });
    }

    private static void checkMp4BoxBounds(File file, Runnable check) throws IOException {
        try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
            long length = input.length();
            if (length < 8) return;
            input.seek(4);
            int first = input.readInt();
            if (first != FTYP && first != FREE && first != SKIP && first != WIDE) return;
            long offset = 0;
            boolean foundType = false;
            while (offset < length) {
                check.run();
                input.seek(offset);
                IsoBox box = readIsoBox(input);
                long size = box.length(length - offset);
                if (size > length - offset || size < box.header()) throw new IOException("Truncated MP4 box");
                if (!foundType && !box.padding()) {
                    if (box.type() != FTYP || size < box.header() + 8) throw new IOException("Invalid MP4 file type box");
                    foundType = true;
                }
                offset += size;
            }
            if (!foundType) throw new IOException("Missing MP4 file type box");
        }
    }

    private static boolean readableSample(MediaExtractor extractor, int track, int size, Runnable check) {
        if (extractor.getSampleTrackIndex() != track) return false;
        if (Build.VERSION.SDK_INT >= 28) {
            long length = extractor.getSampleSize();
            return length > 0 && length <= size
                    && extractor.readSampleData(ByteBuffer.allocate((int) length), 0) == length;
        }
        MediaFormat format = extractor.getTrackFormat(track);
        int hint = format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE) ? format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) : 0;
        int capacity = Math.min(size, Math.max(hint, 256 * 1024));
        while (capacity > 0) {
            check.run();
            try {
                int read = extractor.readSampleData(ByteBuffer.allocate(capacity), 0);
                if (read > 0 && read <= capacity) return true;
                if (read < 0) return false;
            } catch (IllegalArgumentException tooSmall) {
                // Before API 28 the extractor cannot report the sample size up front.
            }
            if (capacity == size) break;
            capacity = Math.min(size, capacity * 2);
        }
        return false;
    }

    /** Removes a user wallpaper's file and, for a video, its still. True when nothing of it remains. */
    static boolean delete(Context context, String id) {
        if (isVideo(id)) return deleteFiles(video(context, id), videoPreview(context, id));
        return isImage(id) && deleteFiles(image(context, id), null);
    }

    static boolean deleteFiles(File source, File still) {
        synchronized (COVER_LOCK) {
            if (source.exists() && !source.delete()) return false;
            coverRevision++;
            return still == null || !still.exists() || still.delete();
        }
    }

    /** Whether a video's saved still is a real picture: present, decodable and not one flat colour. */
    static boolean previewUsable(File preview) {
        try { return coverUsable(preview); }
        catch (RuntimeException | OutOfMemoryError unavailable) { return false; }
    }

    private static boolean coverUsable(File preview) {
        if (preview == null || !preview.isFile() || preview.length() == 0) return false;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 4;
        options.inPreferredConfig = Bitmap.Config.RGB_565;
        Bitmap still = BitmapFactory.decodeFile(preview.getAbsolutePath(), options);
        if (still == null) return false;
        try { return !WallpaperThumbnail.flat(still); }
        finally { still.recycle(); }
    }

    /** Replaces a video's still with a frame of it playing on screen; false when the frame is blank too. */
    static boolean replacePreview(File video, File preview, Bitmap frame) {
        if (video == null || preview == null || frame == null || WallpaperThumbnail.flat(frame)) return false;
        try {
            return publishPreview(video, preview, (source, output, check) -> {
                try (FileOutputStream stream = output.open()) {
                    if (!frame.compress(Bitmap.CompressFormat.JPEG, 86, stream)) throw new IOException("Cannot save video frame");
                }
            }, () -> { }, new TempOutput(), UserWallpaper::coverUsable);
        } catch (IOException | RuntimeException | OutOfMemoryError unavailable) {
            return false;
        }
    }

    static void prepareImportedPreview(Context context, String id) {
        if (!isVideo(id)) return;
        Context app = context.getApplicationContext();
        long deadline = SystemClock.elapsedRealtime() + PREVIEW_TIMEOUT_MS;
        Runnable check = () -> {
            if (SystemClock.elapsedRealtime() >= deadline || Thread.currentThread().isInterrupted())
                throw new OperationCanceledException();
        };
        TempOutput temporary = new TempOutput();
        try {
            runPreviewTask(PREVIEWS, COVER_TIMER, PREVIEW_TIMEOUT_MS, temporary, () -> {
                try {
                    if (publishPreview(video(app, id), videoPreview(app, id), UserWallpaper::saveVideoPreview,
                            check, temporary, UserWallpaper::coverUsable)) {
                        WallpaperThumbnail.prepare(app);
                        WallpaperBackdrop.prepare(app);
                    }
                } catch (IOException | RuntimeException | OutOfMemoryError unavailable) {
                    Log.d("GenTV.Wallpaper", "Imported video cover unavailable", unavailable);
                }
            });
        } catch (RejectedExecutionException busy) {
            // Keep the placeholder. Home can still capture a frame from playback.
        }
    }

    static void runPreviewTask(PageWorker worker, ScheduledThreadPoolExecutor timer, long timeoutMs,
                               TempOutput temporary, Runnable render) {
        FutureTask<Void> task = new FutureTask<>(render, null);
        ScheduledFuture<?> deadline = timer.schedule(() -> {
            temporary.discard();
            task.cancel(true);
        }, timeoutMs, TimeUnit.MILLISECONDS);
        try {
            worker.execute(() -> {
                try { task.run(); }
                finally {
                    deadline.cancel(false);
                    timer.purge();
                    temporary.discard();
                }
            });
        } catch (RejectedExecutionException busy) {
            deadline.cancel(false);
            timer.purge();
            temporary.discard();
            throw busy;
        }
    }

    interface PreviewOutput { FileOutputStream open() throws IOException; }
    interface PreviewRender { void save(File source, PreviewOutput output, Runnable check) throws IOException; }

    static boolean publishPreview(File video, File preview, PreviewRender render, Runnable check,
                                  TempOutput temporary, Predicate<File> usable) throws IOException {
        File stagedFile = null;
        try {
            check.run();
            if (!video.isFile() || usable.test(preview)) return false;
            stagedFile = temporary.create(preview.getParentFile(), "wallpaper-cover-");
            render.save(video, temporary::open, check);
            while (true) {
                long observed;
                synchronized (COVER_LOCK) { observed = coverRevision; }
                check.run();
                if (usable.test(preview)) return false;
                synchronized (COVER_LOCK) {
                    check.run();
                    temporary.check();
                    if (observed != coverRevision) continue;
                    File output = temporary.file();
                    if (!video.isFile() || output == null || output.length() == 0) return false;
                    temporary.commit(preview, check);
                    coverRevision++;
                    return true;
                }
            }
        } finally {
            temporary.clearAttempt();
            temporary.deleteIfDiscarded(stagedFile);
        }
    }

    private static void saveVideoPreview(File source, PreviewOutput preview, Runnable check) throws IOException {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        Bitmap frame = null;
        try {
            // Pass the open descriptor: vendor media services may not be able to reopen an app-private path.
            try (FileInputStream input = new FileInputStream(source)) {
                retriever.setDataSource(input.getFD(), 0, source.length());
            }
            // Some TV decoders hand back an empty (flat green or black) frame; try a few others before keeping
            // one. A blank still that remains is replaced from the playing video (VideoWallpaperPlayer).
            long[] times = {1_000_000, 3_000_000, 500_000};
            int[] options = {MediaMetadataRetriever.OPTION_CLOSEST_SYNC, MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    MediaMetadataRetriever.OPTION_CLOSEST};
            for (int i = 0; i < times.length; i++) {
                check.run();
                Bitmap candidate = Build.VERSION.SDK_INT >= 27
                        ? retriever.getScaledFrameAtTime(times[i], options[i], 400, 225)
                        : retriever.getFrameAtTime(times[i], options[i]);
                if (candidate == null) continue;
                if (frame != null) frame.recycle();
                frame = candidate;
                if (!WallpaperThumbnail.flat(frame)) break;
            }
            check.run();
            if (frame == null) throw new IOException("Cannot preview selected video");
            Bitmap small = Bitmap.createScaledBitmap(frame, 400, 225, true);
            try (FileOutputStream output = preview.open()) {
                if (!small.compress(Bitmap.CompressFormat.JPEG, 82, output))
                    throw new IOException("Cannot save video preview");
            } finally { if (small != frame) small.recycle(); }
        } catch (RuntimeException | OutOfMemoryError failure) {
            throw new IOException("Cannot decode selected video", failure);
        } finally {
            if (frame != null) frame.recycle();
            try { retriever.release(); } catch (RuntimeException ignored) { }
        }
    }
}
