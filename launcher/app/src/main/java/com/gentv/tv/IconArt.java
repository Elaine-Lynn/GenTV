package com.gentv.tv;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

/**
 * An app's own icon as the whole face of a square or circle tile (TileStyle). The card's outline cuts it to the
 * tile's rounded square or circle, so the icon is drawn edge to edge, never in the system's own icon mask.
 */
final class IconArt {
    private IconArt() { }

    /**
     * The icon edge to edge: an adaptive icon's background and foreground layers, or a legacy icon whose corners are
     * opaque (a square picture). Null for a legacy icon with its own transparent shape: the tile then shows it centred
     * on a backdrop of its colour, as an icon tile always has.
     */
    static Drawable fullBleed(Drawable icon) {
        if (icon == null) return null;
        if (android.os.Build.VERSION.SDK_INT >= 26 && icon instanceof android.graphics.drawable.AdaptiveIconDrawable) {
            android.graphics.drawable.AdaptiveIconDrawable adaptive = (android.graphics.drawable.AdaptiveIconDrawable) icon;
            if (adaptive.getBackground() != null || adaptive.getForeground() != null)
                return new Layers(adaptive.getBackground(), adaptive.getForeground());
        }
        return opaqueCorners(icon) ? icon : null;
    }

    /** Whether a legacy icon fills its square: all four corners (just inside the edge) are opaque. */
    private static boolean opaqueCorners(Drawable live) {
        Drawable d = live.getConstantState() != null ? live.getConstantState().newDrawable().mutate() : live;
        Rect saved = new Rect(d.getBounds());
        int n = 48;
        Bitmap bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, n, n);
        d.draw(new Canvas(bmp));
        d.setBounds(saved);
        int in = 3, far = n - 1 - in;
        boolean opaque = alpha(bmp, in, in) && alpha(bmp, far, in) && alpha(bmp, in, far) && alpha(bmp, far, far);
        bmp.recycle();
        return opaque;
    }

    private static boolean alpha(Bitmap bmp, int x, int y) { return (bmp.getPixel(x, y) >>> 24) >= 0xF0; }

    /**
     * An adaptive icon's layers, full size: each layer is 108 units with the visible icon in its middle 72, so the
     * layers are drawn a quarter of the tile larger on every side and the tile shows that middle edge to edge.
     */
    private static final class Layers extends Drawable {
        private static final float BLEED = (108f / 72f - 1f) / 2f;
        private final Drawable background, foreground;

        Layers(Drawable background, Drawable foreground) {
            this.background = background;
            this.foreground = foreground;
        }

        @Override public int getIntrinsicWidth() { return 216; }

        @Override public int getIntrinsicHeight() { return 216; }

        @Override protected void onBoundsChange(Rect b) {
            int dx = Math.round(b.width() * BLEED), dy = Math.round(b.height() * BLEED);
            if (background != null) background.setBounds(b.left - dx, b.top - dy, b.right + dx, b.bottom + dy);
            if (foreground != null) foreground.setBounds(b.left - dx, b.top - dy, b.right + dx, b.bottom + dy);
        }

        @Override public void draw(Canvas canvas) {
            canvas.save();
            canvas.clipRect(getBounds());
            if (background != null) background.draw(canvas);
            if (foreground != null) foreground.draw(canvas);
            canvas.restore();
        }

        @Override public void setAlpha(int alpha) {
            if (background != null) background.setAlpha(alpha);
            if (foreground != null) foreground.setAlpha(alpha);
        }

        @Override public void setColorFilter(ColorFilter filter) {
            if (background != null) background.setColorFilter(filter);
            if (foreground != null) foreground.setColorFilter(filter);
        }

        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
