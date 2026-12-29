package com.gentv.tv;

import android.content.Context;
import android.graphics.Canvas;

import androidx.leanback.widget.VerticalGridView;

/** Keeps scrolling rows out of adjacent controls while allowing their side edges to lift. */
class FocusVerticalGrid extends VerticalGridView {
    FocusVerticalGrid(Context context) {
        super(context);
        setClipChildren(false);
        setClipToPadding(false);
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        int saved = canvas.save();
        canvas.clipRect(-getWidth(), 0, getWidth() * 2, getHeight());
        super.dispatchDraw(canvas);
        canvas.restoreToCount(saved);
    }
}
