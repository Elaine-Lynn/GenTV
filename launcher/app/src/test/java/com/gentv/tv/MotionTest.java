package com.gentv.tv;

import androidx.dynamicanimation.animation.SpringForce;
import androidx.dynamicanimation.animation.SpringFrames;

import org.junit.Test;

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
        assertEquals(220, Motion.GLOW_COLOR_MS);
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
}
