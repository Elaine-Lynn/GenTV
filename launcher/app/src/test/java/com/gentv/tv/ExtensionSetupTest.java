package com.gentv.tv;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

public class ExtensionSetupTest {
    @Test public void activeNeedsConsentAndAFirstRowPlace() {
        assertTrue(ExtensionSetup.active(true, true, true));
        assertFalse(ExtensionSetup.active(true, true, false));
        assertFalse(ExtensionSetup.active(true, false, true));
        assertFalse(ExtensionSetup.active(false, true, true));
        assertEquals(0, ExtensionSetup.stepsLeft(true, true));
        assertEquals(1, ExtensionSetup.stepsLeft(false, true));
        assertEquals(1, ExtensionSetup.stepsLeft(true, false));
        assertEquals(2, ExtensionSetup.stepsLeft(false, false));
    }

    @Test public void firstRowIsTheFirstColumnsOrEveryTileOnASingleRow() {
        List<String> tiles = Arrays.asList("a/.A", "b/.B", null, "c/.C", "d/.D", "e/.E");
        assertEquals(Arrays.asList("a/.A", "b/.B", "c/.C"), ExtensionSetup.firstRow(tiles, 4, false));
        assertEquals(Arrays.asList("a/.A", "b/.B", "c/.C", "d/.D", "e/.E"), ExtensionSetup.firstRow(tiles, 4, true));
        assertEquals(Arrays.asList("a/.A", "b/.B"), ExtensionSetup.firstRow(tiles.subList(0, 2), 5, false));
        assertTrue(ExtensionSetup.firstRow(tiles, 0, false).isEmpty());
    }

    @Test public void recordedRowRoundTrips() {
        List<String> row = Arrays.asList("com.gentv.weather/.MainActivity", "com.ai.playtv/.ui.MainActivity");
        assertEquals(row, ExtensionSetup.decode(ExtensionSetup.encode(row)));
        assertEquals(Collections.emptyList(), ExtensionSetup.decode(""));
        assertEquals(Collections.emptyList(), ExtensionSetup.decode(null));
    }
}
