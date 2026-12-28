package com.gentv.tv;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class DesktopPreviewGeometryTest {
    @Test public void dockOnlyPreviewKeepsItsOriginalSizeAndPosition() {
        SettingsPreview.Rows rows = new SettingsPreview.Rows(0, 112f);
        assertEquals(0, rows.belowDock);
        assertEquals(1f, rows.scale, 0f);
        assertEquals(900f * 9 / 16 - 34f, rows.dockBottom(), 0f);
    }

    @Test public void configuredRowsFitBelowTheDockWithoutOverlappingTheHeader() {
        for (int count : new int[]{1, 2, 3, 8}) {
            SettingsPreview.Rows rows = new SettingsPreview.Rows(count, 90f);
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
