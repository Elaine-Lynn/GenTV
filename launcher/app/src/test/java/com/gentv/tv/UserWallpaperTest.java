package com.gentv.tv;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.*;

public class UserWallpaperTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void keepsLegacyWallpapersAndListsNewOnesNewestFirst() throws Exception {
        File old = new File(temporary.getRoot(), "user_wallpaper.image");
        write(old);
        File folder = temporary.newFolder("user_wallpapers");
        String photo = "user_image_0123456789abcdef0123456789abcdef";
        String video = "user_video_abcdef0123456789abcdef0123456789";
        File first = new File(folder, photo + ".image");
        File second = new File(folder, video + ".mp4");
        write(first);
        write(second);
        old.setLastModified(1000);
        first.setLastModified(2000);
        second.setLastModified(3000);
        List<String> ids = UserWallpaper.ids(temporary.getRoot());
        assertEquals(3, ids.size());
        assertEquals(video, ids.get(0));
        assertEquals(photo, ids.get(1));
        assertEquals(UserWallpaper.IMAGE_ID, ids.get(2));
    }

    @Test public void ignoresInvalidNamesAndPreviewFiles() throws Exception {
        File folder = temporary.newFolder("user_wallpapers");
        write(new File(folder, "user_video_abcdef0123456789abcdef0123456789.preview.jpg"));
        write(new File(folder, "user_image_not-a-uuid.image"));
        write(new File(folder, "user_video_abcdef0123456789abcdef0123456789.mp4"));
        assertEquals(1, UserWallpaper.ids(temporary.getRoot()).size());
        assertFalse(UserWallpaper.isImage("user_image_../bad"));
        assertTrue(UserWallpaper.isVideo("user_video_abcdef0123456789abcdef0123456789"));
    }

    @Test public void listsWebmAndMkvWallpapers() throws Exception {
        File folder = temporary.newFolder("user_wallpapers");
        String webm = "user_video_0123456789abcdef0123456789abcdef";
        String mkv = "user_video_abcdef0123456789abcdef0123456789";
        write(new File(folder, webm + ".webm"));
        write(new File(folder, mkv + ".mkv"));
        List<String> ids = UserWallpaper.ids(temporary.getRoot());
        assertEquals(2, ids.size());
        assertTrue(ids.contains(webm));
        assertTrue(ids.contains(mkv));
    }

    @Test public void previewFailureKeepsCompleteVideoAndDeletesPartialStill() throws Exception {
        byte[] bytes = new byte[]{1, 2, 3, 4};
        String id = UserWallpaper.importStream(temporary.getRoot(), new ByteArrayInputStream(bytes),
                "video/mp4", file -> fail("Image decoder called for video"), (video, preview) -> {
                    assertArrayEquals(bytes, Files.readAllBytes(video.toPath()));
                    write(preview);
                    throw new IOException("Cannot decode selected video");
                });
        File folder = new File(temporary.getRoot(), "user_wallpapers");
        assertArrayEquals(bytes, Files.readAllBytes(new File(folder, id + ".mp4").toPath()));
        assertFalse(new File(folder, id + ".preview.jpg").exists());
        assertEquals(java.util.Collections.singletonList(id), UserWallpaper.ids(temporary.getRoot()));
        assertEquals(1, folder.listFiles().length);
    }

    @Test public void incompleteDownloadIsNeverSavedOrPreviewed() throws Exception {
        InputStream broken = new InputStream() {
            int count;
            @Override public int read() throws IOException {
                if (count >= 2) throw new IOException("Incomplete wallpaper download");
                count++;
                return 1;
            }
        };
        try {
            UserWallpaper.importStream(temporary.getRoot(), broken, "video/mp4",
                    file -> fail("Image decoder called"), (video, preview) -> fail("Partial video previewed"));
            fail("Incomplete video accepted");
        } catch (IOException expected) {
            assertEquals("Incomplete wallpaper download", expected.getMessage());
        }
        assertTrue(UserWallpaper.ids(temporary.getRoot()).isEmpty());
        assertEquals(0, new File(temporary.getRoot(), "user_wallpapers").listFiles().length);
    }

    @Test public void emptyAndInvalidImagesStillFailAndLeaveNoFiles() throws Exception {
        for (byte[] bytes : new byte[][]{new byte[0], new byte[]{1}}) {
            try {
                UserWallpaper.importStream(temporary.getRoot(), new ByteArrayInputStream(bytes), "image/png",
                        file -> { throw new IOException("Cannot decode selected image"); },
                        (video, preview) -> fail("Video decoder called for image"));
                fail("Invalid image accepted");
            } catch (IOException expected) { }
            assertTrue(UserWallpaper.ids(temporary.getRoot()).isEmpty());
            assertEquals(0, new File(temporary.getRoot(), "user_wallpapers").listFiles().length);
        }
    }

    @Test public void successfulPreviewAndOriginalVideoAreBothPreserved() throws Exception {
        byte[] bytes = new byte[]{1, 2, 3};
        String id = UserWallpaper.importStream(temporary.getRoot(), new ByteArrayInputStream(bytes),
                "video/webm", file -> fail("Image decoder called"), (video, preview) -> write(preview));
        File folder = new File(temporary.getRoot(), "user_wallpapers");
        assertArrayEquals(bytes, Files.readAllBytes(new File(folder, id + ".webm").toPath()));
        assertTrue(new File(folder, id + ".preview.jpg").isFile());
        assertEquals(2, folder.listFiles().length);
    }

    private static void write(File file) throws IOException {
        try (FileOutputStream output = new FileOutputStream(file)) { output.write(1); }
    }
}
