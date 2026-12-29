package com.gentv.tv;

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
    private final ToggleMotion switchMotion;
    private final boolean motion;
    private boolean rowFocused;

    GuardToggleButton(Context context) {
        super(context);
        setButtonDrawable((android.graphics.drawable.Drawable) null);
        setBackgroundColor(Color.TRANSPARENT);
        setPadding(0, 0, 0, 0);
        Config config = Config.load(context);
        motion = Motion.animateHome(config.animations, config.reducedMotion);
        switchMotion = new ToggleMotion(this, isChecked());
        CompatApi.disableDefaultFocusHighlight(this);
    }

    @Override protected void onMeasure(int width, int height) {
        setMeasuredDimension(resolveSize(dp(WIDTH_DP), width), resolveSize(dp(HEIGHT_DP), height));
    }

    @Override public void setChecked(boolean checked) {
        if (checked == isChecked()) return;
        super.setChecked(checked);
        // CompoundButton can call this from its constructor or a listener can change the value again.
        if (switchMotion != null) switchMotion.setChecked(isChecked(), motion);
    }

    @Override protected void onDraw(Canvas canvas) {
        float height = Math.min(getHeight(), dp(HEIGHT_DP));
        float width = Math.min(getWidth(), dp(WIDTH_DP));
        float left = (getWidth() - width) / 2f, top = (getHeight() - height) / 2f;
        track.set(left, top, left + width, top + height);
        ToggleAppearance.draw(canvas, paint, track, dp(1), Math.max(0f, height / 2f - dp(2)),
                switchMotion.progress(), getLayoutDirection() == LAYOUT_DIRECTION_RTL, rowFocused);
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

    @Override protected void onDetachedFromWindow() {
        switchMotion.finish();
        super.onDetachedFromWindow();
    }
    private int dp(int size) { return Math.round(size * getResources().getDisplayMetrics().density); }
}
