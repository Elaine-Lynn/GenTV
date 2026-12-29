package com.gentv.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;

/** Draws the shared Home snapshot and scrim below a dialog's sharp content. */
class FullscreenBackdrop extends FrameLayout {
    static final int SCRIM = 0x57080A10;
    static final long FIRST_FRAME_TIMEOUT_MS = 75;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private final Paint blur = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF bounds = new RectF();
    private final int fallbackScrim;
    private final Runnable timeout = this::useFallback;
    private final ViewTreeObserver.OnPreDrawListener firstDraw = this::canDraw;
    private DialogBackdrop.Frame frame;
    private long deadline;
    private Runnable abandonCapture;

    FullscreenBackdrop(Context context, int fallbackScrim) {
        super(context);
        this.fallbackScrim = fallbackScrim;
        setWillNotDraw(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void awaitFrame(Runnable abandonCapture) {
        this.abandonCapture = abandonCapture;
        deadline = SystemClock.uptimeMillis() + FIRST_FRAME_TIMEOUT_MS;
        // The floating observer is merged into the dialog's view tree on attach.
        getViewTreeObserver().addOnPreDrawListener(firstDraw);
        MAIN.postAtTime(timeout, deadline);
    }

    @Override protected void onDetachedFromWindow() {
        clearFrame();
        super.onDetachedFromWindow();
    }

    private boolean canDraw() {
        if (deadline == 0) return true;
        if (SystemClock.uptimeMillis() < deadline) return false;
        useFallback();
        return true;
    }

    private void useFallback() {
        Runnable abandon = abandonCapture;
        stopWaiting();
        if (abandon != null) abandon.run();
        invalidate();
    }

    private void stopWaiting() {
        if (deadline == 0) return;
        deadline = 0;
        abandonCapture = null;
        MAIN.removeCallbacks(timeout);
        getViewTreeObserver().removeOnPreDrawListener(firstDraw);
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
        if (deadline == 0) return;
        if (SystemClock.uptimeMillis() >= deadline) {
            useFallback();
            return;
        }
        this.frame = frame;
        stopWaiting();
        invalidate();
    }

    void clearFrame() {
        stopWaiting();
        frame = null;
        invalidate();
    }
}
