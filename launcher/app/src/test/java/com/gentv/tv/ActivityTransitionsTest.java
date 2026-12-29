package com.gentv.tv;

import android.content.Intent;

import org.junit.Test;

import static com.gentv.tv.ActivityTransitions.Route.CLOSE;
import static com.gentv.tv.ActivityTransitions.Route.GALLERY_FROM_PANEL;
import static com.gentv.tv.ActivityTransitions.Route.OPEN;
import static com.gentv.tv.ActivityTransitions.Route.SYSTEM;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ActivityTransitionsTest {
    @Test public void eachMotionPreferenceCanDisableTheTransition() {
        assertTrue(ActivityTransitions.enabled(true, false, true));
        assertFalse(ActivityTransitions.enabled(false, false, true));
        assertFalse(ActivityTransitions.enabled(true, true, true));
        assertFalse(ActivityTransitions.enabled(true, false, false));
    }

    @Test public void regularPagesOpenAndReturningToHomeCloses() {
        for (Class<?> page : new Class<?>[]{LauncherSettingsActivity.class, WallpaperGalleryActivity.class,
                HomeContentSettingsActivity.class, FileTransferActivity.class, ChildSettingsActivity.class,
                LocalWallpaperPickerActivity.class}) {
            assertEquals(OPEN, ActivityTransitions.route(page.getName(), false, false, 0));
            assertTrue(ActivityTransitions.Page.class.isAssignableFrom(page));
        }
        assertEquals(CLOSE, ActivityTransitions.route(MainActivity.class.getName(), true, false, 0));
        assertEquals(SYSTEM, ActivityTransitions.route(MainActivity.class.getName(), false, false, 0));
        assertEquals(SYSTEM, ActivityTransitions.route(FileTransferActivity.class.getName(), false, true,
                Intent.FLAG_ACTIVITY_NO_ANIMATION));
    }

    @Test public void specialActivitiesRetainTheirOwnTransitions() {
        for (Class<?> page : new Class<?>[]{QuickSettingsActivity.class, CloudSettingsActivity.class,
                ShareCodeActivity.class, HomeSettingsActivity.class, ChildChallengeActivity.class,
                AerialScreensaverActivity.class, WallpaperScreensaverActivity.class, FlipClockActivity.class,
                ClockActivity.class, RebuildCurtain.class}) {
            assertEquals(SYSTEM, ActivityTransitions.route(page.getName(), false, false, 0));
            assertFalse(ActivityTransitions.Page.class.isAssignableFrom(page));
        }
        assertEquals(GALLERY_FROM_PANEL,
                ActivityTransitions.route(WallpaperGalleryActivity.class.getName(), false, true, 0));
    }
}
