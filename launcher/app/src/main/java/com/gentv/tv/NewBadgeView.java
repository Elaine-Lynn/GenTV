package com.gentv.tv;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.PluralsRes;

/** Coral dot with either a trailing NEW label or a localized catalog subtitle. */
final class NewBadgeView extends LinearLayout {
    private final TextView label;
    private final int countLabel;

    NewBadgeView(Context context) {
        this(context, 0);
    }

    NewBadgeView(Context context, @PluralsRes int countLabel) {
        super(context);
        this.countLabel = countLabel;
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
        label.setIncludeFontPadding(false);
        label.setTypeface(UiFont.get(context, R.string.font_light));
        if (isSubtitle()) {
            label.setTextSize(11f);
            label.setEllipsize(TextUtils.TruncateAt.END);
        } else {
            label.setTextDirection(TEXT_DIRECTION_LTR);
            label.setTextSize(11.5f);
            CompatApi.letterSpacing(label, 0.06f);
        }
        setCardFocused(false);
        addView(label, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
    }

    boolean isSubtitle() {
        return countLabel != 0;
    }

    void setCardFocused(boolean focused) {
        if (isSubtitle()) label.setTextColor(focused ? 0xFF4B5563 : 0x9EFFFFFF);
        else label.setTextColor(focused ? 0xFF374151 : 0xC7FFFFFF);
    }

    void showNew(boolean show) {
        showLabel(show ? "NEW" : "");
    }

    void showCount(int count) {
        showLabel(count > 0 ? getResources().getQuantityString(countLabel, count, count) : "");
    }

    private void showLabel(String text) {
        if (!TextUtils.equals(label.getText(), text)) label.setText(text);
        setVisibility(text.isEmpty() ? GONE : VISIBLE);
    }
}
