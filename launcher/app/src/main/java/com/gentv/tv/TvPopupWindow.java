package com.gentv.tv;

import android.view.KeyEvent;
import android.view.Window;

import androidx.annotation.DimenRes;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.PopupWindow;

/** Anchored and centred popups use the common window animation rather than a second view animation. */
final class TvPopupWindow extends PopupWindow {
    TvPopupWindow(View content, int width, int height, boolean focusable) {
        super(focusable ? new KeyFrame(content) : content, width, height, focusable);
        DialogMotion.apply(this, content.getContext());
    }

    // PopupWindow has no public Window, including on Android 12 and newer.
    void prepareGlass(View panel, View anchor, @DimenRes int radius) {
        Window source = DialogBackdrop.hostWindow(DialogBackdrop.activity(anchor.getContext()));
        QuickSettingsGlass.frost(panel, radius, source, null);
    }

    private static final class KeyFrame extends FrameLayout {
        private final FocusBoundaryMotion.Observer observer;

        KeyFrame(View content) {
            super(content.getContext());
            setFocusable(false);
            setClipChildren(false);
            setClipToPadding(false);
            addView(content, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            observer = new FocusBoundaryMotion.Observer(this, content.getContext());
        }

        @Override public boolean dispatchKeyEvent(KeyEvent event) {
            return observer.dispatch(event, super::dispatchKeyEvent);
        }

        @Override public void onWindowFocusChanged(boolean hasFocus) {
            if (!hasFocus) observer.clear();
            super.onWindowFocusChanged(hasFocus);
        }

        @Override protected void onDetachedFromWindow() {
            observer.clear();
            super.onDetachedFromWindow();
        }
    }
}
