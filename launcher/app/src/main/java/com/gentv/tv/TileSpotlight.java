package com.gentv.tv;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewParent;

/** A full-resolution copy of the card and its sibling label, with no other tile pixels. */
final class TileSpotlight {
    static final int BLUR_SAMPLE = 8;
    static final int BLUR_RADIUS = 14;
    private static final float SCALE = 1.04f;
    private final Bitmap bitmap;
    private final int x, y;
    private final RectF content;
    private final float centerY;
    private final Rect destination = new Rect();

    private TileSpotlight(Bitmap bitmap, int x, int y, RectF content, float centerY) {
        this.bitmap = bitmap;
        this.x = x;
        this.y = y;
        this.content = content;
        this.centerY = centerY;
    }

    static boolean blurEnabled(int sdk, boolean animations) {
        // The backdrop is a still frame, so animation speed and advanced effects do not affect it.
        return sdk >= DialogBlur.MIN_SDK && animations;
    }

    static TileSpotlight capture(View card, float density) {
        if (card == null || card.getWindowToken() == null || !card.isShown()
                || card.getWidth() <= 0 || card.getHeight() <= 0) return null;
        View label = card.getParent() instanceof View ? ((View) card.getParent()).findViewById(R.id.name) : null;
        RectF cardBounds = screenBounds(card);
        RectF labelBounds = label != null && label.isShown() ? screenBounds(label) : new RectF();
        float cx = cardBounds.centerX(), cy = cardBounds.centerY();
        RectF content = new RectF(cardBounds);
        content.union(labelBounds);
        float lift = 2 * density;
        content.set(cx + (content.left - cx) * SCALE, cy + (content.top - cy) * SCALE - lift,
                cx + (content.right - cx) * SCALE, cy + (content.bottom - cy) * SCALE - lift);
        int padding = (int) Math.ceil(14 * density);
        int x = (int) Math.floor(content.left) - padding;
        int y = (int) Math.floor(content.top) - padding;
        Bitmap bitmap = null;
        try {
            bitmap = Bitmap.createBitmap((int) Math.ceil(content.right) + padding - x,
                    (int) Math.ceil(content.bottom) + padding - y, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            canvas.translate(-x, -y - lift);
            canvas.scale(SCALE, SCALE, cx, cy);
            float radius = AppAdapter.cornerRadius(card.getWidth(), density) * cardBounds.width() / card.getWidth();
            Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
            rim.setColor(0xFF11141C);
            rim.setShadowLayer(7 * density, 0, 4 * density, 0xB0000000);
            canvas.drawRoundRect(cardBounds, radius, radius, rim);
            rim.clearShadowLayer();
            Path clip = new Path();
            clip.addRoundRect(cardBounds, radius, radius, Path.Direction.CW);
            int saved = canvas.save();
            canvas.clipPath(clip);
            drawView(card, cardBounds, canvas);
            canvas.restoreToCount(saved);
            rim.setColor(0xCCFFFFFF);
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(Math.max(1f, 1.25f * density));
            canvas.drawRoundRect(cardBounds, radius, radius, rim);
            if (!labelBounds.isEmpty()) drawView(label, labelBounds, canvas);
            return new TileSpotlight(bitmap, x, y, content, cy - lift);
        } catch (RuntimeException | LinkageError | OutOfMemoryError unavailable) {
            if (bitmap != null) bitmap.recycle();
            return null;
        }
    }

    private static RectF screenBounds(View view) {
        int[] origin = new int[2];
        view.getLocationOnScreen(origin);
        float width = view.getWidth(), height = view.getHeight();
        // Home tiles and their ancestors only scale and translate. The location already includes the pivot.
        View node = view;
        while (node != null) {
            width *= node.getScaleX();
            height *= node.getScaleY();
            ViewParent parent = node.getParent();
            node = parent instanceof View ? (View) parent : null;
        }
        return new RectF(origin[0], origin[1], origin[0] + width, origin[1] + height);
    }

    private static void drawView(View view, RectF bounds, Canvas canvas) {
        int saved = canvas.save();
        canvas.translate(bounds.left, bounds.top);
        canvas.scale(bounds.width() / view.getWidth(), bounds.height() / view.getHeight());
        view.draw(canvas);
        canvas.restoreToCount(saved);
    }

    AppMenuPlacement.Bounds bounds(int originX, int originY) {
        return new AppMenuPlacement.Bounds((int) Math.floor(content.left) - originX,
                (int) Math.floor(content.top) - originY, (int) Math.ceil(content.right) - originX,
                (int) Math.ceil(content.bottom) - originY);
    }

    int centerY(int originY) {
        return Math.round(centerY) - originY;
    }

    void draw(Canvas canvas, int originX, int originY, Paint paint) {
        // The snapshot already uses screen pixels. The explicit destination bypasses density scaling.
        int left = x - originX, top = y - originY;
        destination.set(left, top, left + bitmap.getWidth(), top + bitmap.getHeight());
        canvas.drawBitmap(bitmap, null, destination, paint);
    }
}
