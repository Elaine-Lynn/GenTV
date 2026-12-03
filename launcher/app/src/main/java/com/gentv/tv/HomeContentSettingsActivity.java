package com.gentv.tv;

import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.LruCache;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.security.MessageDigest;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Gen Extensions gallery and local GHCP 1 permission manager. Listed extensions and their real
 * screenshots come from the server catalogue ({@link ExtensionCatalog}); installed GHCP 1 apps the
 * catalogue does not list are shown with their own banner. Consent stays explicit and reversible.
 */
public final class HomeContentSettingsActivity extends Activity {
    private static final int INK_DARK = 0xFF121418;
    private static final int INK_LIGHT = 0xFFF5F7FA;
    private static final int INK_SOFT = 0xD6FFFFFF;
    private static final int INK_MUTED = 0x7AFFFFFF;
    private static final int FOCUS_WHITE = 0xF7FFFFFF;
    private static final int EMERALD = 0xFF4CD98B;

    private enum Tab {
        FEATURED, OFFICIAL, COMMUNITY, MINE
    }

    /** One card: a catalogue entry (possibly installed) or an installed GHCP 1 app the catalogue does not list. */
    private static final class StoreEntry {
        final String name;
        final String subtitle;
        final String description;
        final String author;
        final String tags;
        final String versionName;
        final boolean official;
        final boolean listed;
        final List<ExtensionCatalog.Shot> screenshots;
        final HomeContentRegistry.Extension installed;
        final String packageName;
        final ExtensionCatalog.Repository repository;
        final ExtensionCatalog.Apk apk;

        StoreEntry(String name, String subtitle, String description, String author, String tags,
                   String versionName, boolean official, boolean listed,
                   List<ExtensionCatalog.Shot> screenshots, HomeContentRegistry.Extension installed) {
            this(name, subtitle, description, author, tags, versionName, official, listed, screenshots, installed,
                    installed == null ? "" : installed.activity.getPackageName(), null, null);
        }

        StoreEntry(String name, String subtitle, String description, String author, String tags,
                   String versionName, boolean official, boolean listed,
                   List<ExtensionCatalog.Shot> screenshots, HomeContentRegistry.Extension installed,
                   String packageName, ExtensionCatalog.Repository repository, ExtensionCatalog.Apk apk) {
            this.packageName = packageName;
            this.repository = repository;
            this.apk = apk;
            this.name = name;
            this.subtitle = subtitle;
            this.description = description;
            this.author = author;
            this.tags = tags;
            this.versionName = versionName;
            this.official = official;
            this.listed = listed;
            this.screenshots = screenshots;
            this.installed = installed;
        }
    }

    private enum CatalogState { LOADING, READY, UNAVAILABLE }

    private boolean animateFocus;
    private boolean childBlocked;
    private Typeface fontMedium;
    private Typeface fontRegular;
    private LinearLayout content;
    private LinearLayout tabBar;
    private LinearLayout galleryHost;
    private Tab activeTab = Tab.FEATURED;

    private ExtensionCatalog catalogSource;
    private CatalogState catalogState = CatalogState.LOADING;
    private final List<ExtensionCatalog.Entry> catalogEntries = new ArrayList<>();
    private final List<StoreEntry> catalog = new ArrayList<>();
    private final List<HomeContentRegistry.Extension> installedExtensions = new ArrayList<>();
    private final ExecutorService imageLoader = Executors.newFixedThreadPool(2);
    private static final class ScreenshotCache extends LruCache<String, Bitmap> {
        ScreenshotCache() { super(4 * 1024 * 1024); }
        @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
    }
    private final LruCache<String, Bitmap> screenshots = new ScreenshotCache();
    private final PageCallbacks<HomeContentSettingsActivity> callbacks = new PageCallbacks<>(this);
    private volatile boolean destroyed;

    private static final String TAG = "GenTV/Extensions";
    private static final String ACTION_INSTALL_RESULT = "com.gentv.tv.action.EXTENSION_INSTALL_RESULT";
    private static final String EXTRA_PACKAGE = "com.gentv.tv.extra.EXTENSION_PACKAGE";
    /** Downloads run one at a time and away from the screenshot loader. */
    private final ExecutorService installWorker = Executors.newSingleThreadExecutor();
    private Future<?> installTask;
    private Dialog installDialog;
    private String installingPackage;
    private File installingFile;
    private boolean installReceiverRegistered;

    /** Session installs report here: a confirmation screen to show, or how the install ended. */
    private final BroadcastReceiver installResult = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm == null) return;
                try {
                    startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (ActivityNotFoundException | SecurityException unavailable) {
                    ProductEvents.send(context, "extension", "step", "install", "result", "fail", "reason", "confirm_unavailable");
                    finishInstall(R.string.ext_install_error);
                }
                return;
            }
            ProductEvents.send(context, "extension", "step", "install", "result",
                    status == PackageInstaller.STATUS_SUCCESS ? "ok" : status == PackageInstaller.STATUS_FAILURE_ABORTED ? "cancelled" : "fail",
                    "status", Math.max(0, status));
            if (status == PackageInstaller.STATUS_SUCCESS) {
                finishInstall(0);
                discoverInstalledExtensions();
            } else if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
                finishInstall(-1);
            } else {
                Log.w(TAG, "Install failed: " + intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
                finishInstall(R.string.ext_install_error);
            }
        }
    };

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(LauncherLocale.wrap(base));
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_gen_extensions);

        Config appearance = Config.load(this);
        animateFocus = appearance.animations && !appearance.reducedMotion;
        childBlocked = ChildLock.state(this).getBoolean(ChildSettingsActivity.ENABLED, false)
                || ChildLock.locked(this);
        fontMedium = UiFont.get(this, R.string.font_medium);
        fontRegular = UiFont.get(this, R.string.font_regular);
        java.util.Locale locale = CompatApi.locale(getResources().getConfiguration());
        catalogSource = new ExtensionCatalog(this, locale != null && "zh".equalsIgnoreCase(locale.getLanguage()));

        findViewById(R.id.extRoot).setBackground(new AmbientBackdropDrawable());
        content = findViewById(R.id.extContent);

        buildPageStructure();
        renderGallery(true);
        loadCatalog();
        discoverInstalledExtensions();
        if (Build.VERSION.SDK_INT >= 21) listenForInstallResults();
    }

    // Below Android 13 there is no export flag; the result intent names this package either way.
    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void listenForInstallResults() {
        IntentFilter filter = new IntentFilter(ACTION_INSTALL_RESULT);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(installResult, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(installResult, filter);
        installReceiverRegistered = true;
    }

    private void closePage() {
        if (destroyed) return;
        destroyed = true;
        catalogSource.close();
        imageLoader.shutdownNow();
        installWorker.shutdownNow();
        if (installReceiverRegistered) {
            unregisterReceiver(installResult);
            installReceiverRegistered = false;
        }
        if (installDialog != null) installDialog.dismiss();
        callbacks.close();
        screenshots.evictAll();
    }

    @Override protected void onStop() {
        if (isFinishing()) closePage();
        super.onStop();
    }

    @Override protected void onDestroy() {
        closePage();
        ViewGroup root = findViewById(android.R.id.content);
        PageImages.release(root);
        galleryHost.removeAllViews();
        root.removeAllViews();
        super.onDestroy();
    }

    private HomeContentRegistry.Extension findInstalledByPackage(String pkg) {
        for (HomeContentRegistry.Extension ext : installedExtensions) {
            if (pkg.equals(ext.activity.getPackageName())) return ext;
        }
        return null;
    }

    /** Shows the saved catalogue at once, then replaces it with the server's current one. */
    private void loadCatalog() {
        ExtensionCatalog source = catalogSource;
        PageCallbacks<HomeContentSettingsActivity> ui = callbacks;
        imageLoader.execute(() -> {
            List<ExtensionCatalog.Entry> saved = source.saved();
            if (saved != null) ui.post(page -> page.applyCatalog(saved, CatalogState.READY));
            try {
                List<ExtensionCatalog.Entry> fresh = source.refresh();
                ui.post(page -> page.applyCatalog(fresh, CatalogState.READY));
            } catch (Exception unavailable) {
                android.util.Log.w("GenTV.Extensions", "Catalogue refresh failed", unavailable);
                if (saved == null) ui.post(page -> page.applyCatalog(null, CatalogState.UNAVAILABLE));
            }
        });
    }

    private void applyCatalog(List<ExtensionCatalog.Entry> entries, CatalogState state) {
        if (isFinishing() || destroyed) return;
        if (entries != null) {
            catalogEntries.clear();
            catalogEntries.addAll(entries);
        }
        catalogState = state;
        rebuildCatalog();
        rebuildTabBar();
        renderGallery(false);
    }

    private void rebuildCatalog() {
        catalog.clear();
        for (ExtensionCatalog.Entry entry : catalogEntries) {
            catalog.add(new StoreEntry(entry.name, entry.summary, entry.description, entry.author,
                    TextUtils.join(" · ", entry.tags), entry.versionName, entry.official, true,
                    entry.screenshots, findInstalledByPackage(entry.packageName), entry.packageName,
                    entry.repository, entry.apk));
        }
    }

    private void discoverInstalledExtensions() {
        android.content.Context app = getApplicationContext();
        PageCallbacks<HomeContentSettingsActivity> ui = callbacks;
        imageLoader.execute(() -> {
            List<HomeContentRegistry.Extension> found = HomeContentRegistry.all(app);
            ui.post(page -> {
                page.installedExtensions.clear();
                page.installedExtensions.addAll(found);
                page.rebuildCatalog();
                page.rebuildTabBar();
                page.renderGallery(false);
            });
        });
    }

    private void buildPageStructure() {
        content.removeAllViews();

        // Quiet title only: desktop content is always on; each app is allowed on its own detail page.
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setClipChildren(false);
        topBar.setClipToPadding(false);

        TextView title = new TextView(this);
        title.setText(R.string.ext_store_title);
        title.setTextColor(0xFFF7F8FC);
        title.setTextSize(25f);
        title.setTypeface(fontMedium);
        CompatApi.letterSpacing(title, -0.025f);
        title.setSingleLine(true);
        topBar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));


        content.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Apple TV borderless category tab bar
        tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setGravity(Gravity.CENTER_VERTICAL);
        tabBar.setClipChildren(false);
        tabBar.setClipToPadding(false);
        LinearLayout.LayoutParams tabBarLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tabBarLp.topMargin = dp(14);
        content.addView(tabBar, tabBarLp);
        rebuildTabBar();

        // Child Lock notice pill when active
        if (childBlocked) {
            LinearLayout banner = new LinearLayout(this);
            banner.setOrientation(LinearLayout.HORIZONTAL);
            banner.setGravity(Gravity.CENTER_VERTICAL);
            banner.setPadding(dp(16), dp(10), dp(16), dp(10));
            banner.setBackground(roundRect(0x1CFFBC59, 0x38FFBC59, 14));
            TextView warn = new TextView(this);
            warn.setText(R.string.home_content_child_disabled);
            warn.setTextColor(0xFFFFD89B);
            warn.setTextSize(12f);
            warn.setTypeface(fontMedium);
            banner.addView(warn);
            LinearLayout.LayoutParams bannerLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bannerLp.topMargin = dp(14);
            content.addView(banner, bannerLp);
        }

        // Dynamic gallery host with generous top breathing space
        galleryHost = new LinearLayout(this);
        galleryHost.setOrientation(LinearLayout.VERTICAL);
        galleryHost.setClipChildren(false);
        galleryHost.setClipToPadding(false);
        LinearLayout.LayoutParams hostLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hostLp.topMargin = dp(22);
        content.addView(galleryHost, hostLp);
    }

    private void rebuildTabBar() {
        View focused = getCurrentFocus();
        Tab focusedTab = focused != null && focused.getTag() instanceof Tab ? (Tab) focused.getTag() : null;
        tabBar.removeAllViews();

        Tab[] tabs = {Tab.FEATURED, Tab.OFFICIAL, Tab.COMMUNITY, Tab.MINE};
        View restore = null;
        for (int i = 0; i < tabs.length; i++) {
            Tab tab = tabs[i];
            TextView chip = new TextView(this);
            chip.setTag(tab);
            chip.setText(tabLabel(tab));
            chip.setTextSize(13f);
            chip.setTypeface(fontMedium);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(16), 0, dp(16), 0);
            chip.setSingleLine(true);
            chip.setFocusable(true);
            chip.setClickable(true);
            CompatApi.disableDefaultFocusHighlight(chip);

            applyChipStyle(chip, tab == activeTab, false);

            chip.setOnFocusChangeListener((v, isFocused) -> {
                applyChipStyle(chip, tab == activeTab, isFocused);
                CompatApi.elevation(chip, isFocused ? dpF(8) : 0f);
                animateScale(chip, isFocused ? 1.05f : 1f);
            });
            chip.setOnClickListener(v -> {
                if (activeTab == tab) return;
                activeTab = tab;
                rebuildTabBar();
                renderGallery(false);
            });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
            if (i > 0) lp.setMarginStart(dp(6));
            tabBar.addView(chip, lp);
            if (tab == focusedTab) restore = chip;
        }
        if (restore != null) restore.requestFocus();
    }

    private String tabLabel(Tab tab) {
        switch (tab) {
            case FEATURED:
                return getString(R.string.ext_tab_featured);
            case OFFICIAL:
                return getString(R.string.ext_tab_official);
            case COMMUNITY:
                return getString(R.string.ext_tab_community);
            case MINE:
                return getString(R.string.ext_tab_mine, installedExtensions.size());
        }
        return "";
    }

    /** Apple TV borderless pill aesthetic: quiet text when idle, subtle mist when selected, pure white on focus. */
    private void applyChipStyle(TextView chip, boolean selected, boolean focused) {
        if (focused) {
            chip.setBackground(roundRect(FOCUS_WHITE, 0, 16));
            chip.setTextColor(INK_DARK);
        } else if (selected) {
            chip.setBackground(roundRect(0x1FFFFFFF, 0, 16));
            chip.setTextColor(0xFFFFFFFF);
        } else {
            chip.setBackground(null);
            chip.setTextColor(0x88FFFFFF);
        }
    }

    /** Installed GHCP 1 apps; with {@code unlistedOnly}, only those the catalogue does not list. */
    private List<StoreEntry> installedAsEntries(boolean unlistedOnly) {
        List<StoreEntry> list = new ArrayList<>();
        for (HomeContentRegistry.Extension ext : installedExtensions) {
            StoreEntry listed = null;
            for (StoreEntry entry : catalog) {
                if (entry.installed == ext) listed = entry;
            }
            if (listed != null) {
                if (!unlistedOnly) list.add(listed);
                continue;
            }
            boolean allowed = HomeContentRegistry.allowed(this, ext);
            list.add(new StoreEntry(ext.label, ext.activity.getPackageName(),
                    getString(R.string.ext_meta_local_desc), ext.activity.getPackageName(),
                    allowed ? getString(R.string.home_content_allowed) : getString(R.string.home_content_not_allowed),
                    "", false, false, java.util.Collections.<ExtensionCatalog.Shot>emptyList(), ext));
        }
        return list;
    }

    private void renderGallery(boolean focusFirstCard) {
        // The catalogue arrives after the first frame: give the first card focus unless the user moved it.
        View current = getCurrentFocus();
        boolean hadGalleryFocus = focusFirstCard || galleryHost.hasFocus()
                || current == null || current.getId() == R.id.extRoot;
        galleryHost.removeAllViews();
        View firstFocusable = null;

        if (activeTab == Tab.MINE) {
            List<StoreEntry> locals = installedAsEntries(false);
            if (locals.isEmpty()) {
                galleryHost.addView(buildEmptyInstalledCard());
            } else {
                firstFocusable = addThreeColumnGrid(locals);
            }
        } else {
            List<StoreEntry> filtered = new ArrayList<>();
            for (StoreEntry entry : catalog) {
                if (activeTab == Tab.FEATURED
                        || (activeTab == Tab.OFFICIAL && entry.official)
                        || (activeTab == Tab.COMMUNITY && !entry.official)) filtered.add(entry);
            }
            if (filtered.isEmpty()) {
                galleryHost.addView(buildCatalogStatusCard());
            } else {
                firstFocusable = addThreeColumnGrid(filtered);
            }
            List<StoreEntry> locals = activeTab == Tab.FEATURED ? installedAsEntries(true) : null;
            if (locals != null && !locals.isEmpty()) {
                addSectionHeader(getString(R.string.ext_section_installed), String.valueOf(locals.size()));
                View firstLocal = addThreeColumnGrid(locals);
                if (firstFocusable == null) firstFocusable = firstLocal;
            }
        }

        if (hadGalleryFocus && firstFocusable != null) {
            firstFocusable.requestFocus();
        }
    }

    private void addSectionHeader(String titleText, String countText) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(28);
        lp.bottomMargin = dp(14);

        TextView heading = new TextView(this);
        heading.setText(titleText);
        heading.setTextColor(0xE8FFFFFF);
        heading.setTextSize(15.5f);
        heading.setTypeface(fontMedium);
        row.addView(heading, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView count = new TextView(this);
        count.setText(countText);
        count.setTextColor(0x66FFFFFF);
        count.setTextSize(12f);
        count.setTypeface(fontRegular);
        row.addView(count);

        galleryHost.addView(row, lp);
    }

    private View addThreeColumnGrid(List<StoreEntry> items) {
        View first = null;
        int cols = 3;
        for (int i = 0; i < items.size(); i += cols) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setClipChildren(false);
            row.setClipToPadding(false);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) rowLp.topMargin = dp(22);

            for (int c = 0; c < cols; c++) {
                int idx = i + c;
                LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (c > 0) cellLp.setMarginStart(dp(24));
                if (idx < items.size()) {
                    View card = buildAppleTvCard(items.get(idx));
                    if (first == null) first = card;
                    row.addView(card, cellLp);
                } else {
                    row.addView(new View(this), cellLp);
                }
            }
            galleryHost.addView(row, rowLp);
        }
        return first;
    }

    /**
     * Pure Apple TV gallery card: uncluttered 1.9:1 floating main-content poster on top,
     * with generous, airy typography floating cleanly underneath (no heavy boxed footer).
     */
    private View buildAppleTvCard(StoreEntry entry) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setClipChildren(false);
        cell.setClipToPadding(false);
        cell.setFocusable(true);
        cell.setClickable(true);
        CompatApi.disableDefaultFocusHighlight(cell);

        // Floating 1.9:1 pure main-content preview poster
        final float radius = dpF(16);
        FrameLayout poster = new Aspect19x10Frame(this);
        CompatApi.roundClip(poster, radius);
        CompatApi.elevation(poster, dpF(4));
        poster.addView(buildPoster(entry, entry.screenshots.isEmpty() ? null : entry.screenshots.get(0).url, 640),
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Subtle glass rim at rest, crisp luminous white rim on focus
        View idleRim = new View(this);
        idleRim.setBackground(strokeOnly(0x28FFFFFF, 16));
        poster.addView(idleRim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        View focusRim = createFocusRim(16);
        poster.addView(focusRim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Only show a clean floating status pill for locally active installed extensions
        if (entry.installed != null && HomeContentRegistry.allowed(this, entry.installed)) {
            poster.addView(buildActiveStatusBadge(), badgeParams(Gravity.TOP | Gravity.END, 10, 10));
        }

        cell.addView(poster, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Airy floating text block beneath the poster (Apple TV+ style)
        LinearLayout caption = new LinearLayout(this);
        caption.setOrientation(LinearLayout.VERTICAL);
        caption.setPadding(dp(4), 0, dp(4), 0);
        LinearLayout.LayoutParams capLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        capLp.topMargin = dp(11);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView name = new TextView(this);
        name.setText(entry.name);
        name.setTextColor(0xE8FFFFFF);
        name.setTextSize(14f);
        name.setTypeface(fontMedium);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        nameLp.setMarginEnd(dp(8));
        titleRow.addView(name, nameLp);
        caption.addView(titleRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        String sourcePrefix = entry.installed != null
                ? getString(R.string.ext_badge_installed)
                : (entry.official ? getString(R.string.ext_badge_official) : getString(R.string.ext_badge_community));
        TextView meta = new TextView(this);
        meta.setText(String.format(java.util.Locale.getDefault(), "%s · %s", sourcePrefix, entry.subtitle));
        meta.setTextColor(INK_MUTED);
        meta.setTextSize(11.5f);
        meta.setTypeface(fontRegular);
        meta.setMaxLines(1);
        meta.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        metaLp.topMargin = dp(4);
        caption.addView(meta, metaLp);

        cell.addView(caption, capLp);

        cell.setOnFocusChangeListener((v, focused) -> {
            focusRim.setVisibility(focused ? View.VISIBLE : View.INVISIBLE);
            idleRim.setVisibility(focused ? View.INVISIBLE : View.VISIBLE);
            CompatApi.elevation(poster, focused ? dpF(16) : dpF(4));
            name.setTextColor(focused ? 0xFFFFFFFF : 0xE8FFFFFF);
            meta.setTextColor(focused ? 0xB8FFFFFF : INK_MUTED);
            animateScale(poster, focused ? 1.045f : 1f);
            caption.animate().translationY(focused ? dpF(3f) : 0f)
                    .setDuration(animateFocus ? 160 : 0).start();
        });
        cell.setOnClickListener(v -> showDetailDialog(entry));
        return cell;
    }

    /**
     * A real screenshot from the catalogue, cropped to fill; an installed app the catalogue does not list
     * shows its own TV banner or icon instead. Nothing is drawn as a stand-in for missing artwork.
     */
    private View buildPoster(StoreEntry entry, String url, int widthPx) {
        FrameLayout frame = new FrameLayout(this);
        frame.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF1A1F2B, 0xFF10131A}));
        ImageView image = new ImageView(this);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (url != null) {
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            frame.addView(image, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            loadScreenshot(url, widthPx, image);
            return frame;
        }
        Drawable art = null;
        boolean banner = false;
        if (entry.installed != null) {
            android.content.pm.PackageManager pm = getPackageManager();
            try {
                if (android.os.Build.VERSION.SDK_INT >= 21) {
                    art = pm.getActivityBanner(entry.installed.activity);
                    if (art == null) art = pm.getApplicationBanner(entry.installed.activity.getPackageName());
                }
                banner = art != null;
                if (art == null) art = pm.getActivityIcon(entry.installed.activity);
            } catch (Exception | LinkageError missing) {
                art = null;
            }
        }
        if (art == null) return frame;
        image.setImageDrawable(art);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        FrameLayout.LayoutParams lp = banner
                ? new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                : new FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER);
        frame.addView(image, lp);
        return frame;
    }

    private void loadScreenshot(String url, int widthPx, ImageView target) {
        String key = url + "@" + widthPx;
        target.setTag(key);
        Bitmap cached = screenshots.get(key);
        if (cached != null) { target.setImageBitmap(cached); return; }
        ExtensionCatalog source = catalogSource;
        LruCache<String, Bitmap> cache = screenshots;
        PageCallbacks<HomeContentSettingsActivity> ui = callbacks;
        java.lang.ref.WeakReference<ImageView> view = new java.lang.ref.WeakReference<>(target);
        try {
            imageLoader.execute(() -> {
                Bitmap bitmap = cache.get(key);
                try {
                    if (bitmap == null) bitmap = source.screenshot(url, widthPx);
                } catch (Exception failed) {
                    android.util.Log.w("GenTV.Extensions", "Screenshot unavailable", failed);
                    return;
                }
                Bitmap ready = bitmap;
                ui.post(page -> {
                    ImageView image = view.get();
                    if (image == null || !key.equals(image.getTag())) return;
                    page.screenshots.put(key, ready);
                    image.setAlpha(0f);
                    image.setImageBitmap(ready);
                    image.animate().alpha(1f).setDuration(page.animateFocus ? 180 : 0).start();
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException closed) { /* Closing page. */ }
    }

    private void showScreenshot(StoreEntry entry, int index, FrameLayout container, TextView caption) {
        String url = index < entry.screenshots.size() ? entry.screenshots.get(index).url : null;
        container.removeAllViews();
        container.addView(buildPoster(entry, url, 1100), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        String text = url == null ? "" : entry.screenshots.get(index).caption;
        caption.setText(text);
        caption.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    /** Loading, unreachable or empty catalogue: say so plainly instead of showing sample entries. */
    private View buildCatalogStatusCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        card.setPadding(dp(40), dp(40), dp(40), dp(40));
        card.setBackground(QuickSettingsGlass.surface(dpF(24), dpF(1), true));

        TextView title = new TextView(this);
        title.setText(catalogState == CatalogState.LOADING ? R.string.ext_catalog_loading
                : catalogState == CatalogState.UNAVAILABLE ? R.string.ext_catalog_unavailable
                : R.string.ext_catalog_empty);
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(16f);
        title.setTypeface(fontMedium);
        title.setGravity(Gravity.CENTER);
        card.addView(title);

        if (catalogState == CatalogState.UNAVAILABLE) {
            TextView hint = new TextView(this);
            hint.setText(R.string.ext_catalog_unavailable_hint);
            hint.setTextColor(INK_MUTED);
            hint.setTextSize(13f);
            hint.setTypeface(fontRegular);
            hint.setLineSpacing(dpF(3), 1f);
            hint.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                    dp(460), ViewGroup.LayoutParams.WRAP_CONTENT);
            hLp.topMargin = dp(10);
            card.addView(hint, hLp);

            TextView retry = dialogPillButton(R.string.ext_catalog_retry, true);
            retry.setPadding(dp(26), 0, dp(26), 0);
            retry.setOnClickListener(v -> {
                catalogState = CatalogState.LOADING;
                renderGallery(false);
                loadCatalog();
            });
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
            rLp.topMargin = dp(18);
            card.addView(retry, rLp);
        }

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(18);
        card.setLayoutParams(lp);
        return card;
    }

    private View buildEmptyInstalledCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        card.setPadding(dp(40), dp(44), dp(40), dp(44));
        card.setBackground(QuickSettingsGlass.surface(dpF(24), dpF(1), true));

        FrameLayout iconWrap = new FrameLayout(this);
        iconWrap.setBackground(circleShape(0x18FFFFFF, 0x22FFFFFF));
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_qs_extensions);
        CompatApi.imageTint(icon, ColorStateList.valueOf(INK_LIGHT));
        iconWrap.addView(icon, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        card.addView(iconWrap, new LinearLayout.LayoutParams(dp(50), dp(50)));

        TextView title = new TextView(this);
        title.setText(R.string.home_content_empty);
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(16f);
        title.setTypeface(fontMedium);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = dp(16);
        card.addView(title, tLp);

        TextView hint = new TextView(this);
        hint.setText(R.string.ext_empty_mine_hint);
        hint.setTextColor(INK_MUTED);
        hint.setTextSize(13f);
        hint.setTypeface(fontRegular);
        hint.setLineSpacing(dpF(3), 1f);
        hint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                dp(460), ViewGroup.LayoutParams.WRAP_CONTENT);
        hLp.topMargin = dp(10);
        card.addView(hint, hLp);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(18);
        card.setLayoutParams(lp);
        return card;
    }

    /** Airy Apple smoked-glass Extension Detail Sheet (left info & CTA, right large 1.9:1 preview). */
    private void showDetailDialog(StoreEntry entry) {
        View previousFocus = getCurrentFocus();
        Dialog dialog = new TvDialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.HORIZONTAL);
        sheet.setClipChildren(false);
        sheet.setClipToPadding(false);
        sheet.setPadding(dp(30), dp(28), dp(30), dp(28));
        sheet.setBackground(QuickSettingsGlass.dialogSurface(dpF(28), dpF(1)));

        // Left column: identity, source and version, description, tags, CTA buttons
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setClipChildren(false);
        left.setClipToPadding(false);

        LinearLayout identity = new LinearLayout(this);
        identity.setOrientation(LinearLayout.HORIZONTAL);
        identity.setGravity(Gravity.CENTER_VERTICAL);
        identity.addView(buildAppIconBadge(entry, 13), new LinearLayout.LayoutParams(dp(50), dp(50)));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tcLp.setMarginStart(dp(14));

        TextView name = new TextView(this);
        name.setText(entry.name);
        name.setTextColor(0xFFFFFFFF);
        name.setTextSize(20f);
        name.setTypeface(fontMedium);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.END);
        titleCol.addView(name);

        TextView author = new TextView(this);
        author.setText(entry.author);
        author.setTextColor(INK_MUTED);
        author.setTextSize(12.5f);
        author.setTypeface(fontRegular);
        author.setMaxLines(1);
        author.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        aLp.topMargin = dp(3);
        titleCol.addView(author, aLp);
        identity.addView(titleCol, tcLp);
        left.addView(identity, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout metaRow = new LinearLayout(this);
        metaRow.setOrientation(LinearLayout.HORIZONTAL);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);
        metaRow.addView(buildSourceBadge(entry));

        if (!entry.versionName.isEmpty()) {
            TextView version = new TextView(this);
            version.setText(getString(R.string.ext_meta_version, entry.versionName));
            version.setTextColor(INK_SOFT);
            version.setTextSize(12f);
            version.setTypeface(fontMedium);
            version.setSingleLine(true);
            LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            vLp.setMarginStart(dp(12));
            metaRow.addView(version, vLp);
        }
        LinearLayout.LayoutParams rrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rrLp.topMargin = dp(16);
        left.addView(metaRow, rrLp);

        TextView desc = new TextView(this);
        desc.setText(entry.description);
        desc.setTextColor(0xD2FFFFFF);
        desc.setTextSize(13f);
        desc.setTypeface(fontRegular);
        desc.setLineSpacing(dpF(4), 1f);
        desc.setMaxLines(entry.repository != null ? 3 : 6);
        desc.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams descLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        descLp.topMargin = dp(14);
        left.addView(desc, descLp);

        TextView tags = new TextView(this);
        tags.setText(entry.tags);
        tags.setTextColor(0x99FFFFFF);
        tags.setTextSize(11f);
        tags.setTypeface(fontMedium);
        tags.setPadding(dp(11), dp(6), dp(11), dp(6));
        tags.setBackground(roundRect(0x12FFFFFF, 0x18FFFFFF, 10));
        LinearLayout.LayoutParams tagsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tagsLp.topMargin = dp(14);
        left.addView(tags, tagsLp);

        if (entry.repository != null) left.addView(buildRepositoryBlock(entry), blockParams(14));

        TextView primaryFocus;
        if (entry.installed != null) {
            HomeContentRegistry.Extension ext = entry.installed;
            boolean allowed = HomeContentRegistry.allowed(this, ext);
            TextView permBtn = dialogPillButton(
                    allowed ? R.string.ext_action_revoke : R.string.ext_action_allow, true);
            permBtn.setOnClickListener(v -> {
                if (childBlocked) {
                    Toast.makeText(this, R.string.home_content_child_disabled, Toast.LENGTH_SHORT).show();
                    return;
                }
                if (allowed) {
                    ProductEvents.send(this, "extension", "step", "revoke");
                    HomeContentRegistry.allow(this, ext, false);
                    dialog.dismiss();
                    rebuildCatalog();
                    renderGallery(false);
                } else {
                    dialog.dismiss();
                    showConsentDialog(ext);
                }
            });
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
            pLp.topMargin = dp(18);
            left.addView(permBtn, pLp);

            TextView openBtn = dialogPillButton(R.string.ext_action_open_app, false);
            openBtn.setOnClickListener(v -> {
                dialog.dismiss();
                try {
                    startActivity(new Intent(Intent.ACTION_MAIN)
                            .setComponent(ext.activity)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (ActivityNotFoundException | SecurityException e) {
                    Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
                }
            });
            LinearLayout.LayoutParams oLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
            oLp.topMargin = dp(10);
            left.addView(openBtn, oLp);
            primaryFocus = permBtn;
        } else if (entry.apk != null) {
            TextView notice = new TextView(this);
            notice.setText(entry.repository != null
                    ? getString(R.string.ext_install_notice_community, Formatter.formatShortFileSize(this, entry.apk.size))
                    : getString(R.string.ext_install_notice_official, Formatter.formatShortFileSize(this, entry.apk.size)));
            notice.setTextColor(0x88FFFFFF);
            notice.setTextSize(10.5f);
            notice.setTypeface(fontRegular);
            notice.setLineSpacing(dpF(2.5f), 1f);
            left.addView(notice, blockParams(12));

            TextView installBtn = dialogPillButton(R.string.ext_action_install, true);
            installBtn.setOnClickListener(v -> {
                if (childBlocked) {
                    Toast.makeText(this, R.string.home_content_child_disabled, Toast.LENGTH_SHORT).show();
                    return;
                }
                dialog.dismiss();
                startInstall(entry);
            });
            LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
            iLp.topMargin = dp(12);
            left.addView(installBtn, iLp);
            primaryFocus = installBtn;
        } else {
            TextView notice = new TextView(this);
            notice.setText(R.string.ext_catalog_notice);
            notice.setTextColor(0x88FFFFFF);
            notice.setTextSize(10.5f);
            notice.setTypeface(fontRegular);
            notice.setLineSpacing(dpF(2.5f), 1f);
            LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nLp.topMargin = dp(16);
            left.addView(notice, nLp);

            TextView closeBtn = dialogPillButton(R.string.ext_action_coming_soon, true);
            closeBtn.setOnClickListener(v -> dialog.dismiss());
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
            cLp.topMargin = dp(14);
            left.addView(closeBtn, cLp);
            primaryFocus = closeBtn;
        }

        // Include the full text and button stack when measuring the sheet.
        // MATCH_PARENT lets the preview determine its height and cuts off the CTA.
        sheet.addView(left, new LinearLayout.LayoutParams(dp(272), ViewGroup.LayoutParams.WRAP_CONTENT));

        // Right column: Large pure 1.9:1 main-content preview + 3-step onboarding strip
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rightLp.setMarginStart(dp(26));

        FrameLayout bigPreview = new Aspect19x10Frame(this);
        final float previewR = dpF(18);
        CompatApi.roundClip(bigPreview, previewR);
        FrameLayout bigImage = new FrameLayout(this);
        bigPreview.addView(bigImage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        View bigBorder = new View(this);
        bigBorder.setBackground(strokeOnly(0x38FFFFFF, 18));
        bigPreview.addView(bigBorder, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        right.addView(bigPreview, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView previewCaption = new TextView(this);
        previewCaption.setTextColor(0x78FFFFFF);
        previewCaption.setTextSize(11f);
        previewCaption.setTypeface(fontRegular);
        previewCaption.setGravity(Gravity.CENTER);
        previewCaption.setSingleLine(true);
        previewCaption.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams capLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        capLp.topMargin = dp(12);
        right.addView(previewCaption, capLp);
        showScreenshot(entry, 0, bigImage, previewCaption);

        if (entry.screenshots.size() > 1) {
            LinearLayout thumbs = new LinearLayout(this);
            thumbs.setOrientation(LinearLayout.HORIZONTAL);
            thumbs.setGravity(Gravity.CENTER);
            thumbs.setClipChildren(false);
            thumbs.setClipToPadding(false);
            for (int i = 0; i < entry.screenshots.size(); i++) {
                final int index = i;
                FrameLayout thumb = new FrameLayout(this);
                thumb.setFocusable(true);
                thumb.setClickable(true);
                CompatApi.disableDefaultFocusHighlight(thumb);
                CompatApi.roundClip(thumb, dpF(8));
                thumb.addView(buildPoster(entry, entry.screenshots.get(i).url, 240), new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                View rim = createFocusRim(8);
                thumb.addView(rim, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                thumb.setOnFocusChangeListener((v, focused) -> {
                    rim.setVisibility(focused ? View.VISIBLE : View.INVISIBLE);
                    animateScale(thumb, focused ? 1.06f : 1f);
                    if (focused) showScreenshot(entry, index, bigImage, previewCaption);
                });
                thumb.setOnClickListener(v -> showScreenshot(entry, index, bigImage, previewCaption));
                LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(dp(76), dp(40));
                if (i > 0) tLp.setMarginStart(dp(10));
                thumbs.addView(thumb, tLp);
            }
            LinearLayout.LayoutParams thumbsLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            thumbsLp.topMargin = dp(10);
            right.addView(thumbs, thumbsLp);
        }

        LinearLayout steps = new LinearLayout(this);
        steps.setOrientation(LinearLayout.HORIZONTAL);
        steps.setGravity(Gravity.CENTER);
        steps.setPadding(dp(14), dp(11), dp(14), dp(11));
        steps.setBackground(roundRect(0x10FFFFFF, 0x16FFFFFF, 14));
        steps.addView(stepText(R.string.ext_step_install));
        steps.addView(stepArrow());
        steps.addView(stepText(R.string.ext_step_dock));
        steps.addView(stepArrow());
        steps.addView(stepText(R.string.ext_step_allow));
        LinearLayout.LayoutParams stepsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stepsLp.topMargin = dp(14);
        right.addView(steps, stepsLp);

        sheet.addView(right, rightLp);

        dialog.setContentView(sheet);
        dialog.setOnDismissListener(d -> {
            if (previousFocus != null) previousFocus.requestFocus();
        });
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setDimAmount(0.58f);
            int available = getResources().getDisplayMetrics().widthPixels - dp(64);
            window.setLayout(Math.min(available, dp(756)), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
        primaryFocus.requestFocus();
    }

    /** Signer-bound GHCP 1 permission confirmation in matching Apple smoked-glass style. */
    private void showConsentDialog(HomeContentRegistry.Extension ext) {
        View previousFocus = getCurrentFocus();
        Dialog dialog = new TvDialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setGravity(Gravity.CENTER_HORIZONTAL);
        container.setClipChildren(false);
        container.setClipToPadding(false);
        container.setPadding(dp(28), dp(26), dp(28), dp(24));
        container.setBackground(QuickSettingsGlass.dialogSurface(dpF(26), dpF(1)));

        TextView title = new TextView(this);
        title.setText(getString(R.string.home_content_allow_title, ext.label));
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(17.5f);
        title.setTypeface(fontMedium);
        title.setGravity(Gravity.CENTER);
        container.addView(title);

        TextView body = new TextView(this);
        body.setText(R.string.home_content_consent);
        body.setTextColor(0xC8FFFFFF);
        body.setTextSize(13f);
        body.setTypeface(fontRegular);
        body.setLineSpacing(dpF(3.5f), 1f);
        body.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = dp(14);
        container.addView(body, bLp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setClipChildren(false);
        actions.setClipToPadding(false);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        aLp.topMargin = dp(22);

        TextView cancel = dialogPillButton(android.R.string.cancel, false);
        cancel.setOnClickListener(v -> dialog.dismiss());
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        cLp.setMarginEnd(dp(12));
        actions.addView(cancel, cLp);

        TextView allow = dialogPillButton(R.string.home_content_allow, true);
        allow.setOnClickListener(v -> {
            ProductEvents.send(this, "extension", "step", "allow");
            HomeContentRegistry.allow(this, ext, true);
            dialog.dismiss();
            rebuildCatalog();
            renderGallery(false);
        });
        actions.addView(allow, new LinearLayout.LayoutParams(0, dp(42), 1f));
        container.addView(actions, aLp);

        dialog.setContentView(container);
        dialog.setOnDismissListener(d -> {
            if (previousFocus != null) previousFocus.requestFocus();
        });
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setDimAmount(0.58f);
            int available = getResources().getDisplayMetrics().widthPixels - dp(64);
            window.setLayout(Math.min(available, dp(428)), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
        allow.requestFocus();
    }

    private TextView stepText(int res) {
        TextView tv = new TextView(this);
        tv.setText(res);
        tv.setTextColor(INK_SOFT);
        tv.setTextSize(11f);
        tv.setTypeface(fontMedium);
        tv.setSingleLine(true);
        return tv;
    }

    private ImageView stepArrow() {
        ImageView arrow = new ImageView(this);
        arrow.setImageResource(R.drawable.ic_qs_chevron);
        CompatApi.imageTint(arrow, ColorStateList.valueOf(0x55FFFFFF));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(13), dp(13));
        lp.setMargins(dp(10), 0, dp(10), 0);
        arrow.setLayoutParams(lp);
        return arrow;
    }

    private LinearLayout.LayoutParams blockParams(int topMarginDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(topMarginDp);
        return params;
    }

    /** Where a community app comes from: its GitHub address, then what the repository says about itself. */
    private View buildRepositoryBlock(StoreEntry entry) {
        ExtensionCatalog.Repository repo = entry.repository;
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setPadding(dp(12), dp(9), dp(12), dp(10));
        block.setBackground(roundRect(0x0FFFFFFF, 0x18FFFFFF, 12));

        TextView address = new TextView(this);
        address.setText(getString(R.string.ext_repo_address, repo.url.substring("https://".length())));
        address.setTextColor(INK_LIGHT);
        address.setTextSize(11.5f);
        address.setTypeface(fontMedium);
        address.setSingleLine(true);
        // Owner and repository end the address, so the middle gives way first.
        address.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        block.addView(address);

        if (!repo.description.isEmpty()) {
            TextView about = repositoryLine(repo.description, 0xB3FFFFFF);
            about.setMaxLines(2);
            block.addView(about, blockParams(4));
        }
        List<String> facts = new ArrayList<>();
        if (repo.detailed) facts.add(getString(R.string.ext_repo_stats, repo.stars, repo.forks));
        if (!repo.license.isEmpty()) facts.add(getString(R.string.ext_repo_license, repo.license));
        if (repo.pushedAt.length() >= 10) facts.add(getString(R.string.ext_repo_updated, repo.pushedAt.substring(0, 10)));
        if (!facts.isEmpty()) block.addView(repositoryLine(TextUtils.join(" · ", facts), INK_MUTED), blockParams(4));
        if (entry.apk != null) {
            String version = entry.apk.versionName.isEmpty() ? entry.apk.fileName : entry.apk.versionName;
            String release = entry.apk.publishedAt.length() >= 10
                    ? getString(R.string.ext_repo_release_dated, version, entry.apk.publishedAt.substring(0, 10))
                    : getString(R.string.ext_repo_release, version);
            block.addView(repositoryLine(release + " · " + Formatter.formatShortFileSize(this, entry.apk.size),
                    INK_MUTED), blockParams(2));
        } else if (!repo.detailed) {
            block.addView(repositoryLine(getString(R.string.ext_repo_unavailable), INK_MUTED), blockParams(4));
        }
        return block;
    }

    private TextView repositoryLine(String text, int color) {
        TextView line = new TextView(this);
        line.setText(text);
        line.setTextColor(color);
        line.setTextSize(10.5f);
        line.setTypeface(fontRegular);
        line.setSingleLine(true);
        line.setEllipsize(TextUtils.TruncateAt.END);
        return line;
    }

    /**
     * Downloads the catalogue's APK, checks its size, SHA-256, package and signing certificate against the entry,
     * then installs it through a package session. A failed check deletes the file.
     */
    private void startInstall(StoreEntry entry) {
        if (installDialog != null || destroyed) return;
        ProductEvents.send(this, "extension", "step", "download", "result", "start", "source", entry.official ? "official" : "community");
        if (Build.VERSION.SDK_INT < 21) {
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
            return;
        }
        // Android 8+ asks once per installing app. Ask before downloading, not after a large download is blocked;
        // a verified file stays cached, so the next press installs at once.
        // Some firmware (Dangbei, for one) removes that settings page: then download anyway, so the verified file
        // is ready the moment the permission is granted some other way.
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            Intent allow = new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    android.net.Uri.parse("package:" + getPackageName()));
            if (allow.resolveActivity(getPackageManager()) != null) {
                Toast.makeText(this, R.string.ext_install_permission, Toast.LENGTH_LONG).show();
                ProductEvents.send(this, "extension", "step", "download", "result", "needs_permission");
                try {
                    startActivity(allow);
                    return;
                } catch (ActivityNotFoundException | SecurityException unavailable) {
                    // Fall through to the download.
                }
            }
        }
        ExtensionCatalog.Apk listed = entry.apk;
        ShareCodeApkRepository.Apk apk;
        try {
            apk = ShareCodeApkRepository.pinned(listed.fileName, listed.size, listed.sha256, new URL(listed.url));
        } catch (IOException invalid) {
            Toast.makeText(this, R.string.ext_install_failed, Toast.LENGTH_LONG).show();
            return;
        }
        Dialog dialog = new TvDialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        View content = getLayoutInflater().inflate(R.layout.share_code_download_dialog, null);
        content.setBackground(QuickSettingsGlass.dialogSurface(dp(26), dp(1)));
        dialog.setContentView(content);
        TextView fileName = content.findViewById(R.id.share_download_name);
        fileName.setTypeface(fontMedium);
        fileName.setText(entry.name);
        ImageView icon = content.findViewById(R.id.share_download_icon);
        icon.setImageResource(R.drawable.ic_qs_extensions);
        ProgressBar progress = content.findViewById(R.id.share_download_progress);
        TextView status = content.findViewById(R.id.share_download_status);
        status.setText(entry.repository != null
                ? getString(R.string.ext_install_from, entry.repository.fullName)
                : getString(R.string.ext_install_downloading));
        TextView percentage = content.findViewById(R.id.share_download_percentage);
        percentage.setTypeface(fontMedium);
        NumberFormat percent = NumberFormat.getPercentInstance();
        percentage.setText(percent.format(0));
        TextView cancel = content.findViewById(R.id.share_download_cancel);
        cancel.setTypeface(fontMedium);
        CompatApi.disableDefaultFocusHighlight(cancel);
        cancel.setTextColor(new ColorStateList(new int[][]{{android.R.attr.state_focused}, {}},
                new int[]{INK_DARK, INK_LIGHT}));
        cancel.setOnClickListener(v -> dialog.dismiss());
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(window -> {
            if (installDialog != dialog) return;
            installDialog = null;
            if (installTask != null) installTask.cancel(true);
            installTask = null;
        });
        // The OK press that opened this dialog must not also activate Cancel when it is released.
        long openedAt = SystemClock.uptimeMillis();
        dialog.setOnKeyListener((window, key, event) -> (key == android.view.KeyEvent.KEYCODE_DPAD_CENTER
                || key == android.view.KeyEvent.KEYCODE_ENTER) && event.getDownTime() <= openedAt);
        installDialog = dialog;
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setDimAmount(0.42f);
            int available = getResources().getDisplayMetrics().widthPixels - dp(48);
            window.setLayout(Math.min(available, dp(380)), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
        cancel.requestFocus();

        Context app = getApplicationContext();
        File target = new File(new File(getCacheDir(), "gen-extensions-apk"), listed.sha256 + ".apk");
        String total = Formatter.formatShortFileSize(this, listed.size);
        PageCallbacks<HomeContentSettingsActivity> ui = callbacks;
        installTask = installWorker.submit(() -> {
            try {
                ShareCodeApkRepository.download(apk, target, new ShareCodeApkRepository.Progress() {
                    @Override public void update(int value, long received) {
                        ui.post(page -> {
                            if (page.installDialog != dialog) return;
                            progress.setIndeterminate(false);
                            progress.setProgress(value);
                            percentage.setText(percent.format(value / 100.0));
                            status.setText(page.getString(R.string.share_code_download_progress,
                                    Formatter.formatShortFileSize(page, received), total));
                        });
                    }

                    @Override public void reconnecting(int attempt, int maximum) {
                        ui.post(page -> {
                            if (page.installDialog == dialog) status.setText(page.getString(
                                    R.string.share_code_download_reconnecting, attempt, maximum));
                        });
                    }
                });
                if (!matchesCatalog(app, target, entry.packageName, listed.certificate)) {
                    ProductEvents.send(app, "extension", "step", "download", "result", "fail", "reason", "package_mismatch");
                    ShareCodeApkRepository.deleteCachedApk(target);
                    ui.post(page -> page.closeInstallDialog(dialog, R.string.ext_install_invalid));
                    return;
                }
                ui.post(page -> {
                    if (page.installDialog != dialog) return;
                    status.setText(R.string.ext_install_opening);
                    page.installingPackage = entry.packageName;
                    page.installingFile = target;
                });
                ProductEvents.send(app, "extension", "step", "download", "result", "ok");
                ApkSessionInstaller.commit(app, target, ACTION_INSTALL_RESULT);
            } catch (IOException | RuntimeException error) {
                if (Thread.currentThread().isInterrupted()) {
                    ProductEvents.send(app, "extension", "step", "download", "result", "cancelled");
                    return;
                }
                ProductEvents.send(app, "extension", "step", "download", "result", "fail",
                        "reason", ShareCodeActivity.downloadFailure(error));
                Log.w(TAG, "Extension download failed", error);
                ui.post(page -> page.closeInstallDialog(dialog, R.string.ext_install_failed));
            }
        });
    }

    /** The downloaded archive must be the catalogue's package, signed by the catalogue's certificate. */
    @SuppressWarnings("deprecation")
    static boolean matchesCatalog(Context context, File apk, String packageName, String certificate) {
        PackageInfo archive = context.getPackageManager().getPackageArchiveInfo(apk.getPath(),
                PackageManager.GET_SIGNATURES);
        if (archive == null || !packageName.equals(archive.packageName)
                || archive.signatures == null || archive.signatures.length != 1) return false;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(archive.signatures[0].toByteArray());
            return certificate.equals(UpdatePackage.hex(digest));
        } catch (java.security.NoSuchAlgorithmException unavailable) {
            return false;
        }
    }

    private void closeInstallDialog(Dialog dialog, int message) {
        if (installDialog != dialog) return;
        installTask = null;
        installDialog = null;
        dialog.dismiss();
        if (message != 0) Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    /** 0: installed; -1: the person declined; otherwise a message to show. Clears the downloaded file either way. */
    private void finishInstall(int result) {
        File file = installingFile;
        String pkg = installingPackage;
        installingFile = null;
        installingPackage = null;
        if (file != null) installWorker.execute(() -> ShareCodeApkRepository.deleteCachedApk(file));
        Dialog dialog = installDialog;
        installTask = null;
        installDialog = null;
        if (dialog != null) dialog.dismiss();
        if (result == 0 && pkg != null) {
            Toast.makeText(this, getString(R.string.ext_install_done, appLabel(pkg)), Toast.LENGTH_SHORT).show();
        } else if (result > 0) {
            Toast.makeText(this, result, Toast.LENGTH_LONG).show();
        }
    }

    private CharSequence appLabel(String pkg) {
        try {
            return getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg, 0));
        } catch (PackageManager.NameNotFoundException gone) {
            return pkg;
        }
    }

    private TextView dialogPillButton(int labelRes, boolean emphasized) {
        TextView button = new TextView(this);
        button.setText(labelRes);
        button.setTextSize(13.5f);
        button.setTypeface(fontMedium);
        button.setGravity(Gravity.CENTER);
        button.setSingleLine(true);
        button.setFocusable(true);
        button.setClickable(true);
        CompatApi.disableDefaultFocusHighlight(button);
        button.setTextColor(INK_LIGHT);
        button.setBackground(pillSurface(emphasized ? 0x24FFFFFF : 0x12FFFFFF, 0x22FFFFFF, 21));
        button.setOnFocusChangeListener((v, focused) -> {
            button.setTextColor(focused ? INK_DARK : INK_LIGHT);
            CompatApi.elevation(button, focused ? dpF(8) : 0f);
            animateScale(button, focused ? 1.03f : 1f);
        });
        return button;
    }

    /** The installed app's own icon, or a neutral extension glyph for an app not on this TV. */
    private View buildAppIconBadge(StoreEntry entry, int radiusDp) {
        FrameLayout box = new FrameLayout(this);
        Drawable appIcon = null;
        if (entry.installed != null) {
            try {
                appIcon = getPackageManager().getActivityIcon(entry.installed.activity);
            } catch (Exception | LinkageError missing) {
                appIcon = null;
            }
        }
        if (appIcon != null) {
            ImageView icon = new ImageView(this);
            icon.setImageDrawable(appIcon);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            box.addView(icon, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            return box;
        }
        box.setBackground(roundRect(0x1FFFFFFF, 0x38FFFFFF, radiusDp));
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_qs_extensions);
        CompatApi.imageTint(icon, ColorStateList.valueOf(INK_LIGHT));
        box.addView(icon, new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER));
        return box;
    }

    private TextView buildSourceBadge(StoreEntry entry) {
        TextView badge = new TextView(this);
        if (entry.installed != null) {
            badge.setText(R.string.ext_badge_installed);
            badge.setBackground(roundRect(0x99123B2D, 0x554CD98B, 9));
            badge.setTextColor(0xFF9BF0C0);
        } else if (entry.official) {
            badge.setText(R.string.ext_badge_official);
            badge.setBackground(roundRect(0x9912325C, 0x556CC4FF, 9));
            badge.setTextColor(0xFFC9E9FF);
        } else {
            badge.setText(R.string.ext_badge_community);
            badge.setBackground(roundRect(0x99131722, 0x38FFFFFF, 9));
            badge.setTextColor(0xE0FFFFFF);
        }
        badge.setTextSize(10.5f);
        badge.setTypeface(fontMedium);
        badge.setPadding(dp(9), dp(4), dp(9), dp(4));
        badge.setSingleLine(true);
        return badge;
    }

    private View buildActiveStatusBadge() {
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(8), dp(3), dp(9), dp(3));
        pill.setBackground(roundRect(0xB30E261E, 0x664CD98B, 9));

        View dot = new View(this);
        dot.setBackground(circleShape(EMERALD, 0));
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dp(5), dp(5));
        dLp.setMarginEnd(dp(5));
        pill.addView(dot, dLp);

        TextView label = new TextView(this);
        label.setText(R.string.ext_badge_enabled);
        label.setTextColor(0xFFB4F6D1);
        label.setTextSize(10f);
        label.setTypeface(fontMedium);
        pill.addView(label);
        return pill;
    }

    private View createFocusRim(int radiusDp) {
        View rim = new View(this);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(0x00000000);
        shape.setCornerRadius(dpF(radiusDp));
        shape.setStroke(Math.max(2, Math.round(dpF(2.2f))), FOCUS_WHITE);
        rim.setBackground(shape);
        rim.setVisibility(View.INVISIBLE);
        return rim;
    }

    private FrameLayout.LayoutParams badgeParams(int gravity, int marginH, int marginV) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, gravity);
        lp.setMargins(dp(marginH), dp(marginV), dp(marginH), dp(marginV));
        return lp;
    }


    private void animateScale(View view, float target) {
        if (!animateFocus) {
            view.setScaleX(target);
            view.setScaleY(target);
            return;
        }
        springAxis(view, DynamicAnimation.SCALE_X, R.id.extRoot, target);
        springAxis(view, DynamicAnimation.SCALE_Y, R.id.extContent, target);
    }

    private void springAxis(View view, DynamicAnimation.ViewProperty property, int tagKey, float target) {
        Object existing = view.getTag(tagKey);
        SpringAnimation anim;
        if (existing instanceof SpringAnimation) {
            anim = (SpringAnimation) existing;
        } else {
            anim = new SpringAnimation(view, property, target);
            anim.setSpring(new SpringForce(target).setDampingRatio(0.74f).setStiffness(480f));
            view.setTag(tagKey, anim);
        }
        anim.animateToFinalPosition(target);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private float dpF(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private GradientDrawable roundRect(int fillColor, int borderColor, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fillColor);
        shape.setCornerRadius(dpF(radiusDp));
        if (borderColor != 0) {
            shape.setStroke(Math.max(1, Math.round(dpF(0.75f))), borderColor);
        }
        return shape;
    }

    private GradientDrawable strokeOnly(int borderColor, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(0x00000000);
        shape.setCornerRadius(dpF(radiusDp));
        shape.setStroke(Math.max(1, Math.round(dpF(1f))), borderColor);
        return shape;
    }

    private GradientDrawable circleShape(int fillColor, int borderColor) {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.OVAL);
        shape.setColor(fillColor);
        if (borderColor != 0) {
            shape.setStroke(Math.max(1, Math.round(dpF(0.75f))), borderColor);
        }
        return shape;
    }

    private StateListDrawable pillSurface(int idleFill, int idleBorder, int radiusDp) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, roundRect(FOCUS_WHITE, 0, radiusDp));
        states.addState(new int[]{android.R.attr.state_pressed}, roundRect(0xDDFFFFFF, 0, radiusDp));
        states.addState(new int[]{}, roundRect(idleFill, idleBorder, radiusDp));
        return states;
    }

    /** Frame container locked to an Apple TV widescreen 1.9:1 main-content ratio (19:10). */
    private static final class Aspect19x10Frame extends FrameLayout {
        Aspect19x10Frame(android.content.Context context) {
            super(context);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int width = MeasureSpec.getSize(widthMeasureSpec);
            if (width > 0) {
                int height = Math.round(width * 10f / 19f);
                super.onMeasure(
                        MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
            } else {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            }
        }
    }

    /** Deep cinema-grade Apple obsidian backdrop with subtle ambient top-right sapphire glow. */
    private static final class AmbientBackdropDrawable extends Drawable {
        private final Paint base = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowTop = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowBottom = new Paint(Paint.ANTI_ALIAS_FLAG);

        @Override
        protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            float w = Math.max(1f, bounds.width());
            float h = Math.max(1f, bounds.height());
            base.setShader(new LinearGradient(0f, 0f, 0f, h,
                    0xFF0A0D14, 0xFF06080C, Shader.TileMode.CLAMP));
            glowTop.setShader(new RadialGradient(w * 0.82f, h * 0.08f, w * 0.56f,
                    0x2A255294, 0x000A0D14, Shader.TileMode.CLAMP));
            glowBottom.setShader(new RadialGradient(w * 0.14f, h * 0.88f, w * 0.46f,
                    0x183D2E6B, 0x0006080C, Shader.TileMode.CLAMP));
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            canvas.drawRect(b, base);
            canvas.drawRect(b, glowTop);
            canvas.drawRect(b, glowBottom);
        }

        @Override
        public void setAlpha(int alpha) {
            base.setAlpha(alpha);
            glowTop.setAlpha(alpha);
            glowBottom.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            base.setColorFilter(colorFilter);
            glowTop.setColorFilter(colorFilter);
            glowBottom.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.OPAQUE;
        }
    }
}
