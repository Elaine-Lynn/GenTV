package com.gentv.tv;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.DimenRes;
import androidx.annotation.NonNull;
import androidx.collection.LruCache;
import androidx.leanback.widget.BaseGridView;
import androidx.leanback.widget.VerticalGridView;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Folder sheets in the Control Center's glass: pick a folder, name one, open one, manage one. Rows and tiles
 * rest as quiet glass and turn solid white under focus, as Control Center tiles do.
 */
final class FolderSheet {
    static final class Row {
        final Drawable icon;
        /** Tint the icon like text (a glyph) instead of showing it as artwork (an app icon). */
        final boolean glyph;
        final String title;
        final String detail;
        final boolean destructive;
        Row(Drawable icon, boolean glyph, String title, String detail, boolean destructive) {
            this.icon = icon;
            this.glyph = glyph;
            this.title = title;
            this.detail = detail;
            this.destructive = destructive;
        }
    }

    interface Pick { void pick(int index); }

    interface AppArtwork { Drawable load(boolean banner); }

    static final class AppTile {
        final String title;
        final AppArtwork artwork;

        AppTile(String title, AppArtwork artwork) {
            this.title = title;
            this.artwork = artwork;
        }
    }

    static final class AppChoice {
        final String title;
        final Supplier<Drawable> icon;
        boolean checked;

        AppChoice(String title, Supplier<Drawable> icon, boolean checked) {
            this.title = title;
            this.icon = icon;
            this.checked = checked;
        }
    }

    static final int GRID_COLUMNS = 4;
    static final int CHOOSE_COLUMNS = 1;
    static final int GRID_WINDOW_ALIGNMENT = BaseGridView.WINDOW_ALIGN_BOTH_EDGE;
    static final float GRID_ALIGNMENT_PERCENT = 50f;
    private static final int[] FOCUSED = {android.R.attr.state_focused};
    private static final int[] IDLE = {};
    static final int LIGHT_WIDTH_DP = 320;
    static final int LIGHT_ROW_DP = 40;
    static final int ROW_DP = 46;
    static final int ROW_GAP_DP = 2;
    static final int LIGHT_LIST_TOP_DP = 8;
    static final int ACTION_HEIGHT_DP = 40;
    static final int NAME_FIELD_HEIGHT_DP = 48;
    static final int SUGGESTION_HEIGHT_DP = 38;
    static final int MANAGE_HEIGHT_DP = 38;
    static final float LIGHT_TITLE_SP = 15f;
    static final float TITLE_SP = 17f;
    static final float LIGHT_ROW_SP = 15f;
    static final float ROW_SP = 14.5f;
    private static final int[] TILE_FILL = {0xFF202A38, 0xFF161D28};
    /** A glyph at rest is quieter than its title; under focus both turn dark. */
    private static final int GLYPH_IDLE = 0xB3FFFFFF;

    private final Activity activity;
    private final float unit, scale;
    private final int width;
    private final boolean motion;
    private final Typeface medium;
    private final Typeface regular;
    private final TvDialog dialog;
    private final LinearLayout sheet;
    private final Runnable style;
    /** The light look of list(): more see-through glass, less dimming and smaller type. */
    private final boolean light;

    private FolderSheet(Activity activity, int widthDp) {
        this(activity, widthDp, false);
    }

    private FolderSheet(Activity activity, int widthDp, boolean light) {
        this.activity = activity;
        this.light = light;
        DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
        scale = Math.max(0.5f, Math.min(1f, (metrics.widthPixels / metrics.density - 48) / widthDp));
        unit = metrics.density * scale;
        Config config = Config.load(activity);
        motion = config.animations && !config.reducedMotion;
        medium = UiFont.get(activity, R.string.font_medium);
        regular = UiFont.get(activity, R.string.font_regular);
        dialog = new TvDialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        sheet = new LinearLayout(activity);
        sheet.setOrientation(LinearLayout.VERTICAL);
        // Clip to the sheet: a long list scrolls inside it instead of drawing over the actions below.
        sheet.setClipChildren(true);
        sheet.setClipToPadding(false);
        if (light) sheet.setPadding(px(16), px(16), px(16), px(12));
        else sheet.setPadding(px(22), px(20), px(22), px(18));
        dialog.setGlassContent(sheet);
        width = Math.min(metrics.widthPixels - px(48), px(widthDp));
        style = () -> DialogMotion.configure(dialog, width,
                ViewGroup.LayoutParams.WRAP_CONTENT, light ? .2f : .35f);
    }

    /** Shows the sheet: window styling first, then focus on its first control. */
    private void show(View focus) {
        dialog.setOnShowListener(shown -> {
            if (focus != null) focus.requestFocus();
        });
        style.run();
        dialog.show();
    }

    // ---------------------------------------------------------------- sheets

    /** A list of rows; picking one closes the sheet. */
    static Dialog list(Activity activity, String title, String subtitle, List<Row> rows, Pick pick) {
        return list(activity, title, subtitle, rows, 0, activity.getResources().getDisplayMetrics().heightPixels, pick);
    }

    static Dialog list(Activity activity, String title, String subtitle, List<Row> rows,
                       int safeTop, int safeBottom, Pick pick) {
        FolderSheet s = new FolderSheet(activity, LIGHT_WIDTH_DP, true);
        s.header(title, subtitle);
        DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
        int widthSpec = View.MeasureSpec.makeMeasureSpec(s.width, View.MeasureSpec.EXACTLY);
        s.sheet.measure(widthSpec, View.MeasureSpec.UNSPECIFIED);
        int inset = s.px(6);
        int listTop = s.px(LIGHT_LIST_TOP_DP) - inset;
        int rowHeight = s.px(LIGHT_ROW_DP);
        int maxHeight = Math.max(s.px(120), Math.min(s.px(420), metrics.heightPixels - s.px(250)));
        int room = safeBottom - safeTop - s.sheet.getMeasuredHeight() - listTop;
        // Leave enough room to read and focus at least one action before constraining the viewport.
        boolean keepClear = room >= rowHeight + 2 * inset
                && (safeTop > 0 || safeBottom < metrics.heightPixels);
        if (keepClear) maxHeight = Math.min(maxHeight, room);
        LinearLayout list = s.scrollingColumn(listTop, maxHeight);
        View first = null;
        for (int index = 0; index < rows.size(); index++) {
            int at = index;
            View row = s.row(rows.get(index), () -> {
                s.dialog.dismiss();
                pick.pick(at);
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, rowHeight);
            if (index > 0) params.topMargin = s.px(ROW_GAP_DP);
            list.addView(row, params);
            if (first == null) first = row;
        }
        Window window = s.dialog.getWindow();
        if (window != null && keepClear) {
            s.sheet.measure(widthSpec, View.MeasureSpec.UNSPECIFIED);
            WindowManager.LayoutParams layout = window.getAttributes();
            layout.gravity = Gravity.CENTER;
            layout.y = menuCenterOffset(metrics.heightPixels, s.sheet.getMeasuredHeight(), safeTop, safeBottom);
            window.setAttributes(layout);
        }
        s.show(first);
        return s.dialog;
    }

    static int menuCenterOffset(int screenHeight, int menuHeight, int safeTop, int safeBottom) {
        int center = (screenHeight - menuHeight) / 2;
        return Math.max(safeTop, Math.min(center, safeBottom - menuHeight)) - center;
    }

    /** Rows with check marks; Done hands back the rows that are checked. */
    static Dialog choose(Activity activity, String title, String subtitle, List<AppChoice> choices, Runnable done) {
        FolderSheet s = new FolderSheet(activity, 480);
        s.header(title, subtitle);
        FolderGrid grid = null;
        if (!choices.isEmpty()) {
            grid = s.new FolderGrid(CHOOSE_COLUMNS, choices.size(), null);
            int rowHeight = s.px(ROW_DP);
            int gap = s.px(ROW_GAP_DP);
            int inset = s.px(6);
            int maxHeight = Math.max(s.px(120), Math.min(s.px(360),
                    activity.getResources().getDisplayMetrics().heightPixels - s.px(250)));
            ChooseRows adapter = s.new ChooseRows(choices, rowHeight);
            s.addRecycledGrid(grid, choices.size(), rowHeight, gap, inset, maxHeight, 10, adapter, adapter::close);
        }
        Button[] buttons = s.actions(R.string.folder_cancel, R.string.folder_done, s.dialog::dismiss, () -> {
            s.dialog.dismiss();
            done.run();
        });
        if (grid != null) {
            grid.footer = buttons[0];
            for (Button button : buttons) button.setNextFocusUpId(grid.getId());
        }
        s.show(grid == null ? buttons[1] : grid);
        return s.dialog;
    }

    /** A folder's name field, one-press suggestions, and Cancel / Done. Done is offered only for a usable name. */
    static Dialog name(Activity activity, String title, String initial, Consumer<String> done) {
        return name(activity, title, activity.getString(R.string.folder_name_subtitle), activity.getString(R.string.folder_name_hint),
                initial, 20, activity.getResources().getStringArray(R.array.folder_name_suggestions), false, done);
    }

    /**
     * A name field with this subtitle, hint and length, one-press suggestions (none for an empty array), and
     * Cancel / Done. allowEmpty hands back "" for an empty field (an app's own name again); otherwise Done is
     * offered only for a usable name.
     */
    static Dialog name(Activity activity, String title, String subtitle, String hint, String initial, int maxLength,
                       String[] names, boolean allowEmpty, Consumer<String> done) {
        FolderSheet s = new FolderSheet(activity, 500);
        s.header(title, subtitle);

        EditText field = new EditText(activity);
        field.setSingleLine(true);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(maxLength)});
        field.setText(initial);
        field.setSelection(field.getText().length());
        field.setHint(hint);
        field.setTextColor(ShareCodeEntryView.INK_LIGHT);
        field.setHintTextColor(ShareCodeEntryView.INK_CAPTION);
        field.setTextSize(s.sp(18));
        field.setTypeface(s.medium);
        field.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        field.setPadding(s.px(18), 0, s.px(18), 0);
        field.setGravity(Gravity.CENTER_VERTICAL);
        QuickSettingsGlass.input(field);
        s.sheet.addView(field, s.margins(ViewGroup.LayoutParams.MATCH_PARENT, s.px(NAME_FIELD_HEIGHT_DP), 14));

        // Suggestions: a remote can name a folder without the on-screen keyboard.
        LinearLayout chips = new LinearLayout(activity);
        chips.setClipChildren(false);
        if (names.length > 0) s.sheet.addView(chips, s.margins(ViewGroup.LayoutParams.MATCH_PARENT, s.px(SUGGESTION_HEIGHT_DP), 14));
        View firstChip = null;
        for (int index = 0; index < names.length; index++) {
            String name = names[index];
            Button chip = s.pill(name, false, () -> {
                field.setText(name);
                field.setSelection(name.length());
            });
            chip.setTextSize(s.sp(13));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
            if (index > 0) params.setMarginStart(s.px(8));
            chips.addView(chip, params);
            if (firstChip == null) firstChip = chip;
        }

        Button[] buttons = s.actions(R.string.folder_cancel, R.string.folder_done, s.dialog::dismiss, null);
        Button confirm = buttons[1];
        Runnable submit = () -> {
            String value = field.getText().toString().trim();
            try {
                if (!(allowEmpty && value.isEmpty())) DesktopExtras.name(value);
            } catch (IllegalArgumentException invalid) {
                return;
            }
            s.dialog.dismiss();
            done.accept(value);
        };
        confirm.setOnClickListener(v -> submit.run());
        Runnable refresh = () -> confirm.setEnabled(allowEmpty || !field.getText().toString().trim().isEmpty());
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable text) { refresh.run(); }
        });
        field.setOnEditorActionListener((view, action, event) -> {
            boolean enter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN;
            if (action == EditorInfo.IME_ACTION_DONE || enter) {
                submit.run();
                return true;
            }
            return false;
        });
        refresh.run();
        // A new folder starts on the suggestions (no keyboard pops up); a rename starts on Done, or with no
        // suggestions to pick and no name yet, on the field.
        View focus = initial.isEmpty() ? (firstChip != null ? firstChip : field) : confirm;
        s.show(focus);
        return s.dialog;
    }

    /**
     * An open folder: its apps as tiles shaped like Home's (shape and cornerDp from TileStyle), and the way into
     * managing it. hold (null for none) opens an app's menu on Hold OK or Menu, after closing the sheet. tip (null
     * for none) is a one-off suggestion above the apps, which picking runs tipAction; focus still starts on the apps.
     */
    static Dialog grid(Activity activity, String title, String subtitle, List<AppTile> apps, Pick open, Runnable manage,
                       Pick hold, Row tip, Runnable tipAction, int shape, int cornerDp) {
        FolderSheet s = new FolderSheet(activity, 640);
        s.header(title, subtitle);
        View suggestion = null;
        if (tip != null) {
            suggestion = s.row(tip, () -> {
                s.dialog.dismiss();
                if (tipAction != null) tipAction.run();
            });
            s.sheet.addView(suggestion, s.margins(ViewGroup.LayoutParams.MATCH_PARENT, s.px(ROW_DP), 10));
        }
        FolderGrid grid = null;
        if (apps.isEmpty()) {
            TextView empty = s.text(activity.getString(R.string.desktop_folder_empty), 13, ShareCodeEntryView.INK_MUTED, s.regular);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, s.px(28), 0, s.px(28));
            s.sheet.addView(empty, s.margins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 10));
        } else {
            grid = s.new FolderGrid(GRID_COLUMNS, apps.size(), suggestion);
            s.addGrid(grid, apps, open, hold, shape, cornerDp);
        }
        // Nothing to manage (no manage action): no footer then.
        View manageButton = null;
        if (manage != null) {
            LinearLayout footer = new LinearLayout(activity);
            footer.setGravity(Gravity.CENTER);
            footer.setClipChildren(false);
            s.sheet.addView(footer, s.margins(ViewGroup.LayoutParams.MATCH_PARENT, s.px(MANAGE_HEIGHT_DP), 14));
            Button button = s.pill(activity.getString(R.string.folder_manage), false, () -> {
                s.dialog.dismiss();
                manage.run();
            });
            button.setPadding(s.px(22), 0, s.px(22), 0);
            footer.addView(button, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
            manageButton = button;
        }
        if (grid != null && manageButton != null) {
            grid.footer = manageButton;
            // Leanback restores its selected child when the grid receives focus again.
            manageButton.setNextFocusUpId(grid.getId());
        }
        View focus = grid != null ? grid : manageButton != null ? manageButton : suggestion;
        s.show(focus);
        return s.dialog;
    }

    // ---------------------------------------------------------------- parts

    private void addGrid(FolderGrid grid, List<AppTile> apps, Pick open, Pick hold, int shape, int cornerDp) {
        int rowHeight = px(118), gap = px(12), inset = px(6);
        int maxHeight = Math.max(px(120), Math.min(px(330), activity.getResources().getDisplayMetrics().heightPixels - px(250)));
        grid.setHorizontalSpacing(gap);
        FolderTiles adapter = new FolderTiles(apps, open, hold, shape, cornerDp, rowHeight);
        addRecycledGrid(grid, apps.size(), rowHeight, gap, inset, maxHeight, 16, adapter, adapter::close);
    }

    private void addRecycledGrid(FolderGrid grid, int itemCount, int rowHeight, int gap, int inset, int maxHeight,
                                 int topDp, RecyclerView.Adapter<?> adapter, Runnable close) {
        grid.setVerticalSpacing(gap);
        grid.setPadding(inset, inset, inset, inset);
        grid.setClipChildren(false);
        grid.setClipToPadding(false);
        grid.setAdapter(adapter);
        grid.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) { }
            @Override public void onViewDetachedFromWindow(View view) { close.run(); }
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                gridHeight(grid.columns, itemCount, rowHeight, gap, inset, maxHeight));
        params.topMargin = px(topDp) - inset;
        params.leftMargin = params.rightMargin = -inset;
        sheet.addView(grid, params);
    }

    static int gridHeight(int columns, int appCount, int rowHeight, int gap, int inset, int maxHeight) {
        if (appCount == 0) return 0;
        int rows = (appCount - 1) / columns + 1;
        return Math.min(maxHeight, rows * rowHeight + (rows - 1) * gap + 2 * inset);
    }

    static int nextGridRow(int columns, int position, int appCount) {
        int nextRowStart = (position / columns + 1) * columns;
        return nextRowStart >= appCount ? RecyclerView.NO_POSITION : Math.min(position + columns, appCount - 1);
    }

    private final class FolderGrid extends VerticalGridView {
        private final int columns, appCount;
        private final View suggestion;
        private View footer;

        FolderGrid(int columns, int appCount, View suggestion) {
            super(activity);
            this.columns = columns;
            this.appCount = appCount;
            this.suggestion = suggestion;
            setId(View.generateViewId());
            if (suggestion != null) suggestion.setNextFocusDownId(getId());
            setNumColumns(columns);
            setWindowAlignment(GRID_WINDOW_ALIGNMENT);
            setWindowAlignmentOffsetPercent(GRID_ALIGNMENT_PERCENT);
            setItemAlignmentOffsetPercent(GRID_ALIGNMENT_PERCENT);
            setItemAnimator(null);
            setVerticalScrollBarEnabled(false);
        }

        @Override public View focusSearch(View focused, int direction) {
            if (focused == null || focused.getParent() != this) return super.focusSearch(focused, direction);
            int position = getChildAdapterPosition(focused);
            if (position == RecyclerView.NO_POSITION) return super.focusSearch(focused, direction);
            if (direction == View.FOCUS_UP && position < columns) return exitOrStay(focused, suggestion);
            if (direction == View.FOCUS_DOWN) {
                int next = nextGridRow(columns, position, appCount);
                if (next == RecyclerView.NO_POSITION) return exitOrStay(focused, footer);
                // The last row can end before this column. Leanback's pending moves stay in the same column.
                if (next != position + columns) {
                    View tile = getLayoutManager().findViewByPosition(next);
                    if (tile != null) return tile;
                    setSelectedPositionSmooth(next);
                    return focused;
                }
            }
            if (direction == View.FOCUS_LEFT || direction == View.FOCUS_RIGHT) {
                boolean forward = (direction == View.FOCUS_RIGHT) != (getLayoutDirection() == View.LAYOUT_DIRECTION_RTL);
                int next = position + (forward ? 1 : -1);
                if (next < 0 || next >= appCount || next / columns != position / columns) {
                    return exitOrStay(focused, null);
                }
                View tile = getLayoutManager().findViewByPosition(next);
                return tile == null ? focused : tile;
            }
            return super.focusSearch(focused, direction);
        }

        private View exitOrStay(View focused, View target) {
            if (target != null) return target;
            FocusBoundaryMotion.atBoundary();
            return focused;
        }
    }

    private void header(String title, String subtitle) {
        TextView heading = text(title, light ? LIGHT_TITLE_SP : TITLE_SP, ShareCodeEntryView.INK_LIGHT, medium);
        heading.setSingleLine(true);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        CompatApi.letterSpacing(heading, -0.01f);
        sheet.addView(heading);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = text(subtitle, light ? 11.5f : 12, ShareCodeEntryView.INK_MUTED, regular);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            sheet.addView(sub, margins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 4));
        }
    }

    /** A scrollable column with room for focused rows to lift inside the clip. */
    private LinearLayout scrollingColumn(int topMargin, int maxHeight) {
        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setClipChildren(false);
        column.setClipToPadding(false);
        int inset = px(6);
        column.setPadding(inset, inset, inset, inset);
        ScrollView scroll = new ScrollView(activity) {
            @Override protected void onMeasure(int width, int height) {
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST));
            }
        };
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setVerticalFadingEdgeEnabled(true);
        scroll.setFadingEdgeLength(px(20));
        scroll.setClipToPadding(false);
        scroll.setFocusable(false);
        scroll.addView(column);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = topMargin;
        params.leftMargin = params.rightMargin = -inset;
        sheet.addView(scroll, params);
        return column;
    }

    private View row(Row model, Runnable action) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(12), 0, px(14), 0);
        focusable(row, model.destructive, action);
        ColorStateList titleInk = QuickSettingsGlass.ink(model.destructive);
        if (model.icon != null) {
            FrameLayout well = new FrameLayout(activity);
            well.setDuplicateParentStateEnabled(true);
            ImageView icon = new ImageView(activity);
            icon.setDuplicateParentStateEnabled(true);
            icon.setImageDrawable(model.icon.mutate());
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            if (model.glyph) {
                CompatApi.imageTint(icon, model.destructive ? titleInk : new ColorStateList(new int[][]{FOCUSED, IDLE},
                        new int[]{ShareCodeEntryView.INK_DARK, GLYPH_IDLE}));
                well.addView(icon, new FrameLayout.LayoutParams(px(18), px(18), Gravity.CENTER));
            } else {
                well.addView(icon, new FrameLayout.LayoutParams(px(26), px(26), Gravity.CENTER));
            }
            row.addView(well, new LinearLayout.LayoutParams(px(26), px(26)));
        }
        TextView title = text(model.title, light ? LIGHT_ROW_SP : ROW_SP, QuickSettingsGlass.LIGHT, regular);
        title.setDuplicateParentStateEnabled(true);
        title.setTextColor(titleInk);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        if (model.icon != null) titleParams.setMarginStart(px(12));
        row.addView(title, titleParams);
        if (model.detail != null && !model.detail.isEmpty()) {
            TextView detail = text(model.detail, 12, ShareCodeEntryView.INK_MUTED, regular);
            detail.setDuplicateParentStateEnabled(true);
            detail.setTextColor(new ColorStateList(new int[][]{FOCUSED, IDLE}, new int[]{model.destructive ? QuickSettingsGlass.WHITE : 0x99121418, ShareCodeEntryView.INK_MUTED}));
            detail.setSingleLine(true);
            LinearLayout.LayoutParams detailParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            detailParams.setMarginStart(px(12));
            row.addView(detail, detailParams);
        }
        row.setContentDescription(model.detail == null ? model.title : model.title + ", " + model.detail);
        return row;
    }

    private final class ChooseRows extends RecyclerView.Adapter<ChoiceHolder> {
        private final List<AppChoice> choices;
        private final int rowHeight;
        private final int iconSize = px(26);
        private final PageWorker worker = new PageWorker(Executors.newSingleThreadExecutor(
                PageWorker.daemonThreads("folder-choice-icons")));
        private final ListArtworkRequests<Integer, Bitmap> icons = ListArtworkRequests.local(
                new LruCache<Integer, Bitmap>(512 * 1024) {
                    @Override protected int sizeOf(Integer key, Bitmap bitmap) { return bitmap.getByteCount(); }
                }, worker, new Handler(Looper.getMainLooper())::post);

        ChooseRows(List<AppChoice> choices, int rowHeight) {
            this.choices = choices;
            this.rowHeight = rowHeight;
        }

        @NonNull @Override public ChoiceHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ChoiceHolder holder = new ChoiceHolder(iconSize);
            RecyclerView.LayoutParams params = ((RecyclerView) parent).getLayoutManager().generateDefaultLayoutParams();
            params.width = ViewGroup.LayoutParams.MATCH_PARENT;
            params.height = rowHeight;
            holder.itemView.setLayoutParams(params);
            focusable(holder.itemView, false, () -> {
                int position = holder.getBindingAdapterPosition();
                if (position == RecyclerView.NO_POSITION) return;
                AppChoice choice = choices.get(position);
                choice.checked = !choice.checked;
                holder.setChecked(choice.checked);
            });
            return holder;
        }

        @Override public void onBindViewHolder(@NonNull ChoiceHolder holder, int position) {
            AppChoice choice = choices.get(position);
            holder.resetIcon();
            holder.label.setText(choice.title);
            holder.itemView.setContentDescription(choice.title);
            holder.setChecked(choice.checked);
            if (holder.itemView.getWindowToken() != null) requestIcon(holder);
        }

        @Override public void onViewAttachedToWindow(@NonNull ChoiceHolder holder) { requestIcon(holder); }

        @Override public void onViewDetachedFromWindow(@NonNull ChoiceHolder holder) { holder.binding.reset(); }

        @Override public void onViewRecycled(@NonNull ChoiceHolder holder) {
            holder.resetIcon();
            FocusBoundaryMotion.clear(holder.itemView);
            QuickSettingsGlass.lift(holder.itemView, false, false);
        }

        @Override public int getItemCount() { return choices.size(); }

        private void requestIcon(ChoiceHolder holder) {
            int position = holder.getBindingAdapterPosition();
            if (position == RecyclerView.NO_POSITION || holder.icon.getDrawable() != null) return;
            Supplier<Drawable> source = choices.get(position).icon;
            icons.load(position, holder.binding, valid -> {
                Drawable drawable = source.get();
                return valid.current() ? ListArtwork.render(drawable, iconSize, iconSize, false) : null;
            });
        }

        void close() {
            icons.close();
            worker.close();
        }
    }

    private final class ChoiceHolder extends RecyclerView.ViewHolder {
        final TextView label, check;
        final ImageView icon;
        final ListArtworkRequests.Binding<Bitmap> binding;

        ChoiceHolder(int iconSize) {
            super(new LinearLayout(activity));
            LinearLayout row = (LinearLayout) itemView;
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(px(12), 0, px(14), 0);
            icon = new ImageView(activity);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(icon, new LinearLayout.LayoutParams(iconSize, iconSize));
            binding = new ListArtworkRequests.Binding<>(icon::setImageBitmap);

            label = text("", ROW_SP, QuickSettingsGlass.LIGHT, regular);
            label.setDuplicateParentStateEnabled(true);
            label.setTextColor(QuickSettingsGlass.ink(false));
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, -2, 1f);
            titleParams.setMarginStart(px(12));
            row.addView(label, titleParams);

            check = text("", 13, QuickSettingsGlass.WHITE, medium);
            check.setGravity(Gravity.CENTER);
            check.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            GradientDrawable selected = new GradientDrawable();
            selected.setShape(GradientDrawable.OVAL);
            selected.setColor(0xFF69B9F0);
            GradientDrawable empty = new GradientDrawable();
            empty.setShape(GradientDrawable.OVAL);
            empty.setStroke(Math.max(1, px(1.5f)), 0xFF8A919E);
            StateListDrawable discs = new StateListDrawable();
            discs.addState(new int[]{android.R.attr.state_selected}, selected);
            discs.addState(IDLE, empty);
            check.setBackground(discs);
            LinearLayout.LayoutParams checkParams = new LinearLayout.LayoutParams(px(24), px(24));
            checkParams.setMarginStart(px(12));
            row.addView(check, checkParams);
        }

        void setChecked(boolean checked) {
            itemView.setSelected(checked);
            check.setText(checked ? "✓" : "");
        }

        void resetIcon() {
            binding.reset();
            icon.setImageDrawable(null);
        }
    }

    private final class FolderTiles extends RecyclerView.Adapter<TileHolder> {
        private final List<AppTile> apps;
        private final Pick open, hold;
        private final int shape, rowHeight, width, height, iconSize;
        private final float radius;
        private final PageWorker worker = new PageWorker(Executors.newSingleThreadExecutor(
                PageWorker.daemonThreads("folder-artwork")));
        private final ListArtworkRequests<Integer, TileArt> artwork = ListArtworkRequests.local(
                new LruCache<Integer, TileArt>(1024 * 1024) {
                    @Override protected int sizeOf(Integer key, TileArt value) {
                        return value.bitmap == null ? 1 : value.bitmap.getByteCount();
                    }
                }, worker, new Handler(Looper.getMainLooper())::post);

        FolderTiles(List<AppTile> apps, Pick open, Pick hold, int shape, int cornerDp, int rowHeight) {
            this.apps = apps;
            this.open = open;
            this.hold = hold;
            this.shape = shape;
            this.rowHeight = rowHeight;
            height = px(64);
            width = shape == TileStyle.BANNER ? Math.round(height * 16 / 9f) : height;
            iconSize = Math.round(height * (shape == TileStyle.CIRCLE ? 0.58f : 0.66f));
            radius = TileStyle.radiusPx(shape, cornerDp, width, activity.getResources().getDisplayMetrics().density);
        }

        @NonNull @Override public TileHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            TileHolder holder = new TileHolder(width, height, iconSize, radius);
            RecyclerView.LayoutParams params = ((RecyclerView) parent).getLayoutManager().generateDefaultLayoutParams();
            params.width = ViewGroup.LayoutParams.MATCH_PARENT;
            params.height = rowHeight;
            holder.itemView.setLayoutParams(params);
            focusable(holder.itemView, false, () -> pick(holder, open));
            if (hold != null) holdable(holder.itemView, () -> pick(holder, hold));
            return holder;
        }

        @Override public void onBindViewHolder(@NonNull TileHolder holder, int position) {
            holder.resetArt();
            String title = apps.get(position).title;
            holder.label.setText(title);
            holder.itemView.setContentDescription(title);
            if (holder.itemView.getParent() != null) requestArt(holder);
        }

        @Override public void onViewAttachedToWindow(@NonNull TileHolder holder) { requestArt(holder); }

        @Override public void onViewRecycled(@NonNull TileHolder holder) {
            holder.resetArt();
            FocusBoundaryMotion.clear(holder.itemView);
            QuickSettingsGlass.lift(holder.itemView, false, false);
        }

        @Override public int getItemCount() { return apps.size(); }

        private void pick(TileHolder holder, Pick action) {
            int position = holder.getBindingAdapterPosition();
            if (position == RecyclerView.NO_POSITION) return;
            dialog.dismiss();
            action.pick(position);
        }

        private void requestArt(TileHolder holder) {
            int position = holder.getBindingAdapterPosition();
            if (position == RecyclerView.NO_POSITION || holder.face.art != null) return;
            AppArtwork source = apps.get(position).artwork;
            artwork.load(position, holder.binding, valid -> loadArt(source, valid));
        }

        private TileArt loadArt(AppArtwork source, ListArtworkRequests.Validity valid) {
            Drawable icon = shape == TileStyle.BANNER ? null : source.load(false);
            Drawable banner = shape == TileStyle.BANNER ? source.load(true) : IconArt.fullBleed(icon);
            if (!valid.current()) return null;
            if (banner != null) return new TileArt(ListArtwork.render(banner, width, height, true), null);
            if (shape == TileStyle.BANNER) icon = source.load(false);
            if (!valid.current()) return null;
            int[] backdrop = AppAdapter.iconBackdrop(icon);
            return new TileArt(ListArtwork.render(icon, iconSize, iconSize, false), backdrop);
        }

        void close() {
            artwork.close();
            worker.close();
        }
    }

    private final class TileHolder extends RecyclerView.ViewHolder {
        final TextView label;
        final TileFace face;
        final ListArtworkRequests.Binding<TileArt> binding;

        TileHolder(int width, int height, int iconSize, float radius) {
            super(new LinearLayout(activity));
            LinearLayout tile = (LinearLayout) itemView;
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setGravity(Gravity.CENTER);
            tile.setPadding(px(8), px(12), px(8), px(10));
            face = new TileFace(width, height, iconSize, radius);
            tile.addView(face, new LinearLayout.LayoutParams(width, height));
            label = text("", 13, ShareCodeEntryView.INK_LIGHT, medium);
            label.setDuplicateParentStateEnabled(true);
            label.setTextColor(new ColorStateList(new int[][]{FOCUSED, IDLE},
                    new int[]{ShareCodeEntryView.INK_DARK, ShareCodeEntryView.INK_LIGHT}));
            label.setGravity(Gravity.CENTER);
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.END);
            tile.addView(label, margins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 10));
            binding = new ListArtworkRequests.Binding<>(face::showArt);
        }

        void resetArt() {
            binding.reset();
            face.showArt(null);
        }
    }

    private static final class TileArt {
        final Bitmap bitmap;
        /** Null puts a banner or a full-bleed icon edge to edge. */
        final int[] backdrop;

        TileArt(Bitmap bitmap, int[] backdrop) {
            this.bitmap = bitmap;
            this.backdrop = backdrop;
        }
    }

    /** Fixed tile face so async results invalidate only its drawing. */
    private final class TileFace extends View {
        private final GradientDrawable fill = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, TILE_FILL);
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final RectF destination = new RectF();
        private final int width, height, iconSize;
        private TileArt art;

        TileFace(int width, int height, int iconSize, float radius) {
            super(activity);
            this.width = width;
            this.height = height;
            this.iconSize = iconSize;
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            fill.setCornerRadius(radius);
            setBackground(fill);
            CompatApi.roundClip(this, radius);
        }

        void showArt(TileArt value) {
            if (art == value) return;
            art = value;
            fill.setColors(value == null || value.backdrop == null ? TILE_FILL : value.backdrop);
            if (value != null && value.bitmap != null) {
                Bitmap bitmap = value.bitmap;
                float scale = value.backdrop == null
                        ? Math.max((float) width / bitmap.getWidth(), (float) height / bitmap.getHeight())
                        : (float) iconSize / Math.max(bitmap.getWidth(), bitmap.getHeight());
                float left = (width - scale * bitmap.getWidth()) / 2f;
                float top = (height - scale * bitmap.getHeight()) / 2f;
                destination.set(left, top, width - left, height - top);
            }
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (art != null && art.bitmap != null) canvas.drawBitmap(art.bitmap, null, destination, paint);
        }
    }

    /** Cancel and a primary action, right-aligned. */
    private Button[] actions(int secondaryRes, int primaryRes, Runnable secondary, Runnable primary) {
        LinearLayout actions = new LinearLayout(activity);
        actions.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        actions.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        actions.setClipChildren(false);
        sheet.addView(actions, margins(ViewGroup.LayoutParams.MATCH_PARENT, px(ACTION_HEIGHT_DP), 16));
        Button cancel = pill(activity.getString(secondaryRes), false, secondary);
        actions.addView(cancel, new LinearLayout.LayoutParams(px(120), ViewGroup.LayoutParams.MATCH_PARENT));
        Button confirm = pill(activity.getString(primaryRes), true, primary == null ? () -> { } : primary);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(px(140), ViewGroup.LayoutParams.MATCH_PARENT);
        params.setMarginStart(px(12));
        actions.addView(confirm, params);
        cancel.setNextFocusRightId(confirm.getId());
        confirm.setNextFocusLeftId(cancel.getId());
        return new Button[]{cancel, confirm};
    }

    private Button pill(String label, boolean emphasized, Runnable action) {
        Button button = ShareCodeEntryView.button(activity, medium, label, sp(14),
                dimen(R.dimen.glass_control_radius), action);
        button.setBackground(QuickSettingsGlass.control(activity, scale, false, emphasized));
        button.setTextColor(QuickSettingsGlass.ink(false));
        button.setOnFocusChangeListener((view, focused) -> QuickSettingsGlass.lift(view, focused, motion));
        return button;
    }

    private void focusable(View view, boolean destructive, Runnable action) {
        view.setFocusable(true);
        view.setClickable(true);
        CompatApi.disableDefaultFocusHighlight(view);
        view.setBackground(QuickSettingsGlass.control(activity, scale, destructive, false));
        view.setOnClickListener(v -> action.run());
        view.setOnFocusChangeListener((v, focused) -> QuickSettingsGlass.lift(v, focused, motion));
    }

    /** Hold OK (a long click) or Menu runs action, as either opens a tile's menu on Home. */
    private void holdable(View view, Runnable action) {
        view.setLongClickable(true);
        view.setOnLongClickListener(v -> {
            action.run();
            return true;
        });
        view.setOnKeyListener((v, code, event) -> {
            if (code != KeyEvent.KEYCODE_MENU) return false;
            if (event.getAction() == KeyEvent.ACTION_UP) action.run();
            return true;
        });
    }

    private TextView text(String value, float sp, int color, Typeface typeface) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextColor(color);
        view.setTextSize(sp(sp));
        view.setTypeface(typeface);
        view.setIncludeFontPadding(false);
        return view;
    }

    private LinearLayout.LayoutParams margins(int width, int height, int topDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, height);
        params.topMargin = px(topDp);
        return params;
    }

    private float sp(float value) {
        return value * scale;
    }

    private int dimen(@DimenRes int resource) {
        return Math.round(activity.getResources().getDimension(resource) * scale);
    }

    private int px(float dp) {
        return Math.round(dp * unit);
    }
}
