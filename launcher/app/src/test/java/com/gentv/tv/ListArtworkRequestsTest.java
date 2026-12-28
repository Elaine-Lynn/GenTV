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
}
