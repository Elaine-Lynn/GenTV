package com.gentv.tv;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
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
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

/**
 * The startup-app picker as a sheet in the control center's smoked glass: Stay on Home, then every launchable app.
 * Focus turns a row white like the control center's tiles; OK saves at once, Back leaves the choice as it was.
 */
final class OpenOnStartDialog {
    static final float TITLE_SP = 17.5f;
    static final int ROW_DP = 52;
    private static final int ROW_GAP_DP = 8;
    private static final int ROW_VERTICAL_PADDING_DP = 8;
    private static final int INK = 0xFFF5F7FA;
    private static final int INK_DARK = 0xFF121418;
    private static final int INK_SOFT = 0x99FFFFFF;
    private static final int INK_FAINT = 0x73FFFFFF;
    private static final int OFF = 0, SECTION = 1, APP = 2;

    private final Activity activity;
    private final float density;
    private final boolean motion;
    private final Typeface medium, regular;
    private final TvDialog dialog;
    private final PackageManager packages;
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
        Config config = Config.load(activity);
        motion = config.animations && !config.reducedMotion;
        medium = UiFont.get(activity, R.string.font_medium);
        regular = UiFont.get(activity, R.string.font_regular);
        packages = activity.getApplicationContext().getPackageManager();
        String current = activity.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE)
                .getString(OpenOnStart.KEY, "");
        PickerItems items = new PickerItems(OpenOnStart.launchableApps(activity), current);

        dialog = new TvDialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout sheet = new LinearLayout(activity);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setClipChildren(false);
        sheet.setClipToPadding(false);
        sheet.setPadding(dp(22), dp(22), dp(22), dp(16));

        sheet.addView(header());

        int available = activity.getResources().getDisplayMetrics().widthPixels - dp(48);
        int width = Math.min(available, dp(440));
        VerticalGridView list = pickerList(items);
        int contentWidth = width - sheet.getPaddingLeft() - sheet.getPaddingRight();
        LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(-1, listHeight(items, contentWidth));
        listParams.topMargin = dp(14);
        listParams.leftMargin = listParams.rightMargin = -dp(4);
        sheet.addView(list, listParams);

        TextView footer = text(activity.getString(R.string.open_on_start_remote_hint), 11.5f, INK_FAINT, regular);
        footer.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams footerParams = new LinearLayout.LayoutParams(-1, -2);
        footerParams.topMargin = dp(12);
        sheet.addView(footer, footerParams);

        dialog.setGlassContent(sheet);
        DialogMotion.configure(dialog, width, ViewGroup.LayoutParams.WRAP_CONTENT, .42f);
        dialog.setOnShowListener(d -> list.requestFocus());
    }

    static final class Choice {
        final String pkg, label;
        final boolean chosen;

        Choice(String pkg, String label, boolean chosen) {
            this.pkg = pkg;
            this.label = label;
            this.chosen = chosen;
        }
    }

    static final class PickerItems {
        final List<Choice> apps = new ArrayList<>();
        final Choice off;
        final int initialPosition;

        PickerItems(Map<String, String> packages, String current) {
            off = new Choice("", "", "".equals(current));
            int position = OFF;
            for (Map.Entry<String, String> app : packages.entrySet()) {
                boolean chosen = app.getKey().equals(current);
                if (chosen) position = APP + apps.size();
                apps.add(new Choice(app.getKey(), app.getValue(), chosen));
            }
            initialPosition = position;
        }

        int count() { return APP + apps.size(); }

        Choice choiceAt(int position) { return position == OFF ? off : apps.get(position - APP); }

        boolean atBoundary(int position, int key) {
            if (position < 0 || position >= count() || position == SECTION) return false;
            if (key == KeyEvent.KEYCODE_DPAD_UP) return position == OFF;
            if (key == KeyEvent.KEYCODE_DPAD_DOWN) return apps.isEmpty() || position == count() - 1;
            return key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT;
        }
    }

    private VerticalGridView pickerList(PickerItems items) {
        VerticalGridView list = new VerticalGridView(activity) {
            @Override protected void onDetachedFromWindow() {
                super.onDetachedFromWindow();
                // DialogSlot owns the dismiss listener. The image worker belongs to this attached list.
                icons.close();
                iconWorker.close();
            }

            @Override protected void dispatchDraw(Canvas canvas) {
                int saved = canvas.save();
                canvas.clipRect(-getWidth(), 0, getWidth() * 2, getHeight());
                super.dispatchDraw(canvas);
                canvas.restoreToCount(saved);
            }
        };
        list.setNumColumns(1);
        list.setItemAnimator(null);
        list.setVerticalScrollBarEnabled(false);
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        list.setClipChildren(false);
        list.setClipToPadding(false);
        list.setPadding(dp(4), dp(6), dp(4), dp(6));
        list.setWindowAlignment(BaseGridView.WINDOW_ALIGN_BOTH_EDGE);
        list.setWindowAlignmentOffsetPercent(50f);
        list.setItemAlignmentOffsetPercent(50f);
        list.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override public void getItemOffsets(@NonNull android.graphics.Rect out, @NonNull View view,
                                                 @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
                out.top = parent.getChildViewHolder(view).getItemViewType() == APP ? dp(ROW_GAP_DP) : 0;
            }
        });
        list.setAdapter(new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @Override public int getItemViewType(int position) { return Math.min(position, APP); }

            @NonNull @Override public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
                RecyclerView.ViewHolder holder = type == SECTION
                        ? new RecyclerView.ViewHolder(section(items.apps.size())) { }
                        : new Row(type == OFF);
                RecyclerView.LayoutParams params = list.getLayoutManager().generateDefaultLayoutParams();
                params.width = ViewGroup.LayoutParams.MATCH_PARENT;
                params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                holder.itemView.setLayoutParams(params);
                return holder;
            }

            @Override public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
                if (holder instanceof Row) ((Row) holder).bind(items.choiceAt(position));
            }

            @Override public void onViewAttachedToWindow(@NonNull RecyclerView.ViewHolder holder) {
                if (holder instanceof Row) ((Row) holder).requestIcon();
            }

            @Override public void onViewDetachedFromWindow(@NonNull RecyclerView.ViewHolder holder) {
                if (holder instanceof Row) ((Row) holder).binding.reset();
            }

            @Override public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
                if (holder instanceof Row) ((Row) holder).reset();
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
            return items.atBoundary(position, event.getKeyCode()) && FocusBoundaryMotion.atBoundary();
        });
        list.setSelectedPosition(items.initialPosition);
        return list;
    }

    private TextView section(int count) {
        TextView section = text(activity.getString(R.string.open_on_start_apps, count), 11.5f, INK_FAINT, medium);
        if (Build.VERSION.SDK_INT >= 21) section.setLetterSpacing(.06f);
        section.setFocusable(false);
        section.setPadding(dp(4), dp(18), 0, dp(2));
        return section;
    }

    private int listHeight(PickerItems items, int contentWidth) {
        int max = Math.round(activity.getResources().getDisplayMetrics().heightPixels * .58f);
        TextView heading = section(items.apps.size());
        heading.measure(View.MeasureSpec.makeMeasureSpec(Math.max(1, contentWidth),
                View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED);
        int label = lineHeight(14.5f, medium), note = lineHeight(11.5f, regular);
        int verticalPadding = 2 * dp(ROW_VERTICAL_PADDING_DP);
        int plain = Math.max(dp(ROW_DP), Math.max(dp(32), label) + verticalPadding);
        int withNote = Math.max(dp(ROW_DP), Math.max(dp(32), label + note) + verticalPadding);
        int height = 2 * dp(6) + heading.getMeasuredHeight() + withNote + items.apps.size() * (plain + dp(ROW_GAP_DP));
        if (items.initialPosition != OFF) height += withNote - plain;
        return Math.min(max, height);
    }

    private int lineHeight(float sp, Typeface face) {
        Paint paint = new Paint();
        paint.setTypeface(face);
        paint.setTextSize(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, sp,
                activity.getResources().getDisplayMetrics()));
        Paint.FontMetricsInt metrics = paint.getFontMetricsInt();
        return metrics.bottom - metrics.top;
    }

    private View header() {
        LinearLayout words = new LinearLayout(activity);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(text(activity.getString(R.string.open_on_start_title), TITLE_SP, QuickSettingsGlass.WHITE, medium));
        TextView hint = text(activity.getString(R.string.open_on_start_hint), 12.5f, INK_SOFT, regular);
        LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(-1, -2);
        hintParams.topMargin = dp(2);
        words.addView(hint, hintParams);
        return words;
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

        Row(boolean off) {
            super(new LinearLayout(activity));
            row = (LinearLayout) itemView;
            this.off = off;
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(ROW_DP));
            row.setPadding(dp(10), dp(ROW_VERTICAL_PADDING_DP), dp(14), dp(ROW_VERTICAL_PADDING_DP));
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
            row.addView(icon, new LinearLayout.LayoutParams(dp(32), dp(32)));

            LinearLayout words = new LinearLayout(activity);
            words.setOrientation(LinearLayout.VERTICAL);
            name = text("", 14.5f, INK, medium);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            words.addView(name);
            subtitle = text("", 11.5f, INK_SOFT, regular);
            subtitle.setSingleLine(true);
            words.addView(subtitle);
            LinearLayout.LayoutParams wordsParams = new LinearLayout.LayoutParams(0, -2, 1f);
            wordsParams.leftMargin = dp(12);
            wordsParams.rightMargin = dp(10);
            row.addView(words, wordsParams);

            mark = new QuickSettingsGlass.SelectionMark(activity);
            row.addView(mark, new LinearLayout.LayoutParams(dp(20), dp(20)));
            row.setOnFocusChangeListener((v, focused) -> paintFocus(focused));
            row.setOnClickListener(v -> {
                if (choice != null) choose(choice.pkg, choice.label);
            });
        }

        void bind(Choice item) {
            if (choice == item) return;
            choice = item;
            name.setText(off ? activity.getString(R.string.open_on_start_off_row) : item.label);
            subtitle.setVisibility(off || item.chosen ? View.VISIBLE : View.GONE);
            subtitle.setText(off ? R.string.open_on_start_off_sub : R.string.open_on_start_current);
            mark.setOn(item.chosen);
            row.setBackground(item.chosen ? checkedFill : plainFill);
            if (off) return;
            binding.reset();
            iconReady = false;
            icon.setImageDrawable(null);
            if (row.getWindowToken() != null) requestIcon();
        }

        void requestIcon() {
            if (off || iconReady || choice == null) return;
            int size = dp(32);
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
            subtitle.setTextColor(focused ? 0x99121418 : INK_SOFT);
            if (off) CompatApi.imageTint(icon, ColorStateList.valueOf(focused ? INK_DARK : INK));
            mark.setInverted(focused);
            if (focused && row.getWindowToken() != null) requestIcon();
            QuickSettingsGlass.lift(row, focused, motion);
        }
    }

    private void choose(String pkg, String label) {
        if (!OpenOnStart.save(activity, pkg)) {
            Toast.makeText(activity, R.string.open_on_start_save_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(activity, pkg.isEmpty() ? activity.getString(R.string.open_on_start_removed_generic)
                : activity.getString(R.string.open_on_start_saved, label), Toast.LENGTH_SHORT).show();
        dialog.dismiss();
    }

    // ---- small parts -----------------------------------------------------------------------------------------

    private TextView text(String value, float sp, int color, Typeface face) {
        TextView t = new TextView(activity);
        t.setText(value);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(face);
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
