package com.gentv.tv;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.PluralsRes;
import androidx.core.content.ContextCompat;

/** A trailing NEW image or a localized catalog subtitle with a coral dot. */
final class NewBadgeView extends LinearLayout {
    private final ImageView image;
    private final TextView label;
    private final int countLabel;

    NewBadgeView(Context context, boolean compact) {
        this(context, 0, compact);
    }

    NewBadgeView(Context context, @PluralsRes int countLabel) {
        this(context, countLabel, false);
    }

    private NewBadgeView(Context context, @PluralsRes int countLabel, boolean compact) {
        super(context);
        this.countLabel = countLabel;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setVisibility(GONE);

        if (countLabel == 0) {
            label = null;
            image = new ImageView(context);
            StateListDrawable art = new StateListDrawable();
            art.addState(new int[]{android.R.attr.state_selected},
                    ContextCompat.getDrawable(context, R.drawable.ic_badge_new_focused));
            art.addState(new int[0], ContextCompat.getDrawable(context, R.drawable.ic_badge_new));
            image.setImageDrawable(art);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setContentDescription("NEW");
            addView(image, new LayoutParams(QuickSettingsGlass.dp(context, compact ? 34 : 42),
                    QuickSettingsGlass.dp(context, compact ? 15 : 18)));
            return;
        }

        image = null;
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

    void setCardFocused(boolean focused) {
        if (image != null) image.setSelected(focused);
        else label.setTextColor(focused ? 0xFF4B5563 : 0x9EFFFFFF);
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
