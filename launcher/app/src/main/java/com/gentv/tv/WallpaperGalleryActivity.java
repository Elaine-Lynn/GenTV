package com.gentv.tv;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;
import androidx.leanback.widget.BaseGridView;
import androidx.leanback.widget.HorizontalGridView;
import androidx.leanback.widget.OnChildViewHolderSelectedListener;
import androidx.leanback.widget.VerticalGridView;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.Charset;
import android.util.AtomicFile;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Wallpaper and Screensaver, as two tabs over one backdrop that takes its light from the picture in focus.
 * The wallpaper tab shows shelves of 3 full 16:9 poster cards + a natural 4th-card right-edge peek with soft dark
 * fade vignette, live shelf position indicators and scoped shuffle choices; the other tab is {@link ScreensaverPage}.
 */
public final class WallpaperGalleryActivity extends ActivityTransitions.Page {
    static final int USER_MENU_WIDTH_DP = 340;
    private static final String KEY_ACTIVE_CATALOG_ID = "wallpaper_active_catalog_id";
    private static final int TAB_WALLPAPER = 0, TAB_SCREENSAVER = 1;
    /** The room the tabs take above the first shelf, in layout units. */
    private static final int HEADER = 88;
    /** How long focus rests on a poster before the page takes its colours. */
    private static final long LIGHT_DELAY_MS = 170;
    private static final int PICK_WALLPAPER = 41;
    private static final long IMPORT_TIMEOUT_MS = 30_000;
    private static final PageWorker LOCAL_IMPORTS = PageWorker.bounded(4);
    /** The first slot of the custom row: compact LAN transfer and add-from-storage buttons. */
    private static final String KIND_ACTIONS = "custom_actions";
    private static final String KIND_USER_IMAGE = "user_image";
    private static final String KIND_USER_VIDEO = "user_video";

    private static final int INK_DARK = 0xFF121418;
    private static final int INK_LIGHT = 0xFFF5F7FA;
    private static final int INK_SOFT = 0xD9FFFFFF;
    private static final int INK_MUTED = 0x99DCE6F2;
    private static final int FOCUS_WHITE = 0xF7FFFFFF;
    private static final int EMERALD = 0xFF4CD98B;

    private final ExecutorService worker = Executors.newFixedThreadPool(2);
    /** Covers that ship with the app; on a thread of their own so that a slow download never holds them back. */
    private final ExecutorService bundledCovers = Executors.newSingleThreadExecutor();
    private final PageWorker catalogModels = new PageWorker(Executors.newSingleThreadExecutor());
    private final PageWorker backdropWorker = new PageWorker(Executors.newSingleThreadExecutor());
    private final LatestLoad catalogLoads = new LatestLoad(), lights = new LatestLoad();
    private final RecyclerView.RecycledViewPool posters = new RecyclerView.RecycledViewPool();
    private final android.os.Handler pageUi = new android.os.Handler(android.os.Looper.getMainLooper());
    private final WallpaperLoad<UserWallpaper.Staged> localImport = new WallpaperLoad<>(pageUi::post);
    private ImportRequest importRequest;

    private record ImportRequest(long deadline, CancellationSignal signal, UserWallpaper.TempOutput temp,
                                 AtomicReference<InputStream> input) {
        ImportRequest() {
            this(SystemClock.elapsedRealtime() + IMPORT_TIMEOUT_MS, new CancellationSignal(),
                    new UserWallpaper.TempOutput(), new AtomicReference<>());
        }

        boolean expired() { return SystemClock.elapsedRealtime() >= deadline; }
    }

    private Future<?> importTask;
    private Runnable importTimeout;
    private volatile boolean pageClosed;
    private final PageCallbacks<WallpaperGalleryActivity> callbacks = new PageCallbacks<>(this);
    private final PageConnections previewRequests = new PageConnections(TvCloud::open);
    private final Map<String, List<JSONObject>> playableByCategory = new HashMap<>();
    private final List<JSONObject> allPlayable = new ArrayList<>();

    private boolean animateFocus;
    private Typeface fontRegular;
    private Typeface fontMedium;
    private Typeface fontLight;
    private int screenW;
    private int padH;
    private int cardGap;
    private int cardW;
    private int cardH;
    /** One layout unit, shared with the screensaver page so the tabs line up with both pages. */
    private float unit;

    private VerticalGridView shelvesGrid;
    private AmbientBackdropView backdrop;
    private FrameLayout header;
    private GalleryTabs tabs;
    private ScreensaverPage screensaverPage;
    private FrameLayout pages;
    private int tab = TAB_WALLPAPER;
    private ViewTreeObserver.OnPreDrawListener initialFocusLayout;
    enum CatalogSource { ONLINE, CACHED, LOCAL }
    private CatalogSource lastSource = CatalogSource.LOCAL;
    private boolean catalogResolved, resumed;
    private Set<String> awaitingDisplay;
    private int submittedCatalogRequest;
    private AmbientBackdropView.Scene wallpaperLight;
    private ImageView lightSource;
    private final Runnable lightPage = this::lightFromPoster;
    private final List<GalleryShelf> shelfModels = new ArrayList<>();
    private final ShelfAdapter shelfAdapter = new ShelfAdapter();
    private TextView statusPill;
    private boolean applying;
    private long requestSeq;
    private Download download;
    private PosterHolder downloadHolder;

    /** The tapped card may be a shuffle scope, distinct from the wallpaper being downloaded. */
    private static final class Download {
        final long seq;
        final WallpaperVideoCache.Pin pin = new WallpaperVideoCache.Pin();
        final String cardId, wallpaperId, label;
        float fraction = -1f;
        boolean complete;

        Download(long seq, String cardId, String wallpaperId, String label) {
            this.seq = seq;
            this.cardId = cardId;
            this.wallpaperId = wallpaperId;
            this.label = label;
        }
    }
    private String activeCatalogId = "";
    /** The catalogue last rendered, so the custom wallpaper row can be rebuilt after a LAN upload. */
    private JSONArray lastGroups = new JSONArray();
    private LanTransferDialog lanSheet;
    private final DialogSlot<android.app.Dialog> userMenu = new DialogSlot<>(android.app.Dialog::dismiss);
    /** Rows first shown before this time rise in gently; later rebinds (scrolling, refreshes) appear as they are. */
    private long entranceUntil;
    private final java.util.Set<String> enteredRows = new java.util.HashSet<>();

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(LauncherLocale.wrap(base));
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Config appearance = Config.load(this);
        animateFocus = appearance.animations && !appearance.reducedMotion;
        fontRegular = UiFont.get(this, R.string.font_regular);
        fontMedium = UiFont.get(this, R.string.font_medium);
        fontLight = UiFont.get(this, R.string.font_light);

        screenW = Math.max(dp(640), getResources().getDisplayMetrics().widthPixels);
        padH = Math.round(screenW * 0.052f);
        unit = ScreensaverPage.unit(this);
        cardGap = Math.round(screenW * 0.017f);
        // 3 full 16:9 cards inside safe viewport + ~28% of 4th card peeking naturally at the right edge.
        cardW = Math.round(screenW * 0.273f);
        cardH = Math.round(cardW * 9f / 16f);

        activeCatalogId = resolveActiveCatalogId();

        FrameLayout root = new FrameLayout(this);
        backdrop = new AmbientBackdropView(this, animateFocus);
        root.addView(backdrop, new FrameLayout.LayoutParams(-1, -1));
        pages = new FrameLayout(this);
        pages.setClipChildren(false);
        root.addView(pages, new FrameLayout.LayoutParams(-1, -1));
        shelvesGrid = new VerticalGridView(this);
        shelvesGrid.setNumColumns(1);
        shelvesGrid.setPadding(0, u(HEADER), 0, dp(30));
        shelvesGrid.setVerticalSpacing(dp(18));
        shelvesGrid.setClipChildren(false);
        shelvesGrid.setClipToPadding(false);
        shelvesGrid.setOverScrollMode(View.OVER_SCROLL_NEVER);
        shelvesGrid.setVerticalScrollBarEnabled(false);
        shelvesGrid.setWindowAlignment(BaseGridView.WINDOW_ALIGN_BOTH_EDGE);
        shelvesGrid.setWindowAlignmentOffsetPercent(50f);
        shelvesGrid.setItemAlignmentOffsetPercent(50f);
        shelvesGrid.setSaveChildrenPolicy(BaseGridView.SAVE_ALL_CHILD);
        shelvesGrid.setItemAnimator(null);
        shelvesGrid.setItemViewCacheSize(2);
        CompatApi.disableDefaultFocusHighlight(shelvesGrid);
        shelvesGrid.setAdapter(shelfAdapter);
        // Up from the first shelf goes to the tabs; Leanback keeps it otherwise.
        shelvesGrid.setOnKeyInterceptListener(event -> {
            if (event.getKeyCode() != android.view.KeyEvent.KEYCODE_DPAD_UP || shelvesGrid.getSelectedPosition() > 0
                    || secondActionFocused()) return false;
            if (event.getAction() == android.view.KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) tabs.focusSelected();
            return true;
        });
        shelvesGrid.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(RecyclerView view, int dx, int dy) { placeHeader(); }
        });
        shelvesGrid.addOnLayoutChangeListener((v, l, t, right, b, ol, ot, or, ob) -> placeHeader());
        pages.addView(shelvesGrid, new FrameLayout.LayoutParams(-1, -1));
        header = buildHeader();
        root.addView(header, new FrameLayout.LayoutParams(-1, u(HEADER), Gravity.TOP));

        setContentView(root);
        // Both tabs and the local actions are available before any filesystem or network work.
        tabs.focusSelected();
        initialFocusLayout = () -> {
            if (isFinishing() || focusFirstWallpaper()) endInitialFocus();
            else if (!tabs.hasFocus()) tabs.focusSelected();
            return true;
        };
        shelvesGrid.getViewTreeObserver().addOnPreDrawListener(initialFocusLayout);
        shelvesGrid.getViewTreeObserver().addOnPreDrawListener(() -> {
            if (awaitingDisplay != null && resumed && !pageClosed && !isFinishing() && !isDestroyed()
                    && tab == TAB_WALLPAPER && hasWindowFocus() && shelvesGrid.isShown()
                    && layoutReady(shelvesGrid) && catalogLoads.current(submittedCatalogRequest)) {
                NewBadges.get(this).wallpapers.markSeen(awaitingDisplay);
                awaitingDisplay = null;
            }
            return true;
        });
        if (animateFocus) entranceUntil = android.os.SystemClock.uptimeMillis() + 1200;
        GalleryShelf local = new GalleryShelf("custom", copy("自定义壁纸", "Custom wallpapers"),
                customActions());
        shelfModels.add(local);
        shelfAdapter.notifyItemInserted(0);
        render(lastGroups, lastSource);
        load();
    }

    private FrameLayout buildHeader() {
        FrameLayout bar = new FrameLayout(this);
        bar.setClipChildren(false);
        tabs = new GalleryTabs(this, new String[]{copy("壁纸", "Wallpaper"), copy("屏保", "Screensaver")},
                new int[]{R.drawable.ic_tab_wallpaper, R.drawable.ic_tab_screensaver}, fontMedium, unit, animateFocus,
                new GalleryTabs.Listener() {
            @Override public void onTab(int index) { openTab(index); }
            @Override public boolean onEnter(int index, boolean below) {
                if (index == TAB_SCREENSAVER) return screensaverPage.enter(below);
                return shelvesGrid.getChildCount() > 0 && shelvesGrid.requestFocus();
            }
        });
        FrameLayout.LayoutParams tabsLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        tabsLp.topMargin = u(GalleryTabs.TOP);
        tabsLp.setMarginStart(padH);
        bar.addView(tabs, tabsLp);

        statusPill = new TextView(this);
        statusPill.setText(copy("正在加载在线壁纸…", "Loading wallpapers…"));
        statusPill.setTextColor(INK_MUTED);
        statusPill.setTextSize(13f);
        statusPill.setTypeface(fontRegular);
        statusPill.setSingleLine(true);
        statusPill.setEllipsize(TextUtils.TruncateAt.END);
        statusPill.setMaxWidth(screenW / 2 - padH);
        statusPill.setPadding(dp(12), dp(5), dp(12), dp(5));
        statusPill.setBackground(roundRect(0x16FFFFFF, 0x22FFFFFF, 14));
        // Level with the tabs, whatever its own height.
        FrameLayout beside = new FrameLayout(this);
        beside.addView(statusPill, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL | Gravity.END));
        FrameLayout.LayoutParams statusLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                u(GalleryTabs.HEIGHT), Gravity.TOP | Gravity.END);
        statusLp.topMargin = u(GalleryTabs.TOP);
        statusLp.setMarginEnd(padH);
        bar.addView(beside, statusLp);
        return bar;
    }

    // ---- Tabs -------------------------------------------------------------------------------------------------

    private void openTab(int index) {
        if (index == tab) return;
        endInitialFocus();
        tab = index;
        lights.begin();
        boolean saver = index == TAB_SCREENSAVER;
        if (saver && screensaverPage == null) {
            screensaverPage = new ScreensaverPage(this, new ScreensaverPage.Host() {
                @Override public void focusTabs() { tabs.focusSelected(); }
                @Override public void light(AmbientBackdropView.Scene scene) {
                    if (tab == TAB_SCREENSAVER) backdrop.showScene(scene);
                }
                @Override public void post(Runnable action) { postPage(action); }
            }, this::runOnWorker, fontRegular, fontMedium, animateFocus);
            pages.addView(screensaverPage, new FrameLayout.LayoutParams(-1, -1));
        }
        statusPill.setAlpha(saver ? 0f : 1f);
        swap(saver ? shelvesGrid : screensaverPage, saver ? screensaverPage : shelvesGrid, saver ? 1 : -1);
        screensaverPage.setActive(saver);
        if (!saver) backdrop.showScene(wallpaperLight);
        placeHeader();
    }

    /** The new page slides in a little from its tab's side while the old one goes the other way. */
    private void swap(View out, View in, int side) {
        out.animate().cancel();
        in.animate().cancel();
        in.setVisibility(View.VISIBLE);
        if (!animateFocus) {
            out.setVisibility(View.INVISIBLE);
            in.setAlpha(1f);
            in.setTranslationX(0f);
            return;
        }
        out.animate().alpha(0f).translationX(-side * dpF(28)).setDuration(170)
                .setInterpolator(new android.view.animation.AccelerateInterpolator())
                .withEndAction(() -> out.setVisibility(View.INVISIBLE)).start();
        in.setAlpha(0f);
        in.setTranslationX(side * dpF(40));
        in.animate().alpha(1f).translationX(0f).setDuration(380).setStartDelay(60)
                .setInterpolator(CompatApi.easeOut()).start();
    }

    /** The tabs leave with the first shelf as the wallpapers scroll, and stay put over the screensaver page. */
    private void placeHeader() {
        float offset = 0f;
        if (tab == TAB_WALLPAPER && shelfAdapter.getItemCount() > 0) {
            RecyclerView.ViewHolder first = shelvesGrid.findViewHolderForAdapterPosition(0);
            offset = first == null ? (shelvesGrid.getChildCount() == 0 ? 0f : -u(HEADER))
                    : Math.min(0, Math.max(-u(HEADER), first.itemView.getTop() - shelvesGrid.getPaddingTop()));
        }
        header.setTranslationY(offset);
    }

    private void runOnWorker(Runnable job) {
        if (!pageClosed) try { worker.execute(job); } catch (java.util.concurrent.RejectedExecutionException closing) { }
    }

    /** Only the poster that still holds focus can replace the current scene. */
    private void lightFrom(ImageView poster) {
        lights.begin();
        lightSource = poster;
        pageUi.removeCallbacks(lightPage);
        if (poster != null) pageUi.postDelayed(lightPage, LIGHT_DELAY_MS);
    }

    private void lightFromPoster() {
        ImageView poster = lightSource;
        if (tab != TAB_WALLPAPER || poster == null
                || !(poster.getDrawable() instanceof android.graphics.drawable.BitmapDrawable)) return;
        Bitmap bitmap = ((android.graphics.drawable.BitmapDrawable) poster.getDrawable()).getBitmap();
        int request = lights.begin();
        backdropWorker.execute(() -> {
            if (!lights.current(request)) return;
            AmbientBackdropView.Scene scene = AmbientBackdropView.sceneFrom(bitmap);
            if (scene != null) postPage(() -> {
                if (!lights.current(request) || tab != TAB_WALLPAPER || poster != lightSource) return;
                wallpaperLight = scene;
                backdrop.showScene(scene);
            });
        });
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) endInitialFocus();
        return super.dispatchTouchEvent(event);
    }

    /** The lower of the two action tiles has focus: Up belongs to the one above it. */
    private boolean secondActionFocused() {
        View focus = getCurrentFocus();
        return focus != null && focus.getTag(R.id.hint) == Boolean.TRUE;
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_NUMPAD_ENTER:
                case KeyEvent.KEYCODE_BUTTON_A:
                case KeyEvent.KEYCODE_TAB:
                    endInitialFocus();
                    break;
                default:
                    break;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private void load() {
        File files = getFilesDir();
        ExecutorService jobs = worker;
        PageConnections requests = previewRequests;
        PageCallbacks<WallpaperGalleryActivity> ui = callbacks;
        NewBadges.Catalog badges = NewBadges.get(this).wallpapers;
        jobs.execute(() -> {
            AtomicFile cache = new AtomicFile(new File(files, "wallpaper-gallery-catalog.json"));
            JSONArray saved = null;
            try {
                byte[] bytes = TvCloud.read(cache.openRead(), WallpaperCatalogSnapshot.MAX_BYTES);
                saved = WallpaperCatalogSnapshot.decode(TvCloud.BASE, new String(bytes, Charset.forName("UTF-8")));
            } catch (Exception ignored) { /* No successful cached response. */ }
            final JSONArray cached = saved;
            if (cached != null) ui.post(page -> {
                page.render(cached, CatalogSource.CACHED);
                page.updateCatalogStatus(page.copy("已显示缓存 · 正在更新…", "Cached wallpapers · Updating…"), false);
            });
            if (jobs.isShutdown()) return;
            long request = badges.beginRequest();
            try {
                JSONObject response = WallpaperCatalogSnapshot.fetch(requests);
                JSONArray groups = WallpaperCatalogSnapshot.categories(response);
                badges.pageLoaded(request, WallpaperCatalogSnapshot.ids(groups));
                try {
                    byte[] bytes = WallpaperCatalogSnapshot.encode(TvCloud.BASE, response,
                            System.currentTimeMillis()).getBytes(Charset.forName("UTF-8"));
                    FileOutputStream stream = cache.startWrite();
                    try { stream.write(bytes); cache.finishWrite(stream); }
                    catch (IOException failure) { cache.failWrite(stream); throw failure; }
                } catch (Exception failure) {
                    android.util.Log.w("GenTV.Wallpaper", "Unable to save catalog cache", failure);
                }
                ui.post(page -> {
                    page.render(groups, CatalogSource.ONLINE);
                    page.catalogResolved = true;
                    page.updateCatalogStatus(null, false);
                });
            } catch (Exception error) {
                if (jobs.isShutdown()) return;
                badges.failed(request);
                android.util.Log.w("GenTV.Wallpaper", "Catalog refresh failed", error);
                ui.post(page -> {
                    page.catalogResolved = true;
                    if (cached != null) {
                        page.updateCatalogStatus(page.copy("网络不可用 · 显示上次内容", "Offline · Showing cached wallpapers"), true);
                    } else {
                        page.updateCatalogStatus(page.copy("离线模式 · 仅显示本地默认壁纸", "Offline · Default wallpaper only"), true);
                        page.renderOfflineFallback();
                    }
                });
            }
        });
    }

    private void renderOfflineFallback() {
        try {
            JSONArray fallback = new JSONArray();
            JSONObject def = new JSONObject()
                    .put("id", "default")
                    .put("title", "默认壁纸")
                    .put("titleEn", "Default wallpaper")
                    .put("kind", "image");
            fallback.put(new JSONObject()
                    .put("id", "images")
                    .put("title", "图片")
                    .put("titleEn", "Pictures")
                    .put("items", new JSONArray().put(def)));
            render(fallback, CatalogSource.LOCAL);
        } catch (Exception ignored) { }
    }

    private void render(JSONArray rawGroups, CatalogSource source) {
        lastGroups = rawGroups;
        lastSource = source;
        int request = catalogLoads.begin();
        catalogModels.execute(() -> {
            if (!catalogLoads.current(request)) return;
            try {
                CatalogModel model = buildCatalog(rawGroups, source);
                postPage(() -> {
                    if (!isFinishing() && !isDestroyed() && catalogLoads.current(request))
                        submitCatalog(model, source, request);
                });
            } catch (RuntimeException | OutOfMemoryError unavailable) {
                android.util.Log.w("GenTV.Wallpaper", "Cannot prepare the wallpaper catalogue", unavailable);
            }
        });
    }

    private static final class CatalogModel {
        final Map<String, List<JSONObject>> categories = new HashMap<>();
        final List<JSONObject> playable = new ArrayList<>();
        final List<GalleryShelf> shelves = new ArrayList<>();
        final Set<String> displayed = new java.util.HashSet<>();
        final Map<String, Boolean> downloaded = new HashMap<>();
    }

    private CatalogModel buildCatalog(JSONArray rawGroups, CatalogSource source) {
        CatalogModel model = new CatalogModel();
        // Index playable items per category first so Shuffle cards know available counts.
        Map<String, JSONObject> byId = new HashMap<>();
        for (int i = 0; i < rawGroups.length(); i++) {
            JSONObject g = rawGroups.optJSONObject(i);
            if (g == null) continue;
            String id = g.optString("id");
            byId.put(id, g);
            JSONArray items = g.optJSONArray("items");
            if (items == null) continue;
            List<JSONObject> list = new ArrayList<>();
            for (int j = 0; j < items.length(); j++) {
                JSONObject item = items.optJSONObject(j);
                if (item == null) continue;
                String kind = item.optString("kind");
                if (source != CatalogSource.LOCAL && ("video".equals(kind) || "image".equals(kind))) {
                    list.add(item);
                    model.playable.add(item);
                }
            }
            model.categories.put(id, list);
        }

        // The local files and download states are read here, off the UI thread.
        for (JSONObject item : model.playable) {
            String id = item.optString("id"), path = item.optString("path");
            model.downloaded.put(downloadKey(id, path), WallpaperDownloads.local(this, id, path) != null);
        }
        String shuffling = WallpaperShuffle.scope(this);
        String selected = BundledWallpapers.selected(this);
        String active = resolveActiveCatalogId();
        String[] order = {"pets", "nature", "dreamy", "images", "shuffle", "custom"};
        for (String catId : order) {
            JSONObject group = byId.get(catId);
            if ("shuffle".equals(catId)) group = buildShuffleGroup();
            else if ("custom".equals(catId)) group = buildCustomGroup();
            if (group == null) continue;
            String shelfTitle = "shuffle".equals(catId) ? copy("随机", "Shuffle")
                    : "custom".equals(catId) ? copy("自定义壁纸", "Custom wallpapers") : title(group);
            JSONArray items = visibleItems(group.optJSONArray("items"), model);
            if (items.length() > 0) {
                GalleryShelf shelf = new GalleryShelf(catId, shelfTitle, items);
                for (Poster poster : shelf.items) {
                    preparePoster(poster, model, active, shuffling, selected);
                    if (source != CatalogSource.LOCAL && ("image".equals(poster.kind) || "video".equals(poster.kind)))
                        model.displayed.add(poster.id);
                }
                model.shelves.add(shelf);
            }
        }
        return model;
    }

    private void preparePoster(Poster poster, CatalogModel model, String active, String shuffling, String selected) {
        if (KIND_ACTIONS.equals(poster.kind)) return;
        if (poster.user()) {
            poster.active = poster.id.equals(selected);
            poster.file = KIND_USER_VIDEO.equals(poster.kind)
                    ? UserWallpaper.videoPreview(this, poster.id) : UserWallpaper.image(this, poster.id);
            poster.artworkKey = "user:" + poster.id + ':' + poster.file.lastModified() + ':' + poster.file.length();
        } else if ("shuffle".equals(poster.kind)) {
            String scope = poster.item.optString("scope", "all");
            poster.active = scope.equals(shuffling);
            List<JSONObject> items = scopeItems(model, scope);
            poster.total = items.size();
            for (JSONObject item : items) if (Boolean.TRUE.equals(model.downloaded.get(
                    downloadKey(item.optString("id"), item.optString("path"))))) poster.ready++;
        } else {
            poster.active = shuffling.isEmpty() && poster.id.equals(active);
            poster.downloaded = Boolean.TRUE.equals(model.downloaded.get(
                    downloadKey(poster.id, poster.item.optString("path"))));
        }
    }

    private static String downloadKey(String id, String path) { return id + '\n' + path; }

    private void submitCatalog(CatalogModel model, CatalogSource source, int request) {
        List<GalleryShelf> previous = new ArrayList<>(shelfModels);
        int prior = shelvesGrid.getSelectedPosition();
        String key = prior >= 0 && prior < previous.size() ? previous.get(prior).id : null;
        playableByCategory.clear();
        playableByCategory.putAll(model.categories);
        allPlayable.clear();
        allPlayable.addAll(model.playable);

        String shuffling = WallpaperShuffle.scope(this);
        // Cached shelves may predate the saved queue. The offline default has no online pool at all.
        if (source == CatalogSource.ONLINE && !shuffling.isEmpty())
            WallpaperShuffle.updatePool(this, shuffling, candidatesForScope(shuffling));
        androidx.recyclerview.widget.DiffUtil.DiffResult diff = CatalogListDiff.between(previous, model.shelves,
                shelf -> shelf.id, GalleryShelf::sameContent);
        shelfModels.clear();
        shelfModels.addAll(model.shelves);
        diff.dispatchUpdatesTo(shelfAdapter);
        submittedCatalogRequest = request;
        awaitingDisplay = model.displayed.isEmpty() ? null : model.displayed;
        if (initialFocusLayout != null) {
            // Even an unchanged catalogue can make the custom-only fallback eligible.
            shelvesGrid.invalidate();
        } else if (key != null) {
            int next = CatalogListDiff.position(shelfModels, shelf -> shelf.id, key, prior);
            if (next != shelvesGrid.getSelectedPosition()) shelvesGrid.setSelectedPosition(next);
        }
    }

    /** Leanback can keep the old selection across inserts, and each shelf lays out its own adapter. */
    private boolean focusFirstWallpaper() {
        if (initialFocusLayout == null || shelfModels.isEmpty() || !layoutReady(shelvesGrid)) return false;
        GalleryShelf first = shelfModels.get(0);
        boolean custom = "custom".equals(first.id);
        if (custom && (!catalogResolved || !catalogLoads.current(submittedCatalogRequest))) return false;
        if ("shuffle".equals(first.id)) return false;

        RowHolder shelf = (RowHolder) shelvesGrid.findViewHolderForAdapterPosition(0);
        if (shelf == null) {
            shelvesGrid.setSelectedPosition(0);
            return false;
        }
        ShelfBinding binding = shelf.binding;
        if (binding == null || !first.id.equals(binding.id) || !layoutReady(binding.row)) return false;
        RecyclerView.ViewHolder item = binding.row.findViewHolderForAdapterPosition(0);
        if (item == null) {
            binding.row.setSelectedPosition(0);
            return false;
        }
        if (custom) return item.itemView.requestFocus();
        return item instanceof PosterHolder && ((PosterHolder) item).poster != null
                && ((PosterHolder) item).card.requestFocus();
    }

    private static boolean layoutReady(RecyclerView grid) {
        return !grid.hasPendingAdapterUpdates() && !grid.isLayoutRequested();
    }

    private void endInitialFocus() {
        if (initialFocusLayout == null) return;
        shelvesGrid.getViewTreeObserver().removeOnPreDrawListener(initialFocusLayout);
        initialFocusLayout = null;
    }

    /** Real wallpapers only: no placeholders and no Shuffle scope without candidates. */
    private static JSONArray visibleItems(JSONArray items, CatalogModel model) {
        JSONArray visible = new JSONArray();
        if (items == null) return visible;
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            String kind = item.optString("kind");
            if ("placeholder".equals(kind)) continue;
            if ("shuffle".equals(kind) && scopeItems(model, item.optString("scope", "all")).isEmpty()) continue;
            visible.put(item);
        }
        return visible;
    }

    private static List<JSONObject> scopeItems(CatalogModel model, String scope) {
        if ("all".equals(scope)) return model.playable;
        List<JSONObject> items = model.categories.get(scope);
        return items == null ? java.util.Collections.emptyList() : items;
    }

    /** Ensures the 5 requested shuffle options always appear cleanly under the "随机" shelf. */
    private JSONObject buildShuffleGroup() {
        try {
            JSONArray items = new JSONArray();
            items.put(shuffleItem("shuffle-all", "全部随机", "Shuffle all", "all"));
            items.put(shuffleItem("shuffle-pets", "随机播放萌宠", "Shuffle pets", "pets"));
            items.put(shuffleItem("shuffle-nature", "随机播放自然", "Shuffle nature", "nature"));
            items.put(shuffleItem("shuffle-dreamy", "随机播放唯美", "Shuffle dreamy", "dreamy"));
            items.put(shuffleItem("shuffle-images", "随机播放图片", "Shuffle pictures", "images"));
            return new JSONObject()
                    .put("id", "shuffle")
                    .put("title", "随机")
                    .put("titleEn", "Shuffle")
                    .put("items", items);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private JSONObject shuffleItem(String id, String zh, String en, String scope) throws Exception {
        return new JSONObject()
                .put("id", id)
                .put("title", zh)
                .put("titleEn", en)
                .put("kind", "shuffle")
                .put("scope", scope);
    }

    /**
     * The custom wallpaper row: LAN transfer and add-from-file first, then what the user added, newest first.
     * Wallpapers downloaded from the online gallery are on the TV the same way but stay in their own rows.
     */
    private JSONArray customActions() {
        JSONArray items = new JSONArray();
        try { items.put(new JSONObject().put("id", "custom-actions").put("kind", KIND_ACTIONS)); }
        catch (org.json.JSONException impossible) { throw new AssertionError(impossible); }
        return items;
    }

    private JSONObject buildCustomGroup() {
        try {
            JSONArray items = customActions();
            Set<String> online = WallpaperDownloads.onlineIds(this);
            for (String id : UserWallpaper.ids(this)) {
                if (online.contains(id)) continue;
                boolean video = UserWallpaper.isVideo(id);
                String name = getString(video ? R.string.wallpaper_user_video : R.string.wallpaper_user_image);
                items.put(new JSONObject().put("id", id).put("kind", video ? KIND_USER_VIDEO : KIND_USER_IMAGE)
                        .put("title", name).put("titleEn", name));
            }
            return new JSONObject().put("id", "custom").put("items", items);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static final class Poster {
        final JSONObject item;
        final String id, kind, content;
        String artworkKey;
        File file;
        boolean active, downloaded;
        int ready, total;

        Poster(JSONObject item) {
            this.item = item;
            id = item.optString("id");
            kind = item.optString("kind");
            content = item.toString();
        }

        boolean user() { return KIND_USER_IMAGE.equals(kind) || KIND_USER_VIDEO.equals(kind); }

        boolean sameContent(Poster other) {
            return content.equals(other.content) && active == other.active && downloaded == other.downloaded
                    && ready == other.ready && total == other.total
                    && java.util.Objects.equals(artworkKey, other.artworkKey);
        }
    }

    private static final class GalleryShelf {
        final String id, title;
        final List<Poster> items = new ArrayList<>();
        GalleryShelf(String id, String title, JSONArray raw) {
            this.id = id;
            this.title = title;
            for (int i = 0; i < raw.length(); i++) items.add(new Poster(raw.optJSONObject(i)));
        }

        boolean sameContent(GalleryShelf other) {
            if (!title.equals(other.title) || items.size() != other.items.size()) return false;
            for (int i = 0; i < items.size(); i++) if (!items.get(i).sameContent(other.items.get(i))) return false;
            return true;
        }
    }

    private static final class RowHolder extends RecyclerView.ViewHolder {
        ShelfBinding binding;
        RowHolder(FrameLayout view) { super(view); }
    }

    private static RecyclerView.LayoutParams gridParams(ViewGroup parent, int width) {
        // Leanback requires its own GridLayoutManager.LayoutParams, including on RecyclerView 1.3.
        RecyclerView.LayoutParams params = ((RecyclerView) parent).getLayoutManager().generateDefaultLayoutParams();
        params.width = width;
        params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        return params;
    }

    private final class ShelfAdapter extends RecyclerView.Adapter<RowHolder> {
        @Override public int getItemCount() { return shelfModels.size(); }
        @Override public RowHolder onCreateViewHolder(ViewGroup parent, int type) {
            FrameLayout holder = new FrameLayout(WallpaperGalleryActivity.this);
            holder.setClipChildren(false);
            holder.setClipToPadding(false);
            holder.setLayoutParams(gridParams(parent, ViewGroup.LayoutParams.MATCH_PARENT));
            return new RowHolder(holder);
        }
        @Override public void onBindViewHolder(RowHolder holder, int position) {
            FrameLayout frame = (FrameLayout) holder.itemView;
            GalleryShelf shelf = shelfModels.get(position);
            if (holder.binding == null || !shelf.id.equals(holder.binding.id)) {
                onViewRecycled(holder);
                holder.binding = buildShelf(shelf);
                frame.addView(holder.binding.section, new FrameLayout.LayoutParams(-1, -2));
                enter(frame, position + 1, shelf.id);
            } else {
                holder.binding.submit(shelf);
            }
        }

        @Override public void onViewRecycled(RowHolder holder) {
            if (holder.binding == null) return;
            holder.binding.row.setAdapter(null);
            PageImages.release(holder.binding.section);
            holder.binding = null;
            ((FrameLayout) holder.itemView).removeAllViews();
        }
    }

    /**
     * Apple-style arrival for a page row: it fades in while rising 16dp, decelerating to rest, each row 70 ms
     * after the one above. Only a row's first appearance during the entrance moves; a reused view is reset.
     */
    private void enter(View row, int position, String key) {
        row.animate().cancel();
        row.setAlpha(1f);
        row.setTranslationY(0f);
        if (!animateFocus || android.os.SystemClock.uptimeMillis() > entranceUntil
                || !enteredRows.add(key)) return;
        row.setAlpha(0f);
        row.setTranslationY(dpF(16));
        row.animate().alpha(1f).translationY(0f)
                .setStartDelay(110 + 70L * Math.min(position, 6))
                .setDuration(560)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(2.4f))
                .start();
    }

    private final Map<String, String> rowSelections = new HashMap<>();

    private final class PosterAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private final ShelfBinding shelf;
        private List<Poster> items;

        PosterAdapter(ShelfBinding shelf, List<Poster> items) {
            this.shelf = shelf;
            this.items = items;
        }

        void submit(List<Poster> next) {
            List<Poster> previous = items;
            int prior = shelf.row.getSelectedPosition();
            String key = rowSelections.get(shelf.id);
            items = next;
            CatalogListDiff.between(previous, next, poster -> poster.id, Poster::sameContent).dispatchUpdatesTo(this);
            int position = CatalogListDiff.position(next, poster -> poster.id, key, prior);
            if (key != null && position != shelf.row.getSelectedPosition()) shelf.row.setSelectedPosition(position);
            shelf.updateCount();
        }

        @Override public int getItemCount() { return items.size(); }

        @Override public int getItemViewType(int position) {
            return KIND_ACTIONS.equals(items.get(position).kind) ? 1 : 0;
        }

        @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
            if (type == 0) return buildCard(parent);
            FrameLayout frame = posterFrame(parent, actionColumnWidth());
            frame.addView(buildActionColumn(), new FrameLayout.LayoutParams(-1, -2));
            return new RecyclerView.ViewHolder(frame) { };
        }

        @Override public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
            if (holder instanceof PosterHolder) ((PosterHolder) holder).bind(shelf, items.get(position));
        }

        @Override public void onViewRecycled(RecyclerView.ViewHolder holder) {
            if (holder instanceof PosterHolder) ((PosterHolder) holder).reset();
        }
    }

    private final class ShelfBinding {
        final String id;
        final LinearLayout section;
        final TextView heading, count, chevron;
        final View leftFade, rightFade;
        final HorizontalGridView row;
        final PosterAdapter adapter;

        ShelfBinding(GalleryShelf model, LinearLayout section, TextView heading, TextView count, TextView chevron,
                     View leftFade, View rightFade, HorizontalGridView row) {
            id = model.id;
            this.section = section;
            this.heading = heading;
            this.count = count;
            this.chevron = chevron;
            this.leftFade = leftFade;
            this.rightFade = rightFade;
            this.row = row;
            adapter = new PosterAdapter(this, model.items);
        }

        void submit(GalleryShelf model) {
            if (!TextUtils.equals(heading.getText(), model.title)) heading.setText(model.title);
            updateHeader(model.items);
            adapter.submit(model.items);
        }

        void updateHeader(List<Poster> posters) {
            int total = posters.size() - leadingActions(posters);
            count.setVisibility(total == 0 ? View.GONE : View.VISIBLE);
            chevron.setVisibility(posters.size() > 3 ? View.VISIBLE : View.GONE);
            int width = Math.round(count.getPaint().measureText(total + " / " + total)) + dp(18) + dp(2);
            ViewGroup.LayoutParams params = count.getLayoutParams();
            if (params.width != width) {
                params.width = width;
                count.setLayoutParams(params);
            }
        }

        void updateCount() {
            List<Poster> items = adapter.items;
            int total = items.size() - leadingActions(items);
            int position = row.getSelectedPosition() - leadingActions(items);
            boolean focused = row.hasFocus() && position >= 0 && position < total;
            String value = focused ? (position + 1) + " / " + total : String.valueOf(total);
            if (!TextUtils.equals(count.getText(), value)) count.setText(value);
            count.setTextColor(focused ? 0xF0FFFFFF : 0xB8DCE6F2);
            count.setSelected(focused);
        }

        void updateFades() {
            rightFade.setAlpha(row.canScrollHorizontally(1) ? 1f : 0f);
            leftFade.setAlpha(row.canScrollHorizontally(-1) ? 1f : 0f);
            chevron.setAlpha(row.canScrollHorizontally(1) ? 1f : 0.25f);
        }
    }

    private ShelfBinding buildShelf(GalleryShelf model) {
        LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setClipChildren(false);
        section.setClipToPadding(false);

        // Shelf header: category title + subtle count pill + faint right chevron hint when >3 items.
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(padH, 0, padH, dp(4));

        TextView heading = new TextView(this);
        heading.setText(model.title);
        heading.setTextColor(INK_LIGHT);
        heading.setTextSize(19f);
        heading.setTypeface(fontMedium);
        heading.setSingleLine(true);
        header.addView(heading);

        TextView countPill = new TextView(this);
        countPill.setTextColor(0xB8DCE6F2);
        countPill.setTextSize(12f);
        countPill.setTypeface(fontMedium);
        countPill.setPadding(dp(9), dp(2), dp(9), dp(2));
        countPill.setGravity(Gravity.CENTER);
        countPill.setSingleLine(true);
        countPill.setBackground(countPillSurface());
        LinearLayout.LayoutParams countLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        countLp.setMarginStart(dp(10));
        header.addView(countPill, countLp);

        header.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        TextView chevron = new TextView(this);
        chevron.setText("›");
        chevron.setTextColor(0x66FFFFFF);
        chevron.setTextSize(22f);
        chevron.setTypeface(fontLight);
        header.addView(chevron);

        section.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Edge-to-edge horizontal shelf with right/left dark fade vignettes.
        FrameLayout shelfFrame = new FrameLayout(this);
        shelfFrame.setClipChildren(false);
        shelfFrame.setClipToPadding(false);

        HorizontalGridView row = new HorizontalGridView(this);
        row.setNumRows(1);
        row.setHorizontalSpacing(cardGap);
        row.setWindowAlignment(BaseGridView.WINDOW_ALIGN_BOTH_EDGE);
        row.setWindowAlignmentOffsetPercent(50f);
        row.setItemAlignmentOffsetPercent(50f);
        row.setSaveChildrenPolicy(BaseGridView.SAVE_ALL_CHILD);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        row.setPadding(padH, dp(12), padH, dp(12));
        row.setOverScrollMode(View.OVER_SCROLL_NEVER);
        row.setHorizontalScrollBarEnabled(false);
        row.setItemAnimator(null);
        row.setHasFixedSize(true);
        row.setItemViewCacheSize(2);
        row.setRecycledViewPool(posters);
        shelfFrame.addView(row, new FrameLayout.LayoutParams(-1, cardH + dp(54)));

        // Soft dark obsidian edge-fade vignettes so the peeking 4th card melts cleanly into the screen edge.
        View rightFade = new View(this);
        rightFade.setFocusable(false);
        rightFade.setClickable(false);
        rightFade.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        rightFade.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0x0007090F, 0xB807090F, 0xF507090F}));
        rightFade.setAlpha(model.items.size() > 3 ? 1f : 0f);
        shelfFrame.addView(rightFade, new FrameLayout.LayoutParams(
                Math.round(screenW * 0.115f), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END));

        View leftFade = new View(this);
        leftFade.setFocusable(false);
        leftFade.setClickable(false);
        leftFade.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        leftFade.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xE807090F, 0x0007090F}));
        leftFade.setAlpha(0f);
        shelfFrame.addView(leftFade, new FrameLayout.LayoutParams(
                padH, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START));

        ShelfBinding binding = new ShelfBinding(model, section, heading, countPill, chevron, leftFade, rightFade, row);
        row.setAdapter(binding.adapter);
        row.setSelectedPosition(CatalogListDiff.position(model.items, poster -> poster.id, rowSelections.get(model.id), 0));
        row.addOnChildViewHolderSelectedListener(new OnChildViewHolderSelectedListener() {
            @Override public void onChildViewHolderSelected(RecyclerView parent,
                    RecyclerView.ViewHolder child, int position, int subposition) {
                if (position >= 0 && position < binding.adapter.items.size())
                    rowSelections.put(binding.id, binding.adapter.items.get(position).id);
                binding.updateCount();
            }
        });
        row.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(RecyclerView view, int dx, int dy) { binding.updateFades(); }
        });
        row.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> binding.updateFades());
        binding.updateHeader(model.items);
        binding.updateCount();
        section.addView(shelfFrame, new LinearLayout.LayoutParams(-1, -2));
        return binding;
    }

    private FrameLayout posterFrame(ViewGroup parent, int width) {
        FrameLayout frame = new FrameLayout(this);
        frame.setClipChildren(false);
        frame.setClipToPadding(false);
        frame.setLayoutParams(gridParams(parent, width));
        return frame;
    }

    private PosterHolder buildCard(ViewGroup parent) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setClipChildren(false);
        card.setClipToPadding(false);
        card.setFocusable(true);
        card.setClickable(true);
        CompatApi.disableDefaultFocusHighlight(card);

        // Poster frame with rounded outline clipping and crisp focus halo overlay.
        FrameLayout posterWrap = new FrameLayout(this);
        posterWrap.setClipChildren(false);
        posterWrap.setClipToPadding(false);

        final float radius = dpF(16);
        FrameLayout cover = new FrameLayout(this);
        CompatApi.roundClip(cover, radius);
        cover.setBackground(cardSurface());
        posterWrap.addView(cover, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ImageView userGlyph = new ImageView(this);
        cover.addView(customGlyph(userGlyph));

        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.addView(image, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // An online wallpaper not on the TV yet sits under a light charcoal veil; a downloaded one shows clear.
        View veil = new View(this);
        veil.setBackgroundColor(0x5214181F);
        cover.addView(veil, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Subtle dark gradient at bottom of real photos/videos for badge legibility.
        View bottomScrim = new View(this);
        bottomScrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x00000000, 0x55060910}));
        cover.addView(bottomScrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48), Gravity.BOTTOM));

        // Bottom-left frosted badge: "▶ 动态" on video cards.
        TextView badge = new TextView(this);
        badge.setText(copy("▶  动态", "▶  Motion"));
        badge.setTextColor(0xF5FFFFFF);
        badge.setTextSize(11f);
        badge.setTypeface(fontMedium);
        badge.setPadding(dp(10), dp(4), dp(10), dp(4));
        badge.setBackground(roundRect(0x9E0B101A, 0x2AFFFFFF, 12));
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.START);
        blp.setMargins(dp(10), 0, 0, dp(10));
        cover.addView(badge, blp);

        // Bottom-right: a download mark only on online wallpapers that still have to be downloaded.
        View state = new WallpaperCardMarks.DownloadState(this, false);
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(dp(24), dp(24),
                Gravity.BOTTOM | Gravity.END);
        slp.setMargins(0, 0, dp(10), dp(10));
        cover.addView(state, slp);

        // Shuffle: how much of its scope is on the TV already (those play at once, and offline).
        TextView ready = new TextView(this);
        ready.setTextColor(0xF5FFFFFF);
        ready.setTextSize(11f);
        ready.setTypeface(fontMedium);
        ready.setPadding(dp(10), dp(4), dp(10), dp(4));
        ready.setBackground(roundRect(0x9E0B101A, 0x2AFFFFFF, 12));
        FrameLayout.LayoutParams rlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.START);
        rlp.setMargins(dp(10), 0, 0, dp(10));
        cover.addView(ready, rlp);

        // Top-right frosted badge with emerald dot: "使用中" on active wallpaper.
        LinearLayout activePill = new LinearLayout(this);
        activePill.setOrientation(LinearLayout.HORIZONTAL);
        activePill.setGravity(Gravity.CENTER_VERTICAL);
        activePill.setPadding(dp(9), dp(4), dp(10), dp(4));
        activePill.setBackground(roundRect(0xA60B101A, 0x2AFFFFFF, 12));

        View dot = new View(this);
        dot.setBackground(circleShape(EMERALD));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(6), dp(6));
        dlp.setMarginEnd(dp(6));
        activePill.addView(dot, dlp);

        TextView activeLabel = new TextView(this);
        activeLabel.setText(copy("使用中", "Active"));
        activeLabel.setTextColor(0xF5FFFFFF);
        activeLabel.setTextSize(11f);
        activeLabel.setTypeface(fontMedium);
        activePill.addView(activeLabel);

        FrameLayout.LayoutParams alp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        alp.setMargins(0, dp(10), dp(10), 0);
        cover.addView(activePill, alp);

        // Crisp border overlay (idle subtle hairline -> focused luminous pure white ring).
        View ring = new View(this);
        GradientDrawable ringIdle = borderDrawable(0x22FFFFFF, 0.75f, 16);
        GradientDrawable ringFocused = borderDrawable(FOCUS_WHITE, 2.2f, 16);
        ring.setBackground(ringIdle);
        posterWrap.addView(ring, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        card.addView(posterWrap, new LinearLayout.LayoutParams(cardW, cardH));

        // Floating borderless caption beneath poster.
        TextView caption = new TextView(this);
        caption.setTextColor(0xB8DCE6F2);
        caption.setTextSize(14f);
        caption.setTypeface(fontRegular);
        caption.setSingleLine(true);
        caption.setEllipsize(TextUtils.TruncateAt.END);
        caption.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams capLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        capLp.topMargin = dp(9);
        card.addView(caption, capLp);

        FrameLayout frame = posterFrame(parent, cardW);
        frame.addView(card, new FrameLayout.LayoutParams(-1, -2));
        PosterHolder holder = new PosterHolder(frame, card, cover, image, userGlyph, veil, bottomScrim, state, badge,
                ready, activePill, caption);
        card.setOnFocusChangeListener((v, focused) -> {
            ring.setBackground(focused ? ringFocused : ringIdle);
            caption.setTextColor(focused ? 0xFFFFFFFF : 0xB8DCE6F2);
            CompatApi.elevation(posterWrap, focused ? dpF(14) : 0f);
            springScale(card, focused ? 1.045f : 1f);
            ShelfBinding shelf = holder.shelf;
            if (focused) {
                lightFrom(image);
                if (shelf != null) shelf.updateCount();
            } else {
                if (lightSource == image) lightFrom(null);
                if (shelf != null) shelf.row.post(shelf::updateCount);
            }
        });
        card.setOnClickListener(v -> {
            Poster poster = holder.poster;
            if (poster == null || applying) return;
            if (poster.user()) useUserWallpaper(poster.id);
            else apply(poster.item, poster.kind, "default".equals(poster.id), holder);
        });
        card.setOnKeyListener((v, code, event) -> {
            Poster poster = holder.poster;
            if (poster == null || !poster.user() || code != android.view.KeyEvent.KEYCODE_MENU) return false;
            if (event.getAction() == android.view.KeyEvent.ACTION_UP && !event.isCanceled())
                showUserMenu(poster.id, title(poster.item), KIND_USER_VIDEO.equals(poster.kind));
            return true;
        });
        return holder;
    }

    private final class PosterHolder extends RecyclerView.ViewHolder {
        final View card;
        final FrameLayout cover;
        WallpaperCardMarks.DownloadProgress progress;
        final ImageView image, glyph;
        final View veil, scrim, state, badge, active;
        final TextView ready, caption;
        ShelfBinding shelf;
        Poster poster;

        PosterHolder(View frame, View card, FrameLayout cover, ImageView image, ImageView glyph, View veil, View scrim,
                     View state, View badge, TextView ready, View active, TextView caption) {
            super(frame);
            this.card = card;
            this.cover = cover;
            this.image = image;
            this.glyph = glyph;
            this.veil = veil;
            this.scrim = scrim;
            this.state = state;
            this.badge = badge;
            this.ready = ready;
            this.active = active;
            this.caption = caption;
        }

        void bind(ShelfBinding shelf, Poster next) {
            this.shelf = shelf;
            Poster previous = poster;
            poster = next;
            bindDownload();
            boolean shuffle = "shuffle".equals(next.kind), defaultImage = "default".equals(next.id);
            boolean catalog = !next.user() && !shuffle && !defaultImage;
            boolean video = "video".equals(next.kind) || KIND_USER_VIDEO.equals(next.kind);
            String name = title(next.item);
            caption.setText(name);
            glyph.setVisibility(next.user() ? View.VISIBLE : View.GONE);
            if (next.user()) glyph.setImageResource(video ? R.drawable.ic_wallpaper_video : R.drawable.ic_wallpaper_image);
            veil.setVisibility(catalog && !next.downloaded ? View.VISIBLE : View.GONE);
            state.setVisibility(veil.getVisibility());
            scrim.setVisibility(shuffle ? View.GONE : View.VISIBLE);
            badge.setVisibility(video ? View.VISIBLE : View.GONE);
            ready.setVisibility(shuffle ? View.VISIBLE : View.GONE);
            if (shuffle) ready.setText(copy("已下载 " + next.ready + " / 共 " + next.total,
                    next.ready + " of " + next.total + " on TV"));
            active.setVisibility(next.active ? View.VISIBLE : View.GONE);
            card.setContentDescription(catalog ? name + "，" + copy(next.downloaded ? "已下载" : "未下载",
                    next.downloaded ? "downloaded" : "not downloaded") : null);
            String preview = next.item.optString("preview");
            if (previous == null || !previous.id.equals(next.id) || !previous.kind.equals(next.kind)
                    || !previous.item.optString("preview").equals(preview)
                    || !java.util.Objects.equals(previous.artworkKey, next.artworkKey)) {
                image.setImageDrawable(null);
                image.setTag(new Object());
                if (defaultImage) loadBundledCover(R.raw.wallpaper_default_preview, image);
                else if (shuffle) loadBundledCover(shuffleCover(next.item.optString("scope", "all")), image);
                else if (next.user()) loadUserCover(next, image);
                else if (!preview.isEmpty()) loadPreview(preview, image);
            }
            if (itemView.hasFocus()) {
                lightFrom(image);
                shelf.updateCount();
            }
        }

        void bindDownload() {
            if (download == null || poster == null || !poster.id.equals(download.cardId)) {
                unbindDownload();
                return;
            }
            if (progress != null && progress.matches(download.seq, download.wallpaperId)) return;
            if (downloadHolder != null) downloadHolder.unbindDownload();
            downloadHolder = this;
            progress = new WallpaperCardMarks.DownloadProgress(WallpaperGalleryActivity.this, download.seq,
                    download.wallpaperId, download.label, fontMedium, fontRegular, animateFocus);
            cover.addView(progress, new FrameLayout.LayoutParams(-1, -1));
            if (download.complete) progress.complete();
            else if (download.fraction >= 0) progress.setProgress(download.fraction);
        }

        void unbindDownload() {
            if (progress != null) cover.removeView(progress);
            progress = null;
            if (downloadHolder == this) downloadHolder = null;
        }

        void reset() {
            unbindDownload();
            if (lightSource == image) lightFrom(null);
            image.setTag(null);
            image.setImageDrawable(null);
            poster = null;
            shelf = null;
        }
    }

    private void applyPoster(ImageView image, Object binding, Bitmap bitmap) {
        if (image == null || image.getTag() != binding) return;
        image.setImageBitmap(bitmap);
        if (image == lightSource) lightFrom(image);
    }

    /**
     * A poster from memory at once, else from disk, else downloaded; a saved one is checked with the server at
     * most once a day and replaced only when it changed, so opening the page again loads nothing.
     */
    private void loadPreview(String preview, ImageView image) {
        Object binding = image.getTag();
        Bitmap ready = WallpaperPreviewCache.remembered(preview);
        if (ready != null) image.setImageBitmap(ready);
        Context app = getApplicationContext();
        ExecutorService jobs = worker;
        PageConnections requests = previewRequests;
        PageCallbacks<WallpaperGalleryActivity> ui = callbacks;
        java.lang.ref.WeakReference<ImageView> view = new java.lang.ref.WeakReference<>(image);
        jobs.execute(() -> {
            if (jobs.isShutdown()) return;
            Bitmap shown = WallpaperPreviewCache.remembered(preview);
            if (shown == null) {
                shown = WallpaperPreviewCache.cached(app, preview, 640);
                Bitmap saved = shown;
                if (saved != null) ui.post(page -> {
                    ImageView target = view.get();
                    page.applyPoster(target, binding, saved);
                });
            }
            if (shown != null && !WallpaperPreviewCache.stale(app, preview)) return;
            try {
                Bitmap fresh = WallpaperPreviewCache.refresh(app, preview, assetUrl(preview), 640, requests);
                if (fresh != null) ui.post(page -> {
                    ImageView target = view.get();
                    page.applyPoster(target, binding, fresh);
                });
            } catch (IOException ignored) { /* Keep the saved poster. */ }
        });
    }

    /** The dim glyph a user wallpaper shows until its picture loads (or when its still is blank). */
    private View customGlyph(ImageView glyph) {
        FrameLayout holder = new FrameLayout(this);
        holder.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        glyph.setScaleType(ImageView.ScaleType.FIT_CENTER);
        glyph.setAlpha(0.32f);
        holder.addView(glyph, new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER));
        return holder;
    }

    private static int leadingActions(List<Poster> items) {
        return !items.isEmpty() && KIND_ACTIONS.equals(items.get(0).kind) ? 1 : 0;
    }

    private static final int ACTION_GAP_DP = 12;

    /** Two tiles plus their gap fill exactly the poster height, so the slot lines up with the cards. */
    private int actionTileHeight() {
        return Math.max(dp(44), (cardH - dp(ACTION_GAP_DP)) / 2);
    }

    /** Padding, icon, the space to the label and the longer label, measured in the label's face and size. */
    private int actionColumnWidth() {
        android.text.TextPaint paint = new android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(fontMedium);
        paint.setTextSize(14.5f * getResources().getDisplayMetrics().scaledDensity);
        float label = Math.max(paint.measureText(getString(R.string.wallpaper_lan_send)),
                paint.measureText(copy("从本地添加", "Add from storage")));
        return Math.max(dp(156), dp(18) + dp(22) + dp(12) + Math.round(label) + dp(22));
    }

    /**
     * LAN transfer above add-from-storage as two small rounded tiles, together exactly as tall as a poster:
     * a faint glass fill, a hairline edge, a line icon and its name. They take the posters' own focus (a white
     * ring and a slight lift), so the slot reads as part of the shelf. Up and Down move between them.
     */
    private View buildActionColumn() {
        int height = actionTileHeight();
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setClipChildren(false);
        column.setClipToPadding(false);
        View lan = actionTile(R.drawable.ic_wallpaper_send_lan, getString(R.string.wallpaper_lan_send),
                this::openLanTransfer);
        View add = actionTile(R.drawable.ic_wallpaper_add_local, copy("从本地添加", "Add from storage"),
                this::pickUserWallpaper);
        column.addView(lan, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height));
        LinearLayout.LayoutParams second = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height);
        second.topMargin = cardH - height * 2;
        column.addView(add, second);
        lan.setOnKeyListener((v, code, event) -> {
            if (code != android.view.KeyEvent.KEYCODE_DPAD_DOWN) return false;
            if (event.getAction() == android.view.KeyEvent.ACTION_DOWN) add.requestFocus();
            return true;
        });
        add.setTag(R.id.hint, Boolean.TRUE);
        add.setOnKeyListener((v, code, event) -> {
            if (code != android.view.KeyEvent.KEYCODE_DPAD_UP) return false;
            if (event.getAction() == android.view.KeyEvent.ACTION_DOWN) lan.requestFocus();
            return true;
        });
        FrameLayout slot = new FrameLayout(this);
        slot.setClipChildren(false);
        slot.setClipToPadding(false);
        slot.addView(column, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, cardH));
        return slot;
    }

    private View actionTile(int icon, String label, Runnable action) {
        FrameLayout tile = new FrameLayout(this);
        tile.setClipChildren(false);
        tile.setClipToPadding(false);
        tile.setFocusable(true);
        tile.setClickable(true);
        tile.setContentDescription(label);
        CompatApi.disableDefaultFocusHighlight(tile);

        final int radius = 14;
        View surface = new View(this);
        surface.setBackground(roundRect(0x12FFFFFF, 0, radius));
        tile.addView(surface, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.HORIZONTAL);
        content.setGravity(Gravity.CENTER_VERTICAL);
        content.setPadding(dp(18), 0, dp(16), 0);
        ImageView glyph = new ImageView(this);
        glyph.setImageResource(icon);
        CompatApi.imageTint(glyph, android.content.res.ColorStateList.valueOf(0xC8DCE6F2));
        content.addView(glyph, new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView text = new TextView(this);
        text.setText(label);
        text.setTextColor(0xB8DCE6F2);
        text.setTextSize(14.5f);
        text.setTypeface(fontRegular);
        text.setSingleLine(true);
        text.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textLp.setMarginStart(dp(12));
        content.addView(text, textLp);
        tile.addView(content, new FrameLayout.LayoutParams(-1, -1));

        View ring = new View(this);
        ring.setBackground(borderDrawable(0x22FFFFFF, 0.75f, radius));
        tile.addView(ring, new FrameLayout.LayoutParams(-1, -1));

        tile.setOnFocusChangeListener((v, focused) -> {
            surface.setBackground(roundRect(focused ? 0x24FFFFFF : 0x12FFFFFF, 0, radius));
            ring.setBackground(focused ? borderDrawable(FOCUS_WHITE, 2.2f, radius)
                    : borderDrawable(0x22FFFFFF, 0.75f, radius));
            int ink = focused ? 0xFFFFFFFF : 0xC8DCE6F2;
            CompatApi.imageTint(glyph, android.content.res.ColorStateList.valueOf(ink));
            text.setTextColor(focused ? 0xFFFFFFFF : 0xB8DCE6F2);
            text.setTypeface(focused ? fontMedium : fontRegular);
            CompatApi.elevation(tile, focused ? dpF(14) : 0f);
            springScale(tile, focused ? 1.045f : 1f);
        });
        tile.setOnClickListener(v -> action.run());
        return tile;
    }

    /**
     * A cover that ships with the app: from memory at once, else decoded off the main thread. On a TV with a slow
     * JPEG decoder and full storage, decoding it while the row was laid out stopped the page responding.
     */
    private void loadBundledCover(int resource, ImageView image) {
        Object binding = image.getTag();
        String key = "bundled:" + resource;
        Bitmap ready = WallpaperPreviewCache.remembered(key);
        if (ready != null) { image.setImageBitmap(ready); return; }
        if (pageClosed) return;
        long ticket = WallpaperPreviewCache.ticket();
        bundledCovers.execute(() -> {
            Bitmap bitmap;
            try {
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inScaled = false;   // The card crops it to fit; density has no say.
                bitmap = BitmapFactory.decodeResource(getResources(), resource, options);
            } catch (RuntimeException | OutOfMemoryError unavailable) {
                return;   // The card keeps its plain surface.
            }
            if (bitmap == null) return;
            WallpaperPreviewCache.remember(key, bitmap, ticket);
            postPage(() -> applyPoster(image, binding, bitmap));
        });
    }

    /**
     * The user's picture, or the still saved with an added video. A still that is one flat colour (the blank
     * frame some TV decoders give) is left out so the card keeps its glyph instead of a green square.
     */
    private void loadUserCover(Poster poster, ImageView image) {
        Object binding = image.getTag();
        long ticket = WallpaperPreviewCache.ticket();
        File file = poster.file;
        String key = poster.artworkKey;
        Bitmap ready = WallpaperPreviewCache.remembered(key);
        if (ready != null) { image.setImageBitmap(ready); return; }
        worker.execute(() -> {
            Bitmap bitmap = null;
            try {
                if (!file.isFile()) return;
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(file.getPath(), options);
                if (options.outWidth <= 0 || options.outHeight <= 0) return;
                options.inJustDecodeBounds = false;
                options.inSampleSize = 1;
                while (options.outWidth / (options.inSampleSize * 2) >= cardW
                        && options.outHeight / (options.inSampleSize * 2) >= cardH) options.inSampleSize *= 2;
                options.inPreferredConfig = Bitmap.Config.RGB_565;
                bitmap = BitmapFactory.decodeFile(file.getPath(), options);
                if (bitmap == null) return;
                if (WallpaperThumbnail.flat(bitmap)) { bitmap.recycle(); return; }
                WallpaperPreviewCache.remember(key, bitmap, ticket);
                Bitmap shown = bitmap;
                postPage(() -> applyPoster(image, binding, shown));
            } catch (RuntimeException | OutOfMemoryError ignored) {
                // The card keeps its glyph.
            }
        });
    }

    private void useUserWallpaper(String id) {
        if (importRequest != null) return;
        ProductEvents.send(this, "wallpaper", "action", "use_local");
        WallpaperShuffle.stop(this);
        saveActiveCatalogId("");
        BundledWallpapers.select(this, id);
        finish();
    }

    /**
     * The menu-key sheet for a wallpaper the user added: set it as the wallpaper, or delete its file. Deleting
     * asks once more on the same button, since the file cannot be recovered.
     */
    private void showUserMenu(String id, String name, boolean video) {
        if (applying) return;
        TvDialog sheet = new TvDialog(this);
        sheet.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(22), dp(22), dp(22), dp(20));

        TextView title = new TextView(this);
        title.setText(name);
        title.setTextColor(INK_LIGHT);
        title.setTextSize(18f);
        title.setTypeface(fontMedium);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(dp(6), 0, dp(6), 0);
        body.addView(title);
        TextView subtitle = new TextView(this);
        subtitle.setText(video ? copy("视频壁纸 · 自定义", "Motion wallpaper · Custom")
                : copy("图片壁纸 · 自定义", "Picture wallpaper · Custom"));
        subtitle.setTextColor(INK_MUTED);
        subtitle.setTextSize(12.5f);
        subtitle.setTypeface(fontRegular);
        subtitle.setPadding(dp(6), dp(3), dp(6), 0);
        body.addView(subtitle);

        boolean current = id.equals(BundledWallpapers.selected(this));
        TextView use = menuOption(current ? copy("正在使用", "In use") : copy("设置为壁纸", "Set as wallpaper"), false);
        LinearLayout.LayoutParams useLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, QuickSettingsGlass.size(this, R.dimen.glass_row_height));
        useLp.topMargin = dp(18);
        body.addView(use, useLp);
        TextView remove = menuOption(copy("删除文件", "Delete file"), true);
        LinearLayout.LayoutParams removeLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, QuickSettingsGlass.size(this, R.dimen.glass_row_height));
        removeLp.topMargin = dp(10);
        body.addView(remove, removeLp);

        use.setOnClickListener(v -> {
            sheet.dismiss();
            if (!current) useUserWallpaper(id);
        });
        boolean[] armed = {false};
        remove.setOnClickListener(v -> {
            if (!armed[0]) {
                armed[0] = true;
                remove.setText(copy("再按一次确认删除", "Press again to delete"));
                return;
            }
            sheet.dismiss();
            deleteUserWallpaper(id);
        });
        remove.setOnFocusChangeListener((v, focused) -> {
            if (!focused && armed[0]) {
                armed[0] = false;
                remove.setText(copy("删除文件", "Delete file"));
            }
            QuickSettingsGlass.lift(remove, focused, QuickSettingsGlass.motion(this));
        });

        sheet.setGlassContent(body);
        DialogMotion.configure(sheet, Math.min(dp(USER_MENU_WIDTH_DP), getResources().getDisplayMetrics().widthPixels - dp(48)),
                ViewGroup.LayoutParams.WRAP_CONTENT, .55f);
        if (DialogSlot.show(this, userMenu, sheet)) use.requestFocus();
    }

    private TextView menuOption(String label, boolean destructive) {
        TextView option = new TextView(this);
        option.setText(label);
        option.setTextSize(15f);
        option.setTypeface(fontMedium);
        option.setGravity(Gravity.CENTER_VERTICAL);
        option.setPadding(dp(18), 0, dp(18), 0);
        option.setSingleLine(true);
        option.setFocusable(true);
        option.setClickable(true);
        QuickSettingsGlass.action(option, destructive, false);
        return option;
    }

    private void deleteUserWallpaper(String id) {
        boolean current = id.equals(BundledWallpapers.selected(this));
        worker.execute(() -> {
            boolean removed = UserWallpaper.delete(getApplicationContext(), id);
            postPage(() -> {
                if (isDestroyed()) return;
                if (!removed) {
                    showStatus(copy("无法删除此文件", "Cannot delete this file"), true);
                    return;
                }
                // Home cannot play a file that is gone: fall back to the default wallpaper.
                if (current) {
                    WallpaperShuffle.stop(this);
                    saveActiveCatalogId("default");
                    BundledWallpapers.select(this, "classic");
                }
                showStatus(copy("已删除", "Deleted"), false);
                render(lastGroups, lastSource);
            });
        });
    }

    private void pickUserWallpaper() {
        if (applying) return;
        ActivityTransitions.start(this, new Intent(this, LocalWallpaperPickerActivity.class), PICK_WALLPAPER);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_WALLPAPER || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        String localPath = data.getStringExtra(LocalWallpaperPickerActivity.EXTRA_FILE_PATH);
        String root = data.getStringExtra(LocalWallpaperPickerActivity.EXTRA_FILE_ROOT);
        if (pageClosed || isFinishing() || applying || uri == null && localPath == null) return;
        applying = true;
        showStatus(copy("正在添加壁纸…", "Adding wallpaper…"), false);
        long request = localImport.begin();
        ImportRequest work = new ImportRequest();
        importRequest = work;
        importTimeout = () -> {
            if (localImport.finish(request)) endLocalImport(R.string.wallpaper_user_import_timeout);
        };
        pageUi.postDelayed(importTimeout, IMPORT_TIMEOUT_MS);
        try {
            importTask = LOCAL_IMPORTS.submit(importJob(new WeakReference<>(this), localImport, request,
                    getApplicationContext(), localPath, root, uri, work));
        } catch (RejectedExecutionException busy) {
            endLocalImport(R.string.wallpaper_user_import_busy);
        }
    }

    private static Runnable importJob(WeakReference<WallpaperGalleryActivity> owner, WallpaperLoad<UserWallpaper.Staged> load,
                                      long request, Context app, String path, String root, Uri uri, ImportRequest work) {
        return () -> load.run(request, () -> {
            try {
                return UserWallpaper.stageFile(app, path, root, uri, work.signal(), () -> {
                    if (!load.current(request) || work.expired() || Thread.currentThread().isInterrupted())
                        throw new OperationCanceledException();
                    work.signal().throwIfCanceled();
                }, work.temp(), work.input());
            } catch (Throwable failure) {
                work.temp().discard();
                throw failure;
            }
        }, (staged, error) -> {
            WallpaperGalleryActivity page = owner.get();
            if (page != null) page.finishLocalImport(work, staged, error);
            else work.temp().discard();
        }, UserWallpaper.Staged::discard);
    }

    private void finishLocalImport(ImportRequest work, UserWallpaper.Staged staged, Throwable error) {
        if (importRequest != work || pageClosed || isFinishing() || isDestroyed()) {
            work.temp().discard();
            return;
        }
        if (work.expired()) {
            endLocalImport(R.string.wallpaper_user_import_timeout);
            return;
        }

        // Completion, cancellation and timeout are serialized on this looper. Before this point the worker
        // has no finished file to publish, even if its I/O outlives the page or the deadline.
        String imported = null;
        try {
            if (staged != null) imported = staged.commit(() -> {
                if (work.expired()) throw new OperationCanceledException();
            });
        } catch (IOException | RuntimeException failure) {
            error = failure;
        } finally {
            work.temp().discard();
            clearLocalImport();
        }
        ProductEvents.send(this, "wallpaper", "action", "import_local", "result", imported == null ? "fail" : "ok");
        if (imported == null) {
            int message = work.expired() ? R.string.wallpaper_user_import_timeout
                    : error instanceof UserWallpaper.ImportFailure failure ? importErrorMessage(failure.reason)
                    : R.string.wallpaper_user_failed;
            android.util.Log.w("GenTV.Wallpaper", "Local wallpaper import failed", error);
            showStatus(getString(message), true);
            return;
        }
        WallpaperShuffle.stop(this);
        saveActiveCatalogId("");
        BundledWallpapers.select(this, imported);
        finish();
        UserWallpaper.prepareImportedPreview(getApplicationContext(), imported);
    }

    private void clearLocalImport() {
        if (importTimeout != null) pageUi.removeCallbacks(importTimeout);
        importTimeout = null;
        importRequest = null;
        importTask = null;
        applying = false;
    }

    private void endLocalImport(int message) {
        ImportRequest work = importRequest;
        if (work == null) return;
        localImport.invalidate();
        work.temp().discard();
        PageWorker.cancel(importTask, importTask == null || importTask.isDone() ? null : work.signal()::cancel);
        UserWallpaper.closeInputAsync(work.input());
        clearLocalImport();
        if (message != 0) showStatus(getString(message), true);
    }

    @Override public void onBackPressed() {
        if (importRequest != null) endLocalImport(R.string.wallpaper_user_import_cancelled);
        else super.onBackPressed();
    }

    static int importErrorMessage(UserWallpaper.ImportError error) {
        return switch (error) {
            case READ -> R.string.wallpaper_user_read_failed;
            case IMAGE_SIZE -> R.string.wallpaper_user_image_too_large;
            case VIDEO_SIZE -> R.string.wallpaper_user_video_too_large;
            case FORMAT -> R.string.wallpaper_user_invalid_format;
        };
    }

    /** Receives files over the LAN into the custom row without changing the current wallpaper. */
    private void openLanTransfer() {
        if (applying || (lanSheet != null && lanSheet.isShowing())) return;
        lanSheet = LanTransferDialog.show(this, fontMedium, fontRegular, (file, mime) -> {
            LanTransferDialog sheet = lanSheet;
            if (sheet != null) sheet.status(R.string.wallpaper_lan_importing);
            worker.execute(() -> {
                String id;
                try { id = UserWallpaper.importStaged(getApplicationContext(), file, mime); }
                catch (Exception | OutOfMemoryError error) { id = null; }
                finally { file.delete(); }
                String imported = id;
                postPage(() -> {
                    if (isDestroyed()) return;
                    ProductEvents.send(this, "wallpaper", "action", "import_lan", "result", imported == null ? "fail" : "ok");
                    if (imported == null) {
                        if (sheet != null) sheet.status(R.string.wallpaper_lan_import_failed);
                        return;
                    }
                    if (sheet != null) sheet.status(R.string.wallpaper_lan_added);
                    render(lastGroups, lastSource);
                });
            });
        });
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
    }

    @Override protected void onPause() {
        resumed = false;
        endLocalImport(R.string.wallpaper_user_import_cancelled);
        if (lanSheet != null) lanSheet.dismiss();
        lanSheet = null;
        super.onPause();
    }

    private List<JSONObject> candidatesForScope(String scope) {
        if ("all".equals(scope) || scope == null || scope.isEmpty()) return allPlayable;
        List<JSONObject> list = playableByCategory.get(scope);
        return list == null ? new ArrayList<>() : list;
    }

    private void apply(JSONObject item, String kind, boolean fallback, PosterHolder holder) {
        if (applying || pageClosed || isFinishing()) return;
        if (fallback && item.optString("path").isEmpty()) {
            ProductEvents.send(this, "wallpaper", "action", "apply_default");
            WallpaperShuffle.stop(this);
            saveActiveCatalogId("default");
            BundledWallpapers.select(this, "classic");
            finish();
            return;
        }
        boolean shuffle = "shuffle".equals(kind);
        String mode = shuffle ? "shuffle" : "single";
        final WallpaperShuffle.Round round;
        JSONObject chosen = item;
        if (shuffle) {
            // Shuffle is a mode: the scope plays on in a shuffled order (see WallpaperShuffle). Choosing the card
            // that is already playing moves to the next wallpaper now.
            String scope = item.optString("scope", "all");
            List<JSONObject> pool = candidatesForScope(scope);
            if (pool.isEmpty()) return;
            WallpaperShuffle.Item next;
            if (scope.equals(WallpaperShuffle.scope(this))) {
                round = null;
                String skipped = WallpaperShuffle.skip(this);
                if (skipped != null) {
                    BundledWallpapers.select(this, skipped);
                    finish();
                    return;
                }
                next = WallpaperShuffle.nextToDownload(this);
            } else {
                round = new WallpaperShuffle.Round(scope, pool, activeCatalogId);
                next = round.first(this);
            }
            if (next == null) return;
            chosen = null;
            for (JSONObject candidate : pool) if (next.id.equals(candidate.optString("id"))) chosen = candidate;
            if (chosen == null) return;
        } else {
            round = null;
        }

        final JSONObject target = chosen;
        final boolean targetIsVideo = "video".equals(target.optString("kind"));
        final String targetId = target.optString("id");
        final String path = target.optString("path");
        WallpaperShuffle.Item shuffleItem = shuffle ? WallpaperShuffle.Item.of(target) : null;

        // Already on the TV: apply it now, no network.
        try (WallpaperVideoCache.Pin pin = new WallpaperVideoCache.Pin()) {
            String local = pin.cached(this, targetId, path);
            if (local != null) {
                applySelection(targetId, local, round, shuffleItem, false);
                return;
            }
        }

        applying = true;
        String label = shuffle ? copy("正在下载「" + title(target) + "」", "Downloading " + title(target))
                : copy("正在下载", "Downloading");
        Download request = new Download(++requestSeq, item.optString("id"), targetId, label);
        download = request;
        holder.bindDownload();

        worker.execute(() -> {
            String selection = null;
            String failureMessage = copy("下载失败，请重试", "Download failed. Try again.");
            try {
                if ("default".equals(targetId) && path.isEmpty()) {
                    selection = "classic";
                } else {
                    selection = downloadOnlineWallpaper(targetId, path, targetIsVideo, request);
                }
            } catch (Exception error) {
                android.util.Log.w("GenTV.Wallpaper", "Wallpaper download/import failed", error);
                ProductEvents.send(this, "wallpaper", "action", "apply_online", "result", "fail", "mode", mode,
                        "reason", ProductEvents.reason(error));
                if (error instanceof java.net.UnknownHostException)
                    failureMessage = copy("无法解析壁纸服务地址，请检查网络后重试", "Cannot resolve wallpaper service. Check your network and retry.");
                else if (error instanceof java.net.SocketTimeoutException)
                    failureMessage = copy("壁纸下载连接超时，请稍后重试", "Wallpaper download timed out. Please retry.");
                if (fallback && !WallpaperShuffle.active(this)) selection = "classic";
            }
            final String applied = selection;
            final String failure = failureMessage;
            postPage(() -> finishDownload(request, round, shuffleItem, applied, failure));
        });
    }

    private void updateDownload(Download request, float fraction) {
        if (download != request || request.complete) return;
        request.fraction = fraction;
        if (downloadHolder == null) return;
        WallpaperCardMarks.DownloadProgress progress = downloadHolder.progress;
        if (!progress.matches(request.seq, request.wallpaperId)) return;
        if (fraction < 0) progress.reset();
        else progress.setProgress(fraction);
    }

    private void clearDownload() {
        if (download == null) return;
        download.pin.close();
        download = null;
        applying = false;
        if (downloadHolder != null) downloadHolder.unbindDownload();
    }

    private void finishDownload(Download request, WallpaperShuffle.Round round, WallpaperShuffle.Item shuffleItem,
                                String applied, String failure) {
        if (download != request || request.complete) return;
        if (applied == null || isFinishing() || isDestroyed()) {
            clearDownload();
            if (!isFinishing() && !isDestroyed()) showStatus(failure, true);
            return;
        }
        request.complete = true;
        if (downloadHolder != null) downloadHolder.progress.complete();
        // A static check needs time on screen too. Completion must not depend on a bound card drawing.
        pageUi.postDelayed(() -> {
            if (download != request) return;
            try {
                if (!pageClosed && !isFinishing() && !isDestroyed())
                    applySelection(request.wallpaperId, applied, round, shuffleItem, true);
            } finally {
                clearDownload();
            }
        }, WallpaperCardMarks.DownloadProgress.COMPLETE_MS);
    }

    private void applySelection(String targetId, String local, WallpaperShuffle.Round round,
                                WallpaperShuffle.Item shuffleItem, boolean downloaded) {
        if (shuffleItem == null) {
            WallpaperShuffle.stop(this);
        } else {
            if (downloaded) WallpaperShuffle.adopt(this, local);
            WallpaperShuffle.showing(this, round, shuffleItem, local);
        }
        ProductEvents.send(this, "wallpaper", "action", "apply_online", "result", "ok",
                "mode", shuffleItem == null ? "single" : "shuffle", "source", downloaded ? "download" : "cache");
        saveActiveCatalogId(targetId);
        BundledWallpapers.select(this, local);
        finish();
    }

    /** Downloads an online wallpaper with a larger read budget and one retry on transient network drops. */
    private String downloadOnlineWallpaper(String targetId, String path, boolean targetIsVideo,
            Download request) throws IOException {
        IOException lastError = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            if (pageClosed || Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("Page closed");
            HttpURLConnection connection = previewRequests.open(assetUrl(path));
            connection.setReadTimeout(30000);
            connection.setRequestProperty("Accept-Encoding", "identity");
            try (HttpResponse response = new HttpResponse(connection)) {
                int status = response.status();
                if (status != 200) throw new HttpStatusException(status, "Wallpaper HTTP " + status);
                long size = CompatApi.contentLength(connection);
                java.io.InputStream counted = new java.io.FilterInputStream(response.takeBody()) {
                    private long read;
                    private int reported = -1;
                    private long lastReport;

                    @Override public int read() throws IOException {
                        int b = super.read();
                        if (b >= 0) advance(1);
                        else verifyComplete();
                        return b;
                    }

                    @Override public int read(byte[] buffer, int offset, int count) throws IOException {
                        int n = super.read(buffer, offset, count);
                        if (n > 0) advance(n);
                        else if (n < 0) verifyComplete();
                        return n;
                    }

                    private void verifyComplete() throws IOException {
                        if (size >= 0 && read != size) throw new java.io.EOFException("Incomplete wallpaper download");
                    }

                    private void advance(int n) {
                        read += n;
                        if (size <= 0) return;
                        int permille = (int) Math.min(1000, read * 1000 / size);
                        if (permille == reported) return;
                        long now = android.os.SystemClock.uptimeMillis();
                        if (permille < 1000 && now - lastReport < 50) return;
                        lastReport = now;
                        reported = permille;
                        postPage(() -> updateDownload(request, permille / 1000f));
                    }
                };
                String selection = UserWallpaper.importDownload(getApplicationContext(), counted, targetIsVideo);
                request.pin.hold(getApplicationContext(), selection);
                WallpaperDownloads.remember(getApplicationContext(), targetId, path, selection);
                return selection;
            } catch (IOException error) {
                lastError = error;
                if (attempt == 0 && retryableDownloadFailure(error)
                        && !pageClosed && !Thread.currentThread().isInterrupted()) {
                    postPage(() -> updateDownload(request, -1f));
                    continue;
                }
                throw error;
            } finally {
                previewRequests.release(connection);
            }
        }
        throw lastError;
    }

    /** Transient stream drops worth one automatic retry, including OkHttp's premature fixed-length EOF. */
    static boolean retryableDownloadFailure(Throwable error) {
        return error instanceof java.net.SocketTimeoutException
                || error instanceof java.net.SocketException
                || error instanceof java.io.EOFException
                || error instanceof java.net.ProtocolException;
    }

    private SharedPreferences settingsPrefs() {
        return getSharedPreferences(Config.SETTINGS_NAME, MODE_PRIVATE);
    }

    private String resolveActiveCatalogId() {
        String selected = BundledWallpapers.selected(this);
        if ("classic".equals(selected)) return "default";
        if (UserWallpaper.isVideo(selected) || UserWallpaper.isImage(selected)) {
            return settingsPrefs().getString(KEY_ACTIVE_CATALOG_ID, "");
        }
        return "";
    }

    private void saveActiveCatalogId(String id) {
        activeCatalogId = id == null ? "" : id;
        settingsPrefs().edit().putString(KEY_ACTIVE_CATALOG_ID, activeCatalogId).apply();
    }

    private void updateCatalogStatus(String message, boolean error) {
        if (importRequest != null) return;
        if (message == null) statusPill.setVisibility(View.GONE);
        else showStatus(message, error);
    }

    private void showStatus(String message, boolean error) {
        statusPill.setVisibility(View.VISIBLE);
        statusPill.setText(message);
        statusPill.setTextColor(error ? 0xFFFFD199 : 0xE6FFFFFF);
        statusPill.setBackground(roundRect(
                error ? 0x24FFAD42 : 0x1EFFFFFF,
                error ? 0x44FFAD42 : 0x2EFFFFFF, 14));
    }

    /** The shelf count's pill: brighter while its row has focus (selected), without new drawables per move. */
    private StateListDrawable countPillSurface() {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_selected}, roundRect(0x24FFFFFF, 0x36FFFFFF, 11));
        states.addState(new int[]{}, roundRect(0x16FFFFFF, 0x1EFFFFFF, 11));
        return states;
    }

    /** The smoked surface a card shows until its preview arrives. */
    private GradientDrawable cardSurface() {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF161E2C, 0xFF0E131D});
        d.setCornerRadius(dpF(16));
        return d;
    }

    private static int shuffleCover(String scope) {
        switch (scope == null ? "" : scope) {
            case "pets": return R.drawable.wallpaper_shuffle_pets;
            case "nature": return R.drawable.wallpaper_shuffle_nature;
            case "dreamy": return R.drawable.wallpaper_shuffle_dreamy;
            case "images": return R.drawable.wallpaper_shuffle_images;
            default: return R.drawable.wallpaper_shuffle_all;
        }
    }

    private void springScale(View view, float target) {
        if (!animateFocus) {
            view.setScaleX(target);
            view.setScaleY(target);
            return;
        }
        springAxis(view, DynamicAnimation.SCALE_X, R.id.panel, target);
        springAxis(view, DynamicAnimation.SCALE_Y, R.id.rows, target);
    }

    private void springAxis(View view, DynamicAnimation.ViewProperty prop, int tagKey, float target) {
        Object existing = view.getTag(tagKey);
        SpringAnimation anim;
        if (existing instanceof SpringAnimation) {
            anim = (SpringAnimation) existing;
        } else {
            anim = new SpringAnimation(view, prop, target);
            SpringForce force = new SpringForce(target);
            force.setStiffness(SpringForce.STIFFNESS_MEDIUM);
            force.setDampingRatio(SpringForce.DAMPING_RATIO_NO_BOUNCY);
            anim.setSpring(force);
            view.setTag(tagKey, anim);
        }
        anim.animateToFinalPosition(target);
    }

    static String assetUrl(String path) throws IOException {
        if (!path.matches("wallpapers/[A-Za-z0-9_%.-]+")
                || android.net.Uri.decode(path.substring(11)).matches(".*[/\\\\].*")) {
            throw new IOException("Invalid wallpaper path");
        }
        return TvCloud.BASE + path;
    }

    private String title(JSONObject item) {
        return copy(item.optString("title"), item.optString("titleEn"));
    }

    private String copy(String zh, String en) {
        return "zh".equals(CompatApi.locale(getResources().getConfiguration()).getLanguage()) ? zh : en;
    }

    private int u(float value) { return Math.round(value * unit); }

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

    private GradientDrawable borderDrawable(int borderColor, float strokeDp, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(Color.TRANSPARENT);
        shape.setCornerRadius(dpF(radiusDp));
        shape.setStroke(Math.max(1, Math.round(dpF(strokeDp))), borderColor);
        return shape;
    }

    private GradientDrawable circleShape(int fillColor) {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.OVAL);
        shape.setColor(fillColor);
        return shape;
    }

    private StateListDrawable pillSurface(int idleFill, int idleBorder, int radiusDp) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, roundRect(FOCUS_WHITE, 0, radiusDp));
        states.addState(new int[]{android.R.attr.state_pressed}, roundRect(0xDDFFFFFF, 0, radiusDp));
        states.addState(new int[]{}, roundRect(idleFill, idleBorder, radiusDp));
        return states;
    }

    private void postPage(Runnable action) {
        if (pageClosed) return;
        pageUi.post(() -> { if (!pageClosed) action.run(); });
    }

    private void closePage() {
        if (pageClosed) return;
        pageClosed = true;
        clearDownload();
        endInitialFocus();
        endLocalImport(0);
        callbacks.close();
        previewRequests.close();
        worker.shutdownNow();
        bundledCovers.shutdownNow();
        catalogLoads.close();
        lights.close();
        catalogModels.close();
        backdropWorker.close();
        pageUi.removeCallbacksAndMessages(null);
    }

    @Override protected void onStop() {
        if (isFinishing()) closePage();
        super.onStop();
    }

    @Override protected void onDestroy() {
        userMenu.close();
        closePage();
        if (screensaverPage != null) screensaverPage.close();
        backdrop.release();
        PageImages.release(findViewById(android.R.id.content));
        shelvesGrid.setAdapter(null);
        shelvesGrid.getRecycledViewPool().clear();
        posters.clear();
        shelfModels.clear();
        ViewGroup root = findViewById(android.R.id.content);
        root.removeAllViews();
        super.onDestroy();
    }

}
