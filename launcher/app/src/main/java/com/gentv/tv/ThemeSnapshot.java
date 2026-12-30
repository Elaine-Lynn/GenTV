package com.gentv.tv;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** The result of querying shared storage. A null signature leaves the saved theme choices alone. */
final class ThemeSnapshot {
    private static final String ABSENT = "absent";
    private static final String REVISION = "theme_revision";

    final JSONObject overlay;
    final String signature, revision;
    final File wallpaper;
    final boolean legacyVideo;
    final List<File> images;

    private ThemeSnapshot(JSONObject overlay, String signature, String revision, File wallpaper, boolean legacyVideo, List<File> images) {
        this.overlay = overlay;
        this.signature = signature;
        this.revision = revision;
        this.wallpaper = wallpaper;
        this.legacyVideo = legacyVideo;
        this.images = images;
    }

    static ThemeSnapshot cached(File copy) {
        return new ThemeSnapshot(read(copy), null, ABSENT, null, false, Collections.emptyList());
    }

    static ThemeSnapshot load(File copy, File directory) {
        String[] names = directory == null ? null : directory.list();
        if (names == null) return cached(copy);
        List<String> files = Arrays.asList(names);
        File config = new File(directory, Config.FILE_NAME);
        boolean hasConfig = files.contains(Config.FILE_NAME);
        JSONObject overlay = hasConfig ? read(config) : null;
        String revision = ABSENT;
        try {
            if (files.contains(REVISION)) {
                String token = readText(new File(directory, REVISION), 64, "US-ASCII");
                if (!token.isEmpty()) revision = token;
            }
        } catch (IOException unavailable) {
            return cached(copy);
        }
        // A failed read can be a theme upload in progress. Only a successful listing confirms deletion.
        if (hasConfig && overlay == null) return cached(copy);
        String signature = (hasConfig ? config.length() + "@" + config.lastModified() : ABSENT) + ":" + revision;
        if (overlay == null) copy.delete();
        else keepCopy(copy, overlay);
        File wallpaper = new File(directory, Config.WALLPAPER_NAME);
        if (!wallpaper.isFile() || wallpaper.length() == 0) wallpaper = null;
        return new ThemeSnapshot(overlay, signature, revision, wallpaper,
                new File(directory, "wallpaper.mp4").isFile(), WallpaperRotation.images(new File(directory, ThemeFiles.WALLPAPERS)));
    }

    private static void keepCopy(File copy, JSONObject overlay) {
        File partial = new File(copy.getPath() + ".theme-part");
        try {
            try (FileOutputStream out = new FileOutputStream(partial)) {
                out.write(overlay.toString().getBytes(Charset.forName("UTF-8")));
            }
            if (!partial.renameTo(copy)) throw new IOException("Cannot replace cached theme");
        } catch (IOException unavailable) {
            partial.delete();
            android.util.Log.w("GenTV.Config", "Could not cache theme", unavailable);
        }
    }

    boolean resetsChoices(String previousSignature) {
        return signature != null && (previousSignature == null
                ? !ABSENT.equals(revision)
                : !signature.equals(previousSignature));
    }

    boolean differsFrom(ThemeSnapshot previous) {
        if (signature == null) return false;
        if (previous.signature == null && ABSENT.equals(revision) && overlay == null && previous.overlay == null
                && wallpaper == null && !legacyVideo && images.isEmpty()) return false;
        return !signature.equals(previous.signature) || !Objects.equals(wallpaper, previous.wallpaper)
                || legacyVideo != previous.legacyVideo || !images.equals(previous.images);
    }

    private static JSONObject read(File file) {
        try {
            String text = readText(file, 64 * 1024, "UTF-8");
            if (text.startsWith("\uFEFF")) text = text.substring(1);
            return new JSONObject(text);
        } catch (Exception unavailable) {
            return null;
        }
    }

    private static String readText(File file, int maximum, String charset) throws IOException {
        long size = file.length();
        if (!file.isFile() || size > maximum) throw new IOException("Theme file unavailable");
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] bytes = new byte[(int) size];
            int offset = 0;
            while (offset < bytes.length) {
                int count = in.read(bytes, offset, bytes.length - offset);
                if (count < 0) throw new IOException("Theme file changed while reading");
                offset += count;
            }
            if (in.read() != -1) throw new IOException("Theme file changed while reading");
            return new String(bytes, Charset.forName(charset));
        }
    }
}
