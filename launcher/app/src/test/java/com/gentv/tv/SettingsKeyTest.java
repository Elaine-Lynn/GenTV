package com.gentv.tv;

import android.view.KeyEvent;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static com.gentv.tv.SettingsKey.Action.QUICK_PANEL;
import static com.gentv.tv.SettingsKey.Action.SYSTEM_SETTINGS;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SettingsKeyTest {
    private static final int DEVICE = 2;
    private static final int KEY = KeyEvent.KEYCODE_SETTINGS;
    private static final int SCAN = 357;
    private final SettingsKey.Presses presses = new SettingsKey.Presses();
    private final Object home = new Object();
    private final List<SettingsKey.Action> opened = new ArrayList<>();
    private final List<SettingsKey.Mapping> dispatched = new ArrayList<>();
    private SettingsKey.Action builtIn = SYSTEM_SETTINGS;
    private SettingsKey.Mapping mapping;
    private boolean global;

    private boolean event(int action, long time, int repeats, boolean canceled) {
        return presses.handle(DEVICE, KEY, SCAN, action, time, repeats, canceled,
                mapping, builtIn, global, dispatched::add, opened::add);
    }

    private boolean down(long time) { return event(KeyEvent.ACTION_DOWN, time, 0, false); }

    private boolean up(long time) { return event(KeyEvent.ACTION_UP, time, 0, false); }

    @Test public void settingsKeyAndBothKindsOfConfiguredAliasMatch() {
        SettingsKey key = new SettingsKey(new int[]{SCAN}, new int[]{KeyEvent.KEYCODE_NOTIFICATION}, false);
        assertTrue(key.matches(KEY, 0));
        assertTrue(key.matches(KeyEvent.KEYCODE_UNKNOWN, SCAN));
        assertTrue(key.matches(KeyEvent.KEYCODE_NOTIFICATION, 0));
        assertFalse(key.matches(KeyEvent.KEYCODE_TV_INPUT, 0));
    }

    @Test public void focusedDesktopOpensTheConfiguredDestinationOnRelease() {
        presses.desktopFocused(home, true);
        assertTrue(down(10));
        assertTrue(opened.isEmpty());
        assertTrue(up(20));

        builtIn = QUICK_PANEL;
        assertTrue(down(30));
        assertTrue(up(40));
        assertEquals(Arrays.asList(SYSTEM_SETTINGS, QUICK_PANEL), opened);
    }

    @Test public void unknownFocusAndKodiAfterDesktopLosesFocusPassThrough() {
        assertFalse(down(10));
        assertFalse(up(20));

        presses.desktopFocused(home, true);
        presses.desktopFocused(home, false);
        assertFalse(down(30));
        assertFalse(event(KeyEvent.ACTION_DOWN, 35, 1, false));
        assertFalse(up(40));
        assertTrue(opened.isEmpty());
    }

    @Test public void aPressPassedToAnAppStaysPassedAfterDesktopGainsFocus() {
        assertFalse(down(10));
        presses.desktopFocused(home, true);
        assertFalse(event(KeyEvent.ACTION_DOWN, 15, 1, false));
        assertFalse(up(20));
        assertTrue(opened.isEmpty());
    }

    @Test public void losingDesktopFocusCancelsTheActionButStillConsumesRelease() {
        presses.desktopFocused(home, true);
        assertTrue(down(10));
        presses.desktopFocused(home, false);
        assertTrue(event(KeyEvent.ACTION_DOWN, 15, 1, false));
        assertTrue(up(20));
        assertTrue(opened.isEmpty());
    }

    @Test public void regainingFocusBeforeReleaseDoesNotReviveTheAction() {
        presses.desktopFocused(home, true);
        assertTrue(down(10));
        presses.desktopFocused(home, false);
        presses.desktopFocused(home, true);
        assertTrue(up(20));
        assertTrue(opened.isEmpty());
    }

    @Test public void staleActivityCannotClearTheNewDesktopsFocus() {
        presses.desktopFocused(home, true);
        presses.desktopFocused(new Object(), true);
        presses.desktopFocused(home, false);
        assertTrue(down(10));
        assertTrue(up(20));
        assertEquals(Collections.singletonList(SYSTEM_SETTINGS), opened);
    }

    @Test public void canceledReleaseAndReleaseWithoutDownOpenNothing() {
        presses.desktopFocused(home, true);
        assertFalse(up(10));
        assertFalse(event(KeyEvent.ACTION_DOWN, 15, 1, false));
        assertTrue(down(20));
        assertTrue(event(KeyEvent.ACTION_UP, 30, 0, true));
        assertTrue(opened.isEmpty());
    }

    @Test public void repeatsAndDuplicateCallbacksOnlyOpenOnce() {
        presses.desktopFocused(home, true);
        assertTrue(down(10));
        assertTrue(down(10));
        assertTrue(event(KeyEvent.ACTION_DOWN, 15, 1, false));
        assertTrue(event(KeyEvent.ACTION_DOWN, 20, 2, false));
        assertTrue(opened.isEmpty());
        assertTrue(up(30));
        assertTrue(up(30));
        assertFalse(up(40));
        assertEquals(Collections.singletonList(SYSTEM_SETTINGS), opened);
    }

    @Test public void aDifferentDeviceKeycodeOrScancodeCannotFinishThePress() {
        presses.desktopFocused(home, true);
        assertTrue(down(10));
        for (int[] other : new int[][]{{DEVICE + 1, KEY, SCAN}, {DEVICE, KEY + 1, SCAN}, {DEVICE, KEY, SCAN + 1}}) {
            assertFalse(presses.handle(other[0], other[1], other[2], KeyEvent.ACTION_UP, 20, 0, false,
                    mapping, builtIn, global, dispatched::add, opened::add));
        }
        assertTrue(opened.isEmpty());
        assertTrue(up(30));
        assertEquals(Collections.singletonList(SYSTEM_SETTINGS), opened);
    }

    @Test public void scanMappingTakesPriorityOverKeyMappingAndBuiltInAction() {
        presses.desktopFocused(home, true);
        mapping = SettingsKey.Mapping.choose("example.scan", null, "example.key", null);
        assertTrue(down(10));
        assertTrue(up(20));
        assertEquals(2, dispatched.size());
        assertEquals("example.scan", dispatched.get(0).tap);
        assertEquals("example.scan", dispatched.get(1).tap);
        assertTrue(opened.isEmpty());
    }

    @Test public void keyMappingOverridesTheDefaultAndStaysPairedAfterAnEdit() {
        mapping = SettingsKey.Mapping.choose(null, null, "example.key", "example.hold");
        assertFalse(up(5));
        assertTrue(down(10));
        assertTrue(down(10));
        SettingsKey.Mapping original = mapping;
        mapping = null;
        presses.desktopFocused(home, true);
        assertTrue(up(20));
        assertTrue(up(20));
        assertEquals(Arrays.asList(original, original), dispatched);
        assertTrue(opened.isEmpty());
    }

    @Test public void inputServiceWithoutAnExplicitMappingLeavesDesktopDecisionAvailable() {
        presses.desktopFocused(home, true);
        builtIn = null;
        assertFalse(down(10));
        builtIn = SYSTEM_SETTINGS;
        assertTrue(down(10));
        assertTrue(up(20));
        assertEquals(Collections.singletonList(SYSTEM_SETTINGS), opened);
    }

    @Test public void globalOptInInterceptsAndOpensSettingsInOtherApps() {
        global = true;
        assertTrue(down(10));
        assertTrue(up(20));
        assertEquals(Collections.singletonList(SYSTEM_SETTINGS), opened);
    }
}
