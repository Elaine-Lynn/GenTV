package com.gentv.tv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;

/**
 * One screensaver as it looks on the TV, at any 16:9 size: its picture plus the clock that screensaver really draws,
 * showing the real time. The large preview crossfades between pictures; a card shows its picture alone.
 */
final class ScreensaverPictureView extends View {
    private static final long FADE_MS = 420, DRIFT_MS = 16_000, DRIFT_DELAY_MS = 1_200;
    private final Paint image = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final RectF frame = new RectF(), glyph = new RectF();
    private final Typeface thin = Typeface.create("sans-serif-thin", Typeface.NORMAL);
    private final Typeface light = Typeface.create("sans-serif-light", Typeface.NORMAL);
    private final boolean large;
    private final String place;
    private ScreensaverLook look, previousLook;
    private Bitmap picture, previousPicture;
    private float progress = 1f, drift;
    private ValueAnimator fade, drifting;
    private float dim;

    /** @param place the caption under the aerial clock; null for a card, which shows no time */
    ScreensaverPictureView(Context context, String place) {
        super(context);
        this.place = place;
        large = place != null;
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        text.setColor(Color.WHITE);
    }

    void show(ScreensaverLook next, Bitmap bitmap, boolean animate) {
        if (fade != null) fade.cancel();
        previousLook = look;
        previousPicture = picture;
        look = next;
        picture = bitmap;
        if (!animate || previousLook == null) {
            progress = 1f;
            previousLook = null;
            previousPicture = null;
            invalidate();
            return;
        }
        progress = 0f;
        fade = ValueAnimator.ofFloat(0f, 1f);
        fade.setDuration(FADE_MS);
        fade.setInterpolator(CompatApi.easeOut());
        fade.addUpdateListener(animation -> {
            progress = (Float) animation.getAnimatedValue();
            if (progress >= 1f) { previousLook = null; previousPicture = null; }
            invalidate();
        });
        fade.start();
    }

    /** The black the flip clock lays over its screen at the chosen brightness. */
    void setDim(float value) {
        if (dim == value) return;
        dim = value;
        invalidate();
    }

    /** The aerial preview moves slowly forward, as its videos do. */
    void setDrifting(boolean moving) {
        if (moving == (drifting != null)) return;
        if (!moving) {
            drifting.cancel();
            drifting = null;
            return;
        }
        drifting = ValueAnimator.ofFloat(0f, 1f);
        drifting.setDuration(DRIFT_MS);
        // A late frame while the page opens leaves the renderer one frame behind until the picture rests once.
        // Motion that never stops would keep it behind, so it starts after the page has settled.
        drifting.setStartDelay(DRIFT_DELAY_MS);
        drifting.setRepeatCount(ValueAnimator.INFINITE);
        drifting.setRepeatMode(ValueAnimator.REVERSE);
        drifting.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
        drifting.addUpdateListener(animation -> {
            drift = (Float) animation.getAnimatedValue();
            if (look == ScreensaverLook.AERIAL || previousLook == ScreensaverLook.AERIAL) invalidate();
        });
        drifting.start();
    }

    void release() {
        if (fade != null) fade.cancel();
        setDrifting(false);
        picture = previousPicture = null;
    }

    @Override protected void onDetachedFromWindow() {
        if (fade != null) fade.cancel();
        setDrifting(false);
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas canvas) {
        if (look == null) return;
        frame.set(0, 0, getWidth(), getHeight());
        if (previousLook != null) drawLook(canvas, previousLook, previousPicture);
        if (progress >= 1f) drawLook(canvas, look, picture);
        else {
            int layer = CompatApi.saveLayerAlpha(canvas, getWidth(), getHeight(), Math.round(255 * progress));
            drawLook(canvas, look, picture);
            canvas.restoreToCount(layer);
        }
    }

    private void drawLook(Canvas canvas, ScreensaverLook scene, Bitmap bitmap) {
        float h = getHeight();
        boolean ready = scene != ScreensaverLook.OFF && bitmap != null && !bitmap.isRecycled();
        if (!ready) {
            fill.setColor(Color.BLACK);   // a shader is drawn at its paint's opacity
            fill.setShader(new LinearGradient(0, 0, getWidth(), h, 0xFF141A25, 0xFF07090E, Shader.TileMode.CLAMP));
            canvas.drawRect(frame, fill);
            fill.setShader(null);
        }
        if (scene == ScreensaverLook.OFF) { drawOff(canvas); return; }
        if (ready) {
            canvas.save();
            canvas.clipRect(frame);
            if (large && scene == ScreensaverLook.AERIAL) {
                float zoom = 1f + .07f * drift;
                canvas.scale(zoom, zoom, getWidth() * .58f, h * .42f);
            }
            canvas.drawBitmap(bitmap, null, frame, image);
            canvas.restore();
        }
        if (!large) return;
        if (scene == ScreensaverLook.AERIAL) drawAerialClock(canvas, h);
        else if (scene == ScreensaverLook.WALLPAPER) drawWallpaperClock(canvas, h);
        else if (dim > 0f) {
            fill.setColor(Color.argb(Math.round(255 * dim), 0, 0, 0));
            canvas.drawRect(frame, fill);
        }
    }

    /** As ScreensaverInfo places it: lower left, thin, with the place underneath. */
    private void drawAerialClock(Canvas canvas, float h) {
        float x = getWidth() * .055f;
        text.setTypeface(thin);
        text.setTextSize(h * .125f);
        text.setShadowLayer(h * .012f, 0, h * .003f, 0x80000000);
        canvas.drawText(now(getResources().getString(R.string.clock_24_hour)), x, h * .835f, text);
        text.setTypeface(light);
        text.setTextSize(h * .04f);
        canvas.drawText(place, x, h * .915f, text);
    }

    /** Home's wallpaper view keeps a small clock in the top corner. */
    private void drawWallpaperClock(Canvas canvas, float h) {
        text.setTypeface(Typeface.DEFAULT);
        text.setTextSize(h * .052f);
        text.setShadowLayer(h * .012f, 0, h * .003f, 0x99000000);
        canvas.drawText(now(android.text.format.DateFormat.is24HourFormat(getContext())
                        ? getResources().getString(R.string.clock_24_hour) : "h:mm"),
                getWidth() * .052f, h * .105f, text);
    }

    private static String now(String format) {
        return android.text.format.DateFormat.format(format, System.currentTimeMillis()).toString();
    }

    /** A dark screen with one reflection across its glass and a power mark. */
    private void drawOff(Canvas canvas) {
        float w = getWidth(), h = getHeight(), r = h * (large ? .075f : .15f);
        fill.setShader(new LinearGradient(0, 0, w * .72f, h * .9f,
                new int[]{0x1CFFFFFF, 0x0AFFFFFF, 0x00FFFFFF, 0x00FFFFFF}, new float[]{0f, .42f, .425f, 1f},
                Shader.TileMode.CLAMP));
        canvas.drawRect(frame, fill);
        fill.setShader(null);
        fill.setStyle(Paint.Style.STROKE);
        fill.setStrokeCap(Paint.Cap.ROUND);
        fill.setStrokeWidth(r * .2f);
        fill.setColor(large ? 0x8CDCE6F2 : 0xB3DCE6F2);
        glyph.set(w / 2 - r, h / 2 - r, w / 2 + r, h / 2 + r);
        canvas.drawArc(glyph, -52, 284, false, fill);
        canvas.drawLine(w / 2, h / 2 - r * 1.18f, w / 2, h / 2 - r * .12f, fill);
        fill.setStyle(Paint.Style.FILL);
    }
}
