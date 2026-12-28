package com.gentv.tv;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

/** Shares transitions, focus boundaries and opt-in rounded glass. */
class TvDialog extends Dialog {
    final Activity host;
    private final boolean animateWindow;
    private View glass;
    private DialogBackdrop backdrop;

    TvDialog(Context context) {
        this(context, R.style.Theme_GenTV_GlassDialog);
    }

    TvDialog(Context context, int theme) {
        this(context, theme, true);
    }

    TvDialog(Context context, int theme, boolean animateWindow) {
        super(context, theme);
        host = DialogBackdrop.activity(context);
        this.animateWindow = animateWindow;
    }

    void setGlassContent(View panel) {
        glass = panel;
        setContentView(panel);
    }

    @Override public void show() {
        try {
            super.show();
        } catch (RuntimeException | Error failure) {
            releaseBackdrop();
            throw failure;
        }
    }

    @Override public void dismiss() {
        if (glass == null) {
            super.dismiss();
        } else if (Looper.myLooper() == Looper.getMainLooper()) {
            dismissGlass();
        } else {
            new Handler(Looper.getMainLooper()).post(this::dismissGlass);
        }
    }

    private void dismissGlass() {
        try {
            super.dismiss();
        } finally {
            // Dialog can skip onStop if its window is already gone or never finished attaching.
            if (backdrop != null) releaseBackdrop();
        }
    }

    @Override protected void onStart() {
        super.onStart();
        DialogMotion.apply(this, animateWindow);
        FocusBoundaryMotion.install(getWindow(), getContext());
        if (glass != null) {
            allowFocusOverflow(glass);
            backdrop = QuickSettingsGlass.frost(glass, R.dimen.glass_panel_corner_radius,
                    DialogBackdrop.hostWindow(host), getWindow());
        }
        DialogBackdrop.opened(this);
    }

    static void allowFocusOverflow(View glass) {
        // The panel and the framework content frame can both clip focused descendants.
        ViewParent parent = glass instanceof ViewGroup ? (ViewGroup) glass : glass.getParent();
        while (parent instanceof ViewGroup) {
            ViewGroup frame = (ViewGroup) parent;
            frame.setClipChildren(false);
            frame.setClipToPadding(false);
            parent = frame.getParent();
        }
    }

    @Override protected void onStop() {
        releaseBackdrop();
        super.onStop();
    }

    private void releaseBackdrop() {
        DialogBackdrop.closed(this);
        if (backdrop != null) {
            backdrop.close();
            backdrop = null;
        }
    }
}
