package com.gentv.tv;

import android.animation.ArgbEvaluator;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;

/** Shared track and thumb colors for switches on dark and light row backgrounds. */
final class ToggleAppearance {
    private ToggleAppearance() { }

    static int trackColor(boolean checked, boolean lightBackground) {
        if (checked) return 0xFF2FC66B;
        return lightBackground ? 0xFFD1D7E2 : 0x38FFFFFF;
    }

    static int trackStrokeColor(boolean lightBackground) {
        return lightBackground ? 0x1A000000 : 0x26FFFFFF;
    }

    static int thumbColor(boolean checked, boolean lightBackground) {
        return checked || lightBackground ? Color.WHITE : 0xD8FFFFFF;
    }

    private static final class TrackColors {
        static final int[] DARK = ramp(false);
        static final int[] LIGHT = ramp(true);

        private static int[] ramp(boolean lightBackground) {
            // Build once so drawing never has to box the evaluator's color arguments or result.
            ArgbEvaluator evaluator = new ArgbEvaluator();
            int[] colors = new int[256];
            Integer off = trackColor(false, lightBackground);
            Integer on = trackColor(true, lightBackground);
            for (int i = 0; i < colors.length; i++) {
                colors[i] = (Integer) evaluator.evaluate(i / 255f, off, on);
            }
            return colors;
        }
    }

    static int trackColor(float progress, boolean lightBackground) {
        return (lightBackground ? TrackColors.LIGHT : TrackColors.DARK)[Math.round(progress * 255f)];
    }

    static void prepareColors() {
        trackColor(0f, false); // Initialize both ramps before the first draw.
    }

    static float thumbScale(float progress) {
        return 1f + 0.68f * progress * (1f - progress);
    }

    static float thumbPosition(float progress, boolean rtl) { return rtl ? 1f - progress : progress; }

    static void draw(Canvas canvas, Paint paint, RectF track, float strokeWidth, float thumbRadius,
                     float progress, boolean rtl, boolean lightBackground) {
        float radius = track.height() / 2f;
        float thumbX = track.left + radius + (track.width() - track.height()) * thumbPosition(progress, rtl);
        float thumbY = track.centerY();
        paint.setColor(trackColor(progress, lightBackground));
        canvas.drawRoundRect(track, radius, radius, paint);
        if (progress < 1f) {
            float inset = strokeWidth / 2f;
            track.inset(inset, inset);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(strokeWidth);
            paint.setColor(trackStrokeColor(lightBackground));
            paint.setAlpha(Math.round(paint.getAlpha() * (1f - progress)));
            float strokeRadius = Math.max(0f, radius - inset);
            canvas.drawRoundRect(track, strokeRadius, strokeRadius, paint);
            paint.setStyle(Paint.Style.FILL);
        }
        int offAlpha = Color.alpha(thumbColor(false, lightBackground));
        paint.setColor(thumbColor(true, lightBackground));
        paint.setAlpha(Math.round(offAlpha + (255 - offAlpha) * progress));
        float halfWidth = thumbRadius * thumbScale(progress);
        track.set(thumbX - halfWidth, thumbY - thumbRadius, thumbX + halfWidth, thumbY + thumbRadius);
        canvas.drawRoundRect(track, thumbRadius, thumbRadius, paint);
    }
}
