package com.gentv.tv;

import org.junit.Test;

import static org.junit.Assert.*;

public class ExtensionDemoTimelineTest {
    private static final float E = 1e-4f;

    @Test public void keyframesHoldAtTheEndsAndEaseBetween() {
        float[] times = {0.2f, 0.4f}, values = {0f, 10f};
        assertEquals(0f, ExtensionDemoTimeline.at(0f, times, values), E);
        assertEquals(10f, ExtensionDemoTimeline.at(1f, times, values), E);
        assertEquals(5f, ExtensionDemoTimeline.at(0.3f, times, values), E);
        assertTrue(ExtensionDemoTimeline.at(0.22f, times, values) < 1f);
    }

    @Test public void theStoryRunsInOrder() {
        // The extension's page first, then Home, then the content, which goes when focus moves away and returns.
        assertEquals(1f, ExtensionDemoTimeline.page(0.1f), E);
        assertEquals(0f, ExtensionDemoTimeline.home(0.1f), E);
        assertEquals(0, ExtensionDemoTimeline.buttonLabel(0.1f));
        assertEquals(1, ExtensionDemoTimeline.buttonLabel(0.15f));
        assertEquals(2, ExtensionDemoTimeline.buttonLabel(0.22f));
        assertEquals(0f, ExtensionDemoTimeline.page(0.4f), E);
        assertEquals(1f, ExtensionDemoTimeline.home(0.4f), E);
        assertEquals(0f, ExtensionDemoTimeline.content(0.4f), E);
        assertEquals(1f, ExtensionDemoTimeline.content(0.6f), E);
        assertEquals(1f, ExtensionDemoTimeline.focusAway(0.78f), E);
        assertEquals(0f, ExtensionDemoTimeline.content(0.78f), E);
        assertEquals(0f, ExtensionDemoTimeline.focusAway(0.9f), E);
        assertEquals(1f, ExtensionDemoTimeline.content(0.9f), E);
    }

    @Test public void exactlyOneStepIsLitAtATime() {
        for (float t : new float[]{0.1f, 0.35f, 0.58f, 0.85f}) {
            int lit = 0;
            for (int i = 0; i < 4; i++) if (ExtensionDemoTimeline.step(i, t) > 0.9f) lit++;
            assertEquals("t=" + t, 1, lit);
        }
        assertEquals(1f, ExtensionDemoTimeline.step(2, ExtensionDemoTimeline.STILL), E);
    }

    @Test public void playheadWalksThroughTheStepsInOrder() {
        assertEquals(0f, ExtensionDemoTimeline.playhead(0f), 1e-4f);
        assertEquals(1f, ExtensionDemoTimeline.playhead(0.25f), 1e-4f);
        assertEquals(2.5f, ExtensionDemoTimeline.playhead(0.58f), 1e-4f);
        assertEquals(4f, ExtensionDemoTimeline.playhead(0.99f), 1e-4f);
        float previous = -1f;
        for (int k = 0; k <= 100; k++) {
            float now = ExtensionDemoTimeline.playhead(k / 100f);
            assertTrue(now >= previous);
            previous = now;
        }
        assertEquals(0f, ExtensionDemoTimeline.local(2, 0.3f), 0f);
        assertEquals(1f, ExtensionDemoTimeline.local(0, 0.3f), 0f);
    }
}
