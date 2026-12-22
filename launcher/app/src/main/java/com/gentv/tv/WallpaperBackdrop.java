package com.gentv.tv;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** One selected-wallpaper blur shared by Home's second screen and the launcher's other pages. */
final class WallpaperBackdrop {
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static Bitmap cached;
    private static String cachedKey;
    private static volatile long visibleRevision;

    private WallpaperBackdrop() { }

    static synchronized void wallpaperChanged() {
        visibleRevision++;
        cached = null;
        cachedKey = null;
    }

    static void fromHome(Context context, Bitmap frame, String source) {
        if (frame == null || frame.isRecycled() || !source.equals(sourceKey(context))) return;
        Bitmap copy;
        try { copy = frame.copy(Bitmap.Config.ARGB_8888, false); }
        catch (OutOfMemoryError exhausted) { return; }
        if (copy == null) return;
        synchronized (WallpaperBackdrop.class) {
            if (!source.equals(sourceKey(context))) {
                copy.recycle();
                return;
            }
            cached = copy;
            cachedKey = source;
        }
    }

    static void prepare(Context context) {
        Context app = context.getApplicationContext();
        String wanted = sourceKey(context);
        synchronized (WallpaperBackdrop.class) {
            if (wanted.equals(cachedKey) && cached != null) return;
        }
        WORKER.execute(() -> {
            Bitmap result = decode(app);
            if (result == null) return;
            synchronized (WallpaperBackdrop.class) {
                if (!wanted.equals(sourceKey(app)) || (wanted.equals(cachedKey) && cached != null)) {
                    result.recycle();
                    return;
                }
                cached = result;
                cachedKey = wanted;
            }
        });
    }

    static void apply(Activity activity, View target) {
        request(activity, target, (view, bitmap) -> show(view, bitmap, false));
    }

    static void applyOverlay(Activity activity, View target) {
        request(activity, target, (view, bitmap) -> show(view, bitmap, true));
    }

    static void applyImage(Activity activity, ImageView target) {
        request(activity, target, ImageView::setImageBitmap);
    }

    private static final class Main {
        private static final Handler HANDLER = new Handler(Looper.getMainLooper());
    }

    private static <T extends View> void request(Activity activity, T target, BiConsumer<T, Bitmap> show) {
        Context app = activity.getApplicationContext();
        WeakReference<Activity> owner = new WeakReference<>(activity);
        WeakReference<T> view = new WeakReference<>(target);
        Object token = new Object();
        target.setTag(R.id.wallpaper_backdrop_request, token);
        long revision = visibleRevision;
        WORKER.execute(() -> {
            SharedPreferences settings = app.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE);
            long sourceVersion = settings.getLong(Config.SETTINGS_REVISION_KEY, 0);
            Bitmap bitmap = load(app, revision);
            if (bitmap == null) return;
            // Posting on View before it is attached can enqueue on the worker on old Android.
            postIfCurrent(Main.HANDLER::post, view, current -> {
                Activity page = owner.get();
                return page != null && !page.isDestroyed() && !page.isFinishing()
                        && matchesRequest(token, current.getTag(R.id.wallpaper_backdrop_request), revision, visibleRevision,
                        sourceVersion, settings.getLong(Config.SETTINGS_REVISION_KEY, 0));
            }, current -> show.accept(current, bitmap));
        });
    }

    // Selecting a newly downloaded default bumps the in-memory settings revision even if Home is paused.
    static boolean matchesRequest(Object token, Object current, long revision, long visible,
                                  long sourceVersion, long currentSourceVersion) {
        return token == current && revision == visible && sourceVersion == currentSourceVersion;
    }

    static <T> void postIfCurrent(Executor main, WeakReference<T> target, Predicate<T> current, Consumer<T> show) {
        main.execute(() -> {
            T view = target.get();
            if (view != null && current.test(view)) show.accept(view);
        });
    }

    private static Bitmap load(Context app, long revision) {
        if (revision != visibleRevision) return null;
        String wanted = sourceKey(app);
        Bitmap ready = shared(wanted);
        if (ready != null) return ready;
        Bitmap decoded = decode(app);
        if (decoded == null) return null;
        synchronized (WallpaperBackdrop.class) {
            if (revision != visibleRevision || !wanted.equals(sourceKey(app))) {
                decoded.recycle();
                return null;
            }
            cached = decoded;
            cachedKey = wanted;
            return decoded;
        }
    }

    private static synchronized Bitmap shared(String wanted) {
        return cached != null && wanted.equals(cachedKey) && !cached.isRecycled()
                ? cached : null;
    }

    private static void show(View target, Bitmap bitmap, boolean overlay) {
        BitmapDrawable picture = new BitmapDrawable(target.getResources(), bitmap);
        picture.setGravity(Gravity.FILL);
        if (overlay) picture.setAlpha(200);
        // Below Android 5.0 a LayerDrawable reports (zero) padding, and setBackground then replaces the page's
        // own padding with it: keep the padding the layout gave.
        int left = target.getPaddingLeft(), top = target.getPaddingTop();
        int right = target.getPaddingRight(), bottom = target.getPaddingBottom();
        target.setBackground(new LayerDrawable(new android.graphics.drawable.Drawable[]{
                picture, new ColorDrawable(overlay ? 0x18000000 : 0x50000000)}));
        target.setPadding(left, top, right, bottom);
    }

    static String sourceKey(Context context) {
        String selected = BundledWallpapers.selected(context);
        long revision = context.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE)
                .getLong(Config.SETTINGS_REVISION_KEY, 0);
        File directory = Config.dir(context);
        File local = directory == null ? null : new File(directory, Config.WALLPAPER_NAME);
        String file = local == null ? "" : local.lastModified() + ":" + local.length();
        if (UserWallpaper.isImage(selected)) local = UserWallpaper.image(context, selected);
        if (UserWallpaper.isVideo(selected)) local = UserWallpaper.videoPreview(context, selected);
        if (local != null) file += ':' + local.lastModified() + ":" + local.length();
        return selected + ':' + revision + ':' + visibleRevision + ':' + file;
    }

    private static Bitmap decode(Context context) {
        try {
            return WallpaperBlur.fromSource(context, WallpaperThumbnail.Source.current(context));
        } catch (Exception | OutOfMemoryError ignored) { return null; }
    }
}
