package com.gentv.tv;

import android.view.KeyEvent;

import org.junit.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class OpenOnStartTest {
    @Test public void pickerPreservesLabelOrderAndPutsOffBeforeTheNonFocusableHeading() {
        Map<String, String> apps = new LinkedHashMap<>();
        apps.put("z.app", "Alpha");
        apps.put("a.app", "Beta");
        OpenOnStartDialog.PickerItems choices = new OpenOnStartDialog.PickerItems(apps, "a.app");
        assertEquals(4, choices.count());
        assertEquals("", choices.choiceAt(0).pkg);
        assertFalse(choices.choiceAt(0).chosen);
        assertEquals("z.app", choices.choiceAt(2).pkg);
        assertEquals("Beta", choices.choiceAt(3).label);
        assertTrue(choices.choiceAt(3).chosen);
        assertEquals(3, choices.initialPosition);
        assertTrue(choices.atBoundary(0, KeyEvent.KEYCODE_DPAD_UP));
        assertFalse(choices.atBoundary(0, KeyEvent.KEYCODE_DPAD_DOWN));
        assertFalse(choices.atBoundary(2, KeyEvent.KEYCODE_DPAD_UP));
        assertTrue(choices.atBoundary(3, KeyEvent.KEYCODE_DPAD_DOWN));
        assertTrue(choices.atBoundary(2, KeyEvent.KEYCODE_DPAD_RIGHT));
        assertFalse(choices.atBoundary(1, KeyEvent.KEYCODE_DPAD_UP));
    }

    @Test public void pickerFallsBackToOffWhenTheSavedAppIsMissing() {
        OpenOnStartDialog.PickerItems missing =
                new OpenOnStartDialog.PickerItems(Collections.emptyMap(), "removed");
        assertEquals(0, missing.initialPosition);
        assertFalse(missing.choiceAt(0).chosen);
        assertTrue(missing.atBoundary(0, KeyEvent.KEYCODE_DPAD_DOWN));
        assertFalse(missing.atBoundary(-1, KeyEvent.KEYCODE_DPAD_UP));
        OpenOnStartDialog.PickerItems off = new OpenOnStartDialog.PickerItems(Collections.emptyMap(), "");
        assertTrue(off.choiceAt(0).chosen);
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
