package com.gentv.tv;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.BufferedReader;
import java.io.File;
import java.io.StringReader;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public class WallpaperStorageTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void acceptsWritableAndReadOnlyMounts() {
        assertTrue(WallpaperVolumes.mounted("mounted"));
        assertTrue(WallpaperVolumes.mounted("mounted_ro"));
        assertFalse(WallpaperVolumes.mounted("checking"));
        assertFalse(WallpaperVolumes.mounted("unmounted"));
        assertFalse(WallpaperVolumes.mounted(null));
    }

    @Test public void indexBudgetStopsAcrossCollectionsAndKeepsCompletedPages() {
        WallpaperStorage.PageBudget budget = new WallpaperStorage.PageBudget(2, 100, () -> 0);
        List<Long> loaded = new ArrayList<>();
        assertNull(WallpaperStorage.readPages(budget, (after, first) -> {
            loaded.add(1L);
            return new WallpaperStorage.Page(1, 1);
        }));
        assertEquals(WallpaperStorage.State.INDEX_LIMIT, WallpaperStorage.readPages(budget, (after, first) -> {
            loaded.add(256L);
            return new WallpaperStorage.Page(256, 256);
        }));
        assertEquals(Arrays.asList(1L, 256L), loaded);
    }

    @Test public void indexBudgetKeepsRowsReadBeforeTimeExpires() {
        long[] time = {0};
        WallpaperStorage.PageBudget budget = new WallpaperStorage.PageBudget(4, 100, () -> time[0]);
        List<Long> loaded = new ArrayList<>();
        assertEquals(WallpaperStorage.State.INDEX_TIMEOUT, WallpaperStorage.readPages(budget, (after, first) -> {
            loaded.add(after + 1);
            time[0] += 50;
            return new WallpaperStorage.Page(256, after + 256);
        }));
        assertEquals(Arrays.asList(0L, 256L), loaded);
    }

    @Test public void repeatedFullPageWithNoNewIdEndsTheQuery() {
        WallpaperStorage.PageBudget budget = new WallpaperStorage.PageBudget(4, 100, () -> 0);
        List<Long> queriedAfter = new ArrayList<>();
        assertEquals(WallpaperStorage.State.INDEX_REPEATED, WallpaperStorage.readPages(budget, (after, first) -> {
            queriedAfter.add(after);
            return new WallpaperStorage.Page(256, 256);
        }));
        assertEquals(Arrays.asList(-1L, 256L), queriedAfter);
    }

    @Test public void largeImageCollectionStillAlternatesWithTheVideoCursor() {
        WallpaperStorage.PageBudget budget = new WallpaperStorage.PageBudget(5, 100, () -> 0);
        List<String> queries = new ArrayList<>();
        WallpaperStorage.ReadPage images = (after, first) -> {
            queries.add("images:" + after);
            return new WallpaperStorage.Page(256, after + 256);
        };
        WallpaperStorage.ReadPage videos = (after, first) -> {
            queries.add("videos:" + after);
            return after == -1 ? new WallpaperStorage.Page(256, 900) : new WallpaperStorage.Page(1, 901);
        };
        assertEquals(WallpaperStorage.State.INDEX_LIMIT, WallpaperStorage.readPages(budget, videos, images));
        assertEquals(Arrays.asList("videos:-1", "images:-1", "videos:900", "images:255", "images:511"), queries);
    }

    @Test public void imageStillGetsItsFirstPageAfterVideoUsesTheSharedTimeBudget() {
        long[] time = {0};
        WallpaperStorage.PageBudget budget = new WallpaperStorage.PageBudget(64, 2_500, () -> time[0]);
        List<String> loaded = new ArrayList<>();
        WallpaperStorage.ReadPage videos = (after, first) -> {
            assertTrue(first);
            assertEquals(-1, after);
            time[0] = 2_600;
            loaded.add("video");
            return new WallpaperStorage.Page(256, 256);
        };
        WallpaperStorage.ReadPage images = (after, first) -> {
            assertTrue(first);
            assertEquals(-1, after);
            loaded.add("image");
            return new WallpaperStorage.Page(256, 256);
        };
        assertEquals(WallpaperStorage.State.INDEX_TIMEOUT, WallpaperStorage.readPages(budget, videos, images));
        assertEquals(Arrays.asList("video", "image"), loaded);
    }

    @Test public void symlinkOutsideVolumeCannotBeOpenedAndAnInsideTargetCan() throws Exception {
        File root = temporary.newFolder("usb");
        File outside = temporary.newFile("outside.jpg");
        File inside = new File(root, "inside.jpg");
        Files.write(inside.toPath(), new byte[]{1});
        File link = new File(root, "link.jpg");
        Files.createSymbolicLink(link.toPath(), outside.toPath());
        assertThrows(java.io.IOException.class, () -> UserWallpaper.openLocal(root.getCanonicalFile(), link));
        Files.delete(link.toPath());
        Files.createSymbolicLink(link.toPath(), inside.toPath());
        try (java.io.InputStream input = UserWallpaper.openLocal(root.getCanonicalFile(), link)) {
            assertEquals(1, input.read());
        }
    }

    @Test public void mediaStoreRowKeepsTheReadableFile() throws Exception {
        File file = temporary.newFile("photo.jpg");
        WallpaperStorage.Entry direct = new WallpaperStorage.Entry(file.getName(), file.getName(),
                WallpaperStorage.Kind.IMAGE, null, file, null);
        Map<String, WallpaperStorage.Entry> entries = new LinkedHashMap<>();
        entries.put(direct.key(), direct);
        WallpaperStorage.mergeIndexed(entries, "", "/", file.getName(), "image/jpeg", WallpaperStorage.Kind.IMAGE, null);
        assertSame(direct, entries.get(direct.key()));
    }

    @Test public void discoversOemDiskRootsAndPartitions() throws Exception {
        File mounts = temporary.newFolder("mnt");
        File sda1 = temporary.newFolder("mnt", "sda", "sda1");
        File sdb2 = temporary.newFolder("mnt", "sdb2");
        File usb = temporary.newFolder("mnt", "usb_disk");
        File uDisk = temporary.newFolder("mnt", "udisk1");
        File raw = temporary.newFolder("mnt", "media_rw", "1234-abcd");
        temporary.newFolder("mnt", "usb_disk", "usb-backups");
        temporary.newFolder("mnt", "system");
        temporary.newFolder("mnt", "sdcard");
        assertEquals(new HashSet<>(Arrays.asList(sda1, sdb2, usb, uDisk, raw)), new HashSet<>(WallpaperVolumes.oemMounts(mounts, () -> { })));
    }

    @Test public void mergesSymlinkAliasesByCanonicalPath() throws Exception {
        File disk = temporary.newFolder("usb0");
        File alias = new File(temporary.getRoot(), "other-path");
        Files.createSymbolicLink(alias.toPath(), disk.toPath());
        List<WallpaperVolumes.Volume> volumes = new ArrayList<>();
        WallpaperVolumes.add(volumes, new WallpaperVolumes.Volume("disk", "Drive", false, null,
                WallpaperVolumes.aliases(disk)));
        WallpaperVolumes.add(volumes, new WallpaperVolumes.Volume("alias", null, false, null,
                WallpaperVolumes.aliases(alias)));
        assertEquals(1, volumes.size());
        assertEquals("Drive", volumes.get(0).label());
        assertTrue(volumes.get(0).matches(alias.getAbsolutePath()));
    }

    @Test public void mergesPublicAndRawPathsByUuidAndPrefersPublicPath() {
        List<WallpaperVolumes.Volume> volumes = new ArrayList<>();
        String raw = "/mnt/media_rw/ABCD-4321";
        String exposed = "/storage/abcd-4321";
        WallpaperVolumes.add(volumes, volume(WallpaperVolumes.pathId(raw), raw));
        WallpaperVolumes.add(volumes, volume(WallpaperVolumes.pathId(exposed), exposed));
        assertEquals(1, volumes.size());
        assertEquals(Arrays.asList(exposed, raw), volumes.get(0).paths());
    }

    @Test public void bridgesFilesystemAndMediaIdentitiesWithoutDuplicatingTheVolume() {
        List<WallpaperVolumes.Volume> volumes = new ArrayList<>();
        WallpaperVolumes.add(volumes, volume("/mnt/usb0", "/mnt/usb0"));
        WallpaperVolumes.add(volumes, volume("abcd-1234", "/storage/ABCD-1234"));
        WallpaperVolumes.add(volumes, new WallpaperVolumes.Volume("abcd-1234", "USB", false, "abcd-1234",
                Collections.singletonList("/mnt/usb0")));
        assertEquals(1, volumes.size());
        assertEquals("abcd-1234", volumes.get(0).id());
        assertEquals("abcd-1234", WallpaperVolumes.indexedName(volumes.get(0), Collections.singleton("abcd-1234")));
        assertTrue(volumes.get(0).matches("/mnt/usb0"));
    }

    @Test public void selectsOnlyTheIndexedVolumeMatchingTheDisk() {
        WallpaperVolumes.Volume disk = new WallpaperVolumes.Volume(
                "framework-id", "USB", false, "AbCd-1234", Collections.singletonList("/mnt/usb0"));
        Set<String> volumes = new HashSet<>(Arrays.asList("external", "external_primary", "abcd-1234", "abcd-9876"));
        assertEquals("abcd-1234", WallpaperVolumes.indexedName(disk, volumes));
        assertNull(WallpaperVolumes.indexedName(disk, new HashSet<>(Arrays.asList("external", "external_primary", "abcd-9876"))));
        assertEquals("external_primary", WallpaperVolumes.indexedName(
                new WallpaperVolumes.Volume("external_primary", null, true, "external_primary", Collections.emptyList()), volumes));
    }

    @Test public void aRemovalMatchesOnlyTheActualVolumeRootOrOneOfItsAliases() {
        WallpaperVolumes.Volume current = new WallpaperVolumes.Volume("abcd-1234", null, false, "abcd-1234",
                Arrays.asList("/mnt/usb1", "/storage/ABCD-1234"));
        assertEquals(removed("/storage/ABCD-1234"), WallpaperVolumes.latestEvent(current, Arrays.asList(removed("/storage/ABCD-1234"))));
        assertNull(WallpaperVolumes.latestEvent(current,
                Arrays.asList(removed("/mnt/usb10"), removed("/mnt/usb1/sdb1"), removed("/mnt/usb"))));
        assertNull(WallpaperVolumes.latestEvent(new WallpaperVolumes.Volume("external_primary", null, true,
                "external_primary", Collections.singletonList("/mnt/usb1")), Arrays.asList(removed("/mnt/usb1"))));
    }

    @Test public void resolvesASymlinkInTheMountEventOnTheWorker() throws Exception {
        File disk = temporary.newFolder("usb0");
        File alias = new File(temporary.getRoot(), "broadcast-alias");
        Files.createSymbolicLink(alias.toPath(), disk.toPath());
        WallpaperVolumes.MountEvent event = removed(alias.getPath());
        assertEquals(event, WallpaperVolumes.latestEvent(volume("disk", disk.getCanonicalPath()), Collections.singletonList(event)));
    }

    @Test public void reinsertionThroughADifferentAliasSupersedesAStaleRemoval() {
        WallpaperVolumes.Volume current = volume("abcd-1234", "/storage/ABCD-1234");
        WallpaperVolumes.MountEvent mounted = new WallpaperVolumes.MountEvent("/mnt/media_rw/abcd-1234", true);
        assertEquals(mounted, WallpaperVolumes.latestEvent(current, Arrays.asList(removed("/storage/ABCD-1234"), mounted)));
    }

    @Test public void differentiatesDeniedRestrictedAndReadableEmptyFolders() {
        WallpaperStorage.Access denied = new WallpaperStorage.Access(false, false, false);
        assertEquals(WallpaperStorage.State.DENIED, WallpaperStorage.emptyState(true, denied));
        assertEquals(WallpaperStorage.State.DENIED, WallpaperStorage.emptyState(false, denied));
        WallpaperStorage.Access full = new WallpaperStorage.Access(true, true, false);
        assertEquals(WallpaperStorage.State.RESTRICTED, WallpaperStorage.emptyState(false, full));
        assertEquals(WallpaperStorage.State.EMPTY, WallpaperStorage.emptyState(true, full));
    }

    @Test public void allowsOnlyGrantedMediaKindsAndKeepsPartialAccessActionable() {
        WallpaperStorage.Access images = new WallpaperStorage.Access(true, false, false);
        assertTrue(images.canReadImages());
        assertFalse(images.canReadVideos());
        assertTrue(images.needsPermission());
        WallpaperStorage.Access selected = new WallpaperStorage.Access(false, false, true);
        assertTrue(selected.canReadImages());
        assertTrue(selected.canReadVideos());
        assertFalse(selected.denied());
        assertTrue(selected.needsPermission());
        assertFalse(new WallpaperStorage.Access(true, true, false).needsPermission());
    }

    @Test public void mergesSameFolderMediaWithDirectSubfoldersAndDeduplicatesRelativePaths() {
        Map<String, WallpaperStorage.Entry> entries = new LinkedHashMap<>();
        entries.put("Photos/Kids", entry("Photos/Kids", "Kids", WallpaperStorage.Kind.FOLDER));
        entries.put("Photos/view.jpg", entry("Photos/view.jpg", "view.jpg", WallpaperStorage.Kind.IMAGE));
        WallpaperStorage.mergeIndexed(entries, "Photos", "Photos/", "view.jpg", "image/jpeg", WallpaperStorage.Kind.IMAGE, null);
        WallpaperStorage.mergeIndexed(entries, "Photos", "Photos/", "beach.JPE", "image/jpeg", WallpaperStorage.Kind.IMAGE, null);
        WallpaperStorage.mergeIndexed(entries, "Photos", "Photos/Kids/", "baby.jpg", "image/jpeg", WallpaperStorage.Kind.IMAGE, null);
        WallpaperStorage.mergeIndexed(entries, "Photos", "Photos2/", "other.jpg", "image/jpeg", WallpaperStorage.Kind.IMAGE, null);
        assertEquals(new HashSet<>(Arrays.asList("Photos/Kids", "Photos/view.jpg", "Photos/beach.JPE")), entries.keySet());
        assertNotNull(entries.get("Photos/Kids").file());
        assertEquals(new File("Photos/view.jpg"), entries.get("Photos/view.jpg").file());
    }

    @Test public void indexedOnlyVolumesExposeLogicalFoldersOneLevelAtATime() {
        Map<String, WallpaperStorage.Entry> roots = new LinkedHashMap<>();
        WallpaperStorage.mergeIndexed(roots, "", "Trips/Japan/", "a.jpg", "image/jpeg", WallpaperStorage.Kind.IMAGE, null);
        WallpaperStorage.mergeIndexed(roots, "", "/", "root.jpg", "image/jpeg", WallpaperStorage.Kind.IMAGE, null);
        WallpaperStorage.mergeIndexed(roots, "", ".hidden/", "b.jpg", "image/jpeg", WallpaperStorage.Kind.IMAGE, null);
        assertEquals(new HashSet<>(Arrays.asList("Trips", "root.jpg")), roots.keySet());
        assertEquals(WallpaperStorage.Kind.FOLDER, roots.get("Trips").kind());
        Map<String, WallpaperStorage.Entry> nested = new LinkedHashMap<>();
        WallpaperStorage.mergeIndexed(nested, "Trips", "Trips/Japan/", "a.jpg", "image/jpeg", WallpaperStorage.Kind.IMAGE, null);
        assertEquals(Collections.singleton("Trips/Japan"), nested.keySet());
        assertEquals("Trips\\_100\\%/%", WallpaperStorage.mediaPrefix("Trips_100%"));
    }

    @Test public void discardsMissingDiskEvenWhenMediaAccessWouldRenderDenied() {
        WallpaperStorage.Access denied = new WallpaperStorage.Access(false, false, false);
        WallpaperVolumes.Volume previous = volume("abcd-1234", "/mnt/usb0");
        assertEquals(WallpaperStorage.State.DENIED, WallpaperStorage.emptyState(false, denied));
        assertNull(WallpaperStorage.currentVolume(previous, Collections.emptyList(), Collections.emptyList(), disk -> false));
        assertSame(previous, WallpaperStorage.currentVolume(previous, Collections.emptyList(), Collections.emptyList(), disk -> disk == previous));
    }

    @Test public void replacementWithDifferentUuidCannotInheritThePreviousDirectory() {
        WallpaperVolumes.Volume old = new WallpaperVolumes.Volume("first", null, false, null, Collections.singletonList("/mnt/usb0"), "disk-one");
        WallpaperVolumes.Volume fresh = new WallpaperVolumes.Volume("second", null, false, null, Collections.singletonList("/mnt/usb0"), "disk-two");
        WallpaperVolumes.Volume alias = volume("/mnt/usb0", "/mnt/usb0");
        assertFalse(WallpaperVolumes.same(old, fresh));
        assertNull(WallpaperStorage.currentVolume(old, Arrays.asList(alias, fresh), Collections.singletonList(fresh), disk -> true));
        assertNull(WallpaperStorage.currentVolume(old, Arrays.asList(alias, old, fresh), Arrays.asList(old, fresh), disk -> true));
    }

    @Test public void parsesKernelMountPathsIncludingEscapedSpaces() {
        assertEquals("/mnt/usb/Family Drive", WallpaperVolumes.mountPoint(
                "32 15 8:1 / /mnt/usb/Family\\040Drive rw - vfat /dev/sda1 rw"));
        assertNull(WallpaperVolumes.mountPoint("invalid"));
    }

    @Test public void keepsOemMountFromBroadcastOutsideTheDiscoveryPrefixes() throws Exception {
        String drive = "/mnt/vendor/family drive";
        String fixture = "22 1 0:1 / / rw - tmpfs rootfs rw\n"
                + "32 22 8:1 / /mnt/vendor/family\\040drive rw - vfat /dev/sda1 rw\n";
        Set<String> mounts = WallpaperStorage.readMountPaths(new BufferedReader(new StringReader(fixture)), () -> { });
        assertEquals(new HashSet<>(Arrays.asList("/", drive)), mounts);
        WallpaperVolumes.MountEvent broadcast = new WallpaperVolumes.MountEvent(drive, true);
        WallpaperVolumes.Volume disk = volume(drive, broadcast.path());
        assertTrue(WallpaperStorage.kernelMountPresent(disk, mounts));
        assertFalse(WallpaperStorage.kernelMountPresent(disk, new HashSet<>(Arrays.asList("/", "/mnt/vendor"))));
    }

    @Test public void frameworkVolumesUseUuidOrCanonicalPathRatherThanEnumerationPosition() throws Exception {
        assertNull(WallpaperStorage.systemVolumeId(false, null, null));
        assertEquals("external_primary", WallpaperStorage.systemVolumeId(true, null, null));
        assertEquals("abcd-4321", WallpaperStorage.systemVolumeId(false, "ABCD-4321", null));
        File root = temporary.newFolder("oem-mount");
        File alias = new File(temporary.getRoot(), "oem-alias");
        Files.createSymbolicLink(alias.toPath(), root.toPath());
        assertEquals(root.getCanonicalPath(), WallpaperStorage.systemVolumeId(false, null, alias));
    }

    @Test public void android10UsesTheUriLimitParameterWhileNewerProvidersUseBundlePaging() {
        assertEquals("limit", WallpaperStorage.legacyLimitParameter(29));
        assertNull(WallpaperStorage.legacyLimitParameter(30));
        assertNull(WallpaperStorage.legacyLimitParameter(34));
    }

    @Test public void emptyGridTargetsAuthorizationThenPickerThenRefresh() {
        assertEquals(R.id.allowStorage, LocalWallpaperPickerActivity.emptyAction(true, true));
        assertEquals(R.id.systemPicker, LocalWallpaperPickerActivity.emptyAction(false, true));
        assertEquals(R.id.refreshStorage, LocalWallpaperPickerActivity.emptyAction(false, false));
    }

    @Test public void emptyRefreshKeepsAUsableToolbarFocus() {
        assertTrue(LocalWallpaperPickerActivity.keepsEmptyFocus(R.id.refreshStorage, true, true, true));
        assertTrue(LocalWallpaperPickerActivity.keepsEmptyFocus(R.id.systemPicker, true, true, true));
        assertFalse(LocalWallpaperPickerActivity.keepsEmptyFocus(R.id.allowStorage, false, true, true));
        assertFalse(LocalWallpaperPickerActivity.keepsEmptyFocus(R.id.allowStorage, true, false, true));
        assertFalse(LocalWallpaperPickerActivity.keepsEmptyFocus(R.id.refreshStorage, true, true, false));
        assertFalse(LocalWallpaperPickerActivity.keepsEmptyFocus(R.id.files, true, true, true));
    }

    private static WallpaperStorage.Entry entry(String key, String name, WallpaperStorage.Kind kind) {
        return new WallpaperStorage.Entry(key, name, kind, null, new File(key), null);
    }

    private static WallpaperVolumes.Volume volume(String id, String path) {
        return new WallpaperVolumes.Volume(id, null, false, null, Collections.singletonList(path));
    }

    private static WallpaperVolumes.MountEvent removed(String path) {
        return new WallpaperVolumes.MountEvent(path, false);
    }
}
