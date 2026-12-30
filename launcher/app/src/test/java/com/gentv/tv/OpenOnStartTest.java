package com.gentv.tv;

import android.view.KeyEvent;

import org.junit.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class OpenOnStartTest {
    @Test public void fixedHomeChoiceIsOutsideTheTwoColumnCatalogue() {
        Map<String, String> apps = new LinkedHashMap<>();
        apps.put("z.app", "Alpha");
        apps.put("a.app", "Beta");
        OpenOnStartDialog.PickerItems choices = new OpenOnStartDialog.PickerItems(apps, "a.app");
        assertEquals(2, choices.count());
        assertFalse(choices.isHomeSelected());
        assertEquals("z.app", choices.apps.get(0).pkg);
        assertEquals("Beta", choices.currentLabel());
        assertEquals(1, choices.selectedPosition);
        assertFalse(choices.atBoundary(0, KeyEvent.KEYCODE_DPAD_UP, false));
        assertTrue(choices.atBoundary(0, KeyEvent.KEYCODE_DPAD_DOWN, false));
        assertTrue(choices.atBoundary(0, KeyEvent.KEYCODE_DPAD_LEFT, false));
        assertTrue(choices.atBoundary(0, KeyEvent.KEYCODE_DPAD_RIGHT, true));
        assertFalse(choices.atBoundary(0, KeyEvent.KEYCODE_DPAD_RIGHT, false));
        assertTrue(choices.atBoundary(1, KeyEvent.KEYCODE_DPAD_RIGHT, false));
    }

    @Test public void pickerFallsBackToOffWhenTheSavedAppIsMissing() {
        OpenOnStartDialog.PickerItems missing =
                new OpenOnStartDialog.PickerItems(Collections.singletonMap("enabled", "Enabled"), "removed");
        assertEquals(-1, missing.selectedPosition);
        assertNull(missing.currentLabel());
        assertTrue(missing.isHomeSelected());
        assertFalse(missing.atBoundary(-1, KeyEvent.KEYCODE_DPAD_UP, false));
        OpenOnStartDialog.PickerItems off = new OpenOnStartDialog.PickerItems(Collections.emptyMap(), "");
        assertTrue(off.isHomeSelected());
    }

    @Test public void startupSelectionStaysPendingUntilTheCatalogCanValidateIt() {
        OpenOnStartDialog.PickerItems pending = new OpenOnStartDialog.PickerItems(null, "saved.app");
        assertTrue(pending.isPending());
        assertFalse(pending.isHomeSelected());
        assertNull(pending.currentLabel());
        assertEquals(-1, pending.selectedPosition);

        pending.select("");
        assertFalse(pending.isPending());
        assertTrue(pending.isHomeSelected());
    }

    private static final String SELF = "com.gentv.tv";
    private static final String YOUTUBE = "com.google.android.youtube.tv";

    @Test public void firstHomeOfANewBootOpensTheApp() {
        assertTrue(new OpenOnStart.Boot(12, "", 500).changedSince(new OpenOnStart.Boot(11, "", 100)));
        assertTrue(new OpenOnStart.Boot(0, "", 500).changedSince(new OpenOnStart.Boot(-1, "", -1)));
        assertTrue(OpenOnStart.validTarget(YOUTUBE, SELF));
    }

    @Test public void kernelRebootWinsEvenWhenCountIsFrozenAndHomeArrivesLater() {
        OpenOnStart.Boot previous = new OpenOnStart.Boot(12, "first", 500);
        assertTrue(new OpenOnStart.Boot(12, "second", 800).changedSince(previous));
        assertTrue(new OpenOnStart.Boot(-1, "second", 800).changedSince(previous));
        assertFalse(new OpenOnStart.Boot(13, "first", 800).changedSince(previous));
    }

    @Test public void uptimeRollbackWorksWithFrozenOrUnavailableBootSignals() {
        OpenOnStart.Boot previous = new OpenOnStart.Boot(12, "", 10000);
        assertTrue(new OpenOnStart.Boot(12, "", 400).changedSince(previous));
        assertTrue(new OpenOnStart.Boot(-1, "", 400).changedSince(previous));
        assertFalse(new OpenOnStart.Boot(-1, "", 11000).changedSince(previous));
        assertFalse(new OpenOnStart.Boot(12, "", 11000).changedSince(previous));
    }

    @Test public void bootTimeEstimateRequiresAColdProcessAndAnActualGap() {
        OpenOnStart.Boot first = new OpenOnStart.Boot(4, "", 10000, 1000000, 1);
        assertFalse(new OpenOnStart.Boot(4, "", 12000, 1000010, 2).changedSince(first));
        assertFalse(new OpenOnStart.Boot(4, "", 12000, 2000000, 1).changedSince(first));
        assertTrue(new OpenOnStart.Boot(4, "", 12000, 1011000, 2).changedSince(first));
        assertTrue(new OpenOnStart.Boot(-1, "", 12000, 1011000, 2).changedSince(first));
    }

    @Test public void legacyMarkersAndUnknownBootStayHome() {
        assertFalse(new OpenOnStart.Boot(-1, "", 100).changedSince(new OpenOnStart.Boot(-1, "", -1)));
        assertFalse(new OpenOnStart.Boot(12, "kernel", 100).changedSince(new OpenOnStart.Boot(12, "", -1)));
        assertFalse(new OpenOnStart.Boot(-1, "kernel", 100).changedSince(
                new OpenOnStart.Boot("kernel".hashCode() & Integer.MAX_VALUE, "", -1)));
    }

    @Test public void offAndTheLauncherItselfStayHome() {
        assertFalse(OpenOnStart.validTarget("", SELF));
        assertFalse(OpenOnStart.validTarget(null, SELF));
        assertFalse(OpenOnStart.validTarget(SELF, SELF));
    }
}
