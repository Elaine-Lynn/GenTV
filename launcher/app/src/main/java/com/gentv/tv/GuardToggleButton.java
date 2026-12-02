package com.gentv.tv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.widget.CompoundButton;

/** Fixed switch geometry: the thumb is always drawn as a circle, independent of the TV theme. */
final class GuardToggleButton extends CompoundButton {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF track = new RectF();
    private ValueAnimator animator;
    private float position;
    private boolean ready, motion;

    GuardToggleButton(Context context) {
        super(context);
        setButtonDrawable((android.graphics.drawable.Drawable) null);
        setBackgroundColor(Color.TRANSPARENT);
        setPadding(0, 0, 0, 0);
        Config config = Config.load(context);
        motion = config.animations && !config.reducedMotion;
        position = isChecked() ? 1f : 0f;
        ready = true;
        CompatApi.disableDefaultFocusHighlight(this);
    }

    @Override protected void onMeasure(int width, int height) {
        setMeasuredDimension(resolveSize(dp(54), width), resolveSize(dp(30), height));
    }

    @Override public void setChecked(boolean checked) {
        boolean changed = checked != isChecked();
        super.setChecked(checked);
        if (!ready) return;
        if (animator != null) animator.cancel();
        float target = checked ? 1f : 0f;
        if (changed && motion && getWidth() > 0) {
            animator = ValueAnimator.ofFloat(position, target);
            animator.setDuration(160);
            animator.setInterpolator(CompatApi.easeOut());
            animator.addUpdateListener(value -> { position = (Float) value.getAnimatedValue(); invalidate(); });
            animator.start();
        } else { position = target; invalidate(); }
    }

    @Override protected void onDraw(Canvas canvas) {
        float height = Math.min(getHeight(), dp(30));
        float width = Math.min(getWidth(), dp(54));
        float left = (getWidth() - width) / 2f, top = (getHeight() - height) / 2f;
        track.set(left, top, left + width, top + height);
        paint.setColor(isChecked() ? 0xff4c9de8 : 0xff657183);
        canvas.drawRoundRect(track, height / 2f, height / 2f, paint);
        float progress = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? 1f - position : position;
        float x = left + height / 2f + (width - height) * progress;
        paint.setColor(Color.WHITE);
        canvas.drawCircle(x, top + height / 2f, height / 2f - dp(3), paint);
    }

    @Override protected void onDetachedFromWindow() {
        if (animator != null) animator.cancel();
        super.onDetachedFromWindow();
    }
    private int dp(int size) { return Math.round(size * getResources().getDisplayMetrics().density); }
}
