package com.gentv.tv;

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

    static void draw(Canvas canvas, Paint paint, RectF track, float strokeWidth, float thumbRadius,
                     float position, boolean checked, boolean lightBackground) {
        float radius = track.height() / 2f;
        float thumbX = track.left + radius + (track.width() - track.height()) * position;
        float thumbY = track.centerY();
        paint.setColor(trackColor(checked, lightBackground));
        canvas.drawRoundRect(track, radius, radius, paint);
        if (!checked) {
            float inset = strokeWidth / 2f;
            track.inset(inset, inset);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(strokeWidth);
            paint.setColor(trackStrokeColor(lightBackground));
            float strokeRadius = Math.max(0f, radius - inset);
            canvas.drawRoundRect(track, strokeRadius, strokeRadius, paint);
            paint.setStyle(Paint.Style.FILL);
            track.inset(-inset, -inset);
        }
        paint.setColor(thumbColor(checked, lightBackground));
        canvas.drawCircle(thumbX, thumbY, thumbRadius, paint);
    }
}
