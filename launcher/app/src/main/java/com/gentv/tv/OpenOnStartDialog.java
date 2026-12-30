package com.gentv.tv;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.collection.LruCache;
import androidx.leanback.widget.BaseGridView;
import androidx.leanback.widget.VerticalGridView;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

/**
 * The startup-app picker: a fixed Home choice above two scrolling columns of launchable apps.
 * Focus turns a row white like the control center's tiles. OK saves at once and Back closes the picker.
 */
final class OpenOnStartDialog {
    static final float TITLE_SP = 21f;
    static final int WIDTH_DP = 615;
    static final int COLUMNS = 2;
    static final int ROW_DP = 40;
    private static final int ROW_GAP_DP = 7;
    private static final int COLUMN_GAP_DP = 10;
    private static final int HOME_ROW_DP = 54;
    private static final int VISIBLE_ROWS = 5;
    private static final int INK = 0xFFF5F7FA;
    private static final int INK_DARK = 0xFF121418;
    private static final int INK_SOFT = 0x99FFFFFF;
    private static final int INK_FAINT = 0x73FFFFFF;
    private static final Object SELECTION_PAYLOAD = new Object();

    private final Activity activity;
    private final float density;
    private final boolean motion;
    private final Typeface medium, regular;
    private final TvDialog dialog;
    private final PackageManager packages;
    private final Row home;
    private final VerticalGridView list;
    private PickerItems items;
    private TextView statusLabel, sectionCount;
    private View statusCapsule;
    private Runnable stopCatalog;
    private boolean needsInitialFocus;
    private final PageWorker iconWorker = new PageWorker(Executors.newSingleThreadExecutor(
            PageWorker.daemonThreads("open-on-start-icons")));
    private final ListArtworkRequests<String, Bitmap> icons = ListArtworkRequests.local(
            new LruCache<String, Bitmap>(512 * 1024) {
                @Override protected int sizeOf(String key, Bitmap bitmap) { return bitmap.getByteCount(); }
            }, iconWorker, new Handler(Looper.getMainLooper())::post);

    static Dialog create(Activity activity) {
        return new OpenOnStartDialog(activity).dialog;
    }

    private OpenOnStartDialog(Activity activity) {
        this.activity = activity;
        density = activity.getResources().getDisplayMetrics().density;
        motion = QuickSettingsGlass.motion(activity);
        medium = UiFont.get(activity, R.string.font_medium);
        regular = UiFont.get(activity, R.string.font_regular);
        packages = activity.getApplicationContext().getPackageManager();
        String current = activity.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE)
                .getString(OpenOnStart.KEY, "");
        LaunchableAppCatalog catalog = LaunchableAppCatalog.get(activity);
        Map<String, String> cached = catalog.cached(activity);
        items = new PickerItems(cached, current);

        dialog = new TvDialog(activity, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen, false) {
            @Override protected void onStop() {
                if (stopCatalog != null) stopCatalog.run();
                stopCatalog = null;
                super.onStop();
            }
        };
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout sheet = new LinearLayout(activity);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setClipChildren(false);
        sheet.setClipToPadding(false);
        sheet.setPadding(dp(22), dp(22), dp(22), dp(22));
        sheet.addView(header(status(items)));

        home = new Row(true, dp(HOME_ROW_DP), 0);
        home.bind(new Choice("", ""), items.isHomeSelected());
        // Until the catalog validates a saved package, show only the sheet and its safe Back/Home route.
        needsInitialFocus = items.isPending();
        if (needsInitialFocus) statusCapsule.setVisibility(View.INVISIBLE);
        LinearLayout.LayoutParams homeParams = new LinearLayout.LayoutParams(-1, -2);
        homeParams.topMargin = dp(16);
        sheet.addView(home.itemView, homeParams);
        LinearLayout.LayoutParams sectionParams = new LinearLayout.LayoutParams(-1, -2);
        sectionParams.topMargin = dp(14);
        sheet.addView(section(items.count()), sectionParams);

        int width = CompactSettingsSheet.windowWidth(activity.getResources().getDisplayMetrics().widthPixels, dp(WIDTH_DP), dp(48));
        int contentWidth = width - sheet.getPaddingLeft() - sheet.getPaddingRight();
        int rowHeight = Math.max(dp(ROW_DP), 2 * text("", 14, INK, medium).getLineHeight() + dp(8));
        int columnWidth = Math.max(1, (contentWidth - dp(COLUMN_GAP_DP)) / COLUMNS);
        list = pickerList(home.itemView, rowHeight, columnWidth);
        int viewport = Math.round(activity.getResources().getDisplayMetrics().heightPixels * .48f);
        LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(-1, listHeight(rowHeight, viewport));
        listParams.leftMargin = listParams.rightMargin = -dp(4);
        if (items.count() == 0) list.setVisibility(View.GONE);
        sheet.addView(list, listParams);
        home.itemView.setOnKeyListener((view, key, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN || event.isCanceled() || !event.hasNoModifiers()) return false;
            if (key == KeyEvent.KEYCODE_DPAD_DOWN && items.count() > 0) return list.requestFocus();
            return (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN
                    || key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT)
                    && FocusBoundaryMotion.atBoundary();
        });

        TextView footer = text(activity.getString(R.string.child_lock_remote_hint), 11.5f, INK_FAINT, regular);
        footer.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams footerParams = new LinearLayout.LayoutParams(-1, -2);
        footerParams.topMargin = dp(12);
        sheet.addView(footer, footerParams);

        dialog.setFullscreenPanel(sheet, width, ViewGroup.LayoutParams.WRAP_CONTENT);
        dialog.setOnShowListener(d -> {
            if (!dialog.isShowing()) return;
            if (items.selectedPosition < 0 || !list.requestFocusFromTouch()) home.itemView.requestFocusFromTouch();
            stopCatalog = catalog.observe(activity, apps -> {
                if (!dialog.isShowing() || activity.isFinishing() || activity.isDestroyed()) return;
                if (apps == null) {
                    // A failed query says nothing about whether the saved startup app still exists.
                    Toast.makeText(activity, R.string.cloud_failed, Toast.LENGTH_SHORT).show();
                    return;
                }
                if (apps == items.catalog) return;
                int priorPosition = list.getSelectedPosition();
                boolean listFocused = list.hasFocus();
                String focusedPackage = listFocused && priorPosition >= 0 && priorPosition < items.count()
                        ? items.apps.get(priorPosition).pkg : null;
                items = new PickerItems(apps, items.selectedPackage);
                refreshSelection();
                sectionCount.setText(activity.getString(R.string.open_on_start_apps, items.count()));
                listParams.height = listHeight(rowHeight, viewport);
                list.setLayoutParams(listParams);
                list.setVisibility(items.count() == 0 ? View.GONE : View.VISIBLE);
                list.getAdapter().notifyDataSetChanged();
                int next = focusedPackage == null ? items.selectedPosition : items.positionOf(focusedPackage);
                if (items.count() > 0) list.setSelectedPosition(Math.max(0, next));
                if (items.count() == 0 || listFocused && next < 0) home.itemView.requestFocus();
                else if (needsInitialFocus && focusedPackage == null && next >= 0) list.requestFocusFromTouch();
                needsInitialFocus = false;
            });
        });
    }

    private int listHeight(int rowHeight, int viewport) {
        int visible = Math.min(VISIBLE_ROWS, (items.count() + COLUMNS - 1) / COLUMNS);
        return Math.min(viewport, visible * rowHeight + Math.max(0, visible - 1) * dp(ROW_GAP_DP) + 2 * dp(6));
    }

    private String status(PickerItems items) {
        String label = items.currentLabel();
        return label == null ? activity.getString(R.string.open_on_start_off_row) : label;
    }

    private void refreshSelection() {
        statusLabel.setText(status(items));
        statusCapsule.setVisibility(View.VISIBLE);
        home.paintSelection(items.isHomeSelected());
    }

    static final class Choice {
        final String pkg, label;
        Choice(String pkg, String label) {
            this.pkg = pkg;
            this.label = label;
        }
    }

    static final class PickerItems {
        final List<Choice> apps = new ArrayList<>();
        final Map<String, String> catalog;
        String selectedPackage;
        int selectedPosition;

        PickerItems(Map<String, String> packages, String current) {
            catalog = packages;
            Map<String, String> known = packages == null ? Collections.emptyMap() : packages;
            for (Map.Entry<String, String> app : known.entrySet()) {
                apps.add(new Choice(app.getKey(), app.getValue()));
            }
            select(current);
        }

        int count() { return apps.size(); }

        void select(String pkg) {
            selectedPackage = pkg;
            selectedPosition = positionOf(pkg);
        }

        boolean isPending() { return catalog == null && selectedPackage != null && !selectedPackage.isEmpty(); }

        boolean isHomeSelected() { return !isPending() && selectedPosition == RecyclerView.NO_POSITION; }

        String currentLabel() { return selectedPosition < 0 ? null : apps.get(selectedPosition).label; }

        int positionOf(String pkg) {
            for (int i = 0; i < apps.size(); i++) if (apps.get(i).pkg.equals(pkg)) return i;
            return RecyclerView.NO_POSITION;
        }

        boolean atBoundary(int position, int key, boolean rtl) {
            if (position < 0 || position >= count()) return false;
            if (key == KeyEvent.KEYCODE_DPAD_DOWN) return position + COLUMNS >= count();
            if (key == (rtl ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT)) return position % COLUMNS == 0;
            if (key == (rtl ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT)) {
                return position % COLUMNS == COLUMNS - 1 || position + 1 == count();
            }
            return false;
        }
    }

    private VerticalGridView pickerList(View home, int rowHeight, int columnWidth) {
        VerticalGridView list = new FocusVerticalGrid(activity) {
            @Override protected void onDetachedFromWindow() {
                super.onDetachedFromWindow();
                // DialogSlot owns the dismiss listener. The image worker belongs to this attached list.
                icons.close();
                iconWorker.close();
            }
        };
        list.setNumColumns(COLUMNS);
        list.setColumnWidth(columnWidth);
        list.setHorizontalSpacing(dp(COLUMN_GAP_DP));
        list.setVerticalSpacing(dp(ROW_GAP_DP));
        list.setItemAnimator(null);
        list.setVerticalScrollBarEnabled(false);
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        list.setPadding(dp(4), dp(6), dp(4), dp(6));
        list.setWindowAlignment(BaseGridView.WINDOW_ALIGN_BOTH_EDGE);
        list.setWindowAlignmentOffsetPercent(50f);
        list.setItemAlignmentOffsetPercent(50f);
        list.setAdapter(new RecyclerView.Adapter<Row>() {
            @NonNull @Override public Row onCreateViewHolder(@NonNull ViewGroup parent, int type) {
                // Leanback creates its own layout params when it attaches the row.
                return new Row(false, rowHeight, columnWidth);
            }

            @Override public void onBindViewHolder(@NonNull Row holder, int position) {
                holder.bind(items.apps.get(position), position == items.selectedPosition);
            }

            @Override public void onBindViewHolder(@NonNull Row holder, int position, @NonNull List<Object> payloads) {
                if (payloads.contains(SELECTION_PAYLOAD)) holder.paintSelection(position == items.selectedPosition);
                else onBindViewHolder(holder, position);
            }

            @Override public void onViewAttachedToWindow(@NonNull Row holder) {
                holder.requestIcon();
            }

            @Override public void onViewDetachedFromWindow(@NonNull Row holder) {
                holder.binding.reset();
            }

            @Override public void onViewRecycled(@NonNull Row holder) {
                holder.reset();
            }

            @Override public int getItemCount() { return items.count(); }
        });
        list.setOnKeyInterceptListener(event -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN || event.isCanceled() || !event.hasNoModifiers()) {
                return false;
            }
            View focused = list.findFocus();
            View item = focused == null ? null : list.findContainingItemView(focused);
            if (item == null) return false;
            int position = list.getChildAdapterPosition(item);
            if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP && position >= 0 && position < COLUMNS) {
                return home.requestFocus();
            }
            return items.atBoundary(position, event.getKeyCode(), list.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL)
                    && FocusBoundaryMotion.atBoundary();
        });
        if (items.count() > 0) list.setSelectedPosition(Math.max(0, items.selectedPosition));
        return list;
    }

    private View section(int count) {
        LinearLayout section = new LinearLayout(activity);
        section.setGravity(Gravity.CENTER_VERTICAL);
        section.setFocusable(false);
        section.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        sectionCount = text(activity.getString(R.string.open_on_start_apps, count), 11.5f, INK_FAINT, medium);
        section.addView(sectionCount);
        View divider = new View(activity);
        divider.setBackgroundColor(0x28FFFFFF);
        divider.setFocusable(false);
        divider.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams rule = new LinearLayout.LayoutParams(0, 1, 1f);
        rule.setMarginStart(dp(9));
        section.addView(divider, rule);
        return section;
    }

    private View header(String current) {
        LinearLayout header = new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout words = new LinearLayout(activity);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(text(activity.getString(R.string.open_on_start_title), TITLE_SP, QuickSettingsGlass.WHITE, medium));
        TextView hint = text(activity.getString(R.string.open_on_start_hint), 12.5f, INK_SOFT, regular);
        LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(-1, -2);
        hintParams.topMargin = dp(2);
        words.addView(hint, hintParams);
        header.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
        CompactSettingsSheet.Tone green = CompactSettingsSheet.Tone.GREEN;
        LinearLayout status = new LinearLayout(activity);
        statusCapsule = status;
        status.setGravity(Gravity.CENTER_VERTICAL);
        status.setPadding(dp(9), dp(5), dp(9), dp(5));
        status.setBackground(shape(99, green.fill, green.border));
        View dot = new View(activity);
        dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        dot.setBackground(shape(3, green.dot, 0));
        status.addView(dot, new LinearLayout.LayoutParams(dp(5), dp(5)));
        statusLabel = text(current, 11, green.ink, medium);
        statusLabel.setMaxWidth(dp(190));
        statusLabel.setMaxLines(1);
        statusLabel.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(-2, -2);
        labelParams.setMarginStart(dp(6));
        status.addView(statusLabel, labelParams);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-2, -2);
        statusParams.setMarginStart(dp(12));
        header.addView(status, statusParams);
        return header;
    }

    // ---- rows: a white pill on focus, a quiet glass pill otherwise --------------------------------------------

    private final class Row extends RecyclerView.ViewHolder {
        private final LinearLayout row;
        private final boolean off;
        private final ImageView icon;
        private final TextView name, subtitle;
        private final QuickSettingsGlass.SelectionMark mark;
        private final StateListDrawable checkedFill = QuickSettingsGlass.control(activity, false, true);
        private final StateListDrawable plainFill = QuickSettingsGlass.control(activity, false, false);
        private final ListArtworkRequests.Binding<Bitmap> binding;
        private Choice choice;
        private boolean iconReady;

        Row(boolean off, int height, int minimumWidth) {
            super(new LinearLayout(activity));
            row = (LinearLayout) itemView;
            this.off = off;
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(height);
            row.setMinimumWidth(minimumWidth);
            row.setPadding(dp(10), dp(4), dp(12), dp(4));
            row.setFocusable(true);
            row.setClickable(true);
            CompatApi.disableDefaultFocusHighlight(row);
            row.setBackground(plainFill);

            icon = new ImageView(activity);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            CompatApi.roundClip(icon, 8 * density);
            if (off) {
                icon.setImageResource(R.drawable.ic_qs_home);
                icon.setPadding(dp(7), dp(7), dp(7), dp(7));
                StateListDrawable badge = new StateListDrawable();
                badge.addState(new int[]{android.R.attr.state_focused}, shape(10, 0x14000000, 0));
                badge.addState(new int[0], shape(10, 0x1AFFFFFF, 0));
                icon.setDuplicateParentStateEnabled(true);
                icon.setBackground(badge);
                CompatApi.imageTint(icon, ColorStateList.valueOf(INK));
            }
            binding = new ListArtworkRequests.Binding<>(bitmap -> {
                iconReady = true;
                icon.setImageBitmap(bitmap);
            });
            int iconDp = off ? 28 : 26;
            row.addView(icon, new LinearLayout.LayoutParams(dp(iconDp), dp(iconDp)));

            LinearLayout words = new LinearLayout(activity);
            words.setOrientation(LinearLayout.VERTICAL);
            name = text("", 14, INK, medium);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            words.addView(name);
            subtitle = off ? text(activity.getString(R.string.open_on_start_off_sub), 11.5f, INK_SOFT, regular) : null;
            if (subtitle != null) words.addView(subtitle);
            LinearLayout.LayoutParams wordsParams = new LinearLayout.LayoutParams(0, -2, 1f);
            wordsParams.setMarginStart(dp(9));
            row.addView(words, wordsParams);

            mark = new QuickSettingsGlass.SelectionMark(activity, true);
            mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams markParams = new LinearLayout.LayoutParams(dp(15), dp(15));
            markParams.setMarginStart(dp(8));
            row.addView(mark, markParams);
            row.setOnFocusChangeListener((v, focused) -> paintFocus(focused));
            row.setOnClickListener(v -> {
                if (choice == null) return;
                if (!v.isFocused()) v.requestFocusFromTouch();
                choose(choice);
            });
        }

        void bind(Choice item, boolean chosen) {
            paintSelection(chosen);
            if (choice == item) return;
            choice = item;
            name.setText(off ? activity.getString(R.string.open_on_start_off_row) : item.label);
            if (off) return;
            binding.reset();
            iconReady = false;
            icon.setImageDrawable(null);
            if (row.getWindowToken() != null) requestIcon();
        }

        void paintSelection(boolean chosen) {
            mark.setOn(chosen);
            mark.setVisibility(chosen ? View.VISIBLE : View.GONE);
            row.setSelected(chosen);
            row.setBackground(chosen ? checkedFill : plainFill);
        }

        void requestIcon() {
            if (off || iconReady || choice == null) return;
            int size = dp(26);
            String pkg = choice.pkg;
            PackageManager pm = packages;
            icons.load(pkg, binding, valid -> {
                Drawable drawable = pm.getApplicationIcon(pkg);
                return valid.current() ? ListArtwork.render(drawable, size, size, false) : null;
            });
        }

        void reset() {
            choice = null;
            binding.reset();
            row.animate().cancel();
            row.setScaleX(1f);
            row.setScaleY(1f);
            FocusBoundaryMotion.clear(row);
        }

        private void paintFocus(boolean focused) {
            name.setTextColor(focused ? INK_DARK : INK);
            if (subtitle != null) subtitle.setTextColor(focused ? 0x99121418 : INK_SOFT);
            if (off) CompatApi.imageTint(icon, ColorStateList.valueOf(focused ? INK_DARK : INK));
            mark.setInverted(focused);
            if (focused && row.getWindowToken() != null) requestIcon();
            QuickSettingsGlass.lift(row, focused, motion);
        }
    }

    private void choose(Choice choice) {
        if (!OpenOnStart.save(activity, choice.pkg)) {
            Toast.makeText(activity, R.string.open_on_start_save_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        needsInitialFocus = false;
        int previousPosition = items.selectedPosition;
        items.select(choice.pkg);
        refreshSelection();
        if (previousPosition != items.selectedPosition) {
            RecyclerView.Adapter<?> adapter = list.getAdapter();
            if (previousPosition >= 0) adapter.notifyItemChanged(previousPosition, SELECTION_PAYLOAD);
            if (items.selectedPosition >= 0) adapter.notifyItemChanged(items.selectedPosition, SELECTION_PAYLOAD);
        }
        Toast.makeText(activity, choice.pkg.isEmpty() ? activity.getString(R.string.open_on_start_removed_generic)
                : activity.getString(R.string.open_on_start_saved, choice.label), Toast.LENGTH_SHORT).show();
    }

    // ---- small parts -----------------------------------------------------------------------------------------

    private TextView text(String value, float sp, int color, Typeface face) {
        TextView t = new TextView(activity);
        t.setText(value);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(face);
        t.setIncludeFontPadding(false);
        return t;
    }

    private GradientDrawable shape(int radiusDp, int fill, int border) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radiusDp * density);
        if (border != 0) d.setStroke(Math.max(1, dp(1)), border);
        return d;
    }

    private int dp(float v) {
        return Math.round(v * density);
    }

}
