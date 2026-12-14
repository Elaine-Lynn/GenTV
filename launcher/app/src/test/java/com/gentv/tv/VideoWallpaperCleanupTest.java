package com.gentv.tv;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class VideoWallpaperCleanupTest {
    @Test public void brokenTextureCallbacksAndFrameCaptureCannotSkipReleaseOrHide() {
        List<String> events = new ArrayList<>();
        List<Throwable> failures = new ArrayList<>();
        VideoWallpaperCleanup.run(failures::add,
                () -> { throw new NullPointerException("vendor removeCallbacks"); },
                () -> { throw new NullPointerException("vendor isAvailable"); },
                () -> events.add("release"), () -> events.add("hide"));
        assertEquals(Arrays.asList("release", "hide"), events);
        assertEquals(2, failures.size());
    }

    @Test public void releaseAndVisibilityFailuresDoNotSkipSurfaceCleanup() {
        List<Throwable> failures = new ArrayList<>();
        boolean[] surfaceReleased = {false};
        VideoWallpaperCleanup.run(failures::add,
                () -> { throw new IllegalStateException("decoder already stopped"); },
                () -> { throw new NullPointerException("vendor setVisibility"); },
                () -> surfaceReleased[0] = true);
        assertTrue(surfaceReleased[0]);
        assertEquals(2, failures.size());
    }

    @Test public void outOfMemoryDuringCaptureStillReleasesDecoder() {
        boolean[] released = {false};
        VideoWallpaperCleanup.run(error -> assertTrue(error instanceof OutOfMemoryError),
                () -> { throw new OutOfMemoryError("getBitmap"); }, () -> released[0] = true);
        assertTrue(released[0]);
    }
}
