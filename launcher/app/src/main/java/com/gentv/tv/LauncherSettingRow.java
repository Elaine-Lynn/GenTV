package com.gentv.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.IntConsumer;
import java.util.function.IntFunction;

/** One focus target for each stepper, switch or destination in Launcher settings. */
public final class LauncherSettingRow extends LinearLayout {
    private static final int LIGHT = 0xfff6f7fa;
    private static final int DARK = 0xff0d1421;
    private static final int MUTED = 0xffacb1bc;
    private static final int FOCUSED_MUTED = 0xff626977;

    private final float density;
    private final TextView label;
    private final TextView value;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path chevron = new Path();
    private SettingsStepper stepper;
    private IntFunction<String> format;
    private IntConsumer save;
    private View indicator;
    private ImageView linkIcon;
    private boolean toggle;
    private boolean checked;
    private boolean reverseSteps;
    private boolean animateFocus;

    public LauncherSettingRow(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);

        label = text(16);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        LayoutParams labelParams = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1);
        labelParams.setMarginEnd(dp(8));
        addView(label, labelParams);

        value = text(16);
        value.setGravity(Gravity.CENTER);
        addView(value, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
    }

    private TextView text(int size) {
        TextView view = new TextView(getContext());
        view.setTextSize(size);
        view.setIncludeFontPadding(false);
        view.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }

    void setLabel(int resource) {
        label.setText(resource);
        updateDescription();
    }

    void setAnimateFocus(boolean animateFocus) {
        this.animateFocus = animateFocus;
    }

    void bindStepper(int initialValue, int[] options, boolean reverseSteps,
                     IntFunction<String> format, IntConsumer save) {
        stepper = new SettingsStepper(initialValue, options);
        this.reverseSteps = reverseSteps;
        this.format = format;
        this.save = save;
        value.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        value.setMinWidth(dp(67));

        View previous = arrow(-1);
        addView(previous, indexOfChild(value), new LayoutParams(dp(25), LayoutParams.MATCH_PARENT));
        addView(arrow(1), new LayoutParams(dp(25), LayoutParams.MATCH_PARENT));
        setOnClickListener(v -> step(1, true));
        updateValue();
    }

    private View arrow(int direction) {
        View arrow = new View(getContext()) {
            @Override protected void onDraw(Canvas canvas) {
                int physicalDirection = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? -direction : direction;
                int stepDirection = reverseSteps ? -physicalDirection : physicalDirection;
                drawChevron(canvas, getWidth() / 2f, getHeight() / 2f,
                        physicalDirection, stepper.canStep(stepDirection) && LauncherSettingRow.this.isEnabled());
            }
        };
        arrow.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        arrow.setOnClickListener(v -> {
            int physicalDirection = v.getLayoutDirection() == LAYOUT_DIRECTION_RTL ? -direction : direction;
            if (LauncherSettingRow.this.isEnabled()) step(reverseSteps ? -physicalDirection : physicalDirection, false);
        });
        arrow.setFocusable(false);
        return arrow;
    }

    void bindToggle(OnClickListener click) {
        toggle = true;
        value.setTextSize(13);
        addIndicator(38);
        ((LayoutParams) indicator.getLayoutParams()).setMarginStart(dp(9));
        setOnClickListener(click);
    }

    void bindLink(OnClickListener click) {
        value.setVisibility(GONE);
        addIndicator(9);
        updateDescription();
        setOnClickListener(click);
    }

    void bindLink(int icon, OnClickListener click) {
        linkIcon = new ImageView(getContext());
        linkIcon.setImageResource(icon);
        linkIcon.setPadding(dp(5), dp(5), dp(5), dp(5));
        linkIcon.setFocusable(false);
        linkIcon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        linkIcon.setDuplicateParentStateEnabled(true);
        StateListDrawable well = new StateListDrawable();
        well.addState(new int[]{android.R.attr.state_focused}, iconWell(0x120d1421, 0x220d1421));
        well.addState(new int[]{}, iconWell(0x0dffffff, 0x20ffffff));
        linkIcon.setBackground(well);
        LayoutParams params = new LayoutParams(dp(23), dp(23));
        params.setMarginEnd(dp(10));
        addView(linkIcon, 0, params);
        bindLink(click);
        refreshAppearance();
    }

    private GradientDrawable iconWell(int fill, int stroke) {
        GradientDrawable well = new GradientDrawable();
        well.setCornerRadius(dp(7));
        well.setColor(fill);
        well.setStroke(Math.max(1, dp(.7f)), stroke);
        return well;
    }

    private void addIndicator(int width) {
        indicator = new View(getContext()) {
            @Override protected void onDraw(Canvas canvas) {
                float x = getWidth() / 2f;
                float y = getHeight() / 2f;
                if (toggle) drawSwitch(canvas, x, y);
                else drawChevron(canvas, x, y, getLayoutDirection() == LAYOUT_DIRECTION_RTL ? -1 : 1, true);
            }
        };
        indicator.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(indicator, new LayoutParams(dp(width), LayoutParams.MATCH_PARENT));
    }

    int chosenValue() { return stepper.value(); }

    void showChecked(boolean checked) {
        this.checked = checked;
        value.setText(checked ? R.string.settings_on : R.string.settings_off);
        refreshAppearance();
    }

    private void updateValue() {
        value.setText(format.apply(chosenValue()));
        updateDescription();
        refreshAppearance();
    }

    private void updateDescription() {
        CharSequence title = label.getText();
        setContentDescription(stepper == null ? title : getResources().getString(R.string.settings_detail_with_title, title, value.getText()));
    }

    private boolean step(int direction, boolean wrap) {
        if (!isEnabled() || !stepper.step(direction, wrap)) return false;
        updateValue();
        save.accept(chosenValue());
        return true;
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        if (isEnabled() && (stepper != null || toggle) && event.hasNoModifiers()
                && (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && !event.isCanceled()) {
                int direction = (key == KeyEvent.KEYCODE_DPAD_RIGHT) != reverseSteps ? 1 : -1;
                if (stepper != null && !stepper.canStep(direction)) return FocusBoundaryMotion.atBoundary();
                FocusBoundaryMotion.skip();
                if (stepper != null) step(direction, false);
                else if (event.getRepeatCount() == 0) performClick();
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName(toggle ? "android.widget.Switch" : "android.widget.Button");
        if (toggle) {
            info.setCheckable(true);
            info.setChecked(checked);
        }
        if (stepper != null && isEnabled()) {
            if (stepper.canStep(1)) info.addAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
            if (stepper.canStep(-1)) info.addAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
        }
    }

    @Override public boolean performAccessibilityAction(int action, Bundle arguments) {
        if (stepper != null) {
            if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) return step(1, false);
            if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) return step(-1, false);
        }
        return super.performAccessibilityAction(action, arguments);
    }

    @Override protected void onFocusChanged(boolean focused, int direction, Rect from) {
        super.onFocusChanged(focused, direction, from);
        refreshAppearance();
        float x = focused ? 1.024f : 1f;
        float y = focused ? 1.04f : 1f;
        animate().cancel();
        if (animateFocus) animate().scaleX(x).scaleY(y).setDuration(125).start();
        else {
            setScaleX(x);
            setScaleY(y);
        }
    }

    @Override public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        refreshAppearance();
    }

    private void refreshAppearance() {
        if (label == null) return;
        float controlAlpha = isEnabled() ? 1f : (isFocused() ? 0.72f : 0.56f);
        label.setTextColor(isFocused() ? DARK : LIGHT);
        label.setAlpha(controlAlpha);
        value.setTextColor(toggle ? (isFocused() ? FOCUSED_MUTED : MUTED) : label.getCurrentTextColor());
        value.setAlpha(controlAlpha);
        value.setTranslationY(isFocused() && stepper != null ? -dp(4) : 0);
        if (linkIcon != null) linkIcon.setColorFilter(isFocused() ? DARK : MUTED);
        if (indicator != null) indicator.setAlpha(controlAlpha);
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).invalidate();
        invalidate();
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (!isFocused() || stepper == null) return;
        int selected = stepper.index();
        boolean active = selected >= 0;
        float gap = 4f * density;
        float dot = 3.3f * density;
        float bar = 9f * density;
        float width = stepper.size() * dot + (stepper.size() - 1) * gap + (active ? bar - dot : 0);
        float start = value.getLeft() + (value.getWidth() - width) / 2f;
        float top = Math.min(getHeight() - dp(7), value.getBottom() + dp(1));
        for (int i = 0; i < stepper.size(); i++) {
            int index = reverseSteps ? stepper.size() - 1 - i : i;
            float size = index == selected ? bar : dot;
            round(canvas, start, top, start + size, top + dot, dot / 2f,
                    index == selected ? DARK : 0xffc1c5ca);
            start += size + gap;
        }
    }

    private void drawChevron(Canvas canvas, float x, float y, int direction, boolean available) {
        paint.setColor(isFocused()
                ? (available ? FOCUSED_MUTED : 0xffbcc2ca)
                : (available ? MUTED : 0xff5b6170));
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.4f * density);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        float w = 1.6f * density * direction;
        float h = 3f * density;
        chevron.reset();
        chevron.moveTo(x - w, y - h);
        chevron.lineTo(x + w, y);
        chevron.lineTo(x - w, y + h);
        canvas.drawPath(chevron, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawSwitch(Canvas canvas, float x, float y) {
        float halfWidth = 19f * density;
        float radius = 10.5f * density;
        int track = isFocused() ? (checked ? DARK : 0xffc5cbd2) : (checked ? LIGHT : 0xff3d4350);
        int thumb = isFocused() == checked ? LIGHT : DARK;
        round(canvas, x - halfWidth, y - radius, x + halfWidth, y + radius, radius, track);
        boolean atEnd = checked != (getLayoutDirection() == LAYOUT_DIRECTION_RTL);
        paint.setColor(thumb);
        canvas.drawCircle(x + (atEnd ? 8.5f : -8.5f) * density, y, 8.5f * density, paint);
    }

    private void round(Canvas canvas, float left, float top, float right, float bottom,
                       float radius, int color) {
        paint.setColor(color);
        rect.set(left, top, right, bottom);
        canvas.drawRoundRect(rect, radius, radius, paint);
    }

    private int dp(float value) { return Math.round(value * density); }
}
