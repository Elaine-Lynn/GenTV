package com.gentv.tv;

import android.app.Application;
import android.view.View;
import android.view.ViewGroup;

import androidx.leanback.widget.VerticalGridView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w1280dp-h720dp-land-mdpi", application = Application.class)
public class GalleryRefreshTest {
    @Test public void wallpaperTabsAndLocalActionsExistBeforeCatalogDelivery() {
        try (ActivityController<WallpaperGalleryActivity> controller =
                     Robolectric.buildActivity(WallpaperGalleryActivity.class).create()) {
            View root = controller.get().findViewById(android.R.id.content);
            GalleryTabs tabs = find(root, GalleryTabs.class);
            VerticalGridView shelves = find(root, VerticalGridView.class);
            assertNotNull(tabs);
            assertTrue(tabs.hasFocusable());
            assertNotNull(shelves);
            assertEquals(1, shelves.getAdapter().getItemCount());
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
