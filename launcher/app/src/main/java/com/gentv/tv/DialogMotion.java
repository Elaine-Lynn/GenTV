package com.gentv.tv;

import android.app.Dialog;
import android.content.Context;
import android.content.res.TypedArray;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.AnimationUtils;
import android.widget.PopupWindow;

/** The window transition used by KeyMappingDialog, shared by every app-owned modal. */
final class DialogMotion {
    private DialogMotion() { }

    static int style(Context context) {
        return QuickSettingsGlass.motion(context) ? android.R.style.Animation_Dialog : 0;
    }

    static void apply(Dialog dialog) {
        apply(dialog, true);
    }

    static void apply(Dialog dialog, boolean animateWindow) {
        Window window = dialog.getWindow();
        if (window != null) window.setWindowAnimations(animateWindow ? style(dialog.getContext()) : 0);
    }

    static void apply(PopupWindow popup, Context context) {
        popup.setAnimationStyle(style(context));
        if (Build.VERSION.SDK_INT >= 23) {
            // A theme's transition would otherwise run alongside the shared window animation.
            popup.setEnterTransition(null);
            popup.setExitTransition(null);
        }
    }

    /** Configure before show(): the opening frame must already have the final window bounds. */
    static void configure(Dialog dialog, int width, int height, float dim) {
        Window window = dialog.getWindow();
        if (window == null) return;
        window.setBackgroundDrawableResource(android.R.color.transparent);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(dim);
        window.setLayout(width, height);
    }

    /** Translucent Activity panels use the same enter resource, without animating their backdrop. */
    static void enter(View panel) {
        panel.clearAnimation();
        if (style(panel.getContext()) == 0) return;
        TypedArray attrs = panel.getContext().obtainStyledAttributes(android.R.style.Animation_Dialog,
                new int[]{android.R.attr.windowEnterAnimation});
        int animation;
        try { animation = attrs.getResourceId(0, 0); }
        finally { attrs.recycle(); }
        if (animation != 0) panel.startAnimation(AnimationUtils.loadAnimation(panel.getContext(), animation));
    }
}
