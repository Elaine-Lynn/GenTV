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
    private int blockingLookups;
    private long askedAt;

    ExternalFolder(Background background) { this.background = background; }

    /** Main-thread callers use null until the first background lookup succeeds. */
    File get(Asker now, Asker later, boolean mayBlock, long time) {
        synchronized (this) {
            if (known != null) return known;
            if (!mayBlock) {
                if (!asking && blockingLookups == 0 && (!asked || time - askedAt >= RETRY_MS)) {
                    asking = true;
                    asked = true;
                    askedAt = time;
                    try {
                        background.run(() -> answered(ask(later), true));
                    } catch (RuntimeException unavailable) {
                        asking = false;
                    }
                }
                return null;
            }
            blockingLookups++;
            askedAt = time;
        }
        return answered(ask(now), false);
    }

    private static File ask(Asker asker) {
        try {
            return asker.ask();
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    private synchronized File answered(File found, boolean fromBackground) {
        asked = true;
        if (fromBackground) asking = false;
        else blockingLookups--;
        if (found != null && known == null) known = found;
        return known;
    }
}
