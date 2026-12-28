package com.gentv.tv;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.util.DisplayMetrics;
import android.util.LruCache;
import android.util.TypedValue;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ConcurrentHashMap;
import android.os.Handler;
import android.os.Looper;

/** Bitmap banners stay encoded until drawn; entries retain only resource IDs and small headers. */
final class AppBannerCache {
    private final Context context;
    private final Map<String, WeakReference<Resources>> packages = new ConcurrentHashMap<>();
    private final Map<String, Source> headers = new ConcurrentHashMap<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> pixels;
    /** Decodes banners ahead of their first draw (prefetch); its one thread ends when it has been idle a while. */
    private final ThreadPoolExecutor prefetcher = new ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(), work -> new Thread(work, "GenTV-banners"));
    /** Counts trim() and clear(): a prefetch queued before either one is dropped instead of refilling the cache. */
    private volatile int generation;
    private volatile int targetWidth;
    private volatile int decoded;

    AppBannerCache(Context context, int width) {
        this.context = context.getApplicationContext();
        targetWidth = width;
        pixels = new LruCache<String, Bitmap>(BannerArtSize.cacheBytes(Runtime.getRuntime().maxMemory())) {
            @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
        };
        prefetcher.allowCoreThreadTimeOut(true);
    }

    void width(int width) { targetWidth = width; }

    /** Resource loading belongs to the app loader/prefetch worker, never Drawable.draw(). */
    private Resources resources(String pkg) throws PackageManager.NameNotFoundException {
        WeakReference<Resources> cached = packages.get(pkg);
        Resources resources = cached == null ? null : cached.get();
        if (resources == null) {
            Context app = context.createPackageContext(pkg, 0);
            Configuration config = new Configuration(app.getResources().getConfiguration());
            // Keep the old resource variant; do not keep every installed app's AssetManager alive.
            config.densityDpi = Math.max(DisplayMetrics.DENSITY_XHIGH,
                    context.getResources().getDisplayMetrics().densityDpi);
            resources = app.createConfigurationContext(config).getResources();
            packages.put(pkg, new WeakReference<>(resources));
        }
        return resources;
    }

    Drawable resource(ResolveInfo info, int id) {
        if (id == 0) return null;
        try {
            String pkg = info.activityInfo.packageName;
            Resources resources = resources(pkg);
            String key = pkg + ":" + id;
            Source source = headers.get(key);
            if (source == null) {
                TypedValue value = new TypedValue();
                resources.getValue(id, value, true);
                if (value.string != null && value.string.toString().endsWith(".9.png"))
                    return android.os.Build.VERSION.SDK_INT >= 21
                            ? resources.getDrawable(id, null) : resources.getDrawable(id);
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                try (InputStream stream = resources.openRawResource(id)) {
                    BitmapFactory.decodeStream(stream, null, bounds);
                }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || "image/gif".equals(bounds.outMimeType)) {
                    // XML/vector/shape banners have no bitmap header and remain ordinary drawables.
                    return android.os.Build.VERSION.SDK_INT >= 21
                            ? resources.getDrawable(id, null) : resources.getDrawable(id);
                }
                source = new Source(key, pkg, id, bounds.outWidth, bounds.outHeight,
                        "image/jpeg".equals(bounds.outMimeType));
                headers.put(key, source);
            }
            return new LazyBanner(this, source);
        } catch (Exception | OutOfMemoryError unavailable) {
            return null;
        }
    }

    private Bitmap cached(Source source) {
        return pixels.get(source.key + ":" + Math.min(source.width, targetWidth));
    }

    private Bitmap bitmap(Source source, int queuedIn) {
        int width = Math.min(source.width, targetWidth);
        String key = source.key + ":" + width;
        Bitmap cached = pixels.get(key);
        if (cached != null) return cached;
        try {
            int height = BannerArtSize.height(source.width, source.height, width);
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inScaled = false;
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            options.inSampleSize = BannerArtSize.sample(source.width, source.height, width, height);
            Bitmap bitmap;
            try (InputStream stream = resources(source.pkg).openRawResource(source.id)) {
                bitmap = BitmapFactory.decodeStream(stream, null, options);
            }
            if (bitmap == null) return null;
            if (bitmap.getWidth() > width || bitmap.getHeight() > height) {
                Bitmap sized = Bitmap.createScaledBitmap(bitmap, width, height, true);
                if (sized != bitmap) bitmap.recycle(); // Not published to a view or renderer yet.
                bitmap = sized;
            }
            decoded++;
            if (queuedIn == generation) pixels.put(key, bitmap);
            return bitmap;
        } catch (Exception | OutOfMemoryError unavailable) {
            return null;
        }
    }

    /**
     * Decodes a banner's pixels on a background thread, so the first draw of a tile that scrolls into view finds
     * them in the cache. Drawing a tile for the first time otherwise loads the app's resources and decodes its
     * banner on the UI thread: on an Amlogic box the first move from the dock into the grid spent 35-50 ms a frame
     * on that and dropped the frames the move starts with. Anything but a lazy banner of this cache is ignored.
     */
    void prefetch(Drawable drawable) {
        if (!(drawable instanceof LazyBanner) || ((LazyBanner) drawable).cache != this) return;
        ((LazyBanner) drawable).request();
    }

    /** Resolves a lazy Home banner on an image worker before rendering it into a list bitmap. */
    static Drawable forWorkerRender(Drawable drawable) {
        if (!(drawable instanceof LazyBanner)) return drawable;
        LazyBanner banner = (LazyBanner) drawable;
        AppBannerCache cache = banner.cache;
        Bitmap bitmap = cache.bitmap(banner.source, cache.generation);
        return bitmap == null ? null : new BitmapDrawable(cache.context.getResources(), bitmap);
    }

    void trim() {
        generation++;
        // Display lists can still reference these pixels; eviction must not recycle a rendered bitmap.
        pixels.evictAll();
    }

    void clear() {
        trim();
        headers.clear();
        packages.clear();
    }

    String stats() {
        return "bytes=" + pixels.size() + " limit=" + pixels.maxSize() + " decodes=" + decoded
                + " headers=" + headers.size() + " targetWidth=" + targetWidth;
    }

    private static final class Source {
        final String key, pkg;
        final int id, width, height;
        final boolean opaque;
        Source(String key, String pkg, int id, int width, int height, boolean opaque) {
            this.key = key; this.pkg = pkg; this.id = id;
            this.width = width; this.height = height; this.opaque = opaque;
        }
    }

    private static final class LazyBanner extends Drawable {
        private final AppBannerCache cache;
        private final Source source;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private boolean loading;
        private int failedGeneration = -1, failedWidth = -1;
        LazyBanner(AppBannerCache cache, Source source) { this.cache = cache; this.source = source; }
        @Override public int getIntrinsicWidth() { return source.width; }
        @Override public int getIntrinsicHeight() { return source.height; }
        @Override public int getOpacity() {
            return source.opaque && paint.getAlpha() == 255 && paint.getColorFilter() == null
                    ? PixelFormat.OPAQUE : PixelFormat.TRANSLUCENT;
        }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
        @Override public void draw(Canvas canvas) {
            Bitmap bitmap = cache.cached(source);
            if (bitmap != null) canvas.drawBitmap(bitmap, null, getBounds(), paint);
            else request();
        }
        private void request() {
            if (loading || cache.cached(source) != null
                    || failedGeneration == cache.generation && failedWidth == cache.targetWidth) return;
            loading = true;
            int queuedIn = cache.generation, width = cache.targetWidth;
            cache.prefetcher.execute(() -> {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                Bitmap decoded = queuedIn == cache.generation ? cache.bitmap(source, queuedIn) : null;
                MAIN.post(() -> {
                    loading = false;
                    if (queuedIn != cache.generation) { invalidateSelf(); return; }
                    if (decoded == null) { failedGeneration = queuedIn; failedWidth = width; }
                    invalidateSelf();
                });
            });
        }
        @Override public ConstantState getConstantState() {
            return new ConstantState() {
                @Override public Drawable newDrawable() { return new LazyBanner(cache, source); }
                @Override public Drawable newDrawable(Resources resources) { return newDrawable(); }
                @Override public int getChangingConfigurations() { return 0; }
            };
        }
    }
}
