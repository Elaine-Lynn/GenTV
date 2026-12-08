package com.gentv.tv;

import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

/**
 * The red dot that says a GenTV update is waiting. On a header button it is drawn in the button's overlay, so
 * the button's own drawables, tints and padding stay as they are (Android 4.3+); in a row it is a small view.
 */
final class UpdateDot {
    static final int RED = 0xFFFF453A;

    private UpdateDot() { }

    static GradientDrawable drawable(float density) {
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(RED);
        // A dark rim keeps the dot apart from a white focus fill.
        dot.setStroke(Math.max(1, Math.round(1.2f * density)), 0x66000000);
        return dot;
    }

    /** Shows or hides the dot at the top-end corner of {@code button}. */
    static void overlay(View button, boolean visible) {
        if (Build.VERSION.SDK_INT < 18 || button == null) return;
        Object tag = button.getTag(R.id.update_dot);
        GradientDrawable dot = tag instanceof GradientDrawable ? (GradientDrawable) tag : null;
        if (!visible) {
            if (dot != null) dot.setVisible(false, false);
            if (dot != null) button.getOverlay().remove(dot);
            button.setTag(R.id.update_dot, null);
            return;
        }
        if (dot != null) return;
        float density = button.getResources().getDisplayMetrics().density;
        GradientDrawable shown = drawable(density);
        button.setTag(R.id.update_dot, shown);
        button.getOverlay().add(shown);
        place(button, shown, density);
        button.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                if (v.getTag(R.id.update_dot) != shown) { v.removeOnLayoutChangeListener(this); return; }
                place(v, shown, density);
            }
        });
    }

    private static void place(View button, GradientDrawable dot, float density) {
        int size = Math.round(8 * density);
        int inset = Math.round(5 * density);
        boolean rtl = Build.VERSION.SDK_INT >= 17 && button.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        int left = rtl ? inset : button.getWidth() - inset - size;
        dot.setBounds(left, inset, left + size, inset + size);
    }

    /** A dot view for the end of a row such as the Control Center's Software update item. */
    static View view(ViewGroup row, float density) {
        View dot = new View(row.getContext());
        dot.setBackground(drawable(density));
        int size = Math.round(7 * density);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(size, size);
        params.setMarginStart(Math.round(6 * density));
        row.addView(dot, params);
        return dot;
    }
}
