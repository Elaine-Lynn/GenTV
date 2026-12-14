package com.gentv.tv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** User-picked wallpapers live in private storage; the two original filenames remain readable. */
final class UserWallpaper {
    static final String IMAGE_ID = "user_image";
    static final String VIDEO_ID = "user_video";
    private static final long IMAGE_LIMIT = 20L * 1024 * 1024;
    private static final long VIDEO_LIMIT = 100L * 1024 * 1024;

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

    static String importFile(Context context, Uri uri) throws IOException {
        String mime = context.getContentResolver().getType(uri);
        if (mime == null && uri.getPath() != null) {
            String path = uri.getPath().toLowerCase(Locale.ROOT);
            if (path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".png")
                    || path.endsWith(".webp") || path.endsWith(".bmp")) mime = "image/*";
            else if (path.endsWith(".mp4") || path.endsWith(".m4v")) mime = "video/mp4";
            else if (path.endsWith(".webm")) mime = "video/webm";
            else if (path.endsWith(".mkv")) mime = "video/x-matroska";
        }
        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            return importStream(context, input, mime);
        }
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

    interface ImageCheck { void check(File source) throws IOException; }
    interface VideoPreview { void save(File source, File preview) throws IOException; }

    private static String importStream(Context context, InputStream input, String mime) throws IOException {
        return importStream(context.getFilesDir(), input, mime, source -> {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(source.getAbsolutePath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0)
                throw new IOException("Cannot decode selected image");
        }, (source, preview) -> {
            try { saveVideoPreview(source, preview); }
            catch (IOException | RuntimeException | OutOfMemoryError unavailable) {
                Log.w("GenTV.Wallpaper", "Video preview unavailable; keeping the downloaded video", unavailable);
                throw new IOException("Video preview unavailable", unavailable);
            }
        });
    }

    /** Preview extraction is optional; incomplete bytes, invalid images and failed saves remain fatal. */
    static String importStream(File filesDir, InputStream input, String mime,
                               ImageCheck imageCheck, VideoPreview videoPreview) throws IOException {
        boolean image = mime != null && mime.startsWith("image/");
        boolean video = mime != null && mime.startsWith("video/");
        if (!image && !video) throw new IOException("Unsupported wallpaper format");
        File folder = directory(filesDir);
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Cannot create wallpaper folder");
        String id = (image ? IMAGE_ID : VIDEO_ID) + "_" + UUID.randomUUID().toString().replace("-", "");
        String extension = "video/webm".equals(mime) ? ".webm"
                : "video/x-matroska".equals(mime) ? ".mkv" : ".mp4";
        File target = new File(folder, id + (image ? ".image" : extension));
        File preview = video ? new File(folder, id + ".preview.jpg") : null;
        File temporary = File.createTempFile("wallpaper-", ".tmp", folder);
        boolean saved = false;
        try {
            try (FileOutputStream output = new FileOutputStream(temporary)) {
                if (input == null) throw new IOException("Cannot open selected file");
                byte[] buffer = new byte[64 * 1024];
                long total = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    total += count;
                    if (total > (image ? IMAGE_LIMIT : VIDEO_LIMIT)) throw new IOException("Wallpaper file is too large");
                    output.write(buffer, 0, count);
                }
                if (total == 0) throw new IOException("Selected file is empty");
            }
            if (image) {
                imageCheck.check(temporary);
            } else {
                try { videoPreview.save(temporary, preview); }
                catch (IOException unavailable) { preview.delete(); }
            }
            // Same private directory: rename is atomic and works on Android 4.2 (API 17).
            if (!temporary.renameTo(target)) throw new IOException("Cannot save wallpaper");
            saved = true;
            return id;
        } finally {
            if (!saved && preview != null) preview.delete();
            if (temporary.exists()) temporary.delete();
        }
    }

    /** Removes a user wallpaper's file and, for a video, its still. True when nothing of it remains. */
    static boolean delete(Context context, String id) {
        File[] files = isVideo(id) ? new File[]{video(context, id), videoPreview(context, id)}
                : isImage(id) ? new File[]{image(context, id)} : new File[0];
        if (files.length == 0) return false;
        boolean removed = true;
        for (File file : files) if (file.exists() && !file.delete()) removed = false;
        return removed;
    }

    /** Whether a video's saved still is a real picture: present, decodable and not one flat colour. */
    static boolean previewUsable(File preview) {
        if (preview == null || !preview.isFile() || preview.length() == 0) return false;
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = 4;
            options.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap still = BitmapFactory.decodeFile(preview.getAbsolutePath(), options);
            if (still == null) return false;
            try { return !WallpaperThumbnail.flat(still); }
            finally { still.recycle(); }
        } catch (RuntimeException | OutOfMemoryError failure) {
            return false;
        }
    }

    /** Replaces a video's still with a frame of it playing on screen; false when the frame is blank too. */
    static boolean replacePreview(File preview, Bitmap frame) {
        if (preview == null || frame == null || WallpaperThumbnail.flat(frame)) return false;
        File folder = preview.getParentFile();
        File temporary = null;
        try {
            temporary = File.createTempFile("preview-", ".tmp", folder);
            try (FileOutputStream output = new FileOutputStream(temporary)) {
                if (!frame.compress(Bitmap.CompressFormat.JPEG, 86, output)) return false;
            }
            if (!temporary.renameTo(preview)) return false;
            temporary = null;
            return true;
        } catch (IOException | RuntimeException failure) {
            return false;
        } finally {
            if (temporary != null) temporary.delete();
        }
    }

    private static void saveVideoPreview(File source, File preview) throws IOException {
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
                Bitmap candidate = Build.VERSION.SDK_INT >= 27
                        ? retriever.getScaledFrameAtTime(times[i], options[i], 400, 225)
                        : retriever.getFrameAtTime(times[i], options[i]);
                if (candidate == null) continue;
                if (frame != null) frame.recycle();
                frame = candidate;
                if (!WallpaperThumbnail.flat(frame)) break;
            }
            if (frame == null) throw new IOException("Cannot preview selected video");
            Bitmap small = Bitmap.createScaledBitmap(frame, 400, 225, true);
            try (FileOutputStream output = new FileOutputStream(preview)) {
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
