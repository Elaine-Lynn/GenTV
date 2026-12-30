package com.gentv.tv;

import android.animation.ArgbEvaluator;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ApplicationInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ChangedPackages;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.PorterDuffColorFilter;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.SoundEffectConstants;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.AnimationUtils;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.Interpolator;
import android.view.animation.LayoutAnimationController;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextClock;
import android.widget.PopupWindow;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.dynamicanimation.animation.FloatPropertyCompat;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;

/**
 * tvOS style home: black, a pinned dock row, an app grid, and one glass highlight that follows focus.
 */
public class MainActivity extends Activity implements AppAdapter.TileListener {
    private int desktopRevision = -1;
    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(LauncherLocale.wrap(base));   // locale
    }

    private static final int LAUNCHER_SETTINGS_REQUEST = 42;
    /** Sent by QuickSettingsActivity: open Launcher settings from here so Home rebuilds when they close. */
    static final String ACTION_LAUNCHER_SETTINGS = "com.gentv.tv.action.LAUNCHER_SETTINGS";
    static final String EXTRA_REOPEN_TOOLBOX = "gentv_reopen_toolbox";
    /**
     * A tile to focus once Home has rebuilt after a desktop change (DesktopStore's listener recreates Home): its key,
     * whether to start editing the dock with it, a message to show, and when it was asked for (a stale one is dropped).
     */
    private static final String EXTRA_FOCUS_TILE = "gentv_focus_tile";
    private static final String EXTRA_FOCUS_DOCK = "gentv_focus_dock";
    private static final String EXTRA_FOCUS_MESSAGE = "gentv_focus_message";
    private static final String EXTRA_FOCUS_AT = "gentv_focus_at";
    private static final String EXTRA_FOCUS_REVISION = "gentv_focus_revision";
    private static final long FOCUS_TILE_TIMEOUT_MS = 10_000;
    /** The pending tile must end in the first row (a Gen extension just set up), not only get focus. */
    private static final String EXTRA_FOCUS_FIRST_ROW = "gentv_focus_first_row";
    /**
     * "Replace with another app" chose an app: the key of the dock tile it replaces, its package, when it was chosen
     * (a stale one is dropped) and, for an app that was not a Home tile (in a folder, or taken off Home), whether it
     * has been taken out of its folder. That one waits for the Home rebuilt with it as a tile (finishDockReplacement).
     */
    private static final String EXTRA_REPLACE_SLOT = "gentv_replace_slot";
    private static final String EXTRA_REPLACE_PACKAGE = "gentv_replace_package";
    private static final String EXTRA_REPLACE_AT = "gentv_replace_at";
    private static final String EXTRA_REPLACE_UNFOLDED = "gentv_replace_unfolded";
    /** The replaced tile's place among the movable tiles when the app was chosen, before its own tile came. */
    private static final String EXTRA_REPLACE_PLACE = "gentv_replace_place";
    /** From Gen Extensions: the tile key of an extension the owner just added, and what to say once it is in place. */
    static final String EXTRA_ADD_EXTENSION = "gentv_add_extension";
    /**
     * The extension Gen Extensions just asked to place (requestExtensionPlacement). Home is exported, so the intent
     * extra alone could come from any app: it counts only when this process asked for the same key, once.
     */
    private static String placementRequest;

    static synchronized void requestExtensionPlacement(String key) {
        placementRequest = key;
    }

    private static synchronized boolean consumePlacementRequest(String key) {
        boolean asked = key != null && key.equals(placementRequest);
        if (asked) placementRequest = null;
        return asked;
    }
    /** The system input switcher, forwarded here by InputsRequestActivity while handle_view_inputs is on. */
    static final String ACTION_VIEW_INPUTS = "com.android.tv.action.VIEW_INPUTS";
    /** Tiles per row and dock slots (res/values/config.xml, columns). Set in onCreate. */
    static int COLUMNS = 4;
    /** Where the first row's top sits when it has focus, for restoring the dock title after content ends. */
    private float lastContentDockTop;
    private boolean dockParking;
    private boolean rtlAppGrid;
    private static final long MINUTE_MS = 60_000L;
    private static final long STATS_MS = 10_000L;
    /**
     * 2025-01-01. TVs without a clock battery boot at the epoch (08:00 in China) and keep it until network
     * time arrives; the clock, date and greeting stay hidden before then.
     */
    private static final long TIME_VALID_AFTER_MS = 1_735_689_600_000L;
    private String liveTvPkg;
    /** Launcher settings revision applied to this Home. */
    private long settingsRevision;
    private ThemeSnapshot builtTheme;
    private Config homeConfig;
    private String wallpaperSelection;
    private boolean settingsTilesPending;
    private boolean focusFirstOnResume;
    private boolean homeRebuildPending;
    private final Runnable refreshTheme = this::refreshThemeIfReady;
    private final ScreensaverIdle screensaverIdle = new ScreensaverIdle();
    private int screensaverMinutes;
    private String screensaverStyle = ScreensaverIdle.STYLE_AERIAL;
    private boolean screensaverOpening;
    private boolean inWallpaperMode;
    private boolean wallpaperModeExiting;
    private TextClock wallpaperModeClock;
    private View focusBeforeWallpaperMode;
    private final Map<View, Integer> wallpaperModeVisibilities = new HashMap<>();
    private final Map<View, Float> wallpaperModeAlphas = new HashMap<>();
    private final Map<View, Float> wallpaperModeTranslations = new HashMap<>();
    private ValueAnimator wallpaperModeTransition;
    private float wallpaperModeProgress;
    private final Runnable showIdleScreensaver = () -> {
        if (!screensaverIdle.due(android.os.SystemClock.elapsedRealtime())) return;
        startScreensaver("idle", screensaverStyle);
    };
    private String liveTvAction;
    private String liveTvInputId;
    /** The app library is on (config.xml, app_library): only then can the tile menu take an app off Home. */
    private boolean appLibraryEnabled;
    /** The same opt-in menu is available from either hold-OK or the remote's Menu key. */
    private boolean tileMenuEnabled;
    private String inputAction;
    private List<String> inputSources;
    private String inputUriScheme;
    private String sourcePanelService;
    private String sourcePanelAction;
    private String sourcePanelExtra;
    private boolean coocaaSources;

    private AppAdapter adapter;
    private RecyclerView grid;
    private FrameLayout root;
    private WallpaperPlayer wallpaperPlayer;
    private VideoWallpaperPlayer videoWallpaper;
    private RemoteWallpaper remoteWallpaper;
    private ImageView blurredWallpaper;
    private ImageView previousWallpaper;
    private final Runnable releasePreviousWallpaper = this::releasePreviousWallpaper;
    private final PageWorker wallpaperBlurWorker = new PageWorker(Executors.newSingleThreadExecutor());
    private final PageWorker appWorker = new PageWorker(Executors.newSingleThreadExecutor());
    private final LatestLoad appLoads = new LatestLoad();
    private AppAdapter.LoadedApps loadedApps;
    private final HisenseFirmware.HomePicture hisensePicture = new HisenseFirmware.HomePicture();
    private int wallpaperBlurGeneration;
    private boolean wallpaperBlurred;
    private boolean wallpaperBlurReady;
    private long wallpaperRevision;
    private boolean toolboxRestoreOpening;
    private boolean restoringWallpaperLayout;
    /** Home activities alive in this process (DesktopGuard.bootHome: none at boot means another Home took over). */
    private static volatile int instances;
    /**
     * Started before the user is unlocked (Android 10 and later only, R.bool.home_direct_boot): Home shows a plain
     * screen and reads none of the user's storage until the unlock (waitForUnlock).
     */
    private boolean waitingForUnlock;
    private BroadcastReceiver unlockReceiver;

    static boolean alive() {
        return instances > 0;
    }
    /**
     * Home just started or was rebuilt: the tiles and the focus glass stay hidden until they are laid out and the
     * first focus has scrolled them into place, so the dock does not show mid-screen and then drop to its row.
     */
    private boolean settlingLayout;
    /** A cold start plays the tiles' entrance once they are revealed (revealWhenSettled), not while hidden. */
    private boolean entranceOnReveal;
    private long settleSince;
    private int settleQuietFrames;
    private static final long SETTLE_MAX_MS = 1500;
    private boolean wallpaperLayoutPending;
    private final Runnable toolboxBackdropChanged = this::updateWallpaperScrollState;
    private GlassView glass;
    private View ambient;
    private TextView heroName;
    /** The top shelf: heroName, plus the cinematic shelf's "Last opened" line and dock position dots. */
    private View hero;
    private TextView heroMeta;
    private LinearLayout heroDots;
    /** Cinematic top shelf (config.xml, cinematic_home): the focused dock app's artwork behind a larger shelf. */
    private boolean cinematic;
    /** config.xml ambient_glow, overridable by a theme. Off: the glow view is gone and no fade or colour animator
     *  is started for it, so a focus move costs nothing extra on a launcher that runs all day. */
    private boolean ambientGlow;
    /** config.xml app_glow: the highlight takes the focused app's colour on every tile. */
    private boolean appGlow;
    /** config.xml glow_style: the shape setAmbient paints the glow mask in. */
    private String glowStyle;
    /** config.xml cinematic_white_focus: the cinematic shelf keeps the white highlight. */
    private boolean cinematicWhiteFocus;
    private ImageView heroArt;
    /** config.xml cinematic_dots: false leaves the dock position dots out of the cinematic shelf. */
    private boolean heroDotsShown = true;
    /** The artwork's opacity behind the cinematic shelf (config.xml cinematic_art); 0 leaves it out. */
    private float heroArtAlpha = 0.5f;
    /** Softened artwork per app (HeroArt, about 5 KB each), made the first time its dock tile is focused. */
    private final Map<String, Bitmap> heroArtCache = new HashMap<>();
    /** The app whose artwork heroArt shows, so focusing it again only fades it back in. */
    private String heroArtKey;
    private String heroArtTargetKey;
    /** The focus glow's colour while the cinematic shelf tints it, 0 for plain white glass. */
    private int glassAccent;
    private int ambientColor = -1;
    private ValueAnimator ambientAnimator;
    private int ambientTargetColor;
    private boolean ambientShowing;
    private boolean heroShown;
    private float heroY;
    private boolean animations;
    private boolean advancedEffects;
    private TextView greeting;
    private View clockBlock;
    /** Reorder and edit-dock mode: "Edit mode" where the clock is, while the clock and the top-right controls hide. */
    private TextView editModeLabel;
    private boolean editChromeShown;
    private final int[] editChromeVisibility = new int[3];
    private View btnInputs;
    /** config show_inputs_pill: false keeps the Inputs pill hidden even when the TV has inputs. */
    private boolean showInputsPill = true;
    private TextView btnWifi;
    /** The network pill's icon as last set, so a refresh that changes nothing does not lay the top bar out again. */
    private int wifiIcon;
    /** The pills have been filled in once; later resumes refresh them after the first frame. */
    private boolean pillsShown;
    private TextView shamsiDate;
    /** lunar_date: the lunisolar date under the date line, and the time zone it is computed for. */
    private TextView lunarDate;
    private boolean lunar;
    private int lunarOffset;
    private TextView stats;
    private List<RaceWeekend.Race> raceCalendar;
    private View racePanel;
    private TextView raceKicker, raceHeadline, raceSessions;
    /** config.xml show_stats, overridable by a theme. Off: the line is gone and nothing is read. */
    private boolean showStats;
    /** config.xml inputs_connected_only: the Inputs menu lists only connected inputs, the rest behind "More inputs". */
    private boolean inputsConnectedOnly;
    private boolean shamsi;
    /** greeting_name: said after the greeting, which is shown in capitals. */
    private String greetingName = "";
    /** Optional time-of-day backdrop (config.xml, sky_intensity); 0 keeps it hidden. */
    private SkyView sky;
    private String vpnApp;
    /** vpn_pill: the VPN shown as its own pill (btnVpn) instead of a badge in the network pill. Off with top_menu. */
    private boolean vpnPill;
    private TextView btnVpn;
    /** The VpnBadge pill state btnVpn shows, so a refresh that changes nothing does not restyle it. */
    private int vpnPillState = VpnBadge.PILL_HIDDEN;
    private SpringAnimation springX, springY;
    private ValueAnimator glassAnimator;
    private final Interpolator dockMotion = Motion.dockInterpolator();
    private float glassTargetX, glassTargetY;
    // Animate in grid content coordinates, then apply the scroll delta so the glass follows its tile.
    private float glassScrollShift;
    /** The same shift when single_row scrolls the grid sideways. */
    private float glassScrollShiftX;
    private int glassCardW;   // width of the tile the glass was last fitted to
    private boolean glassShown;
    private final Rect tileRect = new Rect();
    private final Rect revealRect = new Rect();
    // Static so they survive the activity being destroyed while another app is open (low-memory TVs,
    // or Developer options → "Don't keep activities"); they only reset when the process dies.
    private static int lastFocused = 0;
    /** App of the last focused tile, so focus follows it when the app list changes. */
    private static String lastFocusedKey;
    private float density;
    /** Module cards (res/values/config.xml, module_cards): discovered on resume, shown only after the owner's Show. */
    private boolean moduleCards;
    private SettingsKey settingsKey;
    private boolean settingsKeyResumed;
    /** Calmer motion for weak GPUs (config.xml, reduced_motion): stiff spring, short fades, no replay. */
    private boolean reducedMotion;
    /** config.xml dock_row: the first row is a separate dock (band, parked low, top shelf) rather than plain grid. */
    private boolean dockRow;
    /** config single_row: every app in the dock's row, scrolling sideways, no grid below. */
    private boolean singleRow;
    /** Festive skin from the theme (see Festival); applied while it is active today. */
    private Festival festival = Festival.NONE;
    private boolean festive;
    private DiyaDrawable diya;
    private BellDrawable bell;
    private MarigoldDrawable marigold;
    private int greetingColor;
    /** The day the petal shower last played, so it greets the first Home of each day only. */
    private static LocalDate lastPetalShower;
    /** boot_to_live_tv: open the Live TV app on the first Home of each boot. */
    private boolean bootToLiveTv;
    private ChildLock childLock;
    private HomeContentController homeContent;
    private int homeContentPosition = -1;
    private int homeContentReturnKey = -1;
    /** hidden_apps as the adapter sees them (config.xml or a theme's config.json): a hidden app gets no card either. */
    private Set<String> hiddenApps = Collections.emptySet();
    private List<Cards.Card> cards = Collections.emptyList();
    /** The grid has been laid out and focused since the last resume; the card prompt waits for this. */
    private boolean tilesReady;
    private Dialog cardPrompt;
    /** Set when a decision could not be saved: no more prompts until the next resume, instead of asking in a loop. */
    private boolean promptsPaused;
    /** Between onStop and onStart: Home was fully covered by an app, not just by the translucent quick panel. */
    private boolean stopped;
    /** Between onStart and onStop: Home is (at least partly) on screen. */
    private boolean started;
    /** Rebuild the tiles on the way back to Home only when apps changed meanwhile (TileRefresh). */
    private final TileRefresh tileRefresh = new TileRefresh();
    /** PackageManager's change counter at the last rebuild, to catch a package broadcast that never arrived. */
    private int packageSequence;
    /** The active Home popup, dismissed when the activity pauses. */
    private PopupWindow openPopup;
    private InputShelf inputShelf;
    private final Runnable refreshInputShelf = this::refreshOpenInputShelf;
    private final DialogSlot<Dialog> sourceInputsDialog = new DialogSlot<>(Dialog::dismiss);
    /** Reorder mode is on (top-bar button). */
    private boolean reordering;
    /** Key of the tile being carried in reorder mode, or null. */
    private String movingKey;
    /** Tile order when reorder mode started, to save only when something moved. */
    private List<String> orderAtStart;
    /**
     * fill_dock false: tiles in the dock when reorder mode started, plus those carried or swapped into it since
     * (#499). A grid app that only slid into a free slot, which reorder mode does not show, is not one of them.
     */
    private Set<String> dockInSession;
    /** fill_dock false: how many dock slots held an app when reorder mode started. */
    private int dockedAtStart;
    private View btnReorder;
    /** dock_apps as loaded (config.xml or a theme): a saved Order only applies while these are unchanged. */
    private List<String> dockApps;
    /** A Gen extension waiting in edit-dock mode for its place, and what to say once it is there. */
    private String extensionCoachKey, extensionCoachMessage;
    /** fill_dock false: the dock can have empty slots, which reorder mode leaves out and restores afterwards. */
    private boolean fillDockLeavesSlots;
    /** Edit-dock mode (Settings menu): a reorder session that swaps one chosen app into one dock place. */
    private boolean dockEditing;
    /** Dock place being changed in edit-dock mode, or -1 while the place is still being chosen. */
    private int dockEditSlot = -1;
    /** Tile menu's "Add to dock": the app waiting for a dock place in edit-dock mode, or null. */
    private String dockEditAppKey;
    /**
     * Tile menu's "Add to dock": a round + beside the dock that grows it by one place for the app instead of replacing
     * one. Null while not shown.
     */
    private View dockSizeButton;
    private String dockSizeKey;
    /** How far the dock is shrunk to make room for the +: 0 at its own size, 1 fully shrunk. */
    private float dockCompress;
    private ValueAnimator dockCompressAnim;
    private boolean dockListening;
    private DockDecoration dockDecoration;
    /** The dock band's rect at its own size (grid coordinates) and the scale the dock is drawn at now. */
    private final RectF dockBand = new RectF();
    private float dockScale = 1f;
    /** The gap between the shrunk dock and its round button, as a share of the button's size. */
    private static final float DOCK_BUTTON_GAP = 0.22f;
    /** Keeps the button and the shrunk tiles on the dock while the grid scrolls back to it or lays out again. */
    private final RecyclerView.OnScrollListener dockSizeScroll = new RecyclerView.OnScrollListener() {
        @Override
        public void onScrolled(@NonNull RecyclerView view, int dx, int dy) {
            dockLayoutChanged();
        }
    };
    private final ViewTreeObserver.OnGlobalLayoutListener dockSizeLayout = this::dockLayoutChanged;
    private AppLibraryDialog appLibrary;
    private RecyclerView.OnScrollListener pendingFocusScroll;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private ModernCallbacks modernCallbacks;
    boolean compactHeaderIconsEnabled() { return compactHeaderIcons; }
    private final BroadcastReceiver legacyNetworkReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { updateWifiLabel(); }
    };
    private final IntentFilter packageFilter = new IntentFilter();
    private final BroadcastReceiver packageReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            // Only the app whose content is on screen ends it. Any other app's install or update leaves the
            // content, and the focus inside it, where they are.
            android.net.Uri changed = intent.getData();
            if (homeContent != null && !HomeContentReload.survivesPackage(homeContent.sourceKey(),
                    changed == null ? null : changed.getSchemeSpecificPart())) homeContent.stop(true);
            HomeContentRegistry.packageRemoved(context, intent);
            // Updates send REMOVED followed by ADDED; keep the tile until the new APK is ready.
            if (Intent.ACTION_PACKAGE_REMOVED.equals(intent.getAction())
                    && intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return;
            // In the background this only marks the tiles stale; onResume rebuilds them once.
            if (!tileRefresh.onPackagesChanged()) return;
            reloadApps(false);
            if (appLibrary != null) appLibrary.refresh();
        }
    };
    // Right after boot the clock is often wrong until network time arrives; don't wait a minute to catch up.
    private final IntentFilter timeFilter = new IntentFilter(Intent.ACTION_TIME_CHANGED);
    private final BroadcastReceiver timeReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            updateClockVisibility();
        }
    };
    private final Runnable minuteTick = new Runnable() {
        @Override
        public void run() {
            updateGreeting();
            updateRace();
            // The pill follows the network callbacks and each return to Home; only the diya's flame follows the
            // signal level, so only it needs this minute's binder calls (about 7 ms on the UI thread).
            if (festive) updateWifiLabel();
            sky.update();
            if (wallpaperPlayer != null) wallpaperPlayer.update();
            handler.postDelayed(this, MINUTE_MS);
        }
    };

    private Map<Integer, String> homeAppKeys = Collections.emptyMap();
    private Map<Integer, String> homeAppScancodes, homeHoldAppKeys, homeHoldAppScancodes;
    private long homeKeyMappingRevision;

    @Override public void onConfigurationChanged(android.content.res.Configuration configuration) {
        super.onConfigurationChanged(configuration);
        if (waitingForUnlock) return;
        TvScreen.adapt(this);
        // Existing views cache dp values, so rebuild them when the output scale changes.
        if (density > 0 && Math.abs(density - getResources().getDisplayMetrics().density) > 0.001f)
            rebuildHome();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        instances++;
        if (waitForUnlock()) return;
        restoringWallpaperLayout = getIntent().hasExtra(EXTRA_REOPEN_TOOLBOX);
        takeExtensionPlacement(getIntent());
        // Keep Home awake while it is visible; the system may otherwise enter
        // its own ambient mode independently of GenTV's idle screensaver.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        childLock = new ChildLock(this);
        setContentView(R.layout.activity_main);
        density = getResources().getDisplayMetrics().density;
        // config.xml, overlaid by config.json from a pushed theme (see Config).
        builtTheme = Config.theme(this);
        Config cfg = homeConfig = Config.load(this, builtTheme);
        TileStyle.load(this);   // tile shape and corner radius from Launcher settings, before any tile is laid out
        DesktopStore.initialize(this);
        loadHomeKeyMappings(cfg);
        // restore_key_services: after a force stop, put back the remote's accessibility helpers that Android took
        // off the list (needs WRITE_SECURE_SETTINGS, granted over ADB).
        if (cfg.restoreKeyServices) ServiceRepair.restore(this);
        settingsRevision = settingsRevision();
        applyViewInputsHandler(cfg.handleViewInputs);
        settingsKey = new SettingsKey(this, cfg);
        COLUMNS = cfg.columns;
        animations = cfg.animations;
        advancedEffects = cfg.animations && cfg.advancedEffects;
        reducedMotion = cfg.reducedMotion;
        dockRow = cfg.dockRow;
        singleRow = cfg.singleRow;
        festival = cfg.festival;
        festive = festival.active(LocalDate.now());
        liveTvPkg = cfg.liveTvPackage;
        screensaverMinutes = ScreensaverIdle.minutes(getSharedPreferences(Config.SETTINGS_NAME, MODE_PRIVATE)
                .getInt(ScreensaverIdle.MINUTES_KEY, ScreensaverIdle.DEFAULT_MINUTES));
        screensaverStyle = ScreensaverIdle.style(getSharedPreferences(Config.SETTINGS_NAME, MODE_PRIVATE)
                .getString(ScreensaverIdle.STYLE_KEY, ScreensaverIdle.STYLE_AERIAL));
        bootToLiveTv = cfg.bootToLiveTv;
        liveTvAction = cfg.liveTvAction;
        liveTvInputId = cfg.liveTvInputId;
        appLibraryEnabled = cfg.appLibrary;
        tileMenuEnabled = cfg.tileMenu;
        inputAction = cfg.inputAction;
        inputSources = cfg.inputSources;
        inputUriScheme = cfg.inputUriScheme;
        sourcePanelService = cfg.sourcePanelService;
        sourcePanelAction = cfg.sourcePanelAction;
        sourcePanelExtra = cfg.sourcePanelExtra;
        coocaaSources = cfg.coocaaSources;

        root = findViewById(R.id.root);
        root.setBackgroundColor(cfg.backgroundColor);
        // root fills the window with an opaque colour (Config keeps background_color opaque), so the window's own
        // black under it is a second full-screen fill on every frame for nothing. The starting window still uses
        // the theme's background, so launch looks the same.
        getWindow().setBackgroundDrawable(null);
        sky = findViewById(R.id.sky);
        sky.setIntensity(cfg.skyIntensity);

        setUpWallpapers(cfg);
        coverRebuild();
        glass = findViewById(R.id.glass);
        glass.setStyle(cfg.glassStyle);
        if (festive) glass.setAccent(festival.accentColor());
        ambient = findViewById(R.id.ambient);
        // The glow is one bitmap, so its alpha can be applied while drawing it. Otherwise every frame of
        // a fade renders it into a full-screen offscreen buffer first.
        CompatApi.forceOverlappingRendering(ambient, false);
        ambientGlow = cfg.ambientGlow;
        appGlow = cfg.appGlow;
        if (!ambientGlow) ambient.setVisibility(View.GONE);
        heroName = findViewById(R.id.heroName);
        hero = findViewById(R.id.hero);
        heroBaseLeft = hero.getPaddingLeft();
        heroBaseRight = hero.getPaddingRight();
        // The hero is now a group (name, and the cinematic lines): without this every fade of the default
        // shelf would render it through an offscreen buffer first, as the glow above notes.
        CompatApi.forceOverlappingRendering(hero, false);
        heroMeta = findViewById(R.id.heroMeta);
        heroDots = findViewById(R.id.heroDots);
        heroArt = findViewById(R.id.heroArt);
        cinematic = cfg.cinematicHome;
        glowStyle = cfg.glowStyle;
        heroDotsShown = cfg.cinematicDots;
        cinematicWhiteFocus = cfg.cinematicWhiteFocus;
        heroArtAlpha = cfg.cinematicArt / 100f;
        if (cinematic) setUpCinematicShelf(cfg.cinematicScrim);
        // dock_title false: the name above the dock (and the cinematic lines under it) never shows; the glow
        // still follows the dock.
        if (!cfg.dockTitle) hero.setVisibility(View.GONE);
        greeting = findViewById(R.id.greeting);
        clockBlock = findViewById(R.id.leftBlock);
        greetingColor = greeting.getCurrentTextColor();
        if (!cfg.showGreeting) greeting.setVisibility(View.GONE);
        if (cfg.headerWhite) {
            // The clock's own white for the date and the line before it, instead of their dimmed whites.
            ((TextView) findViewById(R.id.date)).setTextColor(Color.WHITE);
            findViewById(R.id.clockDivider).setBackgroundColor(Color.WHITE);
        }
        if (getResources().getBoolean(R.bool.rtl_menu_bar)) {
            // Center Hebrew greetings over the numeric time, independent of a visible AM/PM label. The clock's row
            // is watched too: date_below_clock can move the whole row right under a wider date.
            View clock = findViewById(R.id.clock);
            View clockRow = (View) clock.getParent();
            View.OnLayoutChangeListener centerGreeting = (v, l, t, right, bottom, ol, ot, or, ob) -> {
                ViewGroup.LayoutParams params = greeting.getLayoutParams();
                if (params.width != clock.getWidth()) {
                    params.width = clock.getWidth();
                    greeting.setLayoutParams(params);
                }
                greeting.setTranslationX(clockRow.getLeft() + clock.getLeft());
            };
            clock.addOnLayoutChangeListener(centerGreeting);
            clockRow.addOnLayoutChangeListener(centerGreeting);
        }
        btnWifi = findViewById(R.id.btnWifi);
        shamsiDate = findViewById(R.id.shamsiDate);
        stats = findViewById(R.id.stats);
        raceCalendar = cfg.raceCalendar;
        racePanel = findViewById(R.id.racePanel);
        raceKicker = findViewById(R.id.raceKicker);
        raceHeadline = findViewById(R.id.raceHeadline);
        raceSessions = findViewById(R.id.raceSessions);
        showStats = cfg.showStats;
        inputsConnectedOnly = cfg.inputsConnectedOnly;
        shamsi = cfg.shamsiDate;
        lunarDate = findViewById(R.id.lunarDate);
        lunar = cfg.lunarDate;
        lunarOffset = Lunar.offsetFor(cfg.lunarUtcOffset, Locale.getDefault());
        greetingName = cfg.greetingName;
        if (cfg.dateBelowClock) moveDateBelowClock();
        if (shamsi) {
            shamsiDate.setVisibility(View.VISIBLE);
            TextView date = findViewById(R.id.date);
            date.setTextSize(11f);
            lunarDate.setTextSize(11f);
            date.setPadding(0, (int) (4 * density), 0, 0);
        }
        // The lunar line shares the date column, including when moved below the clock.
        lunarDate.setVisibility(lunar ? View.VISIBLE : View.GONE);
        ((View) lunarDate.getParent()).setVisibility(lunar ? View.VISIBLE : View.GONE);
        findViewById(R.id.clockDivider).setVisibility(lunar && !cfg.dateBelowClock ? View.VISIBLE : View.GONE);
        vpnApp = cfg.vpnApp;
        vpnPill = cfg.vpnPill && !cfg.topMenu;
        btnVpn = findViewById(R.id.btnVpn);
        moduleCards = cfg.moduleCards;
        hiddenApps = new HashSet<>(cfg.hiddenApps);

        grid = findViewById(R.id.grid);
        FocusBoundaryMotion.pair(grid, glass);
        gridBaseLeft = grid.getPaddingLeft();
        gridBaseRight = grid.getPaddingRight();
        rtlAppGrid = getResources().getBoolean(R.bool.rtl_app_grid);
        // Mirror only the app grid; the header and other locales keep their own layouts.
        // single_row: one span laid out sideways, so the same adapter, glass and dock band serve a scrolling row.
        grid.setLayoutManager(new GridLayoutManager(this, singleRow ? 1 : COLUMNS,
                singleRow ? RecyclerView.HORIZONTAL : RecyclerView.VERTICAL, false) {
            @Override
            protected boolean isLayoutRTL() {
                return rtlAppGrid;
            }

            /**
             * Every "bring this tile on screen" scroll lands here, both RecyclerView's own on focus and
             * onTileFocused's. The stock version treats the grid's top padding as the visible top, but that
             * padding only pushes the dock down the screen: grid rows scroll up into it. With the stock rule,
             * Up into a row above the padding dragged that row down to the padding line, cut it off at the
             * bottom of the screen and could scroll the focused tile out entirely, dropping focus into the
             * top bar. Grid tiles now scroll just enough to show the rect between the grid's top edge and its
             * bottom; dock tiles are left to onTileFocused, which parks the dock row on the padding line.
             */
            @Override
            public boolean requestChildRectangleOnScreen(@NonNull RecyclerView parent, @NonNull View child,
                                                         @NonNull Rect rect, boolean immediate,
                                                         boolean focusedChildVisible) {
                if (singleRow) {
                    // Sideways: scroll just enough to bring the tile's cell inside the padding. Cells are a
                    // column wide, so the row moves a whole tile at a time and the tiles stay on the columns.
                    // The whole cell, not the card rect passed in: the card is narrower and centred in it.
                    int left = child.getLeft();
                    int right = child.getRight();
                    int dx;
                    if (left < getPaddingLeft()) dx = left - getPaddingLeft();
                    else if (right > getWidth() - getPaddingRight()) dx = right - (getWidth() - getPaddingRight());
                    else dx = 0;
                    if (dx == 0) return false;
                    if (immediate || reducedMotion || !animations) parent.scrollBy(dx, 0);
                    else parent.smoothScrollBy(dx, 0);
                    return true;
                }
                int position = getPosition(child);
                if (dockRow && position < COLUMNS) return false;
                int top = child.getTop() + rect.top;
                int bottom = top + rect.height();
                // A row already fully on screen stays put, even inside the bottom padding (the last row
                // rows_below_dock leaves visible ends there; nudging it up was the bug). A row that has to scroll
                // in still stops at the padding line, clear of the screen edge, as before.
                int limitBottom = getHeight() - getPaddingBottom();
                int dy;
                if (top < 0) dy = top;
                else if (bottom <= getHeight()) dy = 0;
                else dy = Math.min(top, bottom - limitBottom);
                if (dy == 0) return false;
                if (immediate || !Motion.animateHome(animations, reducedMotion) || restoringWallpaperLayout
                        || settlingLayout) parent.scrollBy(0, dy);
                else if (dockRow && position < 2 * COLUMNS)
                    parent.smoothScrollBy(0, dy, dockMotion, Motion.dockScrollMs(false));
                else parent.smoothScrollBy(0, dy);
                return true;
            }
        });
        grid.setHasFixedSize(true);
        grid.setItemAnimator(null);
        // Tiles that scroll out while one is carried come back from the view cache without a rebind; set their
        // dimming again whenever one attaches, so none stays dim after the drop.
        grid.addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
            @Override
            public void onChildViewAttachedToWindow(@NonNull View v) {
                v.setAlpha(tileAlpha(grid.getChildAdapterPosition(v)));
                // A tile shrunk for the dock's + place can come back (recycled) anywhere: shrink or reset it.
                applyDockCompress(v);
            }

            @Override
            public void onChildViewDetachedFromWindow(@NonNull View v) {
            }
        });
        if (dockRow) {
            dockDecoration = new DockDecoration(COLUMNS, density, cinematic, cfg.alwaysShowNames, cfg.dockOpacity, cfg.dockGlass,
                    cfg.dockEvenPadding, cfg.dockBand, singleRow, cfg.dockBandAll);
            grid.addItemDecoration(dockDecoration);
        }
        if (cfg.fadeRows) TopFade.attach(grid, 48 * density);
        // Reduced motion: the tiles are simply there, with no entrance (reloadApps skips it there too). A rebuild
        // (savedInstanceState) keeps them where they were; a cold start plays it once they are revealed.
        entranceOnReveal = savedInstanceState == null && animations && !reducedMotion && !restoringWallpaperLayout
                && rebuildCover == null;
        settlingLayout = true;
        settleSince = SystemClock.elapsedRealtime();
        grid.setAlpha(0f);
        glass.setVisibility(View.INVISIBLE);
        root.postOnAnimation(this::revealWhenSettled);
        adapter = new AppAdapter(this, this, COLUMNS, cfg);
        dockApps = cfg.dockApps;
        fillDockLeavesSlots = !cfg.fillDock;
        Order savedOrder = Order.load(Order.file(this));
        adapter.setSavedOrder(Order.ranks(savedOrder, dockApps), Order.docked(savedOrder, dockApps));
        grid.setAdapter(adapter);

        grid.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> sizeHomeGrid());

        if (restoringWallpaperLayout) grid.getViewTreeObserver().addOnPreDrawListener(
                new ViewTreeObserver.OnPreDrawListener() {
                    @Override public boolean onPreDraw() {
                        // setPadding during layout needs another pass. Do not paint the row at
                        // the XML padding and then animate it down to the dock's final position.
                        if (wallpaperLayoutPending || grid.isLayoutRequested()) {
                            wallpaperLayoutPending = false;
                            grid.requestLayout();
                            return false;
                        }
                        if (grid.getChildCount() == 0) return true;
                        grid.stopScroll();
                        refitGlass();
                        grid.getViewTreeObserver().removeOnPreDrawListener(this);
                        restoringWallpaperLayout = false;
                        root.postOnAnimation(MainActivity.this::reopenToolboxIfPending);
                        return true;
                    }
                });

        // Keep the glass glued to its tile while the grid scrolls.
        grid.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView rv, int newState) {
                if (dockParking && newState == RecyclerView.SCROLL_STATE_IDLE) finishDockParking();
            }

            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (dy != 0) updateWallpaperScrollState();
                syncHomeContentScroll();
                if (!glassShown) return;
                glassTargetY -= dy;
                glassScrollShift -= dy;
                FocusBoundaryMotion.setBaseY(glass, FocusBoundaryMotion.baseY(glass) - dy);
                // single_row scrolls sideways: the same bookkeeping on the other axis.
                if (dx != 0) {
                    glassTargetX -= dx;
                    glassScrollShiftX -= dx;
                    FocusBoundaryMotion.setBaseX(glass, FocusBoundaryMotion.baseX(glass) - dx);
                }
            }
        });

        if (animations && reducedMotion) initReducedGlassMotion();

        btnInputs = findViewById(R.id.btnInputs);
        View btnSettings = findViewById(R.id.btnSettings);
        btnInputs.setOnClickListener(this::showInputs);
        btnWifi.setOnClickListener(v -> openNetworkPill());
        btnVpn.setOnClickListener(v -> openVpnPill());
        btnWifi.setOnLongClickListener(v -> {
            openSystemSettings(Settings.ACTION_WIFI_SETTINGS);
            return true;
        });
        launcherSettingsButton = cfg.launcherSettingsButton;
        if (launcherSettingsButton) {
            ((TextView) btnSettings).setText(R.string.launcher_settings);
            ((TextView) btnSettings).setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_home_settings_pill, 0, 0, 0);
        }
        btnSettings.setOnClickListener(v -> {
            if (launcherSettingsButton) ActivityTransitions.start(this,
                    new Intent(this, LauncherSettingsActivity.class), LAUNCHER_SETTINGS_REQUEST);
            else QuickSettingsGlass.open(this);
        });
        btnReorder = findViewById(R.id.btnReorder);
        btnReorder.setOnClickListener(v -> toggleReorder());
        btnReorder.setVisibility(cfg.reorderButton ? View.VISIBLE : View.GONE);
        if (!cfg.showNetworkPill) btnWifi.setVisibility(View.GONE);
        showInputsPill = cfg.showInputsPill;
        showInputsMenuRow = cfg.showInputsPill;
        addTopBarApps(cfg.topBarApps, cfg.launchActions);
        iconOnlyButtons = cfg.iconOnlyButtons;
        topMenu = cfg.topMenu;
        wifiIconOnly = iconOnlyButtons && cfg.wifiLabelWidth <= 0;
        if (cfg.wifiStatusColor) {
            wifiPlainTint = Build.VERSION.SDK_INT >= 23 ? btnWifi.getCompoundDrawableTintList() : null;
            wifiOnlineTint = CompatApi.colorStateList(this, R.color.pill_icon_online);
            if (cfg.wifiStatusWarnings) {
                wifiNoInternetTint = CompatApi.colorStateList(this, R.color.pill_icon_no_internet);
                wifiOfflineTint = CompatApi.colorStateList(this, R.color.pill_icon_offline);
            }
        }
        if (cfg.topMenu) {
            // One gear: Inputs and Wi-Fi move into its dropdown. The Wi-Fi pill stays hidden but keeps its
            // label up to date, which the menu's Wi-Fi row shows.
            showInputsPill = false;
            btnInputs.setVisibility(View.GONE);
            btnWifi.setVisibility(View.GONE);
            ((TextView) btnSettings).setText(R.string.settings);
            ((TextView) btnSettings).setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_settings, 0, 0, 0);
            if (!iconOnlyButtons) makeIconOnly((TextView) btnSettings);
            btnSettings.setOnClickListener(v -> showTopMenu());
            // The lone gear sits at the header's middle, not on its bottom line like the row of pills.
            LinearLayout topButtons = findViewById(R.id.topButtons);
            RelativeLayout.LayoutParams tlp = (RelativeLayout.LayoutParams) topButtons.getLayoutParams();
            tlp.addRule(RelativeLayout.ALIGN_TOP, R.id.leftBlock);
            tlp.bottomMargin = 0;
            topButtons.setLayoutParams(tlp);
            topButtons.setGravity(Gravity.CENTER_VERTICAL);
        }
        if (iconOnlyButtons) {
            if (cfg.wifiLabelWidth > 0) btnWifi.setMaxWidth(Math.round(cfg.wifiLabelWidth * density));
            else makeIconOnly(btnWifi);
            makeIconOnly((TextView) btnSettings);
        }
        compactHeaderIcons = getResources().getBoolean(R.bool.compact_header_icons);
        if (compactHeaderIcons) {
            wifiIconOnly = true;
            ViewGroup oldBrandParent=(ViewGroup)greeting.getParent();
            oldBrandParent.removeView(greeting);
            RelativeLayout header=(RelativeLayout)findViewById(R.id.topButtons).getParent();
            RelativeLayout.LayoutParams brandPosition=new RelativeLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,ViewGroup.LayoutParams.WRAP_CONTENT);
            brandPosition.addRule(RelativeLayout.ALIGN_PARENT_END);
            brandPosition.addRule(RelativeLayout.ALIGN_BOTTOM,R.id.leftBlock);
            brandPosition.bottomMargin=Math.round(6*density);
            brandPosition.rightMargin=Math.round(-4*density);
            header.addView(greeting,brandPosition);
            greeting.setVisibility(View.VISIBLE);
            RelativeLayout.LayoutParams controlsPosition=(RelativeLayout.LayoutParams)findViewById(R.id.topButtons).getLayoutParams();
            controlsPosition.removeRule(RelativeLayout.ALIGN_BOTTOM);
            controlsPosition.removeRule(RelativeLayout.ALIGN_TOP);
            controlsPosition.removeRule(RelativeLayout.ALIGN_PARENT_END);
            controlsPosition.addRule(RelativeLayout.START_OF,R.id.greeting);
            controlsPosition.addRule(RelativeLayout.ALIGN_BOTTOM,R.id.greeting);
            controlsPosition.topMargin=0;
            controlsPosition.setMarginEnd(Math.round(16*density));
            findViewById(R.id.topButtons).setLayoutParams(controlsPosition);
            inputSignal = new InputSignalDrawable(this, density);
            ((TextView)btnInputs).setCompoundDrawablesRelativeWithIntrinsicBounds(inputSignal,null,null,null);
            btnWifi.setVisibility(View.VISIBLE);
            for (TextView button : new TextView[]{(TextView)btnInputs, btnWifi, (TextView)btnSettings}) {
                makeIconOnly(button);
                CompatApi.disableDefaultFocusHighlight(button);
                button.setBackgroundResource(R.drawable.header_icon_bg);
                CompatApi.compoundTint(button, ColorStateList.valueOf(Color.WHITE));
                int iconPadding = Math.round((42 - 18.2f) * density / 2);
                button.setPaddingRelative(iconPadding,0,iconPadding,0);
            }
            ((TextView)btnSettings).setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_controls,0,0,0);
            // Align the visible glyph bottoms with the brand's ink, keeping the full buttons.
            header.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> alignCompactHeaderIcons());
            greeting.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> alignCompactHeaderIcons());
            findViewById(R.id.topButtons).addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> alignCompactHeaderIcons());
            btnSettings.setContentDescription(getString(R.string.desktop_control_center));
            btnSettings.setOnClickListener(v -> QuickSettingsGlass.open(this));
        }
        if (cfg.iconOnlyInputs) makeIconOnly((TextView) btnInputs);

        btnSettings.setOnLongClickListener(v -> {
            showSettingsMenu();
            return true;
        });

        // Keep focus on the top bar at its ends and at the top: Android's focus finder would otherwise
        // jump to a tile far below when there is nothing in that direction.
        boolean rtlMenuBar = getResources().getBoolean(R.bool.rtl_menu_bar);
        View.OnKeyListener pillKeys = (v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) return FocusBoundaryMotion.atBoundary();
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                // Back to the dock tile Up came from, not wherever the focus finder lands.
                focusTile(singleRow ? lastFocused : lastFocused % COLUMNS);
                return true;
            }
            int firstButton = btnInputs.getVisibility() == View.VISIBLE ? R.id.btnInputs : firstTopButton().getId();

            int leftButton = rtlMenuBar ? R.id.btnSettings : firstButton;
            int rightButton = rtlMenuBar ? firstButton : R.id.btnSettings;
            boolean edge = keyCode == KeyEvent.KEYCODE_DPAD_LEFT && v.getId() == leftButton
                    || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && v.getId() == rightButton;
            return edge && FocusBoundaryMotion.atBoundary();
        };
        btnInputs.setOnKeyListener(pillKeys);
        btnWifi.setOnKeyListener(pillKeys);
        btnVpn.setOnKeyListener(pillKeys);
        btnSettings.setOnKeyListener(pillKeys);
        btnReorder.setOnKeyListener(pillKeys);
        for (View button : topAppButtons) button.setOnKeyListener(pillKeys);
        if (advancedEffects) {
            List<View> pills = new ArrayList<>(Arrays.asList(btnInputs, btnWifi, btnVpn, btnReorder, btnSettings));
            pills.addAll(topAppButtons);
            for (View button : pills) {
                button.setOnFocusChangeListener((view, focused) -> view.animate()
                        .scaleX(focused ? 1.04f : 1f).scaleY(focused ? 1.04f : 1f)
                        .setDuration(reducedMotion ? Motion.REDUCED_MS : 160).start());
            }
        }
        if (festive) applyFestiveSkin((TextView) btnInputs, (TextView) btnSettings);
        if (compactHeaderIcons) unifyHeaderFocus(advancedEffects);

        homeContent = new HomeContentController(this, root, animations, reducedMotion, new HomeContentController.Host() {
            @Override public boolean allowedNow() { return homeContentAllowedNow(); }
            @Override public void returnToTile(String key) {
                int at = adapter.positionOf(key);
                if (at >= 0) focusTile(at); else if (adapter.appCount() > 0) focusTile(0); else firstTopButton().requestFocus();
            }
            @Override public void topBar() { firstTopButton().requestFocus(); }
            @Override public void contentVisible(boolean visible) {
                // The dock title is restored by contentEnded, with the focused app's own name.
                if (visible) hideHeroForContent();
            }
            @Override public void contentEnded(String key) {
                // An extension icon skips its name while its content loads. If the content then ends or never
                // arrives while that icon still has focus, fall back to the ordinary dock title.
                if (key == null || !headerResumed || !hasWindowFocus() || !dockRow) return;
                View focused = getCurrentFocus();
                if (focused == null || focused.getId() != R.id.card) return;
                int position = focusedTilePosition();
                if (position < 0 || !(singleRow || position < COLUMNS) || !key.equals(adapter.keyAt(position))) return;
                showHero(position, lastContentDockTop);
            }
            @Override public boolean openContent(Intent intent) { return open(intent); }
            @Override public boolean isSourceTileFocused(String key) {
                View focused=getCurrentFocus();int position=focusedTilePosition();
                return focused!=null&&focused.getId()==R.id.card&&position>=0
                        &&position<adapter.appCount()&&key.equals(adapter.keyAt(position));
            }
        });

        // Hide the glass when focus leaves the tiles. Desktop content stays: leaving the first row for the
        // top bar or a lower row keeps the last first-row app's content until another first-row icon replaces it.
        getWindow().getDecorView().getViewTreeObserver().addOnGlobalFocusChangeListener((oldF, newF) -> {
            boolean onTile = newF != null && newF.getId() == R.id.card;
            if (!onTile) hideGlass();
        });

        packageFilter.addAction(Intent.ACTION_PACKAGE_ADDED);
        packageFilter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        packageFilter.addAction(Intent.ACTION_PACKAGE_CHANGED);
        packageFilter.addDataScheme("package");
        timeFilter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        // Registered for the activity's whole life, not only while it is started: an app installed or updated while
        // another app is in front must still mark the tiles stale, or Home would have to rebuild on every return.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(packageReceiver, packageFilter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(packageReceiver, packageFilter);
        }

        if (Build.VERSION.SDK_INT >= 21) {
            modernCallbacks = new ModernCallbacks(this, handler);
            modernCallbacks.start();
        } else {
            registerReceiver(legacyNetworkReceiver, new IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION));
        }
        // Not after recreate(): the launch intent survives it and would open the settings again.
        if (savedInstanceState == null && !ChildLock.locked(this) && !openInputPreviewIfAsked(getIntent())
                && !openLauncherSettingsIfAsked(getIntent())) {
            openInputsIfAsked(getIntent());
        }
    }

    /**
     * handle_view_inputs: switch InputsRequestActivity, the VIEW_INPUTS handler, on or off. It is disabled in the
     * manifest, so a TV with its own input picker never sees it; only the sets that need it turn it on. Written
     * only when the state differs, so an ordinary start does not touch the package manager.
     */
    private void applyViewInputsHandler(boolean on) {
        ComponentName handler = new ComponentName(this, InputsRequestActivity.class);
        PackageManager pm = getPackageManager();
        int want = on ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
        if (pm.getComponentEnabledSetting(handler) != want) {
            pm.setComponentEnabledSetting(handler, want, PackageManager.DONT_KILL_APP);
        }
    }

    /** Open requests from Settings even if the optional Inputs pill is hidden. */
    private boolean openInputsIfAsked(Intent intent) {
        if (intent == null || !ACTION_VIEW_INPUTS.equals(intent.getAction())) return false;
        setIntent(new Intent(Intent.ACTION_MAIN));
        afterHomeLayout(() -> {
            View anchor = inputsAnchor();
            anchor.requestFocus();
            showInputs(anchor);
        });
        return true;
    }

    private boolean openInputPreviewIfAsked(Intent intent) {
        if (!BuildConfig.DEBUG || intent == null) return false;
        if (!"populated".equals(intent.getStringExtra("debug_input_shelf_preview"))) return false;
        setIntent(new Intent(Intent.ACTION_MAIN));
        afterHomeLayout(this::showInputPreview);
        return true;
    }

    private void showInputPreview() {
        if (!BuildConfig.DEBUG) return;
        List<InputShelfSnapshot.Card> cards = Arrays.asList(
                previewInput("HDMI 1", "Apple TV 4K", InputShelfSnapshot.Kind.HDMI,
                        InputShelfSnapshot.State.CONNECTED),
                previewInput("HDMI 2", "PlayStation 5", InputShelfSnapshot.Kind.HDMI,
                        InputShelfSnapshot.State.CONNECTED),
                previewInput("HDMI 3", "eARC", InputShelfSnapshot.Kind.HDMI,
                        InputShelfSnapshot.State.STANDBY),
                previewInput(getString(R.string.input_shelf_av), null, InputShelfSnapshot.Kind.AV,
                        InputShelfSnapshot.State.DISCONNECTED),
                previewInput(getString(R.string.source_digital_tv), null, InputShelfSnapshot.Kind.TV,
                        InputShelfSnapshot.State.DISCONNECTED));
        dismissInputShelf();
        showInputShelf(new InputShelfSnapshot(cards), inputsAnchor(), true);
    }

    private static InputShelfSnapshot.Card previewInput(String title, String subtitle, InputShelfSnapshot.Kind kind,
            InputShelfSnapshot.State state) {
        return new InputShelfSnapshot.Card(title, title, kind, title, subtitle, state, false, null);
    }

    private void afterHomeLayout(Runnable action) {
        Runnable open = () -> {
            if (!isFinishing() && !isDestroyed() && root.getWindowToken() != null) action.run();
        };
        // A new intent can briefly resume and pause Home on Android 9, where onPause closes popups.
        if (CompatApi.laidOut(root)) {
            root.post(open);
        } else {
            root.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
                @Override public void onGlobalLayout() {
                    root.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                    root.post(open);
                }
            });
        }
    }

    private boolean openLauncherSettingsIfAsked(Intent intent) {
        if (intent == null || !ACTION_LAUNCHER_SETTINGS.equals(intent.getAction())) return false;
        setIntent(new Intent(Intent.ACTION_MAIN));
        ActivityTransitions.start(this, new Intent(this, LauncherSettingsActivity.class)
                .putExtra("quick_settings_focus", intent.getStringExtra("quick_settings_focus")), LAUNCHER_SETTINGS_REQUEST);
        return true;
    }

    /**
     * Home pressed while Home is already in front: singleTask delivers it here, then onResume runs.
     * Back to the top with the first dock tile focused, like the stock launcher. Back from an app
     * never comes this way, so returning to the app you left from is unchanged (#118).
     */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (waitingForUnlock) return;
        if (childLock.showIfLocked()) return;
        if (intent != null && intent.hasExtra(EXTRA_REOPEN_TOOLBOX)) {
            toolboxRestoreOpening = false;
            getIntent().putExtra(EXTRA_REOPEN_TOOLBOX, intent.getBundleExtra(EXTRA_REOPEN_TOOLBOX));
            return;
        }
        if (intent != null && intent.getBooleanExtra(LauncherSettingsActivity.EXTRA_REORDER, false)) {
            getIntent().putExtra(LauncherSettingsActivity.EXTRA_REORDER, true);
            grid.post(this::startPendingSettingsReorder);
            return;
        }
        if (openInputPreviewIfAsked(intent)) return;
        if (openLauncherSettingsIfAsked(intent)) return;
        if (openInputsIfAsked(intent)) return;
        if (takeExtensionPlacement(intent)) {
            // Home in front already: place it now. Otherwise the tiles reload on return and pick it up there.
            if (!stopped) grid.post(this::startPendingTileFocus);
            return;
        }
        if (intent == null || !HomeKeyService.isHomeReturn(intent.hasCategory(Intent.CATEGORY_HOME), intent.getAction())) return;
        DesktopGuard.homeVisible(this, true);
        grid.scrollToPosition(0);
        lastFocused = 0;
        lastFocusedKey = adapter.getItemCount() > 0 ? adapter.keyAt(0) : null;
        if (stopped) {
            focusFirstOnResume = true;
            tileRefresh.onHomeAgain();
        } else {
            // Still on screen (the quick panel was over it, or Home was already in front): the tiles are current,
            // so only go back to the first one; rebuilding would replay the entrance animation for nothing.
            grid.post(() -> focusTile(0));
        }
    }

    /** Push the dock down, leaving the configured number of rows below it. */
    private void sizeHomeGrid() {
        Config cfg = homeConfig;
        int rowsBelowDock = cfg.rowsBelowDock;
        int h = grid.getHeight();
        // Item height follows the tile size, which follows the columns and the rows that must fit (AppAdapter.tileWidthPx).
        // The full width, before any closer spacing narrows the grid: tiles keep their size at every spacing.
        int inner = grid.getWidth() - gridBaseLeft - gridBaseRight;
        int tileW = AppAdapter.tileWidthPx(inner, h, COLUMNS, rowsBelowDock, cfg.dockTitle, cfg.dockRow, density);
        // Tile spacing (Launcher settings): a closer spacing narrows the grid on both sides, so the columns, the
        // dock band around them and the app name above the dock move in together, centred.
        int cardW = TileStyle.icons() ? AppAdapter.tileHeightPx(tileW) : tileW;
        int inset = TileStyle.sideInsetPx(TileStyle.spacing(), inner, COLUMNS, cardW);
        adapter.setSpacingInset(inset);
        if (grid.getPaddingLeft() != gridBaseLeft + inset || grid.getPaddingRight() != gridBaseRight + inset) {
            grid.setPadding(gridBaseLeft + inset, grid.getPaddingTop(), gridBaseRight + inset, grid.getPaddingBottom());
            hero.setPadding(heroBaseLeft + inset, hero.getPaddingTop(), heroBaseRight + inset, hero.getPaddingBottom());
            // A layout request made from inside this layout pass is dropped: lay the columns out on the next frame.
            grid.post(grid::requestLayout);
        }
        int itemH = AppAdapter.itemHeightPx(AppAdapter.tileHeightPx(tileW), density);
        int dockRow = itemH + (int) (AppAdapter.DOCK_EXTRA_DP * density);   // item height plus DockDecoration offsets
        int gridRows = itemH * rowsBelowDock;
        // Keep the hero below the header when the library is enabled on a short screen,
        // even when the theme requests an extra visible row below the dock.
        int shelfClearance = cfg.appLibrary ? hero.getMeasuredHeight() + (int) (40 * density) : 0;
        int want = Math.max(shelfClearance, h - dockRow - gridRows - (int) (AppAdapter.BOTTOM_ROOM_DP * density));
        // Where the rows cannot fit even at the smallest tile (3 rows with the title on), the title keeps its
        // room above the dock and the last rows run off the bottom instead of the title drawing over the clock.
        if (MainActivity.this.dockRow && cfg.dockTitle && rowsBelowDock > 0) want = Math.max(want, (int) (AppAdapter.TITLE_ROOM_DP * density));
        // This preview keeps only the first row visible on entry. Later rows still scroll normally.
        if (MainActivity.this.dockRow && !singleRow && rowsBelowDock == 0)
            want += Math.round(getResources().getInteger(R.integer.dock_bottom_offset) * density);
        // No dock to push down: the grid starts at the top, with room for the first row's zoom and glass.
        if (!MainActivity.this.dockRow) want = (int) (AppAdapter.TOP_ROOM_DP * density);
        // A single row never shows the names under its tiles (the title above the row names the app), so the
        // 7dp gap and 22dp label item_app.xml keeps for them would only lift the row: sit it that much lower.
        if (singleRow && !cfg.alwaysShowNames) want += (int) (29 * density);
        if (grid.getPaddingTop() != want) {
            if (restoringWallpaperLayout) wallpaperLayoutPending = true;
            grid.setPadding(grid.getPaddingLeft(), want, grid.getPaddingRight(), grid.getPaddingBottom());
            // A vertical grid parks the dock on the new padding line by scrolling (onTileFocused); a sideways
            // row cannot scroll vertically, and the layout request made from inside this layout pass is
            // dropped, so lay the row out again on the next frame. The glass and the title were placed for the
            // old position, so fit them again once it has moved.
            if (singleRow) grid.post(() -> {
                grid.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override
                    public void onGlobalLayout() {
                        grid.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                        int pos = Math.max(0, Math.min(lastFocused, adapter.appCount() - 1));
                        RecyclerView.ViewHolder vh = grid.findViewHolderForAdapterPosition(pos);
                        View card = vh == null ? null : vh.itemView.findViewById(R.id.card);
                        if (card != null && card.isFocused()) onTileFocused(pos, card);
                    }
                });
                grid.requestLayout();
            });
        }
        // Cold start or column count > 4: the first focus can run before the grid has its final width or
        // padding, leaving the glass at the XML design size until a key is pressed.
        grid.post(this::refitGlass);
    }

    private void refreshHomeSettings() {
        long revision = settingsRevision();
        if (homeRebuildPending || revision == settingsRevision) return;
        ThemeSnapshot latest = Config.theme(this);
        if (Config.themeNeedsRebuild(this, builtTheme, latest)) {
            rebuildHome();
            return;
        }
        Config next = Config.readChoices(this, builtTheme);
        Config previous = homeConfig;
        int previousShape = TileStyle.shape(), previousCorner = TileStyle.cornerDp();
        int previousSpacing = TileStyle.spacing();
        TileStyle.load(this);
        boolean shape = previousShape != TileStyle.shape();
        boolean columns = COLUMNS != next.columns;
        boolean geometry = shape || columns || previousSpacing != TileStyle.spacing();
        boolean artwork = shape || previousCorner != TileStyle.cornerDp();
        boolean motion = animations != next.animations || advancedEffects != (next.animations && next.advancedEffects);
        boolean tiles = geometry || artwork || motion;
        homeConfig = next;
        settingsRevision = revision;
        wallpaperRevision = revision;
        SharedPreferences choices = getSharedPreferences(Config.SETTINGS_NAME, MODE_PRIVATE);
        screensaverMinutes = ScreensaverIdle.minutes(choices.getInt(ScreensaverIdle.MINUTES_KEY, ScreensaverIdle.DEFAULT_MINUTES));
        screensaverStyle = ScreensaverIdle.style(choices.getString(ScreensaverIdle.STYLE_KEY, ScreensaverIdle.STYLE_AERIAL));
        if (tiles) {
            GridLayoutManager layout = (GridLayoutManager) grid.getLayoutManager();
            boolean gridFocused = grid.hasFocus();
            View anchor = gridFocused && getCurrentFocus() != null
                    ? grid.findContainingItemView(getCurrentFocus()) : layout.getChildAt(0);
            int position = anchor == null ? RecyclerView.NO_POSITION : grid.getChildAdapterPosition(anchor);
            String key = adapter.keyAt(position);
            int offset = anchor == null ? 0 : singleRow
                    ? (rtlAppGrid ? grid.getWidth() - grid.getPaddingRight() - layout.getDecoratedRight(anchor)
                            : layout.getDecoratedLeft(anchor) - grid.getPaddingLeft())
                    : layout.getDecoratedTop(anchor) - grid.getPaddingTop();
            cancelPendingFocusScroll();
            settleHomeFocusMotion();
            COLUMNS = next.columns;
            animations = next.animations;
            homeContent.setAnimationsEnabled(animations);
            advancedEffects = animations && next.advancedEffects;
            if (animations && reducedMotion && springX == null) initReducedGlassMotion();
            if (!singleRow && columns) layout.setSpanCount(COLUMNS);
            adapter.updateSettings(COLUMNS, animations, advancedEffects);
            if (geometry) sizeHomeGrid();
            // Recalculate slots immediately from the existing catalogue. Only shape switches need new app art.
            if (columns) {
                Order order = Order.load(Order.file(this));
                adapter.setSavedOrder(Order.ranks(order, dockApps), Order.docked(order, dockApps));
                if (!shape) reloadTiles();
            }
            if (shape) settingsTilesPending = true;
            else if (!columns && artwork) reloadTiles();
            else if (!columns) adapter.notifyItemRangeChanged(0, adapter.getItemCount());
            if (geometry && position != RecyclerView.NO_POSITION) {
                int current = adapter.positionOf(key);
                // A focused dock row is anchored to the dock padding as its size changes.
                layout.scrollToPositionWithOffset(current >= 0 ? current : position,
                        dockRow && !singleRow && gridFocused && position < previous.columns ? 0 : offset);
            }
            grid.post(this::refitGlass);
        }
        if (dockDecoration != null && (columns || previous.dockOpacity != next.dockOpacity)) {
            dockDecoration.updateSettings(COLUMNS, cinematic, next.dockOpacity);
            if (columns) grid.invalidateItemDecorations();
            else grid.invalidate();
        }
        if (!wallpaperSelection.equals(wallpaperSelection()) || previous.wallpaperEnabled != next.wallpaperEnabled
                || !previous.wallpapers.equals(next.wallpapers)) replaceWallpapers();
    }

    private String wallpaperSelection() {
        String selected = BundledWallpapers.selected(this);
        File file = null;
        if (UserWallpaper.isImage(selected)) file = UserWallpaper.image(this, selected);
        else if (UserWallpaper.isVideo(selected)) file = UserWallpaper.video(this, selected);
        else if (selected.isEmpty()) {
            File directory = Config.dir(this);
            if (directory != null) file = new File(directory, "wallpaper.mp4");
        }
        return selected + (file == null ? "" : ":" + file.lastModified() + ":" + file.length());
    }

    private void replaceWallpapers() {
        Bitmap previous = videoWallpaper.cachedFrame();
        if (previous == null) previous = remoteWallpaper.displayedBitmap();
        if (previous == null) previous = wallpaperPlayer.displayedBitmap();
        releasePreviousWallpaper();
        wallpaperPlayer.close();
        remoteWallpaper.close();
        videoWallpaper.close();
        wallpaperBlurGeneration++;
        wallpaperBlurred = false;
        wallpaperBlurReady = false;
        blurredWallpaper.animate().cancel();
        clearWallpaperBlur();
        WallpaperBackdrop.wallpaperChanged();
        root.setBackgroundColor(homeConfig.backgroundColor);
        setUpWallpapers(homeConfig);
        if (previous != null) {
            previousWallpaper = new ImageView(this);
            previousWallpaper.setScaleType(ImageView.ScaleType.CENTER_CROP);
            previousWallpaper.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            previousWallpaper.setImageBitmap(previous);
            root.addView(previousWallpaper, root.indexOfChild(root.findViewById(R.id.racePanel)),
                    new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            handler.postDelayed(releasePreviousWallpaper, REBUILD_COVER_MAX_MS);
        }
        // Newly inserted player layers must remain beneath the existing blur and Home controls.
        root.removeView(blurredWallpaper);
        root.addView(blurredWallpaper, root.indexOfChild(root.findViewById(R.id.racePanel)),
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (headerResumed) startWallpapers();
    }

    private void releasePreviousWallpaper() {
        handler.removeCallbacks(releasePreviousWallpaper);
        if (previousWallpaper == null) return;
        root.removeView(previousWallpaper);
        previousWallpaper.setImageDrawable(null);
        previousWallpaper = null;
    }

    private void startWallpapers() {
        wallpaperPlayer.start();
        remoteWallpaper.start();
        updateWallpaperScrollState();
        if (!wallpaperBlurred || !videoWallpaper.isActive()) videoWallpaper.start();
        if (wallpaperBlurred) videoWallpaper.followRow(true);
    }

    private void setUpWallpapers(Config cfg) {
        wallpaperRevision = settingsRevision();
        wallpaperSelection = wallpaperSelection();
        wallpaperPlayer = new WallpaperPlayer(this, root, cfg);
        videoWallpaper = new VideoWallpaperPlayer(this, root);
        videoWallpaper.setOnFirstFrame(this::releasePreviousWallpaper);
        videoWallpaper.setOnSampleChanged(() -> {
            if (headerResumed) refreshWallpaperBlurIfBlurred();
        });
        String wallpaperEndpoint=TvCloud.enabled()?TvCloud.BASE+"wallpaper":"";
        long wallpaperInterval=RemoteWallpaper.INTERVAL_MS;
        boolean wallpaperTest=false;
        if(BuildConfig.DEBUG && "127.0.0.1".equals(android.net.Uri.parse(getIntent().getStringExtra("gentv.wallpaper.test_endpoint") == null ? "" : getIntent().getStringExtra("gentv.wallpaper.test_endpoint")).getHost())) {
            wallpaperEndpoint=getIntent().getStringExtra("gentv.wallpaper.test_endpoint");
            wallpaperInterval=5000;wallpaperTest=true;
        }
        remoteWallpaper=new RemoteWallpaper(this,root,cfg,wallpaperEndpoint,wallpaperInterval,wallpaperTest,wallpaperPlayer::ownsWallpaper);
        wallpaperPlayer.setOnImageReady(() -> {
            releasePreviousWallpaper();
            remoteWallpaper.localWallpaperReady();
            refreshWallpaperBlurIfBlurred();
            root.post(() -> WallpaperThumbnail.prepare(this));
        });
        wallpaperPlayer.setOnImageChanged(() -> {
            releasePreviousWallpaper();
            remoteWallpaper.localWallpaperReady();
            wallpaperFrameChanged();
            // After the rotation has recorded the shown picture, so the thumbnail matches it.
            root.post(() -> WallpaperThumbnail.prepare(this));
        });
        wallpaperPlayer.setOnUnavailable(() -> {
            if (!remoteWallpaper.localWallpaperUnavailable()) refreshWallpaperBlurIfBlurred();
        });
        remoteWallpaper.setOnImageChanged(() -> {
            if (remoteWallpaper.displayedBitmap() != null) releasePreviousWallpaper();
            wallpaperFrameChanged();
        });
        WallpaperThumbnail.prepare(this);
        if (blurredWallpaper == null) {
            blurredWallpaper = new ImageView(this);
            blurredWallpaper.setScaleType(ImageView.ScaleType.CENTER_CROP);
            blurredWallpaper.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            blurredWallpaper.setAlpha(0f);
            blurredWallpaper.setVisibility(View.GONE);
            root.addView(blurredWallpaper, root.indexOfChild(root.findViewById(R.id.racePanel)),
                    new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT));
        }
        WallpaperBackdrop.prepare(this);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (waitingForUnlock) return;
        stopped = false;
        started = true;
        ToolboxBackdrop.observe(toolboxBackdropChanged);
        DesktopStore.listen(() -> {
            if (headerResumed) applyDesktopChange();
        });
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(timeReceiver, timeFilter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(timeReceiver, timeFilter);
        }
        updateClockVisibility();
        tileRefresh.onStart();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (waitingForUnlock) { unlocked(); return; }
        settingsKeyResumed = true;
        SettingsKey.desktopFocused(this, hasWindowFocus());
        DesktopGuard.homeVisible(this, true);
        HomeSettingsActivity.confirmPendingHome(this);
        GuardKeep.ensureHomeKey(this);
        if (inWallpaperMode) finishWallpaperMode();
        boolean childLocked = childLock.showIfLocked();
        if (!childLocked && SystemSettings.onResume(this)) return;
        refreshUpdateDot();
        // A festival that started or ended while Home was in the background: rebuild with or without it.
        if (festive != festival.active(LocalDate.now())) {
            rebuildHome();
            return;
        }
        // Apply changes on both Back and the remote's Home button (which cancels the activity result).
        String shuffled = WallpaperShuffle.rotateIfDue(this, System.currentTimeMillis());
        if (shuffled != null) BundledWallpapers.select(this, shuffled);
        boolean settingsChanged = Config.settingsChanged(settingsRevision, settingsRevision());
        refreshHomeSettings();
        if (homeRebuildPending) return;
        if (desktopRevision >= 0) applyDesktopChange();
        if (desktopRevision < 0) desktopRevision = DesktopStore.revision(this);
        if (homeRebuildPending) return;
        headerResumed = true;
        if (!childLocked) TvCloud.checkOnHome(this);
        handler.postDelayed(refreshTheme, 500);
        if (hasWindowFocus()) hisensePicture.enter(this);
        screensaverOpening = false;
        // A fresh install fetches the first kitten video once and switches to it when it lands.
        if (!childLocked) DefaultWallpaper.ensure(this, () -> {
            if (isFinishing() || isDestroyed() || !hasWindowFocus() || inWallpaperMode || reordering
                    || appLibrary != null || (openPopup != null && openPopup.isShowing())) return;
            refreshHomeSettings();
        });
        root.removeCallbacks(shuffleTick);
        if (WallpaperShuffle.active(this)) {
            root.postDelayed(shuffleTick, SHUFFLE_TICK_MS);
            WallpaperShuffle.prefetch(this);
        }
        IntentFilter signalFilter = new IntentFilter(WifiManager.RSSI_CHANGED_ACTION);
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(signalReceiver,signalFilter,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(signalReceiver,signalFilter);
        restartIdleScreensaver();
        promptsPaused = false;
        if (grid.getAdapter() == null) grid.setAdapter(adapter);   // dropped by onTrimMemory
        TileRefresh.Action tileAction = tileRefresh.onResume(packagesChangedSinceRebuild());
        boolean keepSettingsFocus = settingsChanged && getCurrentFocus() != null && !focusFirstOnResume;
        focusFirstOnResume = false;
        switch (settingsTilesPending ? TileRefresh.Action.REBUILD : tileAction) {
            case REBUILD:
                tilesReady = false;
                reloadApps(true, true, !settingsChanged);
                settingsTilesPending = false;
                break;
            case REFOCUS:
                if (keepSettingsFocus) break;
                // The same tiles: only the focus goes back, as after a rebuild, without replaying the entrance.
                tilesReady = false;
                reloadApps(true, false, false);
                break;
            default:
                break;
        }
        if (!childLocked && hasWindowFocus()) scheduleStartupApp();
        updateGreeting();
        updateRace();
        // The network and Inputs pills keep their state while Home is in the background, and callbacks update them
        // when the network or the inputs change, so this refresh only catches anything missed. Its binder calls
        // (about 7 ms on a TCL C755, most of it WifiManager.getConnectionInfo) would hold up the first frame back
        // on Home, so after the first resume it runs once that frame is drawn.
        if (pillsShown) {
            refreshPillsAfterNextDraw();
        } else {
            updateWifiLabel();
            updateInputsButton();
            pillsShown = true;
        }
        if (showStats) startStats();
        sky.update();

        startWallpapers();

        // A returning window can lay out the dock at a new position while the
        // tile size stays unchanged; align the highlight after that layout.
        grid.post(this::refitGlass);
        root.post(this::reopenToolboxIfPending);
        handler.postDelayed(minuteTick, MINUTE_MS);
        if (festive && diya != null) {
            diya.start();
            LocalDate today = LocalDate.now();
            if (!reducedMotion && !today.equals(lastPetalShower)) {
                lastPetalShower = today;
                handler.postDelayed(this::playPetalShower, 450);
            }
        }
    }

    /** The settings button's red dot while a newer GenTV is known; every update level shows it. */
    private void refreshUpdateDot() {
        if (isFinishing() || isDestroyed()) return;
        UpdateDot.overlay(findViewById(R.id.btnSettings), TvCloud.updateAvailable(this));
    }

    void onUpdateCheckReady() {
        if (!headerResumed || homeRebuildPending || isFinishing() || isDestroyed()) return;
        refreshUpdateDot();
        if (!ChildLock.locked(this)) TvCloud.onHomeFocused(this);
    }

    private void refreshThemeIfReady() {
        if (!headerResumed || isFinishing() || isDestroyed()) return;
        ThemeSnapshot latest = Config.theme(this);
        if (Config.themeNeedsRebuild(this, builtTheme, latest)) {
            if (hasWindowFocus() && !inWallpaperMode && !reordering) {
                rebuildHome();
                return;
            }
        } else if (latest.signature != null && !Config.themeLoading()) {
            return;
        }
        handler.postDelayed(refreshTheme, 1000);
    }

    /** Launcher settings revision, including choices saved when the remote returns directly to Home. */
    private long settingsRevision() {
        return getSharedPreferences(Config.SETTINGS_NAME, MODE_PRIVATE).getLong(Config.SETTINGS_REVISION_KEY, 0);
    }

    /** Restore the translucent panel after its Home backdrop is ready. */
    private void reopenToolboxIfPending() {
        if (toolboxRestoreOpening || !headerResumed || !hasWindowFocus() || isFinishing() || isDestroyed()
                || Config.settingsChanged(settingsRevision, settingsRevision())) return;
        if (restoringWallpaperLayout) return;
        Bundle state = getIntent().getBundleExtra(EXTRA_REOPEN_TOOLBOX);
        if (state == null) return;
        if (!wallpaperBlurred || !wallpaperBlurReady) {
            updateWallpaperScrollState();
            return;
        }
        ToolboxBackdrop.visible(this, true);
        toolboxRestoreOpening = true;
        QuickSettingsGlass.open(this, state);
    }

    /**
     * "Reorder tiles" enters reorder mode after Home applies the saved settings.
     * Other settings and desktop changes are picked up through their revisions in onResume.
     */
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (waitingForUnlock) return;
        if (requestCode == LAUNCHER_SETTINGS_REQUEST && resultCode == RESULT_OK
                && data != null && data.getBooleanExtra(LauncherSettingsActivity.EXTRA_REORDER, false)) {
            getIntent().putExtra(LauncherSettingsActivity.EXTRA_REORDER, true);
            // onResume applies the settings before window focus can enter reorder mode.
        }
    }

    private void startPendingSettingsReorder() {
        if (homeRebuildPending || settingsTilesPending || !tilesReady || !hasWindowFocus() || isFinishing()
                || Config.settingsChanged(settingsRevision, settingsRevision())
                || !getIntent().getBooleanExtra(LauncherSettingsActivity.EXTRA_REORDER, false)) return;
        getIntent().removeExtra(LauncherSettingsActivity.EXTRA_REORDER);
        toggleReorder();
    }

    /** Rebuilds the tiles (and the module cards), then puts focus back where it was. */
    private void reloadApps(boolean animate) {
        reloadApps(animate, true);
    }

    /** @param rebuild false keeps the tiles as they are and only puts focus back (TileRefresh.Action.REFOCUS). */
    private void reloadApps(boolean animate, boolean rebuild) {
        reloadApps(animate, rebuild, true);
    }

    /**
     * @param entrance false puts focus back as an animated reload would, without replaying the tiles' entrance:
     *                 on a return to the same tiles it would only mark a change that didn't happen.
     */
    private void reloadApps(boolean animate, boolean rebuild, boolean entrance) {
        if (!rebuild) { applyReloadApps(animate, false, entrance); return; }
        if (isFinishing() || isDestroyed()) return;
        int request = appLoads.begin();
        int since = packageSequence;
        appWorker.execute(() -> {
            if (!appLoads.current(request)) return;
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                int sequence = currentPackageSequence(since);
                List<ResolveInfo> leanback = getPackageManager().queryIntentActivities(
                        new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0);
                List<Cards.Card> none = Collections.emptyList();
                List<Cards.Card> discovered = moduleCards ? CardFeature.run(() -> Cards.discover(this, hiddenApps,
                        () -> Cards.load(Cards.storeFile(this)), leanback), none) : none;
                AppAdapter.LoadedApps loaded = adapter.loadApps(leanback);
                handler.post(() -> {
                    if (!appLoads.current(request) || isFinishing() || isDestroyed()) return;
                    cards = discovered;
                    loadedApps = loaded;
                    packageSequence = sequence;
                    applyReloadApps(animate, true, entrance);
                });
            } catch (RuntimeException | LinkageError | OutOfMemoryError unavailable) {
                android.util.Log.w("GenTV.Apps", "Cannot refresh Home apps", unavailable);
                handler.post(() -> {
                    if (!appLoads.current(request) || isFinishing() || isDestroyed()) return;
                    tileRefresh.invalidate();
                    // Keep the previous usable grid; on a cold start still reveal Home's controls.
                    if (loadedApps == null) loadedApps = new AppAdapter.LoadedApps(
                            Collections.emptyList(), Collections.emptySet(), false);
                    applyReloadApps(animate, true, entrance);
                });
            }
        });
    }

    private void applyReloadApps(boolean animate, boolean rebuild, boolean entrance) {
        if (loadedApps == null) return;
        // Extension content stays through a reload that leaves its app in the first row (HomeContentReload).
        // Whether this one does is only known once the tiles are rebuilt, so it ends below, not here.
        final String contentKey = homeContent == null ? null : homeContent.sourceKey();
        final boolean contentFocused = contentKey != null && homeContent.inContent();
        final int contentSlot = contentFocused ? adapter.positionOf(contentKey) : -1;
        cancelPendingFocusScroll();
        // Capture the app before rebinding can move focus and overwrite its key.
        final String returnKey = lastFocusedKey;
        final int returnSlot = lastFocused;
        boolean restoreFocus = appLibrary == null && (animate || grid.hasFocus());
        if (restoreFocus) clearTileHighlight();
        if (rebuild) reloadTiles();
        if (homeContent != null && !HomeContentReload.survivesTiles(contentKey, adapter.positionOf(contentKey),
                COLUMNS, singleRow)) {
            homeContent.stop(true);
            if (contentFocused && appLibrary == null) {
                // Focus was inside the content that just ended: it goes to its app's tile, or stays in that place
                // when the app is gone, as it did when every reload ended the content first.
                lastFocusedKey = contentKey;
                lastFocused = Math.max(0, contentSlot);
                if (!restoreFocus) clearTileHighlight();
                restoreFocus = true;
            }
        }
        if (animate && entrance && animations && !reducedMotion && !restoringWallpaperLayout && rebuildCover == null
                && !settlingLayout) {
            if (grid.getLayoutAnimation() == null) grid.setLayoutAnimation(new LayoutAnimationController(
                    AnimationUtils.loadAnimation(this, R.anim.tile_enter), 0.06f));
            grid.scheduleLayoutAnimation();
            // A rebuild redraws the grid anyway; without one the entrance needs a draw to start.
            if (!rebuild) grid.invalidate();
        }

        if (restoreFocus) {
            restoreFocus();
        } else {
            // A package change must not steal focus from a top button or the Inputs popup.
            int pos = adapter.positionOf(returnKey);
            lastFocused = Math.max(0, Math.min(pos >= 0 ? pos : returnSlot, adapter.appCount() - 1));
            lastFocusedKey = adapter.keyAt(lastFocused);
            if (pos < 0) hideHero();
            // A newly installed app may have brought a card with it.
            tilesReady = true;
            if (appLibrary != null) appLibrary.homeChanged();
            startPendingSettingsReorder();
            startPendingTileFocus();
            finishDockReplacement();
            showCardPrompt();
        }
    }

    /** Hides the glass and the top shelf before focus is put back; onTileFocused shows them again. */
    private void clearTileHighlight() {
        glassShown = false;
        glass.animate().cancel();
        cancelGlassMotion();
        glass.setAlpha(0f);
        resetShelf();
        stopAmbientAnimation();
        ambient.animate().cancel();
        ambientShowing = false;
        ambient.setAlpha(0f);
    }

    /** True when PackageManager reports apps changed since the last rebuild (one binder call). */
    private boolean packagesChangedSinceRebuild() {
        if (Build.VERSION.SDK_INT < 26) return true;
        ChangedPackages changed = getPackageManager().getChangedPackages(packageSequence);
        return changed != null && !changed.getPackageNames().isEmpty();
    }

    private int currentPackageSequence(int since) {
        if (Build.VERSION.SDK_INT < 26) return since;
        ChangedPackages changed = getPackageManager().getChangedPackages(since);
        return changed != null ? changed.getSequenceNumber() : since;
    }

    /**
     * Rebuilds the tiles; the module cards the owner chose to show stand in for their app's tile.
     * Every step into the card code runs under CardFeature: if it fails, the tiles are the ordinary
     * ones and cards stay off for this process.
     */
    private void reloadTiles() {
        if (loadedApps == null) return; // The initial resource scan is still running off the main thread.
        if (reordering) endReorder();   // an app installed or removed while reordering: keep the order so far
        // Read these before reload(): rebinding can move focus to the first tile and overwrite them.
        final String returnKey = lastFocusedKey;
        final int returnSlot = lastFocused;
        final List<Cards.Card> none = Collections.emptyList();
        // An updated app may bring new artwork; the backdrop is cheap to make again.
        heroArtCache.clear();
        heroArtKey = null;
        heroArtTargetKey = null;
        adapter.reload(cards.isEmpty() ? none : CardFeature.run(() -> Cards.shown(cards), none), loadedApps);
        // New mirrored tile artwork rebuilds the tiles once; focus is kept, and nothing runs mid-reorder.
        AppIconMirror.refresh(this, adapter.tilePackages(), () -> {
            if (!isFinishing() && !reordering) reloadApps(false);
        });
        lastFocusedKey = returnKey;
        lastFocused = returnSlot;
        if (!reordering) recordFirstRow();
    }

    /** Tells Gen Extensions which tiles the first row holds, the row whose focus shows an extension's content. */
    private void recordFirstRow() {
        List<String> tiles = new ArrayList<>();
        for (int i = 0; i < adapter.movableCount(); i++) tiles.add(adapter.keyAt(i));
        ExtensionSetup.record(this, ExtensionSetup.firstRow(tiles, COLUMNS, singleRow));
    }

    /**
     * The desktop (folders, names, images, the system apps folder, apps on Home) changed: the tiles read it on every
     * reload, so they are rebuilt in place, with focus back on the app it was on or the one the change was for
     * (pendingTile). Rebuilding the whole Activity for it blanked the screen for a moment. Only reduced motion,
     * which the Activity reads once at start, still needs that.
     */
    private void applyDesktopChange() {
        int revision = DesktopStore.revision(this);
        if (revision == desktopRevision || isFinishing() || isDestroyed()) return;
        if (DesktopStore.reduced(this, reducedMotion) != reducedMotion) {
            rebuildHome();
            return;
        }
        desktopRevision = revision;
        DesktopExtras.clearImages();   // a reset or new tile image must not come back from the cache
        if (!settingsTilesPending) reloadApps(false);
        // Focus inside extension content stays there; the reload moves it only if it ends that content.
        if (!settingsTilesPending && (homeContent == null || !homeContent.inContent())) restoreFocus();
    }

    /**
     * Return to the app we left from, or the same slot if that app is gone. Always refocus: after
     * reload() the view that holds focus may no longer show the app it had.
     */
    private void restoreFocus() {
        if (loadedApps == null) return;
        final String returnKey = lastFocusedKey;
        final int returnSlot = lastFocused;
        grid.post(() -> {
            int pos = adapter.positionOf(returnKey);
            focusTile(pos >= 0 ? pos : returnSlot);
            tilesReady = true;
            startPendingSettingsReorder();
            startPendingTileFocus();
            finishDockReplacement();
            showCardPrompt();
        });
    }

    /** Input on Home restarts its screensaver deadline. */
    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        if (waitingForUnlock) return;
        handler.removeCallbacks(startupApp);
        restartIdleScreensaver();
    }

    private void restartIdleScreensaver() {
        if (root == null) return;
        root.removeCallbacks(showIdleScreensaver);
        if (inWallpaperMode || !headerResumed || !hasWindowFocus()) {
            screensaverIdle.pause();
            return;
        }
        screensaverIdle.restart(android.os.SystemClock.elapsedRealtime(), screensaverMinutes);
        long remaining = screensaverIdle.remaining(android.os.SystemClock.elapsedRealtime());
        if (remaining >= 0) root.postDelayed(showIdleScreensaver, remaining);
    }

    @Override
    protected void onPause() {
        DialogBackdrop.dismissFullscreen(this);
        handler.removeCallbacks(startupApp);
        handler.removeCallbacks(refreshTheme);
        sourceInputsDialog.dismiss();
        settingsKeyResumed = false;
        SettingsKey.desktopFocused(this, false);
        if (waitingForUnlock) { super.onPause(); return; }
        hisensePicture.leave();
        DesktopGuard.homeVisible(this, false);
        if (inWallpaperMode) finishWallpaperMode();
        super.onPause();
        homeContentReturnKey = -1;
        if (homeContent != null) { homeContent.leftWindow(); homeContent.stop(true); }
        childLock.dismiss();
        if(headerResumed) unregisterReceiver(signalReceiver);
        headerResumed=false;
        if(inputSignal!=null)inputSignal.stop();
        root.removeCallbacks(showIdleScreensaver);
        screensaverIdle.pause();
        root.removeCallbacks(shuffleTick);
        endReorder();   // Home or another app while reordering keeps the order so far
        if (wallpaperPlayer != null) {
            wallpaperPlayer.stop();
            Bitmap frame = videoWallpaper.cachedFrame();
            videoWallpaper.pause();
            remoteWallpaper.stop();
            if (frame != null && !Config.settingsChanged(wallpaperRevision, settingsRevision())) {
                WallpaperThumbnail.fromVideoFrame(this, frame, videoWallpaper.thumbnailKey());
                String source = WallpaperBackdrop.sourceKey(this);
                if (WallpaperBackdrop.cached(source) == null) wallpaperBlurWorker.execute(() -> {
                    try {
                        Bitmap blur = WallpaperBlur.fromSharedFrame(frame);
                        if (blur != null) WallpaperBackdrop.fromHome(this, blur, source);
                    } catch (RuntimeException | OutOfMemoryError failure) {
                        android.util.Log.w("GenTV.Wallpaper", "Cannot blur cached video frame", failure);
                    }
                });
            }
        }
        stopAmbientAnimation();
        ambient.animate().cancel();
        ambientShowing = false;
        settleHomeFocusMotion();
        handler.removeCallbacks(minuteTick);
        stopStats();
        if (diya != null) diya.stop();
        cancelPendingFocusScroll();
        // Nothing of ours stays on screen over another app; an undecided prompt simply returns next time.
        if (cardPrompt != null) cardPrompt.dismiss();
        if (appLibrary != null) appLibrary.close();
        if (openPopup != null) openPopup.dismiss();
    }

    @Override
    protected void onStop() {
        if (waitingForUnlock) { super.onStop(); return; }
        ToolboxBackdrop.stopObserving(toolboxBackdropChanged);
        DesktopStore.listen(null);
        super.onStop();
        started = false;
        unregisterReceiver(timeReceiver);
        handler.removeCallbacks(clockCheck);
        stopped = true;
        tileRefresh.onStop();
        if (videoWallpaper != null) videoWallpaper.stop();
    }

    /**
     * Another app needs the memory while Home is in the background: let go of every tile's artwork, and
     * rebuild it when Home comes back. Not at UI_HIDDEN, the ordinary trip to an app, where keeping the
     * tiles is what makes the return instant.
     */
    /** Drop recreatable artwork without disturbing the active wallpaper or app navigation. */
    void releaseMemoryForCleanup() {
        if (homeContent != null) homeContent.trimImages();
        if (adapter != null) adapter.trimArtwork();
        heroArtCache.clear();
    }

    @Override public void dump(String prefix, java.io.FileDescriptor fd, java.io.PrintWriter writer, String[] args) {
        super.dump(prefix, fd, writer, args);
        if (adapter != null) writer.println(prefix + "GenTV banner cache: " + adapter.artworkStats());
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (waitingForUnlock) return;
        if (level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
                || level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
                || level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            WallpaperPreviewCache.releaseForMemoryPressure();
            if (adapter != null) adapter.trimArtwork();
        }
        if (homeContent != null && level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) homeContent.trimImages();
        // RUNNING_LOW and CRITICAL also arrive while Home is visible when an accessibility service keeps the
        // process in the foreground; never blank the screen the owner is looking at.
        if (videoWallpaper != null && (wallpaperBlurred || !headerResumed)
                && (level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
                || level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
                || level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)) {
            videoWallpaper.releaseForMemoryPressure();
        }
        if (!MemoryTrimPolicy.shouldRelease(level, started)) return;
        releasePreviousWallpaper();
        adapter.clear();
        loadedApps = null;
        appLoads.begin(); // A scan already in flight must not restore artwork after a memory trim.
        // Detach the adapter too: with Home stopped no layout pass runs, so the tile views (and the bitmaps
        // they hold) would stay attached until Home comes back. setAdapter(null) recycles them now.
        grid.setAdapter(null);
        grid.getRecycledViewPool().clear();
        heroArtCache.clear();
        heroArtKey = null;
        heroArtTargetKey = null;
        if (wallpaperPlayer != null) {
            wallpaperPlayer.releaseForMemoryPressure();
            remoteWallpaper.releaseForMemoryPressure();
        }
        tileRefresh.invalidate();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        SettingsKey.desktopFocused(this, settingsKeyResumed && hasFocus);
        if (waitingForUnlock) return;
        if (hasFocus && headerResumed) {
            onUpdateCheckReady();
            hisensePicture.enter(this);
            scheduleStartupApp();
        } else {
            hisensePicture.leave();
            handler.removeCallbacks(startupApp);
        }
        if (!hasFocus && toolboxRestoreOpening) {
            toolboxRestoreOpening = false;
            getIntent().removeExtra(EXTRA_REOPEN_TOOLBOX);
        }
        updateWallpaperScrollState();
        restartIdleScreensaver();
        if (homeContent != null) {
            if (!hasFocus) { homeContent.leftWindow(); homeContent.stop(true); }
            else root.post(this::resumeHomeContent);
        }
        if (hasFocus) {
            reopenToolboxIfPending();
            startPendingSettingsReorder();
            startPendingTileFocus();
            finishDockReplacement();
            showCardPrompt();
            // A key pressed while the screensaver faded acts here, as if Home had been in front already.
            for (KeyEvent key : ScreensaverActivity.takeKeysForHome()) replayKey(key);
        }
    }

    @Override
    protected void onDestroy() {
        DialogBackdrop.dismissFullscreen(this);
        if (appLibrary != null) appLibrary.close();
        handler.removeCallbacks(refreshTheme);
        sourceInputsDialog.close();
        dismissInputShelf();
        settingsKeyResumed = false;
        SettingsKey.desktopFocused(this, false);
        appLoads.close();
        appWorker.close();
        instances--;
        if (waitingForUnlock) {
            if (unlockReceiver != null) {
                try { unregisterReceiver(unlockReceiver); } catch (IllegalArgumentException alreadyGone) { }
                unlockReceiver = null;
            }
            wallpaperBlurWorker.close();
            super.onDestroy();
            return;
        }
        if (homeContent != null) homeContent.close();
        super.onDestroy();
        unregisterReceiver(packageReceiver);
        releasePreviousWallpaper();
        if (wallpaperPlayer != null) {
            wallpaperPlayer.close();
            remoteWallpaper.close();
            videoWallpaper.close();
        }
        wallpaperBlurWorker.close();
        if (Build.VERSION.SDK_INT >= 21 && modernCallbacks != null) modernCallbacks.stop();
        else unregisterReceiver(legacyNetworkReceiver);
    }

    /** Keep the first row live and show a blurred still as the app grid scrolls upward. */
    private void updateWallpaperScrollState() {
        updateWallpaperScrollState(focusedTilePosition());
    }

    private void updateWallpaperScrollState(int focused) {
        // A still being shown belongs to this settings revision until Home applies the next one.
        if (Config.settingsChanged(wallpaperRevision, settingsRevision())) return;
        if (grid == null || blurredWallpaper == null || videoWallpaper == null) return;
        boolean dockFocused = focused >= 0 && (singleRow || focused < COLUMNS);
        boolean gridFocused = !singleRow && focused >= COLUMNS;
        boolean blur = getIntent().hasExtra(EXTRA_REOPEN_TOOLBOX)
                || ToolboxBackdrop.visible() && !hasWindowFocus() || gridFocused || (!dockFocused
                && grid.computeVerticalScrollOffset() > Math.round(40 * density));
        if (blur == wallpaperBlurred) return;
        wallpaperBlurred = blur;
        wallpaperBlurReady = false;
        int generation = ++wallpaperBlurGeneration;
        blurredWallpaper.animate().cancel();
        if (headerResumed && (hasWindowFocus() || !ToolboxBackdrop.visible()))
            videoWallpaper.followRow(blur);
        if (!blur) {
            if (Motion.animateHome(animations, reducedMotion) && blurredWallpaper.getDrawable() != null) {
                blurredWallpaper.animate().alpha(0f).setInterpolator(dockMotion).setDuration(Motion.BLUR_OUT_MS)
                        .withEndAction(() -> {
                            if (!wallpaperBlurred && generation == wallpaperBlurGeneration) clearWallpaperBlur();
                        }).start();
            } else clearWallpaperBlur();
            return;
        }
        Bitmap cached = WallpaperBackdrop.cached(WallpaperBackdrop.sourceKey(this));
        if (cached != null) applyWallpaperBlur(cached, generation, null);
        else refreshWallpaperBlurIfBlurred();
    }

    private void clearWallpaperBlur() {
        blurredWallpaper.setAlpha(0f);
        blurredWallpaper.setVisibility(View.GONE);
        blurredWallpaper.setImageDrawable(null);
    }

    private void showWallpaperBlur() {
        blurredWallpaper.setVisibility(View.VISIBLE);
        if (!Motion.animateHome(animations, reducedMotion) || getIntent().hasExtra(EXTRA_REOPEN_TOOLBOX))
            blurredWallpaper.setAlpha(1f);
        else blurredWallpaper.animate().alpha(1f).setInterpolator(dockMotion).setDuration(Motion.BLUR_IN_MS).start();
    }

    private void wallpaperFrameChanged() {
        WallpaperBackdrop.wallpaperChanged();
        refreshWallpaperBlurIfBlurred();
    }

    /** Draw the shared sample at the wallpaper's own z-order, below the blur layer and Dock. */
    void drawDialogWallpaper(View surface, Canvas canvas) {
        // Channel and cast previews live in nested containers. Leave their placeholders intact.
        if (surface.getParent() != root || videoWallpaper == null) return;
        Bitmap frame = videoWallpaper.cachedFrame();
        // Until the first sample, the static wallpaper ImageViews underneath supply the picture.
        if (frame == null || frame.isRecycled()) return;
        int width = surface.getWidth(), height = surface.getHeight();
        if (width <= 0 || height <= 0) return;
        int[] crop = WallpaperThumbnail.coverCrop(frame.getWidth(), frame.getHeight(), width, height);
        canvas.drawBitmap(frame, new Rect(crop[0], crop[1], crop[0] + crop[2], crop[1] + crop[3]),
                new Rect(0, 0, width, height), new Paint(Paint.FILTER_BITMAP_FLAG));
    }

    /** Re-renders Home's in-page blur without invalidating backdrop requests for already-opening settings pages. */
    private void refreshWallpaperBlurIfBlurred() {
        if (wallpaperBlurred && !Config.settingsChanged(wallpaperRevision, settingsRevision())) {
            Bitmap shared = videoWallpaper.cachedFrame();
            renderWallpaperBlur(shared == null ? stillWallpaperForBlur() : shared,
                    shared != null, ++wallpaperBlurGeneration);
        }
    }

    private Bitmap stillWallpaperForBlur() {
        try {
            Bitmap frame = remoteWallpaper.stillFrame();
            return frame == null ? wallpaperPlayer.stillFrame() : frame;
        } catch (RuntimeException | OutOfMemoryError failure) {
            android.util.Log.w("GenTV.Wallpaper", "Cannot capture the displayed wallpaper", failure);
            return null;
        }
    }

    private void renderWallpaperBlur(Bitmap frame, boolean shared, int generation) {
        String backdropSource = WallpaperBackdrop.sourceKey(this);
        if (frame == null) {
            // Either worker can still supply the first image.
            if (wallpaperPlayer.decoding() || remoteWallpaper.decoding()) return;
            applyWallpaperBlur(null, generation, backdropSource);
            return;
        }
        wallpaperBlurWorker.execute(() -> {
            Bitmap result = null;
            try {
                result = shared ? WallpaperBlur.fromSharedFrame(frame) : WallpaperBlur.fromFrame(frame);
            } catch (RuntimeException | OutOfMemoryError failure) {
                // Blur is optional. Keep Home usable when an older TV runs short of bitmap heap.
                android.util.Log.w("GenTV.Wallpaper", "Cannot blur the displayed wallpaper", failure);
                if (!shared && !frame.isRecycled()) frame.recycle();
            }
            Bitmap ready = result;
            // Not root.post: before Android 7 a view that is not in a window yet silently drops what another thread
            // posts, and a rebuilt Home then waited for this blur forever, without its control centre and video.
            handler.post(() -> applyWallpaperBlur(ready, generation, backdropSource));
        });
    }

    private void applyWallpaperBlur(Bitmap ready, int generation, String backdropSource) {
        if (isDestroyed() || !wallpaperBlurred || generation != wallpaperBlurGeneration
                || Config.settingsChanged(wallpaperRevision, settingsRevision())) {
            if (BuildConfig.DEBUG) android.util.Log.d("GenTV.Wallpaper", "Dropped a stale wallpaper blur");
            if (ready != null && backdropSource != null) ready.recycle();
            return;
        }
        Drawable previous = blurredWallpaper.getDrawable();
        if (previous instanceof BitmapDrawable && ((BitmapDrawable) previous).getBitmap() == ready) {
            wallpaperBlurReady = true;
            showWallpaperBlur();
            root.post(this::reopenToolboxIfPending);
            return;
        }
        boolean reopeningToolbox = getIntent().hasExtra(EXTRA_REOPEN_TOOLBOX);
        boolean animate = Motion.animateHome(animations, reducedMotion) && !reopeningToolbox;
        Motion.BlurUpdate update = Motion.blurUpdate(ready != null, animate, previous != null, blurredWallpaper.getAlpha());
        if (update == Motion.BlurUpdate.CLEAR) {
            wallpaperBlurReady = true;
            blurredWallpaper.animate().cancel();
            clearWallpaperBlur();
            root.post(this::reopenToolboxIfPending);
            return;
        }
        if (update == Motion.BlurUpdate.BLEND && previous instanceof LayerDrawable) {
            // Finish the active blend before introducing a third frame. The retry still checks ownership.
            handler.postDelayed(() -> applyWallpaperBlur(ready, generation, backdropSource), Motion.BLUR_IN_MS);
            return;
        }
        wallpaperBlurReady = true;
        if (update == Motion.BlurUpdate.BLEND) {
            blendWallpaperBlur(previous, ready);
        } else {
            blurredWallpaper.setImageBitmap(ready);
            if (previous == null || reopeningToolbox || backdropSource == null) showWallpaperBlur();
        }
        if (BuildConfig.DEBUG) android.util.Log.d("GenTV.Wallpaper", "Rendered wallpaper blur");
        if (backdropSource != null) WallpaperBackdrop.fromHome(this, ready, backdropSource);
        if (reopeningToolbox) root.postOnAnimation(this::reopenToolboxIfPending);
    }

    private void blendWallpaperBlur(Drawable previous, Bitmap ready) {
        // Keep the old frame opaque beneath the new one, so the raw video cannot shine through the blend.
        BitmapDrawable next = new BitmapDrawable(getResources(), ready);
        next.setAlpha(0);
        LayerDrawable blend = new LayerDrawable(new Drawable[]{previous, next});
        blurredWallpaper.setImageDrawable(blend);
        ValueAnimator fade = ValueAnimator.ofInt(0, 255);
        fade.setInterpolator(dockMotion);
        fade.setDuration(Motion.BLUR_IN_MS);
        fade.addUpdateListener(animation -> next.setAlpha((int) animation.getAnimatedValue()));
        fade.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (blurredWallpaper.getDrawable() == blend) blurredWallpaper.setImageDrawable(next);
            }
        });
        fade.start();
    }

    private void loadHomeKeyMappings(Config config) {
        homeAppKeys = RemoteKeys.parseAppKeys(config.appKeys);
        homeAppScancodes = RemoteKeys.parseAppScancodes(config.appKeys);
        homeHoldAppKeys = RemoteKeys.parseHoldAppKeys(config.appKeys);
        homeHoldAppScancodes = RemoteKeys.parseHoldAppScancodes(config.appKeys);
        homeKeyMappingRevision = RemoteKeyMappings.revision(this);
    }

    private boolean handleSettingsKey(KeyEvent event) {
        if (homeKeyMappingRevision != RemoteKeyMappings.revision(this)) loadHomeKeyMappings(Config.load(this));
        int scanCode = event.getScanCode(), keyCode = event.getKeyCode();
        SettingsKey.Mapping mapping = SettingsKey.Mapping.choose(homeAppScancodes.get(scanCode),
                homeHoldAppScancodes.get(scanCode), homeAppKeys.get(keyCode), homeHoldAppKeys.get(keyCode));
        return settingsKey.handle(this, event, mapping, true);
    }

    private static final HaierYunOs.SourcePress HAIER_SOURCE_PRESS = new HaierYunOs.SourcePress();

    static boolean handleHaierSourceButton(KeyEvent event) {
        MainActivity desktop = SettingsKey.focusedDesktop();
        Intent page = HaierYunOs.sourcePage();
        boolean canOpen = desktop != null && !desktop.waitingForUnlock && !desktop.isFinishing()
                && !ChildLock.locked(desktop) && SystemSettings.systemActivity(desktop, page) != null;
        HaierYunOs.SourcePress.Result result = HAIER_SOURCE_PRESS.handle(event.getDeviceId(),
                event.getKeyCode(), event.getScanCode(), event.getAction(), event.getRepeatCount(),
                event.getDownTime(), SettingsKey.focusGeneration(), canOpen, event.isCanceled());
        if (result == HaierYunOs.SourcePress.Result.OPEN && desktop != null) {
            SystemSettings.trySystemActivity(desktop, page, desktop::startExternalActivity);
        }
        return result != HaierYunOs.SourcePress.Result.PASS;
    }

    void openRemoteSettings(boolean quickPanel) {
        if (quickPanel) QuickSettingsGlass.open(this);
        else openSystemSettings(Settings.ACTION_SETTINGS);
    }

    /** Delivers a key that arrived elsewhere, including the arrow-key focus move the input pipeline adds. */
    private void replayKey(KeyEvent key) {
        if (dispatchKeyEvent(key) || key.getAction() != KeyEvent.ACTION_DOWN) return;
        int direction;
        switch (key.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_UP: direction = View.FOCUS_UP; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: direction = View.FOCUS_DOWN; break;
            case KeyEvent.KEYCODE_DPAD_LEFT: direction = View.FOCUS_LEFT; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: direction = View.FOCUS_RIGHT; break;
            default: return;
        }
        View focused = getCurrentFocus();
        View next = focused == null ? null : focused.focusSearch(direction);
        if (next != null) next.requestFocus(direction);
    }

    // ---- reorder ---------------------------------------------------------------------------------

    /** Blue the glass turns while reorder mode is on. */
    private static final int REORDER_ACCENT = 0xFF6EC1FF;

    /**
     * Reorder mode (top-bar button). While it is on, every key comes here first:
     * - nothing carried: arrows move focus as usual; OK on a tile picks it up instead of opening the app;
     *   Back ends the mode and saves the order.
     * - a tile carried: arrows move it; Back (or OK) puts it down and the mode stays on for the next one.
     * Other keys (volume, Home) pass through; leaving the launcher ends the mode and saves.
     */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (waitingForUnlock) return super.dispatchKeyEvent(event);
        if (settingsKey != null && settingsKey.matches(event)) {
            restartIdleScreensaver();
            return handleSettingsKey(event) || super.dispatchKeyEvent(event);
        }
        if (inWallpaperMode) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) closeWallpaperMode();
            return true;
        }
        restartIdleScreensaver();
        if (HaierYunOs.sourceButton(event.getKeyCode(), event.getScanCode()) && HaierYunOs.matches(this)) {
            if (homeKeyMappingRevision != RemoteKeyMappings.revision(this)) loadHomeKeyMappings(Config.load(this));
            int scan = event.getScanCode(), key = event.getKeyCode();
            return RemoteKeys.handle(this, event, homeAppScancodes.get(scan), homeHoldAppScancodes.get(scan))
                    || RemoteKeys.handle(this, event, homeAppKeys.get(key), homeHoldAppKeys.get(key))
                    || handleHaierSourceButton(event) || super.dispatchKeyEvent(event);
        }
        if (homeContentReturnKey == event.getKeyCode()) {
            if (event.getAction() == KeyEvent.ACTION_UP) homeContentReturnKey = -1;
            return true;
        }
        if (!reordering && homeContent != null && homeContent.inContent()
                && (event.getKeyCode() == KeyEvent.KEYCODE_BACK || event.getKeyCode() == KeyEvent.KEYCODE_ESCAPE
                    || event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN && !homeContent.canMoveDown())) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                homeContentReturnKey = event.getKeyCode(); homeContent.back();
            }
            return true;
        }
        // Retained content stays on screen after Up to the top bar. Down from there enters it when it has cards to
        // focus (back to the one that went up, else the one below the button); display-only content is skipped and
        // focus goes back to its source icon.
        if (!reordering && homeContent != null && event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN
                && homeContent.sourceKey() != null && homeContent.hasContentPixels() && inTopBar(getCurrentFocus())) {
            if (homeContent.canEnterFromTop()) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) homeContent.enterFromTop(getCurrentFocus());
                return true;
            }
            int at = adapter.positionOf(homeContent.sourceKey());
            if (at >= 0) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) focusTile(at);
                return true;
            }
        }
        // Vendor keys (TCL Netflix button, 4062) never reach the key services, only the focused window.
        if (event.getKeyCode() >= 1000 && RemoteKeys.handle(this, event, homeAppKeys.get(event.getKeyCode()), null)) return true;
        if (tileMenuEnabled && !reordering && appLibrary == null && openPopup == null && cardPrompt == null
                && event.getKeyCode() == KeyEvent.KEYCODE_MENU) {
            int position = focusedTilePosition();
            String focusedKey = adapter.keyAt(position);
            if (position >= 0 && position < adapter.appCount()
                    && (!getPackageName().equals(adapter.packageAt(position))
                    || DesktopExtras.folder(focusedKey) || SystemFolder.is(this, focusedKey))) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                    onTileLongPress(position, getCurrentFocus());
                }
                return true;
            }
        }
        if (!reordering) return super.dispatchKeyEvent(event);
        if (dockEditing) return dispatchDockEdit(event);
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        int code = event.getKeyCode();
        boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
        boolean back = code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE;
        if (movingKey != null) {
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    if (down) moveBy(code);
                    return true;
                default:
                    if (ok || back) {
                        if (!down) drop();
                        return true;
                    }
                    return super.dispatchKeyEvent(event);
            }
        }
        if (back) {
            if (!down) endReorder();
            return true;
        }
        int pos = focusedTilePosition();
        if (ok && grid.hasFocus()) {
            // RecyclerView can briefly report NO_POSITION during a move or rebind. Still consume
            // OK on the grid: falling through would let the focused card open its app in reorder mode.
            if (!down && pos >= 0) pickUp(pos);
            return true;
        }
        return super.dispatchKeyEvent(event);   // arrows navigate; OK on a top-bar pill works as usual
    }

    /** Adapter position of the focused tile, or -1 when focus is not on a tile. */
    private int focusedTilePosition() {
        View f = getCurrentFocus();
        if (f == null || f.getId() != R.id.card || !(f.getParent() instanceof View)) return -1;
        return grid.getChildAdapterPosition((View) f.getParent());
    }

    /** The reorder button: turns the mode on (focus goes back to the last tile), or off again. */
    private void toggleReorder() {
        if (reordering) {
            endReorder();
            return;
        }
        if (!beginReorder()) return;
        focusTile(Math.max(0, Math.min(lastFocused, adapter.movableCount() - 1)));
        Toast.makeText(this, R.string.reorder_hint, Toast.LENGTH_LONG).show();
    }

    /** The start shared by reorder and edit-dock mode. False when there is nothing to move. */
    private boolean beginReorder() {
        if (adapter.movableCount() < 2) return false;
        // Before the reload below: once it has dropped the empty slots, the dock row also shows grid apps.
        dockInSession = new HashSet<>();
        dockedAtStart = adapter.dockFilled();
        for (int i = 0; i < Math.min(dockedAtStart, adapter.movableCount()); i++) dockInSession.add(adapter.keyAt(i));
        adapter.setReordering(true);
        if (adapter.hasEmptySlots()) reloadTiles();   // every position must hold a tile that can move
        reordering = true;
        showEditChrome(true);
        DesktopStore.editing(true);
        orderAtStart = adapter.movableKeys();
        glass.setAccent(REORDER_ACCENT);
        btnReorder.setActivated(true);
        return true;
    }

    /** Edit dock (Settings menu): focus goes to the first dock place, which OK then chooses. */
    private void startDockEdit() {
        if (reordering) endReorder();
        if (!beginReorder()) return;
        dockEditing = true;
        dockEditSlot = -1;
        focusTile(0);
        Toast.makeText(this, R.string.dock_edit_hint, Toast.LENGTH_LONG).show();
    }

    /**
     * Keys in edit-dock mode. First OK on a dock tile chooses that place (the other dock tiles dim) and focus moves
     * to the grid; then OK on any tile swaps that app into the place, saves the order and ends the mode. Back goes
     * one step back: from choosing the app to choosing the place, and from there out of the mode.
     */
    private boolean dispatchDockEdit(KeyEvent event) {
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        int code = event.getKeyCode();
        boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
        boolean back = code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE;
        if (back) {
            if (!down) {
                if (dockEditAppKey != null) {
                    endReorder();   // "Add to dock" cancelled before a place was chosen
                } else if (dockEditSlot >= 0) {
                    int slot = dockEditSlot;
                    dockEditSlot = -1;
                    hideDockSizeButton(true);   // it was for the app in that place
                    dimOthers();
                    focusTile(slot);
                } else {
                    endReorder();
                }
            }
            return true;
        }
        int pos = focusedTilePosition();
        if (dockSizeButtonShown() && dispatchDockSizeButton(event, code, ok, pos)) return true;
        if (ok && pos >= 0) {
            if (!down) {
                int n = adapter.movableCount();
                if (dockEditAppKey != null) {
                    if (pos < Math.min(COLUMNS, n)) {
                        int from = adapter.positionOf(dockEditAppKey);
                        if (from >= 0) swapIntoDock(pos, from);
                        else endReorder();
                    }
                } else if (dockEditSlot < 0) {
                    if (pos < Math.min(COLUMNS, n)) {
                        dockEditSlot = pos;
                        dimOthers();
                        focusTile(Math.min(COLUMNS, n - 1));
                        Toast.makeText(this, R.string.dock_edit_pick_app, Toast.LENGTH_LONG).show();
                    }
                } else if (pos < n) {
                    swapIntoDock(dockEditSlot, pos);
                }
            }
            return true;   // never opens the app while editing
        }
        return super.dispatchKeyEvent(event);   // arrows navigate as usual
    }

    /**
     * Edit-dock mode for an app that is on Home below the dock (tile menu "Add to dock", or a tile that has just come
     * out of a folder or been set up in Gen Extensions): the app is chosen, so focus goes to the dock for the place.
     * A round + beside the dock also adds a place at its end for the app, which changes Apps per row; at the widest
     * row only a place can be replaced.
     */
    private void startDockEditFor(String key) {
        if (reordering) endReorder();
        if (!beginReorder()) return;
        dockEditing = true;
        if (adapter.positionOf(key) < 0) {   // beginReorder can rebuild the tiles
            endReorder();
            return;
        }
        boolean resize = canGrowDock();
        dockEditAppKey = key;
        focusTile(0);
        if (resize) showDockSizeButton(key);
        Toast.makeText(this, resize ? R.string.dock_edit_pick_place_or_grow : R.string.dock_edit_pick_place,
                Toast.LENGTH_LONG).show();
    }

    /**
     * Tile menu, "Replace with another app" on a dock tile: a picker over every launchable app, on Home or not.
     * It used to pick among the Home tiles only, so an app inside a folder or taken off Home could not be chosen.
     */
    private void pickDockReplacement(String slotKey) {
        if (appLibrary != null) appLibrary.close();
        if (openPopup != null) openPopup.dismiss();
        libraryFromVpnPill = false;
        appLibrary = AppLibraryDialog.picker(this, animations, reducedMotion, adapter::containsPackage,
                adapter.packageAt(adapter.positionOf(slotKey)),
                app -> replaceInDock(slotKey, app.activityInfo.packageName), () -> {
                    appLibrary = null;
                    restoreFocus();
                });
        appLibrary.show();
    }

    /** The picker's choice goes into the dock place: at once when it is a Home tile, else once it has come onto Home. */
    private void replaceInDock(String slotKey, String pkg) {
        Intent intent = getIntent();
        intent.putExtra(EXTRA_REPLACE_SLOT, slotKey).putExtra(EXTRA_REPLACE_PACKAGE, pkg)
                .putExtra(EXTRA_REPLACE_AT, SystemClock.elapsedRealtime());
        intent.removeExtra(EXTRA_REPLACE_UNFOLDED);
        intent.removeExtra(EXTRA_REPLACE_PLACE);
        // No tile yet: its place is noted now, since the new tile may land before the one it replaces.
        if (adapter.tilePosition(pkg) < 0) intent.putExtra(EXTRA_REPLACE_PLACE, adapter.movableKeys().indexOf(slotKey));
        if (adapter.tilePosition(pkg) < 0 && adapter.folderAppKey(pkg) == null) {
            // Taken off Home in the tile menu, or kept off it by the theme: it becomes a tile again first.
            if (!LibraryApps.save(this, pkg, true)) {
                clearDockReplacement();
                Toast.makeText(this, R.string.library_save_failed, Toast.LENGTH_LONG).show();
                return;
            }
            reloadApps(false);
            return;
        }
        grid.post(this::finishDockReplacement);
    }

    private void clearDockReplacement() {
        Intent intent = getIntent();
        for (String extra : new String[]{EXTRA_REPLACE_SLOT, EXTRA_REPLACE_PACKAGE, EXTRA_REPLACE_AT, EXTRA_REPLACE_UNFOLDED,
                EXTRA_REPLACE_PLACE})
            intent.removeExtra(extra);
    }

    /**
     * Puts the app chosen in the picker into its dock place, saving the order as the dock edit does. Runs whenever
     * Home has (re)built its tiles and has focus: an app that was in a folder is taken out here, and the Home rebuilt
     * with it as a tile comes back. A Home tile swaps places with the app the place held; for an app that had no
     * tile, that app goes to the end of Home (DockSlots.replaced).
     */
    private void finishDockReplacement() {
        Intent intent = getIntent();
        if (homeRebuildPending || settingsTilesPending || !tilesReady || !hasWindowFocus() || isFinishing() || reordering
                || appLibrary != null || intent == null || !intent.hasExtra(EXTRA_REPLACE_PACKAGE)) return;
        String pkg = intent.getStringExtra(EXTRA_REPLACE_PACKAGE), slotKey = intent.getStringExtra(EXTRA_REPLACE_SLOT);
        boolean stale = SystemClock.elapsedRealtime() - intent.getLongExtra(EXTRA_REPLACE_AT, 0) > FOCUS_TILE_TIMEOUT_MS;
        // An app that had no tile when it was chosen: the place noted then; -1 for one that was a Home tile.
        int noted = intent.getIntExtra(EXTRA_REPLACE_PLACE, -1);
        int slot = adapter.positionOf(slotKey);
        boolean valid = !stale && dockRow && slot >= 0 && (noted >= 0 ? noted : slot) < COLUMNS;
        if (valid && adapter.tilePosition(pkg) < 0) {
            // In a folder, which is also where a system app lands when it is added back to Home.
            String inFolder = adapter.folderAppKey(pkg);
            if (inFolder != null && !intent.getBooleanExtra(EXTRA_REPLACE_UNFOLDED, false)) {
                intent.putExtra(EXTRA_REPLACE_UNFOLDED, true);
                boolean system = SystemFolder.systemApp(this, inFolder);
                if (!changeSystemFolder((choices, state) -> {
                    SystemFolder.leaveFolders(state, inFolder);
                    if (system) choices.showOnHome(inFolder);
                })) clearDockReplacement();
            }
            return;   // the tiles are still loading, or Home is rebuilding with the change
        }
        boolean missing = adapter.tilePosition(pkg) < 0;
        clearDockReplacement();
        if (!valid) {
            if (missing) Toast.makeText(this, R.string.library_save_failed, Toast.LENGTH_LONG).show();
            return;
        }
        if (!beginReorder()) return;
        int place = adapter.positionOf(slotKey), from = adapter.tilePosition(pkg);   // beginReorder can rebuild the tiles
        if (place < 0 || from < 0) {
            endReorder();
            return;
        }
        if (noted < 0) {
            swapIntoDock(place, from);
            return;
        }
        List<String> keys = adapter.movableKeys();
        String chosen = adapter.keyAt(from), folder = SystemFolder.key(this);
        List<String> order = DockSlots.replaced(keys, slotKey, chosen, noted,
                !keys.isEmpty() && keys.get(keys.size() - 1).equals(folder) ? folder : null);
        if (order == null) {
            endReorder();
            return;
        }
        keepScroll(() -> {
            for (int i = 0; i < order.size(); i++) adapter.move(adapter.positionOf(order.get(i)), i);
        });
        dockInSession.add(chosen);
        if (order.indexOf(slotKey) >= COLUMNS) dockInSession.remove(slotKey);
        endReorder();
        refocusAfterLayout(noted);
    }

    /** Whether the dock can grow by a place: Apps per row stays within Launcher settings' choices. */
    private boolean canGrowDock() {
        return dockRow && !singleRow && COLUMNS < Config.MAX_COLUMNS;
    }

    /**
     * The grow button: the dock's tiles and band shrink (animated) towards the dock's start, and a round + as tall as
     * the band takes the room freed after it, a separate button beside the dock.
     */
    private void showDockSizeButton(String key) {
        hideDockSizeButton(false);
        ImageView button = new ImageView(this);
        button.setImageResource(R.drawable.ic_dock_plus);
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        button.setBackground(dockDecoration != null ? dockDecoration.slotBackground()
                : DockDecoration.plainSlotBackground(density));
        button.setColorFilter(0xFFFFFFFF);
        button.setOnFocusChangeListener((v, focused) -> button.setColorFilter(focused ? 0xFF111111 : 0xFFFFFFFF));
        button.setContentDescription(getString(R.string.dock_grow));
        button.setFocusable(true);
        button.setClickable(true);
        button.setOnClickListener(v -> growDock());
        button.setVisibility(View.INVISIBLE);
        root.addView(button, new FrameLayout.LayoutParams(1, 1));
        dockSizeButton = button;
        dockSizeKey = key;
        startDockListening();
        animateDockCompress(1f, null);
    }

    private void startDockListening() {
        if (dockListening) return;
        dockListening = true;
        grid.addOnScrollListener(dockSizeScroll);
        root.getViewTreeObserver().addOnGlobalLayoutListener(dockSizeLayout);
    }

    private void stopDockListening() {
        if (!dockListening) return;
        dockListening = false;
        grid.removeOnScrollListener(dockSizeScroll);
        root.getViewTreeObserver().removeOnGlobalLayoutListener(dockSizeLayout);
    }

    private void dockLayoutChanged() {
        applyDockCompress();
        placeDockSizeButton();
    }

    /** Animates the dock's shrink to target (1 shrunk, 0 its own size), then runs done. */
    private void animateDockCompress(float target, Runnable done) {
        if (dockCompressAnim != null) dockCompressAnim.cancel();
        dockCompressAnim = null;
        if (!animations || reducedMotion || dockCompress == target) {
            dockCompress = target;
            dockLayoutChanged();
            if (done != null) done.run();
            return;
        }
        ValueAnimator anim = ValueAnimator.ofFloat(dockCompress, target);
        anim.setDuration(260);
        anim.setInterpolator(new android.view.animation.DecelerateInterpolator());
        anim.addUpdateListener(a -> {
            dockCompress = (float) a.getAnimatedValue();
            dockLayoutChanged();
        });
        anim.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(Animator animation) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (dockCompressAnim == animation) dockCompressAnim = null;
                if (!cancelled && done != null) done.run();
            }
        });
        dockCompressAnim = anim;
        anim.start();
    }

    /**
     * The dock's scale when fully shrunk: the band at that scale, a gap and a round button as tall as the band
     * together take the band's own width.
     */
    private static float dockShrunkScale(RectF band) {
        return band.width() / (band.width() + (1f + DOCK_BUTTON_GAP) * band.height());
    }

    /**
     * Shrinks the band (DockDecoration) and each dock tile around the band's start edge and middle; resets every other
     * tile (they are recycled). The glass follows a focused dock tile.
     */
    private void applyDockCompress() {
        boolean band = dockCompress > 0 && dockDecoration != null && dockDecoration.naturalBand(grid, dockBand);
        dockScale = band ? 1f + (dockShrunkScale(dockBand) - 1f) * dockCompress : 1f;
        if (dockDecoration != null) {
            dockDecoration.setCompress(dockScale, rtlAppGrid);
            grid.invalidate();
        }
        for (int i = 0; i < grid.getChildCount(); i++) applyDockCompress(grid.getChildAt(i));
        View focused = getCurrentFocus();
        int pos = focusedTilePosition();
        if (focused != null && pos >= 0 && pos < COLUMNS && dockScale != 1f) placeGlass(pos, focused);
    }

    private void applyDockCompress(View child) {
        int pos = grid.getChildAdapterPosition(child);
        boolean dock = dockScale != 1f && pos >= 0 && pos < Math.min(COLUMNS, adapter.movableCount());
        float scale = dock ? dockScale : 1f;
        if (dock) {
            // Scaled about the band's start edge and middle, the tiles keep their places inside the shrunk band.
            float anchorX = rtlAppGrid ? dockBand.right : dockBand.left;
            child.setPivotX(anchorX - child.getLeft() - child.getTranslationX());
            child.setPivotY(dockBand.centerY() - child.getTop() - child.getTranslationY());
        }
        if (child.getScaleX() != scale) {
            child.setScaleX(scale);
            child.setScaleY(scale);
        }
    }

    /** The round button, as tall as the fully shrunk band, a gap after its end and level with its middle. */
    private void placeDockSizeButton() {
        View button = dockSizeButton;
        if (button == null) return;
        if (dockDecoration == null || !dockDecoration.naturalBand(grid, dockBand)) {
            // Not laid out yet, or the dock scrolled out of view: hidden (and out of reach) until it is back.
            if (button.isFocused()) focusTile(Math.max(0, Math.min(COLUMNS, adapter.movableCount()) - 1));
            button.setVisibility(View.INVISIBLE);
            return;
        }
        float shrunk = dockShrunkScale(dockBand);
        float size = dockBand.height() * shrunk;
        int px = Math.round(size);
        ViewGroup.LayoutParams lp = button.getLayoutParams();
        if (lp.width != px) {
            lp.width = px;
            lp.height = px;
            button.setLayoutParams(lp);
            int inset = Math.round(px * 0.3f);
            button.setPadding(inset, inset, inset, inset);
        }
        Rect offset = new Rect(0, 0, grid.getWidth(), grid.getHeight());
        root.offsetDescendantRectToMyCoords(grid, offset);
        float gap = DOCK_BUTTON_GAP * size;
        float bandEnd = rtlAppGrid ? dockBand.right - dockBand.width() * shrunk : dockBand.left + dockBand.width() * shrunk;
        float centerX = offset.left + (rtlAppGrid ? bandEnd - gap - size / 2f : bandEnd + gap + size / 2f);
        float centerY = offset.top + dockBand.centerY();
        button.setX(centerX - size / 2f);
        button.setY(centerY - size / 2f);
        button.setAlpha(dockCompress);
        float grow = 0.6f + 0.4f * dockCompress;
        button.setScaleX(grow);
        button.setScaleY(grow);
        button.setVisibility(centerY - size / 2f < 0 ? View.INVISIBLE : View.VISIBLE);
    }

    /** Takes the button away; shrunk dock tiles go back to their size (animated when animate). */
    private void hideDockSizeButton(boolean animate) {
        if (dockSizeButton != null) {
            // Focus on the button would fall to the top bar once it is gone: back to the dock's last tile.
            if (dockSizeButton.hasFocus()) focusTile(Math.max(0, Math.min(COLUMNS, adapter.movableCount()) - 1));
            root.removeView(dockSizeButton);
        }
        dockSizeButton = null;
        dockSizeKey = null;
        if (dockCompress > 0 || dockCompressAnim != null) {
            Runnable restored = () -> {
                stopDockListening();
                applyDockCompress();
                View focused = getCurrentFocus();
                int pos = focusedTilePosition();
                if (focused != null && pos >= 0) placeGlass(pos, focused);
            };
            if (animate) {
                startDockListening();
                animateDockCompress(0f, restored);
            } else {
                if (dockCompressAnim != null) dockCompressAnim.cancel();
                dockCompressAnim = null;
                dockCompress = 0f;
                restored.run();
            }
        } else {
            stopDockListening();
        }
    }

    private boolean dockSizeButtonShown() {
        return dockSizeButton != null && dockSizeButton.getVisibility() == View.VISIBLE;
    }

    /**
     * The +: puts the app right after the dock apps and makes the dock one place wider, so it is the dock's last app.
     * The dock is as wide as a grid row, so this is Launcher settings' Apps per row, saved there; Home rebuilds.
     */
    private void growDock() {
        String key = dockSizeKey;
        if (!reordering || key == null || !canGrowDock()) {
            endReorder();
            return;
        }
        List<String> keys = adapter.movableKeys();   // reorder mode: no empty dock slots among them
        int at = keys.indexOf(key);
        // fill_dock false keeps the dock apps the owner placed (dockedAtStart); else the dock is the first row.
        int dockEnd = Math.min(fillDockLeavesSlots ? dockedAtStart : COLUMNS, keys.size());
        if (at < dockEnd) {   // gone, or already in the dock
            endReorder();
            return;
        }
        keys.remove(at);
        keys.add(dockEnd, key);
        int columns = COLUMNS + 1;
        int docked = fillDockLeavesSlots ? Math.min(dockEnd + 1, columns) : -1;
        leaveReorderMode(false);   // Home is rebuilt at the new size right away
        dockInSession = null;
        orderAtStart = null;
        if (!Order.save(Order.file(this), new Order(Order.dockKey(dockApps), keys, docked))) {
            Toast.makeText(this, R.string.reorder_not_saved, Toast.LENGTH_SHORT).show();
            if (fillDockLeavesSlots) reloadTiles();
            return;
        }
        SharedPreferences choices = getSharedPreferences(Config.SETTINGS_NAME, MODE_PRIVATE);
        choices.edit().putInt(Config.COLUMNS_KEY, columns)
                .putLong(Config.SETTINGS_REVISION_KEY, choices.getLong(Config.SETTINGS_REVISION_KEY, 0) + 1).apply();
        ProductEvents.send(this, "setting_change", "key", "columns", "value", columns);
        // Focus the app in its new place and say what changed.
        pendingTile(key, false, getString(R.string.dock_grown, columns));
        getIntent().putExtra(EXTRA_FOCUS_REVISION, DesktopStore.revision(this));
        refreshHomeSettings();
        if (!homeRebuildPending) startPendingTileFocus();
    }

    /**
     * The grow button in edit-dock mode: Right (Left with rtl_app_grid) from the last dock tile reaches it;
     * OK on it resizes the dock; Down or towards the dock goes back to the last dock tile.
     */
    private boolean dispatchDockSizeButton(KeyEvent event, int code, boolean ok, int pos) {
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        int lastDock = Math.min(COLUMNS, adapter.movableCount()) - 1;
        int outward = rtlAppGrid ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT;
        int inward = rtlAppGrid ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT;
        if (dockSizeButton.isFocused()) {
            if (ok) {
                if (!down) growDock();
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_DOWN || code == inward) {
                if (down) focusTile(lastDock);
                return true;
            }
            return code == KeyEvent.KEYCODE_DPAD_UP || code == outward;   // nothing further out
        }
        // The button sits after the dock, so the way out of the row from its last tile reaches it.
        if (pos == lastDock && code == outward) {
            if (down) dockSizeButton.requestFocus();
            return true;
        }
        return false;
    }

    /** Puts the app at pos into dock place slot, and the app that was there where the chosen one was; then saves. */
    private void swapIntoDock(int slot, int pos) {
        String slotKey = adapter.keyAt(slot);
        if (pos != slot) {
            keepScroll(() -> {
                adapter.move(pos, slot);
                adapter.move(adapter.positionOf(slotKey), pos);
            });
            dockInSession.add(adapter.keyAt(slot));
            if (pos >= COLUMNS) dockInSession.remove(slotKey);
        }
        // A Gen extension placed from Gen Extensions: say how to reach its content (endReorder forgets the request).
        String coach = adapter.keyAt(slot) != null && adapter.keyAt(slot).equals(extensionCoachKey) ? extensionCoachMessage : null;
        endReorder();
        refocusAfterLayout(slot);
        if (coach != null) Toast.makeText(this, coach, Toast.LENGTH_LONG).show();
    }

    private void pickUp(int pos) {
        if (pos >= adapter.movableCount()) return;   // the "Default home" tile stays put
        movingKey = adapter.keyAt(pos);
        dimOthers();
    }

    /** Puts the carried tile down where it is; the mode stays on. */
    private void drop() {
        movingKey = null;
        dimOthers();
    }

    /** While a tile is carried, every other tile is dimmed so the carried one stands out; otherwise all are full. */
    private void dimOthers() {
        for (int i = 0; i < grid.getChildCount(); i++) {
            View item = grid.getChildAt(i);
            item.setAlpha(tileAlpha(grid.getChildAdapterPosition(item)));
        }
    }

    /** A tile's alpha: dim unless it is the carried one, or, in edit-dock mode, a dock tile other than the chosen place. */
    private float tileAlpha(int pos) {
        if (movingKey != null) {
            return pos != RecyclerView.NO_POSITION && movingKey.equals(adapter.keyAt(pos)) ? 1f : 0.45f;
        }
        if (dockEditSlot >= 0 && pos >= 0 && pos < COLUMNS && pos != dockEditSlot) return 0.45f;
        return 1f;
    }

    /** Ends the mode and saves the order if it changed since the mode started. */
    private void endReorder() {
        if (!reordering) return;
        leaveReorderMode(true);
        List<String> keys = adapter.movableKeys();
        List<String> before = orderAtStart;
        orderAtStart = null;
        // fill_dock false: the dock is what the owner put there, saved with its size, so the empty slots that
        // come back after the mode go after it (#499). With fill_dock true every dock slot holds an app anyway.
        int docked = -1;
        if (fillDockLeavesSlots) {
            docked = DockSlots.dockCount(keys, COLUMNS, dockInSession);
            keys = DockSlots.dockFirst(keys, COLUMNS, dockInSession);
        }
        dockInSession = null;
        if (!keys.equals(before) || (fillDockLeavesSlots && docked != dockedAtStart)) {
            Order order = new Order(Order.dockKey(dockApps), keys, docked);
            if (Order.save(Order.file(this), order)) {
                adapter.setSavedOrder(Order.ranks(order, dockApps), Order.docked(order, dockApps));
                // The system apps folder keeps a place the owner gave it; left last, it stays last after new apps too.
                int folderAt = keys.indexOf(SystemFolder.key(this));
                boolean placed = folderAt >= 0 && folderAt != keys.size() - 1;
                if (folderAt >= 0 && placed != adapter.systemFolderChoices().placed)
                    DesktopStore.systemFolder(this, false, (choices, state) -> choices.placed = placed);
            } else {
                Toast.makeText(this, R.string.reorder_not_saved, Toast.LENGTH_SHORT).show();
            }
        }
        if (fillDockLeavesSlots) reloadTiles();   // the empty dock slots left out while reordering come back
        else recordFirstRow();
        extensionCoachKey = null;
        extensionCoachMessage = null;
    }

    /** Turns reorder and edit-dock mode off without saving anything; animateDock lets shrunk dock tiles grow back. */
    private void leaveReorderMode(boolean animateDock) {
        dockEditing = false;
        dockEditSlot = -1;
        dockEditAppKey = null;
        hideDockSizeButton(animateDock);
        drop();
        reordering = false;
        showEditChrome(false);
        DesktopStore.editing(false);
        adapter.setReordering(false);
        glass.setAccent(festive ? festival.accentColor() : 0);
        btnReorder.setActivated(false);
    }

    /** The views that hide in edit mode, besides the clock block: the top-right controls, the brand and the stats line. */
    private View[] editChrome() {
        return new View[]{findViewById(R.id.topButtons), greeting, stats};
    }

    /**
     * Edit mode (reorder or edit dock) says so where the clock is, and hides the clock and the top-right controls: the
     * keys move tiles then, so Home should not look as usual. Leaving the mode puts them back as they were.
     */
    private void showEditChrome(boolean on) {
        if (on == editChromeShown) return;
        editChromeShown = on;
        View[] chrome = editChrome();
        if (on) {
            for (int i = 0; i < chrome.length; i++) {
                editChromeVisibility[i] = chrome[i].getVisibility();
                if (editChromeVisibility[i] == View.VISIBLE) chrome[i].setVisibility(View.INVISIBLE);
            }
            clockBlock.setVisibility(View.INVISIBLE);
            if (editModeLabel == null) editModeLabel = createEditModeLabel();
            editModeLabel.setVisibility(View.VISIBLE);
        } else {
            for (int i = 0; i < chrome.length; i++) {
                if (editChromeVisibility[i] == View.VISIBLE && chrome[i].getVisibility() == View.INVISIBLE)
                    chrome[i].setVisibility(View.VISIBLE);
            }
            if (statsThread != null) stats.setVisibility(View.VISIBLE);   // started while the mode was on
            if (editModeLabel != null) editModeLabel.setVisibility(View.GONE);
            updateClockVisibility();
        }
    }

    /** "Edit mode" with a pencil in the reorder accent, in the header where the clock is, level with its row. */
    private TextView createEditModeLabel() {
        TextView label = new TextView(this);
        label.setText(R.string.edit_mode);
        label.setTextColor(Color.WHITE);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34);
        label.setTypeface(UiFont.get(this, R.string.font_medium));
        label.setIncludeFontPadding(false);
        label.setSingleLine(true);
        label.setGravity(Gravity.CENTER_VERTICAL);
        Drawable pencil = CompatApi.drawable(this, R.drawable.ic_folder_rename);
        if (pencil != null) {
            pencil = pencil.mutate();
            int size = Math.round(30 * density);
            pencil.setBounds(0, 0, size, size);
            pencil.setColorFilter(new PorterDuffColorFilter(REORDER_ACCENT, PorterDuff.Mode.SRC_IN));
            label.setCompoundDrawables(pencil, null, null, null);
            label.setCompoundDrawablePadding(Math.round(14 * density));
        }
        label.setFocusable(false);
        label.setVisibility(View.GONE);
        RelativeLayout header = (RelativeLayout) clockBlock.getParent();
        RelativeLayout.LayoutParams params = new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.addRule(RelativeLayout.ALIGN_START, R.id.leftBlock);
        params.addRule(RelativeLayout.ALIGN_TOP, R.id.leftBlock);
        params.addRule(RelativeLayout.ALIGN_BOTTOM, R.id.leftBlock);
        header.addView(label, params);
        return label;
    }

    /**
     * Moves the carried tile one step. Left and Right wrap across rows, like a list; Up and Down move a whole row,
     * and Down into a short last row lands on its last tile. Nothing moves past either end or up into the top bar.
     */
    private void moveBy(int keyCode) {
        int from = adapter.positionOf(movingKey);
        int n = adapter.movableCount();
        if (from < 0 || from >= n) {
            drop();
            return;
        }
        // A single row has no rows to move between: Up and Down leave the carried tile where it is.
        if (singleRow && (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN)) return;
        int to;
        // rtl_app_grid (Hebrew) mirrors the grid: position 0 is on the right, so Left moves towards the end.
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) to = rtlAppGrid ? from + 1 : from - 1;
        else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) to = rtlAppGrid ? from - 1 : from + 1;
        else if (keyCode == KeyEvent.KEYCODE_DPAD_UP) to = from - COLUMNS;
        else if (from + COLUMNS < n) to = from + COLUMNS;
        else to = from / COLUMNS < (n - 1) / COLUMNS ? n - 1 : from;
        if (to < 0 || to >= n || to == from) return;
        keepScroll(() -> adapter.move(from, to));
        // The owner carries this tile: where it lands decides whether it is in the dock, not dock_apps (#499).
        if (to < COLUMNS) dockInSession.add(movingKey);
        else dockInSession.remove(movingKey);
        refocusAfterLayout(to);
    }

    /**
     * Applies an adapter change without the grid jumping. After a move the layout manager anchors on the focused
     * tile, keeping it at its old place on screen and shifting every other row; pinning the first visible row at its
     * current offset as the next layout's anchor keeps the scroll where it was. onTileFocused still scrolls
     * afterwards if the moved tile itself ends up off screen.
     */
    private void keepScroll(Runnable change) {
        GridLayoutManager lm = (GridLayoutManager) grid.getLayoutManager();
        int first = lm.findFirstVisibleItemPosition();
        View firstView = first != RecyclerView.NO_POSITION ? lm.findViewByPosition(first) : null;
        // single_row scrolls sideways, so its first visible tile is pinned by its left edge instead; mirrored by
        // rtl_app_grid, the row is laid out from the right, and the offset counts from the right edge.
        int offset = firstView == null ? 0
                : singleRow && rtlAppGrid ? grid.getWidth() - grid.getPaddingRight() - lm.getDecoratedRight(firstView)
                : singleRow ? lm.getDecoratedLeft(firstView) - grid.getPaddingLeft()
                : lm.getDecoratedTop(firstView) - grid.getPaddingTop();
        change.run();
        if (firstView != null) lm.scrollToPositionWithOffset(first, offset);
    }

    /**
     * Once the grid has applied the change, put the glass (and focus, if the move dropped it) on the tile at pos.
     * The grid has a fixed size, so it applies adapter changes on the next animation frame rather than in a layout
     * pass; until then it cannot find the tile by position. Wait frame by frame (at most 10) for that. No focus
     * change fires for a moved tile, so focusTile's already-focused path calls onTileFocused itself.
     */
    private void refocusAfterLayout(int pos) {
        grid.postOnAnimation(new Runnable() {
            int frames;

            @Override
            public void run() {
                if ((grid.hasPendingAdapterUpdates() || grid.isLayoutRequested()) && ++frames < 10) {
                    grid.postOnAnimation(this);
                    return;
                }
                focusTile(pos);
                dimOthers();   // views that came into view or were rebound during the move
            }
        });
    }

    @Override
    public void onBackPressed() {
        if (waitingForUnlock) return;   // Home has nowhere to go back to
        if (inWallpaperMode) { closeWallpaperMode(); return; }
        if (homeContent != null && homeContent.back()) return;
        // Back from later rows returns to the first row; Back on the first screen starts the chosen screensaver
        // (the aerial videos or the flip clock), or shows the wallpaper when that is the screensaver or it is off.
        GridLayoutManager layout = (GridLayoutManager) grid.getLayoutManager();
        int focused = focusedTilePosition();
        if (!reordering && appLibrary == null && layout != null && adapter.appCount() > 0
                && !singleRow && (focused >= COLUMNS || (focused < 0 && grid.hasFocus()))) {
            cancelPendingFocusScroll();
            layout.scrollToPositionWithOffset(0, 0);
            lastFocused = 0;
            lastFocusedKey = adapter.getItemCount() > 0 ? adapter.keyAt(0) : null;
            grid.post(() -> {
                focusTile(0);
                updateWallpaperScrollState();
            });
            return;
        }
        startScreensaver("back", screensaverMinutes > 0 ? screensaverStyle : ScreensaverIdle.STYLE_WALLPAPER);
    }

    private void startScreensaver(String trigger, String style) {
        ProductEvents.send(this, "screensaver_start", "trigger", trigger, "style", style);
        // "Current wallpaper": Home itself steps back to the full-screen wallpaper until a key is pressed.
        if (ScreensaverIdle.STYLE_WALLPAPER.equals(style)) openWallpaperMode();
        else openScreensaver(ScreensaverIdle.STYLE_FLIP_CLOCK.equals(style));
    }

    private void openWallpaperMode() {
        if (!headerResumed || !hasWindowFocus() || inWallpaperMode || reordering
                || appLibrary != null || (openPopup != null && openPopup.isShowing())
                || (cardPrompt != null && cardPrompt.isShowing())) return;
        inWallpaperMode = true;
        root.removeCallbacks(showIdleScreensaver);
        screensaverIdle.pause();
        focusBeforeWallpaperMode = getCurrentFocus();
        // Save the final Home pose even if the viewer was opened mid-pulse or mid-fade.
        settleHomeFocusMotion();
        rememberWallpaperModeView(findViewById(R.id.sky));
        rememberWallpaperModeView(heroArt);
        rememberWallpaperModeView(ambient);
        rememberWallpaperModeView(findViewById(R.id.racePanel));
        rememberWallpaperModeView(findViewById(R.id.heroScrim));
        rememberWallpaperModeView(hero);
        rememberWallpaperModeView((View) grid.getParent().getParent());
        rememberWallpaperModeView(glass);
        wallpaperModeClock = new TextClock(this);
        wallpaperModeClock.setFormat12Hour("h:mm");
        wallpaperModeClock.setFormat24Hour(getString(R.string.clock_24_hour));
        wallpaperModeClock.setTextColor(Color.WHITE);
        wallpaperModeClock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        wallpaperModeClock.setShadowLayer(3 * density, 0, density, 0x99000000);
        wallpaperModeClock.setFocusable(false);
        wallpaperModeClock.setAlpha(0f);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        params.topMargin = Math.round(48 * density);
        params.leftMargin = Math.round(68 * density);
        root.addView(wallpaperModeClock, params);
        animateWallpaperModeTo(1f);
    }

    private void rememberWallpaperModeView(View view) {
        if (view == null || wallpaperModeVisibilities.containsKey(view)) return;
        view.animate().cancel();
        wallpaperModeVisibilities.put(view, view.getVisibility());
        wallpaperModeAlphas.put(view, view.getAlpha());
        wallpaperModeTranslations.put(view, view.getTranslationY());
    }

    private void closeWallpaperMode() {
        if (!inWallpaperMode || wallpaperModeExiting) return;
        wallpaperModeExiting = true;
        animateWallpaperModeTo(0f);
    }

    private void animateWallpaperModeTo(float target) {
        if (wallpaperModeTransition != null) {
            ValueAnimator previous = wallpaperModeTransition;
            wallpaperModeTransition = null;
            previous.cancel();
        }
        if (!animations || reducedMotion || !CompatApi.animatorsEnabled()) {
            setWallpaperModeProgress(target);
            if (target == 0f) finishWallpaperMode();
            return;
        }
        ValueAnimator animation = ValueAnimator.ofFloat(wallpaperModeProgress, target);
        wallpaperModeTransition = animation;
        animation.setDuration(Math.max(1, Math.round((target == 1f ? 520 : 480)
                * Math.abs(target - wallpaperModeProgress))));
        animation.setInterpolator(new AccelerateDecelerateInterpolator());
        animation.addUpdateListener(value -> setWallpaperModeProgress((float) value.getAnimatedValue()));
        animation.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator ended) {
                if (wallpaperModeTransition != ended) return;
                wallpaperModeTransition = null;
                setWallpaperModeProgress(target);
                if (target == 0f) finishWallpaperMode();
            }
        });
        animation.start();
    }

    private void setWallpaperModeProgress(float progress) {
        wallpaperModeProgress = progress;
        float uiProgress = Math.min(1f, progress / 0.82f);
        float clockProgress = Math.max(0f, Math.min(1f, (progress - 0.22f) / 0.78f));
        for (Map.Entry<View, Integer> entry : wallpaperModeVisibilities.entrySet()) {
            if (entry.getValue() != View.VISIBLE) continue;
            View view = entry.getKey();
            view.setVisibility(progress >= 1f ? View.INVISIBLE : View.VISIBLE);
            view.setAlpha(wallpaperModeAlphas.get(view) * (1f - uiProgress));
            view.setTranslationY(wallpaperModeTranslations.get(view) - 12 * density * uiProgress);
        }
        if (wallpaperModeClock != null) {
            wallpaperModeClock.setAlpha(clockProgress);
            wallpaperModeClock.setTranslationY(8 * density * (1f - clockProgress));
        }
    }

    private void finishWallpaperMode() {
        if (wallpaperModeTransition != null) {
            ValueAnimator running = wallpaperModeTransition;
            wallpaperModeTransition = null;
            running.cancel();
        }
        if (wallpaperModeClock != null) root.removeView(wallpaperModeClock);
        wallpaperModeClock = null;
        for (Map.Entry<View, Integer> entry : wallpaperModeVisibilities.entrySet()) {
            View view = entry.getKey();
            view.setVisibility(entry.getValue());
            view.setAlpha(wallpaperModeAlphas.get(view));
            view.setTranslationY(wallpaperModeTranslations.get(view));
        }
        wallpaperModeVisibilities.clear();
        wallpaperModeAlphas.clear();
        wallpaperModeTranslations.clear();
        wallpaperModeProgress = 0f;
        wallpaperModeExiting = false;
        settleHomeFocusMotion();
        inWallpaperMode = false;
        if (focusBeforeWallpaperMode != null) {
            if (CompatApi.isDescendantOf(root, focusBeforeWallpaperMode)) {
                focusBeforeWallpaperMode.requestFocus();
            } else {
                focusTile(lastFocused);
            }
        }
        focusBeforeWallpaperMode = null;
        restartIdleScreensaver();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (waitingForUnlock) return super.dispatchTouchEvent(event);
        if (inWallpaperMode) {
            if (event.getActionMasked() == MotionEvent.ACTION_UP) closeWallpaperMode();
            return true;
        }
        return super.dispatchTouchEvent(event);
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (waitingForUnlock) return super.dispatchGenericMotionEvent(event);
        if (inWallpaperMode) { closeWallpaperMode(); return true; }
        return super.dispatchGenericMotionEvent(event);
    }

    private void openScreensaver(boolean flipClock) {
        if (!headerResumed || !hasWindowFocus() || screensaverOpening || reordering
                || appLibrary != null
                || (openPopup != null && openPopup.isShowing())
                || (cardPrompt != null && cardPrompt.isShowing())) return;
        boolean contentFrame = homeContent != null && homeContent.hasContentPixels();
        if (homeContent != null) homeContent.stop(true);
        screensaverOpening = true;
        root.removeCallbacks(showIdleScreensaver);
        screensaverIdle.pause();
        if (flipClock) {
            // Fades in over Home itself, which stays drawn behind the translucent window: no snapshot needed.
            startActivity(new Intent(this, FlipClockActivity.class));
            ScreensaverActivity.enterTransition(this);
            return;
        }
        if (contentFrame) {
            // PixelCopy can return the previous submitted frame. Never retain extension pixels in the saver.
            AerialScreensaverActivity.setEntryFrame(null);
            startActivity(new Intent(this, AerialScreensaverActivity.class));
            ScreensaverActivity.enterTransition(this);
            return;
        }
        android.graphics.Bitmap frame = android.graphics.Bitmap.createBitmap(
                Math.max(1, root.getWidth()), Math.max(1, root.getHeight()), android.graphics.Bitmap.Config.ARGB_8888);
        if (Build.VERSION.SDK_INT < 26) {
            root.draw(new Canvas(frame));
            AerialScreensaverActivity.setEntryFrame(frame);
            startActivity(new Intent(this, AerialScreensaverActivity.class));
            ScreensaverActivity.enterTransition(this);
            return;
        }
        try {
            android.view.PixelCopy.request(getWindow(), frame, result -> {
                if (!headerResumed || !hasWindowFocus() || isFinishing() || isDestroyed()) {
                    frame.recycle(); screensaverOpening = false; return;
                }
                if (result == android.view.PixelCopy.SUCCESS) AerialScreensaverActivity.setEntryFrame(frame);
                else { frame.recycle(); AerialScreensaverActivity.setEntryFrame(null); }
                startActivity(new Intent(this, AerialScreensaverActivity.class));
                ScreensaverActivity.enterTransition(this);
            }, handler);
        } catch (IllegalArgumentException unavailable) {
            frame.recycle(); screensaverOpening = false; restartIdleScreensaver();
        }
    }

    // ---- glass highlight -------------------------------------------------------------------------

    /** From the VPN pill, OK opens the chosen app. */
    private void openVpnLibrary() {
        if (appLibrary != null) appLibrary.close();
        if (openPopup != null) openPopup.dismiss();
        libraryFromVpnPill = false;
        appLibrary = new AppLibraryDialog(this, animations, reducedMotion, false, true, adapter::containsPackage, () -> reloadApps(false), () -> {
            appLibrary = null;
            boolean fromVpnPill = libraryFromVpnPill;
            libraryFromVpnPill = false;
            // The VPN pill can hide while the library is open (its VPN dropped): then focus goes as from the grid.
            if (fromVpnPill && btnVpn.getVisibility() == View.VISIBLE) {
                (unifiedHeader ? firstTopButton() : btnVpn).requestFocus();
                return;
            }
            restoreFocus();
        });
        appLibrary.show();
    }

    @Override
    public void onTileFocused(int position, View card) {
        // Delayed focus callbacks can fire on a recycled or detached tile; offsetDescendantRectToMyCoords throws then.
        if (adapter == null || position < 0 || position >= adapter.appCount()
                || !CompatApi.isDescendantOf(root, card) || !(card.getParent() instanceof View)) {
            return;
        }
        boolean returningToDock = homeContentPosition >= COLUMNS && position < COLUMNS;
        int contentDirection = homeContentPosition < 0 ? 0 : Integer.compare(position, homeContentPosition) * (rtlAppGrid ? -1 : 1);
        homeContentPosition = position;
        lastFocused = position;
        lastFocusedKey = adapter.keyAt(position);
        // Focus can move before RecyclerView sends a scroll callback, so update both transitions here.
        updateWallpaperScrollState(position);
        // Focus restored before the first layout (cold start): the tile has no size yet, and the glass
        // would be sized to 2*pad. Run again once the tile is laid out.
        if (card.getWidth() == 0) {
            card.post(() -> {
                if (card.isFocused() && card.getWidth() > 0) onTileFocused(position, card);
            });
            return;
        }
        Rect r = placeGlass(position, card);
        float pad = 6f * density;        // matches GlassView's glow inset
        View item = (View) card.getParent();
        // Once focus rests, decode the banners of the rows around it off the UI thread (AppBannerCache.prefetch).
        grid.removeCallbacks(prefetchNearbyArtwork);
        grid.postDelayed(prefetchNearbyArtwork, PREFETCH_ARTWORK_DELAY_MS);

        float contentDockTop = r.top;
        if (dockRow && (singleRow || position < COLUMNS)) {
            // Dock: park it at the bottom of the screen and show the top shelf for this app. In a single row
            // every tile is in the dock's row, which never scrolls vertically.
            int decoratedTop = item.getTop() - (int) (6 * density);
            int offset = decoratedTop - grid.getPaddingTop();
            int dy = singleRow ? 0 : Motion.dockParkingDelta(offset, (int) (8 * density), returningToDock, dockParking);
            // Horizontal focus changes share the active scroll's landing point, even on its last few pixels.
            contentDockTop = dockParking ? lastContentDockTop : r.top - dy;
            lastContentDockTop = contentDockTop;
            if (dy != 0) {
                if (!Motion.animateHome(animations, reducedMotion) || restoringWallpaperLayout || settlingLayout) {
                    grid.scrollBy(0, dy);
                    contentDockTop = lastContentDockTop = dockCardTop(card);
                } else {
                    dockParking = true;
                    grid.smoothScrollBy(0, dy, dockMotion, Motion.dockScrollMs(true));
                }
            }
            // A Gen extension goes straight to its content: showing its name first and then swapping it for
            // the content was jarring. contentEnded restores the name if no content arrives.
            String focusedKey = adapter.keyAt(position);
            if (homeContent != null && homeContent.visible() && focusedKey != null
                    && focusedKey.equals(homeContent.sourceKey())) {
                hideHeroForContent();
            } else if (expectsHomeContent(focusedKey)) hideHero();
            else showHero(position, contentDockTop);
        } else {
            // Below the dock (or in a plain grid) the glow follows the tile without the big name; letting it
            // fade out left the grid on plain black.
            showGlowOnly(position);
            // Scroll just enough so the whole glass (not only the tile) is visible.
            revealRect.set(0, -(int) pad * 2, item.getWidth(), item.getHeight() + (int) pad);
            grid.requestChildRectangleOnScreen(item, revealRect, reducedMotion || settlingLayout);
        }
        if (homeContent != null) {
            if (singleRow || position < COLUMNS) {
                syncHomeContentScroll();
                int top = Math.max(bottomInRoot(clockBlock), bottomInRoot(findViewById(R.id.topButtons)))
                        + (int) (20 * density);
                homeContent.focus(adapter.keyAt(position), contentDirection, top, (int) contentDockTop);
                if (homeContent.visible()) hideHero();
                else if (dockRow && homeContent.sourceKey() == null && !heroShown) showHero(position, contentDockTop);
            }
            // Below the first row the content stays and scrolls with the dock (see the grid scroll listener).
        }
    }

    private float dockCardTop(View card) {
        tileRect.set(0, 0, card.getWidth(), card.getHeight());
        root.offsetDescendantRectToMyCoords(card, tileRect);
        return tileRect.top;
    }

    private void finishDockParking() {
        dockParking = false;
        int position = focusedTilePosition();
        View card = getCurrentFocus();
        if (position < 0 || position >= COLUMNS || !CompatApi.isDescendantOf(root, card)) return;
        lastContentDockTop = dockCardTop(card);
        if (!heroShown) return;
        float y = dockTitleY(lastContentDockTop);
        if (y == heroY) return;
        heroY = y;
        // Retarget only Y so an in-flight title fade or horizontal slide can finish.
        hero.animate().y(y).setInterpolator(dockMotion).setDuration(Motion.TITLE_IN_MS).start();
    }

    /**
     * The bottom edge of a header view in root coordinates, or 0 when it is not under root.
     * offsetDescendantRectToMyCoords throws for such a view, and one TV reported the toolbar that way when Home was
     * pressed on Home; the rest of the header then sets the edge.
     */
    private int bottomInRoot(View view) {
        if (!CompatApi.isDescendantOf(root, view)) return 0;
        Rect bounds = new Rect();
        view.getDrawingRect(bounds);
        root.offsetDescendantRectToMyCoords(view, bounds);
        return bounds.bottom;
    }

    /** How long focus must rest before the nearby banners are decoded, so a quick run of presses queues nothing. */
    private static final long PREFETCH_ARTWORK_DELAY_MS = 300;

    /**
     * The focused row, the one above it and the next three: a press of Down (or Left/Right in a single row) draws
     * those tiles for the first time.
     */
    private final Runnable prefetchNearbyArtwork = () -> {
        if (adapter == null || isDestroyed()) return;
        int pos = lastFocused;
        if (singleRow) adapter.prefetchArtwork(pos - COLUMNS, pos + 2 * COLUMNS);
        else {
            int row = pos / COLUMNS;
            adapter.prefetchArtwork((row - 1) * COLUMNS, (row + 4) * COLUMNS);
        }
    };

    private void syncHomeContentScroll() {
        if (homeContent == null) return;
        if (singleRow) {
            homeContent.followGrid(0);
            return;
        }
        RecyclerView.LayoutManager layout = grid.getLayoutManager();
        View firstTile = layout == null ? null : layout.findViewByPosition(0);
        int offset = firstTile == null ? grid.computeVerticalScrollOffset()
                : grid.getPaddingTop() - layout.getDecoratedTop(firstTile);
        homeContent.followGrid(offset);
    }

    /**
     * Moves the focus glass over a tile and returns the tile's rect in root coordinates from layout positions (which
     * ignore the focus zoom). A dock tile shrunk for the dock's + place (dockCompress) takes the glass with it.
     */
    private Rect placeGlass(int position, View card) {
        Rect r = tileRect;
        r.set(0, 0, card.getWidth(), card.getHeight());
        root.offsetDescendantRectToMyCoords(card, r);
        float pad = 6f * density;        // matches GlassView's glow inset
        View parent = (View) card.getParent();
        float shrink = parent.getScaleX();
        float scale = adapter.focusScale() * shrink;
        float w = card.getWidth() * scale + 2 * pad;
        float h = card.getHeight() * scale + 2 * pad;
        float cx = r.exactCenterX(), cy = r.exactCenterY();
        if (shrink != 1f || parent.getTranslationX() != 0f) {
            float pivotX = r.left - card.getLeft() + parent.getPivotX();
            float pivotY = r.top - card.getTop() + parent.getPivotY();
            cx = pivotX + (cx - pivotX) * shrink + parent.getTranslationX();
            cy = pivotY + (cy - pivotY) * shrink;
        }
        float x = cx - w / 2f;
        float y = cy - h / 2f + (advancedEffects ? Motion.CARD_LIFT_DP * density : 0f);

        ViewGroup.LayoutParams lp = glass.getLayoutParams();
        if (lp.width != (int) w || lp.height != (int) h || card.getWidth() != glassCardW) {
            lp.width = (int) w;
            lp.height = (int) h;
            glass.setLayoutParams(lp);
            // GlassView draws its slab inset by pad, i.e. exactly over the zoomed tile: same corners as the tile.
            glass.setRadius(AppAdapter.cornerRadius(card.getWidth(), density) * scale);
        }
        glassCardW = card.getWidth();
        boolean moved = x != glassTargetX || y != glassTargetY;
        glassTargetX = x;
        glassTargetY = y;
        // Cinematic shelf: the highlight glows in the dock app's colour, plain white in the grid (and on the dock with
        // cinematic_white_focus). app_glow: every tile. In a single row every tile is the dock's kind.
        boolean coloured = !festive
                && (appGlow || cinematic && !cinematicWhiteFocus && (singleRow || position < COLUMNS));
        int accent = coloured ? adapter.ambientColorAt(position) : 0;
        if ((cinematic || appGlow) && !festive && accent != glassAccent) {
            glassAccent = accent;
            glass.setAccent(accent);
        }
        if (!glassShown || !animations || restoringWallpaperLayout || settlingLayout) {
            cancelGlassMotion();
            FocusBoundaryMotion.setBaseX(glass, x);
            FocusBoundaryMotion.setBaseY(glass, y);
            if (!glassShown) {
                glass.animate().cancel();
                if (Motion.animateHome(animations, reducedMotion)) glass.animate().alpha(1f).setDuration(180).start();
                else glass.setAlpha(1f);
                glassShown = true;
            }
        } else if (moved) {
            if (reducedMotion) {
                springX.animateToFinalPosition(x - glassScrollShiftX);
                springY.animateToFinalPosition(y - glassScrollShift);
            } else animateGlass(x, y, dockRow && !singleRow && position < COLUMNS);
        }
        return r;
    }

    private void initReducedGlassMotion() {
        springX = new SpringAnimation(glass, new FloatPropertyCompat<View>("glassContentX") {
            @Override
            public float getValue(View v) {
                return FocusBoundaryMotion.baseX(v) - glassScrollShiftX;
            }

            @Override
            public void setValue(View v, float value) {
                FocusBoundaryMotion.setBaseX(v, value + glassScrollShiftX);
            }
        });
        springY = new SpringAnimation(glass, new FloatPropertyCompat<View>("glassContentY") {
            @Override
            public float getValue(View v) {
                return FocusBoundaryMotion.baseY(v) - glassScrollShift;
            }

            @Override
            public void setValue(View v, float value) {
                FocusBoundaryMotion.setBaseY(v, value + glassScrollShift);
            }
        });
        Motion.reduce(springX);
        Motion.reduce(springY);
    }

    private void animateGlass(float x, float y, boolean returning) {
        if (glassAnimator != null) glassAnimator.cancel();
        float startX = FocusBoundaryMotion.baseX(glass) - glassScrollShiftX;
        float startY = FocusBoundaryMotion.baseY(glass) - glassScrollShift;
        float dx = x - glassScrollShiftX - startX;
        float dy = y - glassScrollShift - startY;
        glassAnimator = ValueAnimator.ofFloat(0f, 1f);
        glassAnimator.setInterpolator(dockMotion);
        glassAnimator.setDuration(Motion.dockScrollMs(returning));
        glassAnimator.addUpdateListener(animator -> {
            float fraction = (float) animator.getAnimatedValue();
            FocusBoundaryMotion.setBaseX(glass, startX + dx * fraction + glassScrollShiftX);
            FocusBoundaryMotion.setBaseY(glass, startY + dy * fraction + glassScrollShift);
        });
        glassAnimator.start();
    }

    private void cancelGlassMotion() {
        if (glassAnimator != null) glassAnimator.cancel();
        if (springX != null) {
            springX.cancel();
            springY.cancel();
        }
    }

    private void settleHomeFocusMotion() {
        FocusBoundaryMotion.clear(getWindow());
        cancelGlassMotion();
        glass.animate().cancel();
        if (glassShown) {
            FocusBoundaryMotion.setBaseX(glass, glassTargetX);
            FocusBoundaryMotion.setBaseY(glass, glassTargetY);
        }
        glass.setAlpha(glassShown ? 1f : 0f);
        settleShelf();
    }

    private void resumeHomeContent() {
        if (homeContent == null || grid == null || adapter == null || homeContent.inContent()) return;
        int pos = focusedTilePosition();
        if (pos >= 0 && pos < adapter.appCount()) {
            View v = getCurrentFocus(); if (v != null && v.getId() == R.id.card) onTileFocused(pos, v);
        }
    }

    /** Refits the glass to the focused holder once the grid layout and tile dimensions settle. */
    private void refitGlass() {
        if (isDestroyed() || adapter.appCount() == 0) return;
        int pos = Math.max(0, Math.min(lastFocused, adapter.appCount() - 1));
        RecyclerView.ViewHolder vh = grid.findViewHolderForAdapterPosition(pos);
        View card = vh == null ? null : vh.itemView.findViewById(R.id.card);
        if (card == null || card.getWidth() <= 0 || !card.isFocused()
                || !CompatApi.isDescendantOf(root, card)) return;
        float pad = 6f * density;
        float scale = adapter.focusScale();
        int w = (int) (card.getWidth() * scale + 2 * pad);
        int h = (int) (card.getHeight() * scale + 2 * pad);
        Rect r = tileRect;
        r.set(0, 0, card.getWidth(), card.getHeight());
        root.offsetDescendantRectToMyCoords(card, r);
        float x = r.exactCenterX() - (card.getWidth() * scale + 2 * pad) / 2f;
        float y = r.exactCenterY() - (card.getHeight() * scale + 2 * pad) / 2f
                + (advancedEffects ? Motion.CARD_LIFT_DP * density : 0f);
        if (homeContent != null || !glassShown || card.getWidth() != glassCardW || glass.getWidth() != w || glass.getHeight() != h
                || Math.abs(glassTargetX - x) > 1f || Math.abs(glassTargetY - y) > 1f) {
            onTileFocused(pos, card);
        }
    }

    // ---- top shelf -------------------------------------------------------------------------------

    private float dockTitleY(float dockTopInRoot) {
        return dockTopInRoot - 40 * density - hero.getHeight();
    }

    private void showHero(int position, float dockTopInRoot) {
        String key = adapter.keyAt(position);
        if (homeContent != null && homeContent.visible() && key != null
                && key.equals(homeContent.sourceKey())) {
            hideHeroForContent();
            return;
        }
        if (hero.getVisibility() == View.INVISIBLE) hero.setVisibility(View.VISIBLE);
        String label = adapter.labelAt(position);
        float y = dockTitleY(dockTopInRoot);
        float previousY = heroY;
        heroY = y;
        boolean returning = !heroShown;
        boolean changed = !label.contentEquals(heroName.getText());
        if (cinematic && heroArtAlpha > 0f) showHeroArt(position);

        if (!Motion.animateHome(animations, reducedMotion)) {
            hero.animate().cancel();
            fillHero(position, label);
            hero.setY(y);
            hero.setTranslationX(0f);
            hero.setAlpha(1f);
        } else if (returning) {
            hero.animate().cancel();
            fillHero(position, label);
            float offset = hero.getAlpha() == 0f ? -Motion.TITLE_RISE_DP * density : hero.getY() - previousY;
            hero.setY(y + offset);
            hero.animate().alpha(1f).y(y).translationX(0f)
                    .setInterpolator(dockMotion).setDuration(Motion.TITLE_IN_MS).start();
        } else if (changed) {
            // Show the new dock app's name as soon as focus changes.
            hero.animate().cancel();
            fillHero(position, label);
            hero.setY(y);
            hero.setAlpha(0.4f);
            hero.setTranslationX(8 * density);
            hero.animate().alpha(1f).translationX(0f).setDuration(160).start();
        } else if (y != previousY) {
            hero.animate().cancel();
            hero.animate().y(y).alpha(1f).translationX(0f).setDuration(Motion.TITLE_IN_MS).start();
        }
        heroShown = true;
        if (ambientGlow) transitionAmbient(adapter.ambientColorAt(position));
    }

    /** The shelf's text for this dock app: its name and, on the cinematic shelf, "Last opened" and the dots. */
    private void fillHero(int position, String label) {
        heroName.setText(label);
        if (!cinematic) return;
        updateHeroMeta(position);
        updateHeroDots(position);
    }

    // ---- cinematic shelf -------------------------------------------------------------------------

    /**
     * The parts that never change: a larger name, the meta line and the dots, the artwork and the scrim, at
     * scrimPercent of its strength (cinematic_scrim). cinematic_art 0 leaves the artwork out, 0 percent the scrim.
     */
    private void setUpCinematicShelf(int scrimPercent) {
        heroName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 68f);
        CompatApi.letterSpacing(heroName, -0.025f);
        heroMeta.setVisibility(View.INVISIBLE);   // keeps its height, so the name does not jump when it fills in
        heroDots.setVisibility(heroDotsShown ? View.VISIBLE : View.GONE);
        heroArt.setVisibility(heroArtAlpha > 0f ? View.VISIBLE : View.GONE);
        // One stretched bitmap: apply its alpha while drawing instead of through an offscreen buffer.
        CompatApi.forceOverlappingRendering(heroArt, false);
        if (scrimPercent <= 0) return;   // cinematic_scrim 0: no scrim at all
        View scrim = findViewById(R.id.heroScrim);
        Drawable shade = scrimDrawable();
        // On the bitmap's paint, not the view: a view's alpha would draw the full screen through an offscreen buffer.
        shade.setAlpha(scrimPercent * 255 / 100);
        scrim.setBackground(shade);
        scrim.setVisibility(View.VISIBLE);
    }

    /**
     * Darkens the side the shelf's text is on and the lower part of the screen, so the name, the dock and
     * the grid stay readable over the artwork. One small bitmap stretched over the screen, like the glow.
     */
    private Drawable scrimDrawable() {
        int w = 480, h = 270;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        boolean rtl = getResources().getBoolean(R.bool.rtl_menu_bar);
        Paint paint = new Paint();
        paint.setShader(new LinearGradient(rtl ? w : 0, 0, rtl ? 0 : w, 0,
                new int[]{0xD1060406, 0x59060406, 0x00060406}, new float[]{0f, 0.42f, 0.7f}, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(new LinearGradient(0, 0, 0, h,
                new int[]{0x00060406, 0x00060406, 0xDB060406, 0xFF060406}, new float[]{0f, 0.28f, 0.58f, 0.76f},
                Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);
        BitmapDrawable scrim = new BitmapDrawable(getResources(), bmp);
        scrim.setGravity(Gravity.FILL);
        return scrim;
    }

    /** Update the cinematic poster; a canceled swap leaves the key of the bitmap still on screen. */
    private void showHeroArt(int position) {
        String key = adapter.keyAt(position);
        if (key == null || key.equals(heroArtTargetKey)) return;
        heroArtTargetKey = key;
        boolean same = key.equals(heroArtKey);
        heroArt.animate().cancel();
        if (!same && !heroArtCache.containsKey(key)) {
            Bitmap art = HeroArt.from(adapter.artworkAt(position));
            if (art != null) heroArtCache.put(key, art);
        }
        Runnable show = () -> {
            if (!key.equals(heroArtTargetKey)) return;
            if (!same) {
                heroArt.setImageBitmap(heroArtCache.get(key));
                heroArtKey = key;
            }
            fadeHeroArtIn();
        };
        if (Motion.animateImageSwap(Motion.animateHome(animations, reducedMotion), !same, heroArt.getAlpha())) {
            heroArt.animate().alpha(0f).setInterpolator(dockMotion).setDuration(Motion.POSTER_OUT_MS)
                    .withEndAction(show).start();
        } else show.run();
    }

    private void fadeHeroArtIn() {
        if (!Motion.animateHome(animations, reducedMotion)) heroArt.setAlpha(heroArtAlpha);
        else heroArt.animate().alpha(heroArtAlpha).setInterpolator(dockMotion).setDuration(Motion.POSTER_IN_MS).start();
    }

    /** "Last opened yesterday, 9:40 PM", the time in white; nothing (but the same height) when it was never seen. */
    private void updateHeroMeta(int position) {
        long when = LastOpened.get(this, adapter.packageAt(position));
        if (when <= 0) {
            heroMeta.setVisibility(View.INVISIBLE);
            return;
        }
        String rel = LastOpened.describe(this, when);
        String text = getString(R.string.last_opened, rel);
        SpannableString line = new SpannableString(text);
        int at = text.indexOf(rel);
        if (at >= 0) line.setSpan(new ForegroundColorSpan(0xFFFFFFFF), at, at + rel.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        heroMeta.setText(line);
        heroMeta.setVisibility(View.VISIBLE);
    }

    /** One dot per dock app, the focused one drawn long and white. Hebrew docks start on the right, so do the dots. */
    private void updateHeroDots(int position) {
        if (!heroDotsShown) return;
        int count = Math.min(adapter.dockFilled(), COLUMNS);
        heroDots.setVisibility(count > 1 ? View.VISIBLE : View.INVISIBLE);
        if (heroDots.getChildCount() != count) {
            heroDots.removeAllViews();
            for (int i = 0; i < count; i++) {
                View dot = new View(this);
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(3 * density);
                dot.setBackground(bg);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (6 * density), (int) (6 * density));
                if (i > 0) lp.leftMargin = (int) (6 * density);
                heroDots.addView(dot, lp);
            }
        }
        for (int i = 0; i < count; i++) {
            View dot = heroDots.getChildAt(rtlAppGrid ? count - 1 - i : i);
            boolean on = i == position;
            ((GradientDrawable) dot.getBackground()).setColor(on ? 0xFFFFFFFF : 0x4DFFFFFF);
            ViewGroup.LayoutParams lp = dot.getLayoutParams();
            int w = (int) ((on ? 20 : 6) * density);
            if (lp.width != w) {
                lp.width = w;
                dot.setLayoutParams(lp);
            }
        }
    }

    /**
     * The glow used to be a full-screen radial GradientDrawable. On Android 10 that drawable is
     * drawn on the CPU, so fading it for half a second redrew 1920×1080 every frame and the
     * highlight looked like it was running at a few frames per second. A small bitmap stretched
     * over the screen is one texture. It is painted once in white and tinted with the app's colour,
     * so changing apps neither repaints it on the CPU (about 11 ms) nor uploads it again.
     */
    private void setAmbient(int color) {
        if (color == ambientColor && ambient.getBackground() != null) return;
        ambientColor = color;
        BitmapDrawable glow = (BitmapDrawable) ambient.getBackground();
        if (glow == null) {
            int w = 480;
            int h = 270;
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            if (cinematic) {
                // Higher and stronger, from the corner away from the shelf's text: the app's colour floods
                // the top of the screen over its artwork, and the scrim keeps the text side dark.
                boolean rtl = getResources().getBoolean(R.bool.rtl_menu_bar);
                paint.setShader(new RadialGradient(
                        w * (rtl ? 0.20f : 0.80f), h * 0.06f, w * 0.78f,
                        new int[]{0xA6FFFFFF, 0x47FFFFFF, 0x00FFFFFF},
                        new float[]{0f, 0.5f, 1f},
                        Shader.TileMode.CLAMP));
            } else if (Config.GLOW_HORIZON.equals(glowStyle)) {
                // The colour washes down from the top edge and fades out three quarters of the way down,
                // with a brighter band along the top like light over a horizon.
                paint.setShader(new LinearGradient(0, 0, 0, h * 0.75f,
                        new int[]{0x66FFFFFF, 0x24FFFFFF, 0x00FFFFFF},
                        new float[]{0f, 0.4f, 1f},
                        Shader.TileMode.CLAMP));
                canvas.drawRect(0, 0, w, h, paint);
                paint.setShader(new RadialGradient(
                        w * 0.5f, -h * 0.25f, w * 0.55f,
                        new int[]{0x40FFFFFF, 0x00FFFFFF},
                        null,
                        Shader.TileMode.CLAMP));
            } else {
                paint.setShader(new RadialGradient(
                        w * 0.32f, h * 0.42f, w * 0.62f,
                        new int[]{0x5CFFFFFF, 0x26FFFFFF, 0x00FFFFFF},
                        new float[]{0f, 0.45f, 1f},
                        Shader.TileMode.CLAMP));
            }
            canvas.drawRect(0, 0, w, h, paint);
            glow = new BitmapDrawable(getResources(), bmp);
            glow.setGravity(Gravity.FILL);
            ambient.setBackground(glow);
        }
        // The default tint mode, SRC_IN, keeps the mask's alpha and takes the colour from the tint.
        if (Build.VERSION.SDK_INT >= 21) glow.setTint(0xFF000000 | color);
        else glow.setColorFilter(0xFF000000 | color, android.graphics.PorterDuff.Mode.SRC_IN);
    }

    private void transitionAmbient(int color) {
        boolean animate = Motion.animateHome(animations, reducedMotion);
        if (!ambientShowing) {
            ambient.animate().cancel();
            if (Motion.fadeInGlow(animate, ambient.getAlpha()))
                ambient.animate().alpha(1f).setInterpolator(dockMotion).setDuration(Motion.GLOW_IN_MS).start();
            else ambient.setAlpha(1f);
            ambientShowing = true;
        }
        if (ambientAnimator != null && ambientAnimator.isRunning() && ambientTargetColor == color) return;
        // A rapid focus change continues from the colour currently displayed.
        stopAmbientAnimation();
        if (!animate || ambient.getBackground() == null) {
            setAmbient(color);
        } else if (color != ambientColor) {
            ambientTargetColor = color;
            ambientAnimator = ValueAnimator.ofObject(new ArgbEvaluator(), ambientColor, color);
            ambientAnimator.setDuration(Motion.GLOW_COLOR_MS);
            ambientAnimator.addUpdateListener(animation -> setAmbient((int) animation.getAnimatedValue()));
            ambientAnimator.start();
        }
    }

    private void stopAmbientAnimation() {
        if (ambientAnimator != null) {
            ambientAnimator.cancel();
            ambientAnimator = null;
        }
    }

    private void showGlowOnly(int position) {
        hideShelf();
        if (ambientGlow) transitionAmbient(adapter.ambientColorAt(position));
    }

    private void hideShelf() {
        if (!heroShown) return;
        if (!Motion.animateHome(animations, reducedMotion)) {
            resetShelf();
            return;
        }
        heroShown = false;
        heroArtTargetKey = null;
        hero.animate().cancel();
        heroArt.animate().cancel();
        hero.animate().alpha(0f).y(heroY - Motion.TITLE_RISE_DP * density).translationX(0f)
                .setInterpolator(dockMotion).setDuration(Motion.TITLE_OUT_MS).start();
        heroArt.animate().alpha(0f).setInterpolator(dockMotion).setDuration(Motion.POSTER_OUT_MS).start();
    }

    private void resetShelf() {
        heroShown = false;
        heroArtTargetKey = null;
        hero.animate().cancel();
        heroArt.animate().cancel();
        hero.setAlpha(0f);
        hero.setY(heroY);
        hero.setTranslationX(0f);
        heroArt.setAlpha(0f);
    }

    private void settleShelf() {
        if (!heroShown) {
            resetShelf();
            return;
        }
        hero.animate().cancel();
        hero.setAlpha(1f);
        hero.setY(heroY);
        hero.setTranslationX(0f);
        heroArt.animate().cancel();
        if (heroArtTargetKey != null) {
            if (!heroArtTargetKey.equals(heroArtKey)) heroArt.setImageBitmap(heroArtCache.get(heroArtTargetKey));
            heroArtKey = heroArtTargetKey;
        }
        heroArt.setAlpha(heroArtTargetKey != null ? heroArtAlpha : 0f);
    }

    private void hideHero() {
        if (!heroShown) return;
        hideShelf();
        stopAmbientAnimation();
        ambient.animate().cancel();
        ambientShowing = false;
        if (ambientGlow && Motion.animateHome(animations, reducedMotion))
            ambient.animate().alpha(0f).setDuration(300).start();
        else ambient.setAlpha(0f);
    }

    /** Content already occupies this slot, so no dock title may remain or fade back over it. */
    private void hideHeroForContent() {
        resetShelf();
        stopAmbientAnimation();
        ambient.animate().cancel();
        ambientShowing = false;
        if (hero.getVisibility() == View.VISIBLE) hero.setVisibility(View.INVISIBLE);
        ambient.setAlpha(0f);
        heroName.setText("");
    }

    private void hideGlass() {
        if (!glassShown) return;
        glassShown = false;
        glass.animate().cancel();
        cancelGlassMotion();
        if (animations && !reducedMotion) glass.animate().alpha(0f).setDuration(160).start();
        else glass.setAlpha(0f);
    }

    // ---- optional system stats (config.xml show_stats) --------------------------------------------

    /** Background reader. Started only while Home is resumed and show_stats is on. */
    private HandlerThread statsThread;
    /** The current run's handler; a run whose handler is no longer this one stops (volatile: read off-thread). */
    private volatile Handler statsBg;

    private void startStats() {
        if (statsThread != null) return;
        stats.setVisibility(editChromeShown ? View.INVISIBLE : View.VISIBLE);
        cpuTotalPrev = -1;
        idlePrev = -1;
        procStatDead = false;
        statsThread = new HandlerThread("stats");
        statsThread.start();
        // Each start gets its own handler, held by its task: stopStats on the main thread can clear the field
        // at any moment without the reader tripping over it.
        Handler bg = new Handler(statsThread.getLooper());
        statsBg = bg;
        bg.post(new Runnable() {
            @Override
            public void run() {
                if (statsBg != bg) return;
                String line = readStatsLine();
                handler.post(() -> {
                    if (showStats && stats != null && statsBg == bg) stats.setText(line);
                });
                if (statsBg == bg) bg.postDelayed(this, STATS_MS);
            }
        });
    }

    private void stopStats() {
        if (statsThread == null) return;
        statsBg.removeCallbacksAndMessages(null);
        statsThread.quit();
        statsThread = null;
        statsBg = null;
        // Paused (the quick panel or an app on top): keep the last line on screen. Taking it away moved the grid up
        // under a glass highlight that stayed put.
        if (!showStats) stats.setVisibility(View.GONE);
    }

    /** One quiet line, e.g. "CPU 8%  ·  Memory 430 MB free  ·  Storage 3.1 GB free". Runs off the main thread. */
    private static void appendStat(StringBuilder line, String part) {
        if (line.length() > 0) line.append("  ·  ");
        line.append(part);
    }

    private String readStatsLine() {
        int cpu = cpuPercent();
        if (cpu < 0) {
            try {
                Thread.sleep(200);             // second sample, so the first line already has a CPU figure
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return "";
            }
            cpu = cpuPercent();
        }
        // Android 8 and later hide /proc/stat from apps on many TVs: then the line leaves CPU out rather than
        // showing a dash that never fills in.
        StringBuilder line = new StringBuilder();
        if (cpu >= 0) line.append(getString(R.string.stats_cpu, cpu));
        long[] mem = memUsedOfTotalMb();
        if (mem != null) appendStat(line, getString(R.string.stats_memory, mem[0], mem[1]));
        String free = formatGb(getResources(), Environment.getDataDirectory().getFreeSpace());
        if (!free.isEmpty()) appendStat(line, getString(R.string.stats_storage, free));
        return StatsText.forLocale(line.toString(), CompatApi.locale(getResources().getConfiguration()));
    }

    // -1: need another sample. -2: this source cannot be read (Android 9 hides /proc/stat from apps).
    private static final int CPU_UNREADABLE = -2;
    private long cpuTotalPrev = -1, cpuIdlePrev = -1;
    private boolean procStatDead;
    private long idlePrev = -1, wallPrev = -1;

    private int cpuPercent() {
        if (!procStatDead) {
            int fromStat = cpuFromProcStat();
            if (fromStat != CPU_UNREADABLE) return fromStat;
            procStatDead = true;
            idlePrev = -1;
        }
        return cpuFromIdle();
    }

    private int cpuFromProcStat() {
        String s = readFirstLine("/proc/stat");
        if (s == null || !s.startsWith("cpu")) return CPU_UNREADABLE;
        String[] t = s.trim().split("\\s+");
        if (t.length < 5) return CPU_UNREADABLE;
        try {
            long user = Long.parseLong(t[1]), nice = Long.parseLong(t[2]), sys = Long.parseLong(t[3]);
            long idle = Long.parseLong(t[4]);
            long iowait = t.length > 5 ? Long.parseLong(t[5]) : 0;
            long irq = t.length > 6 ? Long.parseLong(t[6]) : 0;
            long soft = t.length > 7 ? Long.parseLong(t[7]) : 0;
            long total = user + nice + sys + idle + iowait + irq + soft;
            long idleAll = idle + iowait;
            if (cpuTotalPrev < 0) {
                cpuTotalPrev = total;
                cpuIdlePrev = idleAll;
                return -1;
            }
            long dt = total - cpuTotalPrev, di = idleAll - cpuIdlePrev;
            cpuTotalPrev = total;
            cpuIdlePrev = idleAll;
            if (dt <= 0) return -1;
            int busy = (int) Math.round((dt - di) * 100.0 / dt);
            return Math.max(0, Math.min(100, busy));
        } catch (NumberFormatException e) {
            return CPU_UNREADABLE;
        }
    }

    /** Busy percent from cpuidle time (microseconds) across the cores. -1 until the second sample. */
    private int cpuFromIdle() {
        long idle = 0;
        int cores = 0;
        for (int i = 0; i < 8; i++) {
            boolean any = false;
            for (int state = 0; state < 8; state++) {
                String t = readFirstLine("/sys/devices/system/cpu/cpu" + i
                        + "/cpuidle/state" + state + "/time");
                if (t == null) break;
                try {
                    idle += Long.parseLong(t.trim());
                    any = true;
                } catch (NumberFormatException e) {
                    break;
                }
            }
            if (!any) break;
            cores++;
        }
        if (cores == 0) return -1;
        long wall = SystemClock.elapsedRealtime() * 1000L;
        if (idlePrev < 0) {
            idlePrev = idle;
            wallPrev = wall;
            return -1;
        }
        long di = idle - idlePrev;
        long dw = (wall - wallPrev) * cores;
        idlePrev = idle;
        wallPrev = wall;
        if (dw <= 0) return -1;
        int busy = (int) Math.round((dw - di) * 100.0 / dw);
        return Math.max(0, Math.min(100, busy));
    }

    /** RAM usage as {used, total} in MB, used = MemTotal - MemAvailable, e.g. "945 / 1536 MB". Used over
     *  free so the line reads as a load against a known whole; null when /proc/meminfo cannot be read. */
    private long[] memUsedOfTotalMb() {
        long available = -1, total = -1;
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader("/proc/meminfo"))) {
            String line;
            String[] t;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("MemAvailable:")) {
                    t = line.split("\\s+");
                    if (t.length >= 2) available = Long.parseLong(t[1]) / 1024;
                } else if (line.startsWith("MemTotal:")) {
                    t = line.split("\\s+");
                    if (t.length >= 2) total = Long.parseLong(t[1]) / 1024;
                }
            }
        } catch (IOException | NumberFormatException ignored) {
        }
        if (available < 0 || total <= 0) return null;
        return new long[]{Math.max(0, total - available), total};
    }

    private static String readFirstLine(String path) {
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(path))) {
            return r.readLine();
        } catch (IOException e) {
            return null;
        }
    }

    private static String formatGb(Resources res, long bytes) {
        if (bytes <= 0) return "";
        double gb = bytes / (1024.0 * 1024 * 1024);
        return gb >= 10 ? res.getString(R.string.storage_gb_whole, gb)
                : res.getString(R.string.storage_gb_decimal, gb);
    }

    // ---- navigation ------------------------------------------------------------------------------

    boolean focusBoundaryReady() {
        return !waitingForUnlock && !reordering && !inWallpaperMode && !settlingLayout
                && !restoringWallpaperLayout && pendingFocusScroll == null;
    }

    @Override
    public boolean onTileVerticalKey(int position, int keyCode) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP && (singleRow || position < COLUMNS) && homeContent != null) {
            if (homeContent.enter()) return true;
            // Display-only content has nothing to focus: skip straight over it to the top bar rather
            // than letting the focus search land somewhere inside the shown content.
            if (homeContent.hasContentPixels()) {
                firstTopButton().requestFocus();
                grid.playSoundEffect(SoundEffectConstants.NAVIGATION_UP);
                return true;
            }
        }
        int count = adapter.appCount();
        int target;
        if (singleRow) {
            // One row: Up leaves for the top bar, Down has nowhere to go, and Left/Right walk the whole row,
            // stopping at its two ends (the default focus search scrolls the row to the next tile).
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) return FocusBoundaryMotion.atBoundary();
            boolean forward = rtlAppGrid ? keyCode == KeyEvent.KEYCODE_DPAD_LEFT : keyCode == KeyEvent.KEYCODE_DPAD_RIGHT;
            int last = adapter.focusablePosition(count - 1);
            return (forward ? position >= last : position == 0) && FocusBoundaryMotion.atBoundary();
        }
        // Horizontal: swallow the key at a row's ends so focus never wraps to the next row or
        // escapes up into the top bar. Mid-row moves fall through to the default focus search.
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            boolean forward = rtlAppGrid ? keyCode == KeyEvent.KEYCODE_DPAD_LEFT : keyCode == KeyEvent.KEYCODE_DPAD_RIGHT;
            // In the dock, the last app is the row's end: the empty slots after it take no focus.
            int rowCount = position < COLUMNS ? Math.min(count, adapter.dockFilled()) : count;
            return GridNavigation.atHorizontalEdge(position, rowCount, COLUMNS,
                    rtlAppGrid, keyCode == KeyEvent.KEYCODE_DPAD_LEFT) && FocusBoundaryMotion.atBoundary();
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            if (position < COLUMNS) return false;          // dock row: let focus move to the top bar
            target = position - COLUMNS;
        } else {
            int lastRowStart = ((count - 1) / COLUMNS) * COLUMNS;
            if (position >= lastRowStart) return FocusBoundaryMotion.atBoundary();
            target = Math.min(position + COLUMNS, count - 1);
        }
        if (dockRow && (position < COLUMNS || target < COLUMNS)) {
            cancelPendingFocusScroll();
            // A reversed press must stop the previous scroll even if the new row is already in place.
            grid.stopScroll();
            View focused = getCurrentFocus();
            if (grid.findViewHolderForAdapterPosition(adapter.focusablePosition(target)) == null
                    && focused != null && grid.findContainingItemView(focused) != null) {
                // Focus search can lay out the adjacent row just beyond the viewport before we focus its tile.
                grid.focusSearch(focused, keyCode == KeyEvent.KEYCODE_DPAD_UP ? View.FOCUS_UP : View.FOCUS_DOWN);
            }
        }
        focusTile(target);
        // The default focus search clicks for Left/Right; Up/Down are handled here, so click for them too.
        grid.playSoundEffect(keyCode == KeyEvent.KEYCODE_DPAD_UP
                ? SoundEffectConstants.NAVIGATION_UP : SoundEffectConstants.NAVIGATION_DOWN);
        return true;
    }

    /**
     * date_below_clock: the date column moves to its own line under the clock, in the vertical LinearLayout that holds
     * the clock's row, and the line between them goes. In Hebrew (rtl_menu_bar) the date and the clock's row sit right.
     */
    private void moveDateBelowClock() {
        View column = (View) findViewById(R.id.date).getParent();
        View clockRow = (View) findViewById(R.id.clock).getParent();
        LinearLayout clockColumn = (LinearLayout) clockRow.getParent();
        ((ViewGroup) column.getParent()).removeView(column);
        // Its own width, not the column's: in Hebrew the column is only as wide as the clock.
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(4 * density);
        if (getResources().getBoolean(R.bool.rtl_menu_bar)) {
            // Date and clock flush right; the greeting stays left and follows the clock by translation.
            lp.gravity = Gravity.RIGHT;
            ((LinearLayout.LayoutParams) clockRow.getLayoutParams()).gravity = Gravity.RIGHT;
        }
        clockColumn.addView(column, clockColumn.indexOfChild(clockRow) + 1, lp);
    }

    /** The first top-bar button after Inputs that is shown, in bar order (top_bar_apps, the network pill, ...); Settings is always there. */
    private boolean homeContentAllowedNow() {
        return headerResumed && hasWindowFocus() && !isFinishing() && !isDestroyed()
                && !reordering && appLibrary == null && !screensaverOpening
                && (openPopup == null || !openPopup.isShowing()) && cardPrompt == null
                && !ChildLock.locked(this)
                && !ChildLock.state(this).getBoolean(ChildSettingsActivity.ENABLED, false)
                && HomeContentRegistry.enabled(this);
    }

    /** Whether focusing this first-row app will show desktop content: the owner has allowed it here. */
    private boolean expectsHomeContent(String key) {
        if (homeContent == null || key == null || !homeContentAllowedNow()) return false;
        android.content.ComponentName component = android.content.ComponentName.unflattenFromString(key);
        return component != null && HomeContentRegistry.prefs(this).contains(component.flattenToShortString());
    }

    private boolean inTopBar(View view) {
        View bar = findViewById(R.id.topButtons);
        for (View v = view; v != null; ) {
            if (v == bar) return true;
            android.view.ViewParent p = v.getParent();
            v = p instanceof View ? (View) p : null;
        }
        return false;
    }

    private View firstTopButton() {
        ViewGroup bar = findViewById(R.id.topButtons);
        if (unifiedHeader) return bar;
        for (int i = 0; i < bar.getChildCount(); i++) {
            View button = bar.getChildAt(i);
            if (button != btnInputs && button.getVisibility() == View.VISIBLE) return button;
        }
        return findViewById(R.id.btnSettings);
    }

    private static final long SHUFFLE_TICK_MS = 60_000L;
    /** The screen just before Shuffle changed the wallpaper on screen, faded out over the rebuilt Home. */
    /** rebuildHome: the screen as it was, held over the rebuilt Home until its tiles and wallpaper are up. */
    private static Bitmap rebuildFrame;
    private ImageView rebuildCover;
    private long rebuildCoverSince;
    private static final long REBUILD_COVER_MAX_MS = 1600;
    private final Runnable shuffleTick = this::shuffleTick;

    /**
     * Once a minute while Home is on screen: Shuffle's next wallpaper when the current one's time is up (a
     * picture after 30 minutes, a video after a day), and its quiet downloads. Not under a menu, a dialog,
     * reordering or wallpaper mode, which a rebuild would close; it changes at the next tick or return instead.
     */
    private void shuffleTick() {
        if (!headerResumed || isFinishing() || !WallpaperShuffle.active(this)) return;
        root.postDelayed(shuffleTick, SHUFFLE_TICK_MS);
        if (!hasWindowFocus() || inWallpaperMode || reordering || appLibrary != null || screensaverOpening
                || (openPopup != null && openPopup.isShowing())) return;
        String next = WallpaperShuffle.rotateIfDue(this, System.currentTimeMillis());
        // Prefetch against the new cursor, including the wrap to the start of the queue.
        WallpaperShuffle.prefetch(this);
        if (next == null) return;
        Runnable change = () -> {
            if (isFinishing() || isDestroyed()) return;
            BundledWallpapers.select(this, next);
            refreshHomeSettings();
        };
        if (!animations || reducedMotion || Build.VERSION.SDK_INT < 26) { change.run(); return; }
        copyHomeFrame((frame) -> {
            change.run();
            if (frame != null) crossfadeFromShuffle(frame);
        });
    }

    /**
     * Rebuilds Home (recreate) without the blank screen in between: the screen as it is now is copied first and the
     * rebuilt Home shows it over itself until its tiles and wallpaper are up (coverRebuild). Without PixelCopy
     * (before Android 8) or a frame to copy, it is a plain recreate.
     */
    private void rebuildHome() {
        if (homeRebuildPending || isFinishing() || isDestroyed()) return;
        homeRebuildPending = true;
        copyHomeFrame(frame -> {
            if (frame == null) {
                handler.post(this::recreateIfAlive);
                return;
            }
            rebuildFrame = frame;
            // Hold the frame on screen through the gap between this window and the rebuilt one.
            if (!RebuildCurtain.show(this, frame, this::recreateIfAlive)) recreateIfAlive();
        });
    }

    private void recreateIfAlive() {
        if (!isFinishing() && !isDestroyed()) recreate();
    }

    private void copyHomeFrame(java.util.function.Consumer<Bitmap> callback) {
        View decor = getWindow().getDecorView();
        int width = decor.getWidth(), height = decor.getHeight();
        if (Build.VERSION.SDK_INT < 26 || width <= 0 || height <= 0) {
            callback.accept(null);
            return;
        }
        double scale = Math.min(1.0, Math.min(960.0 / width, 540.0 / height));
        Bitmap frame;
        try {
            frame = Bitmap.createBitmap(Math.max(1, (int) (width * scale)),
                    Math.max(1, (int) (height * scale)), Bitmap.Config.ARGB_8888);
        } catch (RuntimeException | OutOfMemoryError failure) {
            callback.accept(null);
            return;
        }
        try {
            android.view.PixelCopy.request(getWindow(), frame, result -> {
                if (isFinishing() || isDestroyed()) { frame.recycle(); return; }
                if (result == android.view.PixelCopy.SUCCESS) callback.accept(frame);
                else {
                    frame.recycle();
                    callback.accept(null);
                }
            }, handler);
        } catch (RuntimeException noSurface) {
            frame.recycle();
            callback.accept(null);
        }
    }

    /**
     * True while the user is still locked (the first seconds of a boot). Where Home is direct-boot aware (Android 10
     * and later, R.bool.home_direct_boot), Android starts it this early, so another launcher that is direct-boot aware
     * does not take the screen first; but settings, layout and wallpapers live in the user's storage, readable only
     * after the unlock. A plain screen stands in until then (unlocked).
     */
    private boolean waitForUnlock() {
        android.os.UserManager users = CompatApi.service(this, android.os.UserManager.class);
        if (CompatApi.userUnlocked(users)) return false;
        waitingForUnlock = true;
        View blank = new View(this);
        blank.setBackgroundColor(Color.BLACK);
        setContentView(blank);
        unlockReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                unlocked();
            }
        };
        IntentFilter filter = new IntentFilter(Intent.ACTION_USER_UNLOCKED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(unlockReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(unlockReceiver, filter);
        // Unlocked between the check and the registration: the broadcast is gone already.
        if (CompatApi.userUnlocked(users)) blank.post(this::unlocked);
        return true;
    }

    /**
     * The user is unlocked. Before it Android could only start a direct-boot-aware Home, so it may have started this
     * one although another app is the default Home (GenTV only previewed): then Home goes and Android starts the
     * default one, as its own FallbackHome does. As the default Home, it builds itself now. So it does with the guard
     * set up: that would bring Home back a second later, after a flash of the other launcher.
     */
    private void unlocked() {
        if (unlockReceiver == null || isFinishing() || isDestroyed()
                || !CompatApi.userUnlocked(CompatApi.service(this, android.os.UserManager.class))) return;
        unregisterReceiver(unlockReceiver);
        unlockReceiver = null;
        if (HomeSettingsActivity.isDefaultHome(this)
                || DesktopGuard.enabled(this) && DesktopGuard.homeKeyEnabled(this)) recreate();
        else finish();
    }

    /** Home is only a stand-in until the user is unlocked (waitForUnlock); TvMetrics leaves it out of usage. */
    boolean waitingForUnlock() {
        return waitingForUnlock;
    }

    /**
     * Shows the tiles once Home has settled: the first focus is placed, nothing is laid out or scrolling for two
     * frames in a row (or time ran out). A cold start plays the entrance then; a rebuild just fades them in.
     */
    private void revealWhenSettled() {
        if (!settlingLayout || isDestroyed()) return;
        boolean quiet = tilesReady && grid.getChildCount() > 0 && !grid.isLayoutRequested()
                && grid.getScrollState() == RecyclerView.SCROLL_STATE_IDLE && pendingFocusScroll == null;
        settleQuietFrames = quiet ? settleQuietFrames + 1 : 0;
        boolean late = SystemClock.elapsedRealtime() - settleSince > SETTLE_MAX_MS;
        if (settleQuietFrames < 2 && !late) {
            root.postOnAnimation(this::revealWhenSettled);
            return;
        }
        settlingLayout = false;
        glass.setVisibility(View.VISIBLE);
        if (entranceOnReveal) {
            grid.setAlpha(1f);
            grid.setLayoutAnimation(new LayoutAnimationController(
                    AnimationUtils.loadAnimation(this, R.anim.tile_enter), 0.06f));
            grid.scheduleLayoutAnimation();
            grid.requestLayout();
        } else if (animations && !reducedMotion && rebuildCover == null) {
            grid.animate().alpha(1f).setDuration(160).start();
        } else {
            grid.setAlpha(1f);
        }
    }

    /** The rebuilt Home starts under the copied screen (rebuildHome), which fades once Home is ready. */
    private void coverRebuild() {
        Bitmap frame = rebuildFrame;
        rebuildFrame = null;
        if (frame == null || frame.isRecycled()) {
            RebuildCurtain.dismiss();
            return;
        }
        rebuildCover = new ImageView(this);
        rebuildCover.setScaleType(ImageView.ScaleType.FIT_XY);
        rebuildCover.setImageBitmap(frame);
        rebuildCover.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        rebuildCover.setClickable(false);
        rebuildCover.setFocusable(false);
        root.addView(rebuildCover, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        rebuildCoverSince = SystemClock.elapsedRealtime();
        // Once this window shows the frame under its own cover, the curtain over it can go (RebuildCurtain).
        root.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                root.getViewTreeObserver().removeOnPreDrawListener(this);
                root.post(RebuildCurtain::dismiss);
                return true;
            }
        });
        root.postOnAnimation(this::uncoverRebuildWhenReady);
    }

    /** Checks every frame: the tiles are laid out and the wallpaper (picture or video) is showing, or time ran out. */
    private void uncoverRebuildWhenReady() {
        ImageView cover = rebuildCover;
        if (cover == null || isDestroyed()) return;
        // Above anything added after it (the video wallpaper, the glass's late siblings).
        if (root.indexOfChild(cover) != root.getChildCount() - 1) cover.bringToFront();
        boolean wallpaperReady = (wallpaperPlayer == null || !wallpaperPlayer.decoding())
                && (remoteWallpaper == null || !remoteWallpaper.decoding())
                && (videoWallpaper == null || !videoWallpaper.waitingForFirstFrame());
        boolean ready = headerResumed && tilesReady && !settlingLayout && grid.getChildCount() > 0
                && !grid.isLayoutRequested() && wallpaperReady;
        boolean late = SystemClock.elapsedRealtime() - rebuildCoverSince > REBUILD_COVER_MAX_MS;
        if (!ready && !late) {
            root.postOnAnimation(this::uncoverRebuildWhenReady);
            return;
        }
        rebuildCover = null;
        Runnable remove = () -> {
            root.removeView(cover);
            // Not recycled: the curtain (RebuildCurtain) may still hold the same bitmap; it is let go with both.
            cover.setImageDrawable(null);
        };
        if (!animations || reducedMotion) remove.run();
        else cover.animate().alpha(0f).setDuration(220)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).withEndAction(remove).start();
    }

    /**
     * After Shuffle rebuilt Home: the previous screen lies under the tiles and fades out, so only the wallpaper
     * appears to change, softly, while everything else stays where it was.
     */
    private void crossfadeFromShuffle(Bitmap from) {
        if (!animations || reducedMotion) { from.recycle(); return; }
        ImageView fade = new ImageView(this);
        fade.setScaleType(ImageView.ScaleType.FIT_XY);
        fade.setImageBitmap(from);
        fade.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(fade, root.indexOfChild(root.findViewById(R.id.racePanel)),
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        long started = SystemClock.elapsedRealtime();
        Runnable waitForWallpaper = new Runnable() {
            @Override public void run() {
                if (isDestroyed()) {
                    root.removeView(fade);
                    fade.setImageDrawable(null);
                    from.recycle();
                    return;
                }
                boolean wallpaperReady = (wallpaperPlayer == null || !wallpaperPlayer.decoding())
                        && (remoteWallpaper == null || !remoteWallpaper.decoding())
                        && (videoWallpaper == null || !videoWallpaper.waitingForFirstFrame());
                long elapsed = SystemClock.elapsedRealtime() - started;
                if (!wallpaperReady && elapsed < REBUILD_COVER_MAX_MS) {
                    handler.postDelayed(this, 32);
                    return;
                }
                fade.animate().alpha(0f).setStartDelay(Math.max(0L, 300L - elapsed)).setDuration(1200)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                        .withEndAction(() -> {
                            root.removeView(fade);
                            fade.setImageDrawable(null);
                            from.recycle();
                        }).start();
            }
        };
        handler.post(waitForWallpaper);
    }

    /** compact_header_icons: the top-right icons are one control (see unifyHeaderFocus). */
    private boolean unifiedHeader;

    /**
     * compact_header_icons: the top-right icons take focus as one control. One capsule lights up around all of
     * them, Select opens the Control Center and a long press keeps the settings menu; the icons themselves no
     * longer take focus one by one (touch still reaches each of them).
     */
    private void unifyHeaderFocus(boolean scale) {
        LinearLayout bar = findViewById(R.id.topButtons);
        for (int i = 0; i < bar.getChildCount(); i++) {
            View icon = bar.getChildAt(i);
            icon.setFocusable(false);
            icon.setFocusableInTouchMode(false);
            icon.setOnFocusChangeListener(null);
            icon.setBackgroundColor(Color.TRANSPARENT);
        }
        unifiedHeader = true;
        bar.setFocusable(true);
        bar.setClickable(true);
        CompatApi.disableDefaultFocusHighlight(bar);
        bar.setBackgroundResource(R.drawable.header_group_bg);
        bar.setContentDescription(getString(R.string.desktop_control_center));
        bar.setOnClickListener(v -> QuickSettingsGlass.open(this));
        bar.setOnLongClickListener(v -> { showSettingsMenu(); return true; });
        bar.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                // Back to the dock tile Up came from, not wherever the focus finder lands.
                focusTile(singleRow ? lastFocused : lastFocused % COLUMNS);
                return true;
            }
            // Nothing beside or above the group: keep focus here instead of jumping to a far tile.
            return (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                    || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) && FocusBoundaryMotion.atBoundary();
        });
        if (scale) bar.setOnFocusChangeListener((view, focused) -> {
            view.setPivotX(view.getWidth() * 0.5f);
            view.setPivotY(view.getHeight() * 0.5f);
            view.animate().scaleX(focused ? 1.04f : 1f).scaleY(focused ? 1.04f : 1f)
                    .setDuration(reducedMotion ? Motion.REDUCED_MS : 160).start();
        });
    }

    /** top_bar_apps buttons, in bar order. */
    private final List<View> topAppButtons = new ArrayList<>();

    /**
     * Puts each top_bar_apps app in the top bar as a round pill with the app's own logo, left of the network pill.
     * The logo keeps its colours: the pill style's tint, which turns the other icons white, is cleared.
     */
    private void addTopBarApps(List<String> packages, Map<String, String> launchActions) {
        ViewGroup bar = findViewById(R.id.topButtons);
        PackageManager pm = getPackageManager();
        int size = Math.round(22 * density);
        for (String pkg : packages) {
            Intent launch = CompatApi.leanbackLaunch(pm, pkg);
            if (launch == null) launch = pm.getLaunchIntentForPackage(pkg);
            if (launch == null) continue;   // not installed, or disabled
            // Use the same configured launch_actions as tiles; retain the normal entry if unavailable.
            launch = LaunchActions.select(pkg, launchActions, launch, (targetPackage, action) -> {
                Intent custom = new Intent(action).setPackage(targetPackage);
                return pm.resolveActivity(custom, 0) != null ? custom : null;
            });
            Drawable logo;
            CharSequence label;
            try {
                ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
                label = info.loadLabel(pm);
                Drawable own;
                try { own = AppIcons.fit(info.loadIcon(pm)); }
                catch (RuntimeException | OutOfMemoryError unreadable) { own = pm.getDefaultActivityIcon(); }
                logo = own;
            } catch (PackageManager.NameNotFoundException e) {
                continue;
            }
            TextView button = (TextView) getLayoutInflater().inflate(R.layout.top_app_button, bar, false);
            // pillKeys finds the bar's ends by id: without one of its own, every app button would be an end.
            button.setId(View.generateViewId());
            logo.setBounds(0, 0, size, size);
            button.setCompoundDrawablesRelative(logo, null, null, null);
            CompatApi.compoundTint(button, null);
            button.setContentDescription(label);
            Intent target = launch;
            button.setOnClickListener(v -> open(new Intent(target)));
            // After the network pill and the VPN pill; the Hebrew bar runs the other way, so before both there.
            bar.addView(button, bar.indexOfChild(getResources().getBoolean(R.bool.rtl_menu_bar) ? btnVpn : btnWifi));
            topAppButtons.add(button);
        }
    }

    private void cancelPendingFocusScroll() {
        if (pendingFocusScroll != null) {
            grid.removeOnScrollListener(pendingFocusScroll);
            pendingFocusScroll = null;
            grid.stopScroll();
        }
    }

    private void focusTile(int position) {
        FocusBoundaryMotion.skip();
        cancelPendingFocusScroll();
        if (adapter.appCount() == 0) {
            firstTopButton().requestFocus();
            return;
        }
        final int pos = adapter.focusablePosition(Math.max(0, Math.min(position, adapter.appCount() - 1)));
        RecyclerView.ViewHolder vh = grid.findViewHolderForAdapterPosition(pos);
        if (vh != null) {
            View card = vh.itemView.findViewById(R.id.card);
            if (CompatApi.isDescendantOf(root, card)) {
                // Already focused (e.g. back from an app): no focus change fires, so restore the glass by hand.
                if (card.isFocused()) onTileFocused(pos, card);
                else card.requestFocus();
                return;
            }
        }
        // Not laid out yet: scroll there, then focus once the scroll settles (in one jump while Home settles).
        if (!Motion.animateHome(animations, reducedMotion) || settlingLayout) {
            grid.scrollToPosition(pos);
            grid.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                RecyclerView.ViewHolder h = grid.findViewHolderForAdapterPosition(pos);
                View card = h == null ? null : h.itemView.findViewById(R.id.card);
                if (CompatApi.isDescendantOf(root, card)) card.requestFocus();
            });
            return;
        }
        pendingFocusScroll = new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView rv, int newState) {
                if (newState != RecyclerView.SCROLL_STATE_IDLE) return;
                rv.removeOnScrollListener(this);
                if (pendingFocusScroll != this) return;
                pendingFocusScroll = null;
                RecyclerView.ViewHolder h = rv.findViewHolderForAdapterPosition(pos);
                View target = h != null ? h.itemView.findViewById(R.id.card) : rv.getChildAt(0);
                if (CompatApi.isDescendantOf(root, target)) target.requestFocus();
            }
        };
        grid.addOnScrollListener(pendingFocusScroll);
        grid.smoothScrollToPosition(pos);
    }

    // ---- top bar ---------------------------------------------------------------------------------

    /** Some TVs (Coocaa OS) set the network time without ACTION_TIME_CHANGED, so keep checking until it is valid. */
    private final Runnable clockCheck = this::updateClockVisibility;

    private void updateClockVisibility() {
        boolean valid = System.currentTimeMillis() >= TIME_VALID_AFTER_MS;
        clockBlock.setVisibility(valid && !editChromeShown ? View.VISIBLE : View.INVISIBLE);
        handler.removeCallbacks(clockCheck);
        if (valid) {
            updateGreeting();
        } else {
            handler.postDelayed(clockCheck, 1_000L);
        }
    }

    private void updateGreeting() {
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        int res;
        // Locale-specific day parts (app language on Android 13+).
        // Indonesian: Pagi 00-10, Siang 10-15, Sore 15-18, Malam 18-24.
        // Spain (es-ES) and Catalan: "Buenas tardes" into the evening; "Buenas noches" from 21.
        // Latin American Spanish (es-MX, es-AR, …) keeps the default hours: evening strings are also
        // «Buenas noches», and there «Buenas noches» from ~17 matches local use better than Spain's 21.
        Locale locale = CompatApi.locale(getResources().getConfiguration());
        String lang = locale.getLanguage();
        String country = locale.getCountry();
        if ("in".equals(lang) || "id".equals(lang)) {
            if (hour < 10) res = R.string.good_morning;
            else if (hour < 15) res = R.string.good_afternoon;
            else if (hour < 18) res = R.string.good_evening;
            else res = R.string.good_night;
        } else if (("es".equals(lang) && "ES".equals(country)) || "ca".equals(lang)) {
            if (hour < 6) res = R.string.good_night;
            else if (hour < 12) res = R.string.good_morning;
            else if (hour < 21) res = R.string.good_afternoon;
            else res = R.string.good_night;
        } else if ("da".equals(lang)) {
            // Danish day parts: "God morgen" until 11, then "God formiddag" to noon.
            if (hour < 5) res = R.string.good_night;
            else if (hour < 11) res = R.string.good_morning;
            else if (hour < 12) res = R.string.good_forenoon;
            else if (hour < 18) res = R.string.good_afternoon;
            else if (hour < 22) res = R.string.good_evening;
            else res = R.string.good_night;
        } else {
            if (hour < 5) res = R.string.good_night;
            else if (hour < 12) res = R.string.good_morning;
            else if (hour < 17) res = R.string.good_afternoon;
            else if (hour < 22) res = R.string.good_evening;
            else res = R.string.good_night;
        }
        String festiveGreeting = festive ? festival.greetingText(getResources()) : "";
        // An explicitly configured name takes precedence over compact header branding.
        boolean wantsHeaderLogo = getResources().getBoolean(R.bool.compact_header_icons) && greetingName.isEmpty();
        if (wantsHeaderLogo) {
            CharSequence logoText = headerLogoText();
            headerLogoShown = logoText instanceof Spanned;
            greeting.setAllCaps(false);
            // The logo image (mark and wordmark, white at about 64% opacity) sits quietly over any wallpaper;
            // if a stripped APK or firmware lacks the drawable, fall back to plain "GenTV" text without crashing.
            greeting.setText(logoText);
            if (!headerLogoShown) greeting.setTextColor(greetingColor);
            greeting.setContentDescription("GenTV");
        } else if (!festiveGreeting.isEmpty()) {
            headerLogoShown = false;
            greeting.setText(festiveGreeting);
            greeting.setTextColor(liftTowardsWhite(festival.accentColor(), 0.25f));
        } else {
            headerLogoShown = false;
            greeting.setText(greetingName.isEmpty() ? getString(res)
                    : getString(R.string.greeting_with_name, getString(res), greetingName));
            greeting.setTextColor(greetingColor);
        }
        if (shamsi) {
            try { shamsiDate.setText(Shamsi.today(getResources())); }
            catch (android.content.res.Resources.NotFoundException missing) { shamsiDate.setVisibility(View.GONE); }
        }
        if (lunar) {
            try { lunarDate.setText(Lunar.today(getResources(), lunarOffset)); }
            catch (android.content.res.Resources.NotFoundException missing) { lunarDate.setVisibility(View.GONE); }
        }
    }

    // ---- race-weekend panel (a theme's race_calendar) -----------------------------------------------

    private static final int RACE_RED = 0xFFFF3B2F;

    /**
     * Shows or hides the race-weekend panel for this minute. Text only, set once a minute with the clock:
     * nothing animates, so the panel costs the GPU nothing between ticks.
     */
    private void updateRace() {
        // an empty calendar (a theme without race_calendar, or a reset) hides a panel the last theme showed
        RaceWeekend.State s = raceCalendar.isEmpty() ? null : RaceWeekend.at(raceCalendar, java.time.Instant.now());
        if (s == null) {
            racePanel.setVisibility(View.GONE);
            return;
        }
        RaceWeekend.Race race = s.race;
        raceKicker.setText(race.place.isEmpty()
                ? getString(R.string.race_kicker_no_place, race.round, race.shortName())
                : getString(R.string.race_kicker, race.round, race.shortName(), race.place));

        if (s.live != null) {
            SpannableString live = new SpannableString("\u25CF  " + getString(R.string.race_live, s.live.title(getResources())));
            live.setSpan(new android.text.style.ForegroundColorSpan(RACE_RED), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            raceHeadline.setText(live);
        } else if (s.next != null) {
            String in = RaceWeekend.countdown(getResources(), s.untilNext);
            raceHeadline.setText(s.next.isRace() ? getString(R.string.race_lights_out, in)
                    : getString(R.string.race_next, s.next.title(getResources()), in));
        } else {
            raceHeadline.setText(R.string.race_finished);
        }

        // FP1 FRI 11:00 PM   FP2 SAT 2:30 AM ...: done sessions fade, the live one is red, the next one bright.
        java.time.format.DateTimeFormatter when = java.time.format.DateTimeFormatter.ofPattern(
                android.text.format.DateFormat.is24HourFormat(this) ? "EEE HH:mm" : "EEE h:mm a", Locale.getDefault())
                .withZone(java.time.ZoneId.systemDefault());
        android.text.SpannableStringBuilder row = new android.text.SpannableStringBuilder();
        for (int i = 0; i < race.sessions.size(); i++) {
            RaceWeekend.Session session = race.sessions.get(i);
            if (i > 0) row.append("     ");
            int start = row.length();
            row.append(session.shortName(getResources())).append("  ").append(when.format(session.start).toUpperCase(Locale.getDefault()));
            int color;
            switch (s.statuses.get(i)) {
                case DONE: color = 0x47FFFFFF; break;
                case LIVE: color = RACE_RED; break;
                case NEXT: color = 0xFFFFFFFF; break;
                default: color = 0x99FFFFFF;
            }
            row.setSpan(new android.text.style.ForegroundColorSpan(color), start, row.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        raceSessions.setText(row);
        racePanel.setVisibility(View.VISIBLE);
    }

    private void refreshPillsAfterNextDraw() {
        root.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                root.getViewTreeObserver().removeOnPreDrawListener(this);
                // Posted from inside the frame's traversal, so it runs after that frame is drawn. A post straight
                // from onResume would run first: the frame is only scheduled after onResume returns.
                handler.post(() -> {
                    if (isDestroyed()) return;
                    updateWifiLabel();
                    updateInputsButton();
                });
                return true;
            }
        });
        root.invalidate();   // a resume that changes nothing on screen still draws once, so the refresh runs
    }

    /** Shows the Wi-Fi network name on the button when we can read it, otherwise the connection type. */
    void updateWifiLabel() {
        String text = getString(R.string.wifi);
        boolean vpn = false, online = false, validated = false;
        int icon = R.drawable.ic_wifi;
        // The diya's flame: 0 is out (offline), 1 to 4 follow the Wi-Fi signal, Ethernet burns steady at 4.
        int flame = 0;
        boolean steady = false;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            boolean wifi = false, ethernet = false;
            if (Build.VERSION.SDK_INT < 21) {
                android.net.NetworkInfo active = cm != null ? cm.getActiveNetworkInfo() : null;
                online = active != null && active.isConnected();
                // Older Android has no network-validation signal; show link state instead.
                validated = online;
                wifi = online && active.getType() == ConnectivityManager.TYPE_WIFI;
                ethernet = online && active.getType() == ConnectivityManager.TYPE_ETHERNET;
            } else {
                // All networks, not just the active one: with a VPN up the active network is the VPN itself.
                for (Network net : cm != null ? cm.getAllNetworks() : new Network[0]) {
                    NetworkCapabilities caps = cm.getNetworkCapabilities(net);
                    if (caps == null) continue;
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                        vpn = true;
                        continue;
                    }
                    if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue;
                    online = true;
                    // Android reached the internet through it; a captive portal stays unvalidated until login.
                    if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) validated = true;
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) ethernet = true;
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) wifi = true;
                }
            }
            if (!online) {
                text = getString(R.string.offline);
                vpn = false;
            } else if (ethernet) {
                text = getString(R.string.ethernet);
                icon = R.drawable.ic_ethernet;
                flame = 4;
                steady = true;
            } else if (wifi) {
                WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                WifiInfo info = wm != null ? wm.getConnectionInfo() : null;
                String ssid = info != null ? info.getSSID() : null;
                flame = info != null ? Math.max(1, Math.min(4, WifiManager.calculateSignalLevel(info.getRssi(), 5))) : 3;
                if (ssid != null) {
                    ssid = ssid.replace("\"", "").trim();
                    if (!ssid.isEmpty() && !ssid.contains("unknown") && !ssid.equals("0x")) text = ssid;
                }
            }
        } catch (Exception ignored) {
        }
        // With a VPN app configured, a VPN that is down matters too: show a red "VPN off" capsule then.
        boolean vpnDown = !vpn && online && !vpnApp.isEmpty();
        if (vpnPill) updateVpnPill(vpn);
        if ((vpn || vpnDown) && !vpnPill) {
            // Network name, then the green lock-and-VPN (or red "VPN off") capsule drawn in place of the word.
            String badge = getString(vpn ? R.string.vpn : R.string.vpn_off);
            VpnBadge span = new VpnBadge(vpn ? CompatApi.drawable(this, R.drawable.ic_lock) : null, density);
            // The pill has a maximum width and ellipsizes at the end, which would cut the badge off after
            // a long network name, so shorten the name to whatever room the badge leaves. The Wi-Fi icon and its
            // gap are counted by hand: until the pill has a resolved layout direction (the first call, from
            // onResume, runs before that) getTotalPaddingStart/End leave the compound drawables out, which
            // left the name about 31dp too much room and the badge cut off.
            TextPaint paint = btnWifi.getPaint();
            Drawable[] compound = btnWifi.getCompoundDrawablesRelative();
            int iconRoom = compound[0] != null ? compound[0].getIntrinsicWidth() + btnWifi.getCompoundDrawablePadding() : 0;
            float room = btnWifi.getMaxWidth() - btnWifi.getPaddingStart() - btnWifi.getPaddingEnd() - iconRoom
                    - span.getSize(paint, badge, 0, badge.length(), null) - paint.measureText(" ") - 2 * density;
            String name = TextUtils.ellipsize(text, paint, Math.max(0, room), TextUtils.TruncateAt.END).toString();
            // A long badge ("VPN отключён") can leave room for a stub like "MT…", which says nothing and, after
            // rounding, can push the badge itself out of the pill. Show the badge alone then. On Ethernet the
            // icon already names the link, and "Ethernet" cut to "Ethe…" or not depended on the font size (#961),
            // so Ethernet always shows the icon and the badge alone.
            // The space stays even then: a line holding only the span gets no font metrics and collapses.
            boolean stub = name.length() < text.length() && name.length() < 5;
            text = stub || icon == R.drawable.ic_ethernet ? "" : name;
            SpannableString label = new SpannableString(text + " " + badge);
            label.setSpan(span, text.length() + 1, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (!TextUtils.equals(btnWifi.getText(), label)) btnWifi.setText(label);
        } else if (!TextUtils.equals(btnWifi.getText(), text)) {
            btnWifi.setText(text);
        }
        if (compactHeaderIcons) {
            btnWifi.setCompoundDrawablesRelativeWithIntrinsicBounds(new NetworkStatusDrawable(density,steady,online,validated,flame),null,null,null);
            CompatApi.compoundTint(btnWifi, null);
        }
        if (wifiIconOnly) {
            btnWifi.setContentDescription(btnWifi.getText());
            btnWifi.setText(null);
        }
        if (compactHeaderIcons) {
            btnWifi.setContentDescription(text + (online && !validated ? ", no internet" : ""));
        } else if (festive && diya != null) {
            if (online && flame == 0) flame = 3;   // online some other way (cellular, USB tethering)
            diya.setSteady(steady);
            diya.setFlame(flame);
        } else {
            if (icon != wifiIcon) {
                wifiIcon = icon;
                btnWifi.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0);
            }
            ColorStateList tint = online ? wifiOnlineTint : wifiPlainTint;
            // wifi_status_warnings: orange while connected but not validated (a captive portal), red while offline.
            if (wifiNoInternetTint != null) tint = !online ? wifiOfflineTint : validated ? wifiOnlineTint : wifiNoInternetTint;
            if (wifiOnlineTint != null && (Build.VERSION.SDK_INT < 23 || btnWifi.getCompoundDrawableTintList() != tint)) {
                CompatApi.compoundTint(btnWifi, tint);
            }
        }
    }

    /** config.xml icon_only_buttons. */
    private boolean compactHeaderIcons;
    private InputSignalDrawable inputSignal;
    private boolean headerResumed;
    private final android.content.BroadcastReceiver signalReceiver = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { updateWifiLabel(); }
    };
    private boolean iconOnlyButtons;
    /** config.xml top_menu: Inputs, Wi-Fi and Settings folded into one gear. */
    private boolean topMenu;
    /** show_inputs_pill as configured: top_menu clears showInputsPill, so its Inputs row reads this. */
    private boolean showInputsMenuRow = true;
    private boolean launcherSettingsButton;
    /** icon_only_buttons without wifi_label_width: the Wi-Fi pill shows no network name. */
    private boolean wifiIconOnly;
    /** config.xml wifi_status_color: the Wi-Fi icon's green while online and its usual pill colours; null while off. */
    /** The grid's and the hero's own side padding (activity_main.xml), before a closer tile spacing adds to it. */
    private int gridBaseLeft, gridBaseRight, heroBaseLeft, heroBaseRight;
    private ColorStateList wifiOnlineTint, wifiPlainTint;
    /** wifi_status_warnings (with wifi_status_color): orange without internet, red offline; null while off. */
    private ColorStateList wifiNoInternetTint, wifiOfflineTint;
    /** The open library came from the VPN pill (vpn_pill, no VPN app): closing it returns there while the pill still shows. */
    private boolean libraryFromVpnPill;

    /** Height of the header logo image: 0.8 of the size whose letters matched the former 26.4sp bold wordmark. */
    private static final float HEADER_LOGO_HEIGHT_DP = 20f;
    /** The logo's letters end this far above the image's bottom (the mark hangs below them): 14 of 107 px. */
    private static final float HEADER_LOGO_BASELINE_FROM_BOTTOM = 14f / 107f;
    private CharSequence headerLogo;
    /** The greeting currently shows the header logo rather than text. */
    private boolean headerLogoShown;

    /** "GenTV" drawn as the logo image; falls back to plain text when firmware cannot load the drawable. */
    private CharSequence headerLogoText() {
        if (headerLogo != null) return headerLogo;
        Drawable logo;
        try {
            logo = CompatApi.drawable(this, R.drawable.gentv_header_logo);
        } catch (android.content.res.Resources.NotFoundException missing) {
            android.util.Log.w("GenTV", "Header logo drawable unavailable, using text fallback", missing);
            return "GenTV";
        }
        if (logo == null || logo.getIntrinsicWidth() <= 0 || logo.getIntrinsicHeight() <= 0) return "GenTV";
        int h = Math.round(HEADER_LOGO_HEIGHT_DP * density);
        int w = Math.round((float) h * logo.getIntrinsicWidth() / logo.getIntrinsicHeight());
        logo.setBounds(0, 0, w, h);
        SpannableString text = new SpannableString("GenTV");
        text.setSpan(new android.text.style.ImageSpan(logo, android.text.style.ImageSpan.ALIGN_BOTTOM),
                0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        headerLogo = text;
        return text;
    }

    private void alignCompactHeaderIcons() {
        View row=findViewById(R.id.topButtons);
        if(row.getHeight()==0) return;
        float inkBottom;
        if (headerLogoShown && greeting.getLayout() != null) {
            // ALIGN_BOTTOM puts the image's bottom on the line's bottom.
            float imageBottom = greeting.getTotalPaddingTop() + greeting.getLayout().getLineBottom(0);
            inkBottom = imageBottom - HEADER_LOGO_BASELINE_FROM_BOTTOM * Math.round(HEADER_LOGO_HEIGHT_DP * density);
        } else {
            android.graphics.Rect ink=new android.graphics.Rect();
            greeting.getPaint().getTextBounds("GenTV",0,5,ink);
            inkBottom=greeting.getBaseline()+ink.bottom;
        }
        float glyphBottomFromCenter=(24.5f/28f-0.5f)*Math.round(18.2f*density);
        // Move the fixed-size row, never its children's padding: negative padding feeds back
        // into TextView measurement and makes the focused background oscillate.
        int margin=Math.round(greeting.getHeight()-inkBottom-row.getHeight()/2f+glyphBottomFromCenter);
        RelativeLayout.LayoutParams params=(RelativeLayout.LayoutParams)row.getLayoutParams();
        if(params.bottomMargin!=margin) {params.bottomMargin=margin;row.setLayoutParams(params);}
    }

    /** Turns a labelled top pill into the round TopButtonIcon shape: no text, the icon centred by even padding. */
    private void makeIconOnly(TextView pill) {
        pill.setContentDescription(pill.getText());
        pill.setText(null);
        pill.setMaxWidth(Integer.MAX_VALUE);
        int pad = Math.round(10 * density);
        pill.setPaddingRelative(pad, 0, pad, 0);
        pill.setCompoundDrawablePadding(0);
        pill.getLayoutParams().width = Math.round(42 * density);
    }

    // ---- festive skin ------------------------------------------------------------------------------

    /**
     * Swaps the pill icons for the festival's: a bell for Inputs that swings when focused, a diya for the
     * network whose flame follows the connection, and a marigold for Settings that turns when focused.
     */
    private void applyFestiveSkin(TextView inputs, TextView settings) {
        bell = new BellDrawable(density);
        marigold = new MarigoldDrawable(density);
        diya = new DiyaDrawable(density);
        bell.setReducedMotion(reducedMotion);
        marigold.setReducedMotion(reducedMotion);
        diya.setReducedMotion(reducedMotion);
        setFestiveIcon(inputs, bell);
        setFestiveIcon(btnWifi, diya);
        setFestiveIcon(settings, marigold);
        addFocusAction(inputs, bell::ring);
        addFocusAction(settings, marigold::turn);
    }

    private static void setFestiveIcon(TextView pill, Drawable icon) {
        // The pills tint their icons to follow focus; the festive ones keep their own colours.
        CompatApi.compoundTint(pill, null);
        pill.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null);
    }

    /** Runs {@code action} when the view gains focus, keeping any focus listener it already had. */
    private static void addFocusAction(View view, Runnable action) {
        View.OnFocusChangeListener previous = view.getOnFocusChangeListener();
        view.setOnFocusChangeListener((v, focused) -> {
            if (previous != null) previous.onFocusChange(v, focused);
            if (focused) action.run();
        });
    }

    private void playPetalShower() {
        if (isFinishing() || isDestroyed()) return;
        PetalShowerView shower = new PetalShowerView(this);
        root.addView(shower, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        shower.play(60, 2200, () -> root.removeView(shower));
    }

    private static int liftTowardsWhite(int argb, float amount) {
        int r = (argb >> 16) & 0xFF, g = (argb >> 8) & 0xFF, b = argb & 0xFF;
        r += (int) ((255 - r) * amount);
        g += (int) ((255 - g) * amount);
        b += (int) ((255 - b) * amount);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /**
     * The network pill opens the VPN app when one is configured and installed, otherwise Wi-Fi settings. With
     * vpn_pill the VPN app has its own pill, so this one always opens Wi-Fi settings.
     */
    private void openNetworkPill() {
        ProductEvents.send(this, "top_bar", "item", "network");
        Intent i = vpnPill ? null : vpnAppIntent();
        if (i != null) open(i);
        else openSystemSettings(Settings.ACTION_WIFI_SETTINGS);
    }

    /** vpn_app's launch intent, or null when none is set or it is not installed. */
    private Intent vpnAppIntent() {
        if (vpnApp.isEmpty()) return null;
        Intent i = CompatApi.leanbackLaunch(getPackageManager(), vpnApp);
        return i != null ? i : getPackageManager().getLaunchIntentForPackage(vpnApp);
    }

    /**
     * vpn_pill: the VPN app, where it is switched on and off. Without one installed, the App library to pick from, or
     * Android's VPN settings when the theme turned the library off.
     */
    private void openVpnPill() {
        ProductEvents.send(this, "top_bar", "item", "vpn");
        Intent i = vpnAppIntent();
        if (i != null || !appLibraryEnabled) {
            if (i != null) open(i);
            else openSystemSettings(Settings.ACTION_VPN_SETTINGS);
            return;
        }
        openVpnLibrary();
        libraryFromVpnPill = true;
    }

    /** vpn_pill: the whole pill solid green with a lock while a VPN is up, solid red "VPN off" while it is not. */
    private void updateVpnPill(boolean vpn) {
        int state = VpnBadge.pillState(vpn, vpnAppIntent() != null);
        if (state == VpnBadge.PILL_HIDDEN) {
            if (btnVpn.getVisibility() == View.GONE) return;
            boolean focused = btnVpn.hasFocus();
            btnVpn.setVisibility(View.GONE);
            if (focused) (btnWifi.getVisibility() == View.VISIBLE ? btnWifi : firstTopButton()).requestFocus();
            return;
        }
        if (state != vpnPillState) {
            vpnPillState = state;
            boolean up = state == VpnBadge.PILL_UP;
            // Dark ink on green, white on red, focused or not: the white focus ring is drawn by the background.
            ColorStateList ink = ColorStateList.valueOf(up ? VpnBadge.INK : VpnBadge.INK_OFF);
            btnVpn.setText(up ? R.string.vpn : R.string.vpn_off);
            btnVpn.setTextColor(ink);
            btnVpn.setBackground(VpnBadge.pillBackground(up, density));
            btnVpn.setCompoundDrawablesRelativeWithIntrinsicBounds(up ? R.drawable.ic_lock : 0, 0, 0, 0);
            CompatApi.compoundTint(btnVpn, ink);
        }
        btnVpn.setVisibility(View.VISIBLE);
    }

    private void openSystemSettings(String action) {
        if (childLock.showIfLocked()) return;
        TvMetrics.action(this, "open_settings");
        SystemSettings.open(this, action);
    }

    /** Hides the Inputs pill when it would have nothing to list: streaming boxes have no HDMI-in, AV or tuner. */
    void updateInputsButton() {
        boolean any = liveTvIntent() != null || !sourcePanelService.isEmpty()
                || (coocaaSources && !CoocaaSources.list(this).isEmpty());
        boolean connected = false;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            boolean legacyPicker = showInputsPill && (LegacyXiaomiInputs.available(this)
                    || new FirmwareInputRoutes(this).hasMstarInputPicker());
            updateInputIndicator(any || (!compactHeaderIcons && !DeviceNativeRoutes.legacyLetvMenu(this).isEmpty()),
                    false, legacyPicker);
            return;
        }
        TvInputManager tim = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
        boolean frameworkInputs = false;
        if (tim != null) {
            try {
                for (TvInputInfo info : tim.getTvInputList()) {
                    if (info.isPassthroughInput() && !InputSources.hiddenByFirmware(Build.MODEL, info.getId())
                            && !(Build.VERSION.SDK_INT >= 24 && info.isHidden(this))) {
                        frameworkInputs = true;
                        any = true;
                        if (info.getType() == TvInputInfo.TYPE_HDMI
                                && tim.getInputState(info.getId()) == TvInputManager.INPUT_STATE_CONNECTED) connected = true;
                    }
                }
            } catch (RuntimeException ignored) { /* Vendor panel and tuner remain usable. */ }
        }
        if (!frameworkInputs && sourcePanelService.isEmpty()) {
            int[] states = PhilipsHdmiSources.states(this);
            any |= states.length > 0;
            for (int state : states) connected |= state == TvInputManager.INPUT_STATE_CONNECTED;
        }
        updateInputIndicator(any, connected, false);
    }

    /** The compact header can expose a legacy picker even when port connection state is unavailable. */
    private void updateInputIndicator(boolean any, boolean connected, boolean legacyPicker) {
        boolean visible = InputSources.inputButtonVisible(compactHeaderIcons, any, connected, legacyPicker);
        btnInputs.setVisibility(showInputsPill && visible ? View.VISIBLE : View.GONE);
        btnInputs.setContentDescription(getString(
                compactHeaderIcons && !legacyPicker ? R.string.hdmi_connected : R.string.inputs));
        if (inputSignal != null) {
            if (showInputsPill && connected && headerResumed && !reducedMotion
                    && CompatApi.animatorsEnabled()) inputSignal.start();
            else inputSignal.stop();
        }
    }

    /** Settings can request inputs even when the optional header button is hidden. */
    private View inputsAnchor() {
        return !topMenu && btnInputs.getVisibility() == View.VISIBLE
                ? btnInputs : findViewById(R.id.btnSettings);
    }

    private final Runnable startupApp = this::openLiveTvAfterBoot;
    private int startupRetries;

    /** Resume and focus can arrive in either order after Direct Boot. Coalesce them on the main queue. */
    private void scheduleStartupApp() {
        handler.removeCallbacks(startupApp);
        handler.post(startupApp);
    }

    private void openLiveTvAfterBoot() {
        if (waitingForUnlock || !headerResumed || !hasWindowFocus() || isFinishing() || isDestroyed()
                || homeRebuildPending || ChildLock.locked(this)) return;
        SharedPreferences choices = getSharedPreferences(Config.SETTINGS_NAME, MODE_PRIVATE);
        String app = choices.getString(OpenOnStart.KEY, "");
        if (app.isEmpty() && (choices.contains(OpenOnStart.KEY) || !bootToLiveTv)) return;
        SharedPreferences prefs = getSharedPreferences(OpenOnStart.BOOT_PREFS, MODE_PRIVATE);
        String target = app.isEmpty() ? liveTvPkg : app;
        OpenOnStart.Boot boot = OpenOnStart.current(this);
        OpenOnStart.Decision decision = boot.decision(prefs, target, getPackageName());
        if (decision == OpenOnStart.Decision.HANDLED) return;
        Intent launch = decision == OpenOnStart.Decision.WAIT ? null
                : app.isEmpty() ? liveTvIntent() : OpenOnStart.intent(getPackageManager(), app);
        if (launch == null) {
            // Both the boot signals and package scanning can lag unlock.
            if (startupRetries < 3) handler.postDelayed(startupApp, 1000L << startupRetries++);
            return;
        }
        // A failed resolution or rejected start must leave this boot eligible. Commit synchronously
        // after Android accepts the launch, before a low-memory TV can reclaim the paused launcher.
        if (open(launch) && !boot.mark(prefs).commit()) {
            android.util.Log.w("GenTV.Home", "Could not persist startup app launch");
        }
    }

    /** The Live TV app's launch intent: its leanback entry point, or the configured action if it has none. */
    private Intent liveTvIntent() {
        if (liveTvPkg.isEmpty()) return null;
        Intent i = CompatApi.leanbackLaunch(getPackageManager(), liveTvPkg);
        if (i != null || liveTvAction.isEmpty()) return i;
        Intent byAction = new Intent(liveTvAction).setPackage(liveTvPkg);
        try { return getPackageManager().resolveActivity(byAction, 0) != null ? byAction : null; }
        catch (RuntimeException unavailable) { return null; }
    }

    /** The TV's own source-selection panel, for TVs that have no TvInputManager (TCL Android TV 9): a
     *  service, or an activity on sets whose panel is a dialog (BYINTEK U4's QuickSourceActivity). */
    private boolean launchConfiguredSourcePanel() {
        HisenseFirmware.inputOpened();
        Intent i = new Intent(sourcePanelAction);
        ComponentName c = ComponentName.unflattenFromString(sourcePanelService);
        if (c != null) i.setComponent(c);
        int eq = sourcePanelExtra.indexOf('=');
        if (eq > 0) {
            String key = sourcePanelExtra.substring(0, eq).trim();
            String value = sourcePanelExtra.substring(eq + 1).trim();
            try {
                i.putExtra(key, Integer.parseInt(value));
            } catch (NumberFormatException ignored) {
                i.putExtra(key, value);
            }
        }
        if (SystemSettings.tryLaunch(this, i, this::startExternalActivity)) return true;
        try {
            return startService(i) != null;
        } catch (RuntimeException failure) {
            android.util.Log.w("GenTV.DeviceRoutes", "Configured source panel failed " + c, failure);
            return false;
        }
    }

    private boolean openNativeInputPicker() {
        return openNativeInputPicker(true);
    }

    private boolean openNativeInputPicker(boolean tryLetvManager) {
        if (childLock.showIfLocked()) return true;
        boolean opened = DeviceNativeRoutes.openInputPicker(this, this::startExternalActivity, tryLetvManager);
        if (opened) HisenseFirmware.inputOpened();
        return opened;
    }

    private boolean open(Intent i) {
        if (childLock.showIfLocked()) return false;
        TvMetrics.action(this, Intent.ACTION_MAIN.equals(i.getAction()) ? "launch_app" : "open_settings");
        try {
            startExternalActivity(i);
            return true;
        } catch (RuntimeException e) {
            android.util.Log.w("GenTV.Home", "Could not open " + i.getAction() + " " + i.getComponent(), e);
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    private void startExternalActivity(Intent intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        DesktopGuard.allowIntent(this, intent);
        startActivity(intent);
    }

    /** `input_sources` in config.xml or a theme: "HW5=23" maps the framework input whose id ends in /HW5 to a vendor
     *  source number; "HW8=-" leaves that input out of the Inputs menu (a port the board reports but the set
     *  does not have). Returns the number, -1 for a left-out input, or null when the input is not listed. */
    private Integer mappedSource(String inputId) {
        return InputSources.mapped(inputSources, inputId);
    }

    /** Switches to a passthrough input (HDMI, AV). An input mapped in `input_sources` is opened by sending
     *  `input_action` with its source number as the int extra "input" (Xiaomi China firmware, whose tvplayer
     *  answers com.xiaomi.mitv.tvplayer.EXTSRC_PLAY and nothing else). Otherwise the standard way is
     *  ACTION_VIEW on its channel URI, which the Live TV app handles; where nothing takes that, the
     *  configured `input_action` is sent with the same URI instead (XGIMI's HDMI player only answers
     *  com.xgimi.action.hdmiPlayer). With `input_uri_scheme` set (YaOS: live-tv) the same URI goes out
     *  with that scheme and no MIME type. A player guarded by a permission this build does not declare
     *  throws SecurityException, which used to take Home down with it (YaOS before the manifest asked
     *  for ACCESS_TV_SOURCE). */
    void openPinnedInput(String id) {
        org.json.JSONObject profile = DesktopStore.inputSettings(this);
        String target = DesktopInputs.target(profile, id);
        if (!DesktopInputs.list(this).containsKey(target)) { showInputs(); return; }
        openInput(target);
    }

    private void openInput(String inputId) {
        if (Build.VERSION.SDK_INT < 21) {
            showInputs();
            return;
        }
        if (childLock.showIfLocked()) return;
        TvMetrics.action(this, "switch_input");
        HisenseFirmware.inputOpened();
        // A CEC device is a child input of its HDMI port; the vendor source number belongs to the port
        // (MiTV-MFFU0). Only that lookup uses the parent: the generic path below still opens the child.
        String sourceId = inputId;
        CharSequence sourceLabel = null;
        boolean hdmi = false;
        boolean droidLogicHdmi = false;
        TvInputManager tim = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
        if (tim != null) {
            try {
                TvInputInfo info = tim.getTvInputInfo(inputId);
                if (info != null) {
                    hdmi = info.getType() == TvInputInfo.TYPE_HDMI;
                    String parentId = info.getParentId();
                    if (parentId != null) sourceId = parentId;
                    if (sourceId.startsWith("com.droidlogic.tvinput/")) {
                        TvInputInfo port = parentId == null ? info : tim.getTvInputInfo(parentId);
                        droidLogicHdmi = port != null && port.getType() == TvInputInfo.TYPE_HDMI;
                        if (droidLogicHdmi) sourceLabel = port.loadLabel(this);
                    }
                }
            } catch (RuntimeException ignored) {
            }
        }
        Integer source = mappedSource(sourceId);
        if (sourceLabel != null && !Integer.valueOf(-1).equals(source)) {
            Integer firmwareSource = DeviceNativeRoutes.xiaomiDroidLogicSource(this, sourceId, sourceLabel);
            if (firmwareSource != null
                    && DeviceNativeRoutes.openXiaomiHdmi(this, firmwareSource, this::startExternalActivity)) return;
        }
        if (source != null && source >= 0 && !inputAction.isEmpty()) {
            if (startInputActivity(new Intent(inputAction).putExtra("input", source.intValue()))) return;
        }
        if (droidLogicHdmi && !Integer.valueOf(-1).equals(source) && HaierYunOs.matches(this)
                && SystemSettings.trySystemActivity(this, HaierYunOs.hdmi(sourceId), this::startExternalActivity)) return;
        Uri uri = TvContract.buildChannelUriForPassthroughInput(inputId);
        Intent view = (inputUriScheme.isEmpty()
                ? new Intent(Intent.ACTION_VIEW).setDataAndType(uri, "vnd.android.cursor.item/channel")
                : new Intent(Intent.ACTION_VIEW, uri.buildUpon().scheme(inputUriScheme).build()))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        // Aim it at the TV app first: apps installed later (a streaming app, a file manager) can claim the same
        // channel URI too, and with two or more handlers Android shows a chooser instead of the input (WhaleOS).
        if (!liveTvPkg.isEmpty()) {
            if (startInputActivity(new Intent(view).setPackage(liveTvPkg))) return;
        }
        if (hdmi && DeviceNativeRoutes.openXgimiHdmi(this, inputId, this::startExternalActivity)) return;
        if (hdmi && DeviceNativeRoutes.openDroidLogicHdmi(this, inputId, this::startExternalActivity)) return;
        if (inputUriScheme.isEmpty()) {
            if (DeviceNativeRoutes.openPassthrough(this, view, this::startExternalActivity)) return;
        } else if (startInputActivity(view)) return;
        if (!inputAction.isEmpty()
                && startInputActivity(new Intent(inputAction).setDataAndType(uri, "vnd.android.cursor.item/channel"))) {
            return;
        }
        if (!openNativeInputPicker()) {
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
        }
    }

    private boolean startInputActivity(Intent intent) {
        try {
            startExternalActivity(intent);
            return true;
        } catch (RuntimeException failure) {
            android.util.Log.w("GenTV.DeviceRoutes", "Input launch failed " + intent.getAction()
                    + " " + intent.getPackage(), failure);
            return false;
        }
    }

    private void showInputs() {
        showInputs(getCurrentFocus());
    }

    private void showInputs(View entry) {
        TvMetrics.action(this, "open_inputs");
        if (childLock.showIfLocked()) return;
        if (Build.VERSION.SDK_INT >= 21) showModernInputs(entry == null ? inputsAnchor() : entry);
        else showLegacyInputs();
    }

    private void showLegacyInputs() {
        List<FirmwareInputRoutes.LetvSource> letvSources = DeviceNativeRoutes.legacyLetvMenu(this);
        if (!letvSources.isEmpty()) {
            String[] labels = new String[letvSources.size()];
            for (int index = 0; index < labels.length; index++) {
                FirmwareInputRoutes.LetvSource source = letvSources.get(index);
                labels[index] = source.labelRes == 0 ? source.label : getString(source.labelRes);
            }
            dismissInputShelf();
            DialogSlot.show(this, sourceInputsDialog,
                    GlassOptionsDialog.create(this, getText(R.string.inputs), labels, index -> {
                        if (childLock.showIfLocked()) return;
                        String port = letvSources.get(index).port;
                        if (DeviceNativeRoutes.openLetvInputs(this, this::startExternalActivity, port)) {
                            HisenseFirmware.inputOpened();
                        } else {
                            openLegacyInputFallback(port != null);
                        }
                    }));
            return;
        }
        List<CoocaaSources.Source> olderSources = availableCoocaaInputs();
        if (!olderSources.isEmpty()) {
            showCoocaaInputs(olderSources, () -> openLegacyInputFallback(false));
            return;
        }
        if (!sourcePanelService.isEmpty() && launchConfiguredSourcePanel()) {
            dismissInputShelf();
            return;
        }

        List<LegacyXiaomiInputs.Source> xiaomiSources = LegacyXiaomiInputs.menu(this);
        if (xiaomiSources.isEmpty()) {
            openLegacyInputFallback(false);
            return;
        }
        String[] labels = new String[xiaomiSources.size()];
        for (int index = 0; index < labels.length; index++) {
            LegacyXiaomiInputs.Source source = xiaomiSources.get(index);
            labels[index] = source.labelRes == 0 ? source.label : getString(source.labelRes);
        }
        dismissInputShelf();
        DialogSlot.show(this, sourceInputsDialog,
                GlassOptionsDialog.create(this, getText(R.string.inputs), labels, index -> {
                    if (childLock.showIfLocked()) return;
                    Intent target = xiaomiSources.get(index).intent();
                    if (SystemSettings.trySystemActivity(this, target, this::startExternalActivity)) {
                        HisenseFirmware.inputOpened();
                    } else {
                        openLegacyInputFallback(false);
                    }
                }));
    }

    private void openLegacyInputFallback(boolean tryLetvManager) {
        if (openNativeInputPicker(tryLetvManager)) {
            dismissInputShelf();
            return;
        }
        Intent tuner = liveTvIntent();
        if (tuner != null && startInputActivity(tuner)) {
            dismissInputShelf();
            return;
        }
        showNoInputsToast();
    }

    @android.annotation.TargetApi(21)
    private void showModernInputs(View entry) {
        // The configured BYINTEK panel takes priority over framework ports it does not actually have.
        List<CoocaaSources.Source> coocaa = availableCoocaaInputs();
        Intent liveTv = liveTvIntent();
        boolean configured = !sourcePanelService.isEmpty();
        boolean preferConfigured = configured && coocaa.isEmpty() && liveTv == null;
        InputEntryRoutes.Result result = InputEntryRoutes.open(
                () -> preferConfigured && launchConfiguredSourcePanel(),
                this::showPhilipsInputs,
                () -> showCoocaaInputs(coocaa, this::showInputUnavailable),
                () -> configured && !preferConfigured && launchConfiguredSourcePanel(),
                this::openNativeInputPicker,
                () -> showFrameworkInputs(entry, liveTv));
        switch (result) {
            case OPENED: dismissInputShelf(); break;
            case NO_INPUTS_TOAST: showNoInputsToast(); break;
            case SHELF: break;
        }
    }

    private List<CoocaaSources.Source> availableCoocaaInputs() {
        return coocaaSources ? CoocaaSources.list(this) : Collections.emptyList();
    }

    private boolean showPhilipsInputs() {
        int[] states = PhilipsHdmiSources.states(this);
        if (states.length == 0) return false;
        String[] labels = new String[states.length];
        for (int index = 0; index < states.length; index++) {
            String port = "HDMI " + (index + 1);
            switch (InputShelfSnapshot.State.fromInputState(states[index])) {
                case CONNECTED: labels[index] = port + " · " + getString(R.string.connected); break;
                case STANDBY: labels[index] = port + " · " + getString(R.string.standby); break;
                case DISCONNECTED: labels[index] = port + " · " + getString(R.string.input_shelf_disconnected); break;
                default: labels[index] = port;
            }
        }
        dismissInputShelf();
        return DialogSlot.show(this, sourceInputsDialog,
                GlassOptionsDialog.create(this, getText(R.string.inputs), labels, index -> {
                    if (childLock.showIfLocked()) return;
                    TvMetrics.action(this, "switch_input");
                    if (!PhilipsHdmiSources.open(this, index + 1)) showInputUnavailable();
                }));
    }

    private boolean showCoocaaInputs(List<CoocaaSources.Source> sources, Runnable onFailure) {
        if (sources.isEmpty()) return false;
        String[] labels = new String[sources.size()];
        for (int index = 0; index < labels.length; index++) labels[index] = sources.get(index).label;
        dismissInputShelf();
        return DialogSlot.show(this, sourceInputsDialog,
                GlassOptionsDialog.create(this, getText(R.string.inputs), labels, index -> {
                    if (!CoocaaSources.open(this, sources.get(index))) onFailure.run();
                }));
    }

    private void showInputUnavailable() {
        Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
    }

    @android.annotation.TargetApi(21)
    private InputEntryRoutes.Result showFrameworkInputs(View entry, Intent liveTv) {
        ModernInputs inputs = ModernInputs.scan(this, inputSources, liveTvInputId);
        List<InputShelfSnapshot.Card> cards = InputShelfSnapshot.hardwareCards(inputs.ports, this::openInput);
        Intent target = resolveLiveTvInput(liveTv, inputs.tunerId);
        boolean hasInputs = !cards.isEmpty() || (inputs.tunerId != null && target != null);
        return InputEntryRoutes.openFramework(hasInputs,
                () -> showInputShelf(inputShelfSnapshot(cards, target), entry, false),
                () -> {
                    if (target == null || !startInputActivity(target)) return false;
                    HisenseFirmware.inputOpened();
                    return true;
                });
    }

    @android.annotation.TargetApi(21)
    private Intent resolveLiveTvInput(Intent liveTv, String tunerId) {
        boolean rootChannel = TvContract.Channels.CONTENT_URI.toString().equals(liveTvInputId);
        if (liveTv == null && tunerId != null && InputSources.isOppoM632(Build.MODEL)) {
            liveTv = DeviceNativeRoutes.systemTuner(this, TvContract.buildChannelsUriForInput(tunerId));
        }
        if (liveTv != null && tunerId != null && !liveTvPkg.isEmpty()) {
            // Tune that input only when the Live TV package itself handles the URI.
            // The unrestricted input player also resolves it (that is how HDMI opens), but on the
            // AIWA AI PONT SA that player stays black, and the Live TV package does not handle the
            // URI at all, which used to toast "Not available on this TV". Keep the leanback activity
            // then: it is the same path as the Live TV tile. Do not drop the package restriction.
            // An explicit tuner uses its channel collection (e.g. DVB-S rather than DVB-T/C).
            // Keep the legacy passthrough route for automatic selection: some OEM players need it.
            // If the configured input is absent, tunerId stays null and the app opens normally.
            boolean configured = !liveTvInputId.isEmpty() && !rootChannel;
            Intent tuned = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(configured ? TvContract.buildChannelsUriForInput(tunerId)
                                    : TvContract.buildChannelUriForPassthroughInput(tunerId),
                            configured ? TvContract.Channels.CONTENT_TYPE : TvContract.Channels.CONTENT_ITEM_TYPE)
                    .setPackage(liveTvPkg);
            ComponentName handler = tuned.resolveActivity(getPackageManager());
            if (handler != null) {
                liveTv = rootChannel
                        ? new Intent(Intent.ACTION_VIEW).setData(TvContract.Channels.CONTENT_URI).setComponent(handler)
                        : tuned;
            }
        }
        return liveTv;
    }

    private InputShelfSnapshot inputShelfSnapshot(List<InputShelfSnapshot.Card> cards, Intent liveTv) {
        if (liveTv != null) {
            cards.add(InputShelfSnapshot.Card.action("live-tv", InputShelfSnapshot.Kind.TV,
                    getString(R.string.live_tv), () -> {
                        if (open(liveTv)) HisenseFirmware.inputOpened();
                    }));
        }
        return new InputShelfSnapshot(cards);
    }

    private void showNoInputsToast() {
        dismissInputShelf();
        Toast.makeText(this, R.string.no_inputs, Toast.LENGTH_SHORT).show();
    }

    private void showInputShelf(InputShelfSnapshot snapshot, View entry, boolean preview) {
        if (isFinishing() || isDestroyed() || root.getWindowToken() == null) return;
        if (snapshot.isEmpty()) {
            showNoInputsToast();
            return;
        }
        if (inputShelf != null && inputShelf.preview == preview && inputShelf.window.isShowing()) {
            inputShelf.update(snapshot);
            return;
        }
        if (!CompatApi.laidOut(root)) {
            afterHomeLayout(() -> showInputShelf(snapshot, entry, preview));
            return;
        }
        if (openPopup != null) openPopup.dismiss();
        InputShelf shelf = new InputShelf(root, inputsConnectedOnly && !preview, preview);
        inputShelf = shelf;
        openPopup = shelf.window;
        shelf.window.setOnDismissListener(() -> {
            if (inputShelf != shelf) return;
            setInputShelfDockHidden(false);
            inputShelf = null;
            root.removeCallbacks(refreshInputShelf);
            if (openPopup == shelf.window) openPopup = null;
            if (!isFinishing() && !isDestroyed()) {
                InputShelfSnapshot.restoreEntryFocus(view -> view.isShown() && view.isFocusable()
                        && CompatApi.isDescendantOf(root, view) && view.requestFocus(),
                        entry, inputsAnchor(), firstTopButton());
            }
        });
        shelf.update(snapshot);
        shelf.show(root);
        if (shelf.window.isShowing()) setInputShelfDockHidden(true);
    }

    private void setInputShelfDockHidden(boolean hidden) {
        // Use the outer layers so the Home focus and entrance animations keep their own alpha.
        float alpha = hidden ? 0f : 1f;
        ((View) grid.getParent()).setAlpha(alpha);
        ((View) hero.getParent()).setAlpha(alpha);
        ((View) glass.getParent()).setAlpha(alpha);
    }

    private void dismissInputShelf() {
        if (inputShelf != null) inputShelf.window.dismiss();
    }

    void onTvInputsChanged() {
        updateInputsButton();
        if (inputShelf != null && !inputShelf.preview) {
            root.removeCallbacks(refreshInputShelf);
            root.post(refreshInputShelf);
        }
    }

    private void refreshOpenInputShelf() {
        if (Build.VERSION.SDK_INT < 21 || inputShelf == null || !inputShelf.window.isShowing()) return;
        ModernInputs inputs = ModernInputs.scan(this, inputSources, liveTvInputId);
        List<InputShelfSnapshot.Card> cards = InputShelfSnapshot.hardwareCards(inputs.ports, this::openInput);
        InputShelfSnapshot snapshot = inputShelfSnapshot(cards, resolveLiveTvInput(liveTvIntent(), inputs.tunerId));
        if (snapshot.isEmpty()) showNoInputsToast();
        else inputShelf.update(snapshot);
    }

    private TvPopupWindow glassPopup(View panel, int width) {
        final TvPopupWindow popup = new TvPopupWindow(panel, width, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));   // needed for Back to dismiss
        popup.setOutsideTouchable(true);
        if (Build.VERSION.SDK_INT >= 21) popup.setElevation(0f);
        popup.setOnDismissListener(() -> {
            if (openPopup == popup) openPopup = null;
        });
        openPopup = popup;
        return popup;
    }

    /** Anchored menu, using the same window transition as the other app popups. */
    private void dropIn(TvPopupWindow popup, View panel, View anchor, int gravity) {
        int offset = (int) (10 * density);
        if (popup.getHeight() == ViewGroup.LayoutParams.WRAP_CONTENT) {
            panel.measure(View.MeasureSpec.makeMeasureSpec(popup.getWidth(), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.UNSPECIFIED);
            popup.setHeight(Math.min(panel.getMeasuredHeight(), Math.max(1, popup.getMaxAvailableHeight(anchor, offset))));
        }
        popup.prepareGlass(panel, anchor, R.dimen.glass_panel_corner_radius);
        if (Build.VERSION.SDK_INT >= 19) popup.showAsDropDown(anchor, 0, offset, gravity);
        else popup.showAsDropDown(anchor, 0, offset);
    }

    private View addInputRow(LinearLayout rows, PopupWindow popup, int iconRes, String title, int state, Runnable action) {
        View row = getLayoutInflater().inflate(R.layout.item_input, rows, false);
        ((ImageView) row.findViewById(R.id.icon)).setImageResource(iconRes);
        TextView label = row.findViewById(R.id.title);
        label.setText(title);
        label.setTextColor(QuickSettingsGlass.ink(false));
        QuickSettingsGlass.row(row, false, false);
        TextView status = row.findViewById(R.id.status);
        View dot = row.findViewById(R.id.dot);
        // This TV reports "standby" for every port whether or not something is plugged in, so only
        // definite states are shown.
        if (state == TvInputManager.INPUT_STATE_CONNECTED) {
            status.setText(R.string.connected);
            dot.setVisibility(View.VISIBLE);
        } else if (state == TvInputManager.INPUT_STATE_DISCONNECTED) {
            status.setText(R.string.not_connected);
            dot.setVisibility(View.GONE);
        } else {
            status.setVisibility(View.GONE);
            dot.setVisibility(View.GONE);
        }
        row.setOnClickListener(v -> {
            popup.dismiss();
            action.run();
        });
        rows.addView(row);
        return row;
    }

    // ---- launcher settings and module cards -------------------------------------------------------

    /** top_menu: the gear's dropdown, standing in for the Inputs, Wi-Fi and Settings pills. */
    private void showTopMenu() {
        ProductEvents.send(this, "menu_open", "menu", "top");
        View anchor = findViewById(R.id.btnSettings);
        View panel = getLayoutInflater().inflate(R.layout.popup_inputs, root, false);
        LinearLayout rows = panel.findViewById(R.id.rows);
        TvPopupWindow popup = glassPopup(panel, (int) (220 * density));
        addInputRow(rows, popup, R.drawable.ic_settings, getString(R.string.desktop_control_center), -1,
                () -> QuickSettingsGlass.open(this));
        // Inputs opens its own list once this one has closed.
        if (showInputsMenuRow) addInputRow(rows, popup, R.drawable.ic_input, getString(R.string.inputs), -1, () -> root.post(() -> showInputs(anchor)));
        addInputRow(rows, popup, R.drawable.ic_wifi, getString(R.string.quick_network), -1, this::openNetworkPill);
        CharSequence network = wifiIconOnly ? btnWifi.getContentDescription() : btnWifi.getText();
        if (!TextUtils.isEmpty(network)) {
            TextView status = rows.getChildAt(rows.getChildCount() - 1).findViewById(R.id.status);
            status.setText(network);
            status.setVisibility(View.VISIBLE);
        }
        addInputRow(rows, popup, R.drawable.ic_swap_vert, getString(R.string.reorder), -1, this::toggleReorder);
        if (launcherSettingsButton) {
            addInputRow(rows, popup, R.drawable.ic_home_settings_pill, getString(R.string.launcher_settings), -1,
                    () -> ActivityTransitions.start(this, new Intent(this, LauncherSettingsActivity.class), LAUNCHER_SETTINGS_REQUEST));
        } else {
            addInputRow(rows, popup, R.drawable.ic_settings, getString(R.string.settings), -1,
                    () -> openSystemSettings(Settings.ACTION_SETTINGS));
        }
        panel.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        popup.setWidth(Math.max((int) (220 * density), Math.min(panel.getMeasuredWidth(), (int) (360 * density))));
        dropIn(popup, panel, anchor, getResources().getBoolean(R.bool.rtl_menu_bar) ? Gravity.START : Gravity.END);
        rows.getChildAt(0).requestFocus();
    }

    /** The header opens launcher settings directly; hold OK keeps the extra home actions available. */
    private void showSettingsMenu() {
        ProductEvents.send(this, "menu_open", "menu", "settings");
        View anchor = findViewById(R.id.btnSettings);
        View panel = getLayoutInflater().inflate(R.layout.popup_inputs, root, false);
        LinearLayout rows = panel.findViewById(R.id.rows);
        TvPopupWindow popup = glassPopup(panel, (int) (200 * density));
        if (!launcherSettingsButton) addSettingsMenuRow(rows, popup, R.string.launcher_settings, () -> ActivityTransitions.start(this,
                new Intent(this, LauncherSettingsActivity.class), LAUNCHER_SETTINGS_REQUEST));
        // Firmware that ships its own settings app next to the AOSP one (Xiaomi China is one): the
        // vendor app holds pages the AOSP settings has no row for, such as Account & Security with
        // the ADB switch. Offered here only while one of the activities is usable.
        if (SystemSettings.vendorIntent(this) != null) {
            addSettingsMenuRow(rows, popup, R.string.native_settings, () -> {
                if (childLock.showIfLocked()) return;
                TvMetrics.action(this, "open_settings");
                if (!SystemSettings.tryLaunch(this, SystemSettings.vendorIntent(this), this::startExternalActivity)) {
                    Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
                }
            });
        }
        addSettingsMenuRow(rows, popup, R.string.desktop_control_center, () -> QuickSettingsGlass.open(this));
        addSettingsMenuRow(rows, popup, R.string.home_content_title, () -> {
            if (HomeContentRegistry.requireSupport(this)) {
                ActivityTransitions.start(this, new Intent(this, HomeContentSettingsActivity.class), -1);
            }
        });
        if (moduleCards) addSettingsMenuRow(rows, popup, R.string.module_cards, this::showModuleCards);
        if (dockRow) addSettingsMenuRow(rows, popup, R.string.dock_edit, this::startDockEdit);
        addSettingsMenuRow(rows, popup, R.string.reorder, this::toggleReorder);
        // A launcher may not restart the TV itself; the Home key helper can open the system power menu instead.
        if (HomeKeyService.canOpenPowerMenu()) addSettingsMenuRow(rows, popup, R.string.power_menu, HomeKeyService::openPowerMenu);
        panel.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        popup.setWidth(Math.max((int) (200 * density), Math.min(panel.getMeasuredWidth(), (int) (360 * density))));
        // Hebrew puts Settings at the left of the header: grow the menu inward from it.
        dropIn(popup, panel, anchor, getResources().getBoolean(R.bool.rtl_menu_bar)
                ? Gravity.START : Gravity.END);
        rows.getChildAt(0).requestFocus();
    }

    /**
     * Hold OK on a tile: the same glass sheet as a folder's menus, so every app menu looks alike. Rows that arrange
     * Home come first, then the app's own settings, and the ones that take it away last. Move starts reorder mode
     * with this tile already picked up; Remove from Home takes the shortcut off (only with the app library on, where
     * "More apps" in Launcher settings adds it back with one press);
     * App info opens the TV's page for the app, which is what holding OK used to do; Uninstall, last and only for
     * apps the user installed, hands over to the system's confirmation, and the package receiver refreshes Home.
     */
    @Override
    public void onTileLongPress(int position, View card) {
        if (reordering) return;
        ProductEvents.send(this, "menu_open", "menu", "tile");
        String key = adapter.keyAt(position);
        String pkg = adapter.packageAt(position);
        // Empty dock slots and the Default-home tile carry the launcher's own package: no menu for them.
        if (DesktopExtras.folder(key)) { DesktopFolders.edit(this, key, card); return; }
        if (SystemFolder.is(this, key)) { manageSystemFolder(card); return; }
        if (key == null || pkg == null || pkg.equals(getPackageName())) return;
        // The same glass sheet as a folder's menus (FolderSheet): a title, then a glyph and a title per row.
        List<FolderSheet.Row> rows = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        String appLabel = adapter.labelAt(position);
        if (dockRow && position < adapter.movableCount()) {
            boolean inDock = position < COLUMNS;
            sheetRow(rows, actions, R.drawable.ic_menu_dock, inDock ? R.string.tile_replace_in_dock : R.string.tile_add_to_dock,
                    null, false, inDock ? () -> pickDockReplacement(key) : () -> startDockEditFor(key));
        }
        if (position < adapter.movableCount()) sheetRow(rows, actions, R.drawable.ic_folder_move, R.string.tile_move, null, false, () -> {
            if (!beginReorder()) return;
            int at = adapter.positionOf(key);   // beginReorder can rebuild the tiles
            if (at < 0) return;
            focusTile(at);
            pickUp(at);
            Toast.makeText(this, R.string.reorder_hint, Toast.LENGTH_LONG).show();
        });
        sheetRow(rows, actions, R.drawable.ic_folder_glyph, R.string.desktop_move_folder, null, false,
                () -> DesktopFolders.move(this, key));
        // A system app the owner put on Home (or one the folder leaves out) can go back into the system apps folder.
        if (!adapter.systemFolderChoices().off && adapter.systemFolderCandidate(key) && !adapter.inSystemFolder(key))
            sheetRow(rows, actions, R.drawable.ic_folder_put_back, R.string.system_folder_put_back, null, false,
                    () -> putBackInSystemFolder(key));
        sheetRow(rows, actions, R.drawable.ic_folder_rename, R.string.desktop_rename, null, false,
                () -> FolderSheet.name(this, getString(R.string.desktop_rename), getString(R.string.rename_app_subtitle),
                        appLabel, DesktopStore.name(this, key, ""), 60, new String[0], true, value -> {
                            if (!DesktopStore.rename(this, key, value)) Toast.makeText(this, R.string.library_save_failed, Toast.LENGTH_LONG).show();
                        }));
        org.json.JSONObject customImages = DesktopStore.inputSettings(this).optJSONObject("images");
        if (customImages != null && customImages.has(key))
            sheetRow(rows, actions, R.drawable.ic_menu_image, R.string.desktop_original_image, null, false,
                    () -> DesktopFolders.resetImage(this, key));
        String currentStart = getSharedPreferences(Config.SETTINGS_NAME, MODE_PRIVATE)
                .getString(OpenOnStart.KEY, "");
        boolean opensOnStart = pkg.equals(currentStart);
        sheetRow(rows, actions, R.drawable.ic_qs_startup, opensOnStart ? R.string.open_on_start_remove : R.string.open_on_start_label,
                null, false, () -> {
            if (!OpenOnStart.save(this, opensOnStart ? "" : pkg)) {
                Toast.makeText(this, R.string.open_on_start_save_failed, Toast.LENGTH_SHORT).show();
                return;
            }
            Toast.makeText(this, getString(opensOnStart ? R.string.open_on_start_removed
                    : R.string.open_on_start_saved, appLabel), Toast.LENGTH_SHORT).show();
        });
        // Some firmware has no App info page at all; a row that only toasts "can't open" helps nobody.
        Intent info = SystemSettings.appInfo(this, pkg);
        if (info != null) sheetRow(rows, actions, R.drawable.ic_menu_info, R.string.library_app_info, null, false, () -> open(info));
        if (appLibraryEnabled) sheetRow(rows, actions, R.drawable.ic_menu_remove, R.string.library_remove_shortcut, null, true, () -> {
            if (!LibraryApps.save(this, pkg, false)) {
                Toast.makeText(this, R.string.library_save_failed, Toast.LENGTH_LONG).show();
                return;
            }
            reloadApps(false);
            // The app has no tile left to hold OK on: point to its entry in Launcher settings.
            Toast.makeText(this, getString(R.string.library_removed_hint,
                    getString(launcherSettingsButton ? R.string.launcher_settings : R.string.quick_gentv_settings),
                    getString(R.string.settings_removed_apps)), Toast.LENGTH_LONG).show();
        });
        Intent uninstall = SystemSettings.uninstall(this, pkg);
        if (uninstall != null) sheetRow(rows, actions, R.drawable.ic_menu_uninstall, R.string.tile_uninstall, null, true,
                () -> open(uninstall));
        FolderSheet.list(this, appLabel, null, rows, card, which -> actions.get(which).run());
    }

    // ---- apps in folders and the system apps folder ----------------------------------------------------------

    /**
     * Hold OK (or Menu) on an app in a folder: put it on Home or in the dock, move it to another folder, or open its
     * system pages. Each sheet row is a glyph and a title, like the folder's own managing sheet.
     */
    void onFolderAppMenu(String folderKey, String folderLabel, String appKey, String appLabel, String pkg) {
        if (reordering || appKey == null || pkg == null) return;
        ProductEvents.send(this, "menu_open", "menu", "folder_app");
        List<FolderSheet.Row> rows = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        // "Move out of folder" for the system apps folder too: the dock row below is the one called "Add to Home" in
        // Chinese, and two rows with one name would not say which goes where.
        sheetRow(rows, actions, R.drawable.ic_menu_home, R.string.folder_take_out, null, false,
                () -> showAppOnHome(appKey, false));
        if (dockRow) sheetRow(rows, actions, R.drawable.ic_menu_dock, R.string.tile_add_to_dock, null, false,
                () -> showAppOnHome(appKey, true));
        sheetRow(rows, actions, R.drawable.ic_folder_glyph, R.string.desktop_move_folder, null, false,
                () -> DesktopFolders.move(this, appKey));
        Intent info = SystemSettings.appInfo(this, pkg);
        if (info != null) sheetRow(rows, actions, R.drawable.ic_menu_info, R.string.library_app_info, null, false,
                () -> open(info));
        Intent uninstall = SystemSettings.uninstall(this, pkg);
        if (uninstall != null) sheetRow(rows, actions, R.drawable.ic_menu_uninstall, R.string.tile_uninstall, null, true,
                () -> open(uninstall));
        FolderSheet.list(this, appLabel, folderLabel, rows, which -> actions.get(which).run());
    }

    /** One row of a folder sheet menu and what picking it does (also counted, as a Home tile menu row is). */
    private void sheetRow(List<FolderSheet.Row> rows, List<Runnable> actions, int icon, int title, String detail,
                          boolean destructive, Runnable action) {
        rows.add(new FolderSheet.Row(CompatApi.drawable(this, icon), true, getString(title), detail, destructive));
        String item = getResources().getResourceEntryName(title);
        actions.add(() -> {
            ProductEvents.send(this, "menu_item", "item", item);
            action.run();
        });
    }

    /**
     * Puts an app from a folder on Home: out of the owner's folders and, for a system app, out of the system apps
     * folder for good. Home rebuilds with the change; then focus goes to its tile (startPendingTileFocus), or with
     * toDock the dock edit starts with it, so the owner sees where it went.
     */
    void showAppOnHome(String appKey, boolean toDock) {
        boolean system = SystemFolder.systemApp(this, appKey);
        pendingTile(appKey, toDock, getString(R.string.system_folder_added));
        changeSystemFolder((choices, state) -> {
            SystemFolder.leaveFolders(state, appKey);
            if (system) choices.showOnHome(appKey);
        });
    }

    /** Home tile menu: a system app back into the system apps folder; focus then goes to the folder. */
    private void putBackInSystemFolder(String appKey) {
        String folder = SystemFolder.key(this);
        pendingTile(folder, false, getString(R.string.system_folder_put_back_done,
                DesktopStore.name(this, folder, getString(R.string.system_folder))));
        changeSystemFolder((choices, state) -> choices.collect(appKey));
    }

    /**
     * Saves a change and rebuilds Home with it; a pending tile (pendingTile) waits for that rebuild. false: it could
     * not be saved, which has been said.
     */
    private boolean changeSystemFolder(DesktopStore.SystemFolderChange change) {
        if (DesktopStore.systemFolder(this, true, change)) {
            // The listener's rebuild runs after this: only a Home built from this revision takes the pending tile.
            if (getIntent().hasExtra(EXTRA_FOCUS_TILE)) getIntent().putExtra(EXTRA_FOCUS_REVISION, DesktopStore.revision(this));
            return true;
        }
        clearPendingTile();
        Toast.makeText(this, R.string.library_save_failed, Toast.LENGTH_LONG).show();
        return false;
    }

    void manageSystemFolder() {
        manageSystemFolder(null);
    }

    /** The system apps folder's managing sheet: choose its apps, rename it, move it, or stop collecting system apps. */
    private void manageSystemFolder(View anchor) {
        if (reordering) return;
        ProductEvents.send(this, "menu_open", "menu", "system_folder");
        String key = SystemFolder.key(this);
        String name = DesktopStore.name(this, key, getString(R.string.system_folder));
        int held = 0;
        for (AppAdapter.Entry e : adapter.systemFolderCandidates()) if (adapter.inSystemFolder(e.component.flattenToShortString())) held++;
        List<FolderSheet.Row> rows = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        sheetRow(rows, actions, R.drawable.ic_qs_extensions, R.string.desktop_folder_edit,
                getResources().getQuantityString(R.plurals.folder_app_count, held, held), false, this::chooseSystemApps);
        sheetRow(rows, actions, R.drawable.ic_folder_rename, R.string.desktop_folder_rename, null, false,
                () -> FolderSheet.name(this, getString(R.string.desktop_folder_rename), name, value -> {
                    // The default name is stored as none, so it follows the TV's language.
                    String stored = value.equals(getString(R.string.system_folder)) ? "" : value;
                    if (!DesktopStore.rename(this, key, stored)) Toast.makeText(this, R.string.library_save_failed, Toast.LENGTH_LONG).show();
                }));
        int at = adapter.positionOf(key);
        if (at >= 0 && at < adapter.movableCount())
            sheetRow(rows, actions, R.drawable.ic_folder_move, R.string.tile_move, null, false, () -> moveFolderTile(key));
        sheetRow(rows, actions, R.drawable.ic_folder_dissolve, R.string.system_folder_off, null, true,
                () -> GlassInfoDialog.createDestructive(this, R.string.system_folder_off,
                        getString(R.string.system_folder_off_detail), R.string.system_folder_off_confirm, () -> {
                            changeSystemFolder((choices, state) -> choices.off = true);
                        }, R.string.folder_cancel).show());
        FolderSheet.list(this, name, getString(R.string.folder_manage), rows, anchor, which -> actions.get(which).run());
    }

    /**
     * Every system app the folder may hold, checked when it is in the folder: unchecking one puts it on Home, checking
     * one puts it back. Only the apps whose check changed are recorded as the owner's choice.
     */
    private void chooseSystemApps() {
        List<AppAdapter.Entry> apps = adapter.systemFolderCandidates();
        List<FolderSheet.AppChoice> rows = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        for (AppAdapter.Entry e : apps) {
            String key = e.component.flattenToShortString();
            FolderSheet.AppTile tile = adapter.folderTile(e);
            rows.add(new FolderSheet.AppChoice(tile.title, () -> tile.artwork.load(false), adapter.inSystemFolder(key)));
            keys.add(key);
        }
        FolderSheet.choose(this, getString(R.string.desktop_folder_edit), getString(R.string.system_folder_choose_subtitle), rows, () -> {
            List<String> toHome = new ArrayList<>(), toFolder = new ArrayList<>();
            for (int i = 0; i < rows.size(); i++) {
                boolean held = adapter.inSystemFolder(keys.get(i));
                if (rows.get(i).checked != held) (rows.get(i).checked ? toFolder : toHome).add(keys.get(i));
            }
            if (toHome.isEmpty() && toFolder.isEmpty()) return;
            changeSystemFolder((choices, state) -> {
                for (String key : toHome) choices.showOnHome(key);
                for (String key : toFolder) choices.collect(key);
            });
        });
    }

    /**
     * Gen Extensions hands over an extension the owner just added and allowed: once Home has its tile, it goes to the
     * first row (startPendingTileFocus) and gets focus, so its content shows at once. Only an extension the owner has
     * allowed is taken, and only when Gen Extensions in this process asked for it (requestExtensionPlacement).
     */
    private boolean takeExtensionPlacement(Intent intent) {
        String key = intent == null ? null : intent.getStringExtra(EXTRA_ADD_EXTENSION);
        if (key == null) return false;
        intent.removeExtra(EXTRA_ADD_EXTENSION);
        if (!consumePlacementRequest(key)) return true;
        HomeContentRegistry.Extension extension = HomeContentRegistry.find(this, key);
        if (extension == null || !HomeContentRegistry.allowed(this, extension)) return true;
        // Written here, not taken from the intent: no other app can put its own words under GenTV's name.
        String message = getString(R.string.ext_home_coach, extension.label);
        pendingTile(key, false, message);
        getIntent().putExtra(EXTRA_FOCUS_FIRST_ROW, true);
        bringOntoHome(extension);
        // Only a Home built from the desktop as it is now (after any change above) may take it.
        getIntent().putExtra(EXTRA_FOCUS_REVISION, DesktopStore.revision(this));
        return true;
    }

    /**
     * An extension added from Gen Extensions may not be a Home tile yet: inside a folder, or taken off Home in the
     * app library. It comes out first, as with a folder app's own "Add to Home"; the place picker then opens for it.
     */
    private void bringOntoHome(HomeContentRegistry.Extension extension) {
        String key = extension.key(), pkg = extension.activity.getPackageName();
        if (DesktopStore.inFolder(this, key)) changeSystemFolder((choices, state) -> SystemFolder.leaveFolders(state, key));
        if (Config.load(this).appLibrary && LibraryApps.loadRemoved(this).contains(pkg) && !LibraryApps.save(this, pkg, true))
            Toast.makeText(this, R.string.library_save_failed, Toast.LENGTH_LONG).show();
    }

    /** A plain grid has no dock to choose from: the app takes the first row's last place and the rest move along. */
    private void moveIntoFirstRow(String key, String message) {
        if (!beginReorder()) return;
        int from = adapter.positionOf(key);   // beginReorder can rebuild the tiles
        int to = Math.min(COLUMNS, adapter.movableCount()) - 1;
        if (from > to) keepScroll(() -> adapter.move(from, to));
        endReorder();
        int at = adapter.positionOf(key);
        refocusAfterLayout(at >= 0 ? at : 0);
        if (message != null) Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void pendingTile(String key, boolean dock, String message) {
        getIntent().putExtra(EXTRA_FOCUS_TILE, key).putExtra(EXTRA_FOCUS_DOCK, dock)
                .putExtra(EXTRA_FOCUS_MESSAGE, message).putExtra(EXTRA_FOCUS_AT, SystemClock.elapsedRealtime());
    }

    private void clearPendingTile() {
        Intent intent = getIntent();
        for (String extra : new String[]{EXTRA_FOCUS_TILE, EXTRA_FOCUS_DOCK, EXTRA_FOCUS_FIRST_ROW, EXTRA_FOCUS_MESSAGE,
                EXTRA_FOCUS_AT, EXTRA_FOCUS_REVISION})
            intent.removeExtra(extra);
    }

    /**
     * After Home rebuilt with a desktop change: focus the tile it was made for (pendingTile) and say what happened,
     * or start the dock edit with it. Until the tile is there (the rebuild has not happened yet) it waits; a request
     * older than a few seconds is dropped, so a later rebuild never jumps focus.
     */
    private void startPendingTileFocus() {
        Intent intent = getIntent();
        if (homeRebuildPending || settingsTilesPending || !tilesReady || !hasWindowFocus() || isFinishing() || reordering
                || intent == null || !intent.hasExtra(EXTRA_FOCUS_TILE)) return;
        if (SystemClock.elapsedRealtime() - intent.getLongExtra(EXTRA_FOCUS_AT, 0) > FOCUS_TILE_TIMEOUT_MS) {
            // A Gen extension that never showed up as a Home tile (hidden, or taken off Home some other way): say so
            // rather than leave the owner on Home with nothing happening.
            boolean extension = intent.getBooleanExtra(EXTRA_FOCUS_FIRST_ROW, false)
                    && adapter.positionOf(intent.getStringExtra(EXTRA_FOCUS_TILE)) < 0;
            clearPendingTile();
            if (extension) Toast.makeText(this, R.string.ext_place_missing, Toast.LENGTH_LONG).show();
            return;
        }
        if (desktopRevision < intent.getIntExtra(EXTRA_FOCUS_REVISION, Integer.MAX_VALUE)) return;
        String key = intent.getStringExtra(EXTRA_FOCUS_TILE);
        int at = adapter.positionOf(key);
        if (at < 0) return;
        boolean dock = intent.getBooleanExtra(EXTRA_FOCUS_DOCK, false);
        boolean firstRow = intent.getBooleanExtra(EXTRA_FOCUS_FIRST_ROW, false);
        String message = intent.getStringExtra(EXTRA_FOCUS_MESSAGE);
        clearPendingTile();
        if (firstRow && !singleRow && at >= COLUMNS && at < adapter.movableCount()) {
            if (dockRow) {
                // The dock holds the owner's choices: let them pick the place (or grow the dock) instead of guessing.
                startDockEditFor(key);
                if (reordering) {
                    extensionCoachKey = key;
                    extensionCoachMessage = message;
                }
            } else {
                moveIntoFirstRow(key, message);
            }
            return;
        }
        if (dock && dockRow && at >= COLUMNS && at < adapter.movableCount()) {
            startDockEditFor(key);
            return;
        }
        focusTile(at);
        if (message != null) Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    void moveFolderTile(String key) {
        if (!beginReorder()) return;
        int at=adapter.positionOf(key); if(at<0)return;
        focusTile(at);pickUp(at);
        Toast.makeText(this,R.string.reorder_hint,Toast.LENGTH_LONG).show();
    }

    private void addSettingsMenuRow(LinearLayout rows, PopupWindow popup, int title, Runnable action) {
        addSettingsMenuRow(rows, popup, title, 0, action);
    }

    private void addSettingsMenuRow(LinearLayout rows, PopupWindow popup, int title, int iconRes, Runnable action) {
        View row = getLayoutInflater().inflate(R.layout.item_input, rows, false);
        ImageView icon = row.findViewById(R.id.icon);
        if (iconRes == 0) icon.setVisibility(View.GONE);
        else icon.setImageResource(iconRes);
        row.findViewById(R.id.dot).setVisibility(View.GONE);
        row.findViewById(R.id.status).setVisibility(View.GONE);
        boolean destructive = title == R.string.power_menu;
        TextView label = row.findViewById(R.id.title);
        label.setText(title);
        label.setTextColor(QuickSettingsGlass.ink(destructive));
        QuickSettingsGlass.row(row, destructive, false);
        String item = getResources().getResourceEntryName(title);
        row.setOnClickListener(v -> {
            popup.dismiss();
            ProductEvents.send(this, "menu_item", "item", item);
            action.run();
        });
        // The OK-up after opening the menu must not activate its first row.
        final boolean[] pressed = {false};
        row.setOnKeyListener((v, code, event) -> {
            if (code != KeyEvent.KEYCODE_DPAD_CENTER && code != KeyEvent.KEYCODE_ENTER) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                if (event.getRepeatCount() == 0) pressed[0] = true;
                return true;
            }
            boolean activate = pressed[0];
            pressed[0] = false;
            if (activate) {
                popup.dismiss();
                ProductEvents.send(this, "menu_item", "item", item);
                action.run();
            }
            return true;
        });
        rows.addView(row);
    }

    /**
     * Asks about the next card that has no decision for its current signing key. One prompt at a
     * time, only over a laid out grid with window focus (not under a popup or another app), and
     * the next one follows as soon as this one is answered. Nothing is shown until the owner says Show.
     */
    private void showCardPrompt() {
        if (!moduleCards || !tilesReady || promptsPaused || cardPrompt != null || !hasWindowFocus() || isFinishing()
                || reordering) return;
        if (cards.isEmpty() || !CardFeature.working()) return;
        CardFeature.run(() -> {
            showCardPromptNow();
            return null;
        }, null);
    }

    private void showCardPromptNow() {
        final Cards.Card card = Cards.firstPending(cards);
        if (card == null) return;

        View panel = getLayoutInflater().inflate(R.layout.dialog_card_prompt, root, false);
        boolean rtl = getResources().getBoolean(R.bool.rtl_menu_bar);
        if (rtl) panel.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        ((TextView) panel.findViewById(R.id.title)).setText(getString(R.string.card_prompt_title, card.appLabel));
        ((TextView) panel.findViewById(R.id.body)).setText(card.state == Cards.State.RESIGNED
                ? getString(R.string.card_prompt_resigned, card.appLabel)
                : card.state == Cards.State.RELABELLED
                ? getString(R.string.card_prompt_relabelled, card.appLabel)
                : getString(R.string.card_prompt_body, card.appLabel));
        TextView names = panel.findViewById(R.id.names);
        if (Cards.fold(card.label).equals(Cards.fold(card.appLabel))) names.setVisibility(View.GONE);
        else names.setText(getString(R.string.card_prompt_names, card.label, card.appLabel));
        ((TextView) panel.findViewById(R.id.identity)).setText(
                getString(R.string.card_prompt_identity, card.pkg, Cards.shortDigest(card.digest)));
        TextView keep = panel.findViewById(R.id.btnKeep);
        TextView show = panel.findViewById(R.id.btnShow);
        if (rtl) {
            LinearLayout buttons = (LinearLayout) keep.getParent();
            buttons.removeAllViews();
            buttons.addView(show);
            buttons.addView(keep);
            keep.setNextFocusLeftId(R.id.btnShow);
            keep.setNextFocusRightId(R.id.btnKeep);
            show.setNextFocusLeftId(R.id.btnShow);
            show.setNextFocusRightId(R.id.btnKeep);
        }

        QuickSettingsGlass.action(keep, false, false);
        QuickSettingsGlass.action(show, false, true);
        final TvDialog dialog = new TvDialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setGlassContent(panel);
        dialog.setCanceledOnTouchOutside(false);
        DialogMotion.configure(dialog, Math.min((int) (480 * density), root.getWidth() - (int) (48 * density)),
                ViewGroup.LayoutParams.WRAP_CONTENT, .6f);
        // One decision per prompt: the buttons and Back (cancel) all end here.
        final boolean[] decided = {false};
        View.OnClickListener choose = v -> {
            if (decided[0]) return;
            decided[0] = true;
            cardPrompt = null;
            dialog.dismiss();
            decideCard(card, v.getId() == R.id.btnShow);   // guards its own card calls; the tile reload stays outside
            restoreFocus();   // the tiles changed under the prompt; this also chains the next prompt
        };
        keep.setOnClickListener(choose);
        show.setOnClickListener(choose);
        dialog.setOnCancelListener(d -> choose.onClick(keep));
        dialog.setOnDismissListener(d -> {
            if (cardPrompt == dialog) cardPrompt = null;
        });
        // Left and Right move between the two buttons; Up and Down stay put; the ends don't wrap.
        View.OnKeyListener keys = (v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            boolean edge = keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                    || keyCode == KeyEvent.KEYCODE_DPAD_LEFT && v.getId() == (rtl ? R.id.btnShow : R.id.btnKeep)
                    || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && v.getId() == (rtl ? R.id.btnKeep : R.id.btnShow);
            return edge && FocusBoundaryMotion.atBoundary();
        };
        keep.setOnKeyListener(keys);
        show.setOnKeyListener(keys);
        cardPrompt = dialog;
        dialog.show();
        keep.requestFocus();
    }

    /** Writes the owner's decision and rebuilds the tiles; focus is left where it is. */
    private void decideCard(Cards.Card card, boolean show) {
        boolean saved = CardFeature.run(() -> Cards.decide(Cards.storeFile(this), card, show), false);
        if (!saved) {
            Toast.makeText(this, R.string.card_not_saved, Toast.LENGTH_SHORT).show();
            promptsPaused = true;
        } else {
            List<Cards.Card> updated = new ArrayList<>();
            for (Cards.Card current : cards) updated.add(current == card
                    ? new Cards.Card(card.pkg, card.component, card.label, card.appLabel, card.caption,
                            card.accent, card.digest, show ? Cards.State.SHOWN : Cards.State.HIDDEN) : current);
            cards = updated;
        }
        reloadTiles();
        reloadApps(false); // Also supersede a package scan that may have read the old decision.
    }

    /** Dropdown under the Settings pill (hold OK): every discovered card, its package and key; OK toggles Shown and Hidden. */
    private void showModuleCards() {
        if (cards.isEmpty() || !CardFeature.working()) {
            Toast.makeText(this, R.string.no_module_cards, Toast.LENGTH_SHORT).show();
            return;
        }
        CardFeature.run(() -> {
            showModuleCardsNow();
            return null;
        }, null);
    }

    private void showModuleCardsNow() {
        View anchor = findViewById(R.id.btnSettings);
        View panel = getLayoutInflater().inflate(R.layout.popup_cards, root, false);
        if (getResources().getBoolean(R.bool.rtl_menu_bar))
            panel.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        LinearLayout rows = panel.findViewById(R.id.rows);
        final TvPopupWindow popup = glassPopup(panel, (int) (400 * density));
        List<Cards.Card> listed = new ArrayList<>(cards);
        Collections.sort(listed, Cards::byLabel);
        for (Cards.Card card : listed) {
            View row = getLayoutInflater().inflate(R.layout.item_card_row, rows, false);
            QuickSettingsGlass.row(row, false, false);
            row.setTag(card.pkg);
            ((TextView) row.findViewById(R.id.title)).setText(card.label);
            if (getResources().getBoolean(R.bool.rtl_menu_bar)) {
                LinearLayout heading = (LinearLayout) row.findViewById(R.id.title).getParent();
                View status = row.findViewById(R.id.state);
                heading.removeView(status);
                heading.addView(status, 0);
            }
            TextView app = row.findViewById(R.id.app);
            if (Cards.fold(card.label).equals(Cards.fold(card.appLabel))) app.setVisibility(View.GONE);
            else app.setText(getString(R.string.card_app_name, card.appLabel));
            ((TextView) row.findViewById(R.id.pkg)).setText(card.pkg);
            ((TextView) row.findViewById(R.id.digest)).setText(Cards.longDigest(card.digest));
            final String pkg = card.pkg;
            row.setOnClickListener(v -> CardFeature.run(() -> {
                // The list stays open; the decision is for the card as it is now, not as it was listed.
                Cards.Card now = cardFor(pkg);
                if (now == null) return null;
                decideCard(now, now.state != Cards.State.SHOWN);
                // Every row, not only this one: a toggle can move another card across the limit of 8.
                updateCardStates(rows);
                return null;
            }, null));
            rows.addView(row);
        }
        updateCardStates(rows);
        // Scroll inside the panel instead of running off the bottom of a 720p screen.
        panel.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int[] at = new int[2];
        anchor.getLocationInWindow(at);
        int room = root.getHeight() - (at[1] + anchor.getHeight()) - (int) (34 * density);
        popup.setHeight(Math.min(panel.getMeasuredHeight(), Math.max(room, (int) (120 * density))));
        // Hebrew places Settings on the left: align the outer panel inward, like its parent menu.
        dropIn(popup, panel, anchor, getResources().getBoolean(R.bool.rtl_menu_bar)
                ? Gravity.START : Gravity.END);
        rows.getChildAt(0).requestFocus();
    }

    private Cards.Card cardFor(String pkg) {
        for (Cards.Card c : cards) if (c.pkg.equals(pkg)) return c;
        return null;
    }

    /** Writes the state of every row in the Module cards list from the current card list. */
    private void updateCardStates(LinearLayout rows) {
        List<Cards.Card> drawn = Cards.shown(cards);
        for (int i = 0; i < rows.getChildCount(); i++) {
            View row = rows.getChildAt(i);
            Cards.Card card = row.getTag() instanceof String ? cardFor((String) row.getTag()) : null;
            ((TextView) row.findViewById(R.id.state)).setText(card != null ? stateText(card, drawn.contains(card)) : "");
        }
    }

    /** The row's state: a card the owner set to Shown but which is beyond the eight drawn says so. */
    private String stateText(Cards.Card card, boolean drawn) {
        switch (card.state) {
            case SHOWN:
                return getString(drawn ? R.string.card_state_shown : R.string.card_state_over_limit);
            case HIDDEN:
                return getString(R.string.card_state_hidden);
            case RESIGNED:
                return getString(R.string.card_state_new_key);
            case RELABELLED:
                return getString(R.string.card_state_new_label);
            default:
                return getString(R.string.card_state_new);
        }
    }
}
