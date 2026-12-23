package com.gentv.tv;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Environment;
import android.os.OperationCanceledException;
import android.os.SystemClock;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.MediaStore;

import androidx.annotation.RequiresApi;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/** Blocking storage work for the local wallpaper picker. Call only on its worker. */
final class WallpaperStorage {
    private static final int MEDIA_PAGE_SIZE = 256;

    private static final int MEDIA_MAX_PAGES = 64;
    private static final long MEDIA_BUDGET_MS = 2_500;

    enum State { READY, NO_USB, EMPTY, DENIED, RESTRICTED, VOLUME_FAILED, INDEX_TIMEOUT, INDEX_LIMIT, INDEX_REPEATED, INDEX_FAILED }
    enum Kind { VOLUME, FOLDER, IMAGE, VIDEO }

    record Access(boolean images, boolean videos, boolean selected) {
        boolean canReadImages() { return images || selected; }
        boolean canReadVideos() { return videos || selected; }
        boolean needsPermission() { return !images || !videos; }
        boolean denied() { return !images && !videos && !selected; }
    }

    record Entry(String key, String label, Kind kind, WallpaperVolumes.Volume volume, File file, Uri uri, File root) {
        Entry(String key, String label, Kind kind, WallpaperVolumes.Volume volume, File file, Uri uri) {
            this(key, label, kind, volume, file, uri, null);
        }

        boolean directory() { return kind == Kind.VOLUME || kind == Kind.FOLDER; }
    }

    record Stamp(Set<String> systemIds, Set<String> indexedNames, Set<String> mountPaths) { }
    record Result(WallpaperVolumes.Volume volume, List<Entry> entries, State status, boolean removed, Stamp stamp) { }
    private static final class Direct {
        final Map<String, Entry> entries = new LinkedHashMap<>();
        boolean listed;
        boolean blocked;

        boolean readable() { return listed && !blocked; }
    }

    private record Mounts(StorageManager manager, List<WallpaperVolumes.Volume> system,
                          Map<StorageVolume, String> reported, Set<String> unmounted,
                          Set<String> kernelPaths, boolean enumerationFailed) {
        Stamp stamp(Set<String> names) {
            Set<String> ids = new HashSet<>();
            for (WallpaperVolumes.Volume disk : system) ids.add(disk.id() + disk.paths());
            return new Stamp(ids, names, kernelPaths);
        }
    }

    private final Context context;

    WallpaperStorage(Context context) { this.context = context; }

    Result scan(WallpaperVolumes.Volume previous, String folder, Access access,
                List<WallpaperVolumes.MountEvent> events, CancellationSignal signal, Consumer<Result> stage) {
        Mounts mounts = inspectMounts(signal);
        List<WallpaperVolumes.Volume> candidates = discover(mounts, events, signal);
        List<WallpaperVolumes.Volume> volumes = visible(candidates, mounts, events, Collections.emptySet(), signal);
        WallpaperVolumes.Volume physical = selectVolume(previous, volumes, mounts, events, Collections.emptySet());
        Direct direct = null;
        if (physical != null) {
            direct = browseDirect(physical, folder, signal, entries ->
                    stage.accept(directoryResult(physical, entries, State.READY, null)));
            if (!direct.entries.isEmpty()) stage.accept(directoryResult(physical, direct.entries, State.READY, null));
        } else if (previous == null && volumes.stream().anyMatch(disk -> !disk.primary())) {
            stage.accept(volumeResult(volumes, false, null));
        }

        check(signal);
        Set<String> names;
        State indexStatus = null;
        try { names = indexedVolumes(); }
        catch (OperationCanceledException canceled) { throw canceled; }
        catch (RuntimeException unavailable) {
            names = Collections.emptySet();
            indexStatus = State.INDEX_FAILED;
        }
        check(signal);
        volumes = visible(candidates, mounts, events, names, signal);
        Stamp stamp = mounts.stamp(names);
        WallpaperVolumes.Volume current = selectVolume(previous, volumes, mounts, events, names);
        if (current == null) {
            WallpaperVolumes.MountEvent event = previous == null ? null : WallpaperVolumes.latestEvent(previous, events);
            Result roots = volumeResult(volumes, event != null && !event.mounted(), stamp);
            State status = indexStatus != null ? indexStatus
                    : mounts.enumerationFailed() ? State.VOLUME_FAILED : roots.status();
            return new Result(null, roots.entries(), status, roots.removed(), stamp);
        }
        if (direct == null || !current.paths().equals(physical.paths())) {
            direct = browseDirect(current, folder, signal, entries ->
                    stage.accept(directoryResult(current, entries, State.READY, null)));
            if (!direct.entries.isEmpty()) stage.accept(directoryResult(current, direct.entries, State.READY, null));
        }

        String name = WallpaperVolumes.indexedName(current, names);
        if (Build.VERSION.SDK_INT >= 29 && name != null && !access.denied()) {
            indexStatus = supplement(direct.entries, name, folder, access, signal,
                    entries -> stage.accept(directoryResult(current, entries, State.READY, null)));
        }
        check(signal);
        State status = indexStatus != null && !access.denied() ? indexStatus
                : direct.entries.isEmpty() ? emptyState(direct.readable(), access) : State.READY;
        return directoryResult(current, direct.entries, status, stamp);
    }

    private static Result directoryResult(WallpaperVolumes.Volume volume, Map<String, Entry> entries, State status, Stamp stamp) {
        return new Result(volume, sorted(new ArrayList<>(entries.values())), status, false, stamp);
    }

    private static WallpaperVolumes.Volume selectVolume(WallpaperVolumes.Volume previous,
            List<WallpaperVolumes.Volume> volumes, Mounts mounts, List<WallpaperVolumes.MountEvent> events, Set<String> names) {
        List<WallpaperVolumes.Volume> confirmed = new ArrayList<>(mounts.system());
        for (WallpaperVolumes.Volume disk : volumes) {
            if (disk.primary() || WallpaperVolumes.indexedName(disk, names) != null) confirmed.add(disk);
        }
        return currentVolume(previous, volumes, confirmed, disk -> pathPresent(disk, mounts.kernelPaths(), events));
    }

    private static Result volumeResult(List<WallpaperVolumes.Volume> volumes, boolean removed, Stamp stamp) {
        List<Entry> entries = new ArrayList<>();
        boolean external = false;
        for (WallpaperVolumes.Volume disk : volumes) {
            external |= !disk.primary();
            entries.add(new Entry(disk.id(), disk.label(), Kind.VOLUME, disk, null, null));
        }
        entries.sort((left, right) -> left.volume().primary() == right.volume().primary()
                ? left.key().compareTo(right.key()) : left.volume().primary() ? -1 : 1);
        return new Result(null, entries, external ? State.READY : State.NO_USB,
                removed, stamp);
    }

    static WallpaperVolumes.Volume currentVolume(WallpaperVolumes.Volume previous,
            List<WallpaperVolumes.Volume> visible, List<WallpaperVolumes.Volume> confirmed,
            Predicate<WallpaperVolumes.Volume> pathPresent) {
        if (previous == null) return null;
        // A lingering index for the old disk does not own a mount point claimed by a different UUID.
        if (WallpaperVolumes.replaced(previous, visible) || WallpaperVolumes.replaced(previous, confirmed)) return null;
        for (WallpaperVolumes.Volume disk : confirmed) {
            if (WallpaperVolumes.same(previous, disk)) return diskWithVisiblePaths(disk, visible);
        }
        for (WallpaperVolumes.Volume disk : visible) {
            if (WallpaperVolumes.same(previous, disk) && pathPresent.test(disk)) return disk;
        }
        // A single enumeration failure is tolerable only if another source still sees this mount.
        return pathPresent.test(previous) ? previous : null;
    }

    private static WallpaperVolumes.Volume diskWithVisiblePaths(WallpaperVolumes.Volume disk,
            List<WallpaperVolumes.Volume> visible) {
        for (WallpaperVolumes.Volume candidate : visible) {
            if (candidate.id().equals(disk.id()) && WallpaperVolumes.same(disk, candidate)) return candidate;
        }
        for (WallpaperVolumes.Volume candidate : visible) {
            if (WallpaperVolumes.same(disk, candidate)) return candidate;
        }
        return disk;
    }

    boolean mountsChanged(Stamp baseline, WallpaperVolumes.Volume current,
                          List<WallpaperVolumes.MountEvent> events, CancellationSignal signal) {
        Mounts mounts = inspectMounts(signal);
        check(signal);
        Set<String> names = indexedVolumes();
        check(signal);
        if (!mounts.stamp(names).equals(baseline)) return true;
        return current != null && !current.primary() && WallpaperVolumes.indexedName(current, names) == null
                && currentVolume(current, mounts.system(), mounts.system(),
                disk -> pathPresent(disk, mounts.kernelPaths(), events)) == null;
    }

    private Mounts inspectMounts(CancellationSignal signal) {
        check(signal);
        StorageManager manager = (StorageManager) context.getSystemService(Context.STORAGE_SERVICE);
        List<WallpaperVolumes.Volume> system = new ArrayList<>();
        Map<StorageVolume, String> reported = new HashMap<>();
        Set<String> unmounted = new HashSet<>();
        boolean failed = Build.VERSION.SDK_INT >= 24 && manager != null
                && !readSystemVolumes(manager, system, reported, unmounted, signal);
        check(signal);
        return new Mounts(manager, system, reported, unmounted, mountPaths(signal), failed);
    }

    private static Set<String> mountPaths(CancellationSignal signal) {
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/self/mountinfo"))) {
            return readMountPaths(reader, () -> check(signal));
        } catch (IOException | SecurityException unavailable) {
            // Older firmware may hide mountinfo. The platform and visible mount paths still contribute.
            return null;
        }
    }

    static Set<String> readMountPaths(BufferedReader reader, Runnable check) throws IOException {
        Set<String> paths = new HashSet<>();
        for (String line; (line = reader.readLine()) != null; ) {
            check.run();
            String path = WallpaperVolumes.mountPoint(line);
            if (path != null) paths.add(path);
        }
        return paths;
    }

    static boolean kernelMountPresent(WallpaperVolumes.Volume disk, Set<String> kernelPaths) {
        if (kernelPaths == null) return false;
        for (String path : disk.paths()) if (kernelPaths.contains(path)) return true;
        if (disk.uuid() != null) for (String mounted : kernelPaths) {
            if (disk.uuid().equalsIgnoreCase(WallpaperVolumes.pathId(mounted))) return true;
        }
        return false;
    }

    private static boolean pathPresent(WallpaperVolumes.Volume disk, Set<String> kernelPaths,
                                       List<WallpaperVolumes.MountEvent> events) {
        if (disk.primary() || kernelMountPresent(disk, kernelPaths)) return true;
        WallpaperVolumes.MountEvent event = WallpaperVolumes.latestEvent(disk, events);
        for (String path : disk.paths()) {
            File root = new File(path);
            try {
                if (Build.VERSION.SDK_INT >= 21 && WallpaperVolumes.mounted(Environment.getExternalStorageState(root))) {
                    return true;
                }
            } catch (RuntimeException unavailable) { }
            // On legacy OEMs without mount information, the exposed directory is the remaining signal.
            if (kernelPaths == null && (event == null || event.mounted()) && root.isDirectory()) return true;
        }
        return false;
    }

    private List<WallpaperVolumes.Volume> discover(Mounts mounts, List<WallpaperVolumes.MountEvent> events,
                                                   CancellationSignal signal) {
        List<WallpaperVolumes.Volume> volumes = new ArrayList<>(mounts.system());
        add(volumes, WallpaperVolumes.PRIMARY, null, true, WallpaperVolumes.PRIMARY,
                Environment.getExternalStorageDirectory(), null);
        List<File> candidates = new ArrayList<>();
        try {
            File[] appDirs = Build.VERSION.SDK_INT >= 19
                    ? context.getExternalFilesDirs(null) : new File[]{context.getExternalFilesDir(null)};
            if (appDirs != null) for (File dir : appDirs) {
                if (dir == null) continue;
                String path = dir.getAbsolutePath();
                int boundary = path.indexOf("/Android/data/");
                if (boundary > 0) candidates.add(new File(path.substring(0, boundary)));
            }
        } catch (RuntimeException unavailable) {
            // App-specific directories are only one source of mount points.
        }
        check(signal);
        for (File candidate : WallpaperVolumes.directories(new File("/storage"), () -> check(signal))) {
            String name = candidate.getName();
            if (!"emulated".equals(name) && !"self".equals(name)) candidates.add(candidate);
        }
        candidates.addAll(WallpaperVolumes.oemMounts(new File("/mnt"), () -> check(signal)));
        if (mounts.kernelPaths() != null) for (String path : mounts.kernelPaths()) {
            // Some OEMs mount the disk itself and expose partition-like names as ordinary child folders.
            File root = new File(path);
            if ("/mnt".equals(root.getParent()) && WallpaperVolumes.oemDisk(root.getName())) candidates.add(root);
        }
        for (WallpaperVolumes.MountEvent event : events) {
            if (event.mounted()) candidates.add(new File(event.path()));
        }

        for (File candidate : candidates) {
            check(signal);
            String canonical = WallpaperVolumes.canonical(candidate);
            String uuid = WallpaperVolumes.pathId(candidate.getPath());
            if (uuid == null) uuid = WallpaperVolumes.pathId(canonical);
            String id = uuid;
            if (id == null && Build.VERSION.SDK_INT >= 24 && mounts.manager() != null && !mounts.reported().isEmpty()) {
                try {
                    StorageVolume reported = mounts.manager().getStorageVolume(candidate);
                    if (mounts.reported().containsKey(reported)) {
                        if (!WallpaperVolumes.mounted(reported.getState())) continue;
                        id = mounts.reported().get(reported);
                    }
                }
                catch (RuntimeException unavailable) { }
            }
            if (id != null && mounts.unmounted().contains(id)) continue;
            add(volumes, id == null ? canonical : id, null, false, uuid, candidate, uuid);
        }
        return volumes;
    }

    private static List<WallpaperVolumes.Volume> visible(List<WallpaperVolumes.Volume> candidates, Mounts mounts,
            List<WallpaperVolumes.MountEvent> events, Set<String> names, CancellationSignal signal) {
        List<WallpaperVolumes.Volume> volumes = new ArrayList<>(candidates);
        for (String name : names) {
            check(signal);
            if ("external".equals(name) || mounts.unmounted().contains(name.toLowerCase(Locale.ROOT))) continue;
            add(volumes, name.toLowerCase(Locale.ROOT), null, WallpaperVolumes.PRIMARY.equals(name), name, null,
                    WallpaperVolumes.pathId(name));
        }
        volumes.removeIf(disk -> {
            check(signal);
            if (disk.primary() || WallpaperVolumes.indexedName(disk, names) != null) return false;
            for (WallpaperVolumes.Volume reported : mounts.system()) {
                if (WallpaperVolumes.same(disk, reported)) return false;
            }
            return !pathPresent(disk, mounts.kernelPaths(), events);
        });
        return volumes;
    }

    @RequiresApi(24)
    private boolean readSystemVolumes(StorageManager manager, List<WallpaperVolumes.Volume> volumes,
                                      Map<StorageVolume, String> reported, Set<String> unmounted, CancellationSignal signal) {
        try {
            for (StorageVolume volume : manager.getStorageVolumes()) {
                check(signal);
                String uuid = volume.getUuid();
                if (uuid != null && uuid.isEmpty()) uuid = null;
                File directory = Build.VERSION.SDK_INT >= 30 ? volume.getDirectory() : null;
                String id = systemVolumeId(volume.isPrimary(), uuid, directory);
                reported.put(volume, id);
                // Older framework volumes without UUIDs get their identity from a discovered mount path.
                if (id == null) continue;
                if (WallpaperVolumes.mounted(volume.getState())) {
                    String media = Build.VERSION.SDK_INT >= 30 ? volume.getMediaStoreVolumeName() : uuid;
                    add(volumes, id, volume.getDescription(context), volume.isPrimary(), media, directory, uuid);
                } else if (!volume.isPrimary()) {
                    unmounted.add(id);
                }
            }
            return true;
        } catch (OperationCanceledException canceled) {
            throw canceled;
        } catch (RuntimeException unavailable) {
            // Some vendor storage services fail to enumerate volumes. Keep filesystem discovery usable.
            return false;
        }
    }

    static String systemVolumeId(boolean primary, String uuid, File directory) {
        if (primary) return WallpaperVolumes.PRIMARY;
        if (uuid != null && !uuid.isEmpty()) return uuid.toLowerCase(Locale.ROOT);
        return directory == null ? null : WallpaperVolumes.canonical(directory);
    }

    private static void add(List<WallpaperVolumes.Volume> volumes, String id, String label,
                            boolean primary, String media, File directory, String uuid) {
        List<String> paths = directory == null ? Collections.emptyList() : WallpaperVolumes.aliases(directory);
        WallpaperVolumes.add(volumes, new WallpaperVolumes.Volume(id, label, primary, media, paths, uuid));
    }

    private Set<String> indexedVolumes() {
        return Build.VERSION.SDK_INT >= 29 ? MediaStore.getExternalVolumeNames(context) : Collections.emptySet();
    }

    private static void check(CancellationSignal signal) {
        if (Thread.currentThread().isInterrupted()) throw new OperationCanceledException();
        signal.throwIfCanceled();
    }

    private Direct browseDirect(WallpaperVolumes.Volume volume, String folder, CancellationSignal signal,
                                Consumer<Map<String, Entry>> stage) {
        Direct direct = new Direct();
        for (String root : volume.paths()) {
            check(signal);
            File directory = folder.isEmpty() ? new File(root) : new File(root, folder);
            try {
                File canonicalRoot = new File(root).getCanonicalFile();
                if (!WallpaperVolumes.contains(canonicalRoot.getPath(), directory.getCanonicalPath())
                        || !directory.canRead()) continue;
                Consumer<File> add = child -> addDirect(direct, canonicalRoot, child, folder, signal, stage);
                if (Build.VERSION.SDK_INT >= 26) {
                    direct.listed |= streamChildren(directory, add);
                } else {
                    File[] children = directory.listFiles();
                    if (children == null) continue;
                    direct.listed = true;
                    for (File child : children) add.accept(child);
                }
                // Other aliases expose the same files. MediaStore can fill gaps in this view.
                if (!direct.entries.isEmpty()) break;
            } catch (IOException | SecurityException unavailable) {
                direct.blocked = true;
            }
        }
        return direct;
    }

    private static void addDirect(Direct direct, File root, File child, String folder, CancellationSignal signal,
                                  Consumer<Map<String, Entry>> stage) {
        check(signal);
        if (child.getName().startsWith(".")) return;
        try {
            File safe = WallpaperVolumes.checkedChild(root, child);
            String mime = UserWallpaper.fileMime(child.getName());
            Kind kind = safe.isDirectory() ? Kind.FOLDER : mime == null || !safe.isFile() ? null
                    : mime.startsWith("video/") ? Kind.VIDEO : Kind.IMAGE;
            if (kind == null) return;
            if (!safe.canRead()) {
                direct.blocked = true;
                return;
            }
            String key = childKey(folder, child.getName());
            if (direct.entries.putIfAbsent(key, new Entry(key, child.getName(), kind, null, child, null, root)) == null
                    && (direct.entries.size() == 1 || direct.entries.size() == 32)) stage.accept(direct.entries);
        } catch (IOException | SecurityException unavailable) {
            direct.blocked = true;
        }
    }

    @RequiresApi(26)
    private static boolean streamChildren(File directory, Consumer<File> add) {
        try (DirectoryStream<Path> children = Files.newDirectoryStream(directory.toPath())) {
            for (Path child : children) add.accept(child.toFile());
            return true;
        } catch (IOException | DirectoryIteratorException unavailable) {
            return false;
        }
    }

    static State emptyState(boolean readable, Access access) {
        if (access.denied()) return State.DENIED;
        return readable ? State.EMPTY : State.RESTRICTED;
    }

    static String childKey(String folder, String name) {
        return folder.isEmpty() ? name : folder + "/" + name;
    }

    static String mediaPrefix(String folder) {
        return folder.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "/%";
    }

    static boolean mergeIndexed(Map<String, Entry> entries, String folder, String relativePath,
                             String title, String mime, Kind kind, Uri uri) {
        if (title == null || title.isEmpty() || title.startsWith(".") || title.contains("/")
                || !UserWallpaper.supportsMedia(title, mime)) return false;
        String parent = relativePath == null || "/".equals(relativePath) ? "" : relativePath;
        String prefix = folder.isEmpty() ? "" : folder + "/";
        if (!parent.startsWith(prefix) || !parent.isEmpty() && !parent.endsWith("/")) return false;

        String rest = parent.substring(prefix.length());
        if (!rest.isEmpty()) {
            if (rest.startsWith("/") || rest.startsWith(".") || rest.contains("//") || rest.contains("/.")) return false;
            String child = rest.substring(0, rest.indexOf('/'));
            String key = childKey(folder, child);
            return entries.putIfAbsent(key, new Entry(key, child, Kind.FOLDER, null, null, null)) == null;
        } else {
            String key = childKey(folder, title);
            Entry existing = entries.get(key);
            if (existing == null) {
                entries.put(key, new Entry(key, title, kind, null, null, uri));
                return true;
            } else if (existing.file() != null && !existing.directory() && existing.uri() == null && uri != null) {
                entries.put(key, new Entry(key, existing.label(), existing.kind(), existing.volume(),
                        existing.file(), uri, existing.root()));
                return true;
            }
            return false;
        }
    }

    @RequiresApi(29)
    private State supplement(Map<String, Entry> entries, String name, String folder, Access access,
                             CancellationSignal signal, Consumer<Map<String, Entry>> stage) {
        PageBudget budget = new PageBudget(MEDIA_MAX_PAGES, MEDIA_BUDGET_MS, SystemClock::elapsedRealtime);
        ReadPage images = access.canReadImages()
                ? pageReader(entries, MediaStore.Images.Media.getContentUri(name), folder, Kind.IMAGE, signal, budget, stage) : null;
        ReadPage videos = access.canReadVideos()
                ? pageReader(entries, MediaStore.Video.Media.getContentUri(name), folder, Kind.VIDEO, signal, budget, stage) : null;
        // Each permitted collection gets one page. Only continuations depend on the shared elapsed-time budget.
        return readPages(budget, videos, images);
    }

    record Page(int count, long last) { }

    static final class PageBudget {
        private int remaining;
        private final long deadline;
        private final LongSupplier now;

        PageBudget(int pages, long millis, LongSupplier now) {
            remaining = pages;
            this.now = now;
            deadline = now.getAsLong() + millis;
        }

        boolean expired() { return now.getAsLong() >= deadline; }

        boolean takePage() {
            if (remaining == 0) return false;
            remaining--;
            return true;
        }
    }

    interface ReadPage { Page read(long after, boolean first); }

    static State readPages(PageBudget budget, ReadPage... collections) {
        long[] after = new long[collections.length];
        java.util.Arrays.fill(after, -1L);
        State incomplete = null;
        boolean work;
        do {
            work = false;
            for (int i = 0; i < collections.length; i++) {
                if (collections[i] == null) continue;
                boolean first = after[i] == -1;
                if (!first && budget.expired()) return State.INDEX_TIMEOUT;
                if (!budget.takePage()) return State.INDEX_LIMIT;
                Page page = collections[i].read(after[i], first);
                if (page == null) {
                    incomplete = State.INDEX_FAILED;
                } else if (page.count() > 0 && page.last() <= after[i]) {
                    if (incomplete == null) incomplete = State.INDEX_REPEATED;
                } else if (page.count() == MEDIA_PAGE_SIZE) {
                    after[i] = page.last();
                    work = true;
                    continue;
                }
                collections[i] = null;
            }
        } while (work);
        return budget.expired() ? State.INDEX_TIMEOUT : incomplete;
    }

    @RequiresApi(29)
    private ReadPage pageReader(Map<String, Entry> entries, Uri collection, String folder, Kind kind,
                                CancellationSignal signal, PageBudget budget, Consumer<Map<String, Entry>> stage) {
        String id = MediaStore.MediaColumns._ID;
        String relative = MediaStore.MediaColumns.RELATIVE_PATH;
        String[] columns = {id, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE, relative};
        String where = id + " > ?" + (folder.isEmpty() ? "" : " AND " + relative + " LIKE ? ESCAPE '\\'");
        String legacyLimit = legacyLimitParameter(Build.VERSION.SDK_INT);
        Uri pageUri = legacyLimit == null ? collection : collection.buildUpon()
                .appendQueryParameter(legacyLimit, Integer.toString(MEDIA_PAGE_SIZE)).build();
        return (after, first) -> {
            try {
                check(signal);
                String[] args = folder.isEmpty() ? new String[]{Long.toString(after)}
                        : new String[]{Long.toString(after), mediaPrefix(folder)};
                Bundle query = new Bundle();
                query.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, where);
                query.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args);
                query.putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, id + " ASC");
                if (legacyLimit == null) {
                    query.putInt(ContentResolver.QUERY_ARG_LIMIT, MEDIA_PAGE_SIZE);
                    query.putInt(ContentResolver.QUERY_ARG_OFFSET, 0);
                }
                long last = after;
                int count = 0;
                boolean changed = false;
                try (Cursor cursor = context.getContentResolver().query(pageUri, columns, query, signal)) {
                    if (cursor == null) return null;
                    while (count < MEDIA_PAGE_SIZE && (first || !budget.expired()) && cursor.moveToNext()) {
                        check(signal);
                        long row = cursor.getLong(0);
                        count++;
                        if (row <= last) continue;
                        last = row;
                        changed |= mergeIndexed(entries, folder, cursor.getString(3), cursor.getString(1), cursor.getString(2),
                                kind, ContentUris.withAppendedId(collection, row));
                    }
                }
                if (changed) stage.accept(entries);
                return new Page(count, last);
            } catch (OperationCanceledException canceled) {
                throw canceled;
            } catch (RuntimeException unavailable) {
                return null;
            }
        };
    }

    static String legacyLimitParameter(int sdk) { return sdk == 29 ? "limit" : null; }

    private static List<Entry> sorted(List<Entry> entries) {
        Collator collator = Collator.getInstance();
        entries.sort((left, right) -> left.directory() == right.directory()
                ? collator.compare(left.label(), right.label()) : left.directory() ? -1 : 1);
        return entries;
    }
}
