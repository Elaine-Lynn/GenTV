package com.gentv.tv;

import android.content.Context;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * A glass capsule of page tabs, each an icon and a name. Moving focus onto a tab opens it; Down or OK goes into its
 * page. The highlight slides between tabs: solid white while the tabs have focus, quiet glass once focus is in the page.
 */
final class GalleryTabs extends FrameLayout {
    interface Listener {
        void onTab(int index);
        /** Returns whether the page took the focus. {@code below}: Down was pressed, so what lies under the tabs is meant. */
        boolean onEnter(int index, boolean below);
    }

    private static final int INK_ON_WHITE = 0xFF121418;
    private static final float TAB_HEIGHT = 30, INSET = 3, TEXT = 14.5f, ICON = 16, ICON_GAP = 7, SIDE = 14;
    /** Top edge and total height in gallery layout units. */
    static final int TOP = 37;
    static final float HEIGHT = TAB_HEIGHT + INSET * 2;
    private final Listener listener;
    private final boolean animate;
    private final float unit;
    private final View thumb;
    private final LinearLayout row;
    private int selected;

    /** @param unit one layout unit in pixels: a 540th of the screen's height */
    GalleryTabs(Context context, String[] labels, int[] icons, Typeface face, float unit, boolean animate, Listener listener) {
        this(context, labels, icons, face, unit, animate, 0, Integer.MAX_VALUE, listener);
    }

    /** Larger catalogues also reserve space for a trailing action. Keep the tab text uniform. */
    GalleryTabs(Context context, String[] labels, int[] icons, Typeface face, float unit, boolean animate,
                int initial, int maxWidth, Listener listener) {
        super(context);
        selected = initial;
        this.listener = listener;
        this.animate = animate;
        this.unit = unit;
        int inset = u(INSET), height = u(TAB_HEIGHT);
        setPadding(inset, inset, inset, inset);
        setBackground(capsule(0x2E0B1220, 0x24FFFFFF, height / 2f + inset, Math.max(1, u(.75f))));

        // All tabs are as wide as the longest name needs, so the highlight keeps its shape as it slides.
        Paint ruler = new Paint();
        ruler.setTypeface(face);
        ruler.setTextSize(TEXT * unit);
        float widest = 0;
        for (String label : labels) widest = Math.max(widest, ruler.measureText(label));
        int width = Math.min(Math.round(widest) + u(ICON + ICON_GAP + SIDE * 2),
                (maxWidth - inset * 2) / labels.length);
        // Give up side padding before reducing type for longer translations.
        float room = width - u(ICON) - u(ICON_GAP) - u(12);
        float textSize = TEXT * unit * Math.min(1f, room / Math.max(1f, widest));

        thumb = new View(context);
        thumb.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        // Placed by translation from the capsule's left edge, so it also follows mirrored layouts.
        addView(thumb, new LayoutParams(width, height, Gravity.LEFT | Gravity.TOP));
        row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        addView(row, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, height));
        for (int i = 0; i < labels.length; i++) row.addView(tab(i, labels[i], icons[i], face, textSize),
                new LinearLayout.LayoutParams(width, height));
        refresh();
    }

    private View tab(int index, String label, int icon, Typeface face, float textSize) {
        LinearLayout tab = new LinearLayout(getContext());
        tab.setOrientation(LinearLayout.HORIZONTAL);
        tab.setGravity(Gravity.CENTER);
        tab.setContentDescription(label);
        tab.setFocusable(true);
        tab.setClickable(true);
        CompatApi.disableDefaultFocusHighlight(tab);
        ImageView mark = new ImageView(getContext());
        mark.setImageResource(icon);
        LinearLayout.LayoutParams markLp = new LinearLayout.LayoutParams(u(ICON), u(ICON));
        markLp.setMarginEnd(u(ICON_GAP));
        tab.addView(mark, markLp);
        TextView text = new TextView(getContext());
        text.setText(label);
        text.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize);
        text.setTypeface(face);
        text.setSingleLine(true);
        text.setIncludeFontPadding(false);
        tab.addView(text);
        tab.setOnFocusChangeListener((v, focused) -> {
            if (focused) select(index);
            // On the way out the row still counts as focused; look again once the focus has settled.
            refresh();
            post(this::refresh);
        });
        tab.setOnClickListener(v -> { select(index); listener.onEnter(index, false); });
        tab.setOnKeyListener((v, code, event) -> {
            if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) listener.onEnter(index, true);
                return true;
            }
            // Nothing lies beyond the ends or above: keep a stray press from jumping into the page.
            boolean mirrored = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            int before = mirrored ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT;
            int after = mirrored ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT;
            boolean edge = code == KeyEvent.KEYCODE_DPAD_UP || code == before && index == 0
                    || code == after && index == row.getChildCount() - 1;
            if (edge && event.getAction() == KeyEvent.ACTION_DOWN) FocusBoundaryMotion.atBoundary();
            return edge;
        });
        return tab;
    }

    boolean focusSelected() { return row.getChildAt(selected).requestFocus(); }

    /** Holds the tabs out of the way until the first page has something to focus. */
    void setReady(boolean ready) {
        for (int i = 0; i < row.getChildCount(); i++) row.getChildAt(i).setFocusable(ready);
    }

    void select(int index) {
        if (index == selected) return;
        selected = index;
        slide(true);
        refresh();
        listener.onTab(index);
    }

    private void slide(boolean moving) {
        float x = row.getChildAt(selected).getLeft();
        thumb.animate().cancel();
        if (moving && animate) thumb.animate().translationX(x).setDuration(280).setInterpolator(CompatApi.easeOut()).start();
        else thumb.setTranslationX(x);
    }

    private void refresh() {
        boolean focused = row.hasFocus();
        float radius = u(TAB_HEIGHT) / 2f;
        thumb.setBackground(focused ? capsule(0xF7FFFFFF, 0, radius, 0)
                : capsule(0x2EFFFFFF, 0x30FFFFFF, radius, Math.max(1, u(.75f))));
        for (int i = 0; i < row.getChildCount(); i++) {
            LinearLayout tab = (LinearLayout) row.getChildAt(i);
            int ink = i != selected ? 0xB3DCE6F2 : focused ? INK_ON_WHITE : 0xFFF5F7FA;
            tab.setSelected(i == selected);
            ((ImageView) tab.getChildAt(0)).setColorFilter(ink);
            ((TextView) tab.getChildAt(1)).setTextColor(ink);
        }
    }

    private int u(float value) { return Math.round(value * unit); }

    private static GradientDrawable capsule(int fill, int border, float radius, int stroke) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(radius);
        if (stroke > 0) shape.setStroke(stroke, border);
        return shape;
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        if (changed) slide(false);
    }
}
