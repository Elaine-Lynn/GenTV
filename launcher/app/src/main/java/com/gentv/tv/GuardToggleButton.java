package com.gentv.tv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.widget.CompoundButton;

/** TV switch shared by the remote and Home setup dialogs. */
final class GuardToggleButton extends CompoundButton {
    static final int WIDTH_DP = 36;
    static final int HEIGHT_DP = 20;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF track = new RectF();
    private ValueAnimator animator;
    private float position;
    private boolean ready, motion, rowFocused;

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
        setMeasuredDimension(resolveSize(dp(WIDTH_DP), width), resolveSize(dp(HEIGHT_DP), height));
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
        float height = Math.min(getHeight(), dp(HEIGHT_DP));
        float width = Math.min(getWidth(), dp(WIDTH_DP));
        float left = (getWidth() - width) / 2f, top = (getHeight() - height) / 2f;
        float radius = height / 2f;
        boolean checked = isChecked();
        track.set(left, top, left + width, top + height);
        paint.setColor(trackColor(checked, rowFocused));
        canvas.drawRoundRect(track, radius, radius, paint);
        if (!checked) {
            float strokeWidth = dp(1);
            float inset = strokeWidth / 2f;
            track.inset(inset, inset);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(strokeWidth);
            paint.setColor(trackStrokeColor(rowFocused));
            float strokeRadius = Math.max(0f, radius - inset);
            canvas.drawRoundRect(track, strokeRadius, strokeRadius, paint);
            paint.setStyle(Paint.Style.FILL);
        }
        float progress = thumbPosition(position, getLayoutDirection() == LAYOUT_DIRECTION_RTL);
        float x = left + radius + (width - height) * progress;
        paint.setColor(thumbColor(checked, rowFocused));
        canvas.drawCircle(x, top + radius, Math.max(0f, radius - dp(2)), paint);
    }

    void followRowFocus(View row) {
        View.OnFocusChangeListener previous = row.getOnFocusChangeListener();
        row.setOnFocusChangeListener((view, focused) -> {
            if (previous != null) previous.onFocusChange(view, focused);
            rowFocused = focused;
            invalidate();
        });
        rowFocused = row.isFocused();
        invalidate();
    }

    static int trackColor(boolean checked, boolean focused) {
        if (checked) return 0xFF2FC66B;
        return focused ? 0xFFD1D7E2 : 0x38FFFFFF;
    }

    static int trackStrokeColor(boolean focused) {
        return focused ? 0x1A000000 : 0x26FFFFFF;
    }

    static int thumbColor(boolean checked, boolean focused) {
        return checked || focused ? Color.WHITE : 0xD8FFFFFF;
    }

    static float thumbPosition(float position, boolean rtl) { return rtl ? 1f - position : position; }

    @Override protected void onDetachedFromWindow() {
        if (animator != null) animator.cancel();
        super.onDetachedFromWindow();
    }
    private int dp(int size) { return Math.round(size * getResources().getDisplayMetrics().density); }
}
