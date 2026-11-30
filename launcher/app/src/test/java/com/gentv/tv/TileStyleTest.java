package com.gentv.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

/** Tile shapes and corner radii chosen in Launcher settings (TileStyle). */
public class TileStyleTest {
    private static final float DENSITY = 1.5f;   // 1080p TV, 240 dpi

    @After public void reset() {
        TileStyle.set(TileStyle.BANNER, TileStyle.DEFAULT_CORNER_DP);
        TileStyle.setSpacing(TileStyle.MAX_SPACING);
    }

    @Test public void theOfferedRadiiAreTheOnlyValidOnes() {
        for (int dp : new int[]{0, 16, 22, 30, 40}) assertTrue(TileStyle.validCorner(dp));
        assertFalse(TileStyle.validCorner(18));
        assertFalse(TileStyle.validShape(3));
    }

    @Test public void unknownValuesFallBackToTheBannerAndTheDefaultRadius() {
        TileStyle.set(9, 18);
        assertEquals(TileStyle.BANNER, TileStyle.shape());
        assertEquals(16, TileStyle.cornerDp());
    }

    @Test public void aBannerAtItsDesignWidthHasTheChosenRadiusAndLessWhenSmaller() {
        int design = Math.round(AppAdapter.DESIGN_W_DP * DENSITY);
        assertEquals(22 * DENSITY, TileStyle.radiusPx(TileStyle.BANNER, 22, design, DENSITY), 0.01f);
        assertEquals(11 * DENSITY, TileStyle.radiusPx(TileStyle.BANNER, 22, design / 2, DENSITY), 0.2f);
        assertEquals(0f, TileStyle.radiusPx(TileStyle.BANNER, 0, design, DENSITY), 0f);
    }

    @Test public void aSquareIsRoundedAtItsOwnDesignSideAndACircleIsHalfItsWidth() {
        int side = Math.round(AppAdapter.DESIGN_W_DP * TileStyle.ICON_SIDE * DENSITY);
        assertEquals(30 * DENSITY, TileStyle.radiusPx(TileStyle.SQUARE, 30, side, DENSITY), 0.1f);
        assertEquals(side / 2f, TileStyle.radiusPx(TileStyle.CIRCLE, 30, side, DENSITY), 0f);
    }

    @Test public void spacingFourKeepsTheFullColumnsAndOneIsTheClosestTheZoomAllows() {
        // 5 columns on a 1080p TV: 1722 px across, 270 px tiles, a 74.4 px gap at full spacing.
        int inner = 1722, columns = 5, tile = 270;
        float full = inner / 5f - tile;
        assertEquals(full, TileStyle.gapPx(4, inner, columns, tile), 0.01f);
        assertEquals(tile * TileStyle.CLOSEST_GAP, TileStyle.gapPx(1, inner, columns, tile), 0.01f);
        float g1 = TileStyle.gapPx(1, inner, columns, tile), g2 = TileStyle.gapPx(2, inner, columns, tile),
                g3 = TileStyle.gapPx(3, inner, columns, tile);
        assertEquals(g2 - g1, g3 - g2, 0.01f);
        assertEquals(0, TileStyle.sideInsetPx(4, inner, columns, tile));
        // The row keeps its tiles and gets narrower by four gaps' worth of difference, half on each side.
        assertEquals(Math.round(columns * (full - g1) / 2f), TileStyle.sideInsetPx(1, inner, columns, tile));
    }

    @Test public void aClosestGapWiderThanTheColumnsAllowStaysAtTheColumns() {
        assertEquals(2f, TileStyle.gapPx(1, 5 * 102, 5, 100), 0.01f);
        assertEquals(0, TileStyle.sideInsetPx(1, 5 * 102, 5, 100));
        assertFalse(TileStyle.validSpacing(0));
        assertFalse(TileStyle.validSpacing(5));
    }

    @Test public void squareAndCircleTilesAreAsHighAsTheyAreWide() {
        TileStyle.set(TileStyle.SQUARE, 16);
        int w = 270;
        assertEquals(Math.round(w * TileStyle.ICON_SIDE), AppAdapter.tileHeightPx(w));
        TileStyle.set(TileStyle.BANNER, 16);
        assertEquals(Math.round(w * AppAdapter.DESIGN_H_DP / AppAdapter.DESIGN_W_DP), AppAdapter.tileHeightPx(w));
    }
}
