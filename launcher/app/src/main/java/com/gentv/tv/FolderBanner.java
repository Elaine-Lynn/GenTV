package com.gentv.tv;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

import java.util.List;

/**
 * A folder's Home tile: its first four apps in a 2 × 2 grid on a deep slate glass, the way each app looks on Home.
 * With banner tiles (TileStyle.BANNER) it is drawn at 16:9 with four long (16:9) cells; with square or circle tiles
 * it is square, with four small squares or circles of the apps' own icons, the grid kept inside a circle's edge. An
 * app without full artwork shows its icon centred in its cell; a folder with fewer than four apps shows the free cells
 * as faint wells. The cells are rounded like Home tiles (TileStyle.radiusPx). The folder's name is the tile's label.
 */
final class FolderBanner extends Drawable {
    private static final float GAP = 8;
    private final int width, height;
    private final float cellW, cellH, left, top, radius;
    private final List<Drawable> arts;
    private final List<Drawable> icons;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint well = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final Path clip = new Path();

    /** arts and icons run in parallel, one slot per app: the full artwork when there is some, else the icon. */
    FolderBanner(List<Drawable> arts, List<Drawable> icons, int shape, int cornerDp) {
        this.arts = arts;
        this.icons = icons;
        if (shape == TileStyle.BANNER) {
            width = 320;
            height = 180;
            // Four 16:9 cells with a clear margin of slate around them (16 above and below, 32 at the sides).
            cellH = 70;
            cellW = cellH * 16 / 9f;
        } else {
            width = height = 180;
            // A 22 margin round the grid; inside a circle the grid keeps within the inscribed square, so no cell is cut
            // by the tile's edge.
            float grid = shape == TileStyle.CIRCLE ? 100 : 136;
            cellW = cellH = (grid - GAP) / 2;
        }
        left = (width - cellW * 2 - GAP) / 2;
        top = (height - cellH * 2 - GAP) / 2;
        radius = shape == TileStyle.CIRCLE ? cellW / 2 : cellRadius(cornerDp, TileStyle.designCardWidthDp(shape));
        fill.setShader(new LinearGradient(0, 0, width, height, 0xFF3A4762, 0xFF1B2231, Shader.TileMode.CLAMP));
        sheen.setShader(new LinearGradient(0, 0, 0, height * .55f, 0x1FFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        well.setColor(0x1FFFFFFF);
    }

    /**
     * The cells' corners follow the folder tile's own: concentric with it (the tile's radius less the cells' distance
     * from its edge), so a rounder tile has rounder cells. Never less than a Home tile of the cell's size would have
     * (TileStyle.radiusPx), and short of a pill, so a cell still reads as a tile.
     */
    private float cellRadius(int cornerDp, float designWidthDp) {
        if (cornerDp <= 0) return 0;
        float tile = cornerDp * width / designWidthDp;   // the folder tile's radius, in this canvas's units
        float scaled = cellW * cornerDp / designWidthDp;
        float concentric = tile - Math.min(left, top);
        return Math.min(Math.max(scaled, concentric), Math.min(cellW, cellH) * MAX_CELL_ROUNDING);
    }

    /** A cell's radius at most this share of its shorter side. */
    private static final float MAX_CELL_ROUNDING = 0.45f;

    @Override public int getIntrinsicWidth() { return width; }

    @Override public int getIntrinsicHeight() { return height; }

    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        canvas.save();
        canvas.translate(bounds.left, bounds.top);
        canvas.scale(bounds.width() / (float) width, bounds.height() / (float) height);
        canvas.drawRect(0, 0, width, height, fill);
        canvas.drawRect(0, 0, width, height * .55f, sheen);
        for (int index = 0; index < 4; index++) {
            float x = left + (index % 2) * (cellW + GAP), y = top + (index / 2) * (cellH + GAP);
            box.set(x, y, x + cellW, y + cellH);
            Drawable banner = slot(arts, index), icon = slot(icons, index);
            if (banner == null) canvas.drawRoundRect(box, radius, radius, well);
            if (banner == null && icon == null) continue;
            canvas.save();
            // Hardware-accelerated canvases clip to paths from Android 4.3 on; 4.2 gets square corners.
            if (android.os.Build.VERSION.SDK_INT >= 18) {
                clip.reset();
                clip.addRoundRect(box, radius, radius, Path.Direction.CW);
                canvas.clipPath(clip);
            } else {
                canvas.clipRect(box);
            }
            if (banner != null) {
                banner.setBounds(Math.round(x), Math.round(y), Math.round(x + cellW), Math.round(y + cellH));
                banner.draw(canvas);
            } else {
                float side = cellH * .62f, cx = x + cellW / 2, cy = y + cellH / 2;
                icon.setBounds(Math.round(cx - side / 2), Math.round(cy - side / 2),
                        Math.round(cx + side / 2), Math.round(cy + side / 2));
                icon.draw(canvas);
            }
            canvas.restore();
        }
        canvas.restore();
    }

    private static Drawable slot(List<Drawable> list, int index) {
        return index < list.size() ? list.get(index) : null;
    }

    @Override public void setAlpha(int alpha) {
        fill.setAlpha(alpha);
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter filter) {
        fill.setColorFilter(filter);
        invalidateSelf();
    }

    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}
