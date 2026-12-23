package com.gentv.tv;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;

/**
 * Keeps another app's artwork at a size a TV can show. Some apps ship an icon of 8000 x 8000 pixels: where there is
 * memory to decode it, Android refuses to draw a bitmap over 100 MB and ends the app, so one such app installed on
 * the TV was enough to close Home every time it opened.
 */
final class AppIcons {
    /** Artwork with no side over this is used as it is. */
    static final int LIMIT = 2048;
    /** The longer side of artwork that had to be reduced. */
    static final int REDUCED = 1024;

    private AppIcons() { }

    /** The size to reduce to, or null when the artwork is fine (or has no size of its own). */
    static int[] reduced(int width, int height) {
        int longer = Math.max(width, height);
        if (width <= 0 || height <= 0 || longer <= LIMIT) return null;
        return new int[]{Math.max(1, Math.round((float) width * REDUCED / longer)),
                Math.max(1, Math.round((float) height * REDUCED / longer))};
    }

    /** The icon itself, or a smaller copy when it is too large. May throw OutOfMemoryError, as loading it may. */
    static Drawable fit(Drawable icon) {
        if (icon == null) return null;
        if (Build.VERSION.SDK_INT >= 26 && icon instanceof AdaptiveIconDrawable) {
            // The icon reports a normal size; its layers are what is drawn, each on its own.
            AdaptiveIconDrawable adaptive = (AdaptiveIconDrawable) icon;
            Drawable background = fit(adaptive.getBackground()), foreground = fit(adaptive.getForeground());
            return background == adaptive.getBackground() && foreground == adaptive.getForeground()
                    ? icon : new AdaptiveIconDrawable(background, foreground);
        }
        int[] size = reduced(icon.getIntrinsicWidth(), icon.getIntrinsicHeight());
        if (size == null) return icon;
        Bitmap copy = Bitmap.createBitmap(size[0], size[1], Bitmap.Config.ARGB_8888);
        icon.setBounds(0, 0, size[0], size[1]);
        icon.setFilterBitmap(true);
        icon.draw(new Canvas(copy));
        return new BitmapDrawable(Resources.getSystem(), copy);
    }
}
