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
import android.graphics.Color;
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
import android.view.KeyEvent;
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
    private static final int ACCENT = 0xFFAFC4FF;
    private static final int PAGE_INK = 0xFF07090D;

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
        /** What the app shows on Home when its icon is focused (catalogue entries only). */
        final List<String> homeShows;
        final HomeContentRegistry.Extension installed;
        final String packageName;
        final ExtensionCatalog.Repository repository;
        final ExtensionCatalog.Apk apk;

        StoreEntry(String name, String subtitle, String description, String author, String tags,
                   String versionName, boolean official, boolean listed,
                   List<ExtensionCatalog.Shot> screenshots, HomeContentRegistry.Extension installed) {
            this(name, subtitle, description, author, tags, versionName, official, listed, screenshots,
                    java.util.Collections.<String>emptyList(), installed,
                    installed == null ? "" : installed.activity.getPackageName(), null, null);
        }

        StoreEntry(String name, String subtitle, String description, String author, String tags,
                   String versionName, boolean official, boolean listed,
                   List<ExtensionCatalog.Shot> screenshots, List<String> homeShows,
                   HomeContentRegistry.Extension installed,
                   String packageName, ExtensionCatalog.Repository repository, ExtensionCatalog.Apk apk) {
            this.homeShows = homeShows;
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
    private ExtensionGalleryScrollView galleryScroll;
    private LinearLayout content;
    private LinearLayout tabBar;
    private LinearLayout galleryHost;
    private Tab activeTab = Tab.FEATURED;

    private ExtensionCatalog catalogSource;
    private CatalogState catalogState = CatalogState.LOADING;
    private final List<ExtensionCatalog.Entry> catalogEntries = new ArrayList<>();
    private final List<StoreEntry> catalog = new ArrayList<>();
    private final List<HomeContentRegistry.Extension> installedExtensions = new ArrayList<>();
    private final PageWorker imageLoader = new PageWorker(Executors.newFixedThreadPool(2));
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
    private final PageWorker installWorker = new PageWorker(Executors.newSingleThreadExecutor());
    private Future<?> installTask;
    private Dialog installDialog;
    private String installingPackage;
    private File installingFile;
    private ApkInstaller.SessionAttempt installSession;
    private final InstallHandoff installHandoff = new InstallHandoff();
    private boolean installReceiverRegistered;
    /**
     * "Add to Home" in progress: once this package is installed, signed with this certificate (the catalogue's) and
     * found as an extension, it is allowed and handed to Home for its first-row place without another question.
     */
    private String addingPackage, addingCertificate;
    /** An install waiting for the owner to allow GenTV to install apps; it continues on return. */
    private StoreEntry installAfterPermission;
    /** An extension to show on Home once this page is in front again (starting Home from behind may be refused). */
    private HomeContentRegistry.Extension showOnHomeWhenResumed;
    private boolean resumed;
    private ExtensionDemoView demo;
    private TextView homeStatus;
    private View heroSwitch;
    private boolean focusCardWhenReady;
    private View homeStatusDot;
    private ExtensionStepsView storyboard;
    /** Holds the demo card, or once an extension shows on Home, the one-line strip it collapses to. */
    private FrameLayout heroHost;
    private Boolean heroCompact;
    /** The owner asked for the full demo card again this visit. */
    private boolean heroExpanded;
    /** Installed extensions have been looked up at least once, so counts and the hero's state are real. */
    private boolean discovered;
    private boolean detailOpen;
    private boolean dockRow;
    private static final String PAGE_PREFS = "gen_extensions_page", COMPACT_HERO = "compact_hero";
    private View firstCard;
    private View activeTabChip;
    private final List<List<View>> galleryRows = new ArrayList<>();
    private View galleryFocusTarget;
    private float galleryFocusLane = Float.NaN;
    /** setupSignature() when the gallery was last drawn. */
    private String renderedSetup = "";

    /** Session installs report here: a confirmation screen to show, or how the install ended. */
    private final BroadcastReceiver installResult = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (installSession == null || !installSession.result(intent)) return;
            int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                installHandoff.whenResumed(() -> {
                    if (ApkInstaller.confirm(HomeContentSettingsActivity.this, intent)) return;
                    ProductEvents.send(context, "extension", "step", "install", "result", "fail", "reason", "confirm_unavailable");
                    installOnScreen();
                });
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
                if (ApkInstaller.retryOnScreen(status)) {
                    installHandoff.whenResumed(HomeContentSettingsActivity.this::installOnScreen);
                } else finishInstall(R.string.ext_install_error);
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
        if (!HomeContentRegistry.requireSupport(this)) {
            finish();
            return;
        }
        setContentView(R.layout.activity_gen_extensions);

        Config appearance = Config.load(this);
        animateFocus = appearance.animations && !appearance.reducedMotion;
        dockRow = appearance.dockRow;
        childBlocked = ChildLock.state(this).getBoolean(ChildSettingsActivity.ENABLED, false)
                || ChildLock.locked(this);
        fontMedium = UiFont.get(this, R.string.font_medium);
        fontRegular = UiFont.get(this, R.string.font_regular);
        java.util.Locale locale = CompatApi.locale(getResources().getConfiguration());
        catalogSource = new ExtensionCatalog(this, locale != null && "zh".equalsIgnoreCase(locale.getLanguage()));

        galleryScroll = findViewById(R.id.extRoot);
        galleryScroll.setBackground(new AmbientBackdropDrawable());
        galleryScroll.setAnimateFocusScroll(animateFocus);
        content = findViewById(R.id.extContent);

        buildPageStructure();
        renderGallery(false);
        // The page opens on the first extension; until the catalogue brings one, the switch holds focus for it.
        if (firstCard != null) {
            firstCard.requestFocus();
        } else {
            heroSwitch.requestFocus();
            focusCardWhenReady = true;
        }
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
        installHandoff.close();
        if (catalogSource != null) catalogSource.close();
        imageLoader.close();
        closeInstallSession();
        installWorker.close();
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

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (installSession != null) installSession.resume();
        installHandoff.resume();
        if (demo != null && !detailOpen) demo.play();
        if (showOnHomeWhenResumed != null) {
            HomeContentRegistry.Extension ext = showOnHomeWhenResumed;
            showOnHomeWhenResumed = null;
            showOnHome(ext);
            return;
        }
        StoreEntry waiting = installAfterPermission;
        installAfterPermission = null;
        if (waiting != null && Build.VERSION.SDK_INT >= 26 && !ApkInstaller.needsPermission(this)) {
            startInstall(waiting);
        } else if (waiting != null) {
            addingPackage = null;
            addingCertificate = null;
        } else if (addingPackage != null && installDialog == null && installingPackage == null) {
            discoverInstalledExtensions();   // back from the install screen: completeAdd once the app is there
        }
        // Back from Home or Settings: the first row or a consent may have changed meanwhile.
        if (!installedExtensions.isEmpty() && !setupSignature().equals(renderedSetup)) renderGallery(false);
    }

    @Override protected void onPause() {
        resumed = false;
        installHandoff.pause();
        if (installSession != null) installSession.pause();
        if (demo != null) demo.stop();
        super.onPause();
    }

    @Override protected void onDestroy() {
        closePage();
        ViewGroup root = findViewById(android.R.id.content);
        PageImages.release(root);
        if (galleryHost != null) galleryHost.removeAllViews();
        root.removeAllViews();
        super.onDestroy();
    }

    private boolean allowed(StoreEntry entry) {
        return entry.installed != null && HomeContentRegistry.allowed(this, entry.installed);
    }

    private boolean onFirstRow(StoreEntry entry) {
        return entry.installed != null && ExtensionSetup.onFirstRow(this, entry.installed.key());
    }

    /** Installed, allowed and in Home's first row: the only state in which the app really shows content. */
    private boolean active(StoreEntry entry) {
        return ExtensionSetup.active(entry.installed != null, allowed(entry), onFirstRow(entry));
    }

    private int activeCount() {
        int count = 0;
        for (HomeContentRegistry.Extension ext : installedExtensions) {
            if (HomeContentRegistry.allowed(this, ext) && ExtensionSetup.onFirstRow(this, ext.key())) count++;
        }
        return count;
    }

    /** Each installed extension's consent and first-row place, to redraw only when one of them changed. */
    private String setupSignature() {
        StringBuilder value = new StringBuilder();
        for (HomeContentRegistry.Extension ext : installedExtensions) {
            value.append(ext.key()).append(HomeContentRegistry.allowed(this, ext) ? '+' : '-')
                    .append(ExtensionSetup.onFirstRow(this, ext.key()) ? '+' : '-').append('\n');
        }
        return value.toString();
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
                    entry.screenshots, entry.homeShows, findInstalledByPackage(entry.packageName), entry.packageName,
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
                page.discovered = true;
                page.rebuildCatalog();
                page.rebuildTabBar();
                page.renderGallery(false);
                page.completeAdd();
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
        homeStatusDot = new View(this);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(5), dp(5));
        dotLp.setMarginEnd(dp(6));
        topBar.addView(homeStatusDot, dotLp);
        homeStatus = new TextView(this);
        homeStatus.setTextColor(0x9EF5F7FA);
        homeStatus.setTextSize(12f);
        homeStatus.setTypeface(fontRegular);
        homeStatus.setSingleLine(true);
        topBar.addView(homeStatus);

        content.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Gen extensions are new: a card that plays how one is added and what it then does on Home, always first.
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        heroLp.topMargin = dp(18);
        heroCompact = null;
        heroHost = new FrameLayout(this);
        heroHost.setClipChildren(false);
        heroHost.setClipToPadding(false);
        content.addView(heroHost, heroLp);
        // Until the installed extensions are looked up, the hero takes the shape it had on the last visit.
        showHero(getSharedPreferences(PAGE_PREFS, MODE_PRIVATE).getBoolean(COMPACT_HERO, false));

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

    /**
     * With few extensions, category tabs only make each page look empty: list everything on one page instead, the
     * owner's own extensions first. Tabs come back once the catalogue is large enough to need them.
     */
    private static final int TABS_FROM = 9;

    private boolean flatLayout() {
        return catalog.size() < TABS_FROM;
    }

    private void rebuildTabBar() {
        View focused = getCurrentFocus();
        Tab focusedTab = focused != null && focused.getTag() instanceof Tab ? (Tab) focused.getTag() : null;
        tabBar.removeAllViews();
        activeTabChip = null;
        tabBar.setVisibility(flatLayout() ? View.GONE : View.VISIBLE);
        if (flatLayout()) return;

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
                galleryScroll.scrollTo(0, 0);
            });
            chip.setOnKeyListener((v, key, event) -> event.getAction() == KeyEvent.ACTION_DOWN
                    && key == KeyEvent.KEYCODE_DPAD_DOWN && firstCard != null && firstCard.requestFocus());

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
            if (i > 0) lp.setMarginStart(dp(6));
            tabBar.addView(chip, lp);
            if (tab == activeTab) activeTabChip = chip;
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
            String version = "";
            try {
                String name = getPackageManager().getPackageInfo(ext.activity.getPackageName(), 0).versionName;
                if (name != null && name.length() <= 32) version = name;
            } catch (PackageManager.NameNotFoundException gone) { /* keeps no version */ }
            list.add(new StoreEntry(ext.label, ext.activity.getPackageName(),
                    getString(R.string.ext_meta_local_desc), "", "",
                    version, false, false, java.util.Collections.<ExtensionCatalog.Shot>emptyList(), ext));
        }
        return list;
    }

    /** Identifies an extension's card across gallery redraws. */
    private static String cardTag(StoreEntry entry) {
        return "card:" + entry.packageName;
    }

    private void renderGallery(boolean focusFirstCard) {
        renderedSetup = setupSignature();
        updateHomeStatus();
        // Redrawn under the user's focus (the catalogue arrived, a step changed): keep focus in the list.
        View current = getCurrentFocus();
        boolean hadGalleryFocus = focusFirstCard || galleryHost.hasFocus()
                || current == null || current.getId() == R.id.extRoot;
        // The card that had focus gets it back after the redraw, not the first one.
        Object focusedCard = !focusFirstCard && current != null && galleryHost.hasFocus() ? current.getTag() : null;
        galleryRows.clear();
        galleryFocusTarget = null;
        galleryHost.removeAllViews();
        View firstFocusable = null;

        if (flatLayout()) {
            // Every extension on one page: the catalogue, then apps on this TV the catalogue does not list.
            addSectionHeader(getString(R.string.ext_section_all), catalogCountText());
            List<StoreEntry> all = new ArrayList<>(catalog);
            all.addAll(installedAsEntries(true));
            if (catalog.isEmpty()) galleryHost.addView(buildCatalogStatusCard());
            if (!all.isEmpty()) firstFocusable = addGrid(all);
        } else if (activeTab == Tab.MINE) {
            List<StoreEntry> locals = installedAsEntries(false);
            if (locals.isEmpty()) {
                galleryHost.addView(buildEmptyInstalledCard());
            } else {
                firstFocusable = addGrid(locals);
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
                firstFocusable = addGrid(filtered);
            }
            List<StoreEntry> locals = activeTab == Tab.FEATURED ? installedAsEntries(true) : null;
            if (locals != null && !locals.isEmpty()) {
                addSectionHeader(getString(R.string.ext_section_installed), String.valueOf(locals.size()));
                View firstLocal = addGrid(locals);
                if (firstFocusable == null) firstFocusable = firstLocal;
            }
        }

        firstCard = firstFocusable;
        if ((hadGalleryFocus || focusCardWhenReady) && firstFocusable != null) {
            View same = focusedCard instanceof String ? galleryHost.findViewWithTag(focusedCard) : null;
            (same != null ? same : firstFocusable).requestFocus();
            focusCardWhenReady = false;
        }
    }

    /**
     * The demo card: on the left, what extensions do in four steps that light up with the demo, and the button that
     * starts; on the right, the demo itself, a miniature Home made from real captures.
     */
    private View buildHero() {
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.HORIZONTAL);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        hero.setClipChildren(false);
        hero.setClipToPadding(false);
        hero.setPadding(dp(24), dp(16), dp(16), dp(16));
        hero.setBackground(roundRect(0x0AFFFFFF, 0, 16));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setClipChildren(false);
        left.setClipToPadding(false);

        TextView title = new TextView(this);
        title.setText(R.string.ext_hero_title);
        title.setTextColor(0xFFF5F7FA);
        title.setTextSize(18f);
        title.setTypeface(Typeface.create(fontMedium, Typeface.BOLD));
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        left.addView(title);

        // The story as a storyboard of four screens, its playhead following the demo beside it.
        storyboard = new ExtensionStepsView(this, fontMedium, fontRegular, new String[]{
                getString(R.string.ext_hero_step_1), getString(R.string.ext_hero_step_2),
                getString(R.string.ext_hero_step_3), getString(R.string.ext_hero_step_4)});
        left.addView(storyboard, blockParams(16));

        heroSwitch = buildContentSwitch();
        LinearLayout.LayoutParams switchLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
        switchLp.topMargin = dp(16);
        left.addView(heroSwitch, switchLp);

        hero.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 62f));

        // The demo takes about a third of the card, so the card stays a strip above the extensions.
        LinearLayout stage = new LinearLayout(this);
        stage.setOrientation(LinearLayout.VERTICAL);
        demo = new ExtensionDemoView(this, fontMedium, fontRegular, animateFocus);
        demo.setFrameListener(storyboard::setTime);
        stage.addView(demo, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView caption = new TextView(this);
        caption.setText(R.string.ext_hero_caption);
        caption.setTextColor(0x66F5F7FA);
        caption.setTextSize(9.5f);
        caption.setTypeface(fontRegular);
        caption.setGravity(Gravity.END);
        caption.setSingleLine(true);
        stage.addView(caption, blockParams(4));
        LinearLayout.LayoutParams stageLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 38f);
        stageLp.setMarginStart(dp(22));
        hero.addView(stage, stageLp);
        return hero;
    }

    /**
     * Builds the hero in the shape asked for. Once an extension shows on Home the owner knows how it works, so the
     * demo card gives its room to the extensions and collapses to one line (with a way back to the demo).
     */
    private void showHero(boolean compact) {
        if (heroCompact != null && heroCompact == compact) return;
        boolean hadFocus = heroHost.hasFocus();
        heroCompact = compact;
        if (demo != null) demo.stop();
        heroHost.removeAllViews();
        demo = null;
        storyboard = null;
        heroHost.addView(compact ? buildCompactHero() : buildHero(), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (demo != null && resumed && !detailOpen) demo.play();
        if (hadFocus) heroSwitch.requestFocus();
    }

    /** Called whenever the counts change: collapse or expand the hero, and remember it for the next visit. */
    private void updateHeroShape() {
        if (!discovered) return;
        boolean compact = activeCount() > 0 && !heroExpanded;
        getSharedPreferences(PAGE_PREFS, MODE_PRIVATE).edit().putBoolean(COMPACT_HERO, activeCount() > 0).apply();
        showHero(compact);
    }

    /** One line: the idea, the four steps in words, the demo on request, and the switch. */
    private View buildCompactHero() {
        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setGravity(Gravity.CENTER_VERTICAL);
        strip.setClipChildren(false);
        strip.setClipToPadding(false);
        strip.setPadding(dp(22), dp(12), dp(14), dp(12));
        strip.setBackground(roundRect(0x0AFFFFFF, 0, 16));

        TextView title = new TextView(this);
        title.setText(R.string.ext_hero_title);
        title.setTextColor(0xFFF5F7FA);
        title.setTextSize(15f);
        title.setTypeface(fontMedium);
        title.setSingleLine(true);
        strip.addView(title);

        android.text.SpannableStringBuilder steps = new android.text.SpannableStringBuilder();
        int[] labels = {R.string.ext_hero_step_1, R.string.ext_hero_step_2, R.string.ext_hero_step_3, R.string.ext_hero_step_4};
        for (int i = 0; i < labels.length; i++) {
            if (i > 0) steps.append("     ");
            int start = steps.length();
            steps.append(String.format(java.util.Locale.ROOT, "%02d", i + 1));
            steps.setSpan(new android.text.style.ForegroundColorSpan(ACCENT), start, steps.length(),
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            steps.append("  ").append(getString(labels[i]));
        }
        TextView line = new TextView(this);
        line.setText(steps);
        line.setTextColor(0x99F5F7FA);
        line.setTextSize(12f);
        line.setTypeface(fontRegular);
        line.setSingleLine(true);
        line.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lineLp.setMarginStart(dp(24));
        lineLp.setMarginEnd(dp(16));
        strip.addView(line, lineLp);

        TextView expand = quietButton(R.string.ext_hero_expand);
        expand.setTextSize(12f);
        expand.setOnClickListener(v -> {
            heroExpanded = true;
            showHero(false);
            heroSwitch.requestFocus();
        });
        strip.addView(expand, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)));

        heroSwitch = buildContentSwitch();
        LinearLayout.LayoutParams switchLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
        switchLp.setMarginStart(dp(10));
        strip.addView(heroSwitch, switchLp);
        return strip;
    }

    /**
     * The one switch for all extension content on Home: a pill holding a toggle and its label. Off, Home shows no
     * extension content at all; each extension keeps its own consent for when it is turned back on.
     */
    private View buildContentSwitch() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(6), 0, dp(14), 0);
        row.setFocusable(true);
        row.setClickable(true);
        CompatApi.disableDefaultFocusHighlight(row);
        row.setBackground(pillSurface(0x14FFFFFF, 0x22FFFFFF, 15));

        FrameLayout track = new FrameLayout(this);
        View thumb = new View(this);
        FrameLayout.LayoutParams thumbLp = new FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER_VERTICAL | Gravity.START);
        thumbLp.setMarginStart(dp(2));
        track.addView(thumb, thumbLp);
        row.addView(track, new LinearLayout.LayoutParams(dp(32), dp(18)));

        TextView label = new TextView(this);
        label.setText(R.string.ext_hero_switch);
        label.setTextColor(INK_LIGHT);
        label.setTextSize(12f);
        label.setTypeface(fontMedium);
        label.setSingleLine(true);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        labelLp.setMarginStart(dp(9));
        row.addView(label, labelLp);

        Runnable paint = () -> {
            boolean on = HomeContentRegistry.switchedOn(this), focused = row.isFocused();
            track.setBackground(roundRect(on ? EMERALD : focused ? 0x33121418 : 0x33FFFFFF, 0, 9));
            thumb.setBackground(circleShape(on || !focused ? 0xFFFFFFFF : 0xFF8A909C, 0));
            label.setTextColor(focused ? INK_DARK : INK_LIGHT);
            float travel = dp(32) - dp(14) - 2 * dp(2);
            thumb.animate().translationX(on ? (row.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? -travel : travel) : 0f)
                    .setDuration(animateFocus ? 180 : 0).start();
        };
        paint.run();
        row.setOnFocusChangeListener((v, focused) -> {
            paint.run();
            CompatApi.elevation(row, focused ? dpF(8) : 0f);
            animateScale(row, focused ? 1.03f : 1f);
        });
        row.setOnClickListener(v -> {
            boolean on = !HomeContentRegistry.switchedOn(this);
            HomeContentRegistry.switchOn(this, on);
            ProductEvents.send(this, "extension", "step", on ? "switch_on" : "switch_off");
            paint.run();
            // Every card and count says whether it shows, so all of them follow the switch.
            renderGallery(false);
            row.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_CLICKED);
        });
        row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Switch");
                info.setCheckable(true);
                info.setChecked(HomeContentRegistry.switchedOn(HomeContentSettingsActivity.this));
                info.setText(getString(R.string.ext_hero_switch));
            }
        });
        return row;
    }

    /** Beside the title and on the demo card's button: whether anything shows on this Home yet. */
    private void updateHomeStatus() {
        int active = activeCount(), pending = installedExtensions.size() - active;
        if (installedExtensions.isEmpty()) {
            homeStatus.setText(R.string.ext_header_empty);
        } else {
            List<String> parts = new ArrayList<>();
            if (active > 0) parts.add(getResources().getQuantityString(R.plurals.ext_desktop_active, active, active));
            if (pending > 0) parts.add(getResources().getQuantityString(R.plurals.ext_desktop_pending, pending, pending));
            homeStatus.setText(getString(R.string.ext_header_status, TextUtils.join(" · ", parts)));
        }
        boolean on = HomeContentRegistry.switchedOn(this);
        if (!on) homeStatus.setText(R.string.ext_header_off);
        homeStatusDot.setBackground(circleShape(on && active > 0 ? EMERALD : 0x59F5F7FA, 0));
        updateHeroShape();
    }

    private void addSectionHeader(String titleText, String countText) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(galleryHost.getChildCount() == 0 ? 2 : 28);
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

    private View addGrid(List<StoreEntry> items) {
        View first = null;
        int cols = 4;
        for (int i = 0; i < items.size(); i += cols) {
            List<View> cards = new ArrayList<>(cols);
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
                    cards.add(card);
                } else {
                    row.addView(new View(this), cellLp);
                }
            }
            galleryHost.addView(row, rowLp);
            galleryRows.add(cards);
        }
        return first;
    }

    private boolean moveGalleryFocus(View card, int key) {
        ToolboxFocusNavigation.Direction direction;
        switch (key) {
            case KeyEvent.KEYCODE_DPAD_LEFT: direction = ToolboxFocusNavigation.Direction.LEFT; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: direction = ToolboxFocusNavigation.Direction.RIGHT; break;
            case KeyEvent.KEYCODE_DPAD_UP: direction = ToolboxFocusNavigation.Direction.UP; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: direction = ToolboxFocusNavigation.Direction.DOWN; break;
            default: return false;
        }

        int rowIndex = -1;
        int columnIndex = -1;
        float[][] centers = new float[galleryRows.size()][];
        for (int r = 0; r < centers.length; r++) {
            List<View> row = galleryRows.get(r);
            centers[r] = new float[row.size()];
            for (int c = 0; c < row.size(); c++) {
                View item = row.get(c);
                centers[r][c] = item.getLeft() + item.getWidth() / 2f;
                if (item == card) {
                    rowIndex = r;
                    columnIndex = c;
                }
            }
        }
        if (rowIndex < 0) return false;
        if (rowIndex == 0 && direction == ToolboxFocusNavigation.Direction.UP) {
            galleryFocusTarget = null;
            (activeTabChip == null ? heroSwitch : activeTabChip).requestFocus();
            return true;
        }

        float lane = galleryFocusTarget == card ? galleryFocusLane : Float.NaN;
        ToolboxFocusNavigation.Result move = ToolboxFocusNavigation.move(
                centers, rowIndex, columnIndex, lane, direction);
        View next = galleryRows.get(move.row).get(move.column);
        if (next != card && next.requestFocus()) {
            galleryFocusTarget = next;
            galleryFocusLane = move.anchor;
        }
        return true;
    }

    private String catalogCountText() {
        if (catalog.isEmpty()) return "";
        int official = 0;
        for (StoreEntry entry : catalog) if (entry.official) official++;
        int local = installedAsEntries(true).size();
        String count = getString(R.string.ext_all_count, catalog.size() + local, official, catalog.size() - official);
        return local > 0 ? getString(R.string.ext_all_count_local, count, local) : count;
    }

    /**
     * Catalogue card, app-store style: the app's own artwork on a large rounded tile (its TV banner, else its icon on
     * its own colour), then its name and one line about it. The screenshots of the effect live on the app's page.
     */
    private View buildAppleTvCard(StoreEntry entry) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setClipChildren(false);
        cell.setClipToPadding(false);
        cell.setFocusable(true);
        cell.setClickable(true);
        CompatApi.disableDefaultFocusHighlight(cell);

        FrameLayout tile = new AspectFrame(this, 16f / 10f);
        CompatApi.roundClip(tile, dpF(14));
        CompatApi.elevation(tile, dpF(4));
        GradientDrawable fill = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF1A1F2B, 0xFF10131A});
        fill.setCornerRadius(dpF(14));
        tile.setBackground(fill);
        addTileArt(entry, tile, fill);
        // Installed extensions say whether they really show on Home, or how many steps are still missing.
        if (entry.installed != null) {
            FrameLayout.LayoutParams badgeLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
            badgeLp.setMargins(dp(9), dp(9), dp(9), dp(9));
            tile.addView(!HomeContentRegistry.switchedOn(this) ? buildOffBadge() : active(entry) ? buildActiveStatusBadge()
                    : buildStepsLeftBadge(ExtensionSetup.stepsLeft(allowed(entry), onFirstRow(entry))), badgeLp);
        }
        // Rims are the tile's foreground: a MATCH_PARENT child would not follow the tile's ratio.
        GradientDrawable idleRim = new GradientDrawable();
        idleRim.setCornerRadius(dpF(14));
        idleRim.setStroke(Math.max(1, Math.round(dpF(1))), 0x1FFFFFFF);
        GradientDrawable focusRim = new GradientDrawable();
        focusRim.setCornerRadius(dpF(14));
        focusRim.setStroke(Math.max(2, Math.round(dpF(2.2f))), FOCUS_WHITE);
        tile.setForeground(idleRim);
        cell.addView(tile, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout caption = new LinearLayout(this);
        caption.setOrientation(LinearLayout.VERTICAL);
        caption.setPadding(dp(2), 0, dp(2), 0);
        TextView name = new TextView(this);
        name.setText(entry.name);
        name.setTextColor(0xE0FFFFFF);
        name.setTextSize(16.5f);
        name.setTypeface(fontMedium);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        caption.addView(name);
        TextView about = new TextView(this);
        // What it shows on Home is short enough for one line; a summary gets two.
        boolean shows = !entry.homeShows.isEmpty();
        about.setText(!entry.listed ? getString(R.string.ext_badge_local)
                : shows ? TextUtils.join(" · ", entry.homeShows) : entry.subtitle);
        about.setTextColor(INK_MUTED);
        about.setTextSize(12.5f);
        about.setTypeface(fontRegular);
        about.setMaxLines(shows ? 1 : 2);
        about.setLineSpacing(dpF(2), 1f);
        about.setEllipsize(TextUtils.TruncateAt.END);
        caption.addView(about, blockParams(4));
        cell.addView(caption, blockParams(12));

        cell.setOnFocusChangeListener((v, focused) -> {
            tile.setForeground(focused ? focusRim : idleRim);
            CompatApi.elevation(tile, focused ? dpF(18) : dpF(4));
            name.setTextColor(focused ? 0xFFFFFFFF : 0xE0FFFFFF);
            about.setTextColor(focused ? 0xB3FFFFFF : INK_MUTED);
            animateScale(tile, focused ? 1.06f : 1f);
            caption.animate().translationY(focused ? dpF(6f) : 0f).setDuration(animateFocus ? 160 : 0).start();
        });
        cell.setOnClickListener(v -> showDetailDialog(entry));
        cell.setOnKeyListener((v, key, event) -> event.getAction() == KeyEvent.ACTION_DOWN
                && moveGalleryFocus(v, key));
        cell.setTag(cardTag(entry));
        return cell;
    }

    /**
     * The tile's artwork: the installed app's TV banner; else its adaptive icon with the background layer filling
     * the tile and the logo in the middle; else its icon on its own colour; else, for an app not on this TV, its
     * initial on a colour from its package name.
     */
    private void addTileArt(StoreEntry entry, FrameLayout tile, GradientDrawable fill) {
        Drawable banner = installedBanner(entry);
        if (banner != null) {
            tile.addView(artView(banner, ImageView.ScaleType.CENTER_CROP, 0), matchParent());
            return;
        }
        Drawable icon = installedIcon(entry);
        if (icon != null) {
            Drawable[] layers = Build.VERSION.SDK_INT >= 26 ? adaptiveLayers(icon) : null;
            if (layers != null) {
                tile.addView(artView(layers[0], ImageView.ScaleType.CENTER_CROP, 0), matchParent());
                tile.addView(artView(layers[1], ImageView.ScaleType.FIT_CENTER, dp(14)), matchParent());
                return;
            }
            int ambient = ambientOf(icon);
            if (ambient != 0) fill.setColors(new int[]{shade(ambient, 0.86f), shade(ambient, 0.5f)});
            tile.addView(artView(icon, ImageView.ScaleType.FIT_CENTER, dp(40)), matchParent());
            return;
        }
        float hue = (entry.packageName.hashCode() & 0x7FFFFFFF) % 360;
        fill.setColors(new int[]{Color.HSVToColor(new float[]{hue, 0.42f, 0.6f}),
                Color.HSVToColor(new float[]{(hue + 28f) % 360f, 0.58f, 0.3f})});
        TextView letter = new TextView(this);
        letter.setText(entry.name.isEmpty() ? "·"
                : new String(Character.toChars(entry.name.codePointAt(0))).toUpperCase(java.util.Locale.ROOT));
        letter.setTextColor(0xF2FFFFFF);
        letter.setTextSize(48f);
        letter.setTypeface(fontMedium);
        letter.setGravity(Gravity.CENTER);
        letter.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        tile.addView(letter, matchParent());
    }

    private ImageView artView(Drawable art, ImageView.ScaleType scale, int padding) {
        ImageView image = new ImageView(this);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        image.setScaleType(scale);
        image.setPadding(padding, padding, padding, padding);
        image.setImageDrawable(art);
        return image;
    }

    private Drawable installedBanner(StoreEntry entry) {
        if (entry.installed == null || Build.VERSION.SDK_INT < 20) return null;
        PackageManager pm = getPackageManager();
        try {
            Drawable banner = pm.getActivityBanner(entry.installed.activity);
            return banner != null ? banner : pm.getApplicationBanner(entry.installed.activity.getPackageName());
        } catch (Exception | LinkageError missing) {
            return null;
        }
    }

    private static int shade(int color, float value) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[2] = value;
        return Color.HSVToColor(hsv);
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
        // No screenshot: the app's own art at a size it stays sharp at, on a light made from its colours.
        int ambient = ambientOf(art);
        if (ambient != 0) frame.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{shade(ambient, 0.34f), shade(ambient, 0.12f)}));
        image.setImageDrawable(art);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        FrameLayout box = new FrameLayout(this);
        CompatApi.roundClip(box, dpF(banner ? 14 : 24));
        CompatApi.elevation(box, dpF(16));
        box.addView(image, matchParent());
        frame.addView(box, banner ? new FrameLayout.LayoutParams(dp(320), dp(180), Gravity.CENTER)
                : new FrameLayout.LayoutParams(dp(112), dp(112), Gravity.CENTER));
        return frame;
    }

    /** Receives a loaded image instead of the default fade-in. */
    private interface Loaded { void show(Bitmap bitmap); }

    private void loadScreenshot(String url, int widthPx, ImageView target) {
        loadImage(url, widthPx, target, null);
    }

    private void loadImage(String url, int widthPx, ImageView target, Loaded loaded) {
        String key = url + "@" + widthPx;
        target.setTag(key);
        Bitmap cached = screenshots.get(key);
        if (cached != null) {
            if (loaded != null) loaded.show(cached); else target.setImageBitmap(cached);
            return;
        }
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
                    if (loaded != null) { loaded.show(ready); return; }
                    image.setAlpha(0f);
                    image.setImageBitmap(ready);
                    image.animate().alpha(1f).setDuration(page.animateFocus ? 180 : 0).start();
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException closed) { /* Closing page. */ }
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

    /**
     * The app's page, full screen: who made it and what it shows on Home on the left, its real screenshots on a large
     * stage on the right, and the selected screenshot washed out behind everything as the page's light.
     */
    private void showDetailDialog(StoreEntry entry) {
        View previousFocus = getCurrentFocus();
        Dialog dialog = new TvDialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        int screenW = metrics.widthPixels, screenH = metrics.heightPixels;
        // Density 2 TVs have 540dp of height: the same page, with tighter spacing.
        float k = screenH / metrics.density < 640f ? 0.72f : 1f;

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(PAGE_INK);
        ImageView backdrop = new ImageView(this);
        backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        backdrop.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout wash = new FrameLayout(this);
        wash.setAlpha(0.75f);
        wash.addView(backdrop, matchParent());
        root.addView(wash, matchParent());
        View sideScrim = new View(this);
        sideScrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xF507090D, 0xC207090D, 0x7307090D}));
        root.addView(sideScrim, matchParent());
        View floorScrim = new View(this);
        floorScrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x5907090D, 0x0007090D, 0xEB07090D}));
        root.addView(floorScrim, matchParent());

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.HORIZONTAL);
        content.setGravity(Gravity.CENTER_VERTICAL);
        content.setClipChildren(false);
        content.setClipToPadding(false);
        int padH = Math.round(screenW * 0.058f), padV = Math.round(screenH * 0.08f);
        content.setPadding(padH, padV, padH, padV);
        root.addView(content, matchParent());

        // Left: identity, status, what Home shows, story, actions.
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setClipChildren(false);
        left.setClipToPadding(false);

        LinearLayout identity = new LinearLayout(this);
        identity.setOrientation(LinearLayout.HORIZONTAL);
        identity.setGravity(Gravity.CENTER_VERTICAL);
        int iconDp = k < 1f ? 60 : 76;
        identity.addView(buildIconTile(entry, iconDp), new LinearLayout.LayoutParams(dp(iconDp), dp(iconDp)));
        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleLp.setMarginStart(scaled(18, k));

        List<String> facts = new ArrayList<>();
        if (!entry.versionName.isEmpty()) facts.add(getString(R.string.ext_meta_version, entry.versionName));
        if (entry.installed != null) facts.add(getString(R.string.ext_badge_installed));
        TextView eyebrow = new TextView(this);
        String source = getString(!entry.listed ? R.string.ext_badge_local
                : entry.official ? R.string.ext_badge_official : R.string.ext_badge_community);
        android.text.SpannableStringBuilder line = new android.text.SpannableStringBuilder(source);
        line.setSpan(new android.text.style.ForegroundColorSpan(entry.listed && entry.official ? ACCENT : 0xB3F5F7FA),
                0, source.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        for (String fact : facts) line.append("  ·  ").append(fact);
        eyebrow.setText(line);
        eyebrow.setTextColor(0x73F5F7FA);
        eyebrow.setTextSize(12f);
        eyebrow.setTypeface(fontMedium);
        eyebrow.setSingleLine(true);
        eyebrow.setEllipsize(TextUtils.TruncateAt.END);
        CompatApi.letterSpacing(eyebrow, 0.05f);
        titleCol.addView(eyebrow);

        TextView name = new TextView(this);
        name.setText(entry.name);
        name.setTextColor(0xFFFFFFFF);
        name.setTextSize(k < 1f ? 24f : 29f);
        name.setTypeface(fontMedium);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        CompatApi.letterSpacing(name, -0.015f);
        titleCol.addView(name, blockParams(3));

        TextView author = new TextView(this);
        author.setText(entry.author);
        author.setTextColor(INK_MUTED);
        author.setTextSize(13.5f);
        author.setTypeface(fontRegular);
        author.setSingleLine(true);
        author.setEllipsize(TextUtils.TruncateAt.END);
        // An app the catalogue does not list has no author to name (its package name is no name).
        if (!entry.author.isEmpty()) titleCol.addView(author, blockParams(1));
        identity.addView(titleCol, titleLp);
        left.addView(identity, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        boolean active = active(entry);
        if (entry.installed != null && !childBlocked) left.addView(detailStatus(entry, active), wrapParams(scaled(20, k)));

        boolean shows = !entry.homeShows.isEmpty();
        if (shows) {
            // What the owner will see on Home comes first, numbered like the steps at the top of the page.
            TextView label = new TextView(this);
            label.setText(R.string.ext_shows_title);
            label.setTextColor(0x80F5F7FA);
            label.setTextSize(12f);
            label.setTypeface(fontMedium);
            CompatApi.letterSpacing(label, 0.05f);
            left.addView(label, blockParams(Math.round(26 * k)));
            for (int i = 0; i < entry.homeShows.size(); i++) {
                LinearLayout item = new LinearLayout(this);
                item.setOrientation(LinearLayout.HORIZONTAL);
                item.setGravity(Gravity.CENTER_VERTICAL);
                TextView numeral = new TextView(this);
                numeral.setText(String.format(java.util.Locale.ROOT, "%02d", i + 1));
                numeral.setTextColor(ACCENT);
                numeral.setTextSize(12f);
                numeral.setTypeface(fontMedium);
                item.addView(numeral, new LinearLayout.LayoutParams(dp(30), ViewGroup.LayoutParams.WRAP_CONTENT));
                TextView text = new TextView(this);
                text.setText(entry.homeShows.get(i));
                text.setTextColor(0xF2FFFFFF);
                text.setTextSize(16f);
                text.setTypeface(fontMedium);
                text.setSingleLine(true);
                text.setEllipsize(TextUtils.TruncateAt.END);
                item.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                left.addView(item, blockParams(Math.round((i == 0 ? 10 : 8) * k)));
            }
        }

        TextView desc = new TextView(this);
        desc.setText(entry.description);
        desc.setTextColor(shows ? 0x8FFFFFFF : 0xC2FFFFFF);
        desc.setTextSize(shows ? 13.5f : 14f);
        desc.setTypeface(fontRegular);
        desc.setLineSpacing(dpF(3), 1f);
        desc.setMaxLines(shows || k < 1f ? 2 : entry.repository != null ? 3 : 5);
        desc.setEllipsize(TextUtils.TruncateAt.END);
        left.addView(desc, blockParams(Math.round(22 * k)));
        // A cut description gets a way to read all of it.
        TextView more = quietButton(R.string.ext_desc_more);
        more.setVisibility(View.GONE);
        more.setOnClickListener(v -> showFullText(entry.name, entry.description));
        left.addView(more, wrapParams(4, 34));
        desc.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            android.text.Layout layout = desc.getLayout();
            boolean cut = layout != null && layout.getLineCount() > 0
                    && layout.getEllipsisCount(layout.getLineCount() - 1) > 0;
            int visibility = cut ? View.VISIBLE : View.GONE;
            if (more.getVisibility() != visibility) more.post(() -> more.setVisibility(visibility));
        });

        if (!entry.tags.isEmpty() && entry.repository == null) {
            TextView tags = new TextView(this);
            tags.setText(entry.tags);
            tags.setTextColor(0x66FFFFFF);
            tags.setTextSize(12f);
            tags.setTypeface(fontMedium);
            tags.setSingleLine(true);
            tags.setEllipsize(TextUtils.TruncateAt.END);
            left.addView(tags, blockParams(Math.round(10 * k)));
        }
        if (entry.repository != null) left.addView(buildRepositoryBlock(entry), blockParams(Math.round(14 * k)));

        // Actions: one or two pills in a row, a quiet third one under them, then what pressing will do.
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setClipChildren(false);
        actions.setClipToPadding(false);
        left.addView(actions, blockParams(Math.round(28 * k)));
        TextView primaryFocus;
        if (childBlocked) {
            // Say why before the press, not after it.
            TextView blocked = detailButton(R.string.ext_action_child_blocked, false);
            blocked.setTextColor(0x88FFFFFF);
            blocked.setOnFocusChangeListener(null);
            addAction(actions, blocked);
            left.addView(smallNote(getString(R.string.home_content_child_disabled)), blockParams(12));
            primaryFocus = blocked;
        } else if (entry.installed != null) {
            HomeContentRegistry.Extension ext = entry.installed;
            boolean allowed = allowed(entry);
            // Not in Home's first row yet: "Add to Home", which opens the same place picker as a Home app's own
            // "Add to Home" (replace a first-row app, or add a place). In the row already: only consent is missing.
            TextView main = detailButton(active ? R.string.ext_action_view
                    : !onFirstRow(entry) ? R.string.ext_action_add_home : R.string.ext_action_allow, true);
            main.setOnClickListener(v -> {
                dialog.dismiss();
                if (active) ProductEvents.send(this, "extension", "step", "view");
                enableOnHome(ext);
            });
            addAction(actions, main);
            TextView openBtn = detailButton(R.string.ext_action_open_app, false);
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
            addAction(actions, openBtn);
            if (allowed) {
                TextView stop = quietButton(R.string.ext_action_revoke);
                stop.setOnClickListener(v -> {
                    ProductEvents.send(this, "extension", "step", "revoke");
                    HomeContentRegistry.allow(this, ext, false);
                    dialog.dismiss();
                    rebuildCatalog();
                    renderGallery(false);
                });
                left.addView(stop, wrapParams(10, 38));
            } else {
                left.addView(smallNote(getString(R.string.ext_enable_disclosure)), blockParams(12));
            }
            if (!active) left.addView(smallNote(getString(afterAddNote(onFirstRow(entry)))), blockParams(allowed ? 8 : 4));
            primaryFocus = main;
        } else if (entry.apk != null) {
            // Not on this TV: the same "Add to Home" installs it first, then places it (completeAdd).
            TextView installBtn = detailButton(R.string.ext_action_add_home, true);
            installBtn.setOnClickListener(v -> {
                dialog.dismiss();
                addingPackage = entry.packageName;
                addingCertificate = entry.apk.certificate;
                ProductEvents.send(this, "extension", "step", "add");
                startInstall(entry);
            });
            addAction(actions, installBtn);
            String size = Formatter.formatShortFileSize(this, entry.apk.size);
            left.addView(smallNote(getString(R.string.ext_add_disclosure) + "\n" + getString(entry.repository != null
                    ? R.string.ext_install_notice_community : R.string.ext_install_notice_official, size)
                    + "\n" + getString(afterAddNote(false))), blockParams(12));
            primaryFocus = installBtn;
        } else {
            TextView closeBtn = detailButton(R.string.ext_action_coming_soon, true);
            closeBtn.setOnClickListener(v -> dialog.dismiss());
            addAction(actions, closeBtn);
            left.addView(smallNote(getString(R.string.ext_catalog_notice)), blockParams(12));
            primaryFocus = closeBtn;
        }
        content.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 37f));

        // Right: the screenshots on a large stage, with their caption and thumbnails under it.
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setClipChildren(false);
        right.setClipToPadding(false);
        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 63f);
        rightLp.setMarginStart(Math.round(screenW * 0.045f));

        FrameLayout stage = new AspectFrame(this, 16f / 9f);
        CompatApi.roundClip(stage, dpF(18));
        CompatApi.elevation(stage, dpF(24));
        stage.setBackgroundColor(0xFF10131A);
        FrameLayout stageImage = new FrameLayout(this);
        stage.addView(stageImage, matchParent());
        View stageRim = new View(this);
        stageRim.setBackground(strokeOnly(0x2EFFFFFF, 18));
        stage.addView(stageRim, matchParent());
        right.addView(stage, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout under = new LinearLayout(this);
        under.setOrientation(LinearLayout.HORIZONTAL);
        under.setGravity(Gravity.CENTER_VERTICAL);
        under.setClipChildren(false);
        under.setClipToPadding(false);
        LinearLayout captionCol = new LinearLayout(this);
        captionCol.setOrientation(LinearLayout.VERTICAL);
        TextView counter = new TextView(this);
        counter.setTextColor(ACCENT);
        counter.setTextSize(12f);
        counter.setTypeface(fontMedium);
        CompatApi.letterSpacing(counter, 0.08f);
        counter.setVisibility(entry.screenshots.size() > 1 ? View.VISIBLE : View.GONE);
        captionCol.addView(counter);
        TextView caption = new TextView(this);
        caption.setTextColor(0xD9FFFFFF);
        caption.setTextSize(14f);
        caption.setTypeface(fontRegular);
        caption.setSingleLine(true);
        caption.setEllipsize(TextUtils.TruncateAt.END);
        captionCol.addView(caption, blockParams(3));
        under.addView(captionCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ShotStage shots = new ShotStage(entry, stageImage, backdrop, counter, caption);
        if (entry.screenshots.size() > 1) {
            for (int i = 0; i < entry.screenshots.size(); i++) {
                final int index = i;
                FrameLayout thumb = new FrameLayout(this);
                thumb.setFocusable(true);
                thumb.setClickable(true);
                CompatApi.disableDefaultFocusHighlight(thumb);
                CompatApi.roundClip(thumb, dpF(8));
                thumb.addView(buildPoster(entry, entry.screenshots.get(i).url, 240), matchParent());
                View rim = createFocusRim(8);
                thumb.addView(rim, matchParent());
                thumb.setOnFocusChangeListener((v, focused) -> {
                    rim.setVisibility(focused ? View.VISIBLE : View.INVISIBLE);
                    animateScale(thumb, focused ? 1.08f : 1f);
                    if (focused) shots.show(index);
                    shots.dim();
                });
                thumb.setOnClickListener(v -> shots.show(index));
                LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(scaled(104, k), scaled(58, k));
                tLp.setMarginStart(dp(i == 0 ? 20 : 12));
                under.addView(thumb, tLp);
                shots.thumbs.add(thumb);
            }
        }
        right.addView(under, blockParams(Math.round(18 * k)));
        shots.show(0);
        content.addView(right, rightLp);

        dialog.setContentView(root);
        dialog.setOnDismissListener(d -> {
            detailOpen = false;
            if (demo != null && resumed) demo.play();
            // The gallery may have been redrawn meanwhile: the opened card's place in the new one.
            Object tag = previousFocus == null ? null : previousFocus.getTag();
            View same = tag instanceof String ? galleryHost.findViewWithTag(tag) : null;
            if (same != null) same.requestFocus();
            else if (previousFocus != null) previousFocus.requestFocus();
        });
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(PAGE_INK));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        // The demo is hidden behind this page: no reason to keep drawing it.
        detailOpen = true;
        if (demo != null) demo.stop();
        dialog.show();
        primaryFocus.requestFocus();
    }

    /** The detail page's screenshot stage: the large view, its counter and caption, the thumbnails and the wash. */
    private final class ShotStage {
        final StoreEntry entry;
        final FrameLayout image;
        final ImageView wash;
        final TextView counter, caption;
        final List<View> thumbs = new ArrayList<>();
        int shown = -1;

        ShotStage(StoreEntry entry, FrameLayout image, ImageView wash, TextView counter, TextView caption) {
            this.entry = entry; this.image = image; this.wash = wash; this.counter = counter; this.caption = caption;
        }

        void show(int index) {
            if (index == shown) return;
            shown = index;
            String url = index < entry.screenshots.size() ? entry.screenshots.get(index).url : null;
            image.removeAllViews();
            image.addView(buildPoster(entry, url, 1280), matchParent());
            String text = url == null ? "" : entry.screenshots.get(index).caption;
            caption.setText(text);
            caption.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
            counter.setText(String.format(java.util.Locale.ROOT, "%02d / %02d", index + 1, entry.screenshots.size()));
            dim();
            if (url == null) {
                // Nothing to wash the page with but the stage's own colour.
                Drawable light = image.getChildCount() > 0 ? image.getChildAt(0).getBackground() : null;
                wash.setImageDrawable(light instanceof GradientDrawable ? light.getConstantState().newDrawable().mutate() : null);
                return;
            }
            loadImage(url, 160, wash, bitmap -> {
                // Shrunk to a few dozen pixels and stretched back, only the screenshot's light remains.
                wash.setImageBitmap(Bitmap.createScaledBitmap(bitmap, 32, 18, true));
                wash.setAlpha(0f);
                wash.animate().alpha(1f).setDuration(animateFocus ? 480 : 0).start();
            });
        }

        void dim() {
            for (int i = 0; i < thumbs.size(); i++) {
                View thumb = thumbs.get(i);
                thumb.setAlpha(i == shown || thumb.isFocused() ? 1f : 0.42f);
            }
        }
    }

    /** The whole description, on a sheet that scrolls with the remote's arrows; Back closes it. */
    private void showFullText(String title, String text) {
        Dialog sheet = new TvDialog(this);
        sheet.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(32), dp(26), dp(32), dp(26));
        box.setBackground(QuickSettingsGlass.dialogSurface(dpF(24), dpF(1)));
        TextView heading = new TextView(this);
        heading.setText(title);
        heading.setTextColor(0xFFFFFFFF);
        heading.setTextSize(20f);
        heading.setTypeface(fontMedium);
        box.addView(heading);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.setFocusable(true);
        CompatApi.disableDefaultFocusHighlight(scroll);
        TextView body = new TextView(this);
        body.setText(text);
        body.setTextColor(0xD9FFFFFF);
        body.setTextSize(15f);
        body.setTypeface(fontRegular);
        body.setLineSpacing(dpF(6), 1f);
        scroll.addView(body);
        int maxHeight = Math.round(getResources().getDisplayMetrics().heightPixels * 0.6f);
        box.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        scroll.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t > maxHeight) {
                ViewGroup.LayoutParams lp = scroll.getLayoutParams();
                lp.height = maxHeight;
                scroll.post(() -> scroll.setLayoutParams(lp));
            }
        });
        ((LinearLayout.LayoutParams) scroll.getLayoutParams()).topMargin = dp(14);
        sheet.setContentView(box);
        DialogMotion.configure(sheet, Math.min(getResources().getDisplayMetrics().widthPixels - dp(96), dp(640)),
                ViewGroup.LayoutParams.WRAP_CONTENT, 0.6f);
        sheet.show();
        scroll.requestFocus();
    }

    private void rise(View view, long delay) {
        view.setAlpha(0f);
        view.setTranslationY(dpF(16));
        view.animate().alpha(1f).translationY(0f).setStartDelay(delay).setDuration(420)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(2f)).start();
    }

    private View detailStatus(StoreEntry entry, boolean active) {
        if (!HomeContentRegistry.switchedOn(this)) return statusPill(0x14FFFFFF, 0x2EFFFFFF, 0x8CF5F7FA, 0xB3F5F7FA,
                getString(R.string.ext_header_off));
        boolean allowed = allowed(entry);
        return statusPill(active ? 0x1F4CD98B : 0x1FFFB36B, active ? 0x404CD98B : 0x40FFB36B,
                active ? EMERALD : 0xFFFFB36B, active ? 0xFFB4F6D1 : 0xFFFFD9AE,
                getString(active ? R.string.ext_badge_enabled : allowed ? R.string.ext_status_needs_row
                        : onFirstRow(entry) ? R.string.ext_status_needs_allow : R.string.ext_status_needs_both));
    }

    /** What happens after the press: Home focuses the app, or (with a dock) asks which first-row place it takes. */
    private int afterAddNote(boolean onFirstRow) {
        return onFirstRow || !dockRow ? R.string.ext_after_add : R.string.ext_after_add_pick;
    }

    private View statusPill(int fill, int border, int dotColor, int textColor, String text) {
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(11), dp(5), dp(13), dp(5));
        pill.setBackground(roundRect(fill, border, 13));
        View dot = new View(this);
        dot.setBackground(circleShape(dotColor, 0));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(6), dp(6));
        dotLp.setMarginEnd(dp(8));
        pill.addView(dot, dotLp);
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextColor(textColor);
        label.setTextSize(12.5f);
        label.setTypeface(fontMedium);
        label.setSingleLine(true);
        pill.addView(label);
        return pill;
    }

    private TextView detailButton(int labelRes, boolean primary) {
        TextView button = dialogPillButton(labelRes, primary);
        button.setTextSize(14f);
        button.setPadding(dp(24), 0, dp(24), 0);
        button.setBackground(pillSurface(primary ? 0x33FFFFFF : 0x14FFFFFF, primary ? 0x4DFFFFFF : 0x24FFFFFF, 22));
        return button;
    }

    /** A secondary action without a surface until it is focused, for what undoes rather than does. */
    private TextView quietButton(int labelRes) {
        TextView button = dialogPillButton(labelRes, false);
        button.setTextSize(12.5f);
        button.setTextColor(0x99FFFFFF);
        button.setPadding(dp(16), 0, dp(16), 0);
        button.setBackground(pillSurface(0x00FFFFFF, 0x00FFFFFF, 19));
        button.setOnFocusChangeListener((v, focused) -> {
            button.setTextColor(focused ? INK_DARK : 0x99FFFFFF);
            animateScale(button, focused ? 1.03f : 1f);
        });
        return button;
    }

    private void addAction(LinearLayout row, TextView button) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44));
        if (row.getChildCount() > 0) lp.setMarginStart(dp(12));
        row.addView(button, lp);
    }

    private static FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private LinearLayout.LayoutParams wrapParams(int topMarginPx) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = topMarginPx;
        return params;
    }

    private LinearLayout.LayoutParams wrapParams(int topMarginDp, int heightDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(heightDp));
        params.topMargin = dp(topMarginDp);
        params.setMarginStart(-dp(16));
        return params;
    }

    private int scaled(int valueDp, float k) {
        return Math.round(dpF(valueDp) * k);
    }

    private TextView smallNote(String text) {
        TextView note = new TextView(this);
        note.setText(text);
        note.setTextColor(0x88FFFFFF);
        note.setTextSize(12f);
        note.setTypeface(fontRegular);
        note.setLineSpacing(dpF(2.5f), 1f);
        return note;
    }

    private TextView statusLine(int res, int color) {
        TextView line = new TextView(this);
        line.setText(res);
        line.setTextColor(color);
        line.setTextSize(12f);
        line.setTypeface(fontMedium);
        return line;
    }

    /**
     * The owner chose to show this extension on Home: their press is the consent (the button and the note under it
     * say what it does), then Home places it in the first row and focuses it, so its content appears.
     */
    private void enableOnHome(HomeContentRegistry.Extension ext) {
        if (childBlocked) {
            Toast.makeText(this, R.string.home_content_child_disabled, Toast.LENGTH_SHORT).show();
            return;
        }
        if (!HomeContentRegistry.allowed(this, ext)) {
            ProductEvents.send(this, "extension", "step", "allow");
            HomeContentRegistry.allow(this, ext, true);
        }
        // Content switched off on this page would leave Home showing nothing after this press: the press turns it on.
        if (!HomeContentRegistry.switchedOn(this)) HomeContentRegistry.switchOn(this, true);
        showOnHome(ext);
    }

    /** Back to Home with this extension's tile: Home moves it into the first row when needed and focuses it. */
    private void showOnHome(HomeContentRegistry.Extension ext) {
        if (!resumed) {
            showOnHomeWhenResumed = ext;
            return;
        }
        if (!ExtensionSetup.onFirstRow(this, ext.key())) ProductEvents.send(this, "extension", "step", "place");
        try {
            MainActivity.requestExtensionPlacement(ext.key());
            startActivity(new Intent(this, MainActivity.class).putExtra(MainActivity.EXTRA_ADD_EXTENSION, ext.key()));
            finish();
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * After "Add to Home" installed its app: allow it and send it to Home, but only when the installed app is an
     * extension signed by the certificate the catalogue pins (the download was checked against it too).
     */
    private void completeAdd() {
        String pkg = addingPackage, certificate = addingCertificate;
        if (pkg == null || installingPackage != null || installDialog != null) return;
        HomeContentRegistry.Extension ext = findInstalledByPackage(pkg);
        boolean installed;
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            installed = true;
        } catch (PackageManager.NameNotFoundException absent) {
            installed = false;
        }
        if (!installed) return;   // the install result is still on its way
        addingPackage = null;
        addingCertificate = null;
        if (ext == null || certificate == null || !certificate.equals(ext.signer)) {
            ProductEvents.send(this, "extension", "step", "add", "result", "not_extension");
            Toast.makeText(this, getString(R.string.ext_install_done, appLabel(pkg)), Toast.LENGTH_SHORT).show();
            return;
        }
        enableOnHome(ext);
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
        address.setTextSize(12.5f);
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
        if (repo.detailed && repo.stars + repo.forks > 0) facts.add(getString(R.string.ext_repo_stats, repo.stars, repo.forks));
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
        line.setTextSize(12f);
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
        installHandoff.cancel();
        ProductEvents.send(this, "extension", "step", "download", "result", "start", "source", entry.official ? "official" : "community");
        if (Build.VERSION.SDK_INT < 21) {
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
            return;
        }
        // Android 8+ asks once per installing app. Ask before downloading, not after a large download is blocked;
        // a verified file stays cached, so the next press installs at once.
        // Some firmware (Dangbei, for one) removes that settings page: then go on to its own install screen.
        if (ApkInstaller.askPermission(this, "extension")) {
            Toast.makeText(this, R.string.ext_install_permission, Toast.LENGTH_LONG).show();
            ProductEvents.send(this, "extension", "step", "download", "result", "needs_permission");
            installAfterPermission = entry;   // continues in onResume once allowed
            return;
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
            closeInstallSession();
            installingFile = null;
            installingPackage = null;
            addingPackage = null;   // cancelled before the installer
            addingCertificate = null;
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
                    page.installHandoff.whenResumed(() -> {
                        if (page.destroyed || page.installDialog != dialog) return;
                        status.setText(R.string.ext_install_opening);
                        page.installingPackage = entry.packageName;
                        page.installingFile = target;
                        page.installSession = ApkInstaller.install(page, target, page.installWorker,
                                ACTION_INSTALL_RESULT,
                                () -> page.installHandoff.whenResumed(page::installOnScreen), page::installerReturned);
                    });
                });
                ProductEvents.send(app, "extension", "step", "download", "result", "ok");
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
        addingPackage = null;
        addingCertificate = null;
        installTask = null;
        installDialog = null;
        dialog.dismiss();
        if (message != 0) Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    /**
     * A session that could not install hands the APK to the system install screen (see ApkInstaller). "Add to Home"
     * stays pending: onResume looks for the app again once the screen is closed.
     */
    private void installOnScreen() {
        closeInstallSession();
        File file = installingFile;
        installingFile = null;   // the screen still reads it: keep the cached file
        String pkg = addingPackage, certificate = addingCertificate;
        finishInstall(-1);
        if (file == null || !file.isFile()) {
            Toast.makeText(this, R.string.ext_install_error, Toast.LENGTH_LONG).show();
            return;
        }
        addingPackage = pkg;
        addingCertificate = certificate;
        ProductEvents.send(this, "extension", "step", "install", "result", "screen");
        ApkInstaller.openScreenOnly(this, file, installWorker, installHandoff.dispatcher(), () -> {
            addingPackage = null;
            addingCertificate = null;
            Toast.makeText(this, R.string.ext_install_error, Toast.LENGTH_LONG).show();
        });
    }

    /** 0: installed; -1: the person declined; otherwise a message to show. Clears the downloaded file either way. */
    private void finishInstall(int result) {
        closeInstallSession();
        File file = installingFile;
        String pkg = installingPackage;
        installingFile = null;
        installingPackage = null;
        if (file != null) installWorker.execute(() -> ShareCodeApkRepository.deleteCachedApk(file));
        Dialog dialog = installDialog;
        installTask = null;
        installDialog = null;
        if (dialog != null) dialog.dismiss();
        if (result != 0) {
            addingPackage = null;
            addingCertificate = null;
        }
        // "Add to Home" goes on to Home once the app is found (completeAdd); a plain install only says it is done.
        if (result == 0 && pkg != null && !pkg.equals(addingPackage)) {
            Toast.makeText(this, getString(R.string.ext_install_done, appLabel(pkg)), Toast.LENGTH_SHORT).show();
        } else if (result > 0) {
            Toast.makeText(this, result, Toast.LENGTH_LONG).show();
        }
    }

    private void installerReturned() {
        String pkg = addingPackage, certificate = addingCertificate;
        finishInstall(-1);
        addingPackage = pkg;
        addingCertificate = certificate;
        discoverInstalledExtensions();
    }

    private void closeInstallSession() {
        installHandoff.cancel();
        if (installSession != null) installSession.close();
        installSession = null;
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

    /**
     * The installed app's own icon, full-bleed in a rounded square (adaptive icons drop the device's mask so every
     * card has the same shape); an app not on this TV gets its initial on a tile coloured from its package name.
     */
    private View buildIconTile(StoreEntry entry, int sizeDp) {
        FrameLayout box = new FrameLayout(this);
        float radius = dpF(sizeDp * 0.24f);
        CompatApi.roundClip(box, radius);
        box.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        Drawable icon = installedIcon(entry);
        if (icon != null) {
            Drawable bleed = fullBleed(icon);
            if (bleed != null) {
                icon = bleed;
            } else {
                GradientDrawable plate = new GradientDrawable();
                plate.setColor(0x1AFFFFFF);
                plate.setCornerRadius(radius);
                box.setBackground(plate);
            }
            ImageView image = new ImageView(this);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setImageDrawable(icon);
            // An adaptive icon's visible square is the middle two thirds of its layers.
            int side = bleed != null ? Math.round(dp(sizeDp) * 1.5f) : ViewGroup.LayoutParams.MATCH_PARENT;
            box.addView(image, new FrameLayout.LayoutParams(side, side, Gravity.CENTER));
            return box;
        }
        float hue = (entry.packageName.hashCode() & 0x7FFFFFFF) % 360;
        int top = Color.HSVToColor(new float[]{hue, 0.42f, 0.62f});
        int bottom = Color.HSVToColor(new float[]{(hue + 28f) % 360f, 0.58f, 0.30f});
        GradientDrawable fill = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{top, bottom});
        fill.setCornerRadius(radius);
        box.setBackground(fill);
        TextView letter = new TextView(this);
        letter.setText(entry.name.isEmpty() ? "·"
                : new String(Character.toChars(entry.name.codePointAt(0))).toUpperCase(java.util.Locale.ROOT));
        letter.setTextColor(0xF2FFFFFF);
        letter.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, dp(sizeDp) * 0.42f);
        letter.setTypeface(fontMedium);
        letter.setGravity(Gravity.CENTER);
        letter.setIncludeFontPadding(false);
        box.addView(letter, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return box;
    }

    private Drawable installedIcon(StoreEntry entry) {
        if (entry.installed == null) return null;
        try {
            return getPackageManager().getActivityIcon(entry.installed.activity);
        } catch (Exception | LinkageError missing) {
            return null;
        }
    }

    /** An adaptive icon without the device's mask, or null for any other icon. */
    private static Drawable fullBleed(Drawable icon) {
        Drawable[] layers = Build.VERSION.SDK_INT >= 26 ? adaptiveLayers(icon) : null;
        return layers == null ? null : new android.graphics.drawable.LayerDrawable(layers);
    }

    /** An adaptive icon's background and foreground layers, or null for any other icon. */
    @android.annotation.TargetApi(26)
    private static Drawable[] adaptiveLayers(Drawable icon) {
        if (!(icon instanceof android.graphics.drawable.AdaptiveIconDrawable)) return null;
        android.graphics.drawable.AdaptiveIconDrawable adaptive = (android.graphics.drawable.AdaptiveIconDrawable) icon;
        Drawable back = adaptive.getBackground(), fore = adaptive.getForeground();
        return back == null || fore == null ? null : new Drawable[]{back, fore};
    }

    /** The colour an icon is mostly made of, weighted towards its saturated pixels and evened out in brightness. */
    private static int ambientOf(Drawable icon) {
        try {
            Bitmap small = Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888);
            Rect bounds = icon.copyBounds();
            icon.setBounds(0, 0, 12, 12);
            icon.draw(new Canvas(small));
            icon.setBounds(bounds);
            int color = ambientOf(small);
            small.recycle();
            return color;
        } catch (RuntimeException unreadable) {
            return 0;
        }
    }

    private static int ambientOf(Bitmap bitmap) {
        float[] hsv = new float[3];
        float red = 0, green = 0, blue = 0, weight = 0;
        for (int y = 0; y < bitmap.getHeight(); y++) {
            for (int x = 0; x < bitmap.getWidth(); x++) {
                int pixel = bitmap.getPixel(x, y);
                if (Color.alpha(pixel) < 96) continue;
                Color.colorToHSV(pixel, hsv);
                float w = 0.15f + hsv[1] * hsv[2];
                red += Color.red(pixel) * w;
                green += Color.green(pixel) * w;
                blue += Color.blue(pixel) * w;
                weight += w;
            }
        }
        if (weight == 0f) return 0;
        Color.colorToHSV(Color.rgb(Math.round(red / weight), Math.round(green / weight), Math.round(blue / weight)), hsv);
        hsv[1] = Math.min(0.7f, hsv[1] * 1.25f);
        hsv[2] = 0.72f;
        return Color.HSVToColor(hsv);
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
        label.setTextSize(11f);
        label.setTypeface(fontMedium);
        pill.addView(label);
        return pill;
    }

    /** Extension content is switched off for all of Home: nothing shows, whatever each app's own setup. */
    private View buildOffBadge() {
        TextView label = new TextView(this);
        label.setText(R.string.ext_badge_off);
        label.setTextColor(0xCCF5F7FA);
        label.setTextSize(11f);
        label.setTypeface(fontMedium);
        label.setPadding(dp(9), dp(3), dp(9), dp(3));
        label.setBackground(roundRect(0xB3141820, 0x44FFFFFF, 9));
        return label;
    }

    private View buildStepsLeftBadge(int steps) {
        TextView label = new TextView(this);
        label.setText(getResources().getQuantityString(R.plurals.ext_badge_steps_left, steps, steps));
        label.setTextColor(0xFFFFD9AE);
        label.setTextSize(11f);
        label.setTypeface(fontMedium);
        label.setPadding(dp(9), dp(3), dp(9), dp(3));
        label.setBackground(roundRect(0xB3301E0C, 0x66FFB36B, 9));
        return label;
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

    /** Frame locked to a width-to-height ratio. */
    private static final class AspectFrame extends FrameLayout {
        private final float ratio;

        AspectFrame(android.content.Context context, float ratio) {
            super(context);
            this.ratio = ratio;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int width = MeasureSpec.getSize(widthMeasureSpec);
            if (width > 0) {
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(Math.round(width / ratio), MeasureSpec.EXACTLY));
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
