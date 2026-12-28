package com.gentv.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.widget.ScrollView;

/** Lets focused rows grow into the padding while keeping scrolled content inside the viewport. */
public class FocusScrollView extends ScrollView {
    private final int clearance;

    public FocusScrollView(Context context) {
        this(context, null);
    }

    public FocusScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
        clearance = getResources().getDimensionPixelSize(R.dimen.glass_focus_clearance);
        setClipChildren(false);
        setClipToPadding(false);
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        int saved = canvas.save();
        int x = getScrollX(), y = getScrollY();
        canvas.clipRect(x - clearance, y, x + getWidth() + clearance, y + getHeight());
        super.dispatchDraw(canvas);
        canvas.restoreToCount(saved);
    }

    @Override protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect) {
        if (getChildCount() == 0 || rect.height() + 2 * clearance > getHeight()) {
            return super.computeScrollDeltaToGetChildRectOnScreen(rect);
        }
        Rect target = new Rect(rect);
        target.inset(0, -clearance);
        return super.computeScrollDeltaToGetChildRectOnScreen(target);
    }
}
