package com.gentv.tv;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;

/** Shares transitions, focus boundaries and opt-in rounded glass. */
class TvDialog extends Dialog {
    final Activity host;
    private final boolean animateWindow;
    private View glass;
    private FullscreenBackdrop fullscreen;
    private View fullscreenPanel;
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

    void setFullscreenContent(FullscreenBackdrop layer) {
        fullscreen = layer;
        setContentView(layer);
        Window window = getWindow();
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    void setFullscreenPanel(View panel, int width, int height) {
        fullscreenPanel = panel;
        FullscreenBackdrop layer = new FullscreenBackdrop(getContext(), FullscreenBackdrop.SCRIM);
        layer.setOnClickListener(view -> cancel());
        layer.setFocusable(false);
        panel.setBackground(QuickSettingsGlass.panelSurface(panel.getContext(), R.dimen.glass_panel_corner_radius));
        panel.setClickable(true);
        layer.addView(panel, new FrameLayout.LayoutParams(width, height, Gravity.CENTER));
        setFullscreenContent(layer);
        allowFocusOverflow(panel);
    }

    boolean hasFullscreenBackdrop() { return fullscreen != null; }

    @Override public void show() {
        try {
            if (!isShowing()) startFullscreenCapture();
            super.show();
        } catch (RuntimeException | Error failure) {
            releaseBackdrop();
            throw failure;
        }
    }

    private void startFullscreenCapture() {
        if (fullscreen == null || host == null || backdrop != null) return;
        // Bind to the host before show(). Software capture runs after the first scrim draw.
        fullscreen.setWillNotDraw(false);
        try {
            fullscreen.bindCapture(this::closeBackdrop);
            if (host instanceof QuickSettingsActivity) {
                Window desktop = ((QuickSettingsActivity) host).desktopWindow();
                backdrop = DialogBackdrop.fullscreenPanel(fullscreen, host.getWindow(), desktop, fullscreen::setFrame);
            } else if (fullscreenPanel != null) {
                backdrop = DialogBackdrop.fullscreenPanel(fullscreen, host.getWindow(), null, fullscreen::setFrame);
            } else {
                backdrop = DialogBackdrop.spotlight(fullscreen, host.getWindow(), fullscreen::setFrame);
            }
            backdrop.startSpotlight(getWindow());
        } catch (RuntimeException | LinkageError | OutOfMemoryError unavailable) {
            // A capture setup failure must not prevent Dialog.show() or leave a pending callback.
            fullscreen.clearFrame();
        }
    }

    void pauseFullscreenBackdrop() {
        if (fullscreen == null) return;
        fullscreen.clearFrame();
        if (host != null) DialogBackdrop.invalidateRecent(host.getWindow());
        fullscreen.setWillNotDraw(true);
    }

    void resumeFullscreenBackdrop() {
        if (isShowing()) startFullscreenCapture();
    }

    @Override public void dismiss() {
        if (glass == null && fullscreen == null) {
            super.dismiss();
        } else if (Looper.myLooper() == Looper.getMainLooper()) {
            dismissWithBackdrop();
        } else {
            new Handler(Looper.getMainLooper()).post(this::dismissWithBackdrop);
        }
    }

    private void dismissWithBackdrop() {
        try {
            super.dismiss();
        } finally {
            // Dialog can skip onStop if its window is already gone or never finished attaching.
            releaseBackdrop();
        }
    }

    @Override protected void onStart() {
        super.onStart();
        DialogMotion.apply(this, animateWindow);
        if (fullscreenPanel != null) DialogMotion.enter(fullscreenPanel);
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
        if (fullscreen != null) fullscreen.clearFrame();
        closeBackdrop();
    }

    private void closeBackdrop() {
        if (backdrop != null) {
            backdrop.close();
            backdrop = null;
        }
    }
}
