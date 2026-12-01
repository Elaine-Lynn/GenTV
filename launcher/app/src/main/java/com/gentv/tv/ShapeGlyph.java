package com.gentv.tv;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/**
 * A tile shape drawn as a small picture, centred in a Launcher settings choice: a 16:9 rounded rectangle, a rounded
 * square or a circle, rounded with the corner radius chosen below it so the picture shows the tiles as they will be.
 * Layered over the choice's own background, whose focused and selected states it follows with a brighter fill.
 */
final class ShapeGlyph extends Drawable {
    private final int shape;
    private final float density;
    private int cornerDp = TileStyle.DEFAULT_CORNER_DP;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private boolean lit;

    ShapeGlyph(int shape, float density) {
        this.shape = shape;
        this.density = density;
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1.5f * density);
        mark.setStyle(Paint.Style.FILL);
        colours();
    }

    void setCornerDp(int dp) {
        if (cornerDp == dp) return;
        cornerDp = dp;
        invalidateSelf();
    }

    private void colours() {
        fill.setColor(lit ? 0x66E4F3FF : 0x33E4F3FF);
        stroke.setColor(lit ? 0xFFFFFFFF : 0xCCE4F3FF);
        mark.setColor(lit ? 0xFFFFFFFF : 0xB3E4F3FF);
    }

    @Override public boolean isStateful() { return true; }

    @Override protected boolean onStateChange(int[] state) {
        boolean now = false;
        for (int s : state) if (s == android.R.attr.state_focused || s == android.R.attr.state_selected) now = true;
        if (now == lit) return false;
        lit = now;
        colours();
        invalidateSelf();
        return true;
    }

    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        // A banner tile 48 × 27dp; a square or circle 30dp, about as tall as the banner picture is wide over 1.6.
        float w = (shape == TileStyle.BANNER ? 48 : 30) * density, h = (shape == TileStyle.BANNER ? 27 : 30) * density;
        float cx = b.exactCenterX(), cy = b.exactCenterY();
        box.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2);
        // The glyph is a tile at its design width scaled down: the radius scales by the same factor.
        float r = shape == TileStyle.CIRCLE ? w / 2 : cornerDp * w / TileStyle.designCardWidthDp(shape);
        canvas.drawRoundRect(box, r, r, fill);
        canvas.drawRoundRect(box, r, r, stroke);
        // Square and circle tiles show the app's own icon: a small dot of an icon in the middle says so.
        if (shape != TileStyle.BANNER) canvas.drawCircle(cx, cy, 5 * density, mark);
        else {
            // A title line, as on a TV banner.
            box.set(cx - w * .3f, cy + h * .12f, cx + w * .1f, cy + h * .26f);
            canvas.drawRoundRect(box, density, density, mark);
        }
    }

    @Override public void setAlpha(int alpha) {
        fill.setAlpha(alpha);
        stroke.setAlpha(alpha);
        mark.setAlpha(alpha);
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter filter) {
        fill.setColorFilter(filter);
        stroke.setColorFilter(filter);
        mark.setColorFilter(filter);
        invalidateSelf();
    }

    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
