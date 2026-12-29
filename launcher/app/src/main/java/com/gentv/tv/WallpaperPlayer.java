package com.gentv.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.File;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Displays and rotates a theme's local wallpaper images while Home is visible. */
final class WallpaperPlayer {
    private final FrameLayout root;
    private final ImageView image;
    private final List<File> files;
    private final long interval;
    private final String order;
    private final SharedPreferences preferences;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService decoder = Executors.newSingleThreadExecutor();
    private final Random random = new Random();
    private final int width;
    /** config wallpaper_true_color: ARGB_8888 instead of RGB_565. */
    private final Bitmap.Config bitmapConfig;
    private final int height;
    /** wallpaper_dim as an ARGB black, painted into each picture once instead of a full-screen shade view. */
    private final int dimColor;
    /** The picture on screen, released once the next one has been drawn. */
    private WallpaperBlur.Still current;
    private Runnable onImageReady;
    private Runnable onImageChanged;
    private Runnable onUnavailable;
    private boolean active;
    private volatile boolean closed;
    private boolean loading;
    private volatile int generation;
    private int loadingToken;
    private String displayed = "";
    /** wallpaper_captions: the shown picture's name from wallpapers/captions.txt; null when off or there are none. */
    private final TextView caption;
    private final Map<String, String> names;
    /** wallpaper_moods: the collection's groups by time of day; empty rotates through all of it. */
    private final Map<String, Set<String>> moods;
    /** config.xml latitude and longitude for the sun's times, and today's {sunrise, sunset} once worked out. */
    private final String latitude, longitude;
    private LocalDate sunDay;
    private int[] sun;

    WallpaperPlayer(Context context, FrameLayout root, Config config) {
        this.root = root;
        files = new ArrayList<>(config.wallpapers);
        interval = config.wallpaperRotationMinutes * 60_000L;
        android.app.ActivityManager memory = CompatApi.service(context, android.app.ActivityManager.class);
        boolean constrained = CompatApi.constrainedHeap(memory);
        bitmapConfig = constrained ? Bitmap.Config.RGB_565
                : config.wallpaperTrueColor ? Bitmap.Config.ARGB_8888 : Bitmap.Config.RGB_565;
        // The dim is painted into the picture (decode), so no full-screen shade layer is drawn on every frame.
        dimColor = config.wallpaperDim > 0 ? (config.wallpaperDim * 255 / 100) << 24 : 0;
        order = config.wallpaperOrder;
        preferences = context.getSharedPreferences("wallpaper_rotation", Context.MODE_PRIVATE);
        moods = config.wallpaperMoods;
        latitude = moods.isEmpty() ? "" : context.getString(R.string.latitude);
        longitude = moods.isEmpty() ? "" : context.getString(R.string.longitude);
        // Playback state belongs to one collection. Changing the collection starts from its first
        // picture instead of resuming a filename that belonged to the previous one.
        String collection = collectionKey(files);
        if (!collection.equals(preferences.getString("collection", ""))) {
            preferences.edit().putString("collection", collection)
                    .remove("image").remove("changed").apply();
        }
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        width = constrained ? Math.min(1280, metrics.widthPixels) : metrics.widthPixels;
        height = constrained ? Math.min(720, metrics.heightPixels) : metrics.heightPixels;
        image = new ImageView(context);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        names = config.wallpaperCaptions && config.wallpaperEnabled && !files.isEmpty()
                ? WallpaperCaptions.read(files.get(0).getParentFile()) : Collections.emptyMap();
        caption = names.isEmpty() ? null : makeCaption(context, root);
        if (config.wallpaperEnabled && !files.isEmpty()) {
            root.addView(image, 0, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            showFirst();
        }
    }

    /**
     * Decodes Home's opening picture off the main thread so slow TV storage never stalls the first frame or
     * triggers jank/ANR; the rebuild curtain waits for {@link #decoding()} while the background decode finishes.
     * Results post through the main looper rather than {@code root.post()} because Android 4.2-6.0 can queue
     * pre-attach view posts onto the worker thread where they never run.
     */
    private void showFirst() {
        String previous = preferences.getString("image", "");
        List<File> pool = new ArrayList<>(playable());
        List<File> candidates = new ArrayList<>(pool.size());
        File next = WallpaperRotation.find(pool, previous);
        if (next == null) next = WallpaperRotation.pick(pool, previous, order, random);
        while (next != null) {
            candidates.add(next);
            pool.remove(next);
            next = WallpaperRotation.pick(pool, previous, order, random);
        }
        if (candidates.isEmpty()) {
            if (files.isEmpty() && onUnavailable != null) onUnavailable.run();
            return;
        }
        final int token = ++generation;
        loading = true;
        loadingToken = token;
        decoder.execute(() -> {
            File chosen = null;
            WallpaperBlur.Still bitmap = null;
            List<File> unreadable = new ArrayList<>();
            for (File candidate : candidates) {
                if (closed || token != generation) break;
                WallpaperBlur.Still decoded = decode(candidate);
                if (decoded != null) {
                    chosen = candidate;
                    bitmap = decoded;
                    break;
                }
                unreadable.add(candidate);
            }
            final File selected = chosen;
            final WallpaperBlur.Still ready = bitmap;
            main.post(() -> {
                if (loadingToken == token) loading = false;
                if (closed || token != generation) {
                    if (ready != null) ready.recycle();
                    return;
                }
                if (!unreadable.isEmpty()) files.removeAll(unreadable);
                if (ready != null && selected != null) {
                    show(ready, true);
                    displayed = selected.getName();
                    showCaption(false);
                    if (!displayed.equals(previous)) {
                        preferences.edit().putString("image", displayed)
                                .putLong("changed", System.currentTimeMillis()).apply();
                    }
                    if (active) update();
                    return;
                }
                // All candidates in the active mood were unreadable: retry remaining files or release fallback.
                if (!files.isEmpty()) {
                    if (active) update();
                    else showFirst();
                } else if (current == null && onUnavailable != null) {
                    onUnavailable.run();
                }
            });
        });
    }

    boolean hasImage() { return current != null; }
    /** True while this player either displays a local wallpaper or is still decoding one for Home. */
    boolean ownsWallpaper() { return current != null || (loading && !closed); }
    /** A picture is being decoded for the screen (Home just started or the rotation moved on). */
    boolean decoding() { return loading && !closed; }
    Bitmap displayedBitmap() { return current == null ? null : current.bitmap; }

    Bitmap stillFrame() { return current == null ? null : current.frameForBlur(); }
    void setOnImageReady(Runnable listener) { onImageReady = listener; }
    void setOnImageChanged(Runnable listener) { onImageChanged=listener; }
    void setOnUnavailable(Runnable listener) { onUnavailable = listener; }

    void start() {
        active = true;
        update();
    }

    void stop() {
        active = false;
    }

    /** Drops the wallpaper texture and invalidates any in-flight decode when Home is hidden under memory pressure. */
    void releaseForMemoryPressure() {
        generation++;
        loading = false;
        displayed = "";
        if (current == null) return;
        image.setImageDrawable(null);
        // The renderer may still have a queued frame that references this hardware bitmap. Drop our references and
        // let Android reclaim its native buffer after rendering releases it instead of recycling it mid-frame.
        current = null;
        // The bundled fallback remains in RemoteWallpaper while this local image is released.
        root.setBackground(null);
    }

    /** The pictures the rotation picks from now: wallpaper_moods' group for the time of day, or the whole collection. */
    private List<File> playable() {
        if (moods.isEmpty()) return files;
        LocalDateTime now = LocalDateTime.now();
        if (!now.toLocalDate().equals(sunDay)) {
            sunDay = now.toLocalDate();
            sun = WallpaperMood.sun(sunDay, latitude, longitude, ZoneId.systemDefault());
        }
        return WallpaperMood.select(files, moods, WallpaperMood.timeOfDay(now.getHour() * 60 + now.getMinute(), sun[0], sun[1]));
    }

    void close() {
        active = false;
        closed = true;
        generation++;
        loading = false;
        decoder.shutdownNow();
        root.removeView(image);
        if (caption != null) root.removeView(caption);
    }

    void update() {
        if (!active || closed || loading || files.isEmpty()) return;
        String previous = preferences.getString("image", "");
        // A picture outside the time of day's group (the group changed) is replaced at once, not after the interval.
        List<File> playable = playable();
        File selected = WallpaperRotation.find(playable, previous);
        long changed = preferences.getLong("changed", 0);
        if (selected == null || WallpaperRotation.due(changed, System.currentTimeMillis(), interval)) {
            selected = WallpaperRotation.pick(playable, previous, order, random);
        }
        if (selected == null || selected.getName().equals(displayed)) return;
        File next = selected;
        final int token = ++generation;
        loading = true;
        loadingToken = token;
        decoder.execute(() -> {
            WallpaperBlur.Still bitmap = decode(next);
            main.post(() -> {
                if (loadingToken == token) loading = false;
                if (closed || !active || token != generation) {
                    if (bitmap != null) bitmap.recycle();
                    return;
                }
                if (bitmap == null) {
                    files.remove(next);
                    Log.w("GenTV.Wallpaper", "Skipping unreadable image: " + next.getName());
                    if (!files.isEmpty()) update();
                    else if (current == null && onUnavailable != null) onUnavailable.run();
                    return;
                }
                show(bitmap, false);
                displayed = next.getName();
                showCaption(true);
                if (!displayed.equals(previous) || changed == 0) {
                    preferences.edit().putString("image", displayed)
                            .putLong("changed", System.currentTimeMillis()).apply();
                }
            });
        });
    }

    /**
     * Small light text under the top-right buttons, above everything else and never focusable. It sits where the
     * top bar ends in every layout, so it does not cover the clock, the stats line or the tiles.
     */
    private static TextView makeCaption(Context context, FrameLayout root) {
        float dp = context.getResources().getDisplayMetrics().density;
        TextView text = new TextView(context);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        text.setTextColor(0xD9FFFFFF);
        text.setShadowLayer(6 * dp, 0, dp, 0xCC000000);
        text.setSingleLine(true);
        text.setEllipsize(TextUtils.TruncateAt.END);
        text.setMaxWidth(Math.round(520 * dp));
        text.setFocusable(false);
        text.setAlpha(0f);
        try {
            text.setTypeface(UiFont.get(context, R.string.font_regular));
        } catch (Exception ignored) {
            // the system font is fine
        }
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        params.topMargin = Math.round(110 * dp);
        params.setMarginEnd(Math.round(62 * dp));
        root.addView(text, params);
        return text;
    }

    /** The displayed picture's name, faded across a change; a picture without a name hides the caption. */
    private void showCaption(boolean fade) {
        if (caption == null) return;
        String name = names.get(displayed);
        caption.animate().cancel();
        if (name == null) {
            caption.setAlpha(0f);
            return;
        }
        caption.setContentDescription(name);
        if (!fade || caption.getAlpha() == 0f) {
            caption.setText(name);
            caption.setAlpha(1f);
            return;
        }
        caption.animate().alpha(0f).setDuration(250).withEndAction(() -> {
            caption.setText(name);
            caption.animate().alpha(1f).setDuration(350).start();
        }).start();
    }

    /** Names plus sizes: enough to notice a different collection without hashing every image. */
    private static String collectionKey(List<File> images) {
        StringBuilder key = new StringBuilder();
        for (File file : images) key.append(file.getName()).append(':').append(file.length()).append(';');
        return key.toString();
    }

    /** Puts a picture on screen and releases the previous one after a frame has drawn the new one. */
    private void show(WallpaperBlur.Still picture, boolean initial) {
        WallpaperBlur.Still old = current;
        current = picture;
        // The wallpaper covers the whole root; avoid drawing the fallback colour under it.
        root.setBackground(null);
        image.setImageBitmap(picture.bitmap);
        Runnable listener = initial ? onImageReady : onImageChanged;
        if (listener != null) listener.run();
        if (old != null) image.postDelayed(old::recycle, 500);
    }

    private WallpaperBlur.Still decode(File file) {
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getPath(), options);
            int width = options.outWidth, height = options.outHeight;
            if (width <= 0 || height <= 0) return null;
            int sample = WallpaperSize.sampleSize(width, height, this.width, this.height);
            if (!WallpaperSize.accepted(width / sample, height / sample)) return null;
            options.inJustDecodeBounds = false;
            options.inSampleSize = sample;
            int[] scale = WallpaperSize.coverScale(width / sample, height / sample, this.width, this.height);
            if (scale != null) {
                options.inScaled = true;
                options.inDensity = scale[0];
                options.inTargetDensity = scale[1];
            }
            options.inPreferredConfig = bitmapConfig;
            options.inMutable = dimColor != 0;
            Bitmap decoded = BitmapFactory.decodeFile(file.getPath(), options);
            if (decoded == null) return null;
            if (dimColor != 0) new Canvas(decoded).drawColor(dimColor);
            // One copy in GPU memory instead of a software bitmap plus its texture; the decode stays off the UI
            // thread for rotations, and Home's return no longer uploads 4-8 MB to the GPU.
            return new WallpaperBlur.Still(decoded, true);
        } catch (Exception | OutOfMemoryError failure) {
            return null;
        }
    }
}
