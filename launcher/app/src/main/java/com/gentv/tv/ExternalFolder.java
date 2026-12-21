package com.gentv.tv;

import java.io.File;

/**
 * Remembers the app's external files folder, so that Android is asked for it once rather than on every use.
 *
 * Context.getExternalFilesDir checks the folder on each call and, where the app cannot create it itself, asks the
 * storage service to. On TVs whose shared storage is missing that request went out with every Config.load and every
 * wallpaper key, on the main thread, and froze Home whenever the storage service was slow to answer (ANR reports
 * from Android 9 boxes, in MainActivity.onPause).
 */
final class ExternalFolder {
    /** While no folder is known, how often a caller that must not wait has it looked for again. */
    static final long RETRY_MS = 5_000;

    interface Asker { File ask(); }
    interface Background { void run(Runnable task); }

    private final Background background;
    private File known;
    private boolean asked, asking;
    private long askedAt;

    ExternalFolder(Background background) { this.background = background; }

    /**
     * The folder, or null while external storage is unavailable.
     *
     * The first request of the process waits for Android's answer, because Home reads its theme from this folder
     * before the first frame. After that a known folder is returned as it is. While none is known, a caller that may
     * block asks again itself; one that may not gets null at once and has {@code later} asked in the background.
     */
    File get(Asker now, Asker later, boolean mayBlock, long time) {
        synchronized (this) {
            if (known != null) return known;
            if (asked && !mayBlock) {
                if (!asking && time - askedAt >= RETRY_MS) {
                    asking = true;
                    askedAt = time;
                    try {
                        background.run(() -> {
                            File found = null;
                            try { found = later.ask(); }
                            finally { answered(found, true); }
                        });
                    } catch (RuntimeException unavailable) {
                        asking = false;   // No thread to ask on: the next caller tries again after the wait.
                    }
                }
                return null;
            }
            askedAt = time;
        }
        File found = now.ask();
        return answered(found, false);
    }

    private synchronized File answered(File found, boolean fromBackground) {
        asked = true;
        if (fromBackground) asking = false;
        if (found != null && known == null) known = found;
        return known;
    }
}
