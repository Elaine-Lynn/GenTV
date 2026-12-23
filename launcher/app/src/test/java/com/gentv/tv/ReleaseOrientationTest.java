package com.gentv.tv;

import android.content.pm.ActivityInfo;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;

import static org.junit.Assert.*;

public class ReleaseOrientationTest {
    private static class Page { private ActivityInfo mActivityInfo; }
    private static class Renamed { private ActivityInfo info = new ActivityInfo(); }

    @Test public void anOrientationFixedByTheFirmwareIsCleared() {
        Page page = new Page();
        page.mActivityInfo = new ActivityInfo();
        page.mActivityInfo.screenOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
        assertTrue(CompatApi.releaseOrientation(page, Page.class));
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, page.mActivityInfo.screenOrientation);
    }

    @Test public void aFirmwareWithoutTheFieldIsLeftAlone() {
        assertFalse(CompatApi.releaseOrientation(new Page(), Page.class));
        assertFalse(CompatApi.releaseOrientation(new Renamed(), Renamed.class));
    }

    /** Android checks inside Activity.onCreate, so a translucent page must clear the orientation before calling it. */
    @Test public void everyTranslucentPageClearsItBeforeItIsCreated() throws Exception {
        String[] pages = {"ChildChallengeActivity", "RebuildCurtain", "CloudSettingsActivity", "QuickSettingsActivity",
                "ShareCodeActivity", "HomeSettingsActivity", "ProbeActivity", "ScreensaverActivity",
                "InputsRequestActivity", "AppLaunchActivity"};
        for (String page : pages) {
            File file = new File("src/main/java/com/gentv/tv/" + page + ".java");
            String source = new String(Files.readAllBytes(file.toPath()), "UTF-8");
            int cleared = source.indexOf("CompatApi.releaseOrientation(this);");
            assertTrue(page, cleared >= 0 && cleared < source.indexOf("super.onCreate("));
        }
    }
}
