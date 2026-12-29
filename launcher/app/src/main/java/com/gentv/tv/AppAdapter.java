package com.gentv.tv;

import android.animation.ObjectAnimator;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * App tiles. The first {@link MainActivity#COLUMNS} positions are the pinned dock (favourites, fixed order,
 * then empty slots up to a full row, see {@link DockSlots}), then the module cards the owner chose to show
 * (by label), the rest is alphabetical.
 */
public class AppAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
    /** Vendor Etna helper apps are system components, not user-facing Home tiles. */
    private static final Pattern ETNA_PACKAGE = Pattern.compile("^com\\.dangbei\\.lerad\\.etna(?:\\..+)?$");

    interface TileListener {
        void onTileFocused(int position, View card);

        /** Called for a D-pad direction key on a tile. Return true when handled (focus stays put). */
        boolean onTileVerticalKey(int position, int keyCode);

        /** Hold OK on a tile: the activity shows the tile menu (move, remove from Home, app info). */
        void onTileLongPress(int position, View card);
    }

    static final class Entry {
        static final int APP = 0, HOME_SETTINGS = 1, CARD = 2, EMPTY = 3, SOURCE = 4, FOLDER = 5;
        String inputId;

        final int kind;
        final String label;
        final ComponentName component;
        final String pkg;
        final Drawable banner;
        final Drawable icon;
        /** Text under the tile when it is focused in the grid: the label, plus the caption for a card. */
        final String name;
        /** Ambient glow colour; 0 until sampled from the banner, or the card's accent from the start. */
        int ambient;
        /** Icon fallback card fill, top and bottom colour; null until sampled from the icon. */
        int[] backdrop;

        Entry(String label, ComponentName component, Drawable banner, Drawable icon) {
            this(APP, label, component, banner, icon, null, 0);
        }

        Entry(int kind, String label, ComponentName component, Drawable banner, Drawable icon, String caption, int accent) {
            this.kind = kind;
            this.label = label;
            this.component = component;
            this.pkg = component.getPackageName();
            this.banner = banner;
            this.icon = icon;
            this.name = caption == null ? label : label + " \u00B7 " + caption;
            this.ambient = accent;
        }
    }

    private final Map<String, Entry> folderApps = new HashMap<>();
    private final Map<String, LoadedApp> loadedByComponent = new HashMap<>();

    static final float FOCUS_SCALE = 1.10f;
    /** Design size of a tile (dp); tiles shrink from here when the columns don't fit, see tileWidthPx. */
    static final float DESIGN_W_DP = 180f, DESIGN_H_DP = 101f;

    /**
     * Tile width for a grid of this inner width: the cell minus room for the focus zoom and the glass
     * highlight, capped at the design size so 4 columns on a 1080p TV look exactly as before.
     */
    static int tileWidthPx(int innerWidthPx, int columns, float density) {
        int design = Math.round(DESIGN_W_DP * density);
        if (innerWidthPx <= 0 || columns <= 0) return design;
        int cell = innerWidthPx / columns;
        int fit = (int) ((cell - 12 * density) / FOCUS_SCALE);
        return Math.max(Math.round(80 * density), Math.min(design, fit));
    }

    /** The tile's height for its column's banner width: 16:9-ish for a banner, the side of a square or circle. */
    static int tileHeightPx(int tileWidthPx) {
        return Math.round(tileWidthPx * TileStyle.heightRatio());
    }

    /** Height of one grid item: the tile, the name label under it and the item's own padding. */
    static int itemHeightPx(int tileHeightPx, float density) {
        return itemHeightPx(tileHeightPx, true, density);
    }

    /** The same for either layout: the plain grid (dock_row false) uses the compact spacing. */
    static int itemHeightPx(int tileHeightPx, boolean dockRow, float density) {
        return tileHeightPx + Math.round((dockRow ? ITEM_EXTRA_DP : COMPACT_ITEM_EXTRA_DP) * density);
    }

    /**
     * dock_row false: 4dp padding above and below, a 4dp gap and a 20dp name label, and 16dp kept under the last
     * row. The plain grid fits more rows on the screen, and with item_app.xml's roomier spacing the tiles came
     * out small with wide gaps between them.
     */
    static final float COMPACT_ITEM_EXTRA_DP = 4 + 4 + 4 + 20;
    static final float COMPACT_BOTTOM_ROOM_DP = 16;

    /** item_app.xml: 8dp padding above and below, a 7dp gap and the 22dp name label under the tile. */
    static final float ITEM_EXTRA_DP = 45;
    /** DockDecoration's offsets above and below the dock row. */
    static final float DOCK_EXTRA_DP = 6 + 12;
    /** Room kept under the last row rows_below_dock asks for (MainActivity places the dock with the same). */
    static final float BOTTOM_ROOM_DP = 30;
    /** Room kept above the dock for the dock title (48sp hero name plus its 40dp gap) when dock_title is on. */
    static final float TITLE_ROOM_DP = 104;
    /** dock_row false: room above the first row for its zoom and glass (MainActivity places the grid with it). */
    static final float TOP_ROOM_DP = 12;

    /**
     * Tile width that fits the columns across and, with rows_below_dock > 0, the dock (with its title above it,
     * if shown) plus that many rows down the grid's height; the smaller wins. With rows_below_dock = 0, or before
     * the grid has a height, only the width counts, as before. Without this, 2 or 3 rows below the dock did not
     * fit: the dock was pushed to the top and its title drew over the clock. With dock_row false there is no band
     * or title to make room for: the first row plus rows_below_dock rows fit under a small top margin.
     */
    static int tileWidthPx(int innerWidthPx, int gridHeightPx, int columns, int rowsBelowDock, boolean dockTitle,
                           boolean dockRow, float density) {
        int w = tileWidthPx(innerWidthPx, columns, density);
        if (gridHeightPx <= 0 || rowsBelowDock <= 0) return w;
        float reserved = (dockRow ? DOCK_EXTRA_DP + BOTTOM_ROOM_DP + (dockTitle ? TITLE_ROOM_DP : 0)
                : TOP_ROOM_DP + COMPACT_BOTTOM_ROOM_DP) * density;
        float perItem = (gridHeightPx - reserved) / (rowsBelowDock + 1);
        float tileH = perItem - (dockRow ? ITEM_EXTRA_DP : COMPACT_ITEM_EXTRA_DP) * density;
        int byHeight = Math.round(tileH / TileStyle.heightRatio());
        // Shrink at most to MIN_HEIGHT_FIT of the width-only size. Below that the tiles look lost in their wide
        // columns (2 rows under a titled dock came out at 80dp); the rows that still don't fit run off the bottom
        // and scroll, and MainActivity keeps the title's room above the dock.
        return Math.max(Math.max(Math.round(80 * density), Math.round(w * MIN_HEIGHT_FIT)), Math.min(w, byHeight));
    }

    /** The smallest share of the width-only tile size that fitting rows_below_dock into the height may go to. */
    static final float MIN_HEIGHT_FIT = 0.85f;

    private final Context ctx;
    private final AppBannerCache bannerCache;
    private final int rowsBelowDock;
    private final boolean dockTitle;
    /** The owner's saved order (reorder button, Order): key -> rank. Empty when there is none or it no longer applies. */
    private Map<String, Integer> savedRanks = Collections.emptyMap();
    /** Dock size recorded with the saved order (Order.docked), or -1: then dock_apps says which tiles are docked. */
    private int savedDocked = -1;
    /** Reorder mode: no empty dock slots, so every position holds a tile that can move. */
    private boolean reordering;
    private final TileListener listener;
    private final int dockSize;
    /** config dock_row: false makes the dock apps the first tiles of one plain grid (names shown, no empty slots). */
    private final boolean dockRow;
    /** config single_row: tiles sit in one sideways row, each as wide as a grid column would be. */
    private final boolean singleRow;
    /** config always_show_names: the alpha of an unfocused tile's name (0 hides it). */
    private final float restNameAlpha;
    /** cinematic_home: only then does a launch record the last-opened app the shelf uses. */
    private final boolean cinematic;
    /** Dock order (config.xml dock_apps, or a theme's config.json). */
    private final List<String> favourites;
    /** Grid apps fill the dock slots dock_apps leaves free (config.xml, fill_dock). */
    private final boolean fillDock;
    /** Dock apps found at the last reload, and the empty slots after them. */
    private int docked, emptySlots;
    /** Never shown as tiles (res/values/config.xml, hidden_apps). */
    private final Set<String> hidden;
    /** Apps pre-seeded into the App library's "added" set (config.xml library_apps); empty by default. */
    private final Set<String> libraryPreload;
    private final boolean animations;
    private final boolean advancedEffects;
    /** Well-known content apps a new install keeps on Home though they came with the TV (config.xml). */
    private final Set<String> contentApps;
    /**
     * System apps the system apps folder may hold at the last reload(), in it or on Home: not cards, not hidden and
     * not in one of the owner's folders. Its "Choose apps" sheet lists these.
     */
    private final Map<String, Entry> systemCandidates = new java.util.LinkedHashMap<>();
    /** The owner's system apps folder choices at the last reload(). */
    private SystemFolder.Choices systemChoices = new SystemFolder.Choices();
    /** Folder key to its apps on Home at the last reload(), the system apps folder included. */
    private final Map<String, List<Entry>> folderMembers = new HashMap<>();
    private final Set<String> visibleFolderPackages=new HashSet<>();
    /**
     * How much MainActivity narrowed the grid on each side for a closer tile spacing (TileStyle.sideInsetPx). Tiles
     * are sized for the full width, so a closer spacing moves them together without making them smaller.
     */
    private int spacingInset;
    /** Packages with a leanback entry at the last reload(): their tiles launch with the leanback category. */
    private Set<String> leanbackPackages = new HashSet<>();
    private final boolean showHomeSettings;
    /** Calmer motion for weak GPUs (config.xml, reduced_motion): no overshoot, shorter fades. */
    private final boolean reducedMotion;
    /** Package to the action its tile sends instead of the start screen (config.xml, launch_actions). */
    private final Map<String, String> launchActions;
    /** Hold OK opens the activity's tile menu (config.xml, tile_menu); false opens App info, as before. */
    private final boolean tileMenu;
    /** Tile names and bundled banners used when the app has no TV banner (config.xml). */
    private final Map<String, String> appLabels, appBanners;
    /** Tint icon fallback tiles; apps with a valid TV banner still show that banner. */
    private final boolean uniformTiles;
    /** Packages drawn from their icon when no valid TV banner is available (config.xml icon_tiles). */
    private final Set<String> iconTiles;
    private final List<Entry> items = new ArrayList<>();
    private final Set<String> homePackages = new HashSet<>();
    /** Packages that got an app tile in the last reload(), folder members included (AppIconMirror). */
    private final Set<String> tilePackages = new HashSet<>();

    AppAdapter(Context ctx, TileListener listener, int dockSize, Config cfg) {
        this.ctx = ctx;
        this.listener = listener;
        this.dockSize = dockSize;
        this.favourites = cfg.dockApps;
        this.fillDock = cfg.fillDock;
        this.hidden = new HashSet<>(cfg.hiddenApps);
        this.libraryPreload = new HashSet<>(cfg.libraryApps);
        this.animations = cfg.animations;
        this.advancedEffects = cfg.animations && cfg.advancedEffects;
        this.showHomeSettings = cfg.showHomeSettingsShortcut;
        this.reducedMotion = cfg.reducedMotion;
        this.rowsBelowDock = cfg.rowsBelowDock;
        this.dockTitle = cfg.dockTitle;
        this.dockRow = cfg.dockRow;
        this.singleRow = cfg.singleRow;
        this.restNameAlpha = cfg.alwaysShowNames ? 0.75f : 0f;
        this.cinematic = cfg.cinematicHome;
        this.launchActions = cfg.launchActions;
        this.iconTiles = new HashSet<>(Arrays.asList(ctx.getResources().getStringArray(R.array.icon_tiles)));
        this.contentApps = new HashSet<>(Arrays.asList(ctx.getResources().getStringArray(R.array.unfolded_system_apps)));
        this.tileMenu = cfg.tileMenu;
        this.appLabels = cfg.appLabels;
        this.appBanners = cfg.appBanners;
        this.uniformTiles = cfg.uniformTiles;
        bannerCache = new AppBannerCache(ctx, BannerArtSize.width(
                Math.round(DESIGN_W_DP * ctx.getResources().getDisplayMetrics().density), artworkScale()));
        // Tiles keep their identity across reload(), so a focused tile stays on its app instead of
        // its view being rebound to whatever app now sits in that slot.
        setHasStableIds(true);
    }

    /**
     * Rebuilds the tiles. A shown module card stands in for every tile of its package (same component,
     * so focus follows it); hidden_apps wins over a card, and a card's package in dock_apps takes that slot.
     */
    static final class LoadedApp {
        final ResolveInfo info;
        final String label;
        final Drawable banner, icon;
        LoadedApp(ResolveInfo info, String label, Drawable banner, Drawable icon) {
            this.info = info; this.label = label; this.banner = banner; this.icon = icon;
        }
    }

    static final class LoadedApps {
        final List<LoadedApp> apps;
        final Set<String> tvPackages;
        final boolean homeSettings;
        LoadedApps(List<LoadedApp> apps, Set<String> tvPackages, boolean homeSettings) {
            this.apps = apps; this.tvPackages = tvPackages; this.homeSettings = homeSettings;
        }
    }

    private static Set<String> packagesOf(List<ResolveInfo> apps) {
        Set<String> packages = new HashSet<>();
        for (ResolveInfo info : apps) if (info.activityInfo != null) packages.add(info.activityInfo.packageName);
        return packages;
    }

    private static List<ResolveInfo> homeLaunchers(List<ResolveInfo> leanback, List<ResolveInfo> handheld) {
        List<ResolveInfo> result = new ArrayList<>(leanback);
        Set<String> packages = packagesOf(leanback);
        for (ResolveInfo info : handheld) {
            if (info.activityInfo != null && info.activityInfo.exported
                    && packages.add(info.activityInfo.packageName)) result.add(info);
        }
        return result;
    }

    /** Project the Home catalogue for Launcher settings without loading any tile artwork. */
    static Set<String> packagesOnHome(Context context, Config config, List<ResolveInfo> leanback, List<ResolveInfo> handheld) {
        Set<String> hidden = new HashSet<>(config.hiddenApps);
        List<Cards.Card> cards = config.moduleCards ? CardFeature.run(() -> Cards.shown(Cards.discover(
                context, hidden, () -> Cards.load(Cards.storeFile(context)), leanback)),
                Collections.emptyList()) : Collections.emptyList();
        HomeVisibility visibility = HomeVisibility.load(context, hidden, config.libraryApps, cards);
        org.json.JSONObject folders = DesktopStore.inputSettings(context).optJSONObject("folders");
        Set<String> grouped = folders == null ? Collections.emptySet() : DesktopExtras.members(folders);
        Set<String> visibleMembers = new HashSet<>();
        if (folders != null) {
            for (java.util.Iterator<String> it = folders.keys(); it.hasNext();) {
                String folder = it.next();
                if (visibility.hiddenKeys.contains(folder)) continue;
                org.json.JSONArray members = folders.optJSONObject(folder).optJSONArray("apps");
                for (int i = 0; members != null && i < members.length(); i++) visibleMembers.add(members.optString(i));
            }
        }

        Set<String> packages = new HashSet<>();
        for (ResolveInfo info : homeLaunchers(leanback, handheld)) {
            if (info.activityInfo == null || !info.activityInfo.exported) continue;
            ComponentName component = new ComponentName(info.activityInfo.packageName, info.activityInfo.name);
            String key = component.flattenToShortString();
            if (visibility.shows(component.getPackageName(), key)
                    && (!grouped.contains(key) || visibleMembers.contains(key))) packages.add(component.getPackageName());
        }
        return packages;
    }

    static final class HomeVisibility {
        private final String self;
        private final Set<String> themeHidden, added, removed, hiddenKeys;
        private final Map<String, String> cardKeys;

        HomeVisibility(String self, Set<String> themeHidden, Set<String> added, Set<String> removed,
                       Set<String> hiddenKeys, Map<String, String> cardKeys) {
            this.self = self;
            this.themeHidden = themeHidden;
            this.added = added;
            this.removed = removed;
            this.hiddenKeys = hiddenKeys;
            this.cardKeys = cardKeys;
        }

        static HomeVisibility load(Context context, Set<String> themeHidden, Collection<String> preloaded, List<Cards.Card> cards) {
            Set<String> added = new HashSet<>(LibraryApps.load(context));
            added.addAll(preloaded);
            Map<String, String> cardKeys = new HashMap<>();
            for (Cards.Card card : cards) cardKeys.put(card.pkg, card.component.flattenToShortString());
            return new HomeVisibility(context.getPackageName(), themeHidden, added, LibraryApps.loadRemoved(context),
                    DesktopStore.hiddenKeys(context), cardKeys);
        }

        boolean shows(String pkg, String key) {
            String cardKey = cardKeys.get(pkg);
            return !pkg.equals(self) && !ETNA_PACKAGE.matcher(pkg).matches()
                    && LibraryApps.visible(true, themeHidden.contains(pkg), added.contains(pkg), removed.contains(pkg))
                    && !hiddenKeys.contains(key) && (cardKey == null || cardKey.equals(key));
        }
    }

    /** Package/resource I/O only. Called by Home's app worker, never by a layout or resume callback. */
    LoadedApps loadApps(List<ResolveInfo> leanback) {
        bannerCache.clear();
        PackageManager pm = ctx.getPackageManager();
        List<ResolveInfo> found = homeLaunchers(leanback, pm.queryIntentActivities(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0));
        List<LoadedApp> loaded = new ArrayList<>();
        boolean icons = TileStyle.icons();
        org.json.JSONObject settings = DesktopStore.inputSettings(ctx);
        org.json.JSONObject folders = settings.optJSONObject("folders");
        Set<String> grouped = folders == null ? Collections.emptySet() : DesktopExtras.members(folders);
        SystemFolder.Choices choices = SystemFolder.Choices.of(settings);
        // An app the owner added in the library is loaded even when the theme hides it: reload() shows it.
        Set<String> added = new HashSet<>(LibraryApps.load(ctx));
        added.addAll(libraryPreload);
        for (ResolveInfo ri : found) {
            if (Thread.currentThread().isInterrupted()) break;
            if (ri.activityInfo == null || !ri.activityInfo.exported) continue;
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(ctx.getPackageName()) || ETNA_PACKAGE.matcher(pkg).matches()
                    || !LibraryApps.loaded(hidden.contains(pkg), added.contains(pkg))) continue;
            String label = pkg;
            String key = new ComponentName(pkg, ri.activityInfo.name).flattenToShortString();
            boolean folderIcon = grouped.contains(key) || SystemFolder.systemApp(ri.activityInfo.applicationInfo)
                    && choices.collects(key, favourites.contains(pkg), contentApps.contains(pkg));
            Drawable banner = null, icon = null;
            try { label = Cards.cleanLabel(String.valueOf(ri.loadLabel(pm)), pkg); }
            catch (RuntimeException | LinkageError unreadable) { /* The package may have been removed mid-scan. */ }
            try { if (!icons) banner = loadBanner(pm, ri); }
            catch (RuntimeException | LinkageError | OutOfMemoryError unreadable) { /* Use the icon. */ }
            try { if (icons || banner == null || folderIcon) icon = AppIcons.fit(ri.loadIcon(pm)); }
            catch (RuntimeException | LinkageError | OutOfMemoryError unreadable) { /* Keep a text tile. */ }
            loaded.add(new LoadedApp(ri, label, banner, icon));
        }
        return new LoadedApps(loaded, packagesOf(leanback), showHomeSettings
                && pm.resolveActivity(new Intent(Settings.ACTION_HOME_SETTINGS), 0) != null);
    }

    /** Rebuild tile order and folders using an already loaded snapshot; no installed-app resource reads. */
    void reload(List<Cards.Card> cards, LoadedApps loaded) {
        loadedByComponent.clear();
        for (LoadedApp app : loaded.apps) loadedByComponent.put(new ComponentName(
                app.info.activityInfo.packageName, app.info.activityInfo.name).flattenToShortString(), app);
        org.json.JSONObject inputSettings = DesktopStore.inputSettings(ctx);
        org.json.JSONObject folders = inputSettings.optJSONObject("folders");
        Set<String> grouped = folders == null ? Collections.emptySet() : DesktopExtras.members(folders);
        leanbackPackages = loaded.tvPackages;
        HomeVisibility visibility = HomeVisibility.load(ctx, hidden, libraryPreload, cards);
        // Include ordinary Android launchers too; prefer the TV entry for dual-category apps.
        Map<String, Cards.Card> cardByPkg = new HashMap<>();
        for (Cards.Card c : cards) cardByPkg.put(c.pkg, c);
        List<Entry> fresh = new ArrayList<>();
        boolean iconShapes = TileStyle.icons();
        // System apps go into the system apps folder at the end of Home, unless they are cards or in one of the
        // owner's own folders. The owner's choice for an app comes next (SystemFolder.Choices); without one, dock
        // apps and, on a new install, well-known content apps stay on Home.
        Set<String> systemApps = new HashSet<>();
        SystemFolder.Choices choices = SystemFolder.Choices.of(inputSettings);
        systemChoices = choices;
        Map<String, Entry> candidates = new HashMap<>();
        tilePackages.clear();
        // Some system apps declare two leanback entry points under one name (Sony's Timers & Clock on the
        // BRAVIA VU31), which would show as two identical tiles: keep the first per package and label.
        Set<String> seen = new HashSet<>();
        for (LoadedApp app : loaded.apps) {
            ResolveInfo ri = app.info;
            if (ri.activityInfo == null || !ri.activityInfo.exported) continue;
            String pkg = ri.activityInfo.packageName;
            ComponentName component = new ComponentName(pkg, ri.activityInfo.name);
            if (!visibility.shows(pkg, component.flattenToShortString())) continue;
            Cards.Card card = cardByPkg.get(pkg);
            // Same cleaner as the card prompt: an app label with a bidi override or line separator must not
            // redraw the tile name as something else (#117).
            String label = card != null ? card.label : Cards.cleanLabel(
                    appLabels.containsKey(pkg) ? appLabels.get(pkg) : app.label, pkg);
            label = DesktopStore.name(ctx, component.flattenToShortString(), label);
            if (!seen.add(component.flattenToShortString())) continue;
            boolean inFolder = grouped.contains(component.flattenToShortString());
            boolean candidate = !inFolder && card == null && SystemFolder.systemApp(ri.activityInfo.applicationInfo);
            if (candidate && choices.collects(component.flattenToShortString(), favourites.contains(pkg), contentApps.contains(pkg))) {
                systemApps.add(component.flattenToShortString());
            }
            tilePackages.add(pkg);
            // Artwork mirrored on the GenTV server comes before the app's own TV banner, but never over a custom
            // image the owner chose. Without mirrored artwork every app uses its TV banner first, as before.
            // Folder members only need labels until they are placed on Home again.
            Drawable banner, icon;
            if (iconShapes) {
                // Square and circle tiles (TileStyle) show the app's own icon, edge to edge when it can be.
                icon = inFolder ? null : app.icon;
                banner = IconArt.fullBleed(icon);
            } else {
                Drawable mirrored = inFolder ? null : AppIconMirror.banner(ctx, pkg);
                banner = mirrored == null ? null : DesktopExtras.image(ctx, component.flattenToShortString());
                if (mirrored != null && banner == null) banner = mirrored;
                if (!inFolder && banner == null) banner = app.banner;
                if (!inFolder && banner == null) banner = DesktopExtras.image(ctx, component.flattenToShortString());
                if (!inFolder && banner == null) banner = bundledBanner(appBanners.get(pkg));
                if (!inFolder && banner == null && app.icon != null && iconTiles.contains(pkg)) banner = iconBanner(app.icon);
                // The icon is only drawn (and sampled for the glow) when there is no banner, so a tile with a
                // banner skips loading and decoding it.
                icon = !inFolder && banner == null ? app.icon : null;
            }
            if (card != null) {
                fresh.add(new Entry(Entry.CARD, label, component, banner, icon, card.caption, card.accent));
            } else {
                Entry entry = new Entry(label, component, banner, icon);
                fresh.add(entry);
                if (candidate) candidates.put(component.flattenToShortString(), entry);
            }
        }
        org.json.JSONArray pinned = inputSettings.optJSONArray("pinnedSources");
        java.util.Map<String, String> inputs = pinned == null || pinned.length()==0 ? java.util.Collections.emptyMap() : DesktopInputs.list(ctx);
        if (pinned != null) for (int n=0;n<pinned.length();n++) {
            String id=pinned.optString(n);
            if (!inputs.containsKey(id)) continue;
            ComponentName component=DesktopInputs.component(ctx,id);
            if (DesktopStore.hidden(ctx,component.flattenToShortString())) continue;
            Entry e=new Entry(Entry.SOURCE, DesktopStore.name(ctx,component.flattenToShortString(),DesktopInputs.label(inputSettings,id,inputs.get(id))),component,null,DesktopInputs.icon(ctx,inputSettings,id),null,0);
            e.inputId=id; fresh.add(e);
        }
        folderApps.clear();
        folderMembers.clear();
        if (folders != null) {
            Set<String> members = grouped;
            for (Entry e : fresh) if(members.contains(e.component.flattenToShortString()) && (e.kind == Entry.APP || e.kind == Entry.CARD)) folderApps.put(e.component.flattenToShortString(), e);
            fresh.removeIf(e -> members.contains(e.component.flattenToShortString()));
            for (java.util.Iterator<String> it=folders.keys();it.hasNext();) {
                String key=it.next(); if(DesktopStore.hidden(ctx,key))continue;
                String name=DesktopStore.name(ctx,key,folders.optJSONObject(key).optString("name"));
                List<Entry> apps=new ArrayList<>();
                org.json.JSONArray keys=folders.optJSONObject(key).optJSONArray("apps");
                for(int n=0;keys!=null && n<keys.length();n++) { Entry member=folderApps.get(keys.optString(n));if(member!=null)apps.add(member); }
                folderMembers.put(key,apps);
                fresh.add(new Entry(Entry.FOLDER,name,ComponentName.unflattenFromString(key),
                        folderBanner(apps),CompatApi.drawable(ctx, R.drawable.ic_desktop_folder),null,0));
            }
        }
        systemCandidates.clear();
        for (Entry e : fresh) {
            Entry candidate = candidates.get(e.component.flattenToShortString());
            if (candidate == e) systemCandidates.put(e.component.flattenToShortString(), e);
        }
        List<Entry> system = new ArrayList<>();
        for (Entry e : fresh) if (e.kind == Entry.APP && systemApps.contains(e.component.flattenToShortString())) system.add(e);
        fresh.removeAll(system);
        Entry systemFolder = null;
        if (!system.isEmpty()) {
            Collections.sort(system, (a, b) -> a.label.compareToIgnoreCase(b.label));
            ComponentName key = ComponentName.unflattenFromString(SystemFolder.key(ctx));
            String name = DesktopStore.name(ctx, key.flattenToShortString(), ctx.getString(R.string.system_folder));
            for (Entry e : system) folderApps.put(e.component.flattenToShortString(), e);
            folderMembers.put(key.flattenToShortString(), system);
            systemFolder = new Entry(Entry.FOLDER, name, key, folderBanner(system),
                    CompatApi.drawable(ctx, R.drawable.ic_desktop_folder), null, 0);
            // A folder the owner moved keeps its saved place, sorted with the other tiles.
            if (choices.placed && savedRanks.containsKey(key.flattenToShortString())) {
                fresh.add(systemFolder);
                systemFolder = null;
            }
        }
        Collections.sort(fresh, (a, b) -> {
            // The owner's own order first; tiles it does not know (new installs) follow by the rule below.
            int saved = Order.compare(savedRanks, a.component.flattenToShortString(), b.component.flattenToShortString());
            if (saved != 0) return saved;
            int fa = favourites.indexOf(a.pkg), fb = favourites.indexOf(b.pkg);
            if (fa >= 0 || fb >= 0) {
                if (fa < 0) return 1;
                if (fb < 0) return -1;
                return Integer.compare(fa, fb);
            }
            // Cards come right after the configured dock apps, before the alphabetical grid.
            boolean ca = a.kind == Entry.CARD, cb = b.kind == Entry.CARD;
            if (ca != cb) return ca ? -1 : 1;
            return a.label.compareToIgnoreCase(b.label);
        });
        // Unless the owner moved it, the last tile whatever the saved order says, like other TV launchers' system folder.
        if (systemFolder != null) fresh.add(systemFolder);
        // Retain the optional Default-home tile until dependent tile-ordering work is merged.
        if (loaded.homeSettings) {
            fresh.add(new Entry(Entry.HOME_SETTINGS, ctx.getString(R.string.home_settings),
                    new ComponentName(ctx, HomeSettingsActivity.class), null,
                    CompatApi.drawable(ctx, R.drawable.ic_home_settings), null, 0));
        }
        visibleFolderPackages.clear();
        for (List<Entry> apps : folderMembers.values()) for (Entry member : apps) visibleFolderPackages.add(member.pkg);
        docked = 0;
        while (docked < fresh.size() && isDocked(fresh.get(docked))) docked++;
        emptySlots = dockRow && !reordering ? DockSlots.empty(docked, dockSize, fresh.size(), fillDock) : 0;
        for (int i = 0; i < emptySlots; i++) {
            fresh.add(docked + i, new Entry(Entry.EMPTY, "", new ComponentName(ctx, "empty-dock-slot-" + i),
                    null, null, null, 0));
        }
        items.clear();
        homePackages.clear();
        items.addAll(fresh);
        for (Entry entry : fresh) homePackages.add(entry.pkg);
        notifyDataSetChanged();
    }

    /** icon_tiles: the app's icon centred on a dark banner-shaped tile when no TV banner exists. */
    private Drawable iconBanner(Drawable icon) {
        int w = 320, h = 180, side = 104;
        android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas canvas = new android.graphics.Canvas(bmp);
        canvas.drawColor(0xFF15202B);
        icon.setBounds((w - side) / 2, (h - side) / 2, (w + side) / 2, (h + side) / 2);
        icon.draw(canvas);
        return new android.graphics.drawable.BitmapDrawable(ctx.getResources(), bmp);
    }

    /** A banner_* drawable bundled with the launcher, or null for none or a name that is not one. */
    private Drawable bundledBanner(String name) {
        if (name == null || !name.startsWith("banner_")) return null;
        int id = ctx.getResources().getIdentifier(name, "drawable", ctx.getPackageName());
        return id != 0 ? CompatApi.drawable(ctx, id) : null;
    }

    private Drawable loadBanner(PackageManager pm, ResolveInfo ri) {
        if (android.os.Build.VERSION.SDK_INT < 20) return null;
        Drawable banner = bannerResource(pm, ri, ri.activityInfo.banner);
        if (usableBanner(banner)) return banner;
        // A TV activity can declare a square or broken banner while the application has a
        // usable 16:9 one. Try the application separately before falling back to the icon.
        int appId = ri.activityInfo.applicationInfo.banner;
        if (appId != ri.activityInfo.banner) {
            banner = bannerResource(pm, ri, appId);
            if (usableBanner(banner)) return banner;
        }
        banner = AppIcons.fit(ri.activityInfo.loadBanner(pm));
        if (usableBanner(banner)) return banner;
        banner = AppIcons.fit(ri.activityInfo.applicationInfo.loadBanner(pm));
        return usableBanner(banner) ? banner : null;
    }

    private Drawable bannerResource(PackageManager pm, ResolveInfo ri, int id) {
        return AppIcons.fit(bannerCache.resource(ri, id));
    }

    @Override public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
        Holder h = (Holder) holder;
        FocusBoundaryMotion.clear(h.card);
        h.cancelLift();
        h.banner.setImageDrawable(null);
        h.icon.setImageDrawable(null);
        h.card.setOnClickListener(null);
        h.card.setOnLongClickListener(null);
        super.onViewRecycled(holder);
    }

    private static boolean usableBanner(Drawable banner) {
        // A square "banner" counts as none: the tile shows the app's icon and name instead of a blur.
        return banner != null && isBannerShaped(banner.getIntrinsicWidth(), banner.getIntrinsicHeight());
    }

    /**
     * Some apps declare a small square image as their banner (Rockchip's Media Center ships a 64 px one). Cropped
     * over a 16:9 tile it is a blur. A drawable with no intrinsic size (a colour, a shape) still fills the tile.
     */
    static boolean isBannerShaped(int width, int height) {
        return width <= 0 || height <= 0 || width >= height * 1.4f;
    }

    /** Lets go of every tile and its artwork (Home is in the background and memory is short). */
    void clear() {
        bannerCache.clear();
        loadedByComponent.clear();
        folderApps.clear();
        DesktopExtras.clearImages();
        folderMembers.clear();visibleFolderPackages.clear();
        items.clear();
        homePackages.clear();
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_app, parent, false);
        float density = parent.getResources().getDisplayMetrics().density;
        int width = parent.getWidth() > 0 ? parent.getWidth() : parent.getMeasuredWidth();
        int shown = width - parent.getPaddingLeft() - parent.getPaddingRight();
        int inner = shown + 2 * spacingInset;
        int w = tileWidthPx(inner, parent.getHeight(), dockSize, rowsBelowDock, dockTitle, dockRow, density), h = tileHeightPx(w);
        bannerCache.width(BannerArtSize.width(w, artworkScale()));
        View card = v.findViewById(R.id.card);
        ViewGroup.LayoutParams cardLp = card.getLayoutParams();
        // A square or circle tile is as wide as it is high, centred in its column.
        boolean iconShapes = TileStyle.icons();
        cardLp.width = iconShapes ? h : w;
        cardLp.height = h;
        card.setLayoutParams(cardLp);
        View name = v.findViewById(R.id.name);
        ViewGroup.MarginLayoutParams nameLp = (ViewGroup.MarginLayoutParams) name.getLayoutParams();
        nameLp.width = w;
        nameLp.topMargin = h + Math.round((dockRow ? 7 : 4) * density);
        if (!dockRow) {
            // Compact spacing (COMPACT_ITEM_EXTRA_DP): 4dp item padding and a 20dp name instead of 8dp and 22dp.
            nameLp.height = Math.round(20 * density);
            int pad = Math.round(4 * density);
            v.setPadding(v.getPaddingLeft(), pad, v.getPaddingRight(), pad);
        }
        name.setLayoutParams(nameLp);
        // A sideways row would stretch a match_parent item across the whole screen: give it a grid column's width.
        if (singleRow) v.getLayoutParams().width = shown / dockSize;
        if (iconShapes) {
            // An icon without a full square picture sits in the middle of the tile, inside a circle's edge too.
            View icon = v.findViewById(R.id.icon);
            FrameLayout.LayoutParams iconLp = (FrameLayout.LayoutParams) icon.getLayoutParams();
            iconLp.width = iconLp.height = Math.round(h * (TileStyle.shape() == TileStyle.CIRCLE ? 0.58f : 0.66f));
            icon.setLayoutParams(iconLp);
        } else if (h < Math.round(DESIGN_H_DP * density)) {
            // Preserve the square icon's proportion when the 16:9 card shrinks.
            View icon = v.findViewById(R.id.icon);
            FrameLayout.LayoutParams iconLp = (FrameLayout.LayoutParams) icon.getLayoutParams();
            float scale = (float) h / (DESIGN_H_DP * density);
            iconLp.width = iconLp.height = Math.round(90f * density * scale);
            icon.setLayoutParams(iconLp);
        }
        return new Holder(v, listener, animations, advancedEffects, reducedMotion, restNameAlpha);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        Holder h = (Holder) holder;
        Entry e = items.get(position);
        FocusBoundaryMotion.clear(h.card);
        h.cancelLift();
        if (e.kind == Entry.EMPTY) {
            // A free dock slot keeps its place in the row and the band, but shows nothing and takes no focus.
            h.card.setVisibility(View.INVISIBLE);
            h.card.setFocusable(false);
            h.name.setVisibility(View.INVISIBLE);
            h.banner.setImageDrawable(null);
            h.icon.setImageDrawable(null);
            h.card.setOnClickListener(null);
            h.card.setOnLongClickListener(null);
            return;
        }
        h.card.setVisibility(View.VISIBLE);
        h.card.setFocusable(true);
        h.name.setText(e.name);
        // The dock has no labels, unless always_show_names asks for them (DockDecoration then makes room in the band).
        // In a single row every tile is the dock's kind: the big title above names it.
        boolean dockKind = dockRow && (singleRow || position < dockSize);
        h.name.setVisibility(dockKind && restNameAlpha == 0f ? View.INVISIBLE : View.VISIBLE);
        boolean focused = h.card.isFocused();   // a rebind after reload() can hit the focused tile
        h.card.animate().cancel();
        h.banner.animate().cancel();
        h.name.animate().cancel();
        float density = h.card.getResources().getDisplayMetrics().density;
        h.name.setAlpha(focused ? 1f : restNameAlpha);
        h.name.setTranslationY(Motion.tileNameYDp(focused, animations, reducedMotion, restNameAlpha > 0f) * density);
        float scale = focused ? focusScale() : 1f;
        h.card.setScaleX(scale);
        h.card.setScaleY(scale);
        FocusBoundaryMotion.setBaseY(h.card, focused && advancedEffects ? Motion.CARD_LIFT_DP * density : 0f);
        if (android.os.Build.VERSION.SDK_INT >= 21) {
            h.card.setTranslationZ(focused && advancedEffects ? Motion.CARD_ELEVATION_DP * density : 0f);
        }
        float bannerScale = focused && advancedEffects && !reducedMotion ? Motion.BANNER_SCALE : 1f;
        h.banner.setScaleX(bannerScale);
        h.banner.setScaleY(bannerScale);
        // A fully opaque banner covers the whole card (centerCrop), so the card's own fill under it is drawn for
        // nothing on every frame; keep it under banners with transparent parts and under icon tiles.
        h.card.setBackground(e.banner != null && e.banner.getOpacity() == PixelFormat.OPAQUE ? null : h.cardBackground);
        if (e.banner == null && e.icon != null) {
            if (e.backdrop == null) e.backdrop = backdrop(e.icon, dominantColor(e.icon));
            GradientDrawable fill = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, e.backdrop);
            fill.setCornerRadius(cornerRadius(h.card.getLayoutParams().width,
                    ctx.getResources().getDisplayMetrics().density));
            h.card.setBackground(fill);
        }
        if (e.banner != null) {
            h.banner.setImageDrawable(e.banner);
            h.banner.setVisibility(View.VISIBLE);
            h.icon.setVisibility(View.GONE);
        } else {
            h.banner.setImageDrawable(null);
            h.banner.setVisibility(View.GONE);
            h.icon.setImageDrawable(e.icon);
            h.icon.setVisibility(View.VISIBLE);
        }
        h.card.setOnClickListener(v -> launch(e));
        h.card.setOnLongClickListener(v -> {
            if (tileMenu) {
                int pos = h.getBindingAdapterPosition();
                if (pos != RecyclerView.NO_POSITION) listener.onTileLongPress(pos, v);
                return true;
            }
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + e.pkg));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                ctx.startActivity(i);
            } catch (ActivityNotFoundException ignored) {
            }
            return true;
        });
    }

    /** The folder's Home tile: its first four apps as their Home tiles, long or square (FolderBanner). */
    private Drawable folderBanner(List<Entry> apps) {
        boolean iconShapes=TileStyle.icons();
        List<Drawable> arts=new ArrayList<>(), icons=new ArrayList<>();
        for(int i=0;i<apps.size() && arts.size()<4;i++) {
            Entry member=apps.get(i);
            Drawable art, icon=member.icon;
            if(iconShapes) {
                if(icon==null)icon=activityIcon(member.component);
                art=member.banner!=null?member.banner:IconArt.fullBleed(icon);
            } else {
                art=member.banner!=null?member.banner:memberBanner(member.component);
                if(art==null && icon==null)icon=activityIcon(member.component);
            }
            arts.add(art);
            icons.add(art!=null?null:icon);
        }
        return new FolderBanner(arts,icons,TileStyle.shape(),TileStyle.cornerDp());
    }

    /**
     * The long tile an app in a folder would have on Home: mirrored artwork (unless the owner chose an image), its
     * TV banner, the owner's image, or a bundled banner. Reuses the worker-loaded app snapshot.
     */
    private Drawable memberBanner(ComponentName component) {
        LoadedApp loaded = loadedByComponent.get(component.flattenToShortString());
        return memberBanner(component, loaded == null ? null : loaded.banner);
    }

    private Drawable memberBanner(ComponentName component, Drawable loadedBanner) {
        String key = component.flattenToShortString(), pkg = component.getPackageName();
        Drawable mirrored = AppIconMirror.banner(ctx, pkg);
        if (mirrored != null) {
            Drawable custom = DesktopExtras.image(ctx, key);
            return custom != null ? custom : mirrored;
        }
        Drawable banner = ownCopy(loadedBanner);
        if (banner == null) banner = DesktopExtras.image(ctx, key);
        if (banner == null) banner = bundledBanner(appBanners.get(pkg));
        return banner;
    }

    /** A drawable of its own for another view, so the folder tile drawing the same artwork keeps its bounds. */
    private Drawable ownCopy(Drawable d) {
        if (d == null || d.getConstantState() == null) return d;
        return d.getConstantState().newDrawable(ctx.getResources()).mutate();
    }

    private Drawable activityIcon(ComponentName component) {
        LoadedApp loaded = loadedByComponent.get(component.flattenToShortString());
        return loaded == null ? null : ownCopy(loaded.icon);
    }

    FolderSheet.AppTile folderTile(Entry member) {
        // Capture the app snapshot on the UI thread. Home can replace its index while the folder is open.
        LoadedApp loaded = loadedByComponent.get(member.component.flattenToShortString());
        return new FolderSheet.AppTile(member.label, banner -> {
            if (banner) {
                Drawable face = member.banner != null ? ownCopy(member.banner)
                        : memberBanner(member.component, loaded == null ? null : loaded.banner);
                return AppBannerCache.forWorkerRender(face);
            }
            Drawable icon = loaded != null && loaded.icon != null ? loaded.icon : member.icon;
            if (icon != null && icon.getConstantState() == null && loaded != null) {
                // A drawable that cannot be copied must not share mutable bounds with a Home tile.
                return AppIcons.fit(loaded.info.loadIcon(ctx.getPackageManager()));
            }
            return ownCopy(icon);
        });
    }

    /** Opens the tile's activity by explicit component, with no extras: a card can name nothing else. */
    private void launch(Entry e) {
        if (e.kind == Entry.FOLDER) {
            String key=e.component.flattenToShortString();
            List<Entry> available=folderMembers.get(key);
            if(available==null || !(ctx instanceof Activity))return;
            List<FolderSheet.AppTile> tiles = new ArrayList<>(available.size());
            for (Entry member : available) tiles.add(folderTile(member));
            boolean systemFolder=SystemFolder.is(ctx,key);
            MainActivity home=ctx instanceof MainActivity?(MainActivity)ctx:null;
            // The system apps folder has its own managing sheet: GenTV fills it, the owner picks what stays in it.
            Runnable manage=DesktopExtras.folder(key)?()->DesktopFolders.edit((Activity)ctx,key)
                    :systemFolder&&home!=null?home::manageSystemFolder:null;
            // Hold OK (or Menu) on an app in a folder: the same kind of menu as on Home, starting with taking it out.
            FolderSheet.Pick hold=home==null?null:which->{
                Entry member=available.get(which);
                home.onFolderAppMenu(key,e.label,member.component.flattenToShortString(),member.label,member.pkg);
            };
            // An app opened from the system apps folder often lately: offer it a place on Home, once.
            FolderSheet.Row tip=null;
            Runnable tipAction=null;
            if(systemFolder&&home!=null) {
                List<String> keys=new ArrayList<>();
                for(Entry member:available) keys.add(member.component.flattenToShortString());
                String suggested=SystemFolder.suggestion(ctx,keys,System.currentTimeMillis());
                if(suggested!=null) {
                    Entry member=available.get(keys.indexOf(suggested));
                    Drawable icon=activityIcon(member.component);
                    if(icon==null)icon=ownCopy(member.icon);
                    tip=new FolderSheet.Row(icon,false,ctx.getString(R.string.system_folder_tip_title,member.label),
                            ctx.getString(R.string.system_folder_tip_detail),false);
                    tipAction=()->{
                        ProductEvents.send(ctx,"menu_item","item","system_folder_tip");
                        home.showAppOnHome(suggested,false);
                    };
                }
            }
            FolderSheet.grid((Activity)ctx,e.label,
                    ctx.getResources().getQuantityString(R.plurals.folder_app_count,available.size(),available.size()),
                    tiles,which->{
                        Entry member=available.get(which);
                        if(systemFolder)SystemFolder.recordOpen(ctx,member.component.flattenToShortString(),System.currentTimeMillis());
                        launch(member);
                    },manage,hold,tip,tipAction,TileStyle.shape(),TileStyle.cornerDp());
            return;
        }
        if (e.kind == Entry.SOURCE) {
            if (ctx instanceof MainActivity) ((MainActivity)ctx).openPinnedInput(e.inputId);
            return;
        }
        if (e.kind == Entry.HOME_SETTINGS) {
            ctx.startActivity(new Intent(ctx, HomeSettingsActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return;
        }
        TvMetrics.action(ctx, "launch_app");
        Intent i = new Intent(Intent.ACTION_MAIN)
                .setComponent(e.component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        // TV apps launch with the same leanback intent as from the stock launcher or the remote, so an app
        // already running resumes instead of restarting; only phone apps added from the library use plain MAIN.
        if (leanbackPackages.contains(e.pkg)) i.addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        String action = launchActions.get(e.pkg);
        if (action != null) {
            // NEW_TASK only: with RESET_TASK_IF_NEEDED, Android just brings a running task of the app to the front
            // ("Activity not started"), so the screen never opens while the app is up, e.g. MagentaTV's boot-time task.
            Intent byAction = new Intent(action).setPackage(e.pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (ctx.getPackageManager().resolveActivity(byAction, 0) != null) i = byAction;
        }
        try {
            DesktopGuard.allowIntent(ctx, i);
            ctx.startActivity(i);
            if (cinematic) LastOpened.record(ctx, e.pkg);
            if (advancedEffects && !reducedMotion && ctx instanceof Activity) {
                ((Activity) ctx).overridePendingTransition(R.anim.app_open_enter, R.anim.app_open_exit);
            }
        } catch (Exception ex) {
            Toast.makeText(ctx, ctx.getString(R.string.cant_open, e.label), Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    int appCount() { return items.size(); }

    /** A system app the system apps folder may hold (in it now or on Home), by its key. */
    boolean systemFolderCandidate(String key) { return systemCandidates.containsKey(key); }

    /** The system apps folder may hold this app and holds it now. */
    boolean inSystemFolder(String key) {
        List<Entry> members = folderMembers.get(SystemFolder.key(ctx));
        if (members != null) for (Entry e : members) if (e.component.flattenToShortString().equals(key)) return true;
        return false;
    }

    /** Every app the system apps folder may hold, by name, for its "Choose apps" sheet. */
    List<Entry> systemFolderCandidates() {
        List<Entry> all = new ArrayList<>(systemCandidates.values());
        Collections.sort(all, (a, b) -> a.label.compareToIgnoreCase(b.label));
        return all;
    }

    SystemFolder.Choices systemFolderChoices() { return systemChoices; }

    void setSpacingInset(int px) { spacingInset = px; }

    Set<String> tilePackages() { return Collections.unmodifiableSet(tilePackages); }

    boolean containsPackage(String pkg) {
        if(visibleFolderPackages.contains(pkg))return true;
        return homePackages.contains(pkg);
    }

    @Override
    public long getItemId(int position) {
        return items.get(position).component.flattenToShortString().hashCode();
    }

    /** Uses this saved order and dock size from the next reload() (Order.ranks, Order.docked). */
    void setSavedOrder(Map<String, Integer> ranks, int docked) {
        savedRanks = ranks;
        savedDocked = docked;
    }

    /**
     * A tile in the dock: one of the first savedDocked tiles of the saved order when one was recorded, so an app
     * the owner moved into the dock stays there (#499); else a dock_apps entry.
     */
    private boolean isDocked(Entry e) {
        if (savedDocked < 0) return favourites.contains(e.pkg);
        Integer rank = savedRanks.get(e.component.flattenToShortString());
        return rank != null && rank < savedDocked;
    }

    /** Reorder mode on or off; takes effect at the next reload() (empty dock slots are left out while on). */
    void setReordering(boolean on) {
        reordering = on;
    }

    boolean hasEmptySlots() {
        return emptySlots > 0;
    }

    /** Tiles that can be moved: everything but the "Default home" tile, which always stays last. */
    int movableCount() {
        int n = items.size();
        return n > 0 && items.get(n - 1).kind == Entry.HOME_SETTINGS ? n - 1 : n;
    }

    /** Keys of the movable tiles in their current order, for Order (empty dock slots are not tiles). */
    List<String> movableKeys() {
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < movableCount(); i++) {
            Entry e = items.get(i);
            if (e.kind != Entry.EMPTY) keys.add(e.component.flattenToShortString());
        }
        return keys;
    }

    /** Moves one tile; the others shift by one. Stable ids keep the moved tile's view (and its focus). */
    void move(int from, int to) {
        if (from == to || from < 0 || to < 0 || from >= movableCount() || to >= movableCount()) return;
        items.add(to, items.remove(from));
        notifyItemMoved(from, to);
        // The dock row hides names by position: rebind the tiles whose side of the dock edge changed.
        if (from < dockSize || to < dockSize) {
            int lo = Math.min(from, to), hi = Math.max(from, to);
            notifyItemRangeChanged(lo, hi - lo + 1);
        }
    }

    /** Stable key for the app at a position (its component), or null. */
    String keyAt(int position) {
        return position >= 0 && position < items.size() ? items.get(position).component.flattenToShortString() : null;
    }

    /** Position of the movable app or card tile of this package, or -1 when Home has no tile for it. */
    int tilePosition(String pkg) {
        for (int i = 0; i < movableCount(); i++) {
            Entry e = items.get(i);
            if ((e.kind == Entry.APP || e.kind == Entry.CARD) && e.pkg.equals(pkg)) return i;
        }
        return -1;
    }

    /** Key of this package's app inside a folder (the owner's or the system apps folder), or null. */
    String folderAppKey(String pkg) {
        for (Entry e : folderApps.values()) if (e.pkg.equals(pkg)) return e.component.flattenToShortString();
        return null;
    }

    /** Position of the app with this key, or -1 when it is gone. */
    int positionOf(String key) {
        if (key == null) return -1;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).component.flattenToShortString().equals(key)) return i;
        }
        return -1;
    }

    /** Dock slots that hold an app: the whole dock unless some slots are empty. */
    int dockFilled() {
        return emptySlots > 0 ? docked : dockSize;
    }

    /** A position focus can land on: an empty dock slot gives the last dock app. */
    int focusablePosition(int position) {
        return DockSlots.focusable(position, docked, emptySlots);
    }

    String labelAt(int position) {
        return position >= 0 && position < items.size() ? items.get(position).label : "";
    }

    String packageAt(int position) {
        return position >= 0 && position < items.size() ? items.get(position).pkg : null;
    }

    /** The tile's artwork, its banner or else its icon, for the cinematic shelf's backdrop (HeroArt). */
    Drawable artworkAt(int position) {
        if (position < 0 || position >= items.size()) return null;
        Entry e = items.get(position);
        return e.banner != null ? e.banner : e.icon;
    }

    float focusScale() {
        return Motion.cardScale(animations, advancedEffects);
    }

    private float artworkScale() {
        return focusScale() * (advancedEffects ? Motion.BANNER_SCALE : 1f);
    }

    String artworkStats() { return bannerCache.stats(); }

    void trimArtwork() { bannerCache.trim(); }

    /** Decodes the banners of the tiles from {@code from} (inclusive) to {@code to} ahead of their first draw. */
    void prefetchArtwork(int from, int to) {
        for (int i = Math.max(0, from), end = Math.min(to, items.size()); i < end; i++) {
            bannerCache.prefetch(items.get(i).banner);
        }
    }

    /** A vivid colour sampled from the app's banner (or icon), cached per entry; a card's accent when it set one. */
    int ambientColorAt(int position) {
        if (position < 0 || position >= items.size()) return 0xFF444444;
        Entry e = items.get(position);
        if (e.ambient == 0) {
            e.ambient = uniformTiles && e.banner == null ? dominantColor(e.icon) : vividColor(e.banner != null ? e.banner : e.icon);
        }
        return e.ambient;
    }

    /** Share of the design tile height occupied by the icon when no TV banner exists. */
    private static final float ICON_SHARE = 90f / DESIGN_H_DP;

    /**
     * The colour covering most of an icon, for a card that should read as that app: a small saturated badge
     * (a red "new" corner on a blue icon) must not win, as it can with {@link #vividColor}. Grey if none.
     */
    private static int dominantColor(Drawable live) {
        if (live == null) return 0xFF6E6E73;
        Drawable d = live.getConstantState() != null ? live.getConstantState().newDrawable().mutate() : live;
        Rect saved = new Rect(d.getBounds());
        int n = 24;
        Bitmap bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, n, n);
        d.draw(new Canvas(bmp));
        d.setBounds(saved);
        float[] weight = new float[12];
        float[][] sum = new float[12][3];
        float[] hsv = new float[3];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                int p = bmp.getPixel(x, y);
                if (Color.alpha(p) < 128) continue;
                Color.colorToHSV(p, hsv);
                if (hsv[1] < 0.3f || hsv[2] < 0.25f) continue;   // white, grey and black carry no hue
                int bin = (int) (hsv[0] / 30f) % 12;
                float w = hsv[1] * hsv[2];
                weight[bin] += w;
                sum[bin][0] += Color.red(p) * w;
                sum[bin][1] += Color.green(p) * w;
                sum[bin][2] += Color.blue(p) * w;
            }
        }
        bmp.recycle();
        int best = 0;
        for (int i = 1; i < 12; i++) if (weight[i] > weight[best]) best = i;
        if (weight[best] < n * n * 0.03f) return 0xFF6E6E73;   // a monochrome icon, like a grey gear
        float w = weight[best];
        return Color.rgb((int) (sum[best][0] / w), (int) (sum[best][1] / w), (int) (sum[best][2] / w));
    }

    /**
     * Fill the space around a square icon with its edge colour. For transparent or detailed edges, use
     * a darker gradient of the icon's dominant colour so its full shape remains legible.
     */
    /** The top and bottom colours an icon tile is filled with behind this icon (as onBindViewHolder draws it). */
    static int[] iconBackdrop(Drawable icon) {
        return backdrop(icon, dominantColor(icon));
    }

    private static int[] backdrop(Drawable live, int fallback) {
        int[] plate = iconPlate(live);
        if (plate != null) return plate;
        float[] hsv = new float[3];
        Color.colorToHSV(fallback, hsv);
        // Yellow darkened turns olive: lean it to amber instead.
        if (hsv[0] > 42f && hsv[0] < 70f && hsv[1] > 0.3f) hsv[0] = 36f;
        hsv[2] = Math.min(hsv[2], 0.62f);
        int top = Color.HSVToColor(hsv);
        hsv[2] *= 0.6f;
        return new int[]{top, Color.HSVToColor(hsv)};
    }

    /**
     * The plate an icon's artwork sits on (a flat or vertically graded rounded square), carried out to the
     * card's top and bottom edges so the mark reads as filling the tile; null when the icon has no
     * opaque plate (a bare mark on transparency).
     */
    private static int[] iconPlate(Drawable live) {
        if (live == null) return null;
        Drawable d = live.getConstantState() != null ? live.getConstantState().newDrawable().mutate() : live;
        Rect saved = new Rect(d.getBounds());
        int n = 48;
        Bitmap bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, n, n);
        d.draw(new Canvas(bmp));
        d.setBounds(saved);
        // Just inside a rounded square's corners; one side may go a step further in, past a corner badge.
        // An icon padded on both sides is a small plate in the middle, which no fill would meet.
        int a = plateColor(bmp, 7, n), b = plateColor(bmp, n - 8, n);
        int topRow = 7, bottomRow = n - 8;
        if (a == 0 && b != 0) a = plateColor(bmp, topRow = 10, n);
        else if (b == 0 && a != 0) b = plateColor(bmp, bottomRow = n - 11, n);
        bmp.recycle();
        if (a == 0 || b == 0) return null;
        // The sampled rows sit at these heights of the tile; extend the line through them to its edges. A row
        // taken further in sits on artwork-side plate, so its slope is less certain: cap how far it reaches.
        float margin = (1f - ICON_SHARE) / 2f;
        float yA = margin + ICON_SHARE * topRow / n, yB = margin + ICON_SHARE * bottomRow / n;
        float t0 = -yA / (yB - yA), t1 = (1f - yA) / (yB - yA);
        if (topRow != 7 || bottomRow != n - 8) {
            t0 = Math.max(-0.35f, t0);
            t1 = Math.min(1.35f, t1);
        }
        return new int[]{mix(a, b, t0), mix(a, b, t1)};
    }

    /** {@link #plateColor(int[])} of row y, between the same insets as the row's distance from the edge. */
    private static int plateColor(Bitmap bmp, int y, int n) {
        int inset = Math.min(y, n - 1 - y);
        int[] row = new int[n - 2 * inset];
        bmp.getPixels(row, 0, row.length, inset, y, row.length, 1);
        return plateColor(row);
    }

    /** The colour most of a row shares, ignoring artwork that crosses it; 0 if the row is not mostly plate. */
    private static int plateColor(int[] row) {
        int[] r = new int[row.length], g = new int[row.length], b = new int[row.length];
        int opaque = 0;
        for (int p : row) {
            if (Color.alpha(p) < 240) continue;
            r[opaque] = Color.red(p);
            g[opaque] = Color.green(p);
            b[opaque] = Color.blue(p);
            opaque++;
        }
        if (opaque < row.length * 0.9f) return 0;
        int mr = median(r, opaque), mg = median(g, opaque), mb = median(b, opaque);
        long sr = 0, sg = 0, sb = 0;
        int close = 0;
        for (int i = 0; i < opaque; i++) {
            if (Math.abs(r[i] - mr) + Math.abs(g[i] - mg) + Math.abs(b[i] - mb) >= 48) continue;
            sr += r[i];
            sg += g[i];
            sb += b[i];
            close++;
        }
        if (close < row.length * 0.7f) return 0;
        return Color.rgb((int) (sr / close), (int) (sg / close), (int) (sb / close));
    }

    private static int median(int[] values, int count) {
        int[] sorted = Arrays.copyOf(values, count);
        Arrays.sort(sorted);
        return sorted[count / 2];
    }

    /** a + (b - a) * t per channel, clamped; t outside 0..1 extrapolates. */
    private static int mix(int a, int b, float t) {
        return Color.rgb(clamp(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                clamp(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                clamp(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    private static int clamp(float v) {
        return Math.max(0, Math.min(255, Math.round(v)));
    }

    private static int vividColor(Drawable live) {
        if (live == null) return 0xFF444444;
        // Draw a private copy: changing the bounds of the drawable an ImageView shows would blank the tile.
        Drawable d = live.getConstantState() != null ? live.getConstantState().newDrawable().mutate() : live;
        Rect saved = new Rect(d.getBounds());
        int n = 12;
        Bitmap bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        d.setBounds(0, 0, n, n);
        d.draw(c);
        d.setBounds(saved);
        int[] px = new int[n * n];
        bmp.getPixels(px, 0, n, 0, 0, n, n);
        bmp.recycle();
        float[] hsv = new float[3];
        int best = 0xFF444444;
        float bestScore = -1f;
        long r = 0, g = 0, b = 0;
        for (int p : px) {
            int pr = (p >> 16) & 0xFF, pg = (p >> 8) & 0xFF, pb = p & 0xFF;
            r += pr;
            g += pg;
            b += pb;
            int max = Math.max(pr, Math.max(pg, pb));
            int min = Math.min(pr, Math.min(pg, pb));
            float sat = max == 0 ? 0f : (max - min) / (float) max;
            float val = max / 255f;
            float score = sat * Math.min(1f, val * 1.4f);   // saturated and not too dark
            if (score > bestScore) {
                bestScore = score;
                best = p;
            }
        }
        if (bestScore < 0.25f) {   // nearly monochrome banner (e.g. white): use its average, lifted
            int avg = Color.rgb((int) (r / (n * n)), (int) (g / (n * n)), (int) (b / (n * n)));
            Color.colorToHSV(avg, hsv);
            hsv[2] = Math.max(hsv[2], 0.55f);
            return Color.HSVToColor(hsv);
        }
        Color.colorToHSV(best, hsv);
        hsv[1] = Math.min(1f, hsv[1] * 1.1f);
        hsv[2] = Math.max(0.5f, hsv[2]);
        return Color.HSVToColor(hsv);
    }

    /** Corner radius for a card this wide, for the chosen tile shape and radius (TileStyle.radiusPx). */
    static float cornerRadius(int cardWidthPx, float density) {
        return TileStyle.radiusPx(cardWidthPx, density);
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final View card;
        /** item_app.xml's tile_bg: the dark card behind an icon tile, or behind a banner that has transparent parts. */
        final Drawable cardBackground;
        final ImageView banner;
        final ImageView icon;
        final TextView name;
        final boolean animations;
        final boolean advancedEffects;
        final boolean reducedMotion;
        /** Alpha of the name while the tile is not focused (always_show_names). */
        final float restNameAlpha;
        private ObjectAnimator liftAnimator;

        private void cancelLift() {
            if (liftAnimator != null) {
                liftAnimator.cancel();
                liftAnimator = null;
            }
        }

        private void animateLift(float lift, int duration, DecelerateInterpolator easeOut) {
            if (FocusBoundaryMotion.baseY(card) == lift) return;
            liftAnimator = ObjectAnimator.ofFloat(card, FocusBoundaryMotion.BaseTranslation.Y, lift);
            liftAnimator.setInterpolator(easeOut);
            liftAnimator.setDuration(duration);
            liftAnimator.start();
        }

        Holder(View v, TileListener listener, boolean animations, boolean advancedEffects,
               boolean reducedMotion, float restNameAlpha) {
            super(v);
            card = v.findViewById(R.id.card);
            cardBackground = card.getBackground();
            banner = v.findViewById(R.id.banner);
            icon = v.findViewById(R.id.icon);
            name = v.findViewById(R.id.name);
            this.animations = animations;
            this.advancedEffects = advancedEffects;
            this.reducedMotion = reducedMotion;
            this.restNameAlpha = restNameAlpha;

            final float density = v.getResources().getDisplayMetrics().density;
            if (android.os.Build.VERSION.SDK_INT >= 21) {
                card.setOutlineProvider(new ViewOutlineProvider() {
                    @Override
                    public void getOutline(View view, Outline outline) {
                        // The chosen radius (or a circle), scaled down with the tile so small tiles keep the same shape.
                        outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cornerRadius(view.getWidth(), density));
                    }
                });
                card.setClipToOutline(true);
            }

            card.setOnKeyListener((view, keyCode, event) -> {
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (keyCode != KeyEvent.KEYCODE_DPAD_UP && keyCode != KeyEvent.KEYCODE_DPAD_DOWN
                        && keyCode != KeyEvent.KEYCODE_DPAD_LEFT && keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
                int pos = getBindingAdapterPosition();
                return listener != null && pos != RecyclerView.NO_POSITION && listener.onTileVerticalKey(pos, keyCode);
            });

            card.setOnFocusChangeListener((view, focused) -> {
                FocusBoundaryMotion.clear(view);
                cancelLift();
                view.animate().cancel();
                banner.animate().cancel();
                name.animate().cancel();
                float scale = focused ? Motion.cardScale(animations, advancedEffects) : 1f;
                float lift = focused && advancedEffects ? Motion.CARD_LIFT_DP * density : 0f;
                float elevation = focused && advancedEffects ? Motion.CARD_ELEVATION_DP * density : 0f;
                int duration = Motion.cardMs(focused, animations, reducedMotion);
                float nameY = Motion.tileNameYDp(focused, animations, reducedMotion, restNameAlpha > 0f) * density;
                if (!animations) {
                    view.setScaleX(1f);
                    view.setScaleY(1f);
                    FocusBoundaryMotion.setBaseY(view, 0f);
                    if (android.os.Build.VERSION.SDK_INT >= 21) view.setTranslationZ(0f);
                    banner.setScaleX(1f);
                    banner.setScaleY(1f);
                    name.setAlpha(focused ? 1f : restNameAlpha);
                    name.setTranslationY(nameY);
                } else if (reducedMotion) {
                    // A short zoom with no hardware layer: building a layer for so short an animation costs more
                    // frames than it saves. The name just appears instead of fading.
                    DecelerateInterpolator easeOut = new DecelerateInterpolator();
                    animateLift(lift, duration, easeOut);
                    CompatApi.translationZ(view.animate().scaleX(scale).scaleY(scale), elevation)
                            .setDuration(duration)
                            .setInterpolator(easeOut)
                            .start();
                    name.setAlpha(focused ? 1f : restNameAlpha);
                    name.setTranslationY(nameY);
                } else {
                    DecelerateInterpolator easeOut = new DecelerateInterpolator(1.5f);
                    animateLift(lift, duration, easeOut);
                    CompatApi.translationZ(view.animate().scaleX(scale).scaleY(scale), elevation)
                            .setDuration(duration).setInterpolator(easeOut).start();
                    if (advancedEffects) {
                        float bannerScale = focused ? Motion.BANNER_SCALE : 1f;
                        banner.animate().scaleX(bannerScale).scaleY(bannerScale)
                                .setDuration(duration).setInterpolator(easeOut).start();
                    }
                    name.animate().alpha(focused ? 1f : restNameAlpha)
                            .translationY(nameY)
                            .setDuration(160).start();
                }
                int pos = getBindingAdapterPosition();
                if (focused && listener != null && pos != RecyclerView.NO_POSITION) {
                    listener.onTileFocused(pos, view);
                }
            });
        }
    }
}
