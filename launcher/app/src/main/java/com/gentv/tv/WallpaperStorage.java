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
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.MediaStore;

import androidx.annotation.RequiresApi;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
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
import java.util.function.Predicate;

/** Blocking storage work for the local wallpaper picker. Call only on its worker. */
final class WallpaperStorage {
    private static final int MEDIA_PAGE_SIZE = 256;

    enum State { READY, NO_USB, EMPTY, DENIED, RESTRICTED }
    enum Kind { VOLUME, FOLDER, IMAGE, VIDEO }

    record Access(boolean images, boolean videos, boolean selected) {
        boolean canReadImages() { return images || selected; }
        boolean canReadVideos() { return videos || selected; }
        boolean needsPermission() { return !images || !videos; }
        boolean denied() { return !images && !videos && !selected; }
    }

    record Entry(String key, String label, Kind kind, WallpaperVolumes.Volume volume, File file, Uri uri) {
        boolean directory() { return kind == Kind.VOLUME || kind == Kind.FOLDER; }
    }

    record Stamp(Set<String> systemIds, Set<String> indexedNames, Set<String> mountPaths) { }
    record Result(WallpaperVolumes.Volume volume, List<Entry> entries, State status, boolean removed, Stamp stamp) { }
    private record Listing(List<Entry> entries, State state) { }

    private record Mounts(StorageManager manager, List<WallpaperVolumes.Volume> system,
                          Map<StorageVolume, String> reported, Set<String> unmounted,
                          Set<String> names, Set<String> kernelPaths) {
        Stamp stamp() {
            Set<String> ids = new HashSet<>();
            for (WallpaperVolumes.Volume disk : system) ids.add(disk.id() + disk.paths());
            return new Stamp(ids, names, kernelPaths);
        }
    }

    private final Context context;

    WallpaperStorage(Context context) { this.context = context; }

    Result scan(WallpaperVolumes.Volume previous, String folder, Access access,
                List<WallpaperVolumes.MountEvent> events, CancellationSignal signal) {
        Mounts mounts = inspectMounts(signal);
        List<WallpaperVolumes.Volume> volumes = discover(mounts, events, signal);
        List<WallpaperVolumes.Volume> confirmed = new ArrayList<>(mounts.system());
        for (WallpaperVolumes.Volume disk : volumes) {
            if (disk.primary() || WallpaperVolumes.indexedName(disk, mounts.names()) != null) confirmed.add(disk);
        }
        WallpaperVolumes.MountEvent event = previous == null ? null : WallpaperVolumes.latestEvent(previous, events);
        WallpaperVolumes.Volume current = currentVolume(previous, volumes, confirmed,
                disk -> pathPresent(disk, mounts.kernelPaths(), events));
        if (current != null) {
            Listing listing = browse(current, folder, access, mounts.names(), signal);
            return new Result(current, listing.entries(), listing.state(), false, mounts.stamp());
        }

        List<Entry> entries = new ArrayList<>();
        boolean external = false;
        for (WallpaperVolumes.Volume disk : volumes) {
            external |= !disk.primary();
            entries.add(new Entry(disk.id(), disk.label(), Kind.VOLUME, disk, null, null));
        }
        entries.sort((left, right) -> left.volume().primary() == right.volume().primary()
                ? left.key().compareTo(right.key()) : left.volume().primary() ? -1 : 1);
        return new Result(null, entries, external ? State.READY : State.NO_USB,
                event != null && !event.mounted(), mounts.stamp());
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
        if (!mounts.stamp().equals(baseline)) return true;
        return current != null && !current.primary() && WallpaperVolumes.indexedName(current, mounts.names()) == null
                && currentVolume(current, mounts.system(), mounts.system(),
                disk -> pathPresent(disk, mounts.kernelPaths(), events)) == null;
    }

    private Mounts inspectMounts(CancellationSignal signal) {
        signal.throwIfCanceled();
        StorageManager manager = (StorageManager) context.getSystemService(Context.STORAGE_SERVICE);
        List<WallpaperVolumes.Volume> system = new ArrayList<>();
        Map<StorageVolume, String> reported = new HashMap<>();
        Set<String> unmounted = new HashSet<>();
        if (Build.VERSION.SDK_INT >= 24 && manager != null) readSystemVolumes(manager, system, reported, unmounted);
        signal.throwIfCanceled();
        return new Mounts(manager, system, reported, unmounted, indexedVolumes(), mountPaths(signal));
    }

    private static Set<String> mountPaths(CancellationSignal signal) {
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/self/mountinfo"))) {
            return readMountPaths(reader, signal::throwIfCanceled);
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
        signal.throwIfCanceled();
        for (File candidate : WallpaperVolumes.directories(new File("/storage"), signal::throwIfCanceled)) {
            String name = candidate.getName();
            if (!"emulated".equals(name) && !"self".equals(name)) candidates.add(candidate);
        }
        candidates.addAll(WallpaperVolumes.oemMounts(new File("/mnt"), signal::throwIfCanceled));
        if (mounts.kernelPaths() != null) for (String path : mounts.kernelPaths()) {
            // Some OEMs mount the disk itself and expose partition-like names as ordinary child folders.
            File root = new File(path);
            if ("/mnt".equals(root.getParent()) && WallpaperVolumes.oemDisk(root.getName())) candidates.add(root);
        }
        for (WallpaperVolumes.MountEvent event : events) {
            if (event.mounted()) candidates.add(new File(event.path()));
        }

        for (File candidate : candidates) {
            signal.throwIfCanceled();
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
        for (String name : mounts.names()) {
            if ("external".equals(name) || mounts.unmounted().contains(name.toLowerCase(Locale.ROOT))) continue;
            add(volumes, name.toLowerCase(Locale.ROOT), null, WallpaperVolumes.PRIMARY.equals(name), name, null,
                    WallpaperVolumes.pathId(name));
        }
        volumes.removeIf(disk -> {
            if (disk.primary() || WallpaperVolumes.indexedName(disk, mounts.names()) != null) return false;
            for (WallpaperVolumes.Volume reported : mounts.system()) {
                if (WallpaperVolumes.same(disk, reported)) return false;
            }
            return !pathPresent(disk, mounts.kernelPaths(), events);
        });
        return volumes;
    }

    @RequiresApi(24)
    private void readSystemVolumes(StorageManager manager, List<WallpaperVolumes.Volume> volumes,
                                   Map<StorageVolume, String> reported, Set<String> unmounted) {
        try {
            for (StorageVolume volume : manager.getStorageVolumes()) {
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
        } catch (RuntimeException unavailable) {
            // Some vendor storage services fail to enumerate volumes. Keep filesystem discovery usable.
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
        if (Build.VERSION.SDK_INT >= 29) {
            try { return MediaStore.getExternalVolumeNames(context); }
            catch (RuntimeException unavailable) { }
        }
        return Collections.emptySet();
    }

    private Listing browse(WallpaperVolumes.Volume volume, String folder, Access access,
                           Set<String> names, CancellationSignal signal) {
        boolean readable = false;
        boolean blocked = false;
        Map<String, Entry> entries = new LinkedHashMap<>();
        for (String root : volume.paths()) {
            signal.throwIfCanceled();
            File directory = folder.isEmpty() ? new File(root) : new File(root, folder);
            try {
                if (!WallpaperVolumes.contains(WallpaperVolumes.canonical(new File(root)),
                        WallpaperVolumes.canonical(directory)) || !directory.canRead()) continue;
                File[] children = directory.listFiles();
                if (children == null) continue;
                readable = true;
                for (File child : children) {
                    signal.throwIfCanceled();
                    if (child.getName().startsWith(".")) continue;
                    String mime = UserWallpaper.fileMime(child.getName());
                    Kind kind = child.isDirectory() ? Kind.FOLDER : mime == null || !child.isFile() ? null
                            : mime.startsWith("video/") ? Kind.VIDEO : Kind.IMAGE;
                    if (kind == null) continue;
                    if (child.canRead()) {
                        String key = childKey(folder, child.getName());
                        entries.putIfAbsent(key, new Entry(key, child.getName(), kind, null, child, null));
                    } else blocked = true;
                }
                // Other aliases expose the same files. MediaStore can fill gaps in this view.
                if (!entries.isEmpty()) break;
            } catch (SecurityException unavailable) {
                // Direct access can disappear while the disk is mounted or being ejected.
            }
        }
        String name = WallpaperVolumes.indexedName(volume, names);
        if (Build.VERSION.SDK_INT >= 29 && name != null && !access.denied()) {
            if (access.canReadImages()) query(entries, MediaStore.Images.Media.getContentUri(name), folder, Kind.IMAGE, signal);
            if (access.canReadVideos()) query(entries, MediaStore.Video.Media.getContentUri(name), folder, Kind.VIDEO, signal);
        }
        signal.throwIfCanceled();
        if (!entries.isEmpty()) return new Listing(sorted(new ArrayList<>(entries.values())), State.READY);
        return new Listing(Collections.emptyList(), emptyState(readable && !blocked, access));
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

    static void mergeIndexed(Map<String, Entry> entries, String folder, String relativePath,
                             String title, String mime, Kind kind, Uri uri) {
        if (title == null || title.isEmpty() || title.startsWith(".") || title.contains("/")
                || !UserWallpaper.supportsMedia(title, mime)) return;
        String parent = relativePath == null || "/".equals(relativePath) ? "" : relativePath;
        String prefix = folder.isEmpty() ? "" : folder + "/";
        if (!parent.startsWith(prefix) || !parent.isEmpty() && !parent.endsWith("/")) return;

        String rest = parent.substring(prefix.length());
        if (!rest.isEmpty()) {
            if (rest.startsWith("/") || rest.startsWith(".") || rest.contains("//") || rest.contains("/.")) return;
            String child = rest.substring(0, rest.indexOf('/'));
            String key = childKey(folder, child);
            entries.putIfAbsent(key, new Entry(key, child, Kind.FOLDER, null, null, null));
        } else {
            String key = childKey(folder, title);
            Entry existing = entries.get(key);
            if (existing == null || !existing.directory() && existing.uri() == null) {
                entries.put(key, new Entry(key, title, kind, null, null, uri));
            }
        }
    }

    @RequiresApi(29)
    private void query(Map<String, Entry> entries, Uri collection, String folder, Kind kind, CancellationSignal signal) {
        String id = MediaStore.MediaColumns._ID;
        String relative = MediaStore.MediaColumns.RELATIVE_PATH;
        String[] columns = {id, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE, relative};
        String where = id + " > ?" + (folder.isEmpty() ? "" : " AND " + relative + " LIKE ? ESCAPE '\\'");
        String legacyLimit = legacyLimitParameter(Build.VERSION.SDK_INT);
        Uri pageUri = legacyLimit == null ? collection : collection.buildUpon()
                .appendQueryParameter(legacyLimit, Integer.toString(MEDIA_PAGE_SIZE)).build();
        long after = -1;
        try {
            while (true) {
                signal.throwIfCanceled();
                String[] args = folder.isEmpty() ? new String[]{Long.toString(after)}
                        : new String[]{Long.toString(after), mediaPrefix(folder)};
                Bundle query = new Bundle();
                query.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, where);
                query.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args);
                query.putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, id + " ASC");
                if (legacyLimit == null) {
                    query.putInt(ContentResolver.QUERY_ARG_LIMIT, MEDIA_PAGE_SIZE);
                    query.putInt(ContentResolver.QUERY_ARG_OFFSET, 0); // The _ID cursor supplies the position.
                }
                long last = after;
                int count = 0;
                try (Cursor cursor = context.getContentResolver().query(pageUri, columns, query, signal)) {
                    if (cursor == null) return;
                    while (count < MEDIA_PAGE_SIZE && cursor.moveToNext()) {
                        signal.throwIfCanceled();
                        long row = cursor.getLong(0);
                        count++;
                        if (row <= last) continue;
                        last = row;
                        mergeIndexed(entries, folder, cursor.getString(3), cursor.getString(1), cursor.getString(2),
                                kind, ContentUris.withAppendedId(collection, row));
                    }
                }
                if (count < MEDIA_PAGE_SIZE || last == after) return;
                after = last;
            }
        } catch (OperationCanceledException canceled) {
            throw canceled;
        } catch (RuntimeException unavailable) {
            // The provider may be absent on a TV ROM, or reject the query after an access change.
        }
    }

    static String legacyLimitParameter(int sdk) { return sdk == 29 ? "limit" : null; }

    private static List<Entry> sorted(List<Entry> entries) {
        Collator collator = Collator.getInstance();
        entries.sort((left, right) -> left.directory() == right.directory()
                ? collator.compare(left.label(), right.label()) : left.directory() ? -1 : 1);
        return entries;
    }
}
