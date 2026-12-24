package com.gentv.tv;

import org.junit.Test;
import static org.junit.Assert.*;

public class HomeContentReloadTest {
    private static final String SOURCE = "com.gentv.example.homecontent/com.gentv.example.ExampleActivity";

    @Test public void anotherAppsInstallOrUpdateLeavesTheContent() {
        assertTrue(HomeContentReload.survivesPackage(SOURCE, "com.google.android.gms"));
        assertTrue(HomeContentReload.survivesPackage(SOURCE, "com.android.vending"));
        assertTrue(HomeContentReload.survivesPackage("com.ai.playtv/.MainActivity", "com.gentv.tv"));
    }

    @Test public void theSourceAppsOwnChangeEndsTheContent() {
        assertFalse(HomeContentReload.survivesPackage(SOURCE, "com.gentv.example.homecontent"));
        assertFalse(HomeContentReload.survivesPackage("com.ai.playtv/.MainActivity", "com.ai.playtv"));
    }

    @Test public void aPackageNameThatOnlyStartsTheSameIsAnotherApp() {
        assertTrue(HomeContentReload.survivesPackage(SOURCE, "com.gentv.example"));
        assertTrue(HomeContentReload.survivesPackage(SOURCE, "com.gentv.example.homecontent.extra"));
    }

    @Test public void anythingUnclearEndsTheContent() {
        assertFalse(HomeContentReload.survivesPackage(null, "com.android.vending"));
        assertFalse(HomeContentReload.survivesPackage(SOURCE, null));
        assertFalse(HomeContentReload.survivesPackage(SOURCE, ""));
        assertFalse(HomeContentReload.survivesPackage("not-a-component", "com.android.vending"));
        assertFalse(HomeContentReload.survivesPackage("/.MainActivity", "com.android.vending"));
    }

    @Test public void contentStaysWhileItsTileIsInTheFirstRow() {
        assertTrue(HomeContentReload.survivesTiles(SOURCE, 0, 4, false));
        assertTrue(HomeContentReload.survivesTiles(SOURCE, 3, 4, false));
        // A new app ahead of it moved the tile along the row.
        assertTrue(HomeContentReload.survivesTiles(SOURCE, 1, 6, false));
    }

    @Test public void contentEndsWhenItsTileLeavesTheFirstRow() {
        assertFalse(HomeContentReload.survivesTiles(SOURCE, 4, 4, false));
        assertFalse(HomeContentReload.survivesTiles(SOURCE, 9, 4, false));
    }

    @Test public void contentEndsWhenItsAppHasNoTile() {
        assertFalse(HomeContentReload.survivesTiles(SOURCE, -1, 4, false));
        assertFalse(HomeContentReload.survivesTiles(SOURCE, -1, 4, true));
        assertFalse(HomeContentReload.survivesTiles(null, 0, 4, false));
    }

    @Test public void everyTileOfASingleRowShowsContent() {
        assertTrue(HomeContentReload.survivesTiles(SOURCE, 9, 4, true));
    }

    @Test public void aDriveWithOtherAppsLeavesTheContent() {
        assertTrue(HomeContentReload.survivesPackages(SOURCE, new String[] {"com.xiaodianshi.tv.yst", "org.example.tv"}));
    }

    @Test public void aDriveWithTheContentsAppEndsIt() {
        assertFalse(HomeContentReload.survivesPackages(SOURCE,
                new String[] {"com.xiaodianshi.tv.yst", "com.gentv.example.homecontent"}));
    }

    @Test public void aBroadcastThatNamesNoPackageEndsTheContent() {
        assertFalse(HomeContentReload.survivesPackages(SOURCE, null));
        assertFalse(HomeContentReload.survivesPackages(SOURCE, new String[0]));
    }
}
