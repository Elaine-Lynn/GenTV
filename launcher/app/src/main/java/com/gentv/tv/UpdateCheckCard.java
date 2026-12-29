package com.gentv.tv;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The update check's temporary content inside the existing glass window. */
final class UpdateCheckCard extends LinearLayout {
    static final int WIDTH_DP = 385;
    static final int CORNER_DP = 20;
    static final int TRACK_DP = 5;
    private final LinearLayout footer;
    private final Button cancel;

    UpdateCheckCard(Context context, boolean motion, Runnable onCancel) {
        super(context);
        setOrientation(VERTICAL);
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        setPadding(dp(24), dp(22), dp(24), dp(22));
        setClipChildren(false);
        setClipToPadding(false);

        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text(17.5f, ShareCodeEntryView.INK_LIGHT, R.string.font_medium);
        title.setText(R.string.cloud_settings);
        title.setTypeface(title.getTypeface(), Typeface.BOLD);
        header.addView(title, new LayoutParams(0, WRAP_CONTENT, 1f));
        TextView version = text(10.5f, 0xFFB2BDCD, R.string.font_regular);
        version.setText("v" + BuildConfig.VERSION_NAME);
        version.setTextDirection(TEXT_DIRECTION_LTR);
        version.setSingleLine(true);
        version.setPadding(dp(8), dp(4), dp(8), dp(4));
        version.setBackground(ShareCodeEntryView.surface(dp(12), 0x18FFFFFF, dp(1), 0x22FFFFFF));
        LayoutParams badge = new LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
        badge.leftMargin = dp(8);
        header.addView(version, badge);
        addView(header, new LayoutParams(MATCH_PARENT, WRAP_CONTENT));

        TextView status = text(12f, ShareCodeEntryView.INK_MUTED, R.string.font_regular);
        status.setText(R.string.update_checking_title);
        addView(status, spaced(WRAP_CONTENT, 11));
        addView(new ScanBar(context, motion), spaced(dp(TRACK_DP), 17));

        footer = new LinearLayout(context);
        footer.setGravity(Gravity.END);
        footer.setClipChildren(false);
        footer.setClipToPadding(false);
        cancel = ShareCodeEntryView.button(context, UiFont.get(context, R.string.font_medium),
                context.getString(R.string.folder_cancel), 13f, dp(16), onCancel);
        cancel.setTypeface(cancel.getTypeface(), Typeface.BOLD);
        cancel.setMinWidth(dp(64));
        cancel.setPadding(dp(14), 0, dp(14), 0);
        footer.addView(cancel, new LayoutParams(WRAP_CONTENT, dp(31)));
        addView(footer, spaced(WRAP_CONTENT, 17));
    }

    void setCancelVisible(boolean visible) {
        footer.setVisibility(visible ? VISIBLE : GONE);
    }

    void focusCancel() { cancel.requestFocusFromTouch(); }

    private TextView text(float size, int color, int font) {
        TextView text = new TextView(getContext());
        text.setGravity(Gravity.START);
        text.setTextDirection(TEXT_DIRECTION_LOCALE);
        text.setIncludeFontPadding(false);
        text.setTypeface(UiFont.get(getContext(), font));
        text.setTextSize(size);
        text.setTextColor(color);
        return text;
    }

    private LayoutParams spaced(int height, int margin) {
        LayoutParams params = new LayoutParams(MATCH_PARENT, height);
        params.topMargin = dp(margin);
        return params;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    /** A frame-driven sweep has no animator or runnable left scheduled when the view detaches. */
    static final class ScanMotion {
        static final long PASS_MS = 1300;
        private final boolean enabled;
        private long start = -1;

        ScanMotion(boolean enabled) { this.enabled = enabled; }

        void attach(long now) { if (enabled) start = now; }

        void detach() { start = -1; }

        boolean running() { return start >= 0; }

        float position(long now) {
            if (!running()) return .5f;
            double phase = ((now - start) % (2 * PASS_MS)) / (double) PASS_MS;
            return (float) ((1 - Math.cos(phase * Math.PI)) / 2);
        }
    }

    private static final class ScanBar extends View {
        private static final int[] ICE = {0x00C4D9FF, 0xA9C9DCFF, 0xFFF5FAFF, 0x479FB8E2, 0x009FB8E2};
        private final RectF track = new RectF();
        private final Paint groove = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint light = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix offset = new Matrix();
        private final ScanMotion motion;
        private LinearGradient gradient;
        private float bandWidth;

        ScanBar(Context context, boolean animate) {
            super(context);
            motion = new ScanMotion(animate && CompatApi.animatorsEnabled(context));
            groove.setColor(0x1AFFFFFF);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            motion.attach(SystemClock.uptimeMillis());
            invalidate();
        }

        @Override protected void onDetachedFromWindow() {
            motion.detach();
            super.onDetachedFromWindow();
        }

        @Override protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            if (visibility == VISIBLE) invalidate();
        }

        @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            track.set(0, 0, width, height);
            bandWidth = Math.max(1f, .43f * width);
            gradient = new LinearGradient(0f, 0f, bandWidth, 0f, ICE, null, Shader.TileMode.CLAMP);
            light.setShader(gradient);
        }

        @Override protected void onDraw(Canvas canvas) {
            if (gradient == null || track.isEmpty()) return;
            float radius = track.height() / 2f;
            canvas.drawRoundRect(track, radius, radius, groove);
            float position = motion.position(SystemClock.uptimeMillis());
            offset.setTranslate(position * (track.width() - bandWidth), 0f);
            gradient.setLocalMatrix(offset);
            light.setAlpha(motion.running() ? 255 : 140);
            canvas.drawRoundRect(track, radius, radius, light);
            if (motion.running() && getWindowVisibility() == VISIBLE) postInvalidateOnAnimation();
        }
    }
}
