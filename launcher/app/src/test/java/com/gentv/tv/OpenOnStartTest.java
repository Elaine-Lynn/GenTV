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
        assertTrue(OpenOnStart.due(12, 11, YOUTUBE, SELF));
        assertTrue(OpenOnStart.due(0, -1, YOUTUBE, SELF));
    }

    @Test public void laterHomeOfTheSameBootStaysHome() {
        assertFalse(OpenOnStart.due(12, 12, YOUTUBE, SELF));
    }

    @Test public void unknownBootCountStaysHome() {
        assertFalse(OpenOnStart.due(-1, -1, YOUTUBE, SELF));
    }

    @Test public void offStaysHome() {
        assertFalse(OpenOnStart.due(12, 11, "", SELF));
        assertFalse(OpenOnStart.due(12, 11, null, SELF));
    }

    @Test public void theLauncherItselfIsNeverOpened() {
        assertFalse(OpenOnStart.due(12, 11, SELF, SELF));
    }
}
