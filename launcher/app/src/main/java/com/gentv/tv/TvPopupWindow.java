package com.gentv.tv;

import android.view.View;
import android.widget.PopupWindow;

/** Anchored and centred popups use the common window animation rather than a second view animation. */
final class TvPopupWindow extends PopupWindow {
    TvPopupWindow(View content, int width, int height, boolean focusable) {
        super(content, width, height, focusable);
        DialogMotion.apply(this, content.getContext());
    }
}
