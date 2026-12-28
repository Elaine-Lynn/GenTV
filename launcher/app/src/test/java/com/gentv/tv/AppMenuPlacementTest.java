package com.gentv.tv;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AppMenuPlacementTest {
    private static final int WIDTH = 1280;
    private static final int HEIGHT = 720;
    private static final int MENU_WIDTH = AppMenuDialog.WIDTH_DP;
    private static final int MENU_HEIGHT = 360;
    private static final int SAFE = AppMenuDialog.SAFE_DP;
    private static final int GAP = AppMenuDialog.GAP_DP;

    @Test public void opensToTheRightAndCentersOnTheCard() {
        AppMenuPlacement menu = place(new AppMenuPlacement.Bounds(64, 200, 282, 370), 270);
        assertTrue(menu.anchored);
        assertEquals(282 + GAP, menu.left);
        assertEquals(270 - MENU_HEIGHT / 2, menu.top);
    }

    @Test public void flipsLeftWhenTheRightPanelWouldCrossTheSafeEdge() {
        int lastRight = WIDTH - SAFE - MENU_WIDTH - GAP;
        assertEquals(WIDTH - SAFE - MENU_WIDTH,
                place(new AppMenuPlacement.Bounds(752, 210, lastRight, 380), 285).left);
        assertEquals(752 - GAP - MENU_WIDTH,
                place(new AppMenuPlacement.Bounds(752, 210, lastRight + 1, 380), 285).left);
    }

    @Test public void clampsAlongBothEdgesIncludingTheBottomDock() {
        assertEquals(SAFE, place(new AppMenuPlacement.Bounds(58, 0, 270, 140), 50).top);
        assertEquals(HEIGHT - SAFE - MENU_HEIGHT,
                place(new AppMenuPlacement.Bounds(1010, 580, 1230, 720), 640).top);
    }

    @Test public void placementStaysInBoundsAndClearOfTheEnlargedTile() {
        for (int x = -25; x < WIDTH; x += 21) {
            for (int y = -20; y < HEIGHT; y += 19) {
                AppMenuPlacement.Bounds tile = new AppMenuPlacement.Bounds(x, y, x + 220, y + 170);
                AppMenuPlacement menu = place(tile, y + 70);
                assertTrue(menu.anchored);
                assertTrue(menu.left >= SAFE && menu.left + MENU_WIDTH <= WIDTH - SAFE);
                assertTrue(menu.top >= SAFE && menu.top + menu.height <= HEIGHT - SAFE);
                assertTrue(menu.left >= tile.right + GAP || menu.left + MENU_WIDTH + GAP <= tile.left);
            }
        }
    }

    @Test public void narrowWindowUsesTheAvailableVerticalSpaceAndCapsTheList() {
        AppMenuPlacement.Bounds tile = new AppMenuPlacement.Bounds(110, 70, 330, 205);
        AppMenuPlacement menu = AppMenuPlacement.locate(480, 420, MENU_WIDTH, MENU_HEIGHT, SAFE, GAP, 96, tile, 130);
        assertTrue(menu.anchored);
        assertEquals(tile.bottom + GAP, menu.top);
        assertEquals(420 - SAFE, menu.top + menu.height);
    }

    @Test public void unanchoredAndOffscreenTargetsCenterThePanel() {
        assertCentered(place(null, 0));
        assertCentered(place(new AppMenuPlacement.Bounds(1400, 10, 1640, 180), 80));
    }

    private static AppMenuPlacement place(AppMenuPlacement.Bounds anchor, int cardCenterY) {
        return AppMenuPlacement.locate(WIDTH, HEIGHT, MENU_WIDTH, MENU_HEIGHT, SAFE, GAP, 96, anchor, cardCenterY);
    }

    private static void assertCentered(AppMenuPlacement menu) {
        assertFalse(menu.anchored);
        assertEquals((WIDTH - MENU_WIDTH) / 2, menu.left);
        assertEquals((HEIGHT - MENU_HEIGHT) / 2, menu.top);
    }
}
