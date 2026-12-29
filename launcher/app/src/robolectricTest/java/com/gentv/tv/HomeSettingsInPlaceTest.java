package com.gentv.tv;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w1280dp-h720dp-land-mdpi", application = Application.class)
public class HomeSettingsInPlaceTest {
    @Test public void changingGridAndWallpaperRetainsHomeViewsAndAdapter() {
        try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity home = controller.get();
            View root = home.findViewById(R.id.root);
            RecyclerView grid = home.findViewById(R.id.grid);
            RecyclerView.Adapter<?> adapter = grid.getAdapter();
            GridLayoutManager manager = (GridLayoutManager) grid.getLayoutManager();
            SharedPreferences prefs = home.getSharedPreferences(com.gentv.tv.Config.SETTINGS_NAME, Context.MODE_PRIVATE);

            controller.pause().stop();
            prefs.edit().putInt(com.gentv.tv.Config.COLUMNS_KEY, 7)
                    .putInt(TileStyle.SPACING_KEY, TileStyle.MIN_SPACING)
                    .putInt(TileStyle.CORNER_KEY, 8)
                    .putBoolean("animations", false)
                    .putInt(com.gentv.tv.Config.DOCK_OPACITY_KEY, 70).apply();
            BundledWallpapers.select(home, "classic");
            controller.restart().start().resume();

            assertSame(root, home.findViewById(R.id.root));
            assertSame(grid, home.findViewById(R.id.grid));
            assertSame(adapter, grid.getAdapter());
            assertSame(manager, grid.getLayoutManager());
            assertEquals(7, manager.getSpanCount());
            assertEquals(TileStyle.MIN_SPACING, TileStyle.spacing());
        }
    }
}
