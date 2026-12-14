package com.gentv.tv;

import java.util.function.Consumer;

/** Broken vendor TextureView methods must not prevent the remaining player/surface cleanup. */
final class VideoWallpaperCleanup {
    static void run(Consumer<Throwable> report, Runnable... steps) {
        for (Runnable step : steps) {
            try { step.run(); }
            catch (RuntimeException | LinkageError | OutOfMemoryError failure) { report.accept(failure); }
        }
    }

    private VideoWallpaperCleanup() { }
}
