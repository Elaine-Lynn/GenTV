package com.gentv.tv;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class HomeContentTimeoutTest {
    private final List<Runnable> queue = new ArrayList<>();
    private final HomeContentTimeout timeout = new HomeContentTimeout((work, delay) -> {
        assertEquals(2000, delay);
        queue.add(work);
    }, queue::remove);

    @Test public void silentProviderRunsFallbackOnce() {
        List<String> events = new ArrayList<>();
        timeout.start(() -> {
            events.add("unbind");
            events.add("restore dock title");
        });
        Runnable deadline = queue.remove(0);
        deadline.run();
        deadline.run();
        assertEquals(java.util.Arrays.asList("unbind", "restore dock title"), events);
    }

    @Test public void validReplyOrFocusLossCancelsEvenADequeuedDeadline() {
        timeout.start(() -> fail("cancelled deadline"));
        Runnable cancelled = queue.get(0);
        timeout.cancel();
        assertTrue(queue.isEmpty());
        cancelled.run();
    }

    @Test public void previousRequestCannotExpireItsReplacement() {
        timeout.start(() -> fail("stale deadline"));
        Runnable previous = queue.get(0);
        List<String> events = new ArrayList<>();
        timeout.start(() -> events.add("fallback"));
        previous.run();
        assertTrue(events.isEmpty());
        assertEquals(1, queue.size());
        queue.remove(0).run();
        assertEquals(1, events.size());
    }
}
