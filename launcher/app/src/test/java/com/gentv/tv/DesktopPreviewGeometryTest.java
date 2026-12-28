package com.gentv.tv;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class DesktopPreviewGeometryTest {
    private static final int HOME_WIDTH = 1920;
    private static final float DENSITY = 1.5f;
    private static final float PREVIEW_SCALE = 900f / HOME_WIDTH;

    @Test public void previewMatchesHomeAcrossShapesColumnsAndSpacing() {
        int gridWidth = HOME_WIDTH - 2 * 84;
        int fullInnerWidth = gridWidth - 2 * 15;
        for (int shape : new int[]{TileStyle.BANNER, TileStyle.SQUARE, TileStyle.CIRCLE}) {
            for (int columns = 4; columns <= 8; columns++) {
                int bannerWidth = AppAdapter.tileWidthPx(fullInnerWidth, columns, DENSITY);
                int height = Math.round(bannerWidth * TileStyle.heightRatio(shape));
                int width = shape == TileStyle.BANNER ? bannerWidth : height;
                for (int spacing = TileStyle.MIN_SPACING; spacing <= TileStyle.MAX_SPACING; spacing++) {
                    String setting = "shape=" + shape + ", columns=" + columns + ", spacing=" + spacing;
                    int inset = TileStyle.sideInsetPx(spacing, fullInnerWidth, columns, width);
                    int inner = fullInnerWidth - 2 * inset;
                    float gap = inner / (float) columns - width;
                    float row = inner - gap;
                    float room = (gridWidth - row) / 2f - DENSITY;
                    for (boolean evenPadding : new boolean[]{false, true}) {
                        SettingsPreview.Tiles tiles = new SettingsPreview.Tiles(
                                HOME_WIDTH, DENSITY, columns, shape, 22, spacing, evenPadding);
                        float pad = evenPadding ? DockDecoration.evenPaddingPx(inner, columns, width, room)
                                : Math.min(22 * DENSITY, room);
                        assertEquals(setting, width * PREVIEW_SCALE, tiles.width, 0.001f);
                        assertEquals(setting, height * PREVIEW_SCALE, tiles.height, 0.001f);
                        assertEquals(setting, gap * PREVIEW_SCALE, tiles.cellWidth - tiles.width, 0.001f);
                        assertEquals(setting, row * PREVIEW_SCALE, tiles.rowWidth, 0.001f);
                        assertEquals(setting, pad * PREVIEW_SCALE, (tiles.dockWidth - tiles.rowWidth) / 2f, 0.001f);
                        assertEquals(setting, (row + 2 * pad) * PREVIEW_SCALE, tiles.dockWidth, 0.001f);
                    }
                }
            }
        }
    }

    @Test public void fiveCirclesFillTheWideDockAndTheTightDockFollowsThemIn() {
        SettingsPreview.Tiles tight = new SettingsPreview.Tiles(HOME_WIDTH, DENSITY, 5, TileStyle.CIRCLE, 22, 1, false);
        SettingsPreview.Tiles wide = new SettingsPreview.Tiles(HOME_WIDTH, DENSITY, 5, TileStyle.CIRCLE, 22, 4, false);
        assertEquals(189 * PREVIEW_SCALE, wide.width, 0.001f);
        assertEquals(wide.width / 2f, wide.radius, 0.001f);
        assertEquals(tight.width, wide.width, 0f);
        assertEquals(15f * PREVIEW_SCALE, tight.cellWidth - tight.width, 0.001f);
        assertEquals(155.4f * PREVIEW_SCALE, wide.cellWidth - wide.width, 0.001f);
        assertEquals(1071f * PREVIEW_SCALE, tight.dockWidth, 0.001f);
        assertEquals(1632.6f * PREVIEW_SCALE, wide.dockWidth, 0.001f);
    }

    @Test public void dockOnlyPreviewStaysAtTheBottomAtFullScale() {
        SettingsPreview.Rows rows = new SettingsPreview.Rows(0, 112f, 132f);
        assertEquals(0, rows.belowDock);
        assertEquals(1f, rows.scale, 0f);
        assertEquals(900f * 9 / 16 - 34f, rows.dockBottom(), 0f);
    }

    @Test public void configuredRowsFitBelowTheDockWithoutOverlappingTheHeader() {
        for (int count : new int[]{1, 2, 3, 8}) {
            SettingsPreview.Rows rows = new SettingsPreview.Rows(count, 90f, 110f);
            assertEquals(count, rows.belowDock);
            assertTrue(rows.dockTop() >= 120f - 0.01f);
            assertTrue(rows.firstBelowTop() > rows.dockBottom());
            float lastBottom = rows.firstBelowTop() + (count - 1) * rows.step + 90f * rows.scale;
            assertEquals(900f * 9 / 16 - 34f, lastBottom, 0.01f);
        }
    }

    @Test public void castBezelRoundsOutwardsAtLowDensity() {
        float density = 100f / 160f;
        float radius = Math.round(22f * density) + Math.max(1, Math.round(1.5f * density)) / 2f;
        int bezel = HomeContentController.castBezelPx(7f * density, radius);
        assertEquals(5, bezel);
        assertTrue(Math.hypot(radius - bezel, radius - bezel) <= radius - 0.5f);
        assertTrue(Math.hypot(radius - bezel + 1, radius - bezel + 1) > radius);
    }

    @Test public void castBezelHonorsTheLargerOfThePreferredWidthAndTheRoundedCorner() {
        for (int dpi : new int[]{72, 100, 160, 213, 240, 320}) {
            float density = dpi / 160f;
            float radius = Math.round(22f * density) + Math.max(1, Math.round(1.5f * density)) / 2f;
            int bezel = HomeContentController.castBezelPx(7f * density, radius);
            assertTrue(bezel >= 7f * density);
            assertTrue(Math.max(0f, radius - bezel) * Math.sqrt(2) <= radius - 0.5f);
        }
        assertEquals(8, HomeContentController.castBezelPx(7.1f, 10f));
        assertEquals(7, HomeContentController.castBezelPx(1f, 22f));
    }
}
