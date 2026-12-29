package com.gentv.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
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
    private static final float SCREEN_INSET = 12f;
    private static final float SCREEN_RADIUS = 22f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path screen = screenOutline();
    private final Path farHorizon = new Path();
    private final Path nearHorizon = new Path();
    private final Typeface clockFace = Typeface.create("sans-serif-light", Typeface.NORMAL);
    private final Shader frameGlass = new LinearGradient(0f, 0f, 0f, HEIGHT,
            0xff353943, 0xff14171e, Shader.TileMode.CLAMP);
    private final Shader sky = new LinearGradient(WIDTH * .8f, 65f, WIDTH * .5f, HEIGHT,
            new int[]{0xff2d3a50, 0xff202b3e, 0xff111722}, null, Shader.TileMode.CLAMP);
    private final Shader farMist = new LinearGradient(0f, 210f, 0f, 402f,
            0xff37445b, 0x00171f2e, Shader.TileMode.CLAMP);
    private final Shader nearMist = new LinearGradient(0f, 266f, 0f, HEIGHT - SCREEN_INSET,
            0xff3e4b62, 0xff111621, Shader.TileMode.CLAMP);
    private Shader dockGlass;
    private Shader tileGlass;
    private Tiles tiles;
    private Rows rows;
    private int columns;

    public SettingsPreview(Context context, AttributeSet attrs) {
        super(context, attrs);
        // Hardware Canvas gains rounded path clipping in API 18.
        if (Build.VERSION.SDK_INT < 18) setLayerType(LAYER_TYPE_SOFTWARE, null);
        farHorizon.moveTo(0f, 339f);
        farHorizon.cubicTo(158f, 269f, 289f, 317f, 463f, 252f);
        farHorizon.cubicTo(621f, 192f, 765f, 223f, WIDTH, 182f);
        closeHorizon(farHorizon);
        nearHorizon.moveTo(0f, 383f);
        nearHorizon.cubicTo(193f, 330f, 351f, 365f, 533f, 313f);
        nearHorizon.cubicTo(700f, 265f, 806f, 291f, WIDTH, 265f);
        closeHorizon(nearHorizon);
    }

    private static Path screenOutline() {
        Path path = new Path();
        path.addRoundRect(new RectF(SCREEN_INSET, SCREEN_INSET, WIDTH - SCREEN_INSET, HEIGHT - SCREEN_INSET),
                SCREEN_RADIUS, SCREEN_RADIUS, Path.Direction.CW);
        return path;
    }

    private static void closeHorizon(Path path) {
        path.lineTo(WIDTH, HEIGHT);
        path.lineTo(0f, HEIGHT);
        path.close();
    }

    void update(int columns, int rowsBelowDock, int opacity, int shape, int cornerDp, int spacing) {
        this.columns = columns;
        DisplayMetrics display = getResources().getDisplayMetrics();
        tiles = new Tiles(display.widthPixels, display.density, columns, shape, cornerDp, spacing, evenDockPadding());
        rows = new Rows(rowsBelowDock, tiles.height, tiles.dockHeight);
        int alpha = Math.round(opacity * 255f / 100f) << 24;
        dockGlass = new LinearGradient(0f, rows.dockTop(), 0f, rows.dockBottom(),
                alpha | 0x95a0b3, alpha | 0x59606e, Shader.TileMode.CLAMP);
        tileGlass = new LinearGradient(0f, 0f, 0f, tiles.height,
                new int[]{0xc4828996, 0xb6515a69, 0xb23e4757},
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

        rect.set(1f, 8f, WIDTH - 1f, HEIGHT);
        fill(canvas, 33f, 0x41000000);
        rect.set(1f, 1f, WIDTH - 1f, HEIGHT - 4f);
        gradient(canvas, 32f, frameGlass);
        outline(canvas, 32f, 0x27d6e4f5, 1f / scale);

        canvas.save();
        canvas.clipPath(screen);
        rect.set(0f, 0f, WIDTH, HEIGHT);
        gradient(canvas, 0f, sky);
        drawMist(canvas, farHorizon, farMist);
        drawMist(canvas, nearHorizon, nearMist);
        drawStatus(canvas);

        if (tiles != null) {
            float dockInset = (WIDTH - tiles.dockWidth * rows.scale) / 2f;
            float dockRadius = tiles.dockRadius * rows.scale;
            rect.set(dockInset, rows.dockTop(), WIDTH - dockInset, rows.dockBottom());
            gradient(canvas, dockRadius, dockGlass);
            outline(canvas, dockRadius, 0x56ced6e3, 1f / scale);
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
        rect.set(SCREEN_INSET, SCREEN_INSET, WIDTH - SCREEN_INSET, HEIGHT - SCREEN_INSET);
        outline(canvas, SCREEN_RADIUS, 0x2c9cacc6, 1f / scale);
        canvas.restore();
    }

    private void drawMist(Canvas canvas, Path horizon, Shader mist) {
        paint.setColor(Color.WHITE);
        paint.setShader(mist);
        canvas.drawPath(horizon, paint);
        paint.setShader(null);
    }

    private void drawStatus(Canvas canvas) {
        paint.setColor(0xffd8dfe9);
        paint.setTypeface(clockFace);
        paint.setTextSize(38f);
        canvas.drawText("17:24", INSET, 74f, paint);
        rect.set(INSET + 3f, 86f, INSET + 102f, 92f);
        fill(canvas, 3f, 0x668e9bb0);

        paint.setColor(0x779eabbf);
        canvas.drawCircle(WIDTH - INSET - 78f, 54f, 5f, paint);
        canvas.drawCircle(WIDTH - INSET - 57f, 54f, 5f, paint);
        rect.set(WIDTH - INSET - 41f, 48f, WIDTH - INSET, 60f);
        fill(canvas, 6f, 0x669eabbf);
    }

    private void drawTileRow(Canvas canvas, float scale) {
        for (int i = 0; i < columns; i++) {
            float start = i * tiles.cellWidth;
            rect.set(start, 0f, start + tiles.width, tiles.height);
            gradient(canvas, tiles.radius, tileGlass);
            outline(canvas, tiles.radius, 0x52d9e3f7, 1f / scale);
            float barTop = tiles.height * .75f;
            float barHeight = Math.min(6f, tiles.height * .08f);
            rect.set(start + tiles.width * .18f, barTop, start + tiles.width * .82f, barTop + barHeight);
            fill(canvas, barHeight / 2f, 0x48d4dbe7);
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
