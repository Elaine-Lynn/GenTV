package com.gentv.tv;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;

public class DockSlotsTest {
    private static Set<String> set(String... keys) {
        return new HashSet<>(Arrays.asList(keys));
    }

    @Test public void anAppCarriedIntoTheDockStaysThere() {
        // #499: Apple TV (not in dock_apps) carried into the 4th slot, YouTube carried out into the grid.
        List<String> keys = Arrays.asList("tivimate", "jellyfin", "iplayer", "appletv", "my5", "youtube");
        Set<String> dock = set("tivimate", "jellyfin", "iplayer", "appletv");
        assertEquals(keys, DockSlots.dockFirst(keys, 4, dock));
        assertEquals(4, DockSlots.dockCount(keys, 4, dock));
    }

    @Test public void aGridAppThatOnlySlidIntoAFreeSlotGoesBackToTheGrid() {
        // #162: three dock apps and a free slot. Reorder mode shows no empty slot, so "my5" sits in the 4th place
        // without the owner putting it there; only a grid tile moved.
        List<String> keys = Arrays.asList("tivimate", "jellyfin", "iplayer", "my5", "vlc", "appletv");
        Set<String> dock = set("tivimate", "jellyfin", "iplayer");
        assertEquals(keys, DockSlots.dockFirst(keys, 4, dock));
        assertEquals(3, DockSlots.dockCount(keys, 4, dock));
    }

    @Test public void aSlidInGridAppAheadOfADockAppMovesBehindTheDock() {
        // "tivimate" carried from the 1st place to the 4th: "my5" slid in at the 3rd and must not split the dock.
        List<String> keys = Arrays.asList("jellyfin", "iplayer", "my5", "tivimate", "vlc");
        Set<String> dock = set("tivimate", "jellyfin", "iplayer");
        assertEquals(Arrays.asList("jellyfin", "iplayer", "tivimate", "my5", "vlc"), DockSlots.dockFirst(keys, 4, dock));
        assertEquals(3, DockSlots.dockCount(keys, 4, dock));
    }

    @Test public void aDockAppPushedPastTheDockLeavesIt() {
        // An app carried into the 1st place pushes the 4th dock app into the grid.
        List<String> keys = Arrays.asList("appletv", "tivimate", "jellyfin", "iplayer", "youtube");
        Set<String> dock = set("appletv", "tivimate", "jellyfin", "iplayer", "youtube");
        assertEquals(keys, DockSlots.dockFirst(keys, 4, dock));
        assertEquals(4, DockSlots.dockCount(keys, 4, dock));
    }

    @Test public void fewerTilesThanDockSlotsStillPutTheDockFirst() {
        List<String> keys = Arrays.asList("a", "b");
        assertEquals(Arrays.asList("b", "a"), DockSlots.dockFirst(keys, 4, set("b")));
        assertEquals(1, DockSlots.dockCount(keys, 4, set("b")));
    }

    @Test public void threeDockAppsInFourColumnsLeaveOneSlotEmpty() {
        assertEquals(1, DockSlots.empty(3, 4, 20, false));
    }

    @Test public void fillDockKeepsTheOldBehaviour() {
        assertEquals(0, DockSlots.empty(3, 4, 20, true));
    }

    @Test public void aFullDockNeedsNoEmptySlot() {
        assertEquals(0, DockSlots.empty(4, 4, 20, false));
        assertEquals(0, DockSlots.empty(6, 6, 20, false));
    }

    @Test public void noInstalledDockAppFillsTheFirstRow() {
        assertEquals(0, DockSlots.empty(0, 4, 20, false));
    }

    @Test public void nothingAfterTheDockNeedsNoEmptySlot() {
        assertEquals(0, DockSlots.empty(2, 4, 2, false));
    }

    @Test public void focusOnAnEmptySlotGoesToTheLastDockApp() {
        assertEquals(2, DockSlots.focusable(3, 3, 1));
        assertEquals(1, DockSlots.focusable(2, 2, 2));
        assertEquals(1, DockSlots.focusable(3, 2, 2));
    }

    @Test public void focusOnATileStaysPut() {
        assertEquals(0, DockSlots.focusable(0, 3, 1));
        assertEquals(2, DockSlots.focusable(2, 3, 1));
        assertEquals(4, DockSlots.focusable(4, 3, 1));
        assertEquals(3, DockSlots.focusable(3, 4, 0));
    }

    @Test public void anAppWithoutATileTakesTheNotedPlaceAndTheReplacedAppGoesLast() {
        // A saved order: the chosen app's new tile lands last, before the system apps folder.
        assertEquals(Arrays.asList("clock", "camera", "hongguo", "example", "system"), DockSlots.replaced(
                Arrays.asList("example", "camera", "hongguo", "clock", "system"), "example", "clock", 0, "system"));
        // No saved order: the new tile sorts first and pushes the replaced app out of its place. Swapping the two
        // where they stand put the replaced app back; the noted place does not.
        assertEquals(Arrays.asList("camera", "hongguo", "example", "system"), DockSlots.replaced(
                Arrays.asList("camera", "example", "hongguo", "system"), "example", "camera", 0, "system"));
        // A folder the owner moved is not kept last, and a middle place keeps its neighbours.
        assertEquals(Arrays.asList("a", "new", "system", "c", "b"), DockSlots.replaced(
                Arrays.asList("a", "b", "system", "c", "new"), "b", "new", 1, null));
        // The last place: the replaced app still follows the chosen one.
        assertEquals(Arrays.asList("a", "new", "b"), DockSlots.replaced(Arrays.asList("new", "a", "b"), "b", "new", 1, null));
    }

    @Test public void aReplacementThatCannotBePlacedIsRefused() {
        List<String> keys = Arrays.asList("a", "b", "c");
        assertEquals(null, DockSlots.replaced(keys, "gone", "b", 0, null));
        assertEquals(null, DockSlots.replaced(keys, "a", "gone", 0, null));
        assertEquals(null, DockSlots.replaced(keys, "a", "a", 0, null));
        assertEquals(null, DockSlots.replaced(keys, "a", "b", 5, null));
        assertEquals(null, DockSlots.replaced(keys, null, "b", 0, null));
    }
}
