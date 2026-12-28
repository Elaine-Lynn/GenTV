package com.gentv.tv;

import org.junit.Test;
import static org.junit.Assert.*;

public class DesktopGuardPatienceTest {
    private static boolean returnOnce(DesktopGuardPatience patience, long now) {
        boolean allowed = patience.allows(now);
        if (allowed) patience.returned();
        return allowed;
    }

    @Test public void anotherGuardThatKeepsTakingTheScreenWinsAfterAFewReturns() {
        DesktopGuardPatience patience = new DesktopGuardPatience();
        long now = 10_000;
        for (int i = 0; i < DesktopGuardPatience.RETURNS; i++) assertTrue(returnOnce(patience, now += 1500));
        // It stays on screen and is reported every second: that must not wear the pause out.
        for (int i = 0; i < 120; i++) assertFalse(returnOnce(patience, now += 1000));
    }

    @Test public void aHomePressOrAQuietMinuteStartsAgain() {
        DesktopGuardPatience patience = new DesktopGuardPatience();
        long now = 10_000;
        for (int i = 0; i < DesktopGuardPatience.RETURNS; i++) returnOnce(patience, now += 1500);
        assertFalse(returnOnce(patience, now += 1500));
        patience.reset();
        assertTrue(returnOnce(patience, now += 1500));
        for (int i = 0; i < DesktopGuardPatience.RETURNS; i++) returnOnce(patience, now += 1500);
        assertFalse(returnOnce(patience, now += 1500));
        assertTrue(returnOnce(patience, now + DesktopGuardPatience.QUIET_MS + 1));
    }

    @Test public void exhaustedReportFiresAtMostOncePerBackoffWindow() {
        DesktopGuardPatience patience = new DesktopGuardPatience();
        long now = 10_000;
        for (int i = 0; i < DesktopGuardPatience.RETURNS; i++) assertTrue(returnOnce(patience, now += 1500));
        assertFalse(patience.allows(now += 1500));
        assertTrue(patience.consumeExhaustedReport());
        assertFalse(patience.consumeExhaustedReport());

        patience.reset();
        for (int i = 0; i < DesktopGuardPatience.RETURNS; i++) assertTrue(returnOnce(patience, now += 1500));
        assertFalse(patience.allows(now += 1500));
        assertTrue(patience.consumeExhaustedReport());

        now += DesktopGuardPatience.QUIET_MS + 1;
        assertTrue(patience.allows(now));
        patience.returned();
        for (int i = 1; i < DesktopGuardPatience.RETURNS; i++) assertTrue(returnOnce(patience, now += 1500));
        assertFalse(patience.allows(now += 1500));
        assertTrue(patience.consumeExhaustedReport());
    }
}
