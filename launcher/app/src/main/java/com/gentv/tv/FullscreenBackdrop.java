package com.gentv.tv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.widget.FrameLayout;

import androidx.core.graphics.ColorUtils;

/** Draws the shared window snapshot and scrim below a dialog's sharp content. */
class FullscreenBackdrop extends FrameLayout {
    static final int SCRIM = 0x57080A10;
    private final Paint blur = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF bounds = new RectF();
    private final int fallbackScrim;
    private DialogBackdrop.Frame frame;
    private boolean drawn;
    private ValueAnimator fade;
    private float blurFraction;
    private Runnable releaseCapture;
    private Runnable firstDrawWork;

    FullscreenBackdrop(Context context, int fallbackScrim) {
        super(context);
        this.fallbackScrim = fallbackScrim;
        setWillNotDraw(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void bindCapture(Runnable releaseCapture) {
        this.releaseCapture = releaseCapture;
    }

    void afterFirstDraw(Runnable work) {
        if (drawn) post(work);
        else firstDrawWork = work;
    }

    @Override protected void onDetachedFromWindow() {
        clearFrame();
        super.onDetachedFromWindow();
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        bounds.set(0, 0, width, height);
    }

    @Override protected void onDraw(Canvas canvas) {
        drawn = true;
        if (firstDrawWork != null) {
            post(firstDrawWork);
            firstDrawWork = null;
        }
        if (frame == null) {
            canvas.drawColor(fallbackScrim);
        } else {
            blur.setAlpha(Math.round(255f * blurFraction));
            frame.draw(this, canvas, bounds, 0, blur);
            canvas.drawColor(blurFraction == 1f ? SCRIM : ColorUtils.blendARGB(fallbackScrim, SCRIM, blurFraction));
        }
    }

    void setFrame(DialogBackdrop.Frame frame) {
        if (releaseCapture == null || this.frame == frame) return;
        boolean fadeIn = drawn && this.frame == null && frame != null && MotionPreferences.systemAnimations(getContext());
        stopFade();
        this.frame = frame;
        blurFraction = fadeIn ? 0f : 1f;
        if (fadeIn) {
            fade = ValueAnimator.ofFloat(0f, 1f);
            fade.setDuration(Motion.BLUR_IN_MS);
            fade.addUpdateListener(animator -> {
                blurFraction = (float) animator.getAnimatedValue();
                invalidate();
            });
            fade.start();
        }
        invalidate();
    }

    void clearFrame() {
        Runnable release = releaseCapture;
        releaseCapture = null;
        firstDrawWork = null;
        stopFade();
        frame = null;
        drawn = false;
        if (release != null) release.run();
        invalidate();
    }

    private void stopFade() {
        if (fade == null) return;
        fade.cancel();
        fade = null;
    }
}
