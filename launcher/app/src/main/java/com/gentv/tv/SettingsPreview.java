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
import android.util.DisplayMetrics;
import android.view.View;

import org.json.JSONObject;

/** Draws an abstract desktop with gradients, a dock and the visible app rows on legacy Canvas APIs. */
public final class SettingsPreview extends View {
    private static final float WIDTH = 900f;
    private static final float HEIGHT = WIDTH * 9 / 16;
    private static final float INSET = 41f;
    private static final float DOCK_BOTTOM = HEIGHT - 34f;
    private static final float TOP_OF_TILES = 120f;
    private static final float ROW_GAP = 12f;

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
    private Tiles tiles;
    private Rows rows;
    private int columns;
    private int opacity;

    public SettingsPreview(Context context, AttributeSet attrs) { super(context, attrs); }

    void update(int columns, int rowsBelowDock, int opacity, int shape, int cornerDp, int spacing) {
        this.columns = columns;
        this.opacity = opacity;
        DisplayMetrics display = getResources().getDisplayMetrics();
        tiles = new Tiles(display.widthPixels, display.density, columns, shape, cornerDp, spacing, evenDockPadding());
        rows = new Rows(rowsBelowDock, tiles.height, tiles.dockHeight);
        tileGlass = new LinearGradient(0f, 0f, 0f, tiles.height,
                new int[]{0xc9788294, 0x9a4d576c, 0xa6475168},
                new float[]{0f, 0.62f, 1f}, Shader.TileMode.CLAMP);
        invalidate();
    }

    private boolean evenDockPadding() {
        JSONObject overlay = Config.theme(getContext()).overlay;
        Object padding = overlay == null ? null : overlay.opt("dock_even_padding");
        return padding instanceof Boolean ? (Boolean) padding : getResources().getBoolean(R.bool.dock_even_padding);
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

        if (tiles != null) {
            float dockInset = (WIDTH - tiles.dockWidth * rows.scale) / 2f;
            float dockRadius = tiles.dockRadius * rows.scale;
            rect.set(dockInset, rows.dockTop(), WIDTH - dockInset, rows.dockBottom());
            fill(canvas, dockRadius, Color.argb(opacity * 255 / 100, 8, 13, 23));
            outline(canvas, dockRadius, 0x40b8c5d8, 1f / scale);
            if (rows.step * scale >= 1f) {
                canvas.translate((WIDTH - tiles.rowWidth * rows.scale) / 2f, rows.tileTop());
                canvas.scale(rows.scale, rows.scale);
                drawTileRow(canvas, scale * rows.scale);
                canvas.translate(0f, (rows.firstBelowTop() - rows.tileTop()) / rows.scale);
                for (int row = 0; row < rows.belowDock; row++) {
                    drawTileRow(canvas, scale * rows.scale);
                    canvas.translate(0f, tiles.height + ROW_GAP);
                }
            }
        }
        canvas.restore();
    }

    private void drawTileRow(Canvas canvas, float scale) {
        for (int i = 0; i < columns; i++) {
            float start = i * tiles.cellWidth;
            rect.set(start, 0f, start + tiles.width, tiles.height);
            gradient(canvas, tiles.radius, tileGlass);
            outline(canvas, tiles.radius, 0x32d9e3f7, 1f / scale);
        }
    }

    static final class Tiles {
        final float width, height, radius, cellWidth, rowWidth;
        final float dockWidth, dockHeight, dockRadius;

        Tiles(int screenWidth, float density, int columns, int shape, int cornerDp, int spacing, boolean evenPadding) {
            // activity_main.xml: the grid is 56dp in from the screen, with 10dp of its own padding.
            int gridWidth = screenWidth - 2 * Math.round(56f * density);
            int fullInnerWidth = gridWidth - 2 * Math.round(10f * density);
            int bannerWidth = AppAdapter.tileWidthPx(fullInnerWidth, columns, density);
            int cardHeight = Math.round(bannerWidth * TileStyle.heightRatio(shape));
            int cardWidth = shape == TileStyle.BANNER ? bannerWidth : cardHeight;

            // MainActivity narrows the grid for spacing and AppAdapter centres each card in its column.
            int inset = TileStyle.sideInsetPx(spacing, fullInnerWidth, columns, cardWidth);
            int innerWidth = fullInnerWidth - 2 * inset;
            float cell = innerWidth / (float) columns;
            float row = (columns - 1) * cell + cardWidth;

            // DockDecoration pads the union of the cards, limited by the room at the grid's edges.
            float room = (gridWidth - row) / 2f - density;
            float pad = evenPadding ? DockDecoration.evenPaddingPx(innerWidth, columns, cardWidth, room)
                    : Math.max(0f, Math.min(22f * density, room));
            float verticalPad = evenPadding ? pad : 14f * density;
            float cardRadius = TileStyle.radiusPx(shape, cornerDp, cardWidth, density);
            float scale = WIDTH / screenWidth;
            width = cardWidth * scale;
            height = cardHeight * scale;
            radius = cardRadius * scale;
            cellWidth = cell * scale;
            rowWidth = row * scale;
            dockWidth = (row + 2 * pad) * scale;
            dockHeight = (cardHeight + 2 * verticalPad) * scale;
            dockRadius = (evenPadding ? DockDecoration.radiusPx(cardRadius, pad) : 26f * density) * scale;
        }
    }

    static final class Rows {
        final int belowDock;
        final float scale, step;
        private final float tileHeight, dockHeight;

        Rows(int belowDock, float tileHeight, float dockHeight) {
            this.belowDock = Math.max(0, belowDock);
            this.tileHeight = tileHeight;
            this.dockHeight = dockHeight;
            float rowStep = tileHeight + ROW_GAP;
            scale = Math.min(1f, (DOCK_BOTTOM - TOP_OF_TILES) / (dockHeight + this.belowDock * rowStep));
            step = rowStep * scale;
        }

        float dockBottom() { return DOCK_BOTTOM - belowDock * step; }
        float dockTop() { return dockBottom() - dockHeight * scale; }
        float tileTop() { return dockBottom() - (dockHeight + tileHeight) * scale / 2f; }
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
