package com.gentv.tv;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class SettingsStepperTest {
    @Test public void directionStopsAtTheEndsButConfirmWrapsToFirst() {
        SettingsStepper shape = new SettingsStepper(TileStyle.BANNER,
                new int[]{TileStyle.BANNER, TileStyle.SQUARE, TileStyle.CIRCLE});
        assertFalse(shape.canStep(-1));
        assertFalse(shape.step(-1, false));
        assertTrue(shape.step(1, false));
        assertEquals(TileStyle.SQUARE, shape.value());
        assertTrue(shape.step(1, true));
        assertEquals(TileStyle.CIRCLE, shape.value());
        assertFalse(shape.canStep(1));
        assertFalse(shape.step(1, false));
        assertTrue(shape.step(1, true));
        assertEquals(TileStyle.BANNER, shape.value());
    }

    @Test public void opacityTraversesStopsInDisplayedOrder() {
        SettingsStepper opacity = new SettingsStepper(70, new int[]{100, 70, 50, 30});
        assertEquals(1, opacity.index());
        assertTrue(opacity.step(1, false));
        assertEquals(50, opacity.value());
        assertTrue(opacity.step(-1, false));
        assertEquals(70, opacity.value());
        assertTrue(opacity.step(-1, false));
        assertEquals(100, opacity.value());
        assertFalse(opacity.canStep(-1));
    }

    @Test public void legacyOpacityStaysVisibleUntilChangedAndStepsToNearestStopInEitherDirection() {
        int[] stops = {100, 70, 50, 30};
        SettingsStepper previous = new SettingsStepper(65, stops);
        assertEquals(65, previous.value());
        assertEquals(-1, previous.index());
        assertTrue(previous.step(-1, false));
        assertEquals(70, previous.value());
        SettingsStepper next = new SettingsStepper(65, stops);
        assertTrue(next.step(1, true));
        assertEquals(50, next.value());
    }

    @Test public void themeColumnCountBelowTheSelectableRangeWaitsForAForwardStep() {
        SettingsStepper columns = new SettingsStepper(3, new int[]{4, 5, 6, 7, 8});
        assertEquals(3, columns.value());
        assertEquals(-1, columns.index());
        assertFalse(columns.canStep(-1));
        assertTrue(columns.step(1, false));
        assertEquals(4, columns.value());
        assertEquals(0, columns.index());
    }
}
