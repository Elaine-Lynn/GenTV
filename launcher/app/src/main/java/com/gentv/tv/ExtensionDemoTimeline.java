package com.gentv.tv;

/**
 * The 16-second story Gen Extensions' demo card plays, as fractions of the loop. 0–25%: Add to Home is pressed on an
 * extension's page and installs; 25–47%: Home, the tile drops into the first row's empty place and is focused;
 * 47–69%: its content rises onto the wallpaper; 69–97%: focus moves away (content goes) and back (content returns).
 */
final class ExtensionDemoTimeline {
    static final long LOOP_MS = 16000;
    /** The frame shown without motion: Home with the tile focused and its content on the wallpaper. */
    static final float STILL = 0.6f;

    private ExtensionDemoTimeline() {}

    /** Piecewise value through (times[i], values[i]), eased between points and held before the first and after the last. */
    static float at(float t, float[] times, float[] values) {
        if (t <= times[0]) return values[0];
        for (int i = 1; i < times.length; i++) {
            if (t <= times[i]) {
                float span = times[i] - times[i - 1];
                float f = span <= 0f ? 1f : (t - times[i - 1]) / span;
                f = f * f * (3f - 2f * f);
                return values[i - 1] + (values[i] - values[i - 1]) * f;
            }
        }
        return values[values.length - 1];
    }

    private static final float DIM = 0.32f;

    /** How lit each of the four steps beside the demo is at {@code t}. */
    static float step(int index, float t) {
        switch (index) {
            case 0: return at(t, new float[]{0f, 0.235f, 0.26f, 0.97f, 1f}, new float[]{1f, 1f, DIM, DIM, 1f});
            case 1: return at(t, new float[]{0.24f, 0.265f, 0.455f, 0.48f}, new float[]{DIM, 1f, 1f, DIM});
            case 2: return at(t, new float[]{0.46f, 0.485f, 0.675f, 0.70f}, new float[]{DIM, 1f, 1f, DIM});
            default: return at(t, new float[]{0.68f, 0.705f, 0.96f, 0.99f}, new float[]{DIM, 1f, 1f, DIM});
        }
    }

    static float page(float t) { return at(t, new float[]{0f, 0.035f, 0.225f, 0.255f}, new float[]{0f, 1f, 1f, 0f}); }
    static float buttonFocus(float t) { return at(t, new float[]{0.07f, 0.085f}, new float[]{0f, 1f}); }
    static float buttonScale(float t) {
        return at(t, new float[]{0.07f, 0.085f, 0.104f, 0.112f, 0.125f}, new float[]{1f, 1.03f, 1.03f, 0.95f, 1.03f});
    }
    static float installProgress(float t) { return at(t, new float[]{0.125f, 0.21f}, new float[]{0f, 1f}); }
    /** 0: Add to Home, 1: installing, 2: added. */
    static int buttonLabel(float t) { return t < 0.1245f ? 0 : t < 0.2095f ? 1 : 2; }
    static float home(float t) { return at(t, new float[]{0.24f, 0.265f, 0.97f, 1f}, new float[]{0f, 1f, 1f, 0f}); }
    static float emptyPlace(float t) { return at(t, new float[]{0.255f, 0.27f, 0.295f, 0.31f}, new float[]{0f, 1f, 1f, 0f}); }
    static float tileAlpha(float t) { return at(t, new float[]{0.265f, 0.28f, 0.97f, 1f}, new float[]{0f, 1f, 1f, 0f}); }
    /** In tile heights: the tile falls from above into its place. */
    static float tileDrop(float t) {
        return at(t, new float[]{0.265f, 0.28f, 0.306f, 0.316f}, new float[]{-4.2f, -3f, 0.05f, 0f});
    }
    static float tileScale(float t) {
        return at(t, new float[]{0.265f, 0.28f, 0.306f, 0.316f, 0.70f, 0.72f, 0.83f, 0.85f},
                new float[]{1.3f, 1.22f, 1f, 1.08f, 1.08f, 1f, 1f, 1.08f});
    }
    static float focusAlpha(float t) { return at(t, new float[]{0.31f, 0.325f, 0.96f, 0.98f}, new float[]{0f, 1f, 1f, 0f}); }
    /** 0 on the extension's tile, 1 on the first tile. */
    static float focusAway(float t) { return at(t, new float[]{0.70f, 0.725f, 0.825f, 0.85f}, new float[]{0f, 1f, 1f, 0f}); }
    static float hint(float t) { return at(t, new float[]{0.33f, 0.35f, 0.445f, 0.465f}, new float[]{0f, 1f, 1f, 0f}); }
    static float content(float t) {
        return at(t, new float[]{0.47f, 0.51f, 0.705f, 0.735f, 0.84f, 0.87f, 0.97f, 1f},
                new float[]{0f, 1f, 1f, 0f, 0f, 1f, 1f, 0f});
    }
    /** 1 below its place, rising to 0 the first time the content appears. */
    static float contentRise(float t) { return at(t, new float[]{0.47f, 0.51f}, new float[]{1f, 0f}); }
    static float keyOk(float t) { return at(t, new float[]{0.102f, 0.108f, 0.126f, 0.135f}, new float[]{0f, 1f, 1f, 0f}); }
    static float keyLeft(float t) { return at(t, new float[]{0.692f, 0.698f, 0.72f, 0.73f}, new float[]{0f, 1f, 1f, 0f}); }
    static float keyRight(float t) { return at(t, new float[]{0.816f, 0.822f, 0.844f, 0.853f}, new float[]{0f, 1f, 1f, 0f}); }

    /** Where each step of the story starts and ends, as fractions of the loop. */
    private static final float[] STEP_START = {0f, 0.25f, 0.47f, 0.69f};
    private static final float[] STEP_END = {0.25f, 0.47f, 0.69f, 0.97f};

    /** How far through step {@code index} the story is at {@code t}: 0 before it, 1 after it. */
    static float local(int index, float t) {
        float f = (t - STEP_START[index]) / (STEP_END[index] - STEP_START[index]);
        return f < 0f ? 0f : f > 1f ? 1f : f;
    }

    /** The story's position in steps, from 0 to 4: the step it is in plus how far through that step. */
    static float playhead(float t) {
        float steps = 0f;
        for (int i = 0; i < 4; i++) steps += local(i, t);
        return steps;
    }
}
