package com.gentv.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.widget.FrameLayout;

/** Draws the shared Home snapshot and scrim below a dialog's sharp content. */
class FullscreenBackdrop extends FrameLayout {
    static final int SCRIM = 0x57080A10;
    private final Paint blur = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF bounds = new RectF();
    private final int fallbackScrim;
    private DialogBackdrop.Frame frame;

    FullscreenBackdrop(Context context, int fallbackScrim) {
        super(context);
        this.fallbackScrim = fallbackScrim;
        setWillNotDraw(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        bounds.set(0, 0, width, height);
    }

    @Override protected void onDraw(Canvas canvas) {
        if (frame != null) frame.draw(this, canvas, bounds, 0, blur);
        canvas.drawColor(frame == null ? fallbackScrim : SCRIM);
    }

    void setFrame(DialogBackdrop.Frame frame) {
        this.frame = frame;
        invalidate();
    }
}
