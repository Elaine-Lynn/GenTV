package com.gentv.tv;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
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
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.View;
import android.view.Window;
import android.widget.TextView;

import androidx.annotation.DimenRes;

/**
 * Opens the Control Center from Home and draws its multi-layer Apple translucent smoked glass
 * surface with overhead sheen and directional rim. The wallpaper row's picture is
 * {@link WallpaperThumbnail}'s cached thumbnail.
 */
final class QuickSettingsGlass {
    private static java.lang.ref.WeakReference<MainActivity> home = new java.lang.ref.WeakReference<>(null);

    static final float RIM_PX = 1.5f, FOCUS_SCALE = 1.02f;
    static final int TOP = 0xCA141927, BOTTOM = 0xDE090E19;
    static final int WHITE = 0xFFFFFFFF, DARK = 0xFF121418, LIGHT = 0xFFF5F7FA;
    static final int DANGER = 0xFFFF9C9E, DANGER_FOCUS = 0xFFCA242D;
    private static final int[] FOCUSED = {android.R.attr.state_focused};
    private static final int[] PRESSED = {android.R.attr.state_pressed};
    private static final int[] DISABLED = {-android.R.attr.state_enabled};
    private static final int[] IDLE = {};

    private QuickSettingsGlass() {}

    static Window homeWindow() {
        MainActivity source = home.get();
        return source == null || source.isDestroyed() ? null : source.getWindow();
    }

    static void trimHomeMemory() {
        MainActivity source = home.get();
        if (source != null && !source.isDestroyed()) source.releaseMemoryForCleanup();
    }

    static void open(Activity activity) {
        open(activity, null);
    }

    static void open(Activity activity, android.os.Bundle restoreState) {
        Intent intent = new Intent(activity, QuickSettingsActivity.class);
        if (activity instanceof MainActivity) {
            home = new java.lang.ref.WeakReference<>((MainActivity) activity);
            intent.putExtra(QuickSettingsActivity.EXTRA_FROM_HOME, true);
        }
        if (restoreState != null) intent.putExtra(QuickSettingsActivity.EXTRA_RESTORE_STATE, restoreState);
        activity.startActivity(intent);
        if (restoreState != null) activity.overridePendingTransition(0, 0);
    }

    /**
     * Multi-layer smoked Apple glass surface: ~75% opaque dark tint directly over the live
     * window, subtle top overhead sheen, and a directional specular rim brightest along the top edge.
     */
    static Drawable surface(float radiusPx, float strokePx, boolean translucent) {
        return new GlassSurfaceDrawable(radiusPx, strokePx,
                translucent ? 0xBA10141C : 0xD9141820,
                translucent ? 0xC40A0D14 : 0xE60D1017);
    }

    private static final java.util.HashMap<Class<?>, java.lang.ref.WeakReference<Activity>> underlays =
            new java.util.HashMap<>();

    static Intent from(Activity activity, Class<? extends Activity> target) {
        rememberUnderlay(activity, target);
        return new Intent(activity, target);
    }

    static void rememberUnderlay(Activity activity, Class<? extends Activity> target) {
        underlays.put(target, new java.lang.ref.WeakReference<>(activity));
    }

    static Window takeUnderlay(Activity target) {
        java.lang.ref.WeakReference<Activity> ref = underlays.remove(target.getClass());
        Activity source = ref == null ? null : ref.get();
        return source == null || source.isDestroyed() ? null : DialogBackdrop.hostWindow(source);
    }

    static Drawable panelSurface(Context context, @DimenRes int radius) {
        return new GlassSurfaceDrawable(context.getResources().getDimension(radius), RIM_PX, TOP, BOTTOM);
    }

    static DialogBackdrop frost(View panel, @DimenRes int radius, Window source, Window target) {
        GlassSurfaceDrawable surface = localSurface(panel, radius);
        panel.setBackground(surface);
        return new DialogBackdrop(panel, surface, source, null, target);
    }

    static void frostBehind(View panel, @DimenRes int radius, View source) {
        GlassSurfaceDrawable surface = localSurface(panel, radius);
        panel.setBackground(surface);
        new DialogBackdrop(panel, surface, null, source, null);
    }

    static GlassSurfaceDrawable localSurface(View panel, @DimenRes int radius) {
        GlassSurfaceDrawable surface = new GlassSurfaceDrawable(panel.getResources().getDimension(radius),
                RIM_PX, TOP, BOTTOM);
        surface.panel = panel;
        return surface;
    }

    static int size(Context context, @DimenRes int dimen) {
        return context.getResources().getDimensionPixelSize(dimen);
    }

    static void pad(View panel) {
        int padding = size(panel.getContext(), R.dimen.glass_panel_padding);
        panel.setPadding(padding, padding, padding, padding);
    }

    static int dp(Context context, float size) { return Math.round(density(context) * size); }

    private static float density(Context context) {
        return context.getResources().getDisplayMetrics().density;
    }

    static boolean motion(Context context) {
        Config config = Config.load(context);
        return config.animations && !config.reducedMotion;
    }

    static ColorStateList ink(boolean destructive) {
        return new ColorStateList(new int[][]{DISABLED, FOCUSED, PRESSED, IDLE},
                new int[]{0x80FFFFFF, destructive ? WHITE : DARK, destructive ? WHITE : DARK,
                        destructive ? DANGER : LIGHT});
    }

    static StateListDrawable control(Context context, boolean destructive, boolean emphasized) {
        return control(context, 1f, destructive, emphasized);
    }

    static StateListDrawable control(Context context, float scale, boolean destructive, boolean emphasized) {
        float radius = context.getResources().getDimension(R.dimen.glass_control_radius) * scale;
        int stroke = Math.max(1, Math.round(density(context) * scale));
        StateListDrawable result = new StateListDrawable();
        result.addState(DISABLED, shape(radius, stroke, 0x0AFFFFFF, 0));
        result.addState(FOCUSED, shape(radius, stroke, destructive ? DANGER_FOCUS : WHITE, 0));
        result.addState(PRESSED, shape(radius, stroke, destructive ? 0xFFAA1924 : 0xFFE6EFFB, 0));
        result.addState(IDLE, shape(radius, stroke, destructive ? 0x34F34953 : emphasized ? 0x26FFFFFF : 0x15FFFFFF,
                destructive ? 0x54FA727B : 0x22FFFFFF));
        return result;
    }

    static void row(View view, boolean destructive, boolean emphasized) {
        row(view, destructive, emphasized, motion(view.getContext()));
    }

    static void row(View view, boolean destructive, boolean emphasized, boolean motion) {
        view.setBackground(control(view.getContext(), destructive, emphasized));
        CompatApi.disableDefaultFocusHighlight(view);
        View.OnFocusChangeListener previous = view.getOnFocusChangeListener();
        view.setOnFocusChangeListener((v, focused) -> {
            if (previous != null) previous.onFocusChange(v, focused);
            lift(v, focused, motion);
        });
    }

    static void action(TextView view, boolean destructive, boolean emphasized) {
        view.setTextColor(ink(destructive));
        row(view, destructive, emphasized);
    }

    static void lift(View view, boolean focused, boolean motion) {
        CompatApi.elevation(view, focused ? dp(view.getContext(), 4) : 0f);
        float scale = focused && motion ? FOCUS_SCALE : 1f;
        view.animate().cancel();
        if (motion) view.animate().scaleX(scale).scaleY(scale).setDuration(150)
                .setInterpolator(CompatApi.easeOut()).start();
        else {
            view.setScaleX(scale);
            view.setScaleY(scale);
        }
    }

    static void input(View view) {
        float radius = view.getResources().getDimension(R.dimen.glass_control_radius);
        int stroke = Math.max(1, dp(view.getContext(), 1));
        GradientDrawable glow = shape(radius, stroke, 0x244A9EFF, 0x606CB4FF);
        GradientDrawable field = shape(radius, stroke, 0x24223751, WHITE);
        LayerDrawable focused = new LayerDrawable(new Drawable[]{glow, field});
        int inset = Math.max(1, dp(view.getContext(), 2));
        focused.setLayerInset(1, inset, inset, inset, inset);
        StateListDrawable states = new StateListDrawable();
        states.addState(FOCUSED, focused);
        states.addState(IDLE, shape(radius, stroke, 0x18FFFFFF, 0x40FFFFFF));
        int left = view.getPaddingLeft(), top = view.getPaddingTop();
        int right = view.getPaddingRight(), bottom = view.getPaddingBottom();
        view.setBackground(states);
        view.setPadding(left, top, right, bottom);
        CompatApi.disableDefaultFocusHighlight(view);
    }

    private static GradientDrawable shape(float radius, int strokeWidth, int fill, int stroke) {
        GradientDrawable result = new GradientDrawable();
        result.setCornerRadius(radius);
        result.setColor(fill);
        if (stroke != 0) result.setStroke(strokeWidth, stroke);
        return result;
    }

    static final class GlassSurfaceDrawable extends Drawable {
        float radius;
        private View panel;
        private DialogBackdrop.Frame frame;
        private final Paint blur = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

        void setFrame(DialogBackdrop.Frame frame) {
            this.frame = frame;
            invalidateSelf();
        }

        void setCornerRadius(float radius) {
            this.radius = radius;
            invalidateSelf();
        }

        private final float strokeWidth;
        private final int topColor;
        private final int bottomColor;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF boundsF = new RectF();
        private final RectF rimRect = new RectF();

        GlassSurfaceDrawable(float radius, float strokeWidth, int topColor, int bottomColor) {
            this.radius = radius;
            this.strokeWidth = strokeWidth;
            this.topColor = topColor;
            this.bottomColor = bottomColor;
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(strokeWidth);
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            float h = Math.max(1f, bounds.height());
            boundsF.set(bounds);
            float half = strokeWidth * 0.5f;
            rimRect.set(bounds.left + half, bounds.top + half, bounds.right - half, bounds.bottom - half);
            fill.setShader(new LinearGradient(0f, bounds.top, 0f, bounds.bottom,
                    topColor, bottomColor, Shader.TileMode.CLAMP));
            sheen.setShader(new LinearGradient(0f, bounds.top, 0f, bounds.top + h * 0.30f,
                    0x1FFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
            rim.setShader(new LinearGradient(0f, bounds.top, 0f, bounds.bottom,
                    new int[]{0x6BFFFFFF, 0x24FFFFFF, 0x30FFFFFF},
                    new float[]{0f, 0.42f, 1f},
                    Shader.TileMode.CLAMP));
        }

        @Override
        public void draw(Canvas canvas) {
            if (frame != null) frame.draw(panel, canvas, boundsF, radius, blur);
            canvas.drawRoundRect(boundsF, radius, radius, fill);
            canvas.save();
            canvas.clipRect(boundsF.left, boundsF.top, boundsF.right, boundsF.top + boundsF.height() * 0.32f);
            canvas.drawRoundRect(boundsF, radius, radius, sheen);
            canvas.restore();
            float rimRadius = Math.max(0f, radius - strokeWidth * 0.5f);
            canvas.drawRoundRect(rimRect, rimRadius, rimRadius, rim);
        }

        @Override
        public void setAlpha(int alpha) {
            blur.setAlpha(alpha);
            fill.setAlpha(alpha);
            sheen.setAlpha(alpha);
            rim.setAlpha(alpha);
            invalidateSelf();
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            fill.setColorFilter(colorFilter);
            sheen.setColorFilter(colorFilter);
            rim.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
    /** The row's radio: a thin ring, or a filled disc with a check for the saved choice; inverted on a white row. */
    static final class SelectionMark extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path check = new Path();
        private final boolean greenSelection;
        private boolean on;
        private boolean inverted;

        SelectionMark(Context c) {
            this(c, false);
        }

        SelectionMark(Context c, boolean greenSelection) {
            super(c);
            this.greenSelection = greenSelection;
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        void setOn(boolean on) {
            if (this.on == on) return;
            this.on = on;
            invalidate();
        }

        void setInverted(boolean inverted) {
            if (this.inverted == inverted) return;
            this.inverted = inverted;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float d = getResources().getDisplayMetrics().density;
            float r = Math.min(getWidth(), getHeight()) / 2f, cx = getWidth() / 2f, cy = getHeight() / 2f;
            if (!on) {
                if (greenSelection) return;
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.5f * d);
                paint.setColor(inverted ? 0x55121418 : 0x55FFFFFF);
                canvas.drawCircle(cx, cy, r - d, paint);
                return;
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(greenSelection ? ToggleAppearance.trackColor(true, inverted) : inverted ? DARK : 0xFFFFFFFF);
            canvas.drawCircle(cx, cy, r, paint);
            check.reset();
            check.moveTo(cx - r * .42f, cy + r * .02f);
            check.lineTo(cx - r * .10f, cy + r * .34f);
            check.lineTo(cx + r * .45f, cy - r * .30f);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2f * d);
            paint.setColor(greenSelection || inverted ? WHITE : DARK);
            canvas.drawPath(check, paint);
        }
    }
}
