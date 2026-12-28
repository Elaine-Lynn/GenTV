package com.gentv.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/** Draws an abstract desktop with gradients, a dock and the visible app rows on legacy Canvas APIs. */
public final class SettingsPreview extends View {
    private static final float WIDTH = 900f;
    private static final float HEIGHT = WIDTH * 9 / 16;
    private static final float INSET = 41f;
    private static final float DOCK_BOTTOM = HEIGHT - 34f;
    private static final float DOCK_HEIGHT = 132f;
    private static final float TOP_OF_TILES = 120f;
    private static final float ROW_GAP = 12f;
    private static final float TILE_GAP_MIN = 7f;
    private static final float TILE_GAP_MAX = 18f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Shader glass = new LinearGradient(100f, 20f, 730f, HEIGHT, 0xff101a2b, 0xff2a2035,
            Shader.TileMode.CLAMP);
    private final Shader blueGlow = new RadialGradient(195f, 125f, 215f, 0x7d20516d, 0x0020516d,
            Shader.TileMode.CLAMP);
    private final Shader amberGlow = new RadialGradient(660f, 155f, 275f, 0xa9996721, 0x00996721,
            Shader.TileMode.CLAMP);
    private final Shader skeleton = new LinearGradient(INSET, 0f, INSET + 210f, 0f,
            0xffc7d0de, 0xff8598ad, Shader.TileMode.CLAMP);
    private Shader tileGlass;
    private int columns;
    private int opacity;
    private float gap;
    private float tileWidth;
    private float tileHeight;
    private float tileRadius;
    private Rows rows = new Rows(0, 0);

    public SettingsPreview(Context context, AttributeSet attrs) { super(context, attrs); }

    void update(int columns, int rowsBelowDock, int opacity, int shape, int cornerDp, int spacing) {
        this.columns = columns;
        this.opacity = opacity;
        gap = TILE_GAP_MIN + (TILE_GAP_MAX - TILE_GAP_MIN) * (spacing - TileStyle.MIN_SPACING)
                / (TileStyle.MAX_SPACING - TileStyle.MIN_SPACING);
        float bannerWidth = Math.min(168f,
                (WIDTH - 2 * (INSET + 21f) - (columns - 1) * TILE_GAP_MAX) / columns);
        tileWidth = shape == TileStyle.BANNER ? bannerWidth : bannerWidth * TileStyle.ICON_SIDE;
        tileHeight = shape == TileStyle.BANNER ? tileWidth * 2 / 3 : tileWidth;
        rows = new Rows(rowsBelowDock, tileHeight);
        tileRadius = shape == TileStyle.CIRCLE ? tileWidth / 2f
                : cornerDp * tileWidth / TileStyle.designCardWidthDp(shape);
        tileGlass = new LinearGradient(0f, 0f, 0f, tileHeight,
                new int[]{0xc9788294, 0x9a4d576c, 0xa6475168},
                new float[]{0f, 0.62f, 1f}, Shader.TileMode.CLAMP);
        invalidate();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        setMeasuredDimension(width, resolveSize(Math.round(width * HEIGHT / WIDTH), heightSpec));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float scale = Math.min(getWidth() / WIDTH, getHeight() / HEIGHT);
        if (scale <= 0f) return;
        canvas.save();
        canvas.translate((getWidth() - WIDTH * scale) / 2f, (getHeight() - HEIGHT * scale) / 2f);
        canvas.scale(scale, scale);

        rect.set(0f, 0f, WIDTH, HEIGHT);
        gradient(canvas, 33f, glass);
        gradient(canvas, 33f, blueGlow);
        gradient(canvas, 33f, amberGlow);
        outline(canvas, 33f, 0x66d6e4ff, 1f / scale);

        rect.set(INSET, 44f, INSET + 210f, 66f);
        gradient(canvas, 11f, skeleton);
        rect.set(INSET, 84f, INSET + 310f, 94f);
        fill(canvas, 5f, 0x677e93ab);

        float dockInset = WIDTH / 2f - (WIDTH / 2f - INSET) * rows.scale;
        rect.set(dockInset, rows.dockTop(), WIDTH - dockInset, rows.dockBottom());
        fill(canvas, 24f * rows.scale, Color.argb(opacity * 255 / 100, 8, 13, 23));
        outline(canvas, 24f * rows.scale, 0x40b8c5d8, 1f / scale);
        if (tileGlass != null && rows.step * scale >= 1f) {
            float rowWidth = columns * tileWidth + (columns - 1) * gap;
            canvas.translate((WIDTH - rowWidth * rows.scale) / 2f, rows.tileTop());
            canvas.scale(rows.scale, rows.scale);
            drawTileRow(canvas, scale * rows.scale);
            canvas.translate(0f, (rows.firstBelowTop() - rows.tileTop()) / rows.scale);
            for (int row = 0; row < rows.belowDock; row++) {
                drawTileRow(canvas, scale * rows.scale);
                canvas.translate(0f, tileHeight + ROW_GAP);
            }
        }
        canvas.restore();
    }

    private void drawTileRow(Canvas canvas, float scale) {
        for (int i = 0; i < columns; i++) {
            float start = i * (tileWidth + gap);
            rect.set(start, 0f, start + tileWidth, tileHeight);
            gradient(canvas, tileRadius, tileGlass);
            outline(canvas, tileRadius, 0x32d9e3f7, 1f / scale);
        }
    }

    static final class Rows {
        final int belowDock;
        final float scale, step;
        private final float tileHeight;

        Rows(int belowDock, float tileHeight) {
            this.belowDock = Math.max(0, belowDock);
            this.tileHeight = tileHeight;
            float rowStep = tileHeight + ROW_GAP;
            scale = Math.min(1f, (DOCK_BOTTOM - TOP_OF_TILES) / (DOCK_HEIGHT + this.belowDock * rowStep));
            step = rowStep * scale;
        }

        float dockBottom() { return DOCK_BOTTOM - belowDock * step; }
        float dockTop() { return dockBottom() - DOCK_HEIGHT * scale; }
        float tileTop() { return dockBottom() - (DOCK_HEIGHT + tileHeight) * scale / 2f; }
        float firstBelowTop() { return dockBottom() + ROW_GAP * scale; }
    }

    private void gradient(Canvas canvas, float radius, Shader shader) {
        paint.setColor(Color.WHITE);
        paint.setShader(shader);
        canvas.drawRoundRect(rect, radius, radius, paint);
        paint.setShader(null);
    }

    private void fill(Canvas canvas, float radius, int color) {
        paint.setColor(color);
        canvas.drawRoundRect(rect, radius, radius, paint);
    }

    private void outline(Canvas canvas, float radius, int color, float width) {
        paint.setStrokeWidth(width);
        paint.setStyle(Paint.Style.STROKE);
        rect.inset(width / 2f, width / 2f);
        fill(canvas, Math.max(0f, radius - width / 2f), color);
        paint.setStyle(Paint.Style.FILL);
    }
}
