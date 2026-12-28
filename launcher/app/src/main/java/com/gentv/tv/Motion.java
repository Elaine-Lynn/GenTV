package com.gentv.tv;

import android.view.animation.Interpolator;

import androidx.core.view.animation.PathInterpolatorCompat;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

/** Home motion timings and the shared reduced-motion spring. */
final class Motion {

    static final int TITLE_OUT_MS = 180;
    static final int TITLE_IN_MS = 200;
    static final float TITLE_RISE_DP = 6f;
    static final int POSTER_OUT_MS = 200;
    static final int POSTER_IN_MS = 220;
    static final int BLUR_IN_MS = 200;
    static final int BLUR_OUT_MS = 180;
    static final int GLOW_IN_MS = 180;
    static final int GLOW_COLOR_MS = 220;
    static final float CARD_LIFT_DP = -2f;
    static final float CARD_ELEVATION_DP = 4f;
    static final float BANNER_SCALE = 1.015f;

    /** The longest any reduced-motion animation runs, in milliseconds. */
    static final int REDUCED_MS = 90;
    /** Critically damped (no bounce) and stiff enough that any move, even across the screen, settles in 5 frames. */
    static final float REDUCED_STIFFNESS = 15000f;
    /** The spring stops once it is within this many pixels of its target. */
    static final float REDUCED_MIN_CHANGE = 2f;

    private Motion() {
    }

    static boolean animateHome(boolean animations, boolean reducedMotion) {
        return animations && !reducedMotion;
    }

    static int dockScrollMs(boolean returning) {
        return returning ? 220 : 240;
    }

    static int dockParkingDelta(int offset, int tolerance, boolean returning, boolean parking) {
        return !parking && (returning || Math.abs(offset) > tolerance) ? offset : 0;
    }

    static boolean animateImageSwap(boolean animate, boolean imageChanges, float alpha) {
        return animate && imageChanges && alpha > 0f;
    }

    enum BlurUpdate { CLEAR, SHOW, BLEND }

    static BlurUpdate blurUpdate(boolean frameReady, boolean animate, boolean hasOldFrame, float alpha) {
        if (!frameReady) return BlurUpdate.CLEAR;
        return animateImageSwap(animate, hasOldFrame, alpha) ? BlurUpdate.BLEND : BlurUpdate.SHOW;
    }

    static boolean fadeInGlow(boolean animate, float alpha) {
        return animate && alpha < 1f;
    }

    static Interpolator dockInterpolator() {
        return PathInterpolatorCompat.create(0.22f, 0.61f, 0.36f, 1f);
    }

    static int cardMs(boolean focused, boolean animations, boolean reducedMotion) {
        if (!animations) return 0;
        if (reducedMotion) return focused ? REDUCED_MS : 60;
        return focused ? 170 : 130;
    }

    static float cardScale(boolean animations, boolean advancedEffects) {
        return !animations ? 1f : advancedEffects ? 1.08f : 1.06f;
    }

    static float tileNameYDp(boolean focused, boolean animations, boolean reducedMotion, boolean alwaysShowNames) {
        if (!animations) return 0f;
        // Keep room for the focus zoom when a reduced-motion name stays visible across focus changes.
        return (focused || reducedMotion && alwaysShowNames) ? 4f : -6f;
    }

    static void reduce(SpringAnimation spring) {
        spring.setSpring(new SpringForce().setStiffness(REDUCED_STIFFNESS).setDampingRatio(SpringForce.DAMPING_RATIO_NO_BOUNCY));
        spring.setMinimumVisibleChange(REDUCED_MIN_CHANGE);
    }
}
