package com.gentv.tv;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Gen Extensions' demo card: a miniature Home, composed from real GenTV captures, playing how an extension is added
 * and what it does. Gen Weather's page has Add to Home pressed; Home opens with its tile dropping into the first
 * row's empty place; focused, its content rises onto the wallpaper; focus leaves and the content goes, focus comes
 * back and it returns. A remote's keys light up as they are pressed. Without motion it shows the focused frame.
 */
final class ExtensionDemoView extends FrameLayout {
    interface FrameListener { void onFrame(float t); }

    // Places in the 1280x720 Home capture the composed images come from.
    private static final float TILE_L = 327f / 1280f, TILE_T = 558f / 720f, TILE_W = 185f / 1280f, TILE_H = 104f / 720f;
    private static final float FIRST_TILE_L = 106f / 1280f;
    private static final float CONTENT_T = 128f / 720f, CONTENT_H = 409f / 720f;

    private final float density;
    private final Typeface medium, regular;
    private final boolean animate;
    private final View emptyPlace, content, tile, focus, page, home, fill, sheet;
    private final GradientDrawable buttonIdle, buttonFocused;
    private final TextView hint;
    private final FrameLayout button;
    private final TextView[] labels = new TextView[3];
    private final TextView keyOk, keyLeft, keyRight;
    private final ArgbEvaluator argb = new ArgbEvaluator();
    private FrameListener listener;
    private ValueAnimator loop;

    ExtensionDemoView(Context context, Typeface medium, Typeface regular, boolean animate) {
        super(context);
        this.density = context.getResources().getDisplayMetrics().density;
        this.medium = medium;
        this.regular = regular;
        this.animate = animate && (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled());
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setContentDescription(context.getString(R.string.ext_hero_demo_description));
        setBackgroundColor(0xFF0A0D14);
        CompatApi.roundClip(this, dp(10));
        GradientDrawable rim = new GradientDrawable();
        rim.setCornerRadius(dp(10));
        rim.setStroke(Math.max(1, Math.round(dp(0.75f))), 0x29FFFFFF);
        setForeground(rim);

        home = image(R.drawable.ext_demo_home);
        addView(home, new Place(0f, 0f, 1f, 1f));

        emptyPlace = new View(context);
        GradientDrawable dashed = new GradientDrawable();
        dashed.setCornerRadius(dp(6));
        dashed.setStroke(Math.round(dp(1f)), 0x8CFFFFFF, dp(4), dp(3));
        emptyPlace.setBackground(dashed);
        addView(emptyPlace, new Place(TILE_L - 0.0035f, TILE_T - 0.006f, TILE_W + 0.007f, TILE_H + 0.012f));

        content = image(R.drawable.ext_demo_content);
        addView(content, new Place(0f, CONTENT_T, 1f, CONTENT_H));

        tile = image(R.drawable.ext_demo_tile);
        CompatApi.roundClip(tile, dp(5));
        CompatApi.elevation(tile, dp(6));
        addView(tile, new Place(TILE_L, TILE_T, TILE_W, TILE_H));

        // GenTV's focus: a white rim around the focused tile, sized for it at its focused scale.
        focus = new View(context);
        GradientDrawable ring = new GradientDrawable();
        ring.setCornerRadius(dp(7));
        ring.setStroke(Math.max(2, Math.round(dp(1.5f))), 0xFFFFFFFF);
        focus.setBackground(ring);
        float ringW = TILE_W * 1.15f, ringH = TILE_H * 1.22f;
        addView(focus, new Place(TILE_L + TILE_W / 2f - ringW / 2f, TILE_T + TILE_H / 2f - ringH / 2f, ringW, ringH));

        hint = text(context.getString(R.string.ext_home_coach, context.getString(R.string.ext_demo_name)), 9f, regular,
                0xFFF5F7FA);
        hint.setPadding(dp(11), dp(6), dp(11), dp(6));
        hint.setSingleLine(true);
        hint.setBackground(round(0xD10E121C, 0x29FFFFFF, 7));
        addView(hint, new Place(-1f, 0.22f, -1f, -1f));

        page = new FrameLayout(context);
        ImageView backdrop = image(R.drawable.ext_demo_backdrop);
        ((FrameLayout) page).addView(backdrop, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        addView(page, new Place(0f, 0f, 1f, 1f));
        button = new FrameLayout(context);
        fill = new View(context);
        buttonIdle = round(0x1FFFFFFF, 0, 13);
        buttonFocused = round(0xFFFFFFFF, 0, 13);
        sheet = buildPage(context);
        addView(sheet, new Place(0.12f, -1f, 0.76f, -1f));

        FrameLayout remote = new FrameLayout(context);
        remote.setBackground(round(0xB80A0D14, 0x33FFFFFF, 23));
        keyOk = key("OK", 6f);
        GradientDrawable okRim = new GradientDrawable();
        okRim.setShape(GradientDrawable.OVAL);
        okRim.setStroke(Math.max(1, Math.round(dp(0.75f))), 0x73FFFFFF);
        FrameLayout okWrap = new FrameLayout(context);
        okWrap.setBackground(okRim);
        okWrap.addView(keyOk, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        remote.addView(okWrap, new LayoutParams(dp(18), dp(18), Gravity.CENTER));
        remote.addView(key("▲", 6.5f), keyParams(Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        remote.addView(key("▼", 6.5f), keyParams(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        keyLeft = key("◀", 6.5f);
        remote.addView(keyLeft, keyParams(Gravity.START | Gravity.CENTER_VERTICAL));
        keyRight = key("▶", 6.5f);
        remote.addView(keyRight, keyParams(Gravity.END | Gravity.CENTER_VERTICAL));
        LayoutParams remoteLp = new LayoutParams(dp(46), dp(46), Gravity.TOP | Gravity.END);
        remoteLp.setMargins(0, dp(8), dp(8), 0);
        addView(remote, remoteLp);

        apply(animate ? 0f : ExtensionDemoTimeline.STILL);
    }

    /** Gen Weather's page as the demo shows it: what it shows on Home, and the Add to Home button. */
    private View buildPage(Context context) {
        LinearLayout sheet = new LinearLayout(context);
        sheet.setOrientation(LinearLayout.HORIZONTAL);
        sheet.setGravity(Gravity.CENTER_VERTICAL);
        sheet.setPadding(dp(14), dp(14), dp(14), dp(14));
        sheet.setBackground(round(0xDB161A26, 0x24FFFFFF, 12));

        LinearLayout info = new LinearLayout(context);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout identity = new LinearLayout(context);
        identity.setOrientation(LinearLayout.HORIZONTAL);
        identity.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = image(R.drawable.ext_demo_tile);
        CompatApi.roundClip(icon, dp(5));
        identity.addView(icon, new LinearLayout.LayoutParams(dp(48), dp(27)));
        LinearLayout names = new LinearLayout(context);
        names.setOrientation(LinearLayout.VERTICAL);
        names.addView(text(context.getString(R.string.ext_demo_name), 13f, medium, 0xFFF5F7FA));
        names.addView(text(context.getString(R.string.ext_demo_author), 7f, regular, 0x9EF5F7FA));
        LinearLayout.LayoutParams namesLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        namesLp.setMarginStart(dp(8));
        identity.addView(names, namesLp);
        info.addView(identity);

        TextView shows = text(context.getString(R.string.ext_shows_title), 7f, regular, 0x9EF5F7FA);
        info.addView(shows, margins(9, 4));
        LinearLayout chips = new LinearLayout(context);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        int[] items = {R.string.ext_demo_show_1, R.string.ext_demo_show_2, R.string.ext_demo_show_3};
        for (int i = 0; i < items.length; i++) {
            TextView chip = text(context.getString(items[i]), 7.5f, regular, 0xFFF5F7FA);
            chip.setSingleLine(true);
            chip.setPadding(dp(5), dp(2.5f), dp(5), dp(2.5f));
            chip.setBackground(round(0x14FFFFFF, 0, 4));
            LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) chipLp.setMarginStart(dp(4));
            chips.addView(chip, chipLp);
        }
        info.addView(chips);

        // Add to Home: focused, pressed, filling while it installs, then added.
        button.setBackground(buttonIdle);
        CompatApi.roundClip(button, dp(12.5f));
        fill.setBackgroundColor(0xFFBFF2D5);
        fill.setPivotX(0f);
        button.addView(fill, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        int[] states = {R.string.ext_action_install, R.string.ext_demo_installing, R.string.ext_demo_added};
        for (int i = 0; i < states.length; i++) {
            labels[i] = text(context.getString(states[i]), 9.5f, medium, i == 2 ? 0xFF0B3A22 : 0xFF0B0E15);
            labels[i].setGravity(Gravity.CENTER);
            button.addView(labels[i], new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        }
        LinearLayout.LayoutParams buttonLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(25));
        buttonLp.topMargin = dp(11);
        info.addView(button, buttonLp);
        sheet.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView preview = image(R.drawable.ext_demo_preview);
        CompatApi.roundClip(preview, dp(6));
        LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(dp(144), dp(81));
        previewLp.setMarginStart(dp(14));
        sheet.addView(preview, previewLp);
        return sheet;
    }

    void setFrameListener(FrameListener listener) {
        this.listener = listener;
        if (listener != null) listener.onFrame(animate ? 0f : ExtensionDemoTimeline.STILL);
    }

    /** Plays the loop while the page is in front; without motion the still frame stays. */
    void play() {
        if (!animate || loop != null) return;
        loop = ValueAnimator.ofFloat(0f, 1f);
        loop.setDuration(ExtensionDemoTimeline.LOOP_MS);
        loop.setRepeatCount(ValueAnimator.INFINITE);
        loop.setInterpolator(new LinearInterpolator());
        loop.addUpdateListener(animation -> apply((Float) animation.getAnimatedValue()));
        loop.start();
    }

    void stop() {
        if (loop == null) return;
        loop.cancel();
        loop = null;
    }

    @Override protected void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }

    private void apply(float t) {
        int w = getWidth(), h = getHeight();
        float pageAlpha = ExtensionDemoTimeline.page(t);
        page.setAlpha(pageAlpha);
        sheet.setAlpha(pageAlpha);
        boolean focused = ExtensionDemoTimeline.buttonFocus(t) > 0.5f;
        if (button.getBackground() != (focused ? buttonFocused : buttonIdle)) {
            button.setBackground(focused ? buttonFocused : buttonIdle);
        }
        float scale = ExtensionDemoTimeline.buttonScale(t);
        button.setScaleX(scale);
        button.setScaleY(scale);
        fill.setScaleX(ExtensionDemoTimeline.installProgress(t));
        int label = ExtensionDemoTimeline.buttonLabel(t);
        for (int i = 0; i < labels.length; i++) labels[i].setAlpha(i == label ? 1f : 0f);
        labels[0].setTextColor(focused ? 0xFF0B0E15 : 0xFFF5F7FA);

        float homeAlpha = ExtensionDemoTimeline.home(t);
        home.setAlpha(homeAlpha);
        emptyPlace.setAlpha(ExtensionDemoTimeline.emptyPlace(t));
        tile.setAlpha(ExtensionDemoTimeline.tileAlpha(t));
        tile.setTranslationY(ExtensionDemoTimeline.tileDrop(t) * TILE_H * h);
        float tileScale = ExtensionDemoTimeline.tileScale(t);
        tile.setScaleX(tileScale);
        tile.setScaleY(tileScale);
        focus.setAlpha(ExtensionDemoTimeline.focusAlpha(t));
        focus.setTranslationX(-ExtensionDemoTimeline.focusAway(t) * (TILE_L - FIRST_TILE_L) * w);
        hint.setAlpha(ExtensionDemoTimeline.hint(t));
        hint.setTranslationY(-(1f - ExtensionDemoTimeline.hint(t)) * dp(7));
        content.setAlpha(ExtensionDemoTimeline.content(t) * homeAlpha);
        content.setTranslationY(ExtensionDemoTimeline.contentRise(t) * 0.03f * h);

        light(keyOk, ExtensionDemoTimeline.keyOk(t));
        light(keyLeft, ExtensionDemoTimeline.keyLeft(t));
        light(keyRight, ExtensionDemoTimeline.keyRight(t));
        if (listener != null) listener.onFrame(t);
    }

    /** A remote key lights up white while the demo presses it. */
    private void light(TextView key, float lit) {
        GradientDrawable shape = (GradientDrawable) key.getTag();
        shape.setColor(Math.round(lit * 255) << 24 | 0xFFFFFF);
        if (key.getBackground() != (lit <= 0f ? null : shape)) key.setBackground(lit <= 0f ? null : shape);
        key.setTextColor((Integer) argb.evaluate(lit, 0xCCFFFFFF, 0xFF0B0E15));
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec), h = Math.round(w * 9f / 16f);
        super.onMeasure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (!(child.getLayoutParams() instanceof Place)) continue;
            Place p = (Place) child.getLayoutParams();
            int cw = p.w < 0 ? MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST)
                    : MeasureSpec.makeMeasureSpec(Math.round(p.w * w), MeasureSpec.EXACTLY);
            int ch = p.h < 0 ? MeasureSpec.makeMeasureSpec(h, MeasureSpec.AT_MOST)
                    : MeasureSpec.makeMeasureSpec(Math.round(p.h * h), MeasureSpec.EXACTLY);
            child.measure(cw, ch);
        }
        setMeasuredDimension(w, h);
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        int w = right - left, h = bottom - top;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (!(child.getLayoutParams() instanceof Place)) continue;
            Place p = (Place) child.getLayoutParams();
            int cw = child.getMeasuredWidth(), ch = child.getMeasuredHeight();
            int x = p.l < 0 ? (w - cw) / 2 : Math.round(p.l * w);
            int y = p.t < 0 ? (h - ch) / 2 : Math.round(p.t * h);
            child.layout(x, y, x + cw, y + ch);
        }
        if (!animate || loop == null) apply(animate ? 0f : ExtensionDemoTimeline.STILL);
    }

    /** A child placed by fractions of the demo's size; a negative place centres it, a negative size wraps it. */
    private static final class Place extends LayoutParams {
        final float l, t, w, h;

        Place(float l, float t, float w, float h) {
            super(0, 0);
            this.l = l;
            this.t = t;
            this.w = w;
            this.h = h;
        }
    }

    private ImageView image(int res) {
        ImageView view = new ImageView(getContext());
        view.setImageResource(res);
        view.setScaleType(ImageView.ScaleType.CENTER_CROP);
        view.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }

    private TextView text(String value, float sp, Typeface face, int color) {
        TextView view = new TextView(getContext());
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTypeface(face);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }

    private TextView key(String glyph, float sp) {
        TextView key = text(glyph, sp, medium, 0xCCFFFFFF);
        key.setGravity(Gravity.CENTER);
        GradientDrawable shape = new GradientDrawable();
        shape.setShape("OK".equals(glyph) ? GradientDrawable.OVAL : GradientDrawable.RECTANGLE);
        shape.setCornerRadius(dp(4));
        key.setTag(shape);
        return key;
    }

    private LayoutParams keyParams(int gravity) {
        LayoutParams lp = new LayoutParams(dp(13), dp(12), gravity);
        lp.setMargins(dp(2), dp(2), dp(2), dp(2));
        return lp;
    }

    private LinearLayout.LayoutParams margins(int top, int bottom) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(top);
        lp.bottomMargin = dp(bottom);
        return lp;
    }

    private GradientDrawable round(int fill, int stroke, float radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radiusDp));
        if (stroke != 0) shape.setStroke(Math.max(1, Math.round(dp(0.75f))), stroke);
        return shape;
    }

    private int dp(float value) {
        return Math.round(value * density);
    }
}
