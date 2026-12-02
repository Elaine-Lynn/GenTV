package com.gentv.tv;

import org.junit.Test;
import static org.junit.Assert.*;

public class DesktopGuardHomeGestureTest {
    @Test public void unknownAndDistinctLongPressActionsStayWithAndroid() {
        assertTrue(DesktopGuardHomeGesture.supported(0, 0));
        assertTrue(DesktopGuardHomeGesture.supported(0, 1));
        assertFalse(DesktopGuardHomeGesture.supported(-1, 1));
        assertFalse(DesktopGuardHomeGesture.supported(2, 1));
        assertFalse(DesktopGuardHomeGesture.supported(0, 2));
    }
    @Test public void firstTapReturnsHomeImmediatelyAndDoubleTapOpensRecents() {
        DesktopGuardHomeGesture g = new DesktopGuardHomeGesture();
        g.down(1000, true, 300);
        assertTrue(g.held());
        assertEquals(DesktopGuardHomeGesture.Action.HOME, g.up(1100, false));
        assertFalse(g.held());
        g.down(1250, true, 300);
        assertEquals(DesktopGuardHomeGesture.Action.RECENTS, g.up(1350, false));
        g.down(1450, true, 300);
        assertEquals(DesktopGuardHomeGesture.Action.HOME, g.up(1550, false));
    }
    @Test public void canceledPressCannotLaunchHomeOrLeaveADoubleTapPending() {
        DesktopGuardHomeGesture g = new DesktopGuardHomeGesture();
        g.down(1000, true, 300);
        assertEquals(DesktopGuardHomeGesture.Action.NONE, g.up(1100, true));
        g.down(1200, true, 300);
        assertEquals(DesktopGuardHomeGesture.Action.HOME, g.up(1300, false));
    }
    @Test public void repeatDownDoesNotResetHeldPressAndOrphanUpDoesNothing() {
        DesktopGuardHomeGesture g = new DesktopGuardHomeGesture();
        assertEquals(DesktopGuardHomeGesture.Action.NONE, g.up(900, false));
        g.down(1000, false, 300);
        g.down(1600, false, 300);
        assertEquals(DesktopGuardHomeGesture.Action.HOME, g.up(1800, false));
        assertEquals(DesktopGuardHomeGesture.Action.NONE, g.up(1801, false));
    }
    @Test public void ordinaryRepeatedPressesAndDisabledDoubleTapReturnHome() {
        DesktopGuardHomeGesture g = new DesktopGuardHomeGesture();
        g.down(1000, true, 300); g.up(1100, false);
        g.down(1500, true, 300);
        assertEquals(DesktopGuardHomeGesture.Action.HOME, g.up(1600, false));
        g.down(1700, false, 300);
        assertEquals(DesktopGuardHomeGesture.Action.HOME, g.up(1800, false));
    }
}
