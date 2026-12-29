package com.gentv.tv;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.PluralsRes;

/** A trailing NEW image or a localized catalog subtitle with a coral dot. */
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

        if (!isSubtitle()) {
            label = null;
            ImageView image = new ImageView(context);
            image.setImageResource(R.drawable.ic_badge_new);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setContentDescription("NEW");
            addView(image, new LayoutParams(QuickSettingsGlass.dp(context, 42),
                    QuickSettingsGlass.dp(context, 18)));
            return;
        }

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
        label.setTextSize(11f);
        label.setEllipsize(TextUtils.TruncateAt.END);
        setCardFocused(false);
        addView(label, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
    }

    boolean isSubtitle() {
        return countLabel != 0;
    }

    void setCardFocused(boolean focused) {
        if (label != null) label.setTextColor(focused ? 0xFF4B5563 : 0x9EFFFFFF);
    }

    void showNew(boolean show) {
        setVisibility(show ? VISIBLE : GONE);
    }

    void showCount(int count) {
        String text = count > 0 ? getResources().getQuantityString(countLabel, count, count) : "";
        if (!TextUtils.equals(label.getText(), text)) label.setText(text);
        setVisibility(text.isEmpty() ? GONE : VISIBLE);
    }
}
