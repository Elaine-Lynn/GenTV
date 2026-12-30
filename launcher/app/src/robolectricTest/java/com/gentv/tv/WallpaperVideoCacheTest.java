package com.gentv.tv;

import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.util.ReflectionHelpers;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 34, application = Application.class)
public class WallpaperVideoCacheTest {
    private static final String FILM = "https://example.test/film.mov";
    private final Application app = RuntimeEnvironment.getApplication();

    private static String id(int number) {
        return String.format(Locale.ROOT, "user_video_%032x", number);
    }

    private static File seed(File file, long size, long modified) throws Exception {
        File parent = file.getParentFile();
        assertTrue(parent.isDirectory() || parent.mkdirs());
        try (RandomAccessFile output = new RandomAccessFile(file, "rw")) {
            output.setLength(size);
        }
        assertTrue(file.setLastModified(modified));
        return file;
    }

    private File online(int number, long size, long modified) throws Exception {
        File file = seed(UserWallpaper.video(app, id(number)), size, modified);
        WallpaperDownloads.remember(app, "item" + number, number + ".mp4", id(number));
        return file;
    }

    private File film(long size, long modified) throws Exception {
        String name = UpdatePackage.sha256Hex(FILM.getBytes(StandardCharsets.UTF_8)) + ".mov";
        return seed(new File(new File(app.getFilesDir(), "aerial-cache"), name), size, modified);
    }

    @After public void awaitMaintenance() throws Exception {
        Executor worker = ReflectionHelpers.getStaticField(WallpaperVideoCache.class, "CLEANUP");
        CountDownLatch done = new CountDownLatch(1);
        worker.execute(done::countDown);
        assertTrue(done.await(10, TimeUnit.SECONDS));
    }

    @Test public void actualDownloadSchedulesTrimAtSharedLimitAndSelectionRefreshesLru() throws Exception {
        // Sparse files exercise the real production limit without transferring hundreds of MiB.
        long size = 90L * 1024 * 1024;
        File replayed = online(1, size, 1000);
        File oldest = online(2, size, 2000);
        File preview = seed(UserWallpaper.videoPreview(app, id(2)), 20, 2000);
        WallpaperDownloads.selected(app, id(1));
        assertEquals(id(2), WallpaperDownloads.local(app, "item2", "2.mp4"));
        for (int n = 3; n <= 6; n++) online(n, size, n * 1000L);
        awaitMaintenance();
        assertTrue(replayed.isFile());
        assertFalse(oldest.exists());
        assertFalse(preview.exists());
        assertNull(WallpaperDownloads.local(app, "item2", "2.mp4"));
        assertFalse(WallpaperDownloads.onlineIds(app).contains(id(2)));
        for (int n = 3; n <= 6; n++) assertTrue(UserWallpaper.video(app, id(n)).isFile());
        assertTrue(5 * size <= AerialCache.LIMIT && 6 * size > AerialCache.LIMIT);
    }

    @Test public void combinedBudgetIncludesPreviewsAndOrdersBothDirectoriesTogether() throws Exception {
        File first = film(40, 1000);
        File second = online(1, 40, 2000);
        File preview = seed(UserWallpaper.videoPreview(app, id(1)), 1, 2000);
        new AerialCache(app, 80).trim();
        assertFalse(first.exists());
        assertTrue(second.exists());
        File newer = film(40, 3000);
        new AerialCache(app, 80).trim();
        assertTrue(newer.exists());
        assertFalse(second.exists());
        assertFalse(preview.exists());
    }

    @Test public void selectedPlayingQueuedAndCustomFilesSurviveEvenWhenNothingElseFits() throws Exception {
        File selected = online(1, 40, 1000);
        File current = online(2, 40, 2000);
        File next = online(3, 40, 3000);
        File wrapped = online(4, 40, 4000);
        File unused = online(5, 40, 5000);
        File custom = seed(UserWallpaper.video(app, id(6)), 80, 100);
        File customPreview = seed(UserWallpaper.videoPreview(app, id(6)), 20, 100);
        File original = seed(UserWallpaper.video(app), 80, 100);
        app.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE).edit()
                .putString(BundledWallpapers.KEY, id(1)).commit();
        JSONArray queue = new JSONArray();
        for (int n : new int[]{4, 2, 99, 3}) {
            queue.put(new JSONObject().put("id", "item" + n).put("path", n + ".mp4").put("kind", "video"));
        }
        app.getSharedPreferences("wallpaper_shuffle", Context.MODE_PRIVATE).edit()
                .putString("scope", "all").putString("current", id(2)).putInt("index", 1)
                .putString("queue", queue.toString()).commit();
        File aerial = film(40, 1000);
        AerialCache cache = new AerialCache(app, 1);
        assertEquals(aerial, cache.pin(FILM));
        try {
            cache.trim();
            assertFalse(unused.exists());
            for (File protectedFile : new File[]{selected, current, next, wrapped, aerial, custom, customPreview, original})
                assertTrue(protectedFile.getName(), protectedFile.isFile());
        } finally {
            cache.unpin(aerial);
        }
        WallpaperShuffle.stop(app);
        cache.trim();
        assertFalse(aerial.exists());
        assertFalse(current.exists());
        assertFalse(next.exists());
        assertFalse(wrapped.exists());
        assertTrue(selected.exists());
        assertTrue(custom.exists());
    }

    @Test public void pendingSelectionAndOutgoingPlayerHaveIndependentPins() throws Exception {
        File video = online(1, 100, 1000);
        AerialCache cache = new AerialCache(app, 50);
        WallpaperVideoCache.Pin player = new WallpaperVideoCache.Pin();
        try (WallpaperVideoCache.Pin pending = new WallpaperVideoCache.Pin()) {
            assertEquals(id(1), pending.cached(app, "item1", "1.mp4"));
            player.hold(app, id(1));
            cache.trim();
            assertTrue(video.exists());
        }
        try {
            cache.trim();
            assertTrue(video.exists());
        } finally {
            player.close();
        }
        player.hold(app, id(1)); // A worker finishing after cancellation must not acquire another pin.
        cache.trim();
        assertFalse(video.exists());
    }

    @Test public void shuffleCountLimitAlsoHonorsPinsAndRejectsStaleOwnershipOfCustomFiles() throws Exception {
        Set<String> owned = new HashSet<>();
        JSONObject used = new JSONObject();
        File custom = seed(UserWallpaper.video(app, id(99)), 10, 1000);
        owned.add(id(99)); // A stale shuffle entry, without an online import record.
        for (int n = 1; n <= WallpaperShuffle.KEEP + 1; n++) {
            online(n, 10, n * 1000L);
            owned.add(id(n));
            used.put(id(n), n);
        }
        app.getSharedPreferences("wallpaper_shuffle", Context.MODE_PRIVATE).edit()
                .putStringSet("owned", owned).putString("used", used.toString()).commit();
        try (WallpaperVideoCache.Pin player = new WallpaperVideoCache.Pin()) {
            player.hold(app, id(1));
            WallpaperShuffle.trimAfterPrefetch(app, id(WallpaperShuffle.KEEP + 1));
        }
        assertTrue(custom.isFile());
        assertTrue(UserWallpaper.video(app, id(1)).isFile());
        assertFalse(UserWallpaper.video(app, id(2)).exists());
        assertFalse(WallpaperDownloads.onlineIds(app).contains(id(2)));
        assertEquals(WallpaperShuffle.KEEP, WallpaperDownloads.onlineIds(app).size());
    }

    @Test public void replacingCataloguePathLeavesOldDownloadEvictableAndNewMappingIntact() throws Exception {
        File old = online(1, 40, 1000);
        File replacement = seed(UserWallpaper.video(app, id(2)), 40, 2000);
        WallpaperDownloads.remember(app, "item1", "new.mp4", id(2));
        new AerialCache(app, 40).trim();
        assertFalse(old.exists());
        assertTrue(replacement.exists());
        assertEquals(id(2), WallpaperDownloads.local(app, "item1", "new.mp4"));
    }

    @Test public void tailWithTwoReadyItemsNeverRedownloadsEvictedVideos() throws Exception {
        JSONArray queue = new JSONArray();
        for (int n : new int[]{1, 2, 3, 4}) {
            queue.put(new JSONObject().put("id", "item" + n).put("path", n + ".mp4").put("kind", "video"));
        }
        app.getSharedPreferences("wallpaper_shuffle", Context.MODE_PRIVATE).edit()
                .putString("scope", "all").putString("current", id(4)).putInt("index", 3)
                .putString("queue", queue.toString()).commit();
        long bytes = 130L * 1024 * 1024;
        online(4, bytes, 1000);
        online(1, bytes, 2000);
        assertEquals("item2", WallpaperShuffle.nextToDownload(app).id);
        online(2, bytes, 3000);
        File idle = online(3, bytes, 4000);
        awaitMaintenance();
        assertFalse(idle.exists());
        for (int tick = 0; tick < 3; tick++) {
            assertNull(WallpaperShuffle.nextToDownload(app));
            assertEquals(3, WallpaperShuffle.requiredIds(app).size());
            new AerialCache(app).trim();
        }
    }

    @Test public void pendingCachedImageSurvivesShuffleCountEviction() throws Exception {
        String picture = id(1).replace("video", "image");
        File image = seed(UserWallpaper.image(app, picture), 20, 1000);
        WallpaperDownloads.remember(app, "picture", "photo.jpg", picture);
        WallpaperShuffle.adopt(app, picture);
        for (int n = 1; n <= WallpaperShuffle.KEEP; n++) {
            online(n, 30, 2000);
            WallpaperShuffle.adopt(app, id(n));
        }
        try (WallpaperVideoCache.Pin pending = new WallpaperVideoCache.Pin()) {
            assertEquals(picture, pending.cached(app, "picture", "photo.jpg"));
            WallpaperShuffle.trimAfterPrefetch(app, id(WallpaperShuffle.KEEP));
            assertTrue(image.isFile());
            assertEquals(WallpaperShuffle.KEEP, WallpaperDownloads.onlineIds(app).size());
        }
    }

    @Test public void infeasibleReservationLeavesGalleryAndFilmVictimsUntouched() throws Exception {
        File playing = online(1, 100, 1000);
        File spare = online(2, 50, 2000);
        File aerial = film(50, 3000);
        try (WallpaperVideoCache.Pin pin = new WallpaperVideoCache.Pin()) {
            pin.hold(app, id(1));
            // After accounting for the proposed transfer and film, only 49 bytes remain.
            assertFalse(WallpaperVideoCache.makeRoom(app, new AerialCache(app),
                    new File[]{aerial}, 49, 1, true));
            assertTrue(playing.exists());
            assertTrue(spare.exists());
            assertTrue(aerial.exists());
        }
    }

    @Test public void maintenanceReapsAbandonedStagesOnly() throws Exception {
        File folder = UserWallpaper.video(app, id(1)).getParentFile();
        File old = seed(new File(folder, "wallpaper-1234.tmp"), 20, 1000);
        File recent = seed(new File(folder, "wallpaper-9999.tmp"), 20, System.currentTimeMillis());
        File unknown = seed(new File(folder, "notes.tmp"), 20, 1000);
        File custom = seed(UserWallpaper.video(app, id(1)), 40, 1000);
        new AerialCache(app, 1).trim();
        assertFalse(old.exists());
        assertTrue(recent.exists());
        assertTrue(unknown.exists());
        assertTrue(custom.exists());
    }

    /** Android updates the in-memory map before reporting a failed disk write. */
    private Context failingCommit(String preference) {
        return new ContextWrapper(app) {
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                SharedPreferences real = super.getSharedPreferences(name, mode);
                if (!name.equals(preference)) return real;
                return (SharedPreferences) Proxy.newProxyInstance(getClassLoader(),
                        new Class<?>[]{SharedPreferences.class}, (proxy, method, args) -> {
                            if (!"edit".equals(method.getName())) return method.invoke(real, args);
                            SharedPreferences.Editor editor = real.edit();
                            return Proxy.newProxyInstance(getClassLoader(), new Class<?>[]{SharedPreferences.Editor.class},
                                    (wrapper, call, values) -> {
                                        Object value = call.invoke(editor, values);
                                        if ("commit".equals(call.getName())) return false;
                                        return value == editor ? wrapper : value;
                                    });
                        });
            }
        };
    }

    @Test public void failedPersistenceRollsBackOnlyTheFreshImportAndPreservesPreviousMapping() throws Exception {
        File old = online(1, 30, 1000);
        File custom = seed(UserWallpaper.video(app, id(2)), 30, 1000);
        for (String store : new String[]{"wallpaper_downloads_imported", "wallpaper_downloads"}) {
            try (WallpaperVideoCache.Pin pin = new WallpaperVideoCache.Pin()) {
                IOException failure = assertThrows(IOException.class, () -> WallpaperDownloads.importOnline(
                        failingCommit(store), new ByteArrayInputStream(new byte[]{1, 2, 3}), true,
                        "item1", "replacement.mp4", pin));
                assertEquals("Cannot persist wallpaper download", failure.getMessage());
            }
            assertEquals(id(1), WallpaperDownloads.local(app, "item1", "1.mp4"));
            assertEquals(java.util.Collections.singleton(id(1)), WallpaperDownloads.onlineIds(app));
            assertEquals(2, UserWallpaper.ids(app).size());
            assertTrue(old.isFile());
            assertTrue(custom.isFile());
        }
    }
}
