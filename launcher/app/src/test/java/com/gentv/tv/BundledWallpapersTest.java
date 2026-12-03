package com.gentv.tv;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.nio.file.Files;
import static org.junit.Assert.*;

public class BundledWallpapersTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void everyRetiredImageAndVideoFallsBackToTheDefault() {
        for (String id : new String[]{"cobalt", "teal", "indigo", "motion_blue", "motion_teal",
                "motion_indigo", "motion_cat", "motion_aquarium"})
            assertEquals(id, "classic", BundledWallpapers.normalizeSelection(id));
    }

    @Test public void currentAndImportedChoicesKeepTheirIdentity() {
        for (String id : new String[]{"", "classic", "user_image", "user_video",
                "user_video_0123456789abcdef0123456789abcdef", "user_image_0123456789abcdef0123456789abcdef"})
            assertEquals(id, BundledWallpapers.normalizeSelection(id));
        assertEquals("", BundledWallpapers.normalizeSelection(null));
    }

    @Test public void missingEmptyOrNonFileWallpapersUseTheDefault() throws Exception {
        assertEquals("classic", BundledWallpapers.selectedFileOrDefault("user_video", null));
        assertEquals("classic", BundledWallpapers.selectedFileOrDefault("user_image", new File(temporary.getRoot(), "missing")));
        assertEquals("classic", BundledWallpapers.selectedFileOrDefault("user_video", temporary.newFile("empty.mp4")));
        assertEquals("classic", BundledWallpapers.selectedFileOrDefault("user_image", temporary.newFolder("directory")));
    }

    @Test public void existingUserMediaRemainsSelectedAndDeletionFallsBack() throws Exception {
        File file = temporary.newFile("wallpaper.mp4");
        Files.write(file.toPath(), new byte[32]);
        assertEquals("user_video", BundledWallpapers.selectedFileOrDefault("user_video", file));
        assertEquals("user_image", BundledWallpapers.selectedFileOrDefault("user_image", file));
        assertTrue(file.delete());
        assertEquals("classic", BundledWallpapers.selectedFileOrDefault("user_video", file));
    }
}
