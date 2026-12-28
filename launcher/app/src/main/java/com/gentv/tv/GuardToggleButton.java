package com.gentv.tv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.widget.CompoundButton;

/** Single-color TV switch shared by the remote and Home setup dialogs. */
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
        track.set(left, top, left + width, top + height);
        paint.setColor(trackColor(isChecked(), rowFocused));
        canvas.drawRoundRect(track, height / 2f, height / 2f, paint);
        float progress = thumbPosition(position, getLayoutDirection() == LAYOUT_DIRECTION_RTL);
        float x = left + height / 2f + (width - height) * progress;
        paint.setColor(thumbColor(isChecked(), rowFocused));
        canvas.drawCircle(x, top + height / 2f, Math.max(0f, height / 2f - dp(2)), paint);
    }

    void followRowFocus(View row) {
        View.OnFocusChangeListener previous = row.getOnFocusChangeListener();
        row.setOnFocusChangeListener((view, focused) -> {
            if (previous != null) previous.onFocusChange(view, focused);
            rowFocused = focused;
            invalidate();
        });
    }

    static int trackColor(boolean checked, boolean focused) {
        if (focused) return checked ? QuickSettingsGlass.DARK : 0xFFC5CBD2;
        return checked ? QuickSettingsGlass.LIGHT : 0x36FFFFFF;
    }

    static int thumbColor(boolean checked, boolean focused) {
        if (!checked && !focused) return 0xFFC5CAD3;
        return checked == focused ? QuickSettingsGlass.LIGHT : QuickSettingsGlass.DARK;
    }

    static float thumbPosition(float position, boolean rtl) { return rtl ? 1f - position : position; }

    @Override protected void onDetachedFromWindow() {
        if (animator != null) animator.cancel();
        super.onDetachedFromWindow();
    }
    private int dp(int size) { return Math.round(size * getResources().getDisplayMetrics().density); }
}
