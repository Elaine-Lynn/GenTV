package com.gentv.tv;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.dynamicanimation.animation.FloatPropertyCompat;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;
import androidx.leanback.widget.HorizontalGridView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** On-demand installed-app picker with a glass shelf and an anchored action menu. */
final class AppLibraryDialog {
    static final int CATALOG_HEIGHT_DP = 280;
    private static final int PICKER_HEIGHT_DP = 248;
    private static final int PICKER_FADE_DP = 28;
    /**
     * The catalogue, the labels and the icons load here, off the UI thread: each label and icon opens the app's
     * resources, and on a TCL G09 that froze Home for 60-140 ms (2 to 4 janky frames) every time the library opened.
     */
    private static final ExecutorService LOADER = Executors.newSingleThreadExecutor();
    /** Labels kept between openings (LOADER thread only), until the app is updated. */
    private static final Map<String, Known> KNOWN = new HashMap<>();

    private static final class Known {
        final long updated;
        final String label;

        Known(long updated, String label) {
            this.updated = updated;
            this.label = label;
        }
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    /** Icons loaded for this opening, dropped with it. */
    private final Map<String, Drawable> icons = new HashMap<>();
    private final Set<String> iconsLoading = new HashSet<>();
    private final Runnable dismissed;
    private boolean closed;
    /** Only the latest load fills the catalogue and reveals a pending opening. */
    private final LibraryLoads loads = new LibraryLoads();
    private final Activity activity;
    /** Settings computes Home membership from saved layout even when Home's activity is stopped. */
    private final Config settingsConfig;
    private Set<String> settingsHomePackages = Collections.emptySet();
    private final Predicate<String> onHome; // Home supplies AppAdapter's package set.
    private final Runnable changed;
    private final LinearLayout panel;
    private final boolean reducedMotion;
    private final boolean selectionMode;
    /** library_ok_opens without app_library_selection: OK opens every app, Add to Home is in the hold menu. */
    private final boolean okOpens;
    private final boolean animations;
    private final boolean rtl;
    /** Picker mode ("Replace with another app"): OK hands the chosen app here; null in the library itself. */
    private final Consumer<ResolveInfo> pick;
    /** Picker mode: the package being replaced, which is not offered. */
    private final String except;
    private TextView instructions;
    private int totalApps;
    /** Launchable apps found by the last load, on Home or not: tells "all on Home" from "none found". */
    private int installedApps;
    private final TvDialog dialog;
    private final float density;
    private List<ResolveInfo> apps = new ArrayList<>();
    private String selectedPackage;
    private int selectedPosition;
    private int selectedOffset;
    private final Map<String, Long> installTimes = new HashMap<>();
    private final Map<String, String> labels = new HashMap<>();
    /** A card cannot save again until the catalogue reflects its committed change. */
    private final Set<String> pendingHomeChanges = new HashSet<>();
    private boolean waitingForHome;
    private long catalogTime;
    private PopupWindow actionPopup;
    private RecyclerView catalog;
    private FrameLayout shelf;
    private View highlight;
    private SpringAnimation spring;
    private float scrollOffset;
    private boolean highlightShown;
    private final int catalogWidth;
    private boolean watchingPackages;
    private final BroadcastReceiver packageChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (!Intent.ACTION_PACKAGE_REMOVED.equals(intent.getAction())
                    || !intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) refresh();
        }
    };

    private void stopHighlight() {
        if (spring != null) spring.cancel();
        if (highlight != null) FocusBoundaryMotion.clear(highlight);
        if (catalog != null) catalog.stopScroll();
        catalog = null;
        highlightShown = false;
    }

    private void highlight(View card, boolean animate) {
        if (highlight == null || !CompatApi.isDescendantOf(shelf, card)) return;
        Rect rect = new Rect(0, 0, card.getWidth(), card.getHeight());
        shelf.offsetDescendantRectToMyCoords(card, rect);
        ViewGroup.LayoutParams lp = highlight.getLayoutParams();
        lp.width = rect.width() + dp(12);
        lp.height = rect.height() + dp(12);
        highlight.setLayoutParams(lp);
        FocusBoundaryMotion.setBaseY(highlight, rect.top - dp(6));
        float x = rect.left - dp(6) + scrollOffset;
        if (!highlightShown || !animate || !animations) {
            spring.cancel();
            FocusBoundaryMotion.setBaseX(highlight, x - scrollOffset);
        } else spring.animateToFinalPosition(x);
        highlightShown = true;
        highlight.setAlpha(1f);
    }

    private GradientDrawable surface(int color, float radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(radius);
        bg.setStroke(dp(1), 0x18FFFFFF);
        return bg;
    }

    AppLibraryDialog(Activity activity, boolean animations, boolean reducedMotion, boolean selectionMode, boolean okOpens, Predicate<String> onHome, Runnable changed, Runnable dismissed) {
        this(activity, animations, reducedMotion, selectionMode, okOpens, onHome, changed, dismissed, null, null, null);
    }

    static AppLibraryDialog fromSettings(Activity activity, Config config, boolean animations, boolean reducedMotion,
                                         Runnable dismissed) {
        // LibraryApps.save already advances the desktop revision that Home checks on resume.
        return new AppLibraryDialog(activity, animations, reducedMotion, config.appLibrarySelection, config.libraryOkOpens,
                null, () -> { }, dismissed, null, null, config);
    }

    /**
     * A picker over every launchable app but except, on Home or not: OK closes it and hands the app to pick. Nothing
     * is added to or taken off Home here; the caller does that for the app it is given.
     */
    static AppLibraryDialog picker(Activity activity, boolean animations, boolean reducedMotion, Predicate<String> onHome,
                                   String except, Consumer<ResolveInfo> pick, Runnable dismissed) {
        return new AppLibraryDialog(activity, animations, reducedMotion, false, false, onHome, () -> { }, dismissed, except, pick, null);
    }

    private AppLibraryDialog(Activity activity, boolean animations, boolean reducedMotion, boolean selectionMode, boolean okOpens,
                             Predicate<String> onHome, Runnable changed, Runnable dismissed, String except,
                             Consumer<ResolveInfo> pick, Config settingsConfig) {
        this.except = except;
        this.pick = pick;
        this.activity = activity;
        this.settingsConfig = settingsConfig;
        this.animations = animations;
        this.rtl = activity.getResources().getBoolean(R.bool.rtl_app_grid);
        this.reducedMotion = reducedMotion;
        this.selectionMode = selectionMode;
        this.okOpens = okOpens && !selectionMode;
        this.onHome = onHome;
        this.changed = changed;
        this.dismissed = dismissed;
        density = activity.getResources().getDisplayMetrics().density;
        panel = new LinearLayout(activity);
        panel.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(12), dp(8), dp(12), dp(12));
        panel.setClipChildren(false);
        panel.setClipToPadding(false);
        View decor = activity.getWindow().getDecorView();
        catalogWidth = Math.min(dp(800), Math.max(dp(200), decor.getWidth() - dp(64)));
        dialog = new TvDialog(activity, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen, false) {
            @Override protected void onStop() {
                super.onStop();
                onClosed();
            }
        };
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setFullscreenPanel(panel, catalogWidth, dp(pick == null ? CATALOG_HEIGHT_DP : PICKER_HEIGHT_DP));
    }

    void close() {
        dismissActions();
        if (dialog.isShowing()) dialog.dismiss();
        onClosed(); // The catalogue may still be loading without an attached window.
    }

    private void onClosed() {
        if (closed) return;
        closed = true;
        dismissActions();
        stopHighlight();
        icons.clear();
        if (watchingPackages) {
            activity.unregisterReceiver(packageChanges);
            watchingPackages = false;
        }
        dismissed.run();
    }

    void show() {
        if (settingsConfig != null) {
            IntentFilter changes = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
            changes.addAction(Intent.ACTION_PACKAGE_REMOVED);
            changes.addAction(Intent.ACTION_PACKAGE_CHANGED);
            changes.addDataScheme("package");
            if (Build.VERSION.SDK_INT >= 33) {
                activity.registerReceiver(packageChanges, changes, Context.RECEIVER_NOT_EXPORTED);
            } else activity.registerReceiver(packageChanges, changes);
            watchingPackages = true;
        }
        load(true);
    }

    private void reveal() {
        View decor = activity.getWindow().getDecorView();
        if (activity.isFinishing() || activity.isDestroyed() || decor.getWindowToken() == null) {
            close();
            return;
        }
        try {
            dialog.show();
        } catch (WindowManager.BadTokenException gone) {
            close();
        }
    }

    /** Called by the activity's existing package receiver; an uninstall cannot leave a stale action. */
    /** Packages with a leanback entry, from the last refresh. */
    private final java.util.Set<String> tvPackages = new java.util.HashSet<>();

    void refresh() {
        load(false);
    }

    /**
     * Home has rebuilt its tiles. On a TV with many apps that ends after the cards were filled, so an app just
     * added still read "Add to Home" (#118): the cards and the hint are brought up to date where they stand.
     */
    void homeChanged() {
        if (pick != null || !dialog.isShowing()) return;
        if (waitingForHome) {
            waitingForHome = false;
            refresh();
            return;
        }
        if (catalog == null || catalog.getAdapter() == null) return;
        catalog.getAdapter().notifyItemRangeChanged(0, apps.size(), Boolean.TRUE);
        View focused = catalog.getFocusedChild();
        if (focused != null && selectedPackage != null) updateHint(isOnHome(selectedPackage));
    }

    /**
     * Reads the catalogue on LOADER, then fills it on the UI thread. reveal: from opening the library; the dialog
     * appears once the latest load has filled it, even when a refresh replaced the opening's own load.
     */
    private void load(boolean reveal) {
        if (closed) return;
        dismissActions();
        int load = loads.start(reveal);
        PackageManager pm = activity.getPackageManager();
        String self = activity.getPackageName();
        LOADER.execute(() -> {
            try {
                loadCatalogue(load, pm, self);
            } catch (RuntimeException | LinkageError unavailable) {
                Log.w("GenTV.Library", "Could not load the app catalogue", unavailable);
                main.post(() -> {
                    if (closed || !loads.isLatest(load)) return;
                    close();
                    Toast.makeText(activity, R.string.not_available, Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void loadCatalogue(int load, PackageManager pm, String self) {
        Map<String, ResolveInfo> unique = new LinkedHashMap<>();
        List<ResolveInfo> leanback = pm.queryIntentActivities(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0);
        List<ResolveInfo> handheld = pm.queryIntentActivities(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
        // Prefer the TV entry when an app declares both categories.
        addLaunchers(unique, leanback, self);
        Set<String> tv = new HashSet<>(unique.keySet());
        addLaunchers(unique, handheld, self);
        Set<String> home = settingsConfig == null ? Collections.emptySet()
                : AppAdapter.packagesOnHome(activity, settingsConfig, leanback, handheld);
        Map<String, String> names = new HashMap<>();
        Map<String, Long> installed = new HashMap<>();
        for (Map.Entry<String, ResolveInfo> entry : unique.entrySet()) {
            String pkg = entry.getKey();
            long updated = 0;
            try {
                PackageInfo info = pm.getPackageInfo(pkg, 0);
                installed.put(pkg, info.firstInstallTime);
                updated = info.lastUpdateTime;
            } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
                installed.put(pkg, 0L);
            }
            Known known = KNOWN.get(pkg);
            if (known == null || known.updated != updated) {
                known = new Known(updated, loadLabel(pm, entry.getValue()));
                KNOWN.put(pkg, known);
            }
            names.put(pkg, known.label);
        }
        KNOWN.keySet().retainAll(unique.keySet());
        main.post(() -> {
            if (closed || !loads.isLatest(load)) return;
            settingsHomePackages = home;
            tvPackages.clear();
            tvPackages.addAll(tv);
            installTimes.clear();
            installTimes.putAll(installed);
            labels.clear();
            labels.putAll(names);
            if (!waitingForHome) pendingHomeChanges.clear();
            fill(new ArrayList<>(unique.values()));
            if (loads.takeReveal()) reveal();
        });
    }

    private static void addLaunchers(Map<String, ResolveInfo> unique, List<ResolveInfo> launchers, String self) {
        for (ResolveInfo info : launchers) {
            if (info.activityInfo == null || !info.activityInfo.exported) continue;
            String pkg = info.activityInfo.packageName;
            if (!pkg.equals(self)) unique.putIfAbsent(pkg, info);
        }
    }

    private boolean isOnHome(String pkg) {
        return settingsConfig == null ? onHome.test(pkg) : settingsHomePackages.contains(pkg);
    }

    private void fill(List<ResolveInfo> catalogue) {
        installedApps = catalogue.size();
        apps = pick != null ? MoreApps.others(catalogue,app -> app.activityInfo.packageName,except)
                : MoreApps.missing(catalogue, app -> app.activityInfo.packageName, this::isOnHome);
        totalApps = apps.size();
        Map<String, Boolean> home = new HashMap<>();
        for (ResolveInfo app : apps) {
            String pkg = app.activityInfo.packageName;
            home.put(pkg, isOnHome(pkg));
        }
        catalogTime = System.currentTimeMillis();
        Collator collator = Collator.getInstance();
        apps.sort((a, b) -> {
            String pa = a.activityInfo.packageName, pb = b.activityInfo.packageName;
            if (pick != null) {
                int byName = collator.compare(label(a), label(b));
                return byName != 0 ? byName : pa.compareTo(pb);
            }
            if (selectionMode) return LibraryApps.compareCatalog(home.get(pa), label(a), pa,
                    home.get(pb), label(b), pb, collator);
            int priority = LibraryApps.comparePriority(home.get(pa), installTimes.get(pa),
                    home.get(pb), installTimes.get(pb), catalogTime);
            if (priority != 0) return priority;
            int byLabel = collator.compare(label(a), label(b));
            return byLabel != 0 ? byLabel : pa.compareTo(pb);
        });
        showCatalog();
    }

    private String label(ResolveInfo app) {
        String pkg = app.activityInfo.packageName;
        String cached = labels.get(pkg);
        if (cached != null) return cached;
        String value = loadLabel(activity.getPackageManager(), app);
        labels.put(pkg, value);
        return value;
    }

    private static String loadLabel(PackageManager pm, ResolveInfo app) {
        String pkg = app.activityInfo.packageName;
        try { return Cards.cleanLabel(String.valueOf(app.loadLabel(pm)), pkg); }
        catch (RuntimeException unavailable) { return pkg; }
    }

    /** The app's icon from this opening's cache, or loaded on LOADER and set once it arrives. */
    private void bindIcon(ImageView icon, ResolveInfo app) {
        String pkg = app.activityInfo.packageName;
        icon.setTag(pkg);
        Drawable cached = icons.get(pkg);
        icon.setImageDrawable(cached);
        if (cached != null || !iconsLoading.add(pkg)) return;
        PackageManager pm = activity.getPackageManager();
        LOADER.execute(() -> {
            Drawable loaded;
            try { loaded = AppIcons.fit(app.loadIcon(pm)); }
            // An icon can be too large for this TV's memory (8000 x 8000 was seen).
            catch (RuntimeException | LinkageError | OutOfMemoryError unavailable) { loaded = null; }
            Drawable result = loaded;
            main.post(() -> {
                iconsLoading.remove(pkg);
                if (closed) return;
                Drawable shown = result != null ? result : CompatApi.drawable(activity, R.drawable.ic_apps);
                icons.put(pkg, shown);
                // The view may show another app by now; a view bound to it later takes it from the cache.
                if (pkg.equals(icon.getTag())) icon.setImageDrawable(shown);
            });
        });
    }

    private void heading(String text) {
        TextView title = text(text, 18, 0xFFFFFFFF);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(dp(12), dp(10), dp(12), dp(8));
        panel.addView(title, new LinearLayout.LayoutParams(-1, -2));
    }

    private void updateHint(boolean home) {
        String next = hint(home);
        if (!TextUtils.equals(instructions.getText(), next)) instructions.setText(next);
    }

    /** Reuse translated actions instead of shipping another hint in every locale. */
    private String hint(boolean home) {
        if (selectionMode) return activity.getString(android.R.string.ok) + ": "
                + activity.getString(home ? R.string.library_remove_shortcut : R.string.library_add_home);
        return activity.getString(home || okOpens ? R.string.library_hint_open : R.string.library_hint_add);
    }

    private void showCatalog() {
        stopHighlight();
        panel.removeAllViews();
        boolean picker = pick != null;
        LinearLayout header = new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), dp(4), dp(8), dp(4));
        TextView title = text(activity.getString(picker ? R.string.tile_replace_in_dock : R.string.more_apps), 22, Color.WHITE);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(36), 1));
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        TextView count = text(activity.getResources().getQuantityString(
                R.plurals.library_app_count, totalApps, totalApps), 13, 0xA6FFFFFF);
        count.setSingleLine(true);
        if (picker) {
            count.setTextColor(0xD9FFFFFF);
            count.setPadding(dp(10), dp(4), dp(10), dp(4));
            count.setBackground(surface(0x19FFFFFF, dp(14)));
        }
        header.addView(count, new LinearLayout.LayoutParams(-2, -2));
        panel.addView(header, new LinearLayout.LayoutParams(-1, dp(44)));
        panel.setFocusableInTouchMode(apps.isEmpty());
        if (!picker) {
            instructions = text(hint(false), 13, 0xBBFFFFFF);
            instructions.setSingleLine(true);
            instructions.setEllipsize(TextUtils.TruncateAt.END);
            instructions.setPadding(dp(12), 0, dp(12), dp(6));
            panel.addView(instructions, new LinearLayout.LayoutParams(-1, dp(26)));
        }
        if (apps.isEmpty()) {
            if (!picker) instructions.setVisibility(View.GONE);
            heading(activity.getString(!picker && installedApps > 0 ? R.string.library_all_on_home : R.string.library_empty));
            panel.requestFocus();
            return;
        }
        if (picker) {
            TextView subtitle = pickerCaption(R.string.desktop_folder_edit, 13, 0xA6FFFFFF);
            panel.addView(subtitle, new LinearLayout.LayoutParams(-1, dp(22)));
        }
        shelf = new FrameLayout(activity) {
            @Override protected void dispatchDraw(Canvas canvas) {
                int saved = canvas.save();
                canvas.clipRect(0, 0, getWidth(), getHeight());
                super.dispatchDraw(canvas);
                canvas.restoreToCount(saved);
            }
        };
        // The glass uses physical x coordinates; only the catalogue mirrors its item order.
        shelf.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        shelf.setClipChildren(false);
        shelf.setClipToPadding(false);
        HorizontalGridView pickerGrid = picker ? new PickerShelfList() : null;
        RecyclerView list = picker ? pickerGrid : new RecyclerView(activity);
        list.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        catalog = list;
        if (!picker) {
            list.setLayoutManager(new LinearLayoutManager(activity, RecyclerView.HORIZONTAL, false) {
                @Override protected boolean isLayoutRTL() { return rtl; }
            });
        }
        list.setItemAnimator(null);
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        list.setClipChildren(false);
        list.setClipToPadding(false);
        // Leave room for the scaled card and the edge nudge while outlying cards peek through the fade.
        int gutter = dp(picker ? PICKER_FADE_DP + 8 : 10);
        int verticalInset = dp(picker ? 9 : 8);
        list.setPadding(gutter, verticalInset, gutter, verticalInset);
        if (pickerGrid != null) {
            pickerGrid.setNumRows(1);
            pickerGrid.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
            pickerGrid.setFocusScrollStrategy(HorizontalGridView.FOCUS_SCROLL_ALIGNED);
            pickerGrid.setWindowAlignment(HorizontalGridView.WINDOW_ALIGN_BOTH_EDGE);
            pickerGrid.setWindowAlignmentOffset(0);
            pickerGrid.setWindowAlignmentOffsetPercent(50f);
            pickerGrid.setItemAlignmentOffset(0);
            pickerGrid.setItemAlignmentOffsetPercent(50f);
            int fade = dp(PICKER_FADE_DP);
            // Anchor Leanback's fades to the viewport edges, outside the first and last cards' padding.
            pickerGrid.setFadingLeftEdgeLength(fade);
            pickerGrid.setFadingRightEdgeLength(fade);
            pickerGrid.setFadingLeftEdgeOffset(gutter - fade);
            pickerGrid.setFadingRightEdgeOffset(gutter - fade);
            pickerGrid.setFadingLeftEdge(true);
            pickerGrid.setFadingRightEdge(true);
        }
        list.setAdapter(new Catalog());
        shelf.addView(list, new FrameLayout.LayoutParams(-1, -1));
        if (!picker) attachLibraryHighlight(list);
        panel.addView(shelf, new LinearLayout.LayoutParams(-1, 0, 1));
        if (picker) {
            TextView footer = pickerCaption(R.string.open_on_start_remote_hint, 11, 0x80FFFFFF);
            footer.setGravity(Gravity.CENTER);
            panel.addView(footer, new LinearLayout.LayoutParams(-1, dp(22)));
        }
        int position = Math.min(selectedPosition, apps.size() - 1);
        for (int i = 0; i < apps.size(); i++) {
            if (apps.get(i).activityInfo.packageName.equals(selectedPackage)) { position = i; break; }
        }
        if (pickerGrid != null) pickerGrid.setSelectedPosition(position);
        else ((LinearLayoutManager) list.getLayoutManager()).scrollToPositionWithOffset(position, selectedOffset);
        final int target = position;
        list.post(() -> {
            if (catalog != list || !dialog.isShowing()) return;
            RecyclerView.ViewHolder holder = list.findViewHolderForAdapterPosition(target);
            if (holder != null) holder.itemView.requestFocus();
        });
    }

    private void attachLibraryHighlight(RecyclerView list) {
        highlight = new View(activity);
        highlight.setBackground(surface(0x35FFFFFF,
                activity.getResources().getDimension(R.dimen.glass_control_radius)));
        highlight.setAlpha(0f);
        highlight.setFocusable(false);
        highlight.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        shelf.addView(highlight, 0, new FrameLayout.LayoutParams(dp(144), dp(180)));
        FocusBoundaryMotion.pair(list, highlight);
        scrollOffset = 0;
        spring = new SpringAnimation(highlight, new FloatPropertyCompat<View>("libraryScrollX") {
            @Override public float getValue(View view) { return FocusBoundaryMotion.baseX(view) + scrollOffset; }
            @Override public void setValue(View view, float value) { FocusBoundaryMotion.setBaseX(view, value - scrollOffset); }
        });
        if (reducedMotion) Motion.reduce(spring);
        else spring.setSpring(new SpringForce().setStiffness(260f).setDampingRatio(0.58f));
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                scrollOffset += dx;
                FocusBoundaryMotion.setBaseX(highlight, FocusBoundaryMotion.baseX(highlight) - dx);
            }
        });
    }

    private TextView pickerCaption(int resource, int size, int color) {
        TextView caption = text(activity.getString(resource), size, color);
        caption.setSingleLine(true);
        caption.setEllipsize(TextUtils.TruncateAt.END);
        caption.setPadding(dp(12), 0, dp(12), 0);
        return caption;
    }

    /** The Hebrew shelf mirrors independently of the application's layout direction. */
    private final class PickerShelfList extends HorizontalGridView {
        PickerShelfList() {
            super(activity);
            super.onRtlPropertiesChanged(getLayoutDirection());
        }

        @Override public int getLayoutDirection() { return rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR; }

        @Override public void onRtlPropertiesChanged(int layoutDirection) {
            super.onRtlPropertiesChanged(getLayoutDirection());
        }
    }

    private void dismissActions() {
        PopupWindow menu = actionPopup;
        actionPopup = null;
        if (menu != null) menu.dismiss();
    }

    private void restoreCardFocus() {
        if (catalog == null || !dialog.isShowing()) return;
        catalog.post(() -> {
            if (catalog == null || !dialog.isShowing() || actionPopup != null) return;
            RecyclerView.ViewHolder holder = catalog.findViewHolderForAdapterPosition(selectedPosition);
            if (holder != null) holder.itemView.requestFocus();
        });
    }

    private void changeHome(ResolveInfo app, boolean add) {
        String pkg = app.activityInfo.packageName;
        if (pendingHomeChanges.contains(pkg)) return;
        if (!LibraryApps.save(activity, pkg, add)) {
            Toast.makeText(activity, R.string.library_save_failed, Toast.LENGTH_LONG).show();
            return;
        }
        pendingHomeChanges.add(pkg);
        waitingForHome = settingsConfig == null;
        if (selectionMode) {
            updateSelectionFocus(app, add);
            changed.run();
            if (!waitingForHome) refresh();
            return;
        }
        selectedOffset = 0;
        if (add && catalog != null) {
            RecyclerView.ViewHolder holder = catalog.findViewHolderForAdapterPosition(selectedPosition);
            if (holder != null) {
                View card = holder.itemView;
                RecyclerView.LayoutParams params = (RecyclerView.LayoutParams) card.getLayoutParams();
                selectedOffset = rtl
                        ? catalog.getWidth() - catalog.getPaddingRight()
                            - catalog.getLayoutManager().getDecoratedRight(card) - params.rightMargin
                        : catalog.getLayoutManager().getDecoratedLeft(card)
                            - params.leftMargin - catalog.getPaddingLeft();
            }
            // Advance through missing shortcuts instead of following the newly checked app
            // into the Home group. Preserve its screen slot when the catalogue is rebuilt.
            int next = LibraryApps.nextFocus(selectedPosition, apps.size(),
                    index -> !isOnHome(apps.get(index).activityInfo.packageName));
            if (next >= 0) {
                selectedPackage = apps.get(next).activityInfo.packageName;
                selectedPosition = next;
            }
        }
        dismissActions();
        changed.run();
        if (!waitingForHome) refresh();
    }

    private void updateSelectionFocus(ResolveInfo app, boolean add) {
        int position = apps.indexOf(app);
        int next = add ? -1 : LibraryApps.nextAfterRemoval(position, apps.size());
        selectedOffset = 0;
        if (!add && catalog != null) {
            RecyclerView.ViewHolder holder = catalog.findViewHolderForAdapterPosition(position);
            if (holder != null) {
                View card = holder.itemView;
                RecyclerView.LayoutParams params = (RecyclerView.LayoutParams) card.getLayoutParams();
                selectedOffset = rtl
                        ? catalog.getWidth() - catalog.getPaddingRight()
                            - catalog.getLayoutManager().getDecoratedRight(card) - params.rightMargin
                        : catalog.getLayoutManager().getDecoratedLeft(card)
                            - params.leftMargin - catalog.getPaddingLeft();
            }
        }
        selectedPackage = next >= 0 ? apps.get(next).activityInfo.packageName : app.activityInfo.packageName;
    }

    private void open(ResolveInfo app) {
        Intent intent = new Intent(Intent.ACTION_MAIN).setComponent(
                new ComponentName(app.activityInfo.packageName, app.activityInfo.name));
        // TV apps keep the leanback launch intent, so an app already running resumes instead of restarting.
        if (tvPackages.contains(app.activityInfo.packageName)) intent.addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        launch(app, intent);
    }

    private void launch(ResolveInfo app, Intent intent) {
        close();
        try {
            DesktopGuard.allowIntent(activity, intent);
            activity.startActivity(intent);
        }
        catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(activity, activity.getString(R.string.cant_open, label(app)), Toast.LENGTH_SHORT).show();
        }
    }

    private void showActions(ResolveInfo app, View anchor) {
        if (pendingHomeChanges.contains(app.activityInfo.packageName)) return;
        dismissActions();
        selectedPackage = app.activityInfo.packageName;
        String pkg = selectedPackage;
        if (spring != null) spring.cancel();
        View menuPanel = activity.getLayoutInflater().inflate(R.layout.popup_inputs, panel, false);
        LinearLayout rows = menuPanel.findViewById(R.id.rows);
        PopupWindow menu = new TvPopupWindow(menuPanel, dp(220), ViewGroup.LayoutParams.WRAP_CONTENT, true);
        actionPopup = menu;
        menu.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        menu.setOutsideTouchable(true);
        if (android.os.Build.VERSION.SDK_INT >= 21) menu.setElevation(0f);
        menu.setOnDismissListener(() -> {
            if (actionPopup == menu) actionPopup = null;
            restoreCardFocus();
        });
        addAction(rows, R.string.library_open, () -> open(app));
        boolean home = isOnHome(pkg);
        addAction(rows, home ? R.string.library_remove_shortcut : R.string.library_add_home,
                () -> changeHome(app, !home));
        Intent info = SystemSettings.appInfo(activity, pkg);
        if (info != null) addAction(rows, R.string.library_app_info, () -> launch(app, info));
        if (settingsConfig != null) {
            Intent uninstall = SystemSettings.uninstall(activity, pkg);
            if (uninstall != null) addAction(rows, R.string.tile_uninstall, () -> launch(app, uninstall));
        }
        int menuWidth = dp(220);
        int menuPadding = menuPanel.getPaddingLeft() + menuPanel.getPaddingRight()
                + rows.getPaddingLeft() + rows.getPaddingRight();
        for (int i = 0; i < rows.getChildCount(); i++) {
            View row = rows.getChildAt(i);
            TextView title = row.findViewById(R.id.title);
            ViewGroup.MarginLayoutParams titleParams = (ViewGroup.MarginLayoutParams) title.getLayoutParams();
            int rowPadding = row.getPaddingLeft() + row.getPaddingRight()
                    + titleParams.getMarginStart() + titleParams.getMarginEnd();
            int textWidth = (int) Math.ceil(title.getPaint().measureText(title.getText().toString()));
            menuWidth = Math.max(menuWidth, textWidth + rowPadding + menuPadding);
        }
        menuWidth = Math.min(menuWidth, panel.getWidth() - dp(24));
        menu.setWidth(menuWidth);
        menuPanel.measure(View.MeasureSpec.makeMeasureSpec(menuWidth, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED);
        int[] location = new int[2];
        anchor.getLocationOnScreen(location);
        int[] panelLocation = new int[2];
        panel.getLocationOnScreen(panelLocation);
        Rect screen = new Rect(panelLocation[0], panelLocation[1],
                panelLocation[0] + panel.getWidth(), panelLocation[1] + panel.getHeight());
        int x = Math.max(screen.left + dp(12), Math.min(location[0] + anchor.getWidth() - dp(12), screen.right - menuWidth - dp(12)));
        int y = Math.max(screen.top + dp(12), Math.min(location[1] + dp(8), screen.bottom - menuPanel.getMeasuredHeight() - dp(12)));
        menuPanel.setBackground(QuickSettingsGlass.panelSurface(activity, R.dimen.glass_panel_corner_radius));
        menu.showAtLocation(activity.getWindow().getDecorView(), Gravity.TOP | Gravity.START, x, y);
        rows.getChildAt(0).requestFocus();
    }

    private void addAction(LinearLayout rows, int label, Runnable action) {
        View row = activity.getLayoutInflater().inflate(R.layout.item_input, rows, false);
        boolean destructive = label == R.string.library_remove_shortcut || label == R.string.tile_uninstall;
        TextView title = row.findViewById(R.id.title);
        title.setText(label);
        title.setTextColor(QuickSettingsGlass.ink(destructive));
        QuickSettingsGlass.row(row, destructive, false);
        row.setFocusableInTouchMode(true);
        row.findViewById(R.id.icon).setVisibility(View.GONE);
        row.findViewById(R.id.dot).setVisibility(View.GONE);
        row.findViewById(R.id.status).setVisibility(View.GONE);
        row.setOnClickListener(v -> action.run());
        rows.addView(row);
        row.setOnKeyListener((v, key, event) -> {
            int index = rows.indexOfChild(v);
            boolean edge = key == KeyEvent.KEYCODE_DPAD_LEFT
                    || key == KeyEvent.KEYCODE_DPAD_RIGHT || key == KeyEvent.KEYCODE_DPAD_UP && index == 0
                    || key == KeyEvent.KEYCODE_DPAD_DOWN && index == rows.getChildCount() - 1;
            return event.getAction() == KeyEvent.ACTION_DOWN && edge && FocusBoundaryMotion.atBoundary();
        });
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(UiFont.get(activity, R.string.font_medium));
        CompatApi.letterSpacing(view, 0.01f);
        view.setIncludeFontPadding(false);
        return view;
    }

    private int dp(int value) { return Math.round(value * density); }

    private final class Catalog extends RecyclerView.Adapter<Row> {
        @Override public void onViewRecycled(@NonNull Row holder) {
            FocusBoundaryMotion.clear(holder.itemView);
            super.onViewRecycled(holder);
        }

        @NonNull @Override public Row onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            boolean picker = pick != null;
            FrameLayout row = new FrameLayout(activity);
            // Let the layout manager convert these margins to its own layout params.
            ViewGroup.MarginLayoutParams params = new ViewGroup.MarginLayoutParams(
                    dp(picker ? 120 : 132), dp(picker ? 116 : 170));
            params.setMargins(dp(6), dp(2), dp(6), dp(2));
            row.setLayoutParams(params);
            row.setPadding(dp(10), dp(picker ? 10 : 12), dp(10), dp(10));
            row.setFocusableInTouchMode(true);
            row.setClickable(true);
            CompatApi.disableDefaultFocusHighlight(row);
            LinearLayout content = new LinearLayout(activity);
            content.setDuplicateParentStateEnabled(true);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setGravity(picker ? Gravity.CENTER : Gravity.CENTER_HORIZONTAL);
            row.addView(content, new FrameLayout.LayoutParams(-1, -1));
            ImageView icon = new ImageView(activity);
            icon.setId(R.id.icon);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            int iconSize = dp(picker ? 48 : 60);
            content.addView(icon, new LinearLayout.LayoutParams(iconSize, iconSize));
            TextView name = text("", 15, Color.WHITE);
            name.setId(R.id.title);
            name.setDuplicateParentStateEnabled(true);
            name.setTextColor(QuickSettingsGlass.ink(false));
            name.setGravity(Gravity.CENTER);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(-1, picker ? ViewGroup.LayoutParams.WRAP_CONTENT : dp(44));
            nameParams.topMargin = dp(picker ? 4 : 10);
            content.addView(name, nameParams);
            TextView status = text("", 11, 0xBBFFFFFF);
            status.setId(R.id.status);
            status.setDuplicateParentStateEnabled(true);
            status.setTextColor(QuickSettingsGlass.ink(false));
            status.setGravity(Gravity.CENTER);
            status.setMaxLines(2);
            content.addView(status, new LinearLayout.LayoutParams(-1, -2));
            View check = new View(activity);
            check.setId(R.id.dot);
            FrameLayout.LayoutParams badge = new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.TOP | Gravity.END);
            badge.setMargins(0, dp(2), dp(2), 0);
            row.addView(check, badge);
            if (picker) {
                status.setVisibility(View.GONE);
                check.setVisibility(View.GONE);
            }
            return new Row(row, icon, name, status, check);
        }
        @Override public void onBindViewHolder(@NonNull Row holder, int position) {
            FocusBoundaryMotion.clear(holder.itemView);
            ResolveInfo app = apps.get(position);
            String pkg = app.activityInfo.packageName;
            bindIcon(holder.icon, app);
            String name = label(app);
            if (!TextUtils.equals(holder.name.getText(), name)) holder.name.setText(name);
            holder.bindState(pkg);
            holder.itemView.setOnClickListener(v -> {
                if (pendingHomeChanges.contains(pkg)) return;
                if (pick != null) {
                    close();
                    pick.accept(app);
                    return;
                }
                boolean onHomeNow = isOnHome(pkg);
                if (LibraryApps.okOpens(selectionMode, okOpens, onHomeNow)) open(app);
                else changeHome(app, !onHomeNow);
            });
            boolean hasActions = pick == null && (!selectionMode || settingsConfig != null);
            holder.itemView.setOnLongClickListener(hasActions ? v -> { showActions(app, v); return true; } : null);
            holder.itemView.setOnFocusChangeListener((v, focused) -> {
                QuickSettingsGlass.lift(v, focused, animations && !reducedMotion);
                if (focused) {
                    selectedPackage = pkg;
                    if (pick == null) {
                        updateHint(isOnHome(pkg));
                        v.post(() -> { if (v.hasFocus() && catalog != null) highlight(v, true); });
                    }
                    int index = holder.getBindingAdapterPosition();
                    if (index != RecyclerView.NO_POSITION) selectedPosition = index;
                }
            });
            holder.itemView.setOnKeyListener((v, key, event) -> {
                int index = holder.getBindingAdapterPosition();
                boolean edge = key == KeyEvent.KEYCODE_DPAD_UP
                        || key == KeyEvent.KEYCODE_DPAD_DOWN
                        || (rtl ? key == KeyEvent.KEYCODE_DPAD_RIGHT : key == KeyEvent.KEYCODE_DPAD_LEFT) && index == 0
                        || (rtl ? key == KeyEvent.KEYCODE_DPAD_LEFT : key == KeyEvent.KEYCODE_DPAD_RIGHT) && index == apps.size() - 1;
                return event.getAction() == KeyEvent.ACTION_DOWN && edge && FocusBoundaryMotion.atBoundary();
            });
        }
        /** A payload (homeChanged) only brings the card's state up to date: its icon and focus stay as they are. */
        @Override public void onBindViewHolder(@NonNull Row holder, int position, @NonNull List<Object> payloads) {
            if (payloads.isEmpty()) onBindViewHolder(holder, position);
            else holder.bindState(apps.get(position).activityInfo.packageName);
        }
        @Override public int getItemCount() { return apps.size(); }
    }

    private final class Row extends RecyclerView.ViewHolder {
        final ImageView icon;
        final TextView name, status;
        final View check;
        final Drawable homeCard = QuickSettingsGlass.control(activity, false, true);
        final Drawable plainCard = QuickSettingsGlass.control(activity, false, false);
        final Drawable homeBadge = CompatApi.drawable(activity, R.drawable.library_check).mutate();
        final Drawable recentBadge = surface(0xFF70D9A0, dp(8));
        int statusText;
        boolean homeStyle;

        Row(View view, ImageView icon, TextView name, TextView status, View check) {
            super(view);
            this.icon = icon;
            this.name = name;
            this.status = status;
            this.check = check;
            applyHomeStyle(false);
        }

        void bindState(String pkg) {
            // The picker shows plain cards: where an app is now makes no difference to choosing it.
            if (pick != null) return;
            boolean home = isOnHome(pkg);
            boolean recent = !selectionMode && LibraryApps.recent(installTimes.getOrDefault(pkg, 0L), catalogTime);
            int text = home ? R.string.library_on_home : recent ? R.string.library_recent : R.string.library_add_home;
            if (statusText != text) {
                statusText = text;
                status.setText(text);
            }
            status.setVisibility(home || !okOpens ? View.VISIBLE : View.INVISIBLE);
            if (homeStyle != home) applyHomeStyle(home);
            check.setVisibility(home || recent ? View.VISIBLE : View.GONE);
        }

        private void applyHomeStyle(boolean home) {
            homeStyle = home;
            itemView.setBackground(home ? homeCard : plainCard);
            check.setBackground(home ? homeBadge : recentBadge);
            int size = dp(home ? 18 : 8);
            ViewGroup.LayoutParams params = check.getLayoutParams();
            params.width = params.height = size;
            check.setLayoutParams(params);
        }
    }
}
