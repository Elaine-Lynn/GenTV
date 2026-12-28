package com.gentv.tv;

import android.view.KeyEvent;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FocusBoundaryMotionTest {
    @Test public void fourDirectionsUsePhysicalAxesAndGentleDistances() {
        vector(KeyEvent.KEYCODE_DPAD_LEFT, -3f, 0f);
        vector(KeyEvent.KEYCODE_DPAD_RIGHT, 3f, 0f);
        vector(KeyEvent.KEYCODE_DPAD_UP, 0f, -2.5f);
        vector(KeyEvent.KEYCODE_DPAD_DOWN, 0f, 2.5f);
        vector(KeyEvent.KEYCODE_DPAD_CENTER, 0f, 0f);
        assertEquals(55, FocusBoundaryMotion.PUSH_MS);
        assertEquals(135, FocusBoundaryMotion.RETURN_MS);
    }

    @Test public void onlyUnmodifiedDirectionalDownEventsAreObserved() {
        for (int key : new int[]{KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN}) {
            assertTrue(FocusBoundaryMotion.observesDirection(KeyEvent.ACTION_DOWN, false, true, key));
            assertFalse(FocusBoundaryMotion.observesDirection(KeyEvent.ACTION_DOWN, false, false, key));
            assertFalse(FocusBoundaryMotion.observesDirection(KeyEvent.ACTION_DOWN, true, true, key));
            assertFalse(FocusBoundaryMotion.observesDirection(KeyEvent.ACTION_UP, false, true, key));
        }
        assertFalse(FocusBoundaryMotion.observesDirection(KeyEvent.ACTION_DOWN, false, true, KeyEvent.KEYCODE_DPAD_CENTER));
    }

    @Test public void singleColumnExtensionsHaveVerticalNeighborsOnly() {
        assertFalse(ExtensionGallery.singleColumnHasNeighbor(KeyEvent.KEYCODE_DPAD_LEFT, 1, 3));
        assertFalse(ExtensionGallery.singleColumnHasNeighbor(KeyEvent.KEYCODE_DPAD_RIGHT, 1, 3));
        assertTrue(ExtensionGallery.singleColumnHasNeighbor(KeyEvent.KEYCODE_DPAD_UP, 1, 3));
        assertTrue(ExtensionGallery.singleColumnHasNeighbor(KeyEvent.KEYCODE_DPAD_DOWN, 1, 3));
        assertFalse(ExtensionGallery.singleColumnHasNeighbor(KeyEvent.KEYCODE_DPAD_UP, 0, 3));
        assertFalse(ExtensionGallery.singleColumnHasNeighbor(KeyEvent.KEYCODE_DPAD_DOWN, 2, 3));
    }

    @Test public void scrollRoomOnlyBlocksImplicitBoundaries() {
        assertFalse(FocusBoundaryMotion.confirmsBoundary(true, false, () -> true, () -> {
            throw new AssertionError("Scrollable direction should skip the IME probe");
        }));
        assertTrue(FocusBoundaryMotion.confirmsBoundary(true, true, () -> {
            throw new AssertionError("Explicit edges should not check remaining scroll room");
        }, () -> false));
        assertTrue(FocusBoundaryMotion.confirmsBoundary(true, false, () -> false, () -> false));
    }

    @Test public void imeIsOnlyProbedForStableEdgeCandidates() {
        for (boolean explicit : new boolean[]{false, true}) {
            assertFalse(FocusBoundaryMotion.confirmsBoundary(false, explicit, () -> {
                throw new AssertionError("Focus or scroll has changed");
            }, () -> {
                throw new AssertionError("Unstable candidates should skip the IME probe");
            }));
            assertFalse(FocusBoundaryMotion.confirmsBoundary(true, explicit, () -> false, () -> true));
        }
    }

    @Test public void heldPressCanFirstFireAfterReachingEdgeAndNeverFiresAgain() {
        FocusBoundaryMotion.Presses presses = new FocusBoundaryMotion.Presses();
        int left = KeyEvent.KEYCODE_DPAD_LEFT;
        // The observer only calls start when a repeat actually reaches a confirmed boundary.
        assertTrue(presses.start(1, left, 100, 1800));
        assertFalse(presses.start(1, left, 100, 2100));
        assertFalse(presses.start(1, left, 100, 4900));
        assertTrue(presses.start(1, left, 5200, 5200));
    }

    @Test public void cooldownIsPerWindowAndDoesNotConsumeRejectedPresses() {
        FocusBoundaryMotion.Presses presses = new FocusBoundaryMotion.Presses();
        int down = KeyEvent.KEYCODE_DPAD_DOWN;
        int right = KeyEvent.KEYCODE_DPAD_RIGHT;
        assertTrue(presses.start(1, down, 10, 20));
        assertFalse(presses.start(2, right, 200, 299));
        assertTrue(presses.start(2, right, 200, 300));
        assertTrue(new FocusBoundaryMotion.Presses().start(2, right, 200, 299));
    }

    @Test public void pressIdentityIncludesBothDeviceAndDirection() {
        FocusBoundaryMotion.Presses presses = new FocusBoundaryMotion.Presses();
        int up = KeyEvent.KEYCODE_DPAD_UP;
        int left = KeyEvent.KEYCODE_DPAD_LEFT;
        assertTrue(presses.start(1, up, 32, 32));
        assertTrue(presses.start(2, up, 32, 312));
        assertTrue(presses.start(1, left, 32, 592));
        assertFalse(presses.start(1, up, 32, 872));
        assertFalse(presses.start(2, up, 32, 872));
    }

    @Test public void motionRequiresFullEffectsAndSystemAnimations() {
        assertTrue(FocusBoundaryMotion.enabled(true, false, true));
        assertFalse(FocusBoundaryMotion.enabled(false, false, true));
        assertFalse(FocusBoundaryMotion.enabled(true, true, true));
        assertFalse(FocusBoundaryMotion.enabled(true, false, false));
    }

    @Test public void cardAndGlassKeepTheirDifferentBasesDuringTheSamePush() {
        FocusBoundaryMotion.Axis card = new FocusBoundaryMotion.Axis();
        FocusBoundaryMotion.Axis glass = new FocusBoundaryMotion.Axis();
        float cardValue = card.setOffset(-2f, 2.5f);
        float glassValue = glass.setOffset(300f, 2.5f);
        assertEquals(0.5f, cardValue, 0f);
        assertEquals(302.5f, glassValue, 0f);
        assertEquals(-2f, card.base(cardValue), 0f);
        assertEquals(300f, glass.base(glassValue), 0f);
        assertEquals(-2f, card.setOffset(cardValue, 0f), 0f);
        assertEquals(300f, glass.setOffset(glassValue, 0f), 0f);
    }

    @Test public void clearingAnOffsetPreservesAnyNewBaseWrittenWhileMoving() {
        FocusBoundaryMotion.Axis axis = new FocusBoundaryMotion.Axis();
        assertEquals(-4.5f, axis.setOffset(-2f, -2.5f), 0f);
        float updated = axis.setBase(-1.5f);
        assertEquals(-4f, updated, 0f);
        assertEquals(-1.5f, axis.setOffset(updated, 0f), 0f);

        assertEquals(1.5f, axis.setOffset(-1.5f, 3f), 0f);
        assertEquals(7f, axis.setOffset(7f, 0f), 0f);
    }

    private static void vector(int key, float x, float y) {
        assertEquals(x, FocusBoundaryMotion.xDp(key), 0f);
        assertEquals(y, FocusBoundaryMotion.yDp(key), 0f);
    }
}
