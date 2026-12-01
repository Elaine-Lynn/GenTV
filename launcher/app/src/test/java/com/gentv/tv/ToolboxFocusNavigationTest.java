package com.gentv.tv;

import org.junit.Test;
import static org.junit.Assert.*;
import static com.gentv.tv.ToolboxFocusNavigation.Direction.*;

public class ToolboxFocusNavigationTest {
    private final float[][] rows = {{10, 30, 50, 70}, {40}, {40}, {20, 60}, {20, 60}};

    @Test public void retainsRightLaneAcrossWallpaperAndExtensions() {
        ToolboxFocusNavigation.Result result = ToolboxFocusNavigation.move(rows, 0, 3, Float.NaN, DOWN);
        result = ToolboxFocusNavigation.move(rows, result.row, result.column, result.anchor, DOWN);
        result = ToolboxFocusNavigation.move(rows, result.row, result.column, result.anchor, DOWN);
        assertEquals(3, result.row);
        assertEquals(1, result.column);
        assertEquals(70, result.anchor, 0);
        result = ToolboxFocusNavigation.move(rows, result.row, result.column, result.anchor, UP);
        result = ToolboxFocusNavigation.move(rows, result.row, result.column, result.anchor, UP);
        result = ToolboxFocusNavigation.move(rows, result.row, result.column, result.anchor, UP);
        assertEquals(0, result.row);
        assertEquals(3, result.column);
    }

    @Test public void horizontalChoiceChangesSubsequentVerticalLane() {
        ToolboxFocusNavigation.Result result = ToolboxFocusNavigation.move(rows, 3, 0, 10, RIGHT);
        result = ToolboxFocusNavigation.move(rows, result.row, result.column, result.anchor, DOWN);
        assertEquals(4, result.row);
        assertEquals(1, result.column);
        assertEquals(60, result.anchor, 0);
    }

    @Test public void edgesDoNotWrapOrEscapeThePanel() {
        assertEquals(0, ToolboxFocusNavigation.move(rows, 0, 0, 10, LEFT).column);
        assertEquals(3, ToolboxFocusNavigation.move(rows, 0, 3, 70, RIGHT).column);
        assertEquals(0, ToolboxFocusNavigation.move(rows, 0, 1, 30, UP).row);
        assertEquals(4, ToolboxFocusNavigation.move(rows, 4, 1, 60, DOWN).row);
        assertEquals(70, ToolboxFocusNavigation.move(rows, 1, 0, 70, LEFT).anchor, 0);
    }

    @Test public void physicalDirectionsAlsoWorkWithRtlChildOrder() {
        float[][] rtl = {{70, 50, 30, 10}, {60, 20}};
        assertEquals(0, ToolboxFocusNavigation.move(rtl, 0, 1, 50, RIGHT).column);
        assertEquals(1, ToolboxFocusNavigation.move(rtl, 0, 0, 70, LEFT).column);
        assertEquals(1, ToolboxFocusNavigation.move(rtl, 0, 3, 10, DOWN).column);
    }

    @Test public void skipsRowsWhoseItemsAreHiddenOrDisabled() {
        float[][] filtered = {{10, 70}, {}, {20, 60}};
        ToolboxFocusNavigation.Result result = ToolboxFocusNavigation.move(filtered, 0, 1, 70, DOWN);
        assertEquals(2, result.row);
        assertEquals(1, result.column);
        assertNull(ToolboxFocusNavigation.move(filtered, 1, 0, 70, UP));
    }
}
