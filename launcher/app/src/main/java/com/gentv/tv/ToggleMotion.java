package com.gentv.tv;

import android.animation.ValueAnimator;
import android.view.View;

/** Shares the same animated progress between switch renderers and keeps reversals continuous. */
final class ToggleMotion {
    private final View view;
    private ValueAnimator animator;
    private float start;
    private float target;
    private float progress;

    ToggleMotion(View view, boolean checked) {
        ToggleAppearance.prepareColors();
        this.view = view;
        target = progress = checked ? 1f : 0f;
    }

    float progress() { return progress; }

    void setChecked(boolean checked, boolean animate) {
        float next = checked ? 1f : 0f;
        if (next == target) return;
        target = next;
        if (!animate || view.getWindowToken() == null || view.getWidth() == 0) {
            finish();
            return;
        }
        if (animator == null) {
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(220);
            animator.setInterpolator(CompatApi.easeOut());
            animator.addUpdateListener(animation -> {
                progress = start + (target - start) * animation.getAnimatedFraction();
                view.invalidate();
            });
        } else animator.cancel();
        start = progress;
        animator.setCurrentPlayTime(0);
        animator.start();
    }

    void finish() {
        if (animator != null) animator.cancel();
        progress = target;
        view.invalidate();
    }
}
