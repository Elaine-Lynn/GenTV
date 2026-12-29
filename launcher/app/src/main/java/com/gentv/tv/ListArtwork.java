package com.gentv.tv;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;

/** Renders package artwork at a list's display size on its image worker. */
final class ListArtwork {
    private ListArtwork() { }

    static Bitmap render(Drawable drawable, int width, int height, boolean crop) {
        if (drawable == null) return null;
        drawable = AppIcons.fit(drawable);
        int sourceWidth = drawable.getIntrinsicWidth(), sourceHeight = drawable.getIntrinsicHeight();
        if (sourceWidth > 0 && sourceHeight > 0) {
            float x = (float) width / sourceWidth, y = (float) height / sourceHeight;
            float scale = Math.min(1f, crop ? Math.max(x, y) : Math.min(x, y));
            width = Math.max(1, Math.round(sourceWidth * scale));
            height = Math.max(1, Math.round(sourceHeight * scale));
        }
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        drawable.setBounds(0, 0, width, height);
        drawable.setFilterBitmap(true);
        drawable.draw(new Canvas(bitmap));
        return bitmap;
    }
}
