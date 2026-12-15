package com.gentv.tv;

import java.util.Calendar;

/** Timing and angles of the flip clocks, as the design defines them. Times are wall-clock milliseconds. */
final class FlipClockMotion {
    static final int FLIP_MS = 690;
    /** Cards start one after another, the rightmost first. */
    static final int STAGGER_MS = 52;

    private FlipClockMotion() { }

    static double progress(long now, long start) { return Math.max(0, (now - start) / (double) FLIP_MS); }

    /** How far the leaf has fallen, 0 to 180 degrees: gravity, landing, and a small rebound in the last tenth. */
    static double angle(double p) {
        if (p < .54) return 90 * Math.pow(p / .54, 1.82);
        if (p < .90) return 180 - 90 * Math.pow((.90 - p) / .36, 1.18);
        return 180 - 2.9 * Math.sin((p - .9) * Math.PI * 10) * (1 - p) * 10;
    }

    static long delay(int card, int cards) { return (cards - 1 - card) * (long) STAGGER_MS; }

    static String twoDigits(int value) { return value < 10 ? "0" + value : Integer.toString(value); }

    /** What each card shows: hours and minutes, or their four digits one by one. Always 24-hour time. */
    static String[] values(Calendar time, int cards) {
        String hours = twoDigits(time.get(Calendar.HOUR_OF_DAY)), minutes = twoDigits(time.get(Calendar.MINUTE));
        if (cards == 2) return new String[]{hours, minutes};
        return new String[]{hours.substring(0, 1), hours.substring(1), minutes.substring(0, 1), minutes.substring(1)};
    }
}
