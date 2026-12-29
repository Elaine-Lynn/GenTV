package com.gentv.tv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/**
 * The wallpaper and screensaver page's background: evening blue on the left, where the words are, and on the right the
 * colours of the picture in focus, the way a TV's back light tints the wall. Everything is soft, so it is painted once into a small opaque
 * bitmap and stretched: a frame draws one layer, or two while the light changes.
 */
final class AmbientBackdropView extends View {
    static final int GLOW_WIDTH = 64, GLOW_HEIGHT = 36;
    private static final int SCENE_WIDTH = 192, SCENE_HEIGHT = 108;
    private static final int GLOW_ALPHA = 225;
    private static final long FADE_MS = 620;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF area = new RectF();
    private final boolean animate;
    private Bitmap current, previous;
    private static final Scene PLAIN = compose(null);
    private float progress = 1f;
    private ValueAnimator fade;

    AmbientBackdropView(Context context, boolean animate) {
        super(context);
        this.animate = animate;
        current = PLAIN == null ? null : PLAIN.bitmap;
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /** Crossfade to a finished scene, or return to the plain backdrop. */
    void showScene(Scene scene) {
        Scene next = scene == null ? PLAIN : scene;
        if (next == null || next.bitmap == current) return;
        if (fade != null) fade.cancel();
        previous = current;
        current = next.bitmap;
        if (!animate || !isShown()) {
            previous = null;
            progress = 1f;
            invalidate();
            return;
        }
        progress = 0f;
        fade = ValueAnimator.ofFloat(0f, 1f);
        fade.setDuration(FADE_MS);
        fade.setInterpolator(CompatApi.easeOut());
        fade.addUpdateListener(animation -> {
            progress = (Float) animation.getAnimatedValue();
            if (progress >= 1f) previous = null;
            invalidate();
        });
        fade.start();
    }

    static Scene sceneFrom(Bitmap picture) {
        Bitmap glow = glowOf(picture);
        if (glow == null) return null;
        try { return compose(glow); }
        finally { glow.recycle(); }
    }

    static final class Scene {
        final Bitmap bitmap;
        Scene(Bitmap bitmap) { this.bitmap = bitmap; }
    }

    /** Uses only worker-local drawing state. The finished scene is read-only after publication. */
    private static Scene compose(Bitmap glow) {
        try {
            Paint base = new Paint(), reach = new Paint(), shade = new Paint();
            Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
            base.setShader(new RadialGradient(SCENE_WIDTH * .14f, SCENE_HEIGHT * -.1f, SCENE_WIDTH * .82f,
                    new int[]{0xFF2C3D68, 0xFF1E2A4B, 0xFF10172B, 0xFF0A0E1B}, new float[]{0f, .34f, .72f, 1f},
                    Shader.TileMode.CLAMP));
            reach.setShader(new LinearGradient(0, 0, SCENE_WIDTH, 0, new int[]{0x00000000, 0x2E000000, 0xD0000000, 0xFF000000},
                    new float[]{.06f, .3f, .58f, .85f}, Shader.TileMode.CLAMP));
            reach.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
            // The light falls from above; text and settings at the bottom stay on near-black.
            shade.setShader(new LinearGradient(0, 0, 0, SCENE_HEIGHT, new int[]{0x1A070A14, 0x40070A14, 0xC7070A14, 0xF2070A14},
                    new float[]{0f, .42f, .78f, 1f}, Shader.TileMode.CLAMP));

            Bitmap scene = Bitmap.createBitmap(SCENE_WIDTH, SCENE_HEIGHT, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(scene);
            canvas.drawRect(0, 0, SCENE_WIDTH, SCENE_HEIGHT, base);
            if (glow != null) {
                int layer = CompatApi.saveLayerAlpha(canvas, SCENE_WIDTH, SCENE_HEIGHT, GLOW_ALPHA);
                paint.setAlpha(255);
                canvas.drawBitmap(glow, null, new Rect(0, 0, SCENE_WIDTH, SCENE_HEIGHT), paint);
                canvas.drawRect(0, 0, SCENE_WIDTH, SCENE_HEIGHT, reach);
                canvas.restoreToCount(layer);
            }
            canvas.drawRect(0, 0, SCENE_WIDTH, SCENE_HEIGHT, shade);
            return new Scene(scene);
        } catch (RuntimeException | OutOfMemoryError low) {
            return null;
        }
    }

    void release() {
        if (fade != null) fade.cancel();
        current = previous = null;
    }

    /** A small, heavily blurred copy of a software picture, or null when it cannot be read. Safe on any thread. */
    static Bitmap glowOf(Bitmap picture) {
        if (picture == null || picture.isRecycled()) return null;
        try {
            // Two steps: one jump to this size would sample a few scattered pixels instead of averaging.
            Bitmap half = scaled(picture, GLOW_WIDTH * 4, GLOW_HEIGHT * 4);
            Bitmap small = scaled(half, GLOW_WIDTH, GLOW_HEIGHT);
            half.recycle();
            int[] pixels = new int[GLOW_WIDTH * GLOW_HEIGHT];
            small.getPixels(pixels, 0, GLOW_WIDTH, 0, 0, GLOW_WIDTH, GLOW_HEIGHT);
            for (int pass = 0; pass < 3; pass++) blur(pixels, GLOW_WIDTH, GLOW_HEIGHT, 9);
            for (int i = 0; i < pixels.length; i++) pixels[i] = vivid(pixels[i]);
            small.setPixels(pixels, 0, GLOW_WIDTH, 0, 0, GLOW_WIDTH, GLOW_HEIGHT);
            return small;
        } catch (RuntimeException | OutOfMemoryError unavailable) {
            return null;
        }
    }

    private static Bitmap scaled(Bitmap source, int width, int height) {
        Bitmap result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        new Canvas(result).drawBitmap(source, null, new Rect(0, 0, width, height), new Paint(Paint.FILTER_BITMAP_FLAG));
        return result;
    }

    /** One box blur, across then down, repeating the edge pixels. */
    static void blur(int[] pixels, int width, int height, int radius) {
        int[] line = new int[Math.max(width, height)];
        for (int y = 0; y < height; y++) blurLine(pixels, y * width, 1, width, radius, line);
        for (int x = 0; x < width; x++) blurLine(pixels, x, width, height, radius, line);
    }

    private static void blurLine(int[] pixels, int start, int step, int count, int radius, int[] line) {
        for (int i = 0; i < count; i++) line[i] = pixels[start + i * step];
        int size = radius * 2 + 1, r = 0, g = 0, b = 0;
        for (int i = -radius; i <= radius; i++) {
            int pixel = line[Math.max(0, Math.min(count - 1, i))];
            r += pixel >> 16 & 255; g += pixel >> 8 & 255; b += pixel & 255;
        }
        for (int i = 0; i < count; i++) {
            pixels[start + i * step] = 0xFF000000 | r / size << 16 | g / size << 8 | b / size;
            int in = line[Math.min(count - 1, i + radius + 1)], out = line[Math.max(0, i - radius)];
            r += (in >> 16 & 255) - (out >> 16 & 255);
            g += (in >> 8 & 255) - (out >> 8 & 255);
            b += (in & 255) - (out & 255);
        }
    }

    /** More colour and less light: a white picture must not turn the page grey and wash out its text. */
    static int vivid(int pixel) {
        int r = pixel >> 16 & 255, g = pixel >> 8 & 255, b = pixel & 255;
        // Wood, sand and lamp light turn to olive once darkened; leaning them towards red keeps them warm.
        if (r >= g && g > b) g -= Math.round((g - b) * .34f);
        float grey = r * .299f + g * .587f + b * .114f;
        float gain = grey > 96f ? 96f / grey : 1f;
        // Grey has no colour to lend, only haze.
        int most = Math.max(r, Math.max(g, b)), least = Math.min(r, Math.min(g, b));
        gain *= most == 0 ? 1f : .45f + .55f * Math.min(1f, (most - least) * 3f / most);
        return 0xFF000000 | channel(r, grey, gain) << 16 | channel(g, grey, gain) << 8 | channel(b, grey, gain);
    }

    private static int channel(int value, float grey, float gain) {
        return Math.max(0, Math.min(255, Math.round((grey + (value - grey) * 1.7f) * gain)));
    }

    @Override protected void onDraw(Canvas canvas) {
        area.set(0, 0, getWidth(), getHeight());
        if (current == null) { canvas.drawColor(0xFF06080C); return; }
        if (previous != null) {
            paint.setAlpha(255);
            canvas.drawBitmap(previous, null, area, paint);
        }
        paint.setAlpha(previous == null ? 255 : Math.round(255 * progress));
        canvas.drawBitmap(current, null, area, paint);
    }

    @Override protected void onDetachedFromWindow() {
        if (fade != null) fade.cancel();
        super.onDetachedFromWindow();
    }
}
