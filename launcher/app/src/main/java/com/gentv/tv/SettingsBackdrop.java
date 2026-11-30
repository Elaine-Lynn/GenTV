package com.gentv.tv;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/** The same quiet dark background for Wallpaper & Screensaver and the file receiver. */
final class SettingsBackdrop extends Drawable {
    private final Paint base = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowTop = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowBottom = new Paint(Paint.ANTI_ALIAS_FLAG);

    @Override protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        float w = Math.max(1f, bounds.width());
        float h = Math.max(1f, bounds.height());
        base.setShader(new LinearGradient(0f, 0f, 0f, h,
                0xFF0A0D14, 0xFF06080C, Shader.TileMode.CLAMP));
        glowTop.setShader(new RadialGradient(w * 0.82f, h * 0.08f, w * 0.56f,
                0x2A255294, 0x000A0D14, Shader.TileMode.CLAMP));
        glowBottom.setShader(new RadialGradient(w * 0.14f, h * 0.88f, w * 0.46f,
                0x183D2E6B, 0x0006080C, Shader.TileMode.CLAMP));
    }

    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        canvas.drawRect(bounds, base);
        canvas.drawRect(bounds, glowTop);
        canvas.drawRect(bounds, glowBottom);
    }

    @Override public void setAlpha(int alpha) {
        base.setAlpha(alpha);
        glowTop.setAlpha(alpha);
        glowBottom.setAlpha(alpha);
    }

    @Override public void setColorFilter(ColorFilter filter) {
        base.setColorFilter(filter);
        glowTop.setColorFilter(filter);
        glowBottom.setColorFilter(filter);
    }

    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}
