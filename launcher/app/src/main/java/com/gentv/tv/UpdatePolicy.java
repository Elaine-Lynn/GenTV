package com.gentv.tv;

/**
 * How firmly a newer release is offered. The manifest's {@code updatePrompt} picks one of four levels:
 * {@code badge} (a red dot only), {@code standard} (the default: a dismissible prompt the person may silence
 * for this version), {@code persistent} (a dismissible prompt that cannot be silenced and returns at every
 * boot) and {@code force} (the prompt cannot be closed). The older {@code forceUpdate} and
 * {@code minSupportedVersionCode} fields still force an update and win over a lower level.
 */
final class UpdatePolicy {
    static final int BADGE = 0;
    static final int STANDARD = 1;
    static final int PERSISTENT = 2;
    static final int FORCE = 3;

    static boolean compatible(long current, long latest, int minimumSdk, int deviceSdk) {
        return latest <= current || minimumSdk <= deviceSdk;
    }

    /** Minutes to wait after the 1st, 2nd, ... automatic check in a row that failed; the last one repeats. */
    private static final int[] RETRY_MINUTES = {5, 15, 60, 6 * 60, 24 * 60};

    /**
     * Whether Home's automatic check still waits after {@code failures} failed ones in a row. The pause holds
     * within one boot: an attempt older than the uptime, or a clock set back, may check straight away.
     */
    static boolean retryPaused(long sinceAttempt, int failures, long uptime) {
        int step = Math.min(Math.max(failures, 1), RETRY_MINUTES.length) - 1;
        return sinceAttempt >= 0 && sinceAttempt < RETRY_MINUTES[step] * 60_000L && sinceAttempt < uptime;
    }

    /** Mandatory policy applies only to a newer, consistent release. */
    static boolean required(long current, long latest, long minimum, boolean force) {
        if (latest <= 0 || minimum < 0 || minimum > latest) throw new IllegalArgumentException("Invalid release policy");
        return latest > current && (force || current < minimum);
    }

    /** The manifest's level name; a missing or unknown name is the standard prompt. */
    static int level(String name) {
        if ("badge".equals(name)) return BADGE;
        if ("persistent".equals(name)) return PERSISTENT;
        if ("force".equals(name)) return FORCE;
        return STANDARD;
    }

    static String name(int level) {
        switch (level) {
            case BADGE: return "badge";
            case PERSISTENT: return "persistent";
            case FORCE: return "force";
            default: return "standard";
        }
    }

    /** The level that applies to this device: a forced or too-old install is always forced. */
    static int level(String name, long current, long latest, long minimum, boolean force) {
        int level = level(name);
        return required(current, latest, minimum, force || level == FORCE) ? FORCE : Math.min(level, PERSISTENT);
    }

    /** Whether an automatic check should open the update prompt for {@code available}. */
    static boolean prompts(int level, long current, long available, long skipped) {
        if (available <= current) return false;
        switch (level) {
            case BADGE: return false;
            case STANDARD: return available != skipped;
            default: return true;
        }
    }

    /** Persistent prompts come back once every boot, even within a day of the last check. */
    static boolean promptsAtBoot(int level, long current, long available) {
        return level == PERSISTENT && available > current;
    }

    /** "Don't remind me about this version" belongs to the standard prompt only. */
    static boolean skippable(int level) { return level == STANDARD; }

    /** Every level but force may be closed. */
    static boolean dismissible(int level) { return level != FORCE; }

    /**
     * Whether the device rebooted since the last prompt. Boot counts (Android 7+) are exact. Older systems use
     * two signals: uptime that went back, or a boot start time (wall clock minus uptime) that moved by more
     * than a minute. A clock set during one boot may cost one extra prompt; a missed boot would cost a day.
     */
    static boolean rebooted(int bootCount, int promptedBootCount, long uptime, long promptedUptime,
                            long bootStart, long promptedBootStart) {
        if (promptedUptime < 0) return true;
        if (bootCount >= 0 && promptedBootCount >= 0) return bootCount != promptedBootCount;
        return uptime < promptedUptime || Math.abs(bootStart - promptedBootStart) > 60_000L;
    }
}
