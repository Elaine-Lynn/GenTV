package com.gentv.tv;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.Pair;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Draws a validated {@link HomeLayoutModel} with plain framework views. The provider chooses the arrangement and
 * the look; the host keeps the focus ring, the direction keys and every key at the content's edge.
 */
final class HomeLayoutRenderer {
    interface Host {
        /**
         * Decodes {@code src} for a view of this size; {@code tag} marks the view once its picture is in.
         * {@code settled} runs on the main thread when the load has ended, with or without a picture.
         */
        void load(String src, ImageView target, int widthPx, int heightPx, boolean alpha, Object tag, Runnable settled);
        void open(HomeLayoutModel.Node node);
        void leaveUp(View from);
        void leaveDown();
        long duration(long millis);
    }

    /** The host's glass surfaces, shared with the fixed templates: text cards and media cards, resting and focused. */
    static final int[] SURFACE = {0x46101E34, 0x220D182B, 0x06091220}, SURFACE_FOCUSED = {0x70263D5E, 0x441B2D48, 0x1C111E32};
    static final int[] MEDIA = {0x9E1A2234, 0xB30E131F}, MEDIA_FOCUSED = {0xB82A3C5C, 0xC21A263C};
    /** Room around the canvas for a focused node's scale and ring. */
    static final int INSET_DP = 10;
    /** Pictures decoded at once; the rest wait, so a layout full of images never overruns the shared image workers. */
    private static final int LOADS = 4;

    private final Activity activity;
    private final Host host;
    private final float density;
    private final boolean reduced, rtl;
    private final List<View> targets = new ArrayList<>();
    private final ArrayDeque<Runnable> waiting = new ArrayDeque<>();
    private final ArrayDeque<Integer> offsets = new ArrayDeque<>();
    private final int maxWidth, maxHeight;
    private FrameLayout canvas;
    private View reusable;
    private int loading;
    private boolean released;

    HomeLayoutRenderer(Activity activity, boolean reduced, boolean rtl, Host host) {
        this.activity = activity; this.reduced = reduced; this.rtl = rtl; this.host = host;
        density = activity.getResources().getDisplayMetrics().density;
        // No node needs to be larger than the screen: a fixed size beyond it would only cost memory.
        maxWidth = Math.max(1, activity.getResources().getDisplayMetrics().widthPixels);
        maxHeight = Math.max(1, activity.getResources().getDisplayMetrics().heightPixels);
    }

    private int dp(float value) { return Math.round(value * density); }

    /** {@code previous}: the pane of the snapshot being replaced, whose decoded pictures are kept where unchanged. */
    View build(HomeLayoutModel layout, View previous) {
        reusable = previous;
        // A foreground refresh keeps each shelf where the viewer had scrolled it.
        offsets.clear();
        if (previous != null) shelves(previous);
        canvas = new FrameLayout(activity);
        canvas.setClipChildren(false);
        canvas.setClipToPadding(false);
        canvas.setPadding(dp(INSET_DP), dp(INSET_DP), dp(INSET_DP), dp(INSET_DP));
        canvas.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        if (layout.root != null) canvas.addView(view(layout.root, null, 0));
        reusable = null;
        offsets.clear();
        return canvas;
    }

    private void shelves(View view) {
        if (view instanceof Shelf) { offsets.add(view.getScrollX()); return; }
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) shelves(((ViewGroup) view).getChildAt(i));
    }

    /** The snapshot was replaced or cleared: pictures still waiting are not decoded. */
    void release() { released = true; waiting.clear(); }

    /** Where focus lands when the content is entered from the dock. */
    View first(String initialFocus) {
        if (!initialFocus.isEmpty()) for (View target : targets) if (initialFocus.equals(target.getTag()) && reachable(target)) return target;
        for (View target : targets) if (reachable(target)) return target;
        return null;
    }

    /**
     * Once laid out, a node that got no room, or that lies wholly outside the canvas where no shelf can scroll it
     * in, is not a place for focus: it could not be seen there.
     */
    private boolean reachable(View target) {
        if (canvas.getWidth() <= 0) return true;
        if (!target.isShown() || target.getWidth() <= 0 || target.getHeight() <= 0) return false;
        if (shelved(target)) return true;
        Rect rect = new Rect(0, 0, target.getWidth(), target.getHeight());
        canvas.offsetDescendantRectToMyCoords(target, rect);
        return rect.intersects(0, 0, canvas.getWidth(), canvas.getHeight());
    }

    /** Whether {@code view} sits inside a scrolling shelf. */
    private boolean shelved(View view) {
        for (View parent = (View) view.getParent(); parent != null && parent != canvas; parent = (View) parent.getParent())
            if (parent instanceof Shelf) return true;
        return false;
    }

    boolean canMove(View from, int direction) { return targets.contains(from) && (unplaced(from) || next(from, direction) != null); }

    /**
     * A refresh gives focus to a node of the new tree before that tree's first layout. Nothing has a place then, so
     * "nothing lies that way" would be true of every direction: a key in that instant is swallowed, not taken as an edge.
     */
    private static boolean unplaced(View view) { return view.getWidth() <= 0 || view.getHeight() <= 0; }

    /** The nodes with nothing above them: where Down from the top bar may land. */
    List<View> topEdge() {
        List<View> edge = new ArrayList<>();
        for (View target : targets) if (target.isShown() && reachable(target) && next(target, HomeLayoutModel.GO_UP) == null) edge.add(target);
        return edge;
    }

    private View next(View from, int direction) {
        List<int[]> rects = new ArrayList<>();
        List<View> views = new ArrayList<>();
        int[] source = null;
        for (View target : targets) {
            if (target != from && !reachable(target)) continue;
            Rect rect = new Rect(0, 0, target.getWidth(), target.getHeight());
            // Layout positions, not drawn ones: the focused node's scale must not change who its neighbours are.
            canvas.offsetDescendantRectToMyCoords(target, rect);
            int[] bounds = {rect.left, rect.top, rect.right, rect.bottom};
            if (target == from) source = bounds;
            rects.add(bounds);
            views.add(target);
        }
        if (source == null) return null;
        int index = HomeLayoutModel.nextFocus(source, rects, direction);
        if (index < 0) return null;
        // A shelf is a row: at its end Left and Right stop, and do not jump across to a node of another row.
        boolean sideways = direction == HomeLayoutModel.GO_LEFT || direction == HomeLayoutModel.GO_RIGHT;
        int[] found = rects.get(index);
        if (sideways && shelved(from) && (found[3] <= source[1] || found[1] >= source[3])) return null;
        return views.get(index);
    }

    private View view(HomeLayoutModel.Node node, HomeLayoutModel.Node parent, int index) {
        View content = content(node);
        View outer = content;
        boolean derived = node.aspect > 0;
        if (!(content instanceof Frame) && (node.focusable() || derived)) {
            // The ring is a foreground and the ratio a measuring rule: both live on a frame around the node.
            Frame frame = new Frame(activity);
            frame.setClipChildren(false);
            frame.setClipToPadding(false);
            frame.addView(content, new FrameLayout.LayoutParams(
                    derived || node.width != HomeLayoutModel.WRAP || parent != null && parent.type == HomeLayoutModel.ROW && node.weight > 0 ? -1 : -2,
                    derived || node.height != HomeLayoutModel.WRAP || parent != null && parent.type == HomeLayoutModel.COLUMN && node.weight > 0 ? -1 : -2));
            outer = frame;
        }
        if (outer instanceof Frame) ((Frame) outer).aspect = node.aspect;
        int border = node.borderWidth > 0 && node.type != HomeLayoutModel.PROGRESS ? Math.max(1, dp(node.borderWidth)) : 0;
        content.setPaddingRelative(dp(node.padding[0]) + border, dp(node.padding[1]) + border,
                dp(node.padding[2]) + border, dp(node.padding[3]) + border);
        if (node.type != HomeLayoutModel.PROGRESS && (node.background != null || border > 0))
            outer.setBackground(surface(node.background, false, node, border));
        if (node.radius > 0) CompatApi.roundClip(outer, dp(node.radius));
        if (node.opacity < 1) outer.setAlpha(node.opacity);
        outer.setLayoutParams(params(node, parent, index));
        if (node.focusable()) focusable((Frame) outer, node, border);
        return outer;
    }

    private View content(HomeLayoutModel.Node node) {
        switch (node.type) {
            case HomeLayoutModel.ROW:
            case HomeLayoutModel.COLUMN: {
                boolean row = node.type == HomeLayoutModel.ROW;
                LinearLayout line = new LinearLayout(activity);
                line.setOrientation(row ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
                line.setBaselineAligned(false);
                line.setClipChildren(false);
                line.setClipToPadding(false);
                line.setGravity(row ? horizontal(node.justify) : vertical(node.justify));
                children(line, node);
                return line;
            }
            case HomeLayoutModel.SCROLL: {
                Shelf shelf = new Shelf();
                if (!offsets.isEmpty()) shelf.restore = offsets.poll();
                // Content scrolled out of sight is cut at the shelf's own edge; its padding leaves room for a ring.
                shelf.setClipToPadding(false);
                shelf.setHorizontalScrollBarEnabled(false);
                shelf.setFillViewport(true);
                // A scroll view takes focus itself by default; only the action nodes inside it may.
                shelf.setFocusable(false);
                children(shelf, node);
                return shelf;
            }
            case HomeLayoutModel.TEXT: return text(node);
            case HomeLayoutModel.IMAGE: return image(node);
            case HomeLayoutModel.PROGRESS: return progress(node);
            default: {
                Frame frame = new Frame(activity);
                frame.setClipChildren(false);
                frame.setClipToPadding(false);
                children(frame, node);
                return frame;
            }
        }
    }

    private void children(ViewGroup group, HomeLayoutModel.Node node) {
        for (int i = 0; i < node.children.size(); i++) group.addView(view(node.children.get(i), node, i));
    }

    private ViewGroup.LayoutParams params(HomeLayoutModel.Node node, HomeLayoutModel.Node parent, int index) {
        if (parent == null) return new FrameLayout.LayoutParams(-1, -1);
        int width = extent(node.width, maxWidth), height = extent(node.height, maxHeight);
        if (node.type == HomeLayoutModel.PROGRESS) {
            if (node.width == HomeLayoutModel.WRAP) width = -1;
            if (node.height == HomeLayoutModel.WRAP) height = dp(3);
        }
        int start = dp(node.margin[0]), top = dp(node.margin[1]);
        ViewGroup.MarginLayoutParams result;
        if (parent.type == HomeLayoutModel.ROW || parent.type == HomeLayoutModel.COLUMN) {
            boolean row = parent.type == HomeLayoutModel.ROW;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, height);
            if (node.weight > 0) {
                lp.weight = node.weight;
                if (row) lp.width = 0; else lp.height = 0;
            }
            lp.gravity = row ? vertical(node.alignY) : horizontal(node.alignX);
            if (index > 0) { if (row) start += dp(parent.gap); else top += dp(parent.gap); }
            result = lp;
        } else {
            result = new FrameLayout.LayoutParams(width, height, horizontal(node.alignX) | vertical(node.alignY));
        }
        result.setMarginStart(start);
        result.topMargin = top;
        result.setMarginEnd(dp(node.margin[2]));
        result.bottomMargin = dp(node.margin[3]);
        return result;
    }

    private int extent(float size, int max) { return size == HomeLayoutModel.FILL ? -1 : size == HomeLayoutModel.WRAP ? -2 : Math.min(dp(size), max); }
    private static int horizontal(int align) { return align == HomeLayoutModel.CENTER ? Gravity.CENTER_HORIZONTAL : align == HomeLayoutModel.END ? Gravity.END : Gravity.START; }
    private static int vertical(int align) { return align == HomeLayoutModel.CENTER ? Gravity.CENTER_VERTICAL : align == HomeLayoutModel.END ? Gravity.BOTTOM : Gravity.TOP; }

    private TextView text(HomeLayoutModel.Node node) {
        TextView view = new TextView(activity);
        view.setText(node.text);
        view.setTextSize(node.size);
        view.setTextColor(node.color);
        view.setTypeface(font(node.fontWeight));
        view.setMaxLines(node.maxLines);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setIncludeFontPadding(false);
        view.setGravity(horizontal(node.textAlign));
        if (node.letterSpacing != 0) CompatApi.letterSpacing(view, node.letterSpacing);
        if (node.lineSpacing != 1) view.setLineSpacing(0, node.lineSpacing);
        if (node.shadow) view.setShadowLayer(dp(3), 0, dp(1), 0x99000000);
        return view;
    }

    private Typeface font(int weight) {
        if (weight == HomeLayoutModel.LIGHT) return UiFont.get(activity, R.string.font_light);
        if (weight == HomeLayoutModel.MEDIUM) return UiFont.get(activity, R.string.font_medium);
        Typeface regular = UiFont.get(activity, R.string.font_regular);
        return weight == HomeLayoutModel.BOLD ? Typeface.create(regular, Typeface.BOLD) : regular;
    }

    private ImageView image(HomeLayoutModel.Node node) {
        ImageView view = new Picture(activity);
        view.setScaleType(node.contain ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.CENTER_CROP);
        // A cropped picture is larger than its node, and the frames around it do not clip (a focused child may grow).
        view.setCropToPadding(true);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (node.tinted) view.setColorFilter(node.tint, PorterDuff.Mode.SRC_IN);
        Object tag = Pair.create("layout-image", node.src);
        View kept = reusable == null ? null : reusable.findViewWithTag(tag);
        if (kept instanceof ImageView && ((ImageView) kept).getDrawable() instanceof BitmapDrawable) {
            // A foreground refresh keeps the pictures whose URI did not change instead of blinking them.
            view.setImageBitmap(((BitmapDrawable) ((ImageView) kept).getDrawable()).getBitmap());
            view.setTag(tag);
            return view;
        }
        view.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            private boolean requested;
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                if (requested || released || r - l <= 0 || b - t <= 0) return;
                requested = true;
                int width = r - l, height = b - t;
                waiting.add(() -> host.load(node.src, view, width, height, node.alpha || node.tinted, tag, HomeLayoutRenderer.this::settled));
                pump();
            }
        });
        return view;
    }

    private void pump() {
        while (loading < LOADS && !waiting.isEmpty()) { loading++; waiting.poll().run(); }
    }

    private void settled() { loading--; if (!released) pump(); }

    private View progress(HomeLayoutModel.Node node) {
        LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        bar.setBackground(pill(node.trackColor));
        View done = new View(activity);
        done.setBackground(pill(node.progressColor));
        bar.addView(done, new LinearLayout.LayoutParams(0, -1, node.value));
        bar.addView(new View(activity), new LinearLayout.LayoutParams(0, -1, 1 - node.value));
        return bar;
    }

    private GradientDrawable pill(int color) {
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(color);
        pill.setCornerRadius(dp(64));
        return pill;
    }

    private GradientDrawable surface(HomeLayoutModel.Fill fill, boolean focused, HomeLayoutModel.Node node, int border) {
        GradientDrawable surface;
        if (fill == null) {
            surface = new GradientDrawable();
            surface.setColor(0);
        } else if (fill.surface == HomeLayoutModel.SURFACE) {
            surface = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, focused ? SURFACE_FOCUSED : SURFACE);
        } else if (fill.surface == HomeLayoutModel.SURFACE_MEDIA) {
            surface = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, focused ? MEDIA_FOCUSED : MEDIA);
        } else if (fill.colors.length == 1) {
            surface = new GradientDrawable();
            surface.setColor(fill.colors[0]);
        } else {
            surface = new GradientDrawable(orientation(fill.angle), fill.colors);
        }
        surface.setCornerRadius(dp(node.radius));
        if (border > 0) surface.setStroke(border, node.borderColor);
        return surface;
    }

    /** 0 runs from the start edge to the end edge, so it and the diagonals mirror in a right-to-left layout. */
    private GradientDrawable.Orientation orientation(int angle) {
        switch (angle) {
            case 0: return rtl ? GradientDrawable.Orientation.RIGHT_LEFT : GradientDrawable.Orientation.LEFT_RIGHT;
            case 45: return rtl ? GradientDrawable.Orientation.BR_TL : GradientDrawable.Orientation.BL_TR;
            case 90: return GradientDrawable.Orientation.BOTTOM_TOP;
            case 135: return rtl ? GradientDrawable.Orientation.BL_TR : GradientDrawable.Orientation.BR_TL;
            case 180: return rtl ? GradientDrawable.Orientation.LEFT_RIGHT : GradientDrawable.Orientation.RIGHT_LEFT;
            case 225: return rtl ? GradientDrawable.Orientation.TL_BR : GradientDrawable.Orientation.TR_BL;
            case 315: return rtl ? GradientDrawable.Orientation.TR_BL : GradientDrawable.Orientation.TL_BR;
            default: return GradientDrawable.Orientation.TOP_BOTTOM;
        }
    }

    private void focusable(Frame frame, HomeLayoutModel.Node node, int border) {
        frame.setFocusable(true);
        frame.setFocusableInTouchMode(true);
        frame.setClickable(true);
        frame.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        frame.setTag(node.id);
        frame.setId(View.generateViewId());
        frame.setContentDescription(node.label + " · " + activity.getString(R.string.home_content_open));
        CompatApi.disableDefaultFocusHighlight(frame);
        boolean restyle = node.focusBackground != null || node.background != null && node.background.surface != HomeLayoutModel.NO_SURFACE;
        frame.setOnFocusChangeListener((v, focused) -> {
            if (restyle) v.setBackground(surface(focused && node.focusBackground != null ? node.focusBackground : node.background, focused, node, border));
            ((FrameLayout) v).setForeground(focused ? ring(node) : null);
            float scale = focused && !reduced ? node.focusScale : 1f;
            v.animate().cancel();
            // Focus restored before the first layout is a refresh putting it back: it is already there, not arriving.
            if (v.getWidth() <= 0) { v.setScaleX(scale); v.setScaleY(scale); }
            else v.animate().scaleX(scale).scaleY(scale).setDuration(host.duration(180)).start();
        });
        frame.setOnClickListener(v -> host.open(node));
        frame.setOnKeyListener((v, code, event) -> {
            boolean press = event.getAction() == KeyEvent.ACTION_DOWN;
            int direction;
            switch (code) {
                case KeyEvent.KEYCODE_BACK: case KeyEvent.KEYCODE_ESCAPE:
                    if (press) host.leaveDown();
                    return true;
                case KeyEvent.KEYCODE_DPAD_LEFT: direction = HomeLayoutModel.GO_LEFT; break;
                case KeyEvent.KEYCODE_DPAD_UP: direction = HomeLayoutModel.GO_UP; break;
                case KeyEvent.KEYCODE_DPAD_RIGHT: direction = HomeLayoutModel.GO_RIGHT; break;
                case KeyEvent.KEYCODE_DPAD_DOWN: direction = HomeLayoutModel.GO_DOWN; break;
                default: return false;
            }
            if (!press || unplaced(v)) return true;
            View target = next(v, direction);
            if (target != null) target.requestFocus();
            else if (direction == HomeLayoutModel.GO_UP) host.leaveUp(v);
            else if (direction == HomeLayoutModel.GO_DOWN) host.leaveDown();
            else FocusBoundaryMotion.atBoundary();
            return true;
        });
        targets.add(frame);
    }

    /** Always the host's ring, following the node's corners; the provider may only recolour it. */
    private GradientDrawable ring(HomeLayoutModel.Node node) {
        GradientDrawable ring = new GradientDrawable();
        ring.setColor(0);
        ring.setCornerRadius(dp(node.radius));
        ring.setStroke(Math.max(2, dp(1.5f)), node.ringColor);
        return ring;
    }

    /** A frame that can keep a width-to-height ratio when exactly one of its sides is decided by its parent. */
    private static final class Frame extends FrameLayout {
        float aspect;

        Frame(Activity activity) { super(activity); }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            if (aspect > 0) {
                boolean wide = MeasureSpec.getMode(widthSpec) == MeasureSpec.EXACTLY;
                boolean tall = MeasureSpec.getMode(heightSpec) == MeasureSpec.EXACTLY;
                if (wide && !tall) {
                    int height = Math.round(MeasureSpec.getSize(widthSpec) / aspect);
                    if (MeasureSpec.getMode(heightSpec) == MeasureSpec.AT_MOST) height = Math.min(height, MeasureSpec.getSize(heightSpec));
                    heightSpec = MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY);
                } else if (tall && !wide) {
                    int width = Math.round(MeasureSpec.getSize(heightSpec) * aspect);
                    if (MeasureSpec.getMode(widthSpec) == MeasureSpec.AT_MOST) width = Math.min(width, MeasureSpec.getSize(widthSpec));
                    widthSpec = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY);
                }
            }
            super.onMeasure(widthSpec, heightSpec);
        }
    }

    /** Takes its size from its node alone: a picture that arrives late must not move its neighbours. */
    private static final class Picture extends ImageView {
        Picture(Activity activity) { super(activity); }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            setMeasuredDimension(MeasureSpec.getMode(widthSpec) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(widthSpec) : 0,
                    MeasureSpec.getMode(heightSpec) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(heightSpec) : 0);
        }
    }

    /** Scrolls a focused node in with room to spare, so its ring and scale are not cut at the shelf's edge. */
    private final class Shelf extends HorizontalScrollView {
        /** Where the shelf it replaces had been scrolled to; -1 once applied. */
        int restore = -1;

        Shelf() { super(activity); }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            super.onLayout(changed, l, t, r, b);
            if (restore < 0) return;
            scrollTo(restore, getScrollY());
            restore = -1;
            View focus = findFocus();
            if (focus == null || focus == this) return;
            Rect rect = new Rect(0, 0, focus.getWidth(), focus.getHeight());
            offsetDescendantRectToMyCoords(focus, rect);
            scrollBy(computeScrollDeltaToGetChildRectOnScreen(rect), 0);
        }

        /**
         * Nothing above this view clips, so that rings may overlap neighbours; what has scrolled past the shelf's
         * left or right edge is cut here instead. Above and below stay open for a focused node's ring.
         */
        @Override protected void dispatchDraw(Canvas canvas) {
            int save = canvas.save();
            canvas.clipRect(getScrollX(), getScrollY() - getHeight(), getScrollX() + getWidth(), getScrollY() + 2 * getHeight());
            super.dispatchDraw(canvas);
            canvas.restoreToCount(save);
        }

        /**
         * The padding is where a focused node's ring and scale are drawn, so the node is brought inside it, with a
         * little of its neighbour showing; the framework's own rule stops at the view's edge and would cut the ring
         * of the last node.
         */
        @Override protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect) {
            if (getChildCount() == 0) return 0;
            int inner = getWidth() - getPaddingLeft() - getPaddingRight(), peek = dp(24);
            int left = getScrollX() + getPaddingLeft(), right = left + inner;
            int delta = 0;
            if (rect.right + peek > right) delta = rect.right + peek - right;
            else if (rect.left - peek < left) delta = rect.left - peek - left;
            int max = Math.max(0, getChildAt(0).getWidth() - inner);
            return Math.max(-getScrollX(), Math.min(delta, max - getScrollX()));
        }
    }
}
