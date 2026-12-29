package com.gentv.tv;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The single-column glass layout used by the two remote and Home setup dialogs. */
final class CompactSettingsSheet extends FocusScrollView {
    static final int PANEL_PADDING_DP = 24;
    static final int SCREEN_MARGIN_DP = 48;
    static final int TITLE_SP = 21;
    static final int ROW_DP = 46;
    static final int ROW_GAP_DP = 8;
    static final int BANNER_RADIUS_DP = 10;
    static final int MUTED = 0xFFA8B1C0;
    static final int STEP_NODE_DP = 20;
    private static final int STEP_BORDER = 0x44FFFFFF;
    private static final int[] ACTIVE = {android.R.attr.state_focused};
    private static final int[] DISABLED = {-android.R.attr.state_enabled};
    private static final int[] IDLE = {};

    enum Tone {
        NEUTRAL(MUTED, 0, 0, 0),
        GREEN(0xFF8DE4B5, 0xFF4CDD95, 0x1947C58C, 0x443DD090),
        AMBER(0xFFFFCE7A, 0xFFF0B959, 0x19DBA84F, 0x44E6B758);

        final int ink, dot, fill, border;

        Tone(int ink, int dot, int fill, int border) {
            this.ink = ink;
            this.dot = dot;
            this.fill = fill;
            this.border = border;
        }
    }

    enum StepState {
        COMPLETE(0xFF8DE4B5, 0x302FC66B, 0xFF2FC66B, 0x882FC66B),
        CURRENT(QuickSettingsGlass.DARK, QuickSettingsGlass.LIGHT, 0, STEP_BORDER),
        PENDING(MUTED, 0, STEP_BORDER, STEP_BORDER);

        final int ink, fill, border, line;

        StepState(int ink, int fill, int border, int line) {
            this.ink = ink;
            this.fill = fill;
            this.border = border;
            this.line = line;
        }
    }

    final LinearLayout column;
    private final boolean motion;
    private boolean deferFocusScroll;

    CompactSettingsSheet(Context context) {
        super(context);
        motion = QuickSettingsGlass.motion(context);
        setFocusable(false);
        setVerticalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        int inset = dp(PANEL_PADDING_DP);
        column.setPadding(inset, inset, inset, inset);
        column.setClipChildren(false);
        column.setClipToPadding(false);
        addView(column, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    static int windowWidth(int screenWidth, int preferredWidth, int margin) {
        return Math.max(1, Math.min(preferredWidth, screenWidth - margin));
    }

    static int viewportHeight(int screenHeight, int margin, int parentLimit) {
        return Math.min(parentLimit, Math.max(1, screenHeight - margin));
    }

    @Override protected void onMeasure(int width, int height) {
        int mode = MeasureSpec.getMode(height);
        int parentLimit = mode == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE : MeasureSpec.getSize(height);
        int limit = viewportHeight(getResources().getDisplayMetrics().heightPixels, dp(SCREEN_MARGIN_DP), parentLimit);
        super.onMeasure(width, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST));
    }

    @Override public void requestChildFocus(View child, View focused) {
        boolean animate = motion && focused != null && getHeight() > 0 && !isLayoutRequested();
        // ScrollView normally jumps to newly focused children. Defer that jump when animating.
        deferFocusScroll = animate;
        try {
            super.requestChildFocus(child, focused);
        } finally {
            deferFocusScroll = false;
        }
        if (animate) {
            Rect bounds = new Rect();
            focused.getDrawingRect(bounds);
            offsetDescendantRectToMyCoords(focused, bounds);
            int delta = computeScrollDeltaToGetChildRectOnScreen(bounds);
            if (delta != 0) smoothScrollBy(0, delta);
        }
    }

    @Override protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect) {
        return deferFocusScroll ? 0 : super.computeScrollDeltaToGetChildRectOnScreen(rect);
    }

    void add(View view, int topDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(topDp);
        column.addView(view, params);
    }

    void attachTo(TvDialog dialog, int preferredWidthDp) {
        int width = windowWidth(getResources().getDisplayMetrics().widthPixels, dp(preferredWidthDp), dp(SCREEN_MARGIN_DP));
        FullscreenBackdrop layer = new FullscreenBackdrop(dialog.getContext(), FullscreenBackdrop.SCRIM);
        layer.setOnClickListener(view -> dialog.cancel());
        layer.setFocusable(false);
        setBackground(QuickSettingsGlass.panelSurface(getContext(), R.dimen.glass_panel_corner_radius));
        setClickable(true);
        layer.addView(this, new FrameLayout.LayoutParams(width, LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        dialog.setFullscreenContent(layer);
        TvDialog.allowFocusOverflow(this);
    }

    void addSection(int label, boolean divider, int topDp) {
        LinearLayout heading = new LinearLayout(getContext());
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.setFocusable(false);
        heading.setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        heading.addView(text(getResources().getText(label), 11.5f, MUTED, R.string.font_medium));
        if (divider) {
            View line = new View(getContext());
            line.setBackgroundColor(0x28FFFFFF);
            line.setFocusable(false);
            line.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, 1, 1f);
            params.setMarginStart(dp(10));
            heading.addView(line, params);
        }
        add(heading, topDp);
    }

    Step addStep(int number, int label, boolean continues, int topDp) {
        Step step = new Step(number, label, continues);
        add(step, topDp);
        return step;
    }

    final class Step extends LinearLayout {
        private final int number;
        private final TextView node, status;
        private final View line;
        private final LinearLayout body;
        private StepState state;

        Step(int number, int label, boolean continues) {
            super(CompactSettingsSheet.this.getContext());
            this.number = number;
            setOrientation(HORIZONTAL);
            setFocusable(false);
            setClipChildren(false);
            setClipToPadding(false);

            FrameLayout rail = new FrameLayout(getContext());
            rail.setFocusable(false);
            rail.setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
            rail.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            addView(rail, new LinearLayout.LayoutParams(dp(STEP_NODE_DP), LayoutParams.MATCH_PARENT));
            node = text("", 11, MUTED, R.string.font_medium);
            node.setGravity(Gravity.CENTER);
            rail.addView(node, new FrameLayout.LayoutParams(dp(STEP_NODE_DP), dp(STEP_NODE_DP)));
            line = continues ? new View(getContext()) : null;
            if (line != null) {
                FrameLayout.LayoutParams lineParams = new FrameLayout.LayoutParams(
                        QuickSettingsGlass.dp(getContext(), 1.5f), LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL);
                lineParams.topMargin = dp(STEP_NODE_DP + 5);
                rail.addView(line, lineParams);
            }

            body = new LinearLayout(getContext());
            body.setOrientation(VERTICAL);
            body.setClipChildren(false);
            body.setClipToPadding(false);
            LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
            bodyParams.setMarginStart(dp(12));
            addView(body, bodyParams);

            LinearLayout heading = new LinearLayout(getContext());
            heading.setGravity(Gravity.CENTER_VERTICAL);
            heading.setMinimumHeight(dp(STEP_NODE_DP));
            heading.setFocusable(false);
            heading.setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
            heading.addView(text(getResources().getText(label), 12.5f, QuickSettingsGlass.LIGHT, R.string.font_medium),
                    new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
            status = text("", 10.5f, MUTED, R.string.font_regular);
            status.setVisibility(GONE);
            addTrailing(heading, status);
            add(heading, 0);
        }

        void add(View view, int topDp) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            params.topMargin = dp(topDp);
            body.addView(view, params);
        }

        void setState(StepState next) {
            if (state == next) return;
            state = next;
            node.setText(state == StepState.COMPLETE ? "✓" : Integer.toString(number));
            node.setTextColor(state.ink);
            node.setBackground(surface(STEP_NODE_DP, state.fill, state.border));
            if (line != null) {
                line.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[]{state.line, STEP_BORDER}));
            }
        }

        void setStatus(CharSequence value, Tone tone) {
            if (!TextUtils.equals(status.getText(), value)) status.setText(value);
            status.setVisibility(TextUtils.isEmpty(value) ? GONE : VISIBLE);
            status.setTextColor(tone.ink);
        }
    }

    TextView text(CharSequence value, float size, int ink, int font) {
        TextView label = new TextView(getContext());
        label.setText(value);
        styleText(label, size, ink, font);
        return label;
    }

    private void styleText(TextView label, float size, int ink, int font) {
        label.setTextSize(size);
        label.setTextColor(ink);
        label.setTypeface(UiFont.get(getContext(), font));
        label.setIncludeFontPadding(false);
    }

    TextView title(int resource) {
        return text(getResources().getText(resource), TITLE_SP, QuickSettingsGlass.LIGHT, R.string.font_medium);
    }

    TextView rowText(CharSequence value, float size, int ink, int font) {
        TextView label = text(value, size, ink, font);
        styleRowText(label, ink);
        return label;
    }

    private static void styleRowText(TextView label, int ink) {
        label.setDuplicateParentStateEnabled(true);
        label.setTextColor(rowInk(ink));
        label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    LinearLayout row(int heightDp) {
        LinearLayout row = new LinearLayout(getContext()) {
            @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(info);
                info.setClassName("android.widget.Button");
            }
        };
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(LAYOUT_DIRECTION_INHERIT);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(heightDp));
        row.setPadding(dp(14), dp(6), dp(14), dp(6));
        row.setId(View.generateViewId());
        row.setFocusable(true);
        row.setClickable(true);
        row.setNextFocusLeftId(row.getId());
        row.setNextFocusRightId(row.getId());
        QuickSettingsGlass.row(row, false, false, motion);
        return row;
    }

    void addTrailing(LinearLayout row, View view) {
        view.setLayoutDirection(LAYOUT_DIRECTION_INHERIT);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.setMarginStart(dp(8));
        row.addView(view, params);
    }

    void addChevron(LinearLayout row) {
        addTrailing(row, directionalArrow("›", "‹", 16, R.string.font_medium));
    }

    void addMappingArrow(LinearLayout row) {
        addTrailing(row, directionalArrow("→", "←", 14, R.string.font_regular));
    }

    private TextView directionalArrow(String ltr, String rtl, float size, int font) {
        TextView arrow = new TextView(getContext()) {
            @Override public void onRtlPropertiesChanged(int direction) {
                super.onRtlPropertiesChanged(direction);
                String glyph = direction == LAYOUT_DIRECTION_RTL ? rtl : ltr;
                if (glyph != null && !TextUtils.equals(getText(), glyph)) setText(glyph);
            }
        };
        // Choose the glyph from the resolved view direction and keep bidi from mirroring it again.
        arrow.setTextDirection(TEXT_DIRECTION_LTR);
        arrow.setText(ltr);
        styleText(arrow, size, MUTED, font);
        styleRowText(arrow, MUTED);
        return arrow;
    }

    GradientDrawable surface(int radiusDp, int color, int border) {
        GradientDrawable surface = new GradientDrawable();
        surface.setColor(color);
        surface.setCornerRadius(dp(radiusDp));
        if (border != 0) surface.setStroke(1, border);
        return surface;
    }

    private static ColorStateList rowInk(int idle) {
        return new ColorStateList(new int[][]{DISABLED, ACTIVE, IDLE},
                new int[]{0x80FFFFFF, QuickSettingsGlass.DARK, idle});
    }

    final class Link {
        final LinearLayout row;
        private final TextView name, value;
        private final CharSequence hint;
        private Tone valueTone;

        Link(int title, int subtitle, int heightDp) {
            row = row(heightDp);
            LinearLayout words = new LinearLayout(getContext());
            words.setOrientation(LinearLayout.VERTICAL);
            words.setDuplicateParentStateEnabled(true);
            name = rowText(getResources().getText(title), 15, QuickSettingsGlass.LIGHT, R.string.font_medium);
            words.addView(name);
            hint = subtitle == 0 ? null : getResources().getText(subtitle);
            if (hint != null) {
                TextView note = rowText(hint, 11.5f, MUTED, R.string.font_regular);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
                params.topMargin = dp(3);
                words.addView(note, params);
            }
            row.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
            value = rowText("", 13, MUTED, R.string.font_regular);
            value.setMaxWidth(dp(224));
            value.setMaxLines(1);
            value.setEllipsize(TextUtils.TruncateAt.END);
            value.setVisibility(GONE);
            addTrailing(row, value);
            addChevron(row);
            describe(null);
        }

        void setTitle(CharSequence title) {
            if (!TextUtils.equals(name.getText(), title)) name.setText(title);
            describe(null);
        }

        void setValue(CharSequence detail, Tone tone) {
            if (!TextUtils.equals(value.getText(), detail)) value.setText(detail);
            value.setVisibility(TextUtils.isEmpty(detail) ? GONE : VISIBLE);
            if (tone != valueTone) {
                valueTone = tone;
                value.setTextColor(rowInk(tone.ink));
            }
            describe(detail);
        }

        private void describe(CharSequence detail) {
            CharSequence description = name.getText();
            if (!TextUtils.isEmpty(detail)) description = getResources().getString(
                    R.string.settings_detail_with_title, description, detail);
            if (hint != null) description = getResources().getString(
                    R.string.settings_detail_with_title, description, hint);
            if (!TextUtils.equals(row.getContentDescription(), description)) row.setContentDescription(description);
        }
    }

    final class Status extends LinearLayout {
        private final TextView message;
        private final View dot;
        private final boolean banner;
        private Tone currentTone;

        Status(boolean banner) {
            super(CompactSettingsSheet.this.getContext());
            this.banner = banner;
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(dp(banner ? 34 : 22));
            int side = dp(banner ? 12 : 9), vertical = dp(banner ? 7 : 4);
            setPadding(side, vertical, side, vertical);
            dot = new View(getContext());
            dot.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(dot, new LinearLayout.LayoutParams(dp(5), dp(5)));
            message = text("", banner ? 12.5f : 11f, MUTED, R.string.font_regular);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
            params.setMarginStart(dp(7));
            addView(message, params);
        }

        void show(CharSequence value, Tone tone) {
            if (!TextUtils.equals(message.getText(), value)) message.setText(value);
            if (tone == currentTone) return;
            currentTone = tone;
            message.setTextColor(tone.ink);
            dot.setBackground(surface(3, tone.dot, 0));
            setBackground(surface(banner ? BANNER_RADIUS_DP : 99, tone.fill, tone.border));
        }
    }

    int dp(int size) { return QuickSettingsGlass.dp(getContext(), size); }
}
