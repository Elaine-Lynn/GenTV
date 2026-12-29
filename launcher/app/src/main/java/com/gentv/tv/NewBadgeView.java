package com.gentv.tv;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Inline dot and label for the trailing space in a focusable row. */
final class NewBadgeView extends LinearLayout {
    private final TextView label;

    NewBadgeView(Context context) {
        super(context);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setVisibility(GONE);

        GradientDrawable coral = new GradientDrawable();
        coral.setShape(GradientDrawable.OVAL);
        coral.setColor(0xFFFF5E57);
        View dot = new View(context);
        dot.setBackground(coral);
        int size = QuickSettingsGlass.dp(context, 6);
        LayoutParams dotParams = new LayoutParams(size, size);
        dotParams.setMarginEnd(QuickSettingsGlass.dp(context, 5));
        addView(dot, dotParams);

        label = new TextView(context);
        label.setSingleLine(true);
        label.setTextDirection(TEXT_DIRECTION_LTR);
        label.setIncludeFontPadding(false);
        label.setTextSize(11.5f);
        label.setTypeface(UiFont.get(context, R.string.font_light));
        CompatApi.letterSpacing(label, 0.06f);
        setCardFocused(false);
        addView(label, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
    }

    void setCardFocused(boolean focused) {
        label.setTextColor(focused ? 0xFF374151 : 0xC7FFFFFF);
    }

    void showNew(boolean show) {
        showLabel(show ? "NEW" : "");
    }

    void showCount(int count) {
        showLabel(count > 0 ? "+" + Math.min(99, count) : "");
    }

    private void showLabel(String text) {
        if (!TextUtils.equals(label.getText(), text)) label.setText(text);
        setVisibility(text.isEmpty() ? GONE : VISIBLE);
    }
}
