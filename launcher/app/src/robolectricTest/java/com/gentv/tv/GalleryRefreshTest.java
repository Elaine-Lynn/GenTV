package com.gentv.tv;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Path;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import androidx.leanback.widget.HorizontalGridView;
import androidx.leanback.widget.VerticalGridView;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntSupplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w1280dp-h720dp-land-mdpi", application = Application.class)
public class GalleryRefreshTest {
    @Test public void wallpaperReadRequiresVisibleCommittedShelvesAndExcludesHiddenIds() throws Exception {
        try (ActivityController<WallpaperGalleryActivity> controller = wallpaperPage()) {
            WallpaperGalleryActivity page = controller.get();
            NewBadges.Catalog badges = NewBadges.get(page).wallpapers;
            badges.loaded(badges.beginRequest(), Collections.emptySet());
            badges.loaded(badges.beginRequest(), new HashSet<>(Arrays.asList("new", "new-second", "hidden")));
            JSONArray groups = catalog("new").put(catalog("hidden").getJSONObject(0).put("id", "unsupported"));
            render(page, groups);
            assertEquals(3, badges.newCount());
            controller.pause();
            drawGallery(page);
            assertEquals(3, badges.newCount());
            controller.resume().windowFocusChanged(true);
            drawGallery(page);
            assertEquals(1, badges.newCount());
            render(page, catalog("hidden"));
            page.finish();
            drawGallery(page);
            assertEquals(1, badges.newCount());
        }
    }

    @Test public void extensionsConfirmOnlySubmittedEntriesWhilePageIsActive() throws Exception {
        ActivityController<HomeContentSettingsActivity> controller = Robolectric.buildActivity(HomeContentSettingsActivity.class);
        PageCallbacks<?> callbacks = ReflectionHelpers.getField(controller.get(), "callbacks");
        callbacks.close();
        try (ActivityController<HomeContentSettingsActivity> active = controller.setup().windowFocusChanged(true)) {
            HomeContentSettingsActivity page = active.get();
            NewBadges.Catalog badges = NewBadges.get(page).extensions;
            badges.loaded(badges.beginRequest(), Collections.emptySet());
            badges.loaded(badges.beginRequest(), new HashSet<>(Arrays.asList("shown", "filtered")));
            String base = "https://catalog.example.invalid/tv/";
            List<ExtensionCatalog.Entry> entries = ExtensionCatalog.parse("{\"extensions\":["
                    + "{\"id\":\"shown\",\"package\":\"example.app\",\"source\":\"official\",\"name\":\"Demo\","
                    + "\"screenshots\":[{\"url\":\"" + base + "extensions/demo.jpg\"}]},"
                    + "{\"id\":\"filtered\"}]}", base, false);
            assertEquals(1, entries.size());
            active.pause();
            List<ExtensionCatalog.Entry> catalog = ReflectionHelpers.getField(page, "catalogEntries");
            catalog.addAll(entries);
            ReflectionHelpers.callInstanceMethod(page, "rebuildCatalog");
            ReflectionHelpers.callInstanceMethod(page, "renderGallery");
            drawGallery(page);
            assertEquals(2, badges.newCount());
            active.resume().windowFocusChanged(true);
            drawGallery(page);
            assertEquals(1, badges.newCount());
            badges.loaded(badges.beginRequest(), Collections.singleton("filtered"));
            assertEquals(1, badges.newCount());
        }
    }

    @Test public void offlineDefaultAndStaleCacheCannotReplaceTheSavedShuffleQueue() throws Exception {
        try (ActivityController<WallpaperGalleryActivity> controller = wallpaperPage()) {
            WallpaperGalleryActivity page = controller.get();
            SharedPreferences prefs = playing(page, "images", "saved");
            String queue = prefs.getString("queue", null);
            assertEquals(0, prefs.getInt("index", -1));
            ReflectionHelpers.callInstanceMethod(page, "renderOfflineFallback");
            awaitCatalog(page);
            assertEquals(queue, prefs.getString("queue", null));
            assertEquals(0, prefs.getInt("index", -1));
            render(page, catalog("stale"));
            assertEquals(queue, prefs.getString("queue", null));
            JSONArray fresh = catalog("online");
            fresh.getJSONObject(0).getJSONArray("items").getJSONObject(0).put("path", "wallpapers/online.jpg");
            render(page, fresh, WallpaperGalleryActivity.CatalogSource.ONLINE);
            assertEquals("online", new JSONArray(prefs.getString("queue", "[]")).getJSONObject(0).getString("id"));
        }
    }

    @Test public void failuresAndCancellationKeepThePlayingRoundIncludingItsPosition() throws Exception {
        try (ActivityController<WallpaperGalleryActivity> controller = wallpaperPage()) {
            WallpaperGalleryActivity page = controller.get();
            SharedPreferences prefs = playing(page, "images", "default");
            Map<String, ?> original = prefs.getAll();
            renderDownloadable(page, "default");
            AtomicInteger status = new AtomicInteger(503);
            ExecutorService worker = downloads(page, status::get);
            ShadowLooper main = shadowOf(Looper.getMainLooper());
            View all = cardAt(page, 1, 0);
            View images = cardAt(page, 1, 1);
            // Switching scope, exhausting the current round and failing an online default all used to mutate it.
            for (View card : new View[] {all, images, firstCard(page)}) {
                assertTrue(card.performClick());
                assertTrue((Boolean) ReflectionHelpers.getField(page, "applying"));
                assertEquals(original, prefs.getAll());
                worker.submit(() -> { }).get(5, TimeUnit.SECONDS);
                main.idleFor(500, TimeUnit.MILLISECONDS);
                assertFalse(page.isFinishing());
                assertFalse((Boolean) ReflectionHelpers.getField(page, "applying"));
                assertEquals(original, prefs.getAll());
                assertEquals("local", BundledWallpapers.selected(page));
            }
            status.set(200);
            assertTrue(all.performClick());
            worker.submit(() -> { }).get(5, TimeUnit.SECONDS);
            main.idle();
            assertNotNull(WallpaperDownloads.local(page, "default", "wallpapers/default.jpg"));
            assertEquals(original, prefs.getAll());
            page.finish();
            controller.pause().stop();
            main.idleFor(1, TimeUnit.SECONDS);
            assertEquals(original, prefs.getAll());
            assertEquals("local", BundledWallpapers.selected(page));
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void staticCheckDrawsBeforeTheNewRoundIsCommitted() throws Exception {
        try (ActivityController<WallpaperGalleryActivity> controller = wallpaperPage()) {
            WallpaperGalleryActivity page = controller.get();
            SharedPreferences prefs = playing(page, "pets", "saved");
            Map<String, ?> original = prefs.getAll();
            renderDownloadable(page, "online");
            ExecutorService worker = downloads(page, () -> 200);
            ReflectionHelpers.setField(page, "animateFocus", false);
            View card = cardAt(page, 1, 0);
            assertTrue(card.performClick());
            worker.submit(() -> { }).get(5, TimeUnit.SECONDS);
            ShadowLooper main = shadowOf(Looper.getMainLooper());
            main.idleFor(100, TimeUnit.MILLISECONDS);
            assertFalse(page.isFinishing());
            assertEquals(original, prefs.getAll());
            WallpaperCardMarks.DownloadProgress progress = find(card, WallpaperCardMarks.DownloadProgress.class);
            assertNotNull(progress);
            assertFalse((Boolean) ReflectionHelpers.getField(progress, "motion"));
            progress.layout(0, 0, 200, 140);
            progress.draw(new Canvas(Bitmap.createBitmap(200, 140, Bitmap.Config.ARGB_8888)));
            Path check = ReflectionHelpers.getField(progress, "checkPart");
            assertFalse(check.isEmpty());
            main.idleFor(400, TimeUnit.MILLISECONDS);
            assertTrue(page.isFinishing());
            assertNull(progress.getParent());
            assertEquals("all", WallpaperShuffle.scope(page));
            assertEquals(0, prefs.getInt("index", -1));
            assertEquals("online", new JSONArray(prefs.getString("queue", "[]")).getJSONObject(0).getString("id"));
            assertEquals(WallpaperDownloads.local(page, "online", "wallpapers/online.jpg"), prefs.getString("current", ""));
            assertEquals(prefs.getString("current", ""), BundledWallpapers.selected(page));
        }
    }

    @Test @SuppressWarnings({"rawtypes", "unchecked"})
    public void retryAppliesOnceWithNoDrawAfterProgressHolderRecycles() throws Exception {
        try (ActivityController<WallpaperGalleryActivity> controller = wallpaperPage()) {
            WallpaperGalleryActivity page = controller.get();
            SharedPreferences prefs = playing(page, "images", "saved");
            Map<String, ?> original = prefs.getAll();
            renderDownloadable(page, "online");
            AtomicInteger calls = new AtomicInteger();
            ExecutorService worker = downloads(page, () -> calls.incrementAndGet() == 1 ? 503 : 200);
            ReflectionHelpers.setField(page, "animateFocus", true);
            View card = firstCard(page);
            assertTrue(card.performClick());
            WallpaperCardMarks.DownloadProgress first = find(card, WallpaperCardMarks.DownloadProgress.class);
            assertNotNull(first);
            assertTrue(first.matches(1L, "online"));
            worker.submit(() -> { }).get(5, TimeUnit.SECONDS);
            ShadowLooper main = shadowOf(Looper.getMainLooper());
            main.idle();
            assertFalse((Boolean) ReflectionHelpers.getField(page, "applying"));
            assertEquals(original, prefs.getAll());
            assertNull(first.getParent());
            assertTrue(card.performClick());
            WallpaperCardMarks.DownloadProgress second = find(card, WallpaperCardMarks.DownloadProgress.class);
            assertTrue(second.matches(2L, "online"));
            assertFalse(second.matches(1L, "online"));
            assertFalse(second.matches(2L, "online-second"));
            HorizontalGridView row = find(shelves(page).findViewHolderForAdapterPosition(0).itemView,
                    HorizontalGridView.class);
            RecyclerView.ViewHolder holder = row.findViewHolderForAdapterPosition(0);
            RecyclerView.Adapter adapter = row.getAdapter();
            adapter.onViewRecycled(holder);
            adapter.onBindViewHolder(holder, 1);
            assertNull(second.getParent());
            assertNull(find(card, WallpaperCardMarks.DownloadProgress.class));
            worker.submit(() -> { }).get(5, TimeUnit.SECONDS);
            main.idleFor(600, TimeUnit.MILLISECONDS);
            assertTrue(page.isFinishing());
            assertFalse(WallpaperShuffle.active(page));
            assertFalse(prefs.contains("queue"));
            assertFalse((Boolean) ReflectionHelpers.getField(page, "applying"));
            assertEquals("online", ReflectionHelpers.getField(page, "activeCatalogId"));
            assertEquals(WallpaperDownloads.local(page, "online", "wallpapers/online.jpg"),
                    BundledWallpapers.selected(page));
            assertEquals(2, calls.get());
        }
    }

    @Test public void wallpaperTabsAndLocalActionsExistBeforeCatalogDelivery() {
        try (ActivityController<WallpaperGalleryActivity> controller =
                     wallpaperPage()) {
            View root = controller.get().findViewById(android.R.id.content);
            GalleryTabs tabs = find(root, GalleryTabs.class);
            VerticalGridView shelves = find(root, VerticalGridView.class);
            assertNotNull(tabs);
            assertTrue(tabs.hasFocusable());
            assertNotNull(shelves);
            assertEquals(1, shelves.getAdapter().getItemCount());
            drawGallery(controller.get());
            assertTrue(tabs.hasFocus());
        }
    }

    @Test public void cachedCatalogFocusesFirstBoundCardAfterResidualKeyUp() throws Exception {
        try (ActivityController<WallpaperGalleryActivity> controller = wallpaperPage()) {
            WallpaperGalleryActivity page = controller.get();
            drawGallery(page);
            page.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER));
            render(page, catalog("cached"));
            VerticalGridView shelves = shelves(page);
            assertTrue(shelves.hasPendingAdapterUpdates());
            shelves.getViewTreeObserver().dispatchOnPreDraw();
            assertTrue(tabs(page).hasFocus());

            drawGallery(page);
            assertTrue(firstCard(page).isFocused());

            tabs(page).focusSelected();
            render(page, catalog("refreshed"));
            drawGallery(page);
            assertTrue(tabs(page).hasFocus());
        }
    }

    @Test public void firstOnlineCatalogTakesFocusAfterEmptyCachedCatalog() throws Exception {
        try (ActivityController<WallpaperGalleryActivity> controller = wallpaperPage()) {
            WallpaperGalleryActivity page = controller.get();
            render(page, new JSONArray());
            drawGallery(page);
            assertTrue(tabs(page).hasFocus());

            ReflectionHelpers.setField(page, "catalogResolved", true);
            render(page, catalog("online"));
            drawGallery(page);
            assertTrue(firstCard(page).isFocused());
        }
    }

    @Test public void offlineDefaultWallpaperTakesInitialFocus() throws Exception {
        try (ActivityController<WallpaperGalleryActivity> controller = wallpaperPage()) {
            WallpaperGalleryActivity page = controller.get();
            drawGallery(page);
            ReflectionHelpers.setField(page, "catalogResolved", true);
            ReflectionHelpers.callInstanceMethod(page, "renderOfflineFallback");
            awaitCatalog(page);
            drawGallery(page);
            assertTrue(firstCard(page).isFocused());
        }
    }

    @Test public void customActionsOnlyTakeInitialFocusAfterCatalogResolves() throws Exception {
        try (ActivityController<WallpaperGalleryActivity> controller = wallpaperPage()) {
            WallpaperGalleryActivity page = controller.get();
            render(page, new JSONArray());
            drawGallery(page);
            assertTrue(tabs(page).hasFocus());

            ReflectionHelpers.setField(page, "catalogResolved", true);
            drawGallery(page);
            View focused = firstItem(page).findFocus();
            assertNotNull(focused);
            assertEquals(page.getString(R.string.wallpaper_lan_send), focused.getContentDescription());
        }
    }

    @Test public void navigationKeyDownCancelsPendingHandoff() throws Exception {
        try (ActivityController<WallpaperGalleryActivity> controller = wallpaperPage()) {
            WallpaperGalleryActivity page = controller.get();
            drawGallery(page);
            render(page, catalog("online"));
            page.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP));
            drawGallery(page);
            assertTrue(tabs(page).hasFocus());
        }
    }

    @Test public void touchDownCancelsPendingHandoff() throws Exception {
        try (ActivityController<WallpaperGalleryActivity> controller = wallpaperPage()) {
            WallpaperGalleryActivity page = controller.get();
            drawGallery(page);
            render(page, catalog("online"));
            MotionEvent touch = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 0f, 0f, 0);
            try {
                page.dispatchTouchEvent(touch);
            } finally {
                touch.recycle();
            }
            drawGallery(page);
            assertFalse(shelves(page).hasFocus());
        }
    }

    @Test public void switchingTabsCancelsPendingHandoffEvenAfterReturning() throws Exception {
        try (ActivityController<WallpaperGalleryActivity> controller = wallpaperPage()) {
            WallpaperGalleryActivity page = controller.get();
            drawGallery(page);
            render(page, catalog("online"));
            tabs(page).select(1);
            tabs(page).select(0);
            tabs(page).focusSelected();
            drawGallery(page);
            assertTrue(tabs(page).hasFocus());
        }
    }

    @Test public void extensionRefreshKeepsTheAttachedHeaderAndShelf() {
        try (ActivityController<HomeContentSettingsActivity> controller =
                     Robolectric.buildActivity(HomeContentSettingsActivity.class).create()) {
            ExtensionGallery gallery = find(controller.get().findViewById(android.R.id.content), ExtensionGallery.class);
            assertNotNull(gallery);
            gallery.submit(Collections.singletonList(entry("example.weather", "Weather")));
            GalleryTabs tabs = find(gallery, GalleryTabs.class);
            VerticalGridView grid = find(gallery, VerticalGridView.class);
            assertNotNull(grid);

            gallery.submit(Arrays.asList(entry("example.music", "Music"), entry("example.weather", "Weather")));
            assertSame(tabs, find(gallery, GalleryTabs.class));
            assertSame(grid, find(gallery, VerticalGridView.class));
            assertEquals(2, grid.getAdapter().getItemCount());
        }
    }

    private static HomeContentSettingsActivity.StoreEntry entry(String pkg, String name) {
        return new HomeContentSettingsActivity.StoreEntry(ExtensionCatalog.Presentation.NONE, name,
                "", "", "", "", "", "", false, true, Collections.emptyList(), Collections.emptyList(),
                null, pkg, null, null, null, false);
    }

    private static ActivityController<WallpaperGalleryActivity> wallpaperPage() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false);
        ActivityController<WallpaperGalleryActivity> controller = Robolectric.buildActivity(WallpaperGalleryActivity.class);
        // Supply catalog results explicitly so real cache and network timing cannot race the assertions.
        PageCallbacks<?> callbacks = ReflectionHelpers.getField(controller.get(), "callbacks");
        callbacks.close();
        return controller.setup().windowFocusChanged(true);
    }

    private static JSONArray catalog(String id) throws Exception {
        return new JSONArray().put(new JSONObject().put("id", "images").put("title", "Pictures")
                .put("items", new JSONArray()
                        .put(new JSONObject().put("id", id).put("kind", "image"))
                        .put(new JSONObject().put("id", id + "-second").put("kind", "image"))));
    }

    private static SharedPreferences playing(WallpaperGalleryActivity page, String scope, String id) throws Exception {
        JSONObject saved = new JSONObject().put("id", id).put("kind", "image").put("path", "wallpapers/" + id + ".jpg");
        WallpaperShuffle.Round round = new WallpaperShuffle.Round(scope, Collections.singletonList(saved), "");
        WallpaperShuffle.showing(page, round, round.first(page), "local");
        page.getSharedPreferences(com.gentv.tv.Config.SETTINGS_NAME, Context.MODE_PRIVATE)
                .edit().putString(BundledWallpapers.KEY, "local").apply();
        return page.getSharedPreferences("wallpaper_shuffle", Context.MODE_PRIVATE);
    }

    private static void renderDownloadable(WallpaperGalleryActivity page, String id) throws Exception {
        JSONArray groups = catalog(id);
        groups.getJSONObject(0).getJSONArray("items").getJSONObject(0).put("path", "wallpapers/" + id + ".jpg");
        render(page, groups);
        drawGallery(page);
    }

    private static ExecutorService downloads(WallpaperGalleryActivity page, IntSupplier status) {
        ExecutorService original = ReflectionHelpers.getField(page, "worker");
        original.shutdownNow();
        ExecutorService worker = Executors.newSingleThreadExecutor();
        ReflectionHelpers.setField(page, "worker", worker);
        PageConnections requests = new PageConnections(url -> new HttpURLConnection(new URL("https://test.invalid/")) {
            @Override public int getResponseCode() { return status.getAsInt(); }
            @Override public InputStream getInputStream() {
                return page.getResources().openRawResource(R.raw.wallpaper_default_preview);
            }
            @Override public void connect() { }
            @Override public void disconnect() { }
            @Override public boolean usingProxy() { return false; }
        });
        ReflectionHelpers.setField(page, "previewRequests", requests);
        return worker;
    }

    private static void render(WallpaperGalleryActivity page, JSONArray groups) throws Exception {
        render(page, groups, WallpaperGalleryActivity.CatalogSource.CACHED);
    }

    private static void render(WallpaperGalleryActivity page, JSONArray groups,
                               WallpaperGalleryActivity.CatalogSource source) throws Exception {
        ReflectionHelpers.callInstanceMethod(page, "render", ClassParameter.from(JSONArray.class, groups),
                ClassParameter.from(WallpaperGalleryActivity.CatalogSource.class, source));
        awaitCatalog(page);
    }

    private static void awaitCatalog(WallpaperGalleryActivity page) throws Exception {
        PageWorker models = ReflectionHelpers.getField(page, "catalogModels");
        models.submit(() -> { }).get(5, TimeUnit.SECONDS);
        LatestLoad loads = ReflectionHelpers.getField(page, "catalogLoads");
        ShadowLooper main = shadowOf(Looper.getMainLooper());
        // Stop when the diff is submitted, leaving its traversal for drawGallery.
        for (int i = 0; i < 20; i++) {
            if (loads.current(ReflectionHelpers.getField(page, "submittedCatalogRequest"))) return;
            main.runOneTask();
        }
        fail("Catalog model was not submitted");
    }

    private static void drawGallery(android.app.Activity page) {
        shadowOf(Looper.getMainLooper()).idle();
        View decor = page.getWindow().getDecorView();
        // Leanback may keep the old row visible for the first traversal after inserts.
        for (int pass = 0; pass < 2; pass++) {
            decor.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY));
            decor.layout(0, 0, 1280, 720);
            decor.getViewTreeObserver().dispatchOnPreDraw();
        }
    }

    private static GalleryTabs tabs(WallpaperGalleryActivity page) {
        return find(page.getWindow().getDecorView(), GalleryTabs.class);
    }

    private static VerticalGridView shelves(WallpaperGalleryActivity page) {
        return find(page.getWindow().getDecorView(), VerticalGridView.class);
    }

    private static View firstCard(WallpaperGalleryActivity page) {
        return cardAt(page, 0, 0);
    }

    private static View cardAt(WallpaperGalleryActivity page, int shelf, int item) {
        return ((ViewGroup) itemAt(page, shelf, item)).getChildAt(0);
    }

    private static View firstItem(WallpaperGalleryActivity page) {
        return itemAt(page, 0, 0);
    }

    private static View itemAt(WallpaperGalleryActivity page, int shelfPosition, int itemPosition) {
        RecyclerView.ViewHolder shelf = shelves(page).findViewHolderForAdapterPosition(shelfPosition);
        assertNotNull(shelf);
        HorizontalGridView row = find(shelf.itemView, HorizontalGridView.class);
        RecyclerView.ViewHolder item = row.findViewHolderForAdapterPosition(itemPosition);
        assertNotNull(item);
        return item.itemView;
    }

    private static <T extends View> T find(View view, Class<T> type) {
        if (type.isInstance(view)) return type.cast(view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                T found = find(group.getChildAt(i), type);
                if (found != null) return found;
            }
        }
        return null;
    }
}
