package com.gentv.tv;

import androidx.dynamicanimation.animation.SpringForce;
import androidx.dynamicanimation.animation.SpringFrames;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MotionTest {

    @Test
    public void dockAndShelfUseSoftMotionTimings() {
        assertEquals(240, Motion.dockScrollMs(false));
        assertEquals(220, Motion.dockScrollMs(true));
        assertEquals(180, Motion.TITLE_OUT_MS);
        assertEquals(200, Motion.TITLE_IN_MS);
        assertEquals(6f, Motion.TITLE_RISE_DP, 0f);
        assertEquals(200, Motion.POSTER_OUT_MS);
        assertEquals(220, Motion.POSTER_IN_MS);
    }

    @Test
    public void backdropUsesLighterBlurAndShortTransitions() {
        assertEquals(5, WallpaperBlur.RADIUS);
        assertEquals(0.88, WallpaperBlur.DIM, 0.0);
        assertEquals(200, Motion.BLUR_IN_MS);
        assertEquals(180, Motion.BLUR_OUT_MS);
        assertEquals(180, Motion.GLOW_IN_MS);
        assertEquals(220, Motion.GLOW_COLOR_MS);
    }

    @Test
    public void horizontalDockFocusDoesNotRestartAnActiveReturn() {
        int tolerance = 8;
        for (int remaining = 1; remaining <= tolerance; remaining++) {
            assertEquals(-remaining, Motion.dockParkingDelta(-remaining, tolerance, true, false));
            assertEquals(0, Motion.dockParkingDelta(-remaining, tolerance, false, true));
        }
        assertEquals(0, Motion.dockParkingDelta(-24, tolerance, false, true));
        assertEquals(0, Motion.dockParkingDelta(-1, tolerance, false, false));
        assertEquals(-24, Motion.dockParkingDelta(-24, tolerance, false, false));
    }

    @Test
    public void onlyADifferentVisiblePosterNeedsToFadeOutBeforeItsSwap() {
        assertFalse(Motion.animateImageSwap(true, false, 0.25f));
        assertTrue(Motion.animateImageSwap(true, true, 0.25f));
        assertFalse(Motion.animateImageSwap(true, true, 0f));
        assertFalse(Motion.animateImageSwap(false, true, 0.25f));
    }

    @Test
    public void blurRefreshBlendsVisibleFramesAndClearsFailedCaptures() {
        assertEquals(Motion.BlurUpdate.BLEND, Motion.blurUpdate(true, true, true, 0.25f));
        assertEquals(Motion.BlurUpdate.SHOW, Motion.blurUpdate(true, true, true, 0f));
        assertEquals(Motion.BlurUpdate.SHOW, Motion.blurUpdate(true, true, false, 0f));
        assertEquals(Motion.BlurUpdate.SHOW, Motion.blurUpdate(true, false, true, 0.25f));
        assertEquals(Motion.BlurUpdate.CLEAR, Motion.blurUpdate(false, true, true, 0.25f));
        assertEquals(Motion.BlurUpdate.CLEAR, Motion.blurUpdate(false, false, false, 0f));
    }

    @Test
    public void glowFadesBackFromItsCurrentAlphaOnlyWithFullMotion() {
        assertTrue(Motion.fadeInGlow(Motion.animateHome(true, false), 0f));
        assertTrue(Motion.fadeInGlow(Motion.animateHome(true, false), 0.45f));
        assertFalse(Motion.fadeInGlow(Motion.animateHome(true, false), 1f));
        assertFalse(Motion.fadeInGlow(Motion.animateHome(true, true), 0f));
        assertFalse(Motion.fadeInGlow(Motion.animateHome(false, false), 0f));
    }

    @Test
    public void cardFocusUsesGentleScaleAndLift() {
        assertEquals(170, Motion.cardMs(true, true, false));
        assertEquals(130, Motion.cardMs(false, true, false));
        assertEquals(1.06f, Motion.cardScale(true, false), 0f);
        assertEquals(1.08f, Motion.cardScale(true, true), 0f);
        assertEquals(-2f, Motion.CARD_LIFT_DP, 0f);
        assertEquals(4f, Motion.CARD_ELEVATION_DP, 0f);
        assertEquals(1.015f, Motion.BANNER_SCALE, 0f);
    }

    @Test
    public void wallpaperModeSettlesHomeBeforeTakingAndAfterRestoringTheSnapshot() throws Exception {
        File activity = new File("src/main/java/com/gentv/tv/MainActivity.java");
        String source = new String(Files.readAllBytes(activity.toPath()), StandardCharsets.UTF_8);
        assertInOrder(source, "private void openWallpaperMode()", "settleHomeFocusMotion();",
                "rememberWallpaperModeView(", "private void rememberWallpaperModeView(");
        assertInOrder(source, "private void finishWallpaperMode()", "wallpaperModeTranslations.clear();",
                "settleHomeFocusMotion();", "inWallpaperMode = false;");
        assertInOrder(source, "private void settleHomeFocusMotion()", "FocusBoundaryMotion.clear(getWindow());",
                "cancelGlassMotion();", "glass.setAlpha(glassShown ? 1f : 0f);", "settleShelf();",
                "private void resumeHomeContent()");
    }

    @Test
    public void alwaysVisibleNamesStayBelowTheZoomedTileWithReducedMotion() {
        assertEquals(4f, Motion.tileNameYDp(true, true, true, true), 0f);
        assertEquals(4f, Motion.tileNameYDp(false, true, true, true), 0f);
    }

    @Test
    public void tileNamesKeepTheirFullMotionAndDisabledPositions() {
        assertEquals(4f, Motion.tileNameYDp(true, true, false, true), 0f);
        assertEquals(-6f, Motion.tileNameYDp(false, true, false, true), 0f);
        assertEquals(-6f, Motion.tileNameYDp(false, true, true, false), 0f);
        assertEquals(0f, Motion.tileNameYDp(true, false, true, true), 0f);
        assertEquals(0f, Motion.tileNameYDp(false, false, true, true), 0f);
    }

    @Test
    public void disabledAndReducedMotionUseTheirOwnPaths() {
        assertTrue(Motion.animateHome(true, false));
        assertFalse(Motion.animateHome(true, true));
        assertFalse(Motion.animateHome(false, false));
        assertFalse(Motion.animateHome(false, true));
        assertEquals(0, Motion.cardMs(true, false, false));
        assertEquals(0, Motion.cardMs(false, false, true));
        assertEquals(1f, Motion.cardScale(false, true), 0f);
        assertEquals(90, Motion.cardMs(true, true, true));
        assertEquals(60, Motion.cardMs(false, true, true));
    }

    @Test
    public void reducedSpringSettlesWithinFiveFrames() {
        for (float px : new float[]{50, 150, 300, 600, 1000, 1920}) {
            int frames = SpringFrames.toSettle(Motion.REDUCED_STIFFNESS, SpringForce.DAMPING_RATIO_NO_BOUNCY,
                    Motion.REDUCED_MIN_CHANGE, px);
            assertTrue(px + " px took " + frames + " frames", frames <= 5);
        }
    }

    @Test
    public void reducedAnimationsLastAtMost100ms() {
        assertTrue(Motion.REDUCED_MS <= 100);
    }

    private static void assertInOrder(String source, String... parts) {
        int offset = 0;
        for (String part : parts) {
            int found = source.indexOf(part, offset);
            assertTrue("Missing or out of order: " + part, found >= 0);
            offset = found + part.length();
        }
    }
}
