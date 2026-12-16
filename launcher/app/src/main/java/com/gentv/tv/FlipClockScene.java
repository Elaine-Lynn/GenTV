package com.gentv.tv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ComposeShader;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

import java.io.IOException;
import java.io.InputStream;

/**
 * One flip clock design at one screen size: everything that never moves in one picture, and each card's faces and
 * shadows as separate layers. All of it is drawn once, in software and off the main thread; a frame only places
 * layers. The design is a style sheet, so boxes, gradients and shadows follow the CSS painting rules, down to
 * boxes snapping to whole pixels.
 */
final class FlipClockScene {
    /** A picture with its place on the screen. */
    private static final class Layer {
        final Bitmap bitmap;
        final int x, y;
        Layer(Bitmap bitmap, int x, int y) { this.bitmap = bitmap; this.x = x; this.y = y; }
    }
    private interface Drawing { void draw(Canvas canvas); }

    /** One value of one card. The leaves differ from the resting halves only where the card itself is a photograph. */
    static final class Face {
        final String value;
        private Layer upper, lower, upperLeaf, lowerLeaf;
        private Face(String value) { this.value = value; }
    }

    /**
     * One painted half of a card. A leaf is painted from an origin of its own, which is first snapped to a whole
     * pixel, so its boxes can land a pixel away from those of the resting half it covers.
     */
    private final class Half {
        final boolean upper, leaf;
        /** The half itself, the whole card it is cut from, the number, and its share of the slit. */
        final RectF box, plate, digits, slit;
        Layer seam, shade;

        Half(Card card, boolean upper, boolean leaf, float left, float cardTop) {
            this.upper = upper;
            this.leaf = leaf;
            float axle = cardTop + card.h / 2, thick = length(style.seam / 2 + .01f), over = length(.01f);
            box = snapped(left, upper ? cardTop : axle, card.w, card.h / 2);
            plate = snapped(left, cardTop, card.w, card.h);
            digits = placed(left + (card.w - card.digitsW) / 2, cardTop + (card.h - card.digitsH) / 2, card.digitsW, card.digitsH);
            slit = snapped(left, upper ? axle + over - thick : axle - over, card.w, thick);
        }

        boolean same(Half other) {
            return box.equals(other.box) && plate.equals(other.plate) && digits.equals(other.digits) && slit.equals(other.slit);
        }
    }

    private static final class Card {
        /** Unsnapped outline of the card, and the size of its number. */
        float x, y, w, h, digitsW, digitsH;
        /** Lays the card into the photograph; null where cards face the screen. */
        Matrix pose;
        Half upper, lower, upperLeaf, lowerLeaf;
        /** What the leaves turn about, and the point the camera faces. */
        float centerX, centerY, upperAxle, lowerAxle;
        Layer leftHinge, rightHinge;
    }

    /** Where the photographed cards are, in its pixels: left and right end of the axle, half height, digits. */
    private static final float PHOTO_W = 1672, PHOTO_H = 941;
    private static final float[][] PHOTO_CARDS = {
            {361, 379.7f, 708.5f, 385.5f, 137.2f, 332, 266},
            {949, 394.1f, 1315, 397.4f, 141.7f, 346, 271}};
    /** The photograph's retaining fingers and axle caps, which stay in front of the falling leaves. */
    private static final float[][] PHOTO_HARDWARE = {
            {617, 222, 644, 222, 639, 256, 635, 262, 626, 262, 621, 256},
            {1026, 231, 1049, 231, 1045, 267, 1041, 271, 1033, 271, 1029, 266},
            {353, 334, 360, 327, 365, 332, 367, 376, 367, 426, 363, 429, 352, 418, 348, 393, 348, 359},
            {703, 341, 722, 341, 722, 441, 701, 436, 698, 392},
            {940, 370, 947, 348, 953, 345, 956, 398, 955, 445, 950, 448, 944, 437, 939, 415, 938, 392},
            {1310, 352, 1327, 351, 1327, 456, 1308, 456, 1306, 397}};
    /** Which of those is the near cap of each card: a leaf reaching towards the viewer passes in front of it. */
    private static final int[] NEAR_CAP = {2, 4};

    final FlipClockStyle style;
    final int width, height;
    /** One design unit in pixels, and the top left corner of the 16:9 stage. */
    private final float u, stageX, stageY;
    private final Context context;
    private final Card[] cards;
    private final Layer[] hardware = new Layer[PHOTO_HARDWARE.length];
    private final Bitmap still;
    private Layer dateLine;
    private Bitmap frost;
    private RectF dial, ruler;

    private final Paint layerPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint live = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path needle = new Path();
    private final Matrix matrix = new Matrix();
    private final float[] m = new float[9];

    FlipClockScene(Context context, FlipClockStyle style, int width, int height) {
        this.context = context;
        this.style = style;
        this.width = width;
        this.height = height;
        u = Math.min(width / 100f, height / 56.25f);
        stageX = (width - 100 * u) / 2;
        stageY = (height - 56.25f * u) / 2;
        cards = new Card[style.cards];
        layOut();
        still = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(still);
        canvas.drawColor(Color.BLACK);
        switch (style) {
            case GRAPHITE: drawGraphite(canvas); break;
            case GLACIER: drawGlacier(canvas); break;
            case PORCELAIN: drawPorcelain(canvas); break;
            default: drawMorning(canvas); break;
        }
        for (Card card : cards) drawCardParts(card);
        needle.moveTo(-3, 0);
        needle.lineTo(3, 0);
        needle.lineTo(1.3f, 20);
        needle.lineTo(-1.3f, 20);
        needle.close();
        still.prepareToDraw();
    }

    // ---- Layout ----

    private float x(float units) { return stageX + units * u; }
    private float y(float units) { return stageY + units * u; }
    /** A length as the layout keeps it, in 64ths of a pixel: decides which way a box near half a pixel snaps. */
    private float length(float units) { return (float) Math.floor(units * u * 64 + .001) / 64; }
    private static int snap(float value) { return (int) Math.floor(value + .5f); }
    /** A box as it is painted: its edges on whole pixels. */
    private static RectF snapped(float x, float y, float w, float h) {
        return new RectF(snap(x), snap(y), snap(x + w), snap(y + h));
    }

    /** An SVG image's box: it starts on a whole pixel and keeps its exact size. */
    private static RectF placed(float x, float y, float w, float h) {
        return new RectF(snap(x), snap(y), snap(x) + w, snap(y) + h);
    }

    private void layOut() {
        float top, gap, colon, padding;
        switch (style) {
            case GRAPHITE: top = 11.075f; gap = 1.35f; colon = 0; padding = 0; break;
            case GLACIER: top = 16.125f; gap = 2.12f; colon = 1.73f; padding = 0; break;
            default: top = 14.45f; gap = .75f; colon = 2.95f; padding = 2; break;
        }
        // The row is centred and filled from the left; a colon has a gap on either side.
        float cardW = length(style.width), space = length(gap), dots = length(colon);
        float row = 2 * length(padding) + cards.length * cardW + (cards.length - 1) * space + (colon > 0 ? dots + space : 0);
        float left = stageX + (100 * u - row) / 2 + length(padding);
        for (int i = 0; i < cards.length; i++) {
            Card card = cards[i] = new Card();
            if (style == FlipClockStyle.MORNING) {
                float[] photo = PHOTO_CARDS[i];
                float sx = 100 * u / PHOTO_W, sy = 56.25f * u / PHOTO_H;
                card.x = stageX + photo[0] * sx;
                card.y = stageY + (photo[1] - photo[4]) * sy;
                card.w = (photo[2] - photo[0]) * sx;
                card.h = photo[4] * 2 * sy;
                card.digitsW = photo[5] * sx;
                card.digitsH = photo[6] * sy;
                double slope = Math.atan2((photo[3] - photo[1]) * sy, (photo[2] - photo[0]) * sx);
                card.x = snap(card.x);
                card.y = snap(card.y);
                card.pose = new Matrix();
                card.pose.setSkew((float) Math.tan(Math.toRadians(-.35)), 0);
                Matrix skewY = new Matrix();
                skewY.setSkew(0, (float) Math.tan(slope));
                card.pose.postConcat(skewY);
                card.pose.preTranslate(-card.x, -(card.y + card.h / 2));
                card.pose.postTranslate(card.x, card.y + card.h / 2);
            } else {
                card.x = left;
                card.y = y(top);
                card.w = cardW;
                card.h = length(style.height);
                card.digitsW = length(style.digitsWidth);
                card.digitsH = length(style.digitsHeight);
                left += cardW + space + (colon > 0 && i == cards.length / 2 - 1 ? dots + space : 0);
            }
            float left0 = snap(card.x), top0 = snap(card.y), axle0 = snap(card.y + card.h / 2);
            card.upper = new Half(card, true, false, card.x, card.y);
            card.lower = new Half(card, false, false, card.x, card.y);
            card.upperLeaf = new Half(card, true, true, left0, top0);
            card.lowerLeaf = new Half(card, false, true, left0, axle0 - card.h / 2);
            card.centerX = left0 + card.w / 2;
            card.centerY = card.upperAxle = top0 + card.h / 2;
            card.lowerAxle = axle0;
        }
    }

    // ---- CSS painting ----

    private static Paint fill(int color) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        paint.setColor(color);
        return paint;
    }

    /** linear-gradient(angle, ...) over a box. */
    private static Paint gradient(RectF box, float degrees, int[] colors, float[] stops) {
        double angle = Math.toRadians(degrees), sin = Math.sin(angle), cos = Math.cos(angle);
        double half = (Math.abs(box.width() * sin) + Math.abs(box.height() * cos)) / 2;
        float dx = (float) (sin * half), dy = (float) (-cos * half);
        Paint paint = fill(Color.BLACK);
        paint.setShader(new LinearGradient(box.centerX() - dx, box.centerY() - dy, box.centerX() + dx, box.centerY() + dy,
                colors, stops, Shader.TileMode.CLAMP));
        return paint;
    }

    /** A blur of the given standard deviation. Skia turns Android's radius into 0.57735 r + 0.5. */
    private static void blur(Paint paint, float sigma) {
        if (sigma > .5f) paint.setMaskFilter(new BlurMaskFilter((sigma - .5f) / .57735f, BlurMaskFilter.Blur.NORMAL));
    }

    private static Path round(RectF box, float radius) {
        Path path = new Path();
        path.addRoundRect(box, radius, radius, Path.Direction.CW);
        return path;
    }

    /** box-shadow: lengths in units. */
    private void shadow(Canvas canvas, RectF box, float radius, float dx, float dy, float blur, float spread, int color) {
        Paint paint = fill(color);
        blur(paint, blur * u / 2);
        RectF cast = new RectF(box);
        cast.inset(-spread * u, -spread * u);
        cast.offset(dx * u, dy * u);
        float r = radius <= 0 ? 0 : radius + spread * u;
        canvas.drawRoundRect(cast, r, r, paint);
    }

    /** box-shadow: inset. The caller trims what falls outside the box. */
    private void insetShadow(Canvas canvas, RectF box, float radius, float dx, float dy, float blur, int color) {
        Paint paint = fill(color);
        blur(paint, blur * u / 2);
        RectF hole = new RectF(box);
        hole.offset(dx * u, dy * u);
        RectF around = new RectF(box);
        float margin = -(blur * 2 + Math.abs(dx) + Math.abs(dy) + 1) * u;
        around.inset(margin, margin);
        Path path = round(hole, radius);
        path.addRect(around, Path.Direction.CW);
        path.setFillType(Path.FillType.EVEN_ODD);
        canvas.drawPath(path, paint);
    }

    /** Clears everything outside the outline, with a smooth edge. */
    private static void trim(Canvas canvas, Path outline, RectF around) {
        Path outside = new Path(outline);
        RectF area = new RectF(around);
        area.inset(-16, -16);
        outside.addRect(area, Path.Direction.CW);
        outside.setFillType(Path.FillType.EVEN_ODD);
        Paint paint = fill(Color.BLACK);
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
        canvas.drawPath(outside, paint);
    }

    /** Draws in screen coordinates into a layer just large enough for the box. */
    private static Layer layer(RectF box, float margin, Bitmap.Config config, Drawing drawing) {
        RectF area = new RectF(box);
        area.inset(-margin, -margin);
        Rect bounds = new Rect();
        area.roundOut(bounds);
        // Room for smooth edges when the layer is turned; without it they stay hard.
        if (margin > 0) bounds.inset(-1, -1);
        Bitmap bitmap = Bitmap.createBitmap(bounds.width(), bounds.height(), config);
        Canvas canvas = new Canvas(bitmap);
        canvas.translate(-bounds.left, -bounds.top);
        drawing.draw(canvas);
        bitmap.prepareToDraw();
        return new Layer(bitmap, bounds.left, bounds.top);
    }

    private Bitmap asset(String name) { return asset(name, 1); }

    private Bitmap asset(String name, int sample) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        options.inScaled = false;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        try (InputStream in = context.getAssets().open("flipclock/" + name)) {
            Bitmap bitmap = BitmapFactory.decodeStream(in, null, options);
            // The pictures ship with the app: some older systems return nothing when memory runs out while decoding.
            if (bitmap == null) throw new OutOfMemoryError(name);
            return bitmap;
        } catch (IOException e) {
            throw new IllegalStateException(name, e);
        }
    }

    // ---- The parts that never move ----

    private void drawGraphite(Canvas canvas) {
        for (Card card : cards) {
            RectF box = snapped(card.x, card.y, card.w, card.h);
            float r = style.radius * u;
            shadow(canvas, box, r, 0, .27f, 0, 0, 0xFF111111);
            shadow(canvas, box, r, 0, .14f, 0, 0, 0xFF262629);
            canvas.drawRoundRect(box, r, r, fill(style.cut));
        }
        dial = placed(x(48.2f), y(42.925f), 3.6f * u, 3.6f * u);
        canvas.save();
        canvas.translate(dial.centerX(), dial.centerY());
        canvas.scale(dial.width() / 100, dial.height() / 100);
        Paint tick = fill(0);
        tick.setStyle(Paint.Style.STROKE);
        for (int i = 0; i < 60; i++) {
            boolean minor = i % 5 != 0;
            tick.setColor(minor ? 0xFF76767B : 0xFFD3D3D6);
            tick.setStrokeWidth(minor ? 1.55f : 2.7f);
            canvas.drawLine(0, -46, 0, minor ? -40 : -35, tick);
            canvas.rotate(6);
        }
        canvas.restore();
    }

    private void drawGlacier(Canvas canvas) {
        // The picture is 4K; a 1080p screen needs half of that, and a quarter of the memory.
        Bitmap wall = asset("wall.webp", width <= 1920 ? 2 : 1);
        float scale = Math.max(width / (float) wall.getWidth(), height / (float) wall.getHeight());
        float w = wall.getWidth() * scale, h = wall.getHeight() * scale;
        canvas.drawBitmap(wall, null, new RectF((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2), fill(Color.BLACK));
        wall.recycle();
        frost = asset("frost.jpg");
        for (Card card : cards) {
            RectF box = snapped(card.x, card.y, card.w, card.h);
            float r = style.radius * u;
            shadow(canvas, box, r, 0, .13f, .34f, 0, 0x2B00134F);
            shadow(canvas, box, r, 0, 1, 3, 0, 0x40071442);
        }
        for (int i = 0; i < 2; i++) {
            RectF dot = snapped(x(49.135f), y(25.895f + i * 6.73f), 1.73f * u, 1.73f * u);
            shadow(canvas, dot, dot.width() / 2, 0, .2f, .5f, 0, 0x38011771);
            canvas.drawOval(dot, fill(0xFFFAFCFF));
        }
    }

    private void drawPorcelain(Canvas canvas) {
        RectF screen = new RectF(0, 0, width, height);
        canvas.drawRect(screen, gradient(screen, 145, new int[]{0xFFF5F4EE, 0xFFD9D8CE}, null));
        RectF shell = snapped(x(10.625f), y(12.45f), 78.75f * u, 31.35f * u);
        float r = 3.15f * u;
        shadow(canvas, shell, r, 0, .06f, .16f, 0, 0xFF847E6B);
        shadow(canvas, shell, r, .45f, 2.3f, 3.65f, 0, 0x45383421);
        shadow(canvas, shell, r, 0, .68f, .68f, 0, 0x38413B29);
        shadow(canvas, shell, r, 0, .39f, .12f, 0, 0xFFACA99B);
        Layer body = layer(shell, 2, Bitmap.Config.ARGB_8888, c -> {
            c.drawRect(shell, gradient(shell, 160, new int[]{0xFFFDFCF5, 0xFFE5E4DA, 0xFFE5E4DA}, new float[]{0, .75f, 1}));
            insetShadow(c, shell, r, 0, -.32f, .4f, 0xF0FFFFFF);
            insetShadow(c, shell, r, -.19f, -.21f, .26f, 0xFFB3B1A3);
            insetShadow(c, shell, r, .16f, .18f, .23f, 0xE0FFFFFF);
            trim(c, round(shell, r), shell);
        });
        canvas.drawBitmap(body.bitmap, body.x, body.y, null);
        for (Card card : cards) {
            RectF box = snapped(card.x, card.y, card.w, card.h);
            float radius = style.radius * u;
            shadow(canvas, box, radius, 0, .15f, .25f, .18f, 0xFF5D594C);
            shadow(canvas, box, radius, 0, .18f, .09f, .2f, 0xFFFFFFFF);
            shadow(canvas, box, radius, 0, -.13f, 0, .23f, 0xFF79776C);
            shadow(canvas, box, radius, 0, 0, 0, .15f, 0xFF46443D);
            canvas.drawRoundRect(box, radius, radius, fill(style.cut));
        }
        for (int i = 0; i < 2; i++) {
            RectF dot = snapped(x(49.43f), y(23.01f + i * 5.74f), 1.14f * u, 1.14f * u);
            float radius = dot.width() / 2;
            shadow(canvas, dot, radius, 0, .09f, .08f, 0, 0xFFFFFFFF);
            Layer face = layer(dot, 2, Bitmap.Config.ARGB_8888, c -> {
                c.drawRect(dot, fill(0xFFFF5818));
                insetShadow(c, dot, radius, 0, .12f, .16f, 0xADA33700);
                trim(c, round(dot, radius), dot);
            });
            canvas.drawBitmap(face.bitmap, face.x, face.y, null);
        }
        ruler = placed(x(13.475f), y(39.93f), 73.05f * u, 2.42f * u);
        canvas.save();
        canvas.translate(ruler.left, ruler.top);
        canvas.scale(ruler.width() / 708, ruler.height() / 24);
        Paint tick = fill(0);
        tick.setStyle(Paint.Style.STROKE);
        for (int i = 0; i < 60; i++) {
            boolean minor = i % 5 != 0;
            tick.setColor(minor ? 0xFFAAA99D : 0xFF646459);
            tick.setStrokeWidth(minor ? 1 : 1.6f);
            canvas.drawLine(i * 12, 4, i * 12, minor ? 10 : 16, tick);
        }
        canvas.restore();
    }

    private void drawMorning(Canvas canvas) {
        Bitmap photo = asset("home.webp");
        RectF stage = snapped(stageX, stageY, 100 * u, 56.25f * u);
        canvas.drawBitmap(photo, null, stage, fill(Color.BLACK));
        photo.recycle();
        Shader picture = new BitmapShader(still, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        for (int i = 0; i < PHOTO_HARDWARE.length; i++) {
            float[] points = PHOTO_HARDWARE[i];
            Path outline = new Path();
            for (int p = 0; p < points.length; p += 2) {
                float px = stageX + points[p] / PHOTO_W * 100 * u, py = stageY + points[p + 1] / PHOTO_H * 56.25f * u;
                if (p == 0) outline.moveTo(px, py); else outline.lineTo(px, py);
            }
            outline.close();
            RectF box = new RectF();
            outline.computeBounds(box, true);
            Paint paint = fill(Color.BLACK);
            paint.setShader(picture);
            hardware[i] = layer(box, 1, Bitmap.Config.ARGB_8888, c -> c.drawPath(outline, paint));
        }
    }

    /** The date and the weekday, in the two designs that show them. */
    void setDate(String date, String weekday) {
        dateLine = null;
        if (style == FlipClockStyle.GRAPHITE) {
            Paint text = text(1.92f, 0xFFAEAFB4);
            float left = x(46.5f) - measure(date, text, 1.92f), right = x(53.5f), baseline = y(45.44f);
            RectF box = new RectF(left, baseline - 2 * u, right + measure(weekday, text, 1.92f), baseline + u);
            dateLine = layer(box, u, Bitmap.Config.ARGB_8888, c -> {
                drawText(c, date, left, baseline, text, 1.92f);
                drawText(c, weekday, right, baseline, text, 1.92f);
            });
        } else if (style == FlipClockStyle.GLACIER) {
            Paint text = text(2.16f, 0xFFFFFFFF);
            text.setShadowLayer(Math.max(.01f, (.25f * u - .5f) / .57735f), 0, .06f * u, 0x4A133471);
            float first = measure(date, text, 2.16f) + 1.22f * u, all = first + measure(weekday, text, 2.16f);
            float left = stageX + 50 * u - all / 2, baseline = y(10.73f);
            RectF box = new RectF(left, baseline - 2 * u, left + all, baseline + u);
            dateLine = layer(box, u, Bitmap.Config.ARGB_8888, c -> {
                drawText(c, date, left, baseline, text, 2.16f);
                drawText(c, weekday, left + first, baseline, text, 2.16f);
            });
        }
    }

    /** The date's size in units. Its letters are 0.035 em apart, one by one because Android 4 has no letter spacing. */
    private Paint text(float size, int color) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        paint.setTextSize(size * u);
        paint.setColor(color);
        return paint;
    }

    /**
     * Many TVs have Chinese characters in one weight only, thinner than the medium the design asks for, and Android 4
     * has no medium digits or letters either. Those are thickened to medium, so that the whole date looks alike.
     */
    private static boolean thin(Typeface medium, String sample) {
        return ink(medium, sample) == ink(Typeface.create("sans-serif", Typeface.NORMAL), sample);
    }

    private static int ink(Typeface typeface, String sample) {
        Bitmap bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(typeface);
        paint.setTextSize(48);
        new Canvas(bitmap).drawText(sample, 8, 48, paint);
        int[] pixels = new int[64 * 64];
        bitmap.getPixels(pixels, 0, 64, 0, 0, 64, 64);
        int sum = 0;
        for (int pixel : pixels) sum += pixel >>> 24;
        return sum;
    }

    /** Widths of 0 to 9 in the design's font, in em, so the date is spaced the same in whatever font the TV has. */
    private static final float[] DIGIT_WIDTHS = {.6245f, .4569f, .5796f, .6059f, .6201f, .5995f, .6302f, .5565f, .6175f, .6302f};

    private float advance(String text, int i, Paint paint, float size) {
        char c = text.charAt(i);
        return (c >= '0' && c <= '9' ? DIGIT_WIDTHS[c - '0'] * size * u : paint.measureText(text, i, i + 1)) + .035f * size * u;
    }

    private float measure(String text, Paint paint, float size) {
        float total = 0;
        for (int i = 0; i < text.length(); i++) total += advance(text, i, paint, size);
        return total;
    }

    private void drawText(Canvas canvas, String text, float left, float baseline, Paint paint, float size) {
        boolean thinChinese = thin(paint.getTypeface(), "日"), thinLatin = thin(paint.getTypeface(), "5");
        for (int i = 0; i < text.length(); i++) {
            float advance = advance(text, i, paint, size), spare = advance - .035f * size * u - paint.measureText(text, i, i + 1);
            // Chinese characters sit a little lower in the design's font than in Android's.
            boolean chinese = text.charAt(i) >= 0x2E80;
            float drop = chinese ? .013f * size * u : 0;
            paint.setStyle((chinese ? thinChinese : thinLatin) ? Paint.Style.FILL_AND_STROKE : Paint.Style.FILL);
            paint.setStrokeWidth(.02f * size * u);
            canvas.drawText(text, i, i + 1, left + spare / 2, baseline + drop, paint);
            left += advance;
        }
    }

    // ---- Cards ----

    /** Half a card: round at its free edge, square at the axle. */
    private Path halfOutline(RectF box, boolean upper) {
        float r = style.radius * u;
        Path path = new Path();
        path.addRoundRect(box, upper ? new float[]{r, r, r, r, 0, 0, 0, 0} : new float[]{0, 0, 0, 0, r, r, r, r}, Path.Direction.CW);
        return path;
    }

    private void drawCardParts(Card card) {
        for (Half half : new Half[]{card.upper, card.lower, card.upperLeaf, card.lowerLeaf}) {
            RectF box = half.box;
            float depth = (style.seam / 2 + .2f) * u, rim = rim(half.leaf);
            RectF strip = new RectF(box.left, half.upper ? box.bottom - depth : box.top, box.right, half.upper ? box.bottom : box.top + depth);
            half.seam = layer(strip, rim, Bitmap.Config.ARGB_8888, c -> drawSeam(c, half));
            if (half == card.lower && style == FlipClockStyle.MORNING) {
                Paint paint = gradient(box, 180, new int[]{0xFF382005, 0xFF4A2407, 0x11673A17}, new float[]{0, .5f, 1});
                half.shade = layer(box, 0, Bitmap.Config.ARGB_8888, c -> c.drawPath(halfOutline(box, false), paint));
            } else {
                half.shade = layer(box, rim, Bitmap.Config.ALPHA_8, c -> c.drawPath(halfOutline(box, half.upper), fill(Color.BLACK)));
            }
        }
        if (style == FlipClockStyle.GRAPHITE) {
            card.leftHinge = hinge(card, card.x + .52f * u);
            card.rightHinge = hinge(card, card.x + card.w - 1.06f * u);
        }
    }

    /** The straight edges of a falling leaf are smooth on porcelain and paper, and hard on the two dark designs. */
    private float rim(boolean leaf) {
        return style == FlipClockStyle.PORCELAIN || leaf && style == FlipClockStyle.MORNING ? .5f : 0;
    }

    /** Half of the slit between the two halves, with its shadow or glint on the card. */
    private void drawSeam(Canvas canvas, Half half) {
        RectF box = half.box, slit = half.slit;
        canvas.save();
        if (half.upper) canvas.clipRect(box.left, box.top, box.right, slit.top);
        else canvas.clipRect(box.left, slit.bottom, box.right, box.bottom);
        if (style == FlipClockStyle.MORNING) {
            if (half.upper) shadow(canvas, slit, 0, 0, -.045f, .015f, 0, 0x77FFFFFF);
            else shadow(canvas, slit, 0, 0, .05f, .05f, 0, 0x99FFFFFF);
        } else {
            if (half.upper) shadow(canvas, slit, 0, 0, -.045f, .035f, 0, 0x55000000);
            else shadow(canvas, slit, 0, 0, .06f, .04f, 0, 0x22FFFFFF);
        }
        canvas.restore();
        canvas.save();
        canvas.clipRect(box);
        canvas.drawRect(slit, fill(style.cut));
        canvas.restore();
    }

    private Layer hinge(Card card, float left) {
        RectF box = snapped(left, card.y + card.h / 2 - 1.05f * u, .54f * u, 2.1f * u);
        float r = .17f * u;
        return layer(box, .4f * u, Bitmap.Config.ARGB_8888, c -> {
            shadow(c, box, r, 0, .16f, .05f, 0, 0x28FFFFFF);
            shadow(c, box, r, 0, 0, 0, .11f, 0xFF080809);
            Layer body = layer(box, 1, Bitmap.Config.ARGB_8888, b -> {
                b.drawRect(box, gradient(box, 180, new int[]{0xFF424246, 0xFF151517, 0xFF080808, 0xFF2C2C2F, 0xFF111111},
                        new float[]{0, .36f, .5f, .95f, 1}));
                insetShadow(b, box, r, .06f, 0, .08f, 0x20FFFFFF);
                trim(b, round(box, r), box);
            });
            c.drawBitmap(body.bitmap, body.x, body.y, null);
        });
    }

    /** Draws a value for a card. Any thread. */
    Face face(int index, String value) {
        Card card = cards[index];
        boolean photo = style == FlipClockStyle.MORNING;
        Face face = new Face(value);
        face.upper = drawHalf(card.upper, index, value, false);
        face.lower = drawHalf(card.lower, index, value, false);
        face.upperLeaf = !photo && card.upperLeaf.same(card.upper) ? face.upper : drawHalf(card.upperLeaf, index, value, photo);
        face.lowerLeaf = !photo && card.lowerLeaf.same(card.lower) ? face.lower : drawHalf(card.lowerLeaf, index, value, photo);
        return face;
    }

    /** paper: the photographed cards' leaves are drawn as paper, with a shadow of their own; their resting halves are in the picture. */
    private Layer drawHalf(Half half, int index, String value, boolean paper) {
        RectF box = half.box, plate = half.plate;
        boolean upper = half.upper;
        return layer(box, paper ? .4f * u : rim(half.leaf), Bitmap.Config.ARGB_8888, c -> {
            drawPlate(c, plate, index, upper, paper);
            drawDigits(c, half, value);
            // The card and the half cut from it share their rounded corners, and each smooths them.
            trim(c, round(plate, style.radius * u), plate);
            trim(c, halfOutline(box, upper), plate);
            if (paper) {
                Path outline = halfOutline(box, upper);
                Paint paint = fill(0x91472305);
                blur(paint, .035f * u);
                paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OVER));
                outline.offset(0, .085f * u);
                c.drawPath(outline, paint);
            }
        });
    }

    private void drawPlate(Canvas canvas, RectF plate, int index, boolean upper, boolean paper) {
        float r = style.radius * u;
        switch (style) {
            case GRAPHITE:
                canvas.drawRect(plate, upper
                        ? gradient(plate, 166, new int[]{0xFF27272A, 0xFF1B1B1E, 0xFF121214}, new float[]{0, .49f, 1})
                        : gradient(plate, 175, new int[]{0xFF242427, 0xFF19191B, 0xFF151517}, new float[]{0, .66f, 1}));
                insetShadow(canvas, plate, r, .06f, 0, .08f, 0x08FFFFFF);
                insetShadow(canvas, plate, r, 0, -.11f, .08f, 0x55000000);
                insetShadow(canvas, plate, r, 0, .095f, .05f, 0x1DFFFFFF);
                break;
            case GLACIER: {
                float left = plate.left + (index == 0 ? -12.62f : -54.98f) * u, top = plate.top + (plate.height() - 58.5f * u) * .566f;
                canvas.drawBitmap(frost, null, new RectF(left, top, left + 104 * u, top + 58.5f * u), fill(Color.BLACK));
                // "transparent" fades the colour beside it, which is what a premultiplied gradient does.
                canvas.drawRect(plate, upper
                        ? gradient(plate, 155, new int[]{0x47FFFFFF, 0x00FFFFFF, 0x0092C6FF, 0x1692C6FF}, new float[]{0, .55f, .55f, 1})
                        : gradient(plate, 162, new int[]{0x37ACCBF9, 0x1D214999}, null));
                insetShadow(canvas, plate, r, 0, 0, 1.2f, 0x38C2EDFF);
                insetShadow(canvas, plate, r, -.1f, 0, .15f, 0x66FFFFFF);
                insetShadow(canvas, plate, r, .1f, 0, .11f, 0x52FFFFFF);
                insetShadow(canvas, plate, r, 0, -.08f, .07f, 0x6BFFFFFF);
                insetShadow(canvas, plate, r, 0, .12f, .09f, 0x95FFFFFF);
                drawReflection(canvas, plate, r);
                break;
            }
            case PORCELAIN:
                canvas.drawRect(plate, upper
                        ? gradient(plate, 170, new int[]{0xFFFCFCF6, 0xFFEBEAE2, 0xFFE5E4DB}, new float[]{0, .51f, 1})
                        : gradient(plate, 175, new int[]{0xFFFFFEF7, 0xFFEAE9DF, 0xFFDAD9CE}, new float[]{0, .85f, 1}));
                insetShadow(canvas, plate, r, -.13f, -.03f, .1f, 0x44686358);
                insetShadow(canvas, plate, r, 0, -.2f, .14f, 0x6678766A);
                insetShadow(canvas, plate, r, .12f, .08f, .18f, 0xFFFFFFFF);
                break;
            default:
                if (!paper) return;
                canvas.drawRect(plate, gradient(plate, 154, new int[]{0xFFFAEBDB, 0xFFF4E5D4, 0xFFECD9C1}, new float[]{0, .66f, 1}));
                insetShadow(canvas, plate, r, 0, -.14f, .09f, 0x587D492A);
                insetShadow(canvas, plate, r, 0, .11f, .06f, 0x88FFFFFF);
                break;
        }
    }

    /** The slanted reflection on the glass and its hairline border. The gradient repeats under the border, as in CSS. */
    private void drawReflection(Canvas canvas, RectF plate, float radius) {
        float line = Math.max(1, (float) Math.floor(.07f * u));
        RectF inner = new RectF(plate);
        inner.inset(line, line);
        RectF tileBox = new RectF(0, 0, inner.width(), inner.height());
        Bitmap tile = Bitmap.createBitmap((int) inner.width(), (int) inner.height(), Bitmap.Config.ARGB_8888);
        new Canvas(tile).drawRect(tileBox, gradient(tileBox, 140,
                new int[]{0x21FFFFFF, 0x00FFFFFF, 0x00D5EBFF, 0x18D5EBFF}, new float[]{0, .25f, .70f, 1}));
        BitmapShader repeat = new BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        Matrix at = new Matrix();
        at.setTranslate(inner.left, inner.top);
        repeat.setLocalMatrix(at);
        Paint paint = fill(Color.BLACK);
        paint.setShader(repeat);
        canvas.drawRoundRect(plate, radius, radius, paint);
        Path border = round(plate, radius);
        border.addRoundRect(inner, radius - line, radius - line, Path.Direction.CW);
        border.setFillType(Path.FillType.EVEN_ODD);
        canvas.drawPath(border, fill(0x38FFFFFF));
    }

    private void drawDigits(Canvas canvas, Half half, String value) {
        RectF box = half.digits;
        float viewWidth = value.length() == 2 ? 120 + style.spacing : 120;
        Matrix scale = new Matrix();
        scale.setScale(box.width() / viewWidth, box.height() / 170);
        scale.postTranslate(box.left, box.top);
        if (style == FlipClockStyle.GLACIER) {
            // drop-shadow(0 .24 .35): here the blur is the standard deviation itself.
            Paint shadow = fill(0x22001E63);
            blur(shadow, .35f * u);
            Path all = new Path();
            for (int i = 0; i < value.length(); i++) all.addPath(FlipClockDigits.digit(value, i, style.spacing));
            all.setFillType(Path.FillType.EVEN_ODD);
            all.transform(scale);
            all.offset(0, .24f * u);
            canvas.drawPath(all, shadow);
        }
        Paint ink = fill(half.upper ? style.upperInk : style.lowerInk);
        canvas.save();
        canvas.concat(scale);
        for (int i = 0; i < value.length(); i++) {
            Path digit = FlipClockDigits.digit(value, i, style.spacing);
            ink.setStyle(Paint.Style.FILL);
            canvas.drawPath(digit, ink);
            if (style.stroke > 0) {
                ink.setStyle(Paint.Style.STROKE);
                ink.setStrokeWidth(style.stroke);
                ink.setStrokeJoin(Paint.Join.ROUND);
                canvas.drawPath(digit, ink);
            }
        }
        canvas.restore();
    }

    // ---- A frame ----

    void drawStill(Canvas canvas) {
        canvas.drawBitmap(still, 0, 0, null);
        if (dateLine != null) place(canvas, dateLine);
    }

    /** A card at rest. */
    void drawCard(Canvas canvas, int index, Face face) {
        Card card = cards[index];
        pose(canvas, card);
        place(canvas, face.upper);
        place(canvas, card.upper.seam);
        place(canvas, face.lower);
        place(canvas, card.lower.seam);
        drawHinges(canvas, card);
        canvas.restore();
    }

    private static void pose(Canvas canvas, Card card) {
        canvas.save();
        if (card.pose != null) canvas.concat(card.pose);
    }

    /** A card whose leaf has fallen by angle degrees, from the old value to the new one. */
    void drawFlip(Canvas canvas, int index, Face old, Face next, double angle) {
        Card card = cards[index];
        boolean photo = card.pose != null, first = angle < 90;
        double turn = first ? -angle : 180 - angle;
        double sin = Math.sin(Math.toRadians(turn)), cos = Math.cos(Math.toRadians(turn));
        pose(canvas, card);
        place(canvas, next.upper);
        shade(canvas, card.upper.shade, photo ? .28 * Math.max(0, 1 - angle / 105) : .38 * Math.max(0, 1 - angle / 100));
        place(canvas, card.upper.seam);
        place(canvas, old.lower);
        shade(canvas, card.lower.shade, photo ? .64 * Math.pow(angle / 180, 1.15) : .52 * Math.pow(angle / 180, 1.8));
        place(canvas, card.lower.seam);

        // Turns about the axle, seen from a camera in front of the card's centre. The photographed leaves also lean
        // to the camera's left as they come forward.
        float axle = first ? card.upperAxle : card.lowerAxle;
        m[0] = 1; m[1] = photo ? (float) (-.285 * sin) : 0; m[2] = 0;
        m[3] = 0; m[4] = (float) cos; m[5] = axle - card.centerY;
        m[6] = 0; m[7] = (float) (-sin / (style.perspective * u)); m[8] = 1;
        matrix.setValues(m);
        matrix.preTranslate(-card.centerX, -axle);
        matrix.postTranslate(card.centerX, card.centerY);
        Half leaf = first ? card.upperLeaf : card.lowerLeaf;
        canvas.save();
        canvas.concat(matrix);
        place(canvas, first ? old.upperLeaf : next.lowerLeaf);
        shade(canvas, leaf.shade, photo ? (first ? .27 : .105) * Math.abs(sin) : first ? .52 * angle / 90 : .32 * (180 - angle) / 90);
        place(canvas, leaf.seam);
        canvas.restore();
        drawHinges(canvas, card);
        canvas.restore();
    }

    private void drawHinges(Canvas canvas, Card card) {
        if (card.leftHinge == null) return;
        place(canvas, card.leftHinge);
        place(canvas, card.rightHinge);
    }

    /** What stays in front of the cards and what follows the second. Angles are NaN for cards at rest. */
    void drawFront(Canvas canvas, int second, double[] angles) {
        if (style == FlipClockStyle.MORNING) {
            for (int i = 0; i < hardware.length; i++) {
                int near = i == NEAR_CAP[0] ? 0 : i == NEAR_CAP[1] ? 1 : -1;
                if (near >= 0 && !Double.isNaN(angles[near])) drawNearCap(canvas, hardware[i], PHOTO_CARDS[near][1], angles[near]);
                else place(canvas, hardware[i]);
            }
        } else if (style == FlipClockStyle.GRAPHITE) {
            canvas.save();
            canvas.translate(dial.centerX(), dial.centerY());
            canvas.scale(dial.width() / 100, dial.height() / 100);
            canvas.rotate(second * 6);
            live.setColor(0xFFFF7029);
            live.setStrokeWidth(3.4f);
            live.setStrokeCap(Paint.Cap.ROUND);
            canvas.drawLine(0, 10, 0, -46, live);
            canvas.drawCircle(0, 0, 6, live);
            live.setColor(Color.BLACK);
            canvas.drawCircle(0, 0, 2, live);
            canvas.restore();
        } else if (style == FlipClockStyle.PORCELAIN) {
            canvas.save();
            canvas.translate(ruler.left, ruler.top);
            canvas.scale(ruler.width() / 708, ruler.height() / 24);
            canvas.translate(second * 12, 0);
            live.setColor(0xFFFF5413);
            canvas.drawPath(needle, live);
            canvas.restore();
        }
    }

    /** The cap nearest the camera covers less of a leaf the further it comes forward. */
    private void drawNearCap(Canvas canvas, Layer cap, float axle, double angle) {
        double depth = Math.min(1, (angle < 90 ? angle : 180 - angle) / 28), inset = depth * (52 - 9);
        float scale = 56.25f * u / PHOTO_H, top = stageY + (float) (axle - 55 + inset) * scale, bottom = stageY + (float) (axle + 55 - inset) * scale;
        float edge = 2 * scale / (bottom - top);
        BitmapShader picture = new BitmapShader(cap.bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        LinearGradient window = new LinearGradient(0, top - cap.y, 0, bottom - cap.y,
                new int[]{0, 0xFF000000, 0xFF000000, 0}, new float[]{0, edge, 1 - edge, 1}, Shader.TileMode.CLAMP);
        Paint paint = new Paint();
        paint.setShader(new ComposeShader(picture, window, PorterDuff.Mode.DST_IN));
        canvas.save();
        canvas.translate(cap.x, cap.y);
        canvas.drawRect(0, 0, cap.bitmap.getWidth(), cap.bitmap.getHeight(), paint);
        canvas.restore();
    }

    private void place(Canvas canvas, Layer layer) {
        layerPaint.setAlpha(255);
        canvas.drawBitmap(layer.bitmap, layer.x, layer.y, layerPaint);
    }

    /** A shadow falling on a half: a tinted silhouette, or a picture of its own. */
    private void shade(Canvas canvas, Layer layer, double opacity) {
        int alpha = (int) Math.round(255 * opacity);
        if (alpha <= 0) return;
        layerPaint.setColor(style == FlipClockStyle.MORNING ? 0xFF3F1F05 : 0xFF000000);
        layerPaint.setAlpha(alpha);
        canvas.drawBitmap(layer.bitmap, layer.x, layer.y, layerPaint);
    }
}
