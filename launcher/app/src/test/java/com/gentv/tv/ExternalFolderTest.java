package com.gentv.tv;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class ExternalFolderTest {
    private static final File FOLDER = new File("/storage/emulated/0/Android/data/com.gentv.tv/files");

    private final List<Runnable> queued = new ArrayList<>();
    private final ExternalFolder folder = new ExternalFolder(queued::add);
    private int asks, laterAsks;
    private File answer;

    private File get(boolean mayBlock, long time) {
        return folder.get(() -> { asks++; return answer; }, () -> { laterAsks++; return answer; }, mayBlock, time);
    }

    @Test public void aKnownFolderIsAskedForOnce() {
        answer = FOLDER;
        assertEquals(FOLDER, get(false, 0));
        assertEquals(FOLDER, get(false, 1));
        assertEquals(FOLDER, get(true, 60_000));
        assertEquals(1, asks);
        assertTrue(queued.isEmpty());
    }

    @Test public void theFirstRequestWaitsEvenOnTheMainThread() {
        answer = FOLDER;
        assertEquals(FOLDER, get(false, 0));
        assertEquals(1, asks);
    }

    @Test public void missingStorageIsNotAskedAboutAgainOnTheMainThread() {
        assertNull(get(false, 0));
        for (long time = 1; time < ExternalFolder.RETRY_MS; time += 500) assertNull(get(false, time));
        assertEquals(1, asks);
        assertTrue(queued.isEmpty());
    }

    @Test public void missingStorageIsLookedForAgainInTheBackground() {
        assertNull(get(false, 0));
        answer = FOLDER;   // Storage mounted after Home started.
        assertNull(get(false, ExternalFolder.RETRY_MS));
        assertNull(get(false, ExternalFolder.RETRY_MS + 1));
        assertEquals("one request in flight at a time", 1, queued.size());
        assertEquals(1, asks);

        queued.remove(0).run();
        assertEquals(1, laterAsks);
        assertEquals(FOLDER, get(false, ExternalFolder.RETRY_MS + 2));
        assertEquals(1, asks);
    }

    @Test public void aFailedBackgroundRequestIsRepeatedAfterTheWait() {
        assertNull(get(false, 0));
        assertNull(get(false, ExternalFolder.RETRY_MS));
        queued.remove(0).run();
        assertNull(get(false, ExternalFolder.RETRY_MS + 1));
        assertTrue(queued.isEmpty());
        assertNull(get(false, 2 * ExternalFolder.RETRY_MS));
        assertEquals(1, queued.size());
    }

    @Test public void aWorkerMayAskAgainItself() {
        assertNull(get(false, 0));
        answer = FOLDER;
        assertEquals(FOLDER, get(true, 1));
        assertEquals(2, asks);
        assertEquals(FOLDER, get(false, 2));
        assertEquals(2, asks);
    }

    @Test public void aThrowingBackgroundRequestDoesNotStopLaterOnes() {
        assertNull(get(false, 0));
        try {
            folder.get(() -> null, () -> { throw new IllegalStateException("storage"); }, false, ExternalFolder.RETRY_MS);
            queued.remove(0).run();
            fail("the request's own failure is not swallowed");
        } catch (IllegalStateException expected) { }
        assertNull(get(false, 2 * ExternalFolder.RETRY_MS));
        assertEquals(1, queued.size());
    }

    @Test public void noBackgroundThreadMeansTheNextCallerTriesAgain() {
        ExternalFolder stuck = new ExternalFolder(task -> { throw new IllegalStateException("no thread"); });
        assertNull(stuck.get(() -> null, () -> FOLDER, false, 0));
        assertNull(stuck.get(() -> null, () -> FOLDER, false, ExternalFolder.RETRY_MS));
        assertNull(stuck.get(() -> null, () -> FOLDER, false, 2 * ExternalFolder.RETRY_MS));
        assertEquals(FOLDER, stuck.get(() -> FOLDER, () -> FOLDER, true, 2 * ExternalFolder.RETRY_MS + 1));
    }
}
