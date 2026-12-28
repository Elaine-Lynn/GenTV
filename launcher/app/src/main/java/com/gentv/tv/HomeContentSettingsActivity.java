package com.gentv.tv;

import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.os.Handler;
import android.os.Looper;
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

import androidx.collection.LruCache;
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
    private static final int FOCUS_WHITE = 0xF7FFFFFF;

    /** One card: a catalogue entry (possibly installed) or an installed GHCP 1 app the catalogue does not list. */
    static final class StoreEntry {
        final String name;
        final ExtensionCatalog.Presentation presentation;
        final ExtensionGroup group;
        final String subtitle;
        final String description;
        final String author;
        final String tags;
        final String versionName;
        final String iconUrl;
        final boolean official;
        final boolean listed;
        final List<ExtensionCatalog.Shot> screenshots;
        /** What the app shows on Home when its icon is focused (catalogue entries only). */
        final List<String> homeShows;
        final HomeContentRegistry.Extension installed;
        final String packageName;
        final ExtensionCatalog.Repository repository;
        final ExtensionCatalog.Apk apk;
        /** The installed version, when a listed app is installed. */
        final ExtensionUpdates.Build build;
        /** The catalogue's APK can replace the installed one. */
        final boolean update;

        // Catalogue packages are unique, including across installation. Local-only apps can expose
        // several extension activities in one package, so keep their component identity.
        String focusKey() {
            return listed ? packageName : installed.key();
        }

        StoreEntry(String name, String subtitle, String description, String author, String tags,
                   String versionName, boolean official, boolean listed,
                   List<ExtensionCatalog.Shot> screenshots, HomeContentRegistry.Extension installed,
                   ExtensionUpdates.Build build) {
            this(ExtensionCatalog.Presentation.NONE, name, subtitle, description, author, tags, versionName, "", official, listed,
                    screenshots, java.util.Collections.<String>emptyList(), installed,
                    installed == null ? "" : installed.activity.getPackageName(), null, null, build, false);
        }

        StoreEntry(ExtensionCatalog.Presentation presentation, String name, String subtitle, String description, String author, String tags,
                   String versionName, String iconUrl, boolean official, boolean listed,
                   List<ExtensionCatalog.Shot> screenshots, List<String> homeShows,
                   HomeContentRegistry.Extension installed,
                   String packageName, ExtensionCatalog.Repository repository, ExtensionCatalog.Apk apk,
                   ExtensionUpdates.Build build, boolean update) {
            this.build = build;
            this.update = update;
            this.presentation = presentation;
            this.group = ExtensionGroup.forCategory(presentation.category);
            this.iconUrl = iconUrl;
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
    private ExtensionGallery gallery;
    private final DialogSlot<Dialog> detailDialog = new DialogSlot<>(Dialog::dismiss);
    private final DialogSlot<Dialog> detailOverlay = new DialogSlot<>(Dialog::dismiss);

    private ExtensionCatalog catalogSource;
    private CatalogState catalogState = CatalogState.LOADING;
    private final List<ExtensionCatalog.Entry> catalogEntries = new ArrayList<>();
    private final List<StoreEntry> catalog = new ArrayList<>();
    private final List<HomeContentRegistry.Extension> installedExtensions = new ArrayList<>();
    /** The installed extensions' versions, by package. */
    private final Map<String, ExtensionUpdates.Build> installedBuilds = new HashMap<>();
    /** Installed APKs already hashed, or being hashed, since the extensions were last looked up. */
    private final Set<String> hashedBuilds = new HashSet<>();
    private final PageWorker imageLoader = new PageWorker(Executors.newFixedThreadPool(2));
    private final PageWorker localImageLoader = new PageWorker(Executors.newSingleThreadExecutor(
            PageWorker.daemonThreads("extension-artwork")));
    private final Handler imageResults = new Handler(Looper.getMainLooper());
    private static final class ScreenshotCache extends LruCache<String, Bitmap> {
        ScreenshotCache() { super(4 * 1024 * 1024); }
        @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
    }
    private final LruCache<String, Bitmap> screenshots = new ScreenshotCache();
    private final ListArtworkRequests<String, Bitmap> covers =
            new ListArtworkRequests<>(screenshots, imageLoader, imageResults::post);
    private final ListArtworkRequests<String, InstalledArtwork> installedArtwork = new ListArtworkRequests<>(
            new LruCache<String, InstalledArtwork>(4 * 1024 * 1024) {
                @Override protected int sizeOf(String key, InstalledArtwork art) { return art.bitmap.getByteCount(); }
            }, localImageLoader, imageResults::post);
    private final PageCallbacks<HomeContentSettingsActivity> callbacks = new PageCallbacks<>(this);
    private volatile boolean destroyed;

    private static final String TAG = "GenTV/Extensions";
    private static final String ACTION_INSTALL_RESULT = "com.gentv.tv.action.EXTENSION_INSTALL_RESULT";
    /**
     * Downloads run one at a time and away from the screenshot loader. So do look-ups of installed extensions: on a
     * bad network the loader can be stuck for long, and an installed app must still show up.
     */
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
    /** An update in progress. The system install screen reports nothing, so the new version itself says it is done. */
    private String updatingPackage;
    /** An install waiting for the owner to allow GenTV to install apps; it continues on return. */
    private StoreEntry installAfterPermission;
    /** An extension to show on Home once this page is in front again (starting Home from behind may be refused). */
    private HomeContentRegistry.Extension showOnHomeWhenResumed;
    private boolean resumed;
    private boolean dockRow;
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

    /**
     * Android 5 closes its confirmation before it installs, so this page has then already stopped waiting for the
     * session. The app itself being replaced or added completes the update or "Add to Home".
     */
    private final BroadcastReceiver packageInstalled = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String pkg = intent.getData() == null ? null : intent.getData().getSchemeSpecificPart();
            if (pkg == null || installingPackage != null || installDialog != null) return;
            if (pkg.equals(updatingPackage) || pkg.equals(addingPackage)) discoverInstalledExtensions();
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
        childBlocked = childProtection();
        fontMedium = UiFont.get(this, R.string.font_medium);
        fontRegular = UiFont.get(this, R.string.font_regular);
        java.util.Locale locale = CompatApi.locale(getResources().getConfiguration());
        catalogSource = new ExtensionCatalog(this, locale != null && "zh".equalsIgnoreCase(locale.getLanguage()));

        FrameLayout content = findViewById(R.id.extContent);
        gallery = new ExtensionGallery(this);
        content.addView(gallery, new FrameLayout.LayoutParams(-1, -1));
        loadWallpaper();
        renderGallery();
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
        // Sent for a new app and, after its removal broadcast, for an updated one. Only the system can send it.
        IntentFilter packages = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
        packages.addDataScheme("package");
        registerReceiver(packageInstalled, packages);
        installReceiverRegistered = true;
    }

    private void closePage() {
        if (destroyed) return;
        destroyed = true;
        installHandoff.close();
        if (catalogSource != null) catalogSource.close();
        covers.close();
        installedArtwork.close();
        imageLoader.close();
        localImageLoader.close();
        closeInstallSession();
        installWorker.close();
        if (installReceiverRegistered) {
            unregisterReceiver(installResult);
            unregisterReceiver(packageInstalled);
            installReceiverRegistered = false;
        }
        if (installDialog != null) installDialog.dismiss();
        detailOverlay.close();
        detailDialog.close();
        callbacks.close();
    }

    @Override protected void onStop() {
        if (isFinishing()) closePage();
        super.onStop();
    }

    @Override protected void onResume() {
        super.onResume();
        if (gallery == null) return;
        resumed = true;
        boolean protectedNow = childProtection();
        if (childBlocked != protectedNow) {
            childBlocked = protectedNow;
            renderGallery();
        }
        if (installSession != null) installSession.resume();
        installHandoff.resume();
        if (showOnHomeWhenResumed != null) {
            HomeContentRegistry.Extension ext = showOnHomeWhenResumed;
            showOnHomeWhenResumed = null;
            showOnHome(ext);
            return;
        }
        StoreEntry waiting = installAfterPermission;
        installAfterPermission = null;
        if (waiting != null && !blocked() && Build.VERSION.SDK_INT >= 26 && !ApkInstaller.needsPermission(this)) {
            startInstall(waiting);
        } else if (waiting != null) {
            addingPackage = null;
            addingCertificate = null;
            updatingPackage = null;
        } else if ((addingPackage != null || updatingPackage != null) && installDialog == null && installingPackage == null) {
            discoverInstalledExtensions();   // back from the install screen: completeAdd once the app is there
        }
        // Back from Home or Settings: the first row or a consent may have changed meanwhile.
        if (!installedExtensions.isEmpty() && !setupSignature().equals(renderedSetup)) renderGallery();
    }

    @Override protected void onPause() {
        resumed = false;
        installHandoff.pause();
        if (installSession != null) installSession.pause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        closePage();
        ViewGroup root = findViewById(android.R.id.content);
        PageImages.release(root);
        root.removeAllViews();
        super.onDestroy();
    }

    boolean allowed(StoreEntry entry) {
        return entry.installed != null && HomeContentRegistry.allowed(this, entry.installed);
    }

    boolean onFirstRow(StoreEntry entry) {
        return entry.installed != null && ExtensionSetup.onFirstRow(this, entry.installed.key());
    }

    /** Installed, allowed and in Home's first row: the only state in which the app really shows content. */
    boolean active(StoreEntry entry) {
        return ExtensionSetup.active(entry.installed != null, allowed(entry), onFirstRow(entry));
    }

    int activeCount() {
        int count = 0;
        Set<String> firstRow = firstRowKeys();
        for (HomeContentRegistry.Extension ext : installedExtensions) {
            if (firstRow.contains(ext.key()) && HomeContentRegistry.allowed(this, ext)) count++;
        }
        return count;
    }

    Set<String> firstRowKeys() { return new HashSet<>(ExtensionSetup.firstRowKeys(this)); }

    /** Each installed extension's consent and first-row place, to redraw only when one of them changed. */
    private String setupSignature() {
        StringBuilder value = new StringBuilder();
        Set<String> firstRow = firstRowKeys();
        for (HomeContentRegistry.Extension ext : installedExtensions) {
            value.append(ext.key()).append(HomeContentRegistry.allowed(this, ext) ? '+' : '-')
                    .append(firstRow.contains(ext.key()) ? '+' : '-').append('\n');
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
        renderGallery();
    }

    private void rebuildCatalog() {
        catalog.clear();
        List<ExtensionUpdates.Build> unknown = new ArrayList<>();
        for (ExtensionCatalog.Entry entry : catalogEntries) {
            HomeContentRegistry.Extension installed = findInstalledByPackage(entry.packageName);
            ExtensionUpdates.Build build = installed == null ? null : installedBuilds.get(entry.packageName);
            ExtensionUpdates.State state = installed == null ? ExtensionUpdates.State.CURRENT : ExtensionUpdates.state(
                    entry.apk, installed.signer, build, ExtensionUpdates.savedHash(this, build));
            if (state == ExtensionUpdates.State.UNKNOWN && hashedBuilds.add(entry.packageName)) unknown.add(build);
            catalog.add(new StoreEntry(entry.presentation, entry.name, entry.summary, entry.description, entry.author,
                    TextUtils.join(" · ", entry.tags), entry.versionName, entry.iconUrl, entry.official, true,
                    entry.screenshots, entry.homeShows, installed, entry.packageName,
                    entry.repository, entry.apk, build, state == ExtensionUpdates.State.UPDATE));
        }
        if (!unknown.isEmpty()) hashInstalled(unknown);
    }

    /** Settles the apps whose version code is the catalogue's own; each installed APK is read only once. */
    private void hashInstalled(List<ExtensionUpdates.Build> builds) {
        Context app = getApplicationContext();
        PageCallbacks<HomeContentSettingsActivity> ui = callbacks;
        imageLoader.execute(() -> {
            for (ExtensionUpdates.Build build : builds) ExtensionUpdates.hash(app, build);
            ui.post(page -> {
                page.rebuildCatalog();
                for (StoreEntry entry : page.catalog) {
                    if (!entry.update) continue;
                    page.renderGallery();
                    return;
                }
            });
        });
    }

    private void discoverInstalledExtensions() {
        android.content.Context app = getApplicationContext();
        PageCallbacks<HomeContentSettingsActivity> ui = callbacks;
        installWorker.execute(() -> {
            List<HomeContentRegistry.Extension> found = HomeContentRegistry.all(app);
            Map<String, ExtensionUpdates.Build> builds = new HashMap<>();
            for (HomeContentRegistry.Extension ext : found) {
                String pkg = ext.activity.getPackageName();
                builds.put(pkg, ExtensionUpdates.installed(app, pkg));
            }
            ui.post(page -> {
                page.installedExtensions.clear();
                page.installedExtensions.addAll(found);
                page.installedBuilds.clear();
                page.installedBuilds.putAll(builds);
                page.hashedBuilds.clear();
                page.rebuildCatalog();
                page.renderGallery();
                page.completeAdd();
                page.completeUpdate();
            });
        });
    }

    private List<StoreEntry> unlistedApps() {
        List<StoreEntry> list = new ArrayList<>();
        for (HomeContentRegistry.Extension ext : installedExtensions) {
            StoreEntry listed = null;
            for (StoreEntry entry : catalog) {
                if (entry.installed == ext) listed = entry;
            }
            if (listed != null) continue;
            ExtensionUpdates.Build build = installedBuilds.get(ext.activity.getPackageName());
            list.add(new StoreEntry(ext.label, ext.activity.getPackageName(),
                    getString(R.string.ext_meta_local_desc), "", "",
                    build == null ? "" : build.versionName, false, false,
                    java.util.Collections.<ExtensionCatalog.Shot>emptyList(), ext, build));
        }
        return list;
    }


    static final class InstalledArtwork {
        final Bitmap bitmap;
        final boolean banner;

        InstalledArtwork(Bitmap bitmap, boolean banner) {
            this.bitmap = bitmap;
            this.banner = banner;
        }
    }

    boolean loadInstalledArtwork(StoreEntry entry, int width, int height,
                                 ListArtworkRequests.Binding<InstalledArtwork> target) {
        if (destroyed || entry.installed == null) return false;
        ComponentName component = entry.installed.activity;
        ExtensionUpdates.Build build = entry.build;
        String version = build == null ? "unknown" : build.versionCode + ":" + build.updatedAt;
        String key = entry.installed.key() + ":" + version + ":" + width + "x" + height;
        Context app = getApplicationContext();
        return installedArtwork.load(key, target,
                () -> readInstalledArtwork(app.getPackageManager(), component, width, height));
    }

    private static InstalledArtwork readInstalledArtwork(PackageManager pm, ComponentName component,
                                                         int width, int height)
            throws PackageManager.NameNotFoundException {
        if (Build.VERSION.SDK_INT >= 20) {
            try {
                Drawable banner = pm.getActivityBanner(component);
                if (banner == null) banner = pm.getApplicationBanner(component.getPackageName());
                Bitmap bitmap = ListArtwork.render(banner, width, height, true);
                if (bitmap != null) return new InstalledArtwork(bitmap, true);
            } catch (Exception | LinkageError | OutOfMemoryError missing) {
                // A missing or unreadable banner still has an app icon as a fallback.
            }
        }
        Bitmap icon = ListArtwork.render(pm.getActivityIcon(component), width, height, false);
        return icon == null ? null : new InstalledArtwork(icon, false);
    }

    private void renderGallery() {
        renderedSetup = setupSignature();
        List<StoreEntry> items = new ArrayList<>(catalog);
        items.addAll(unlistedApps());
        gallery.submit(items);
    }

    @Override public void onBackPressed() {
        if (gallery == null || !gallery.backToContent()) super.onBackPressed();
    }

    boolean animateFocus() { return animateFocus; }
    boolean displayOn() { return HomeContentRegistry.switchedOn(this); }
    boolean blocked() { return childBlocked; }

    private boolean childProtection() {
        return ChildLock.state(this).getBoolean(ChildSettingsActivity.ENABLED, false) || ChildLock.locked(this);
    }
    boolean loading() { return catalogState == CatalogState.LOADING; }
    boolean unavailable() { return catalogState == CatalogState.UNAVAILABLE; }

    void retryCatalog() {
        if (loading()) return;
        catalogState = CatalogState.LOADING;
        renderGallery();
        loadCatalog();
    }

    String status(StoreEntry e) {
        return getString(statusLabel(blocked(), displayOn(), allowed(e), onFirstRow(e)));
    }

    static int statusLabel(boolean blocked, boolean display, boolean allowed, boolean firstRow) {
        if (blocked) return R.string.ext_blocked;
        if (!display) return R.string.ext_paused;
        if (firstRow) return allowed ? R.string.ext_badge_enabled : R.string.ext_pending_allow;
        return allowed ? R.string.ext_pending_row : R.string.ext_pending_both;
    }

    boolean updatable(StoreEntry e) { return e.update && !blocked() && !requiresNewerAndroid(e); }

    boolean requiresNewerAndroid(StoreEntry entry) {
        return entry.apk != null && !entry.apk.supportsSdk(Build.VERSION.SDK_INT);
    }

    String androidRequirement(int sdk) {
        String version = ApkMinSdk.androidRelease(sdk);
        String minimum = version.isEmpty() ? getString(R.string.ext_sdk_level, sdk)
                : getString(R.string.ext_android_sdk, version, sdk);
        String current = getString(R.string.ext_android_sdk, Build.VERSION.RELEASE, Build.VERSION.SDK_INT);
        return getString(R.string.ext_android_requirement, minimum, current);
    }

    /** "1.2 → 1.3", or the one name both builds carry. */
    String versions(StoreEntry e) {
        String from = e.build == null ? "" : ExtensionUpdates.label(e.build.versionName);
        String to = ExtensionUpdates.label(e.versionName);
        return from.isEmpty() || from.equals(to) ? to : to.isEmpty() ? from : from + " → " + to;
    }

    int action(StoreEntry e) {
        if (e.installed == null) return blocked() ? R.string.ext_blocked
                : e.apk == null ? R.string.ext_unavailable : R.string.ext_action_install;
        return installedAction(blocked(), displayOn(), allowed(e), onFirstRow(e));
    }

    static int installedAction(boolean blocked, boolean display, boolean allowed, boolean firstRow) {
        if (blocked) return R.string.ext_blocked;
        if (!firstRow) return allowed ? R.string.ext_row : R.string.ext_both;
        if (!allowed) return R.string.ext_action_allow;
        return display ? R.string.ext_action_view : R.string.ext_restore;
    }

    private void loadWallpaper() {
        ImageView wallpaper = findViewById(R.id.extWallpaper);
        wallpaper.setBackgroundColor(0xff0b192c);
        Context app = getApplicationContext();
        PageCallbacks<HomeContentSettingsActivity> ui = callbacks;
        imageLoader.execute(() -> {
            try {
                Bitmap frame = chosenWallpaper(app);
                if (frame == null) {
                    android.graphics.BitmapFactory.Options options = new android.graphics.BitmapFactory.Options();
                    options.inPreferredConfig = Bitmap.Config.RGB_565;
                    frame = android.graphics.BitmapFactory.decodeResource(app.getResources(), R.drawable.ext_alpine, options);
                }
                Bitmap ready = frame;
                ui.post(page -> ((ImageView) page.findViewById(R.id.extWallpaper)).setImageBitmap(ready));
            } catch (OutOfMemoryError ignored) {
                // The page still has a solid navy background.
            }
        });
    }

    private static Bitmap chosenWallpaper(Context app) {
        try {
            WallpaperThumbnail.Source source = WallpaperThumbnail.Source.current(app);
            if (source.isFallback()) return null;
            android.graphics.BitmapFactory.Options options = new android.graphics.BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            source.decode(app, options);
            if (options.outWidth <= 0 || options.outHeight <= 0) return null;
            options.inJustDecodeBounds = false;
            options.inSampleSize = 1;
            options.inPreferredConfig = Bitmap.Config.RGB_565;
            while ((long) options.outWidth * options.outHeight / options.inSampleSize / options.inSampleSize > 2304000L)
                options.inSampleSize *= 2;
            Bitmap frame = source.decode(app, options);
            return frame == null || WallpaperThumbnail.flat(frame) ? null : frame;
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    /** Discard queued work when the remote moves. An in-flight request can still warm the cache. */
    Future<?> loadShot(String url, int width, ImageView image, TextView message) {
        if (destroyed) return null;
        image.setTag(url);
        Bitmap hit = screenshots.get(url);
        if (hit != null) {
            image.setImageBitmap(hit);
            message.setText("");
            return null;
        }
        ExtensionCatalog source = catalogSource;
        PageCallbacks<HomeContentSettingsActivity> ui = callbacks;
        java.lang.ref.WeakReference<ImageView> target = new java.lang.ref.WeakReference<>(image);
        java.lang.ref.WeakReference<TextView> note = new java.lang.ref.WeakReference<>(message);
        return imageLoader.submit(() -> {
            Bitmap result;
            try {
                result = source.screenshot(url, width);
            } catch (Exception | OutOfMemoryError failed) {
                result = null;
            }
            Bitmap ready = result;
            ui.post(page -> {
                if (ready != null) page.screenshots.put(url, ready);
                ImageView v = target.get();
                TextView label = note.get();
                if (v == null || label == null || !url.equals(v.getTag())) return;
                if (ready == null) { label.setText(R.string.ext_preview_failed); return; }
                label.setText("");
                v.setImageBitmap(ready);
                if (page.animateFocus) {
                    v.setAlpha(0f);
                    v.animate().alpha(1f).setDuration(160).start();
                }
            });
        });
    }

    boolean cached(String url) { return screenshots.get(url) != null; }

    void loadCover(String url, int width, ListArtworkRequests.Binding<Bitmap> target) {
        if (destroyed || url == null || url.isEmpty()) return;
        ExtensionCatalog source = catalogSource;
        if (source != null) covers.load(url, target, () -> source.icon(url, width));
    }

    void showDetail(StoreEntry entry) {
        if (destroyed || isFinishing() || isDestroyed()) return;
        detailOverlay.dismiss();
        new ExtensionDetail(this, entry).open();
    }

    boolean showDetailWindow(Dialog dialog) {
        return DialogSlot.show(this, detailDialog, dialog);
    }

    void openApp(StoreEntry entry) {
        try {
            startActivity(new Intent(Intent.ACTION_MAIN).setComponent(entry.installed.activity)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
        }
    }

    private void switchDisplay(boolean on) {
        HomeContentRegistry.switchOn(this, on);
        ProductEvents.send(this, "extension", "step", on ? "switch_on" : "switch_off");
        renderGallery();
    }

    void displaySettings() {
        if (blocked()) {
            showFullText(getString(R.string.ext_display), getString(R.string.home_content_child_disabled));
            return;
        }
        boolean on = displayOn();
        prompt(getString(R.string.ext_hero_switch), on ? R.string.ext_pause_note : R.string.ext_restore_note,
                on ? R.string.ext_pause : R.string.ext_restore, () -> switchDisplay(!on));
    }

    void confirmAdd(StoreEntry entry, Dialog dialog) {
        if (childProtection()) {
            Toast.makeText(this, R.string.home_content_child_disabled, Toast.LENGTH_SHORT).show();
            return;
        }
        if (entry.installed == null && requiresNewerAndroid(entry)) {
            Toast.makeText(this, androidRequirement(entry.apk.minSdk), Toast.LENGTH_LONG).show();
            return;
        }
        Runnable proceed = () -> {
            dialog.dismiss();
            if (entry.installed != null) {
                if (active(entry)) ProductEvents.send(this, "extension", "step", "view");
                enableOnHome(entry.installed);
            } else if (entry.apk != null) beginDownload(entry);
        };
        if (displayOn()) proceed.run();
        else prompt(entry.name, R.string.ext_restore_note, R.string.ext_restore, proceed);
    }

    private void beginDownload(StoreEntry entry) {
        if (childProtection() || installDialog != null || destroyed) return;
        addingPackage = entry.packageName;
        addingCertificate = entry.apk.certificate;
        ProductEvents.send(this, "extension", "step", "add");
        startInstall(entry);
    }

    void update(StoreEntry entry) {
        if (childProtection()) {
            Toast.makeText(this, R.string.home_content_child_disabled, Toast.LENGTH_SHORT).show();
            return;
        }
        if (installDialog != null || destroyed) return;
        updatingPackage = entry.packageName;
        ProductEvents.send(this, "extension", "step", "update");
        startInstall(entry);
    }

    void confirmStop(StoreEntry entry, Dialog dialog) {
        prompt(entry.name, R.string.ext_stop_note, R.string.ext_action_revoke, () -> {
            HomeContentRegistry.allow(this, entry.installed, false);
            ProductEvents.send(this, "extension", "step", "revoke");
            dialog.dismiss();
            renderGallery();
        });
    }

    private void downloadFailed(Dialog dialog, StoreEntry entry) {
        if (installDialog != dialog) return;
        boolean updating = updatingPackage != null;
        closeInstallDialog(dialog, 0);
        prompt(entry.name, R.string.ext_install_failed, R.string.ext_retry_download,
                () -> { if (updating) update(entry); else beginDownload(entry); });
    }

    private void prompt(String title, int reason, int action, Runnable confirm) {
        Dialog prompt = new TvDialog(this);
        prompt.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(32), dp(30), dp(32), dp(30));
        body.setBackground(QuickSettingsGlass.dialogSurface(dpF(24), dpF(1)));
        TextView heading = new TextView(this);
        heading.setText(title);
        heading.setTypeface(fontMedium);
        heading.setTextColor(INK_LIGHT);
        heading.setTextSize(25);
        body.addView(heading);
        TextView note = new TextView(this);
        note.setText(reason);
        note.setTextSize(17);
        note.setTextColor(0xffdae5f3);
        note.setPadding(0, dp(16), 0, dp(26));
        body.addView(note);
        LinearLayout buttons = new LinearLayout(this);
        TextView yes = dialogPillButton(action, true);
        TextView back = dialogPillButton(R.string.watchdog_back, false);
        buttons.setClipChildren(false);
        buttons.setClipToPadding(false);
        buttons.setPadding(dp(6), dp(4), dp(6), dp(4));
        buttons.addView(yes, new LinearLayout.LayoutParams(dp(280), dp(50)));
        buttons.addView(back, new LinearLayout.LayoutParams(dp(150), dp(50)));
        ((LinearLayout.LayoutParams) back.getLayoutParams()).leftMargin = dp(16);
        body.addView(buttons);
        yes.setOnClickListener(v -> { prompt.dismiss(); confirm.run(); });
        back.setOnClickListener(v -> prompt.dismiss());
        prompt.setContentView(body);
        DialogMotion.configure(prompt, Math.min(getResources().getDisplayMetrics().widthPixels - dp(48), dp(600)),
                ViewGroup.LayoutParams.WRAP_CONTENT, 0.65f);
        if (DialogSlot.show(this, detailOverlay, prompt)) yes.requestFocus();
    }

    /** The whole description, on a sheet that scrolls with the remote's arrows; Back closes it. */
    void showFullText(String title, String text) {
        showFullText(title, text, null);
    }

    void showFullText(String title, String text, Runnable stopShowing) {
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
        int maxHeight = Math.round(getResources().getDisplayMetrics().heightPixels
                * (stopShowing == null ? 0.6f : 0.48f));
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
        if (stopShowing != null) {
            TextView stop = dialogPillButton(R.string.ext_action_revoke, false);
            stop.setPadding(dp(22), 0, dp(22), 0);
            stop.setOnClickListener(v -> { sheet.dismiss(); stopShowing.run(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(46));
            lp.topMargin = dp(16);
            box.addView(stop, lp);
        }
        sheet.setContentView(box);
        DialogMotion.configure(sheet, Math.min(getResources().getDisplayMetrics().widthPixels - dp(96), dp(640)),
                ViewGroup.LayoutParams.WRAP_CONTENT, 0.6f);
        if (DialogSlot.show(this, detailOverlay, sheet)) scroll.requestFocus();
    }

    /** What happens after the press: Home focuses the app, or (with a dock) asks which first-row place it takes. */
    int afterAddNote(boolean onFirstRow) {
        return onFirstRow || !dockRow ? R.string.ext_after_add : R.string.ext_after_add_pick;
    }

    private void enableOnHome(HomeContentRegistry.Extension ext) {
        if (childProtection()) {
            Toast.makeText(this, R.string.home_content_child_disabled, Toast.LENGTH_SHORT).show();
            return;
        }
        if (!HomeContentRegistry.allowed(this, ext)) {
            ProductEvents.send(this, "extension", "step", "allow");
            HomeContentRegistry.allow(this, ext, true);
        }
        // Content switched off on this page would leave Home showing nothing after this press: the press turns it on.
        if (!displayOn()) switchDisplay(true);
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
            Toast.makeText(this, getString(R.string.ext_no_provider, appLabel(pkg)), Toast.LENGTH_LONG).show();
            return;
        }
        enableOnHome(ext);
    }

    /** Back from the system install screen: the update is done once the catalogue has nothing newer. */
    private void completeUpdate() {
        String pkg = updatingPackage;
        if (pkg == null || installingPackage != null || installDialog != null) return;
        for (StoreEntry entry : catalog) {
            if (!pkg.equals(entry.packageName) || entry.update || entry.installed == null) continue;
            updatingPackage = null;
            Toast.makeText(this, getString(R.string.ext_update_done, appLabel(pkg)), Toast.LENGTH_SHORT).show();
            return;
        }
    }

    /**
     * Downloads the catalogue's APK, checks its size, SHA-256, package and signing certificate against the entry,
     * then installs it through a package session. A failed check deletes the file.
     */
    private void startInstall(StoreEntry entry) {
        if (installDialog != null || destroyed) return;
        installHandoff.cancel();
        if (requiresNewerAndroid(entry)) {
            addingPackage = null;
            addingCertificate = null;
            updatingPackage = null;
            Toast.makeText(this, androidRequirement(entry.apk.minSdk), Toast.LENGTH_LONG).show();
            return;
        }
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
        if (!entry.iconUrl.isEmpty()) {
            icon.getLayoutParams().width = dp(96);
            ListArtworkRequests.Binding<Bitmap> binding = new ListArtworkRequests.Binding<>(
                    bitmap -> ExtensionScreen.applyCover(icon, bitmap, bitmap.getWidth() > bitmap.getHeight() * 1.2f, 0));
            icon.setTag(binding);
            loadCover(entry.iconUrl, 258, binding);
            CompatApi.roundClip(icon, dp(9));
        }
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
            updatingPackage = null;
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
                int actualMinSdk = ApkMinSdk.read(target);
                if (actualMinSdk > Build.VERSION.SDK_INT) {
                    ProductEvents.send(app, "extension", "step", "download", "result", "fail", "reason", "min_sdk");
                    ShareCodeApkRepository.deleteCachedApk(target);
                    ui.post(page -> {
                        if (page.installDialog != dialog) return;
                        page.closeInstallDialog(dialog, 0);
                        page.showFullText(entry.name, page.androidRequirement(actualMinSdk));
                    });
                    return;
                }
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
                ui.post(page -> page.downloadFailed(dialog, entry));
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
        updatingPackage = null;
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
        String pkg = addingPackage, certificate = addingCertificate, updating = updatingPackage;
        finishInstall(-1);
        if (file == null || !file.isFile()) {
            Toast.makeText(this, R.string.ext_install_error, Toast.LENGTH_LONG).show();
            return;
        }
        addingPackage = pkg;
        addingCertificate = certificate;
        updatingPackage = updating;
        ProductEvents.send(this, "extension", "step", "install", "result", "screen");
        ApkInstaller.openScreenOnly(this, file, installWorker, installHandoff.dispatcher(), () -> {
            addingPackage = null;
            addingCertificate = null;
            updatingPackage = null;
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
            Toast.makeText(this, getString(pkg.equals(updatingPackage) ? R.string.ext_update_done
                    : R.string.ext_install_done, appLabel(pkg)), Toast.LENGTH_SHORT).show();
        } else if (result > 0) {
            Toast.makeText(this, result, Toast.LENGTH_LONG).show();
        }
        updatingPackage = null;
    }

    private void installerReturned() {
        String pkg = addingPackage, certificate = addingCertificate, updating = updatingPackage;
        finishInstall(-1);
        addingPackage = pkg;
        addingCertificate = certificate;
        updatingPackage = updating;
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
    void animateScale(View view, float target) {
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

    private StateListDrawable pillSurface(int idleFill, int idleBorder, int radiusDp) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, roundRect(FOCUS_WHITE, 0, radiusDp));
        states.addState(new int[]{android.R.attr.state_pressed}, roundRect(0xDDFFFFFF, 0, radiusDp));
        states.addState(new int[]{}, roundRect(idleFill, idleBorder, radiusDp));
        return states;
    }

}
