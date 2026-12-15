package com.gentv.tv;

import org.junit.Test;

import java.util.Calendar;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.*;

public class FlipClockTest {
    private static Calendar at(int hour, int minute) {
        Calendar time = Calendar.getInstance();
        time.clear();
        time.set(2026, Calendar.DECEMBER, 15, hour, minute, 0);
        return time;
    }

    @Test public void leafFallsLandsAndRebounds() {
        assertEquals(0, FlipClockMotion.angle(0), 1e-9);
        assertEquals(90, FlipClockMotion.angle(.54), 1e-9);
        assertEquals(180, FlipClockMotion.angle(.90), 1e-9);
        assertEquals(180, FlipClockMotion.angle(1), 1e-9);
        double before = -1;
        for (double p = 0; p <= .9; p += .001) {
            double angle = FlipClockMotion.angle(p);
            assertTrue("falls without turning back at " + p, angle > before);
            before = angle;
        }
        double lowest = 180;
        for (double p = .9; p <= 1; p += .001) lowest = Math.min(lowest, FlipClockMotion.angle(p));
        assertTrue("small rebound", lowest < 179 && lowest > 177);
    }

    @Test public void oneFlipTakes690Milliseconds() {
        assertEquals(0, FlipClockMotion.progress(900, 1000), 0);
        assertEquals(.5, FlipClockMotion.progress(1345, 1000), 1e-9);
        assertEquals(1, FlipClockMotion.progress(1690, 1000), 1e-9);
    }

    @Test public void cardsStartFromTheRight() {
        assertEquals(0, FlipClockMotion.delay(1, 2));
        assertEquals(52, FlipClockMotion.delay(0, 2));
        assertEquals(156, FlipClockMotion.delay(0, 4));
        assertEquals(0, FlipClockMotion.delay(3, 4));
    }

    @Test public void timeIsAlwaysShownIn24HoursWithLeadingZeros() {
        assertArrayEquals(new String[]{"00", "00"}, FlipClockMotion.values(at(0, 0), 2));
        assertArrayEquals(new String[]{"23", "59"}, FlipClockMotion.values(at(23, 59), 2));
        assertArrayEquals(new String[]{"0", "9", "0", "5"}, FlipClockMotion.values(at(9, 5), 4));
        assertArrayEquals(new String[]{"2", "0", "0", "0"}, FlipClockMotion.values(at(20, 0), 4));
    }

    @Test public void onlyTheNarrowOneIsMovedOptically() {
        assertEquals(10, FlipClockDigits.offset("40", 0, 123), 0);
        assertEquals(133, FlipClockDigits.offset("40", 1, 123), 0);
        assertEquals(27, FlipClockDigits.offset("11", 0, 123), 0);
        assertEquals(127, FlipClockDigits.offset("11", 1, 123), 0);
        assertEquals(11, FlipClockDigits.offset("14", 0, 123), 0);
        assertEquals(120, FlipClockDigits.offset("14", 1, 123), 0);
        assertEquals(26, FlipClockDigits.offset("41", 0, 123), 0);
        assertEquals(145, FlipClockDigits.offset("41", 1, 123), 0);
        assertEquals(15, FlipClockDigits.offset("1", 0, 122), 0);
    }

    @Test public void savedChoicesFallBackSafely() {
        Set<String> keys = new HashSet<>();
        for (FlipClockStyle style : FlipClockStyle.values()) {
            assertSame(style, FlipClockStyle.of(style.key));
            keys.add(style.key);
        }
        assertEquals(4, keys.size());
        assertSame(FlipClockStyle.GRAPHITE, FlipClockStyle.of(null));
        assertSame(FlipClockStyle.GRAPHITE, FlipClockStyle.of("unknown"));
        assertEquals(0, FlipClockStyle.brightness(-1));
        assertEquals(0, FlipClockStyle.brightness(4));
        assertEquals(.80f, FlipClockStyle.dim(3), 0);
    }
}
