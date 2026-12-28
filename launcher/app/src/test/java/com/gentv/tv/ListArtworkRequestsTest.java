package com.gentv.tv;

import androidx.collection.LruCache;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Queue;

import static org.junit.Assert.*;

public class ListArtworkRequestsTest {
    private final Queue<Runnable> worker = new ArrayDeque<>(), ui = new ArrayDeque<>();
    private final ListArtworkRequests<String, String> requests =
            new ListArtworkRequests<>(new LruCache<>(2), worker::add, ui::add);

    @Test public void reusedHolderOnlyReceivesItsLatestArtwork() {
        List<String> shown = new ArrayList<>();
        ListArtworkRequests.Binding<String> holder = new ListArtworkRequests.Binding<>(shown::add);
        assertFalse(requests.load("row-a", holder, () -> "old icon"));
        worker.remove().run();
        holder.reset();
        requests.load("row-b", holder, () -> "new icon");
        ui.remove().run();
        assertTrue(shown.isEmpty());
        worker.remove().run();
        ui.remove().run();
        assertEquals(Arrays.asList("new icon"), shown);

        holder.reset();
        assertTrue(requests.load("row-a", holder, () -> { throw new AssertionError("cache miss"); }));
        assertEquals(Arrays.asList("new icon", "old icon"), shown);
        assertTrue(worker.isEmpty());
    }

    @Test public void oneInflightLoadServesMultipleHoldersIncludingARebindToTheSameKey() {
        List<String> first = new ArrayList<>(), second = new ArrayList<>();
        ListArtworkRequests.Binding<String> a = new ListArtworkRequests.Binding<>(first::add);
        ListArtworkRequests.Binding<String> b = new ListArtworkRequests.Binding<>(second::add);
        requests.load("shared", a, () -> "banner");
        requests.load("shared", b, () -> { throw new AssertionError("second load"); });
        a.reset();
        requests.load("shared", a, () -> { throw new AssertionError("third load"); });
        assertEquals(1, worker.size());
        worker.remove().run();
        assertTrue(first.isEmpty());
        assertTrue(second.isEmpty());
        ui.remove().run();
        assertEquals(Arrays.asList("banner"), first);
        assertEquals(first, second);
    }

    @Test public void failureCanRetryAndRecyclingOrClosingDropsResults() {
        ListArtworkRequests.Binding<String> holder = new ListArtworkRequests.Binding<>(
                unused -> fail("released holder received an image"));
        requests.load("app", holder, () -> { throw new IllegalStateException("missing package"); });
        worker.remove().run();
        ui.remove().run();
        requests.load("app", holder, () -> "icon");
        holder.reset();
        worker.remove().run();
        ui.remove().run();
        requests.load("other", holder, () -> "other icon");
        worker.remove().run();
        requests.close();
        ui.remove().run();
        requests.load("app", holder, () -> "closed");
        assertTrue(worker.isEmpty());
    }

    @Test public void localQueueSkipsDetachedRowsBeforeReading() {
        ListArtworkRequests<String, String> local = ListArtworkRequests.local(new LruCache<>(4), worker::add, ui::add);
        List<String> shown = new ArrayList<>();
        ListArtworkRequests.Binding<String> row = new ListArtworkRequests.Binding<>(shown::add);
        local.load("detached-before-start", row, valid -> { throw new AssertionError("queried detached row"); });
        row.reset();
        local.load("scrolled-away", row, valid -> { throw new AssertionError("queried recycled row"); });
        row.reset();
        local.load("visible", row, valid -> "icon");
        drain();
        assertEquals(Arrays.asList("icon"), shown);
    }

    @Test public void localRebindUsesTheNewBitmapAndReusesCachedArtworkOnReturn() {
        ListArtworkRequests<Integer, String> local = ListArtworkRequests.local(new LruCache<>(19), worker::add, ui::add);
        List<String> shown = new ArrayList<>();
        ListArtworkRequests.Binding<String> tile = new ListArtworkRequests.Binding<>(shown::add);

        local.load(0, tile, valid -> "first tile");
        worker.remove().run();
        tile.reset();
        local.load(18, tile, valid -> "last tile");
        ui.remove().run();
        assertTrue(shown.isEmpty());
        drain();
        assertEquals(Arrays.asList("last tile"), shown);

        tile.reset();
        assertTrue(local.load(0, tile, valid -> { throw new AssertionError("first tile was decoded again"); }));
        assertEquals(Arrays.asList("last tile", "first tile"), shown);
        assertTrue(worker.isEmpty());
    }

    @Test public void localQueueRunsNewestFirstAndEvictsItsOldestWhenFull() {
        ListArtworkRequests<String, String> local = new ListArtworkRequests<>(new LruCache<>(4),
                worker::add, ui::add, 2);
        List<String> shown = new ArrayList<>();
        ListArtworkRequests.Binding<String> active = new ListArtworkRequests.Binding<>(shown::add);
        ListArtworkRequests.Binding<String> oldest = new ListArtworkRequests.Binding<>(shown::add);
        ListArtworkRequests.Binding<String> newer = new ListArtworkRequests.Binding<>(shown::add);
        ListArtworkRequests.Binding<String> newest = new ListArtworkRequests.Binding<>(shown::add);
        local.load("active", active, valid -> "active");
        local.load("oldest", oldest, valid -> { throw new AssertionError("queue exceeded its bound"); });
        local.load("newer", newer, valid -> "newer");
        local.load("newest", newest, valid -> "newest");
        assertEquals(1, worker.size());
        drain();
        assertEquals(Arrays.asList("active", "newest", "newer"), shown);
    }

    @Test public void localReadCanSkipRenderingAndRetrySameKeyAfterRebind() {
        ListArtworkRequests<String, String> local = ListArtworkRequests.local(new LruCache<>(4), worker::add, ui::add);
        List<String> shown = new ArrayList<>();
        ListArtworkRequests.Binding<String> row = new ListArtworkRequests.Binding<>(shown::add);
        local.load("app", row, valid -> {
            assertTrue(valid.current());
            row.reset(); // The package query returned after this row left the viewport.
            assertFalse(valid.current());
            return null;
        });
        worker.remove().run();
        local.load("app", row, valid -> {
            assertTrue(valid.current());
            return "reattached";
        });
        drain();
        assertEquals(Arrays.asList("reattached"), shown);
    }

    @Test public void localCloseCancelsScheduledAndQueuedReads() {
        ListArtworkRequests<String, String> local = ListArtworkRequests.local(new LruCache<>(4), worker::add, ui::add);
        ListArtworkRequests.Binding<String> row = new ListArtworkRequests.Binding<>(
                icon -> fail("closed page received an icon"));
        local.load("running", row, valid -> { throw new AssertionError("closed page queried an app"); });
        local.load("waiting", row, valid -> { throw new AssertionError("closed page queried a queued app"); });
        local.close();
        drain();
    }

    private void drain() {
        while (!worker.isEmpty() || !ui.isEmpty()) {
            if (!worker.isEmpty()) worker.remove().run();
            if (!ui.isEmpty()) ui.remove().run();
        }
    }
}
