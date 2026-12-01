package com.gentv.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.view.View;
import android.view.animation.AnimationUtils;

/** A hairline ring with a comet of light orbiting it: the share-code sheet's quiet "working" mark. */
final class ShareCodeSpinner extends View {
    private static final long TURN_MS = 1150;
    private static final float TAIL_DEGREES = 150f;
    private static final int TRACK = 0x14FFFFFF;
    private static final int HEAD = ShareCodeEntryView.INK_LIGHT;

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tail = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint head = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF ring = new RectF();
    private final float stroke;
    private final boolean motion;
    private long startedAt;

    ShareCodeSpinner(Context context, float stroke, boolean motion) {
        super(context);
        this.stroke = stroke;
        this.motion = motion;
        track.setStyle(Paint.Style.STROKE);
        track.setStrokeWidth(stroke);
        track.setColor(TRACK);
        tail.setStyle(Paint.Style.STROKE);
        tail.setStrokeWidth(stroke);
        head.setColor(HEAD);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        float inset = stroke / 2f + 0.5f;
        ring.set(inset, inset, width - inset, height - inset);
        // The tail brightens towards the head, so the arc reads as motion even when it is still.
        tail.setShader(new SweepGradient(width / 2f, height / 2f,
                new int[]{HEAD & 0x00FFFFFF, HEAD & 0x00FFFFFF, HEAD, HEAD},
                new float[]{0f, 0.02f, TAIL_DEGREES / 360f, 1f}));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startedAt = AnimationUtils.currentAnimationTimeMillis();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        canvas.drawOval(ring, track);
        // Without motion the comet rests with its head at twelve o'clock.
        float angle = motion
                ? 360f * ((AnimationUtils.currentAnimationTimeMillis() - startedAt) % TURN_MS) / TURN_MS
                : -90f - TAIL_DEGREES;
        int saved = canvas.save();
        canvas.rotate(angle, cx, cy);
        canvas.drawArc(ring, 0f, TAIL_DEGREES, false, tail);
        double radians = Math.toRadians(TAIL_DEGREES);
        float radius = ring.width() / 2f;
        canvas.drawCircle(cx + (float) Math.cos(radians) * radius, cy + (float) Math.sin(radians) * radius,
                stroke * 0.85f, head);
        canvas.restoreToCount(saved);
        if (motion && isShown()) postInvalidateOnAnimation();
    }

    @Override
    protected void onVisibilityChanged(View changed, int visibility) {
        super.onVisibilityChanged(changed, visibility);
        if (motion && visibility == VISIBLE) invalidate();
    }
}
