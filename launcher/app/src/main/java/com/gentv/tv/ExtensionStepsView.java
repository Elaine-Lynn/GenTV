package com.gentv.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

/**
 * The demo's story as a storyboard: four miniature screens side by side, each drawn in the state its step ends in,
 * over a rail whose playhead follows the demo. The step being played is lit and acts itself out in miniature.
 */
final class ExtensionStepsView extends View {
    private static final int ACCENT = 0xFFAFC4FF;
    private static final int MINT = 0xFFBFF2D5;
    private static final int SCREEN = 0xFF121826;

    private final float density;
    private final String[] labels;
    private final TextPaint numberPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint labelPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dashed = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final Path path = new Path();
    private float t = ExtensionDemoTimeline.STILL;
    /** The storyboard takes two thirds of the width it is given, so it stays a caption to the demo. */
    private static final float SPAN = 2f / 3f;
    private float span, cw, sh, gap;

    ExtensionStepsView(Context context, Typeface medium, Typeface regular, String[] labels) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        float scaled = context.getResources().getDisplayMetrics().scaledDensity;
        this.labels = labels;
        numberPaint.setTypeface(medium);
        numberPaint.setTextSize(9.5f * scaled);
        if (android.os.Build.VERSION.SDK_INT >= 21) numberPaint.setLetterSpacing(0.12f);
        labelPaint.setTypeface(regular);
        labelPaint.setTextSize(12f * scaled);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        dashed.setStyle(Paint.Style.STROKE);
        dashed.setStrokeWidth(dp(0.8f));
        dashed.setPathEffect(new DashPathEffect(new float[]{dp(2f), dp(1.6f)}, 0f));
        setContentDescription(TextUtils.join(", ", labels));
    }

    /** Follows the demo to {@code t}, a fraction of its loop. */
    void setTime(float t) {
        this.t = t;
        invalidate();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        layoutColumns(w);
        Paint.FontMetrics fm = labelPaint.getFontMetrics();
        int h = Math.round(railY() + dp(12f) - fm.ascent + fm.descent + dp(1f));
        setMeasuredDimension(w, h);
    }

    private void layoutColumns(int w) {
        span = w * SPAN;
        gap = dp(10f);
        cw = (span - 3f * gap) / 4f;
        sh = cw * 9f / 16f;
    }

    private float railY() { return sh + dp(11f); }

    @Override protected void onDraw(Canvas canvas) {
        if (cw <= 0f) layoutColumns(getWidth());
        for (int i = 0; i < 4; i++) {
            float a = ExtensionDemoTimeline.step(i, t);
            float x = i * (cw + gap);
            screen(canvas, x, a);
            switch (i) {
                case 0: addPage(canvas, x, a); break;
                case 1: dropIn(canvas, x, a); break;
                case 2: showContent(canvas, x, a); break;
                default: moveAway(canvas, x, a); break;
            }
        }
        rail(canvas);
        captions(canvas);
    }

    /** A miniature TV: dark glass, a hairline rim that brightens while its step plays. */
    private void screen(Canvas canvas, float x, float a) {
        box.set(x, 0f, x + cw, sh);
        fill.setColor(SCREEN);
        fill.setAlpha(Math.round(255 * (0.55f + 0.45f * a)));
        canvas.drawRoundRect(box, dp(6f), dp(6f), fill);
        float lit = (a - 0.32f) / 0.68f;
        line.setStrokeWidth(dp(0.8f));
        line.setColor(mix(0x1FFFFFFF, 0x80FFFFFF, lit));
        box.inset(dp(0.4f), dp(0.4f));
        canvas.drawRoundRect(box, dp(6f), dp(6f), line);
        if (lit > 0.01f) {
            // A faint halo outside the rim marks the step the demo is on.
            line.setColor(scale(0x33AFC4FF, lit));
            line.setStrokeWidth(dp(2.5f));
            box.set(x - dp(2.5f), -dp(2.5f), x + cw + dp(2.5f), sh + dp(2.5f));
            canvas.drawRoundRect(box, dp(8f), dp(8f), line);
        }
    }

    /** Step 1: the extension's page, its Add to Home button filling as it installs. */
    private void addPage(Canvas canvas, float x, float a) {
        float playing = ExtensionDemoTimeline.local(0, t);
        float progress = t < 0.25f ? ExtensionDemoTimeline.installProgress(t) : 1f;
        rect(canvas, x + cw * 0.16f, sh * 0.17f, x + cw * 0.84f, sh * 0.83f, dp(4f), scale(0x17FFFFFF, a));
        float icon = sh * 0.2f;
        rect(canvas, x + cw * 0.23f, sh * 0.27f, x + cw * 0.23f + icon * 16f / 9f, sh * 0.27f + icon, dp(2f), scale(ACCENT, a));
        float textX = x + cw * 0.23f + icon * 16f / 9f + cw * 0.04f;
        rect(canvas, textX, sh * 0.29f, textX + cw * 0.24f, sh * 0.35f, dp(1f), scale(0x8CFFFFFF, a));
        rect(canvas, textX, sh * 0.40f, textX + cw * 0.15f, sh * 0.45f, dp(1f), scale(0x40FFFFFF, a));
        float l = x + cw * 0.23f, r = x + cw * 0.77f, top = sh * 0.58f, bottom = sh * 0.72f;
        float radius = (bottom - top) / 2f;
        if (progress > 0f) rect(canvas, l, top, l + (r - l) * progress, bottom, radius, scale(MINT, a));
        line.setStrokeWidth(dp(0.8f));
        line.setColor(scale(progress >= 1f ? MINT : 0xB3FFFFFF, a));
        box.set(l, top, r, bottom);
        canvas.drawRoundRect(box, radius, radius, line);
        if (playing > 0f && playing < 1f && progress <= 0f) {
            // The press: a ring that opens out from the button.
            float pulse = ExtensionDemoTimeline.buttonFocus(t);
            line.setColor(scale(0x59FFFFFF, a * pulse));
            box.set(l - dp(2f), top - dp(2f), r + dp(2f), bottom + dp(2f));
            canvas.drawRoundRect(box, radius + dp(2f), radius + dp(2f), line);
        }
    }

    /** Step 2: Home's first row, the extension's tile falling into its empty place. */
    private void dropIn(Canvas canvas, float x, float a) {
        float drop = t >= 0.25f && t < 0.47f
                ? ExtensionDemoTimeline.at(t, new float[]{0.265f, 0.31f}, new float[]{-1f, 0f}) : t < 0.25f ? -1f : 0f;
        for (int k = 0; k < 4; k++) if (k != 1) tile(canvas, x, k, 0f, scale(0x2EFFFFFF, a));
        float slot = Math.min(1f, -drop * 1.5f);
        if (slot > 0f) {
            dashed.setColor(scale(0x8CFFFFFF, a * slot));
            tileBox(x, 1, 0f);
            box.inset(-dp(1f), -dp(1f));
            canvas.drawRoundRect(box, dp(2.5f), dp(2.5f), dashed);
        }
        if (drop < -0.7f) {
            // A small chevron between the hovering tile and its place.
            tileBox(x, 1, 0f);
            float cx = box.centerX(), cy = box.top - sh * 0.09f, s = sh * 0.045f;
            line.setStrokeWidth(dp(0.9f));
            line.setColor(scale(0xB3FFFFFF, a));
            path.reset();
            path.moveTo(cx - s, cy - s * 0.5f);
            path.lineTo(cx, cy + s * 0.5f);
            path.lineTo(cx + s, cy - s * 0.5f);
            canvas.drawPath(path, line);
        }
        tile(canvas, x, 1, drop * sh * 0.36f, scale(ACCENT, a));
    }

    /** Step 3: the tile focused, its content risen onto the wallpaper above the row. */
    private void showContent(Canvas canvas, float x, float a) {
        float shown = t >= 0.47f && t < 0.69f ? ExtensionDemoTimeline.at(t, new float[]{0.47f, 0.52f}, new float[]{0f, 1f}) : 1f;
        content(canvas, x, a * shown, (1f - shown) * sh * 0.07f);
        for (int k = 0; k < 4; k++) tile(canvas, x, k, 0f, k == 1 ? scale(ACCENT, a) : scale(0x2EFFFFFF, a));
        ring(canvas, x, 1f, a);
    }

    /** Step 4: focus moves to the next tile and the content folds away. */
    private void moveAway(Canvas canvas, float x, float a) {
        float moved = t >= 0.69f && t < 0.97f ? ExtensionDemoTimeline.at(t, new float[]{0.70f, 0.73f}, new float[]{0f, 1f}) : 1f;
        content(canvas, x, a * (1f - moved), 0f);
        // What was there stays as an outline, so the step reads as "gone", not "never there".
        dashed.setColor(scale(0x33FFFFFF, a * moved));
        box.set(x + cw * 0.1f, sh * 0.16f, x + cw * 0.9f, sh * 0.56f);
        canvas.drawRoundRect(box, dp(2.5f), dp(2.5f), dashed);
        for (int k = 0; k < 4; k++) tile(canvas, x, k, 0f, k == 1 ? scale(ACCENT, a) : scale(0x2EFFFFFF, a));
        ring(canvas, x, 1f - moved, a);
    }

    /** What the extension shows: a large reading and three panels, as on the real Home. */
    private void content(Canvas canvas, float x, float a, float dy) {
        if (a <= 0.01f) return;
        rect(canvas, x + cw * 0.1f, sh * 0.17f + dy, x + cw * 0.27f, sh * 0.29f + dy, dp(1.5f), scale(0xE6FFFFFF, a));
        rect(canvas, x + cw * 0.1f, sh * 0.32f + dy, x + cw * 0.36f, sh * 0.36f + dy, dp(1f), scale(0x59FFFFFF, a));
        for (int k = 0; k < 3; k++) {
            float l = x + cw * (0.1f + k * 0.275f);
            rect(canvas, l, sh * 0.42f + dy, l + cw * 0.25f, sh * 0.56f + dy, dp(2f), scale(0x26FFFFFF, a));
        }
    }

    /** The focus ring, between the first tile (0) and the extension's tile (1). */
    private void ring(Canvas canvas, float x, float on, float a) {
        tileBox(x, 0, 0f);
        float l0 = box.left, r0 = box.right;
        tileBox(x, 1, 0f);
        float l = l0 + (box.left - l0) * on, r = r0 + (box.right - r0) * on;
        box.set(l - dp(1.8f), box.top - dp(1.8f), r + dp(1.8f), box.bottom + dp(1.8f));
        line.setStrokeWidth(dp(1.1f));
        line.setColor(scale(0xFFFFFFFF, a));
        canvas.drawRoundRect(box, dp(3.5f), dp(3.5f), line);
    }

    private void tileBox(float x, int k, float dy) {
        float w = cw * 0.17f, g = cw * 0.04f, top = sh * 0.68f + dy;
        float l = x + cw * 0.1f + k * (w + g);
        box.set(l, top, l + w, top + sh * 0.17f);
    }

    private void tile(Canvas canvas, float x, int k, float dy, int color) {
        tileBox(x, k, dy);
        fill.setColor(color);
        canvas.drawRoundRect(box, dp(2.5f), dp(2.5f), fill);
    }

    /** The rail under the screens: a track, a node per step and a playhead that follows the demo. */
    private void rail(Canvas canvas) {
        float y = railY(), inset = dp(3f), width = span - 2f * inset;
        float[] nodes = new float[5];
        for (int i = 0; i < 4; i++) nodes[i] = inset + i * (cw + gap) * width / span;
        nodes[4] = inset + width;
        float head = ExtensionDemoTimeline.playhead(t);
        int step = Math.min(3, (int) head);
        float hx = nodes[step] + (nodes[step + 1] - nodes[step]) * (head - step);
        float fade = ExtensionDemoTimeline.at(t, new float[]{0.97f, 1f}, new float[]{1f, 0f});
        line.setStrokeWidth(dp(1f));
        line.setColor(0x1FFFFFFF);
        canvas.drawLine(inset, y, inset + width, y, line);
        line.setStrokeWidth(dp(1.4f));
        line.setColor(scale(ACCENT, fade));
        if (hx > inset) canvas.drawLine(inset, y, hx, y, line);
        for (int i = 0; i < 4; i++) {
            boolean passed = hx >= nodes[i] - 0.5f && fade > 0.5f;
            fill.setColor(passed ? ACCENT : 0x47FFFFFF);
            canvas.drawCircle(nodes[i], y, dp(2f), fill);
        }
        fill.setColor(scale(0x40AFC4FF, fade));
        canvas.drawCircle(hx, y, dp(5.5f), fill);
        fill.setColor(scale(0xFFFFFFFF, fade));
        canvas.drawCircle(hx, y, dp(2.6f), fill);
    }

    /** "01  Add to Home" under each screen, lit with its step. */
    private void captions(Canvas canvas) {
        float baseline = railY() + dp(12f) - labelPaint.getFontMetrics().ascent;
        for (int i = 0; i < 4; i++) {
            float a = ExtensionDemoTimeline.step(i, t);
            float x = i * (cw + gap);
            String number = String.format(java.util.Locale.ROOT, "%02d", i + 1);
            numberPaint.setColor(scale(ACCENT, a));
            canvas.drawText(number, x, baseline, numberPaint);
            float lx = x + numberPaint.measureText(number) + dp(6f);
            labelPaint.setColor(scale(0xFFF5F7FA, a));
            CharSequence text = TextUtils.ellipsize(labels[i], labelPaint, x + cw - lx, TextUtils.TruncateAt.END);
            canvas.drawText(text, 0, text.length(), lx, baseline, labelPaint);
        }
    }

    private void rect(Canvas canvas, float l, float t, float r, float b, float radius, int color) {
        box.set(l, t, r, b);
        fill.setColor(color);
        canvas.drawRoundRect(box, radius, radius, fill);
    }

    private static int scale(int color, float a) {
        int alpha = Math.round((color >>> 24) * Math.max(0f, Math.min(1f, a)));
        return (alpha << 24) | (color & 0xFFFFFF);
    }

    private static int mix(int from, int to, float f) {
        f = Math.max(0f, Math.min(1f, f));
        int a = Math.round((from >>> 24) + ((to >>> 24) - (from >>> 24)) * f);
        return (a << 24) | (to & 0xFFFFFF);
    }

    private float dp(float value) { return value * density; }
}
