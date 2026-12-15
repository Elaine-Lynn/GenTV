package com.gentv.tv;

/** The pictures on the screensaver page, in order: each is one complete choice of screensaver. */
enum ScreensaverLook {
    AERIAL(ScreensaverIdle.STYLE_AERIAL, null, R.drawable.screensaver_aerial),
    GRAPHITE(ScreensaverIdle.STYLE_FLIP_CLOCK, FlipClockStyle.GRAPHITE, R.drawable.screensaver_clock_graphite),
    GLACIER(ScreensaverIdle.STYLE_FLIP_CLOCK, FlipClockStyle.GLACIER, R.drawable.screensaver_clock_glacier),
    PORCELAIN(ScreensaverIdle.STYLE_FLIP_CLOCK, FlipClockStyle.PORCELAIN, R.drawable.screensaver_clock_porcelain),
    MORNING(ScreensaverIdle.STYLE_FLIP_CLOCK, FlipClockStyle.MORNING, R.drawable.screensaver_clock_morning),
    /** Its picture is the wallpaper Home shows now. */
    WALLPAPER(ScreensaverIdle.STYLE_WALLPAPER, null, 0),
    OFF("", null, 0);

    final String style;
    /** The flip clock's design, or null for the other screensavers. */
    final FlipClockStyle clock;
    final int picture;

    ScreensaverLook(String style, FlipClockStyle clock, int picture) {
        this.style = style;
        this.clock = clock;
        this.picture = picture;
    }

    /** What is set now: no minutes means off, whatever style is remembered. */
    static ScreensaverLook active(int minutes, String style, String clockStyle) {
        if (minutes <= 0) return OFF;
        String known = ScreensaverIdle.style(style);
        FlipClockStyle clock = ScreensaverIdle.STYLE_FLIP_CLOCK.equals(known) ? FlipClockStyle.of(clockStyle) : null;
        for (ScreensaverLook look : values()) if (look.style.equals(known) && look.clock == clock) return look;
        return AERIAL;
    }
}
