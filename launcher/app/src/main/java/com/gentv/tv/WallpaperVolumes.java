package com.gentv.tv;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;

/** Volume identity and path matching shared by discovery, navigation and media broadcasts. */
final class WallpaperVolumes {
    static final String PRIMARY = "external_primary";

    record Volume(String id, String label, boolean primary, String mediaName, List<String> paths, String uuid) {
        Volume(String id, String label, boolean primary, String mediaName, List<String> paths) {
            this(id, label, primary, mediaName, paths, pathId(id));
        }

        boolean matches(String path) { return paths.contains(path); }
    }

    record MountEvent(String path, boolean mounted) { }

    private WallpaperVolumes() { }

    static boolean mounted(String state) {
        return "mounted".equals(state) || "mounted_ro".equals(state);
    }

    static String pathId(String path) {
        String name = new File(path).getName();
        if (name.matches("(?i)[a-f0-9]{4}-[a-f0-9]{4}|[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")) {
            return name.toLowerCase(Locale.ROOT);
        }
        return null;
    }

    static boolean oemDisk(String name) {
        return name.matches("(?i)sd[a-z]{1,2}[0-9]*|usb[\\w.-]*|udisk[\\w.-]*");
    }

    static boolean oemPartition(String disk, String name) {
        return disk.matches("(?i)sd[a-z]{1,2}") && name.matches("(?i)" + disk + "[0-9]+")
                || name.matches("(?i)sd[a-z]{1,2}[0-9]+|(?:usb|udisk)[0-9]+") || pathId(name) != null;
    }

    static List<File> oemMounts(File mounts, Runnable check) {
        List<File> result = new ArrayList<>();
        for (File disk : directories(mounts, check, file -> oemDisk(file.getName()))) {
            List<File> partitions = directories(disk, check, file -> oemPartition(disk.getName(), file.getName()));
            if (partitions.isEmpty()) result.add(disk);
            else result.addAll(partitions);
        }
        result.addAll(directories(new File(mounts, "media_rw"), check));
        return result;
    }

    static List<File> directories(File parent, Runnable check) {
        return directories(parent, check, file -> true);
    }

    private static List<File> directories(File parent, Runnable check, Predicate<File> candidate) {
        try {
            // Keep children the directory listing exposed even if the app cannot stat them.
            File[] children = parent.listFiles(file -> {
                check.run();
                return candidate.test(file) && (file.isDirectory() || !file.exists());
            });
            if (children != null) return Arrays.asList(children);
        } catch (SecurityException unavailable) { }
        return Collections.emptyList();
    }

    static List<String> aliases(File file) {
        String absolute = file.getAbsolutePath();
        String canonical = canonical(file);
        return absolute.equals(canonical) ? Collections.singletonList(absolute) : Arrays.asList(absolute, canonical);
    }

    static String canonical(File file) {
        try { return file.getCanonicalPath(); }
        catch (IOException | SecurityException unavailable) { return file.getAbsolutePath(); }
    }

    static boolean contains(String root, String path) {
        return path != null && (root.equals(path) || path.startsWith(root.endsWith("/") ? root : root + "/"));
    }

    static File checkedChild(File canonicalRoot, File child) throws IOException {
        File canonicalChild = child.getCanonicalFile();
        if (canonicalRoot.equals(canonicalChild) || !contains(canonicalRoot.getPath(), canonicalChild.getPath()))
            throw new IOException("Selected path is outside the storage volume");
        return canonicalChild;
    }

    static boolean same(Volume first, Volume second) {
        if (first.uuid() != null && second.uuid() != null) return first.uuid().equalsIgnoreCase(second.uuid());
        return first.id().equals(second.id()) || first.mediaName() != null
                && first.mediaName().equalsIgnoreCase(second.mediaName()) || sharesPath(first, second);
    }

    static boolean replaced(Volume previous, List<Volume> observed) {
        for (Volume volume : observed) {
            if (previous.uuid() != null && volume.uuid() != null && !same(previous, volume)
                    && sharesPath(previous, volume)) return true;
        }
        return false;
    }

    static MountEvent latestEvent(Volume volume, List<MountEvent> events) {
        if (volume.primary()) return null;
        for (int index = events.size() - 1; index >= 0; index--) {
            MountEvent event = events.get(index);
            for (String alias : aliases(new File(event.path()))) {
                String uuid = pathId(alias);
                if (volume.uuid() != null && uuid != null && !volume.uuid().equalsIgnoreCase(uuid)) continue;
                if (volume.matches(alias) || volume.id().equals(uuid) || uuid != null && uuid.equalsIgnoreCase(volume.uuid())) return event;
            }
        }
        return null;
    }

    private static boolean sharesPath(Volume first, Volume second) {
        for (String path : first.paths()) {
            if (second.paths().contains(path)) return true;
        }
        return false;
    }

    static void add(List<Volume> volumes, Volume candidate) {
        // An alias can connect two previously disjoint candidates. Fold both into the same volume.
        for (int index = volumes.size() - 1; index >= 0; index--) {
            Volume known = volumes.get(index);
            if (same(known, candidate)) {
                boolean primary = known.primary() || candidate.primary();
                Set<String> paths = new LinkedHashSet<>(known.paths());
                paths.addAll(candidate.paths());
                List<String> ordered = new ArrayList<>(paths);
                ordered.sort((left, right) -> Integer.compare(pathPriority(left), pathPriority(right)));
                boolean preferCandidate = known.uuid() == null && candidate.uuid() != null
                        || known.mediaName() == null && candidate.mediaName() != null;
                String id = preferCandidate ? candidate.id() : known.id();
                candidate = new Volume(primary ? PRIMARY : id,
                        known.label() == null ? candidate.label() : known.label(), primary,
                        primary ? PRIMARY : known.mediaName() == null ? candidate.mediaName() : known.mediaName(),
                        ordered, known.uuid() == null ? candidate.uuid() : known.uuid());
                volumes.remove(index);
                index = volumes.size();
            }
        }
        volumes.add(candidate);
    }

    private static int pathPriority(String path) {
        if (path.startsWith("/storage/")) return 0;
        return path.startsWith("/mnt/media_rw/") ? 2 : 1;
    }

    static String indexedName(Volume volume, Set<String> names) {
        for (String name : names) {
            if (!"external".equalsIgnoreCase(name) && (name.equalsIgnoreCase(volume.mediaName())
                    || !volume.primary() && (name.equalsIgnoreCase(volume.uuid()) || name.equalsIgnoreCase(volume.id())))) return name;
        }
        return null;
    }

    static String mountPoint(String mountInfoLine) {
        String[] fields = mountInfoLine.split(" ", 6);
        if (fields.length < 6) return null;
        return fields[4].replace("\\040", " ").replace("\\011", "\t").replace("\\012", "\n").replace("\\134", "\\");
    }
}
