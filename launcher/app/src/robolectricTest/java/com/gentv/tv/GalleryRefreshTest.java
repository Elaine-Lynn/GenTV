package com.gentv.tv;

import android.app.Application;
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
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w1280dp-h720dp-land-mdpi", application = Application.class)
public class GalleryRefreshTest {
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

    private static void render(WallpaperGalleryActivity page, JSONArray groups) throws Exception {
        ReflectionHelpers.callInstanceMethod(page, "render", ClassParameter.from(JSONArray.class, groups));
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

    private static void drawGallery(WallpaperGalleryActivity page) {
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
        return ((ViewGroup) firstItem(page)).getChildAt(0);
    }

    private static View firstItem(WallpaperGalleryActivity page) {
        RecyclerView.ViewHolder shelf = shelves(page).findViewHolderForAdapterPosition(0);
        assertNotNull(shelf);
        HorizontalGridView row = find(shelf.itemView, HorizontalGridView.class);
        RecyclerView.ViewHolder item = row.findViewHolderForAdapterPosition(0);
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
