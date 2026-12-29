package com.gentv.tv;

import org.junit.Test;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.*;

public class WallpaperBackdropTest {
    @Test public void backdropDeliveryWaitsForTheMainDispatcherEvenBeforeTargetAttachment() {
        ArrayDeque<Runnable> main = new ArrayDeque<>();
        List<Object> rendered = new ArrayList<>();
        Object view = new Object();
        WallpaperBackdrop.postIfCurrent(main::add, new WeakReference<>(view), target -> true, rendered::add);
        assertTrue(rendered.isEmpty());
        main.remove().run();
        assertEquals(Collections.singletonList(view), rendered);
    }

    @Test public void dropsSupersededRequestsAndClearedTargetsWhenTheMainQueueDrains() {
        ArrayDeque<Runnable> main = new ArrayDeque<>();
        Object view = new Object();
        AtomicBoolean current = new AtomicBoolean(true);
        WeakReference<Object> target = new WeakReference<>(view);
        WallpaperBackdrop.postIfCurrent(main::add, target, ignored -> current.get(), ignored -> fail("stale request"));
        current.set(false);
        main.remove().run();
        WallpaperBackdrop.postIfCurrent(main::add, target, ignored -> true, ignored -> fail("cleared target"));
        target.clear();
        main.remove().run();
    }

    @Test public void aNewDefaultSourceInvalidatesAQueuedBitmapWithTheSameRequestTokenAndBackdropRevision() {
        ArrayDeque<Runnable> main = new ArrayDeque<>();
        AtomicLong source = new AtomicLong(11);
        Object token = new Object();
        WeakReference<Object> view = new WeakReference<>(token);
        List<Object> rendered = new ArrayList<>();
        WallpaperBackdrop.postIfCurrent(main::add, view,
                current -> WallpaperBackdrop.matchesRequest(token, current, 3, 3, 11, source.get()), rendered::add);
        source.incrementAndGet();
        main.remove().run();
        assertTrue(rendered.isEmpty());
        WallpaperBackdrop.postIfCurrent(main::add, view,
                current -> WallpaperBackdrop.matchesRequest(token, current, 3, 3, 12, source.get()), rendered::add);
        main.remove().run();
        assertEquals(Collections.singletonList(token), rendered);
    }
}
