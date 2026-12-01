package com.gentv.tv;

import org.junit.Test;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class PreviewCacheEpochTest {
    @Test public void memoryTrimRejectsLateDecode() {
        PreviewCacheEpoch epoch = new PreviewCacheEpoch();
        long decode = epoch.ticket();
        AtomicInteger cached = new AtomicInteger(5);
        epoch.trim(() -> cached.set(2));
        assertFalse(epoch.publish(decode, () -> cached.set(6)));
        assertEquals(2, cached.get());
    }

    @Test public void newDecodeCanWarmCacheAfterTrim() {
        PreviewCacheEpoch epoch = new PreviewCacheEpoch();
        long previous = epoch.ticket();
        epoch.trim(() -> { });
        AtomicInteger cached = new AtomicInteger();
        assertTrue(epoch.publish(epoch.ticket(), () -> cached.set(1)));
        assertFalse(epoch.publish(previous, () -> cached.set(9)));
        assertEquals(1, cached.get());
    }

    @Test public void trimCannotRaceAPublicationAndLeaveItsBitmapBehind() throws Exception {
        PreviewCacheEpoch epoch = new PreviewCacheEpoch();
        long decode = epoch.ticket();
        AtomicInteger cached = new AtomicInteger();
        CountDownLatch writing = new CountDownLatch(1), release = new CountDownLatch(1);
        Thread publisher = new Thread(() -> epoch.publish(decode, () -> {
            cached.set(6);
            writing.countDown();
            try { release.await(3, TimeUnit.SECONDS); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }));
        publisher.start();
        assertTrue(writing.await(3, TimeUnit.SECONDS));
        Thread trimmer = new Thread(() -> epoch.trim(() -> cached.set(2)));
        try { trimmer.start(); } finally { release.countDown(); }
        publisher.join(3000);
        trimmer.join(3000);
        assertFalse(publisher.isAlive());
        assertFalse(trimmer.isAlive());
        assertEquals(2, cached.get());
        assertFalse(epoch.publish(decode, () -> cached.set(9)));
    }
}
