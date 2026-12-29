package com.gentv.tv;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class WallpaperPlaybackDebounceTest {
    private final List<Runnable> callbacks = new ArrayList<>();
    private final List<String> changes = new ArrayList<>();
    private final WallpaperPlaybackDebounce playback = new WallpaperPlaybackDebounce((action, delay) -> {
        assertTrue(delay > 0);
        callbacks.add(action);
    }, callbacks::remove);

    @Test public void crossingRowsQuicklyRunsOnlyTheSettledChange() {
        playback.change(() -> changes.add("pause"));
        playback.change(() -> changes.add("resume"));
        playback.change(() -> changes.add("pause"));
        assertTrue(changes.isEmpty());
        assertEquals(1, callbacks.size());
        callbacks.remove(0).run();
        assertEquals(java.util.Collections.singletonList("pause"), changes);
    }

    @Test public void leavingHomeCancelsAPendingResume() {
        playback.change(() -> changes.add("resume"));
        playback.cancel();
        assertTrue(callbacks.isEmpty());
        assertTrue(changes.isEmpty());
        playback.change(() -> changes.add("pause"));
        callbacks.remove(0).run();
        playback.cancel();
        assertEquals(java.util.Collections.singletonList("pause"), changes);
    }
}
