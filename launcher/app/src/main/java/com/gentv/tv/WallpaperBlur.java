package com.gentv.tv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Build;

import java.io.IOException;

/** Small software copy of the selected wallpaper, blurred before it is stretched behind the app grid. */
final class WallpaperBlur {
    private static final int WIDTH = 192;
    private static final int HEIGHT = 108;
    static final int RADIUS = 5;
    static final double DIM = 0.88;

    private WallpaperBlur() { }

    static Bitmap fromSource(Context context, WallpaperThumbnail.Source source) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        source.decode(context, options);
        if (options.outWidth <= 0 || options.outHeight <= 0) return null;
        options.inJustDecodeBounds = false;
        options.inSampleSize = sampleSize(options.outWidth, options.outHeight);
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap decoded = source.decode(context, options);
        if (decoded == null) return null;
        try {
            if (source.video && WallpaperThumbnail.flat(decoded)) return null;
            return fromFrame(croppedFrame(decoded));
        } finally {
            decoded.recycle();
        }
    }

    /** Keep a small software frame before uploading the visible still to the GPU. */
    static final class Still {
        final Bitmap bitmap;
        private final Bitmap frame;

        Still(Bitmap decoded, boolean useHardware) {
            Bitmap preview = null;
            try { preview = croppedFrame(decoded); }
            catch (OutOfMemoryError ignored) { }
            frame = preview;

            Bitmap hardware = null;
            if (useHardware && Build.VERSION.SDK_INT >= 26) {
                try { hardware = decoded.copy(Bitmap.Config.HARDWARE, false); }
                catch (OutOfMemoryError ignored) { }
            }
            bitmap = hardware == null ? decoded : hardware;
            if (bitmap != decoded) decoded.recycle();
        }

        Bitmap frameForBlur() {
            return frame == null ? null : frame.copy(Bitmap.Config.ARGB_8888, true);
        }

        void recycle() {
            bitmap.recycle();
            if (frame != null) frame.recycle();
        }
    }

    private static Bitmap croppedFrame(Bitmap source) {
        int[] crop = WallpaperThumbnail.coverCrop(source.getWidth(), source.getHeight(), WIDTH, HEIGHT);
        Bitmap frame = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888);
        new Canvas(frame).drawBitmap(source,
                new Rect(crop[0], crop[1], crop[0] + crop[2], crop[1] + crop[3]),
                new Rect(0, 0, WIDTH, HEIGHT), new Paint(Paint.FILTER_BITMAP_FLAG));
        return frame;
    }

    static Bitmap fromFrame(Bitmap frame) {
        return blurDecoded(frame);
    }

    /** The cached video sample can also be on screen or in use by the thumbnail worker. */
    static Bitmap fromSharedFrame(Bitmap frame) {
        return blurDecoded(frame, WIDTH, HEIGHT, RADIUS, DIM, false);
    }

    /** A gentler blur for other app tiles while their long-press menu is open. */
    static Bitmap menuFrame(Bitmap frame) {
        return blurDecoded(frame, frame.getWidth(), frame.getHeight(), 2, 1.0);
    }

    private static int sampleSize(int width, int height) {
        int sample = 1;
        while (width / (sample * 2) >= WIDTH && height / (sample * 2) >= HEIGHT)
            sample *= 2;
        return sample;
    }

    private static Bitmap blurDecoded(Bitmap source) {
        return blurDecoded(source, WIDTH, HEIGHT, RADIUS, DIM);
    }

    private static Bitmap blurDecoded(Bitmap source, int width, int height, int radius, double dim) {
        return blurDecoded(source, width, height, radius, dim, true);
    }

    private static Bitmap blurDecoded(Bitmap source, int width, int height, int radius, double dim,
                                      boolean takeOwnership) {
        if (source == null) return null;
        Bitmap small = Bitmap.createScaledBitmap(source, width, height, true);
        if (takeOwnership && small != source) source.recycle();
        int[] input = new int[width * height];
        int[] temp = new int[input.length];
        int[] output = new int[input.length];
        small.getPixels(input, 0, width, 0, 0, width, height);
        double[] weights = new double[radius + 1];
        double sum = 0;
        for (int i = 0; i <= radius; i++) {
            weights[i] = Math.exp(-i * i / (radius == RADIUS ? 18.0 : 8.0));
            sum += weights[i] * (i == 0 ? 1 : 2);
        }
        for (int i = 0; i <= radius; i++) weights[i] /= sum;
        pass(input, temp, width, height, weights, true, dim);
        pass(temp, output, width, height, weights, false, dim);
        boolean shared = !takeOwnership && small == source;
        Bitmap result = !shared && small.isMutable() ? small : small.copy(Bitmap.Config.ARGB_8888, true);
        if (result == null) throw new OutOfMemoryError("No memory for the blurred wallpaper");
        if (result != small && !shared) small.recycle();
        result.setPixels(output, 0, width, 0, 0, width, height);
        return result;
    }

    private static void pass(int[] source, int[] target, int width, int height,
                             double[] weights, boolean horizontal, double dim) {
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                double red = 0, green = 0, blue = 0;
                for (int step = 1 - weights.length; step < weights.length; step++) {
                    int xx = horizontal ? Math.max(0, Math.min(width - 1, x + step)) : x;
                    int yy = horizontal ? y : Math.max(0, Math.min(height - 1, y + step));
                    int color = source[yy * width + xx];
                    double weight = weights[Math.abs(step)];
                    red += Color.red(color) * weight;
                    green += Color.green(color) * weight;
                    blue += Color.blue(color) * weight;
                }
                // A light dim keeps bright wallpapers from competing with the focused app.
                double shade = horizontal ? 1.0 : dim;
                target[y * width + x] = Color.rgb((int) (red * shade),
                        (int) (green * shade), (int) (blue * shade));
            }
        }
    }
}
