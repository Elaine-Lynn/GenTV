package com.gentv.tv;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.Assert.*;

public class WallpaperManifestTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test public void readerOnAnotherInstanceWaitsForWriteToCommit() throws Exception {
        File file = temp.newFile("playlist.json");
        WallpaperManifest writer = new WallpaperManifest(file);
        WallpaperManifest reader = new WallpaperManifest(new File(file.getParentFile(), "./playlist.json"));
        ExecutorService workers = Executors.newFixedThreadPool(2);
        CountDownLatch backupExists = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        CountDownLatch reading = new CountDownLatch(1);
        boolean[] committed = {false};
        try {
            Future<?> write = workers.submit(() -> {
                writer.write(() -> {
                    backupExists.countDown();
                    try {
                        if (!finish.await(5, TimeUnit.SECONDS)) throw new IOException("Write timed out");
                    } catch (InterruptedException stopped) {
                        Thread.currentThread().interrupt();
                        throw new IOException(stopped);
                    }
                    committed[0] = true;
                });
                return null;
            });
            assertTrue(backupExists.await(5, TimeUnit.SECONDS));
            Future<byte[]> read = workers.submit(() -> {
                reading.countDown();
                return reader.read(() -> {
                    assertTrue("Reading during the backup window would roll back AtomicFile", committed[0]);
                    return new byte[]{2};
                });
            });
            assertTrue(reading.await(5, TimeUnit.SECONDS));
            assertThrows(TimeoutException.class, () -> read.get(150, TimeUnit.MILLISECONDS));
            finish.countDown();
            write.get(5, TimeUnit.SECONDS);
            assertArrayEquals(new byte[]{2}, read.get(5, TimeUnit.SECONDS));
        } finally {
            finish.countDown();
            workers.shutdownNow();
        }
    }
}
