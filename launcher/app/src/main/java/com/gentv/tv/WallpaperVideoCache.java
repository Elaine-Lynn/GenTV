package com.gentv.tv;

import android.content.Context;
import android.util.Log;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Shared byte budget for aerial films and gallery videos. Only recorded online imports are disposable. */
final class WallpaperVideoCache {
    private static final Executor CLEANUP = Executors.newSingleThreadExecutor(
            PageWorker.daemonThreads("gentv-video-cache"));
    private static final AtomicBoolean QUEUED = new AtomicBoolean();
    private static final Set<Pin> PINS = new HashSet<>();

    private WallpaperVideoCache() { }

    /** A player can outlive a change of selection. A gallery download can wait for UI confirmation.
     * Each owner keeps a separate pin, including during cancellation or a crossfade. */
    static final class Pin implements Closeable {
        private Context app;
        private String id;
        private boolean closed;

        String cached(Context context, String itemId, String path) {
            synchronized (WallpaperShuffle.class) {
                String local = WallpaperDownloads.local(context, itemId, path);
                hold(context, local);
                return local;
            }
        }

        void hold(Context context, String localId) {
            if (!UserWallpaper.isVideo(localId) && !UserWallpaper.isImage(localId)) return;
            synchronized (WallpaperShuffle.class) {
                if (closed) return;
                app = context.getApplicationContext();
                id = localId;
                PINS.add(this);
            }
        }

        @Override public void close() {
            synchronized (WallpaperShuffle.class) {
                closed = true;
                if (PINS.remove(this) && UserWallpaper.isVideo(id)) schedule(app);
            }
        }
    }

    /** Never make the main thread wait for the aerial transfer lock. */
    static void schedule(Context context) {
        if (!QUEUED.compareAndSet(false, true)) return;
        Context app = context.getApplicationContext();
        CLEANUP.execute(() -> {
            QUEUED.set(false);
            try { new AerialCache(app).trim(); }
            catch (IOException | RuntimeException error) {
                Log.w("GenTV.Wallpaper", "Cannot trim online videos", error);
            }
        });
    }

    /** Caller holds the shuffle lock across the protection check and deletion. */
    static Set<String> protectedIds(Context app) {
        Set<String> ids = WallpaperShuffle.requiredIds(app);
        ids.add(BundledWallpapers.selected(app));
        for (Pin pin : PINS) ids.add(pin.id);
        return ids;
    }

    private static final class Entry {
        final String id; // null for an aerial film
        final File file;
        final long bytes, lastUsed;

        Entry(String id, File file, long bytes, long lastUsed) {
            this.id = id;
            this.file = file;
            this.bytes = bytes;
            this.lastUsed = lastUsed;
        }
    }

    /** Worker only, under AerialCache's transfer lock. Remaining space already accounts for all
     * aerial bytes, including .part, validator metadata and the proposed transfer. */
    static boolean makeRoom(Context app, AerialCache aerial, File[] films, long remaining,
                            int slotsToFree, boolean reserving) throws IOException {
        List<Entry> entries = new ArrayList<>();
        if (app != null) {
            for (String id : WallpaperDownloads.onlineIds(app)) {
                // A missing provenance record, the original user file and every other path stay untouched.
                if (!UserWallpaper.isVideo(id) || UserWallpaper.VIDEO_ID.equals(id)) continue;
                File video = UserWallpaper.video(app, id);
                File preview = UserWallpaper.videoPreview(app, id);
                long bytes = video.length() + preview.length();
                if (bytes == 0) continue;
                remaining -= bytes;
                entries.add(new Entry(id, video, bytes, WallpaperDownloads.lastUsed(app, id, video.lastModified())));
            }
        }
        if (remaining >= 0 && slotsToFree == 0) return true;
        for (File film : films) entries.add(new Entry(null, film, film.length(), film.lastModified()));
        entries.sort(Comparator.comparingLong((Entry entry) -> entry.lastUsed)
                .thenComparing(entry -> entry.file.getName()));
        Set<String> removed = new HashSet<>();
        // The transfer lock is already held. Freeze selection and player pins for the short
        // plan/delete phase, never for network I/O or preference writes.
        synchronized (WallpaperShuffle.class) {
            Set<String> protectedIds = app == null ? new HashSet<>() : protectedIds(app);
            synchronized (AerialCache.PLAYER_LOCK) {
                entries.removeIf(entry -> entry.id == null ? AerialCache.pinned(entry.file)
                        : protectedIds.contains(entry.id));
                if (reserving) {
                    long available = remaining;
                    int reclaimableSlots = 0;
                    for (Entry entry : entries) {
                        available += entry.bytes;
                        if (entry.id == null) reclaimableSlots++;
                    }
                    if (available < 0 || reclaimableSlots < slotsToFree) return false;
                }
                // A gallery eviction cannot free a film slot. Count those mandatory victims
                // against the byte shortage before considering the shared LRU order.
                for (Entry entry : entries) {
                    if (slotsToFree == 0) break;
                    if (entry.id == null && aerial.remove(entry.file)) {
                        slotsToFree--;
                        remaining += entry.bytes;
                    }
                }
                for (Entry entry : entries) {
                    if (remaining >= 0) break;
                    if (entry.id == null) {
                        if (entry.file.exists() && aerial.remove(entry.file)) remaining += entry.bytes;
                    } else if (UserWallpaper.delete(app, entry.id)) {
                        remaining += entry.bytes;
                        removed.add(entry.id);
                    }
                }
            }
        }
        if (!removed.isEmpty()) WallpaperDownloads.forget(app, removed);
        // No victim is safer than unlinking a playing, queued or newly selected video.
        return remaining >= 0 && slotsToFree == 0;
    }
}
