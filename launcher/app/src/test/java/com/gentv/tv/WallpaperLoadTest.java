package com.gentv.tv;

import android.os.OperationCanceledException;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.Callable;

import static org.junit.Assert.*;

public class WallpaperLoadTest {
    private final Queue<Runnable> ui = new ArrayDeque<>();
    private final WallpaperLoad<String> load = new WallpaperLoad<>(ui::add);

    @Test public void outOfMemoryFinishesActiveLoading() {
        OutOfMemoryError failure = new OutOfMemoryError();
        verifyFailure(failure, () -> { throw failure; });
    }

    @Test public void unexpectedCancellationFinishesActiveLoading() {
        OperationCanceledException failure = new OperationCanceledException();
        verifyFailure(failure, () -> { throw failure; });
    }

    private void verifyFailure(Throwable failure, Callable<String> work) {
        long request = load.begin();
        int[] callbacks = {0};
        load.run(request, work, (value, received) -> {
            callbacks[0]++;
            assertNull(value);
            assertSame(failure, received);
            assertFalse(load.current(request));
        });
        assertTrue(load.current(request));
        ui.remove().run();
        assertFalse(load.current(request));
        assertEquals(1, callbacks[0]);
        assertTrue(ui.isEmpty());
    }

    @Test public void timeoutKeepsPublishedResultsAndRejectsLateUpdates() {
        long request = load.begin();
        String[] displayed = {null};
        load.publish(request, () -> displayed[0] = "first files");
        ui.remove().run();
        load.publish(request, () -> fail("late partial result"));
        load.run(request, () -> "old", (result, error) -> fail("late terminal result"));
        assertTrue(load.finish(request));
        long retry = load.begin();
        assertTrue(retry > request);
        ui.remove().run();
        ui.remove().run();
        assertEquals("first files", displayed[0]);
        assertTrue(load.current(retry));
    }

    @Test public void canceledImportCannotApplyAnAlreadyCopiedFile() {
        long request = load.begin();
        int[] discarded = {0};
        load.run(request, () -> "staged wallpaper", (id, error) -> fail("canceled wallpaper was applied"),
                staged -> discarded[0]++);
        load.invalidate();
        ui.remove().run();
        assertFalse(load.current(request));
        assertEquals(1, discarded[0]);
    }
}
