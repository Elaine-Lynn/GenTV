package com.gentv.tv;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/** A compact action list over a stationary, fullscreen spotlight. */
final class AppMenuDialog extends TvDialog {
    static final int WIDTH_DP = 272;
    static final int ROW_DP = 37;
    static final int SAFE_DP = 20;
    static final int GAP_DP = 18;
    private static final int RADIUS_DP = 20;
    private static final int[] FOCUSED = {android.R.attr.state_focused};
    private static final int[] IDLE = {};
    private static final int INK = 0xFFDFE3ED;
    private static final int GLYPH = 0xFFACB6C7;
    private static final int DANGER = 0xFFFF9295;
    private static final int DANGER_ON_WHITE = 0xFFAD2834;

    private final MenuLayer layer;
    private final LinearLayout sheet;
    private final float density;
    private final Typeface regular;
    private DialogBackdrop backdrop;

    AppMenuDialog(Activity activity, String title, String subtitle, List<FolderSheet.Row> rows,
                  View anchor, FolderSheet.Pick pick) {
        super(activity, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen, false);
        density = activity.getResources().getDisplayMetrics().density;
        regular = UiFont.get(activity, R.string.font_regular);
        sheet = new LinearLayout(getContext());
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(QuickSettingsGlass.surface(px(RADIUS_DP), QuickSettingsGlass.RIM_PX, true));
        sheet.setPadding(px(8), px(14), px(8), px(10));
        sheet.setClickable(true);
        sheet.setFocusable(false);

        TextView heading = text(title, 15, QuickSettingsGlass.LIGHT);
        heading.setTypeface(UiFont.get(activity, R.string.font_medium), Typeface.BOLD);
        addHeading(heading, 0);
        if (!TextUtils.isEmpty(subtitle)) addHeading(text(subtitle, 12, ShareCodeEntryView.INK_MUTED), 4);

        FocusScrollView scroll = new FocusScrollView(getContext());
        scroll.setFocusable(false);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout column = new LinearLayout(getContext());
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(px(2), px(4), px(2), px(4));
        column.setClipChildren(false);
        column.setClipToPadding(false);
        scroll.addView(column);
        LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        listParams.topMargin = px(6);
        sheet.addView(scroll, listParams);

        View first = null;
        View previous = null;
        for (int index = 0; index < rows.size(); index++) {
            if (startsDangerGroup(rows, index)) column.addView(divider(), dividerParams());
            int selected = index;
            View action = actionRow(rows.get(index), () -> {
                dismiss();
                pick.pick(selected);
            });
            column.addView(action, ViewGroup.LayoutParams.MATCH_PARENT, px(ROW_DP));
            if (previous == null) first = action;
            else {
                previous.setNextFocusDownId(action.getId());
                action.setNextFocusUpId(previous.getId());
            }
            previous = action;
        }
        View initialFocus = first;
        setOnShowListener(shown -> {
            if (initialFocus != null) initialFocus.requestFocus();
        });

        layer = new MenuLayer(TileSpotlight.capture(anchor, density));
        setContentView(layer);
        allowFocusOverflow(sheet);
        Window window = getWindow();
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    @Override public void show() {
        try {
            super.show();
        } catch (RuntimeException | Error failure) {
            releaseLayers();
            throw failure;
        }
    }

    @Override protected void onStart() {
        Window source = DialogBackdrop.hostWindow(host);
        super.onStart();
        backdrop = DialogBackdrop.spotlight(layer, source, layer::setFrame);
    }

    @Override protected void onStop() {
        releaseLayers();
        super.onStop();
    }

    private void releaseLayers() {
        if (backdrop != null) {
            backdrop.close();
            backdrop = null;
        }
        layer.release();
    }

    static boolean startsDangerGroup(List<FolderSheet.Row> rows, int index) {
        return index > 0 && rows.get(index).destructive && !rows.get(index - 1).destructive;
    }

    private View divider() {
        View divider = new View(getContext());
        divider.setBackgroundColor(0x26FFFFFF);
        divider.setFocusable(false);
        divider.setClickable(false);
        divider.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return divider;
    }

    private LinearLayout.LayoutParams dividerParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
        params.setMargins(px(9), px(5), px(9), px(5));
        return params;
    }

    private View actionRow(FolderSheet.Row model, Runnable action) {
        LinearLayout row = new LinearLayout(getContext());
        row.setId(View.generateViewId());
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setFocusable(true);
        row.setClickable(true);
        CompatApi.disableDefaultFocusHighlight(row);
        row.setOnClickListener(v -> action.run());
        row.setBackground(rowBackground());
        row.setPadding(px(11), 0, px(11), 0);
        int idle = model.destructive ? DANGER : INK;
        int focused = model.destructive ? DANGER_ON_WHITE : QuickSettingsGlass.DARK;
        if (model.icon != null) {
            ImageView icon = new ImageView(getContext());
            icon.setImageDrawable(model.icon.mutate());
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            if (model.glyph) {
                int restingGlyph = model.destructive ? DANGER : GLYPH;
                icon.setColorFilter(restingGlyph);
                row.setOnFocusChangeListener((view, hasFocus) -> icon.setColorFilter(hasFocus ? focused : restingGlyph));
            }
            row.addView(icon, px(15), px(15));
        }
        TextView title = text(model.title, 14, idle);
        title.setDuplicateParentStateEnabled(true);
        title.setTextColor(new ColorStateList(new int[][]{FOCUSED, IDLE}, new int[]{focused, idle}));
        LinearLayout.LayoutParams label = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        if (model.icon != null) label.setMarginStart(px(10));
        row.addView(title, label);
        if (!TextUtils.isEmpty(model.detail)) {
            TextView detail = text(model.detail, 12, ShareCodeEntryView.INK_MUTED);
            detail.setDuplicateParentStateEnabled(true);
            detail.setTextColor(new ColorStateList(new int[][]{FOCUSED, IDLE},
                    new int[]{model.destructive ? focused : 0xB3121418, ShareCodeEntryView.INK_MUTED}));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMarginStart(px(8));
            row.addView(detail, params);
        }
        row.setContentDescription(model.detail == null ? model.title : model.title + ", " + model.detail);
        return row;
    }

    private StateListDrawable rowBackground() {
        GradientDrawable capsule = new GradientDrawable();
        capsule.setColor(QuickSettingsGlass.WHITE);
        capsule.setCornerRadius(px(10));
        StateListDrawable states = new StateListDrawable();
        states.addState(FOCUSED, capsule);
        states.addState(IDLE, new ColorDrawable(Color.TRANSPARENT));
        return states;
    }

    private TextView text(String value, float size, int color) {
        TextView text = new TextView(getContext());
        text.setText(value);
        text.setTextColor(color);
        text.setTextSize(size);
        text.setTypeface(regular);
        text.setIncludeFontPadding(false);
        text.setSingleLine(true);
        text.setEllipsize(TextUtils.TruncateAt.END);
        return text;
    }

    private void addHeading(TextView heading, int topDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(px(7), px(topDp), px(7), 0);
        sheet.addView(heading, params);
    }

    private int px(float dp) {
        return Math.round(dp * density);
    }

    private final class MenuLayer extends FrameLayout {
        private final Paint artwork = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bounds = new RectF(), shadowBounds = new RectF();
        private final int[] origin = new int[2];
        private TileSpotlight spotlight;
        private DialogBackdrop.Frame frame;
        private boolean anchored;

        MenuLayer(TileSpotlight spotlight) {
            super(AppMenuDialog.this.getContext());
            this.spotlight = spotlight;
            setWillNotDraw(false);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            setOnClickListener(v -> cancel());
            setFocusable(false);
            addView(sheet);
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec), height = MeasureSpec.getSize(heightSpec);
            int margin = safeMargin(width, height);
            int panelWidth = Math.min(px(WIDTH_DP), width - 2 * margin);
            sheet.measure(MeasureSpec.makeMeasureSpec(panelWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(height - 2 * margin, MeasureSpec.AT_MOST));
            setMeasuredDimension(width, height);
        }

        @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            int width = right - left, height = bottom - top;
            int panelWidth = sheet.getMeasuredWidth();
            getLocationOnScreen(origin);
            AppMenuPlacement.Bounds anchor = spotlight == null ? null : spotlight.bounds(origin[0], origin[1]);
            AppMenuPlacement placement = AppMenuPlacement.locate(width, height, panelWidth, sheet.getMeasuredHeight(),
                    safeMargin(width, height), px(GAP_DP), px(96), anchor,
                    spotlight == null ? 0 : spotlight.centerY(origin[1]));
            if (placement.height < sheet.getMeasuredHeight()) {
                sheet.measure(MeasureSpec.makeMeasureSpec(panelWidth, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(placement.height, MeasureSpec.EXACTLY));
            }
            anchored = placement.anchored;
            sheet.layout(placement.left, placement.top, placement.left + panelWidth, placement.top + placement.height);
            bounds.set(0, 0, width, height);
        }

        private int safeMargin(int width, int height) {
            return Math.min(px(SAFE_DP), Math.min(width, height) / 4);
        }

        @Override protected void onDraw(Canvas canvas) {
            if (frame != null) frame.draw(this, canvas, bounds, 0, artwork);
            canvas.drawColor(frame == null ? 0x90090B14 : 0x57080A10);
            if (anchored && spotlight != null) spotlight.draw(canvas, origin[0], origin[1], artwork);
            // A soft panel shadow on both legacy and hardware canvases.
            shadow.setColor(0x19000000);
            for (int spread = 12; spread >= 2; spread -= 2) {
                int inset = px(spread);
                shadowBounds.set(sheet.getLeft() - inset, sheet.getTop() - inset + px(5),
                        sheet.getRight() + inset, sheet.getBottom() + inset + px(5));
                int radius = px(RADIUS_DP) + inset;
                canvas.drawRoundRect(shadowBounds, radius, radius, shadow);
            }
        }

        void setFrame(DialogBackdrop.Frame frame) {
            this.frame = frame;
            invalidate();
        }

        void release() {
            // RenderThread may still reference a submitted bitmap. Drop ownership without recycling it.
            spotlight = null;
            setFrame(null);
        }

        @Override protected void onDetachedFromWindow() {
            release();
            super.onDetachedFromWindow();
        }
    }
}
