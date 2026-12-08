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
import android.graphics.drawable.Drawable;
import android.util.DisplayMetrics;
import android.util.LruCache;
import android.util.TypedValue;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;

/** Bitmap banners stay encoded until drawn; entries retain only resource IDs and small headers. */
final class AppBannerCache {
    private final Context context;
    private final Map<String, WeakReference<Resources>> packages = new HashMap<>();
    private final Map<String, Source> headers = new HashMap<>();
    private final LruCache<String, Bitmap> pixels;
    private int targetWidth;
    private int decoded;

    AppBannerCache(Context context, int width) {
        this.context = context.getApplicationContext();
        targetWidth = width;
        pixels = new LruCache<String, Bitmap>(BannerArtSize.cacheBytes(Runtime.getRuntime().maxMemory())) {
            @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
        };
    }

    void width(int width) { targetWidth = width; }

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

    private Bitmap bitmap(Source source) {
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
            pixels.put(key, bitmap);
            return bitmap;
        } catch (Exception | OutOfMemoryError unavailable) {
            return null;
        }
    }

    void trim() {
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
            Bitmap bitmap = cache.bitmap(source);
            if (bitmap != null) canvas.drawBitmap(bitmap, null, getBounds(), paint);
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
