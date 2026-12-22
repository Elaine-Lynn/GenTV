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

    @Test public void firstMainThreadRequestReturnsBeforeStorageAnswers() {
        answer = FOLDER;
        assertNull(get(false, 0));
        assertNull(get(false, 1));
        assertEquals(0, asks + laterAsks);
        assertEquals(1, queued.size());
        queued.remove(0).run();
        assertEquals(FOLDER, get(false, 2));
        assertEquals(1, laterAsks);
        assertEquals(0, asks);
        assertTrue(queued.isEmpty());
    }

    @Test public void missingStorageIsRetriedOnceInBackground() {
        assertNull(get(false, 0));
        queued.remove(0).run();
        for (long time = 1; time < ExternalFolder.RETRY_MS; time += 500) assertNull(get(false, time));
        assertTrue(queued.isEmpty());

        answer = FOLDER;
        assertNull(get(false, ExternalFolder.RETRY_MS));
        assertNull(get(false, 2 * ExternalFolder.RETRY_MS));
        assertEquals(1, queued.size());
        queued.remove(0).run();
        assertEquals(FOLDER, get(false, 2 * ExternalFolder.RETRY_MS + 1));
        assertEquals(2, laterAsks);
    }

    @Test public void workerCanReadAndCacheImmediately() {
        answer = FOLDER;
        assertEquals(FOLDER, get(true, 0));
        assertEquals(FOLDER, get(false, 1));
        assertEquals(1, asks);
        assertTrue(queued.isEmpty());
    }

    @Test public void lookupIsNotDuplicatedWhileAWorkerWaitsForStorage() {
        assertEquals(FOLDER, folder.get(() -> {
            assertNull(get(false, ExternalFolder.RETRY_MS));
            assertTrue(queued.isEmpty());
            return FOLDER;
        }, () -> null, true, 0));
        assertEquals(FOLDER, get(false, ExternalFolder.RETRY_MS + 1));
    }

    @Test public void throwingLookupAllowsLaterRetries() {
        assertNull(folder.get(() -> null, () -> { throw new IllegalStateException("storage"); }, false, 0));
        queued.remove(0).run();
        answer = FOLDER;
        assertNull(get(false, ExternalFolder.RETRY_MS));
        queued.remove(0).run();
        assertEquals(FOLDER, get(false, ExternalFolder.RETRY_MS + 1));
    }

    @Test public void noBackgroundThreadMeansTheNextCallerTriesAgain() {
        ExternalFolder stuck = new ExternalFolder(task -> { throw new IllegalStateException("no thread"); });
        assertNull(stuck.get(() -> null, () -> FOLDER, false, 0));
        assertNull(stuck.get(() -> null, () -> FOLDER, false, ExternalFolder.RETRY_MS));
        assertEquals(FOLDER, stuck.get(() -> FOLDER, () -> FOLDER, true, ExternalFolder.RETRY_MS + 1));
    }
}
