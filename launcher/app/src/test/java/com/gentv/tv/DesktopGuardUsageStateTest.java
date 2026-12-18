package com.gentv.tv;

import org.junit.Test;
import static org.junit.Assert.*;

public class DesktopGuardUsageStateTest {
    @Test public void recentStockHomeKeepsItsActualEventTimeInUptime() {
        DesktopGuardUsageState state = new DesktopGuardUsageState();
        state.event(1, 99_500, "com.mitv.tvhome", "com.mitv.tvhome.BootActivity", 100_000);
        assertEquals(9500L, state.eventUptime(100_000, 10_000));
        assertEquals(9500L, state.eventUptime(102_000, 12_000));
        assertEquals(-1L, state.eventUptime(102_001, 12_001));
        state.event(2, 100_001, "com.mitv.tvhome", "com.mitv.tvhome.BootActivity", 100_002);
        assertEquals(-1L, state.eventUptime(100_002, 10_002));
    }

    @Test public void latestResumeWinsAndUnrelatedPauseDoesNotEraseIt() {
        DesktopGuardUsageState state = new DesktopGuardUsageState();
        state.event(1, 1000, "home", "Main", 2000);
        state.event(1, 1100, "settings", "Main", 2000);
        state.event(2, 1200, "home", "Main", 2000);
        assertEquals("settings", state.packageName());
        state.event(2, 1300, "settings", "Main", 2000);
        assertNull(state.packageName());
    }
    @Test public void staleAndFutureEventsCannotSelectAnOldHome() {
        DesktopGuardUsageState state = new DesktopGuardUsageState();
        state.event(1, 1200, "settings", "Main", 2000);
        state.event(1, 1100, "home", "Main", 2000);
        state.event(1, 9000, "home", "Main", 2000);
        assertEquals("settings", state.packageName());
    }
    @Test public void pauseOfThePreviousActivityDoesNotHideANewActivityInTheSameApp() {
        DesktopGuardUsageState state = new DesktopGuardUsageState();
        state.event(1, 1000, "home", "Splash", 2000);
        state.event(1, 1100, "home", "Main", 2000);
        state.event(2, 1200, "home", "Splash", 2000);
        assertEquals("Main", state.className());
    }
    @Test public void malformedAndNonActivityEventsGiveNoForegroundEvidence() {
        DesktopGuardUsageState state = new DesktopGuardUsageState();
        state.event(1, 1000, "home", null, 2000);
        state.event(7, 1000, "home", "Main", 2000);
        assertNull(state.packageName());
    }
}
