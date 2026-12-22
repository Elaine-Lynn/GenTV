package com.gentv.tv;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.ByteArrayInputStream;
import java.io.BufferedInputStream;
import java.io.InputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.net.SocketTimeoutException;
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

    @Test public void picksBmpFromAGenericProviderAndResetsTheStream() throws Exception {
        byte[] data = {'B', 'M', 1, 2, 3};
        try (BufferedInputStream input = buffered(data)) {
            assertEquals("image/bmp", UserWallpaper.pickedMime(input, "wallpaper.BMP", "application/octet-stream"));
            assertArrayEquals(data, input.readAllBytes());
        }
    }

    @Test public void detectsMp4AndHeifEvenWhenTheDocumentIdHasNoExtension() throws Exception {
        try (BufferedInputStream video = buffered(box("mp42"));
             BufferedInputStream image = buffered(box("heic"))) {
            assertEquals("video/mp4", UserWallpaper.pickedMime(video, "9301", "application/octet-stream"));
            assertEquals("image/heif", UserWallpaper.pickedMime(image, "9302", "application/octet-stream"));
        }
    }

    @Test public void recognizesWebmAndMkvWithTheSameEbmlSignature() throws Exception {
        try (BufferedInputStream webm = buffered(ebml("webm"));
             BufferedInputStream mkv = buffered(ebml("matroska"))) {
            assertEquals("video/webm", UserWallpaper.pickedMime(webm, "untitled", null));
            assertEquals("video/x-matroska", UserWallpaper.pickedMime(mkv, "untitled", null));
        }
    }

    @Test public void usesDisplayNameToClassifyAnImageForDecodeValidation() throws Exception {
        try (BufferedInputStream input = buffered(new byte[]{1, 2, 3})) {
            assertEquals("image/png", UserWallpaper.pickedMime(input, "my wall.PNG", "application/octet-stream"));
        }
        assertTrue(UserWallpaper.supportsMedia("my wall.bmp", "application/octet-stream"));
        assertTrue(UserWallpaper.supportsMedia("133", "image/x-ms-bmp"));
        assertFalse(UserWallpaper.supportsMedia("instructions.pdf", "application/octet-stream"));
    }

    @Test public void rejectsUnsupportedContentEvenWhenItsNameClaimsItIsAVideo() throws Exception {
        try (BufferedInputStream input = buffered(new byte[]{1, 2, 3})) {
            UserWallpaper.ImportFailure failure = assertThrows(UserWallpaper.ImportFailure.class,
                    () -> UserWallpaper.pickedMime(input, "renamed.mp4", "video/mp4"));
            assertEquals(UserWallpaper.ImportError.FORMAT, failure.reason);
            assertEquals(R.string.wallpaper_user_invalid_format, WallpaperGalleryActivity.importErrorMessage(failure.reason));
        }
    }

    @Test public void reportsDiskReadErrorsSeparatelyFromUnsupportedOrCorruptFiles() throws Exception {
        try (BufferedInputStream input = new BufferedInputStream(new InputStream() {
            @Override public int read() throws IOException { throw new IOException("drive disconnected"); }
        })) {
            UserWallpaper.ImportFailure read = assertThrows(UserWallpaper.ImportFailure.class,
                    () -> UserWallpaper.pickedMime(input, "photo.jpg", null));
            assertEquals(R.string.wallpaper_user_read_failed, WallpaperGalleryActivity.importErrorMessage(read.reason));
        }
        UserWallpaper.ImportFailure corrupt = assertThrows(UserWallpaper.ImportFailure.class,
                () -> UserWallpaper.importStream(temporary.getRoot(), new ByteArrayInputStream(new byte[]{1}),
                        "image/jpeg", source -> { throw new IOException("invalid image"); }, (source, preview) -> { }));
        assertEquals(UserWallpaper.ImportError.FORMAT, corrupt.reason);
    }

    @Test public void reportsDifferentImageAndVideoSizeErrorsAndRemovesPartialCopies() {
        checkSizeError("image/png", 20, R.string.wallpaper_user_image_too_large);
        checkSizeError("video/mp4", 100, R.string.wallpaper_user_video_too_large);
        assertArrayEquals(new String[0], new File(temporary.getRoot(), "user_wallpapers").list());
    }

    @Test public void rejectsAudioOnlyLocalContainerWithoutReplacingExistingWallpaper() throws Exception {
        File original = temporary.newFile("user_wallpaper.mp4");
        write(original);
        expectInvalidLocalVideo(file -> UserWallpaper.requireVideoSample(new UserWallpaper.VideoTracks() {
            @Override public int count() { return 1; }
            @Override public String mime(int track) { return "audio/mp4a-latm"; }
            @Override public boolean hasSample(int track) { fail("Audio track was selected"); return false; }
        }));
        assertEquals(List.of(UserWallpaper.VIDEO_ID), UserWallpaper.ids(temporary.getRoot()));
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(original.toPath()));
    }

    @Test public void rejectsTruncatedLocalVideoBeforePreviewOrAtomicRename() throws Exception {
        expectInvalidLocalVideo(file -> UserWallpaper.requireVideoSample(new UserWallpaper.VideoTracks() {
            @Override public int count() { return 1; }
            @Override public String mime(int track) { return "video/avc"; }
            @Override public boolean hasSample(int track) { return false; }
        }));
        expectInvalidLocalVideo(file -> { throw new IOException("Extractor rejected truncated container"); });
    }

    @Test public void refusesMp4WithATruncatedDeclaredMediaBoxEvenIfTheHeaderIsIntact() throws Exception {
        byte[] header = box("mp42");
        byte[] media = {0, 0, 0, 12, 'm', 'd', 'a', 't', 1, 2, 3, 4};
        byte[] complete = new byte[header.length + media.length];
        System.arraycopy(header, 0, complete, 0, header.length);
        System.arraycopy(media, 0, complete, header.length, media.length);
        File fixture = temporary.newFile("sample.mp4");
        Files.write(fixture.toPath(), complete);
        UserWallpaper.checkMp4BoxBounds(fixture);
        Files.write(fixture.toPath(), java.util.Arrays.copyOf(complete, complete.length - 1));
        assertThrows(IOException.class, () -> UserWallpaper.checkMp4BoxBounds(fixture));
    }

    @Test public void extendedFtypKeepsItsMajorBrandInTheProbeAndPassesBoundsValidation() throws Exception {
        byte[] valid = extendedFtyp("mp42");
        try (BufferedInputStream mp4 = buffered(valid); BufferedInputStream avif = buffered(extendedFtyp("avif"))) {
            assertEquals("video/mp4", UserWallpaper.pickedMime(mp4, "document", "application/octet-stream"));
            assertEquals("image/avif", UserWallpaper.pickedMime(avif, "document", null));
        }
        File file = temporary.newFile("extended.mp4");
        Files.write(file.toPath(), valid);
        UserWallpaper.checkMp4BoxBounds(file);
        Files.write(file.toPath(), java.util.Arrays.copyOf(valid, valid.length - 1));
        assertThrows(IOException.class, () -> UserWallpaper.checkMp4BoxBounds(file));
    }

    @Test public void acceptsPaddingBoxesBeforeFtypEvenWhenExtendedHeaderCrossesTheProbeBoundary() throws Exception {
        byte[] type = extendedFtyp("mp42");
        ByteBuffer boxes = ByteBuffer.allocate(500 + type.length).putInt(484).putInt(0x66726565);
        boxes.position(484);
        byte[] complete = boxes.putInt(8).putInt(0x736b6970).putInt(8).putInt(0x77696465).put(type).array();
        try (BufferedInputStream input = buffered(complete)) {
            assertEquals("video/mp4", UserWallpaper.pickedMime(input, "document", null));
            assertArrayEquals(complete, input.readAllBytes());
        }
        File file = temporary.newFile("padded.mp4");
        Files.write(file.toPath(), complete);
        UserWallpaper.checkMp4BoxBounds(file);
        Files.write(file.toPath(), java.util.Arrays.copyOf(complete, 500));
        assertThrows(IOException.class, () -> UserWallpaper.checkMp4BoxBounds(file));
    }

    private static byte[] extendedFtyp(String brand) {
        return ByteBuffer.allocate(24).putInt(1).putInt(0x66747970).putLong(24)
                .put(brand.getBytes(StandardCharsets.US_ASCII)).putInt(0).array();
    }

    @Test public void acceptsReadableVideoTrackAfterAnEmptyVideoTrack() throws Exception {
        String id = UserWallpaper.importLocalStream(temporary.getRoot(), new ByteArrayInputStream(box("mp42")),
                "video/mp4", image -> fail("unexpected image"), file ->
                        UserWallpaper.requireVideoSample(new UserWallpaper.VideoTracks() {
                            @Override public int count() { return 2; }
                            @Override public String mime(int track) { return "video/avc"; }
                            @Override public boolean hasSample(int track) { return track == 1; }
                        }), (file, preview) -> write(preview));
        assertEquals(List.of(id), UserWallpaper.ids(temporary.getRoot()));
    }

    @Test public void preservesOnlineSocketTimeoutAndWrapsTheSameFailureOnlyForLocalReads() {
        SocketTimeoutException timeout = new SocketTimeoutException("read timed out");
        InputStream source = new InputStream() {
            @Override public int read() throws IOException { throw timeout; }
        };
        assertSame(timeout, assertThrows(SocketTimeoutException.class, () -> UserWallpaper.importStream(
                temporary.getRoot(), source, "video/mp4", image -> fail(), (video, preview) -> fail())));
        UserWallpaper.ImportFailure local = assertThrows(UserWallpaper.ImportFailure.class,
                () -> UserWallpaper.importLocalStream(temporary.getRoot(), source, "video/mp4",
                        image -> fail(), video -> fail(), (video, preview) -> fail()));
        assertEquals(UserWallpaper.ImportError.READ, local.reason);
        assertSame(timeout, local.getCause());
    }

    private void expectInvalidLocalVideo(UserWallpaper.MediaCheck check) {
        UserWallpaper.ImportFailure failure = assertThrows(UserWallpaper.ImportFailure.class,
                () -> UserWallpaper.importLocalStream(temporary.getRoot(), new ByteArrayInputStream(box("mp42")),
                        "video/mp4", image -> fail("unexpected image"), check, (video, preview) -> fail("preview before validation")));
        assertEquals(UserWallpaper.ImportError.FORMAT, failure.reason);
        assertArrayEquals(new String[0], new File(temporary.getRoot(), "user_wallpapers").list());
    }

    private void checkSizeError(String mime, int sizeMiB, int message) {
        InputStream oversized = new InputStream() {
            int remaining = sizeMiB * 1024 * 1024 + 1;
            @Override public int read() { return remaining-- > 0 ? 0 : -1; }
            @Override public int read(byte[] data) {
                int count = Math.min(data.length, remaining);
                remaining -= count;
                return count == 0 ? -1 : count;
            }
        };
        UserWallpaper.ImportFailure size = assertThrows(UserWallpaper.ImportFailure.class,
                () -> UserWallpaper.importStream(temporary.getRoot(), oversized, mime,
                        source -> fail("oversized image was decoded"), (source, preview) -> fail("oversized video was previewed")));
        assertEquals(message, WallpaperGalleryActivity.importErrorMessage(size.reason));
    }

    private static BufferedInputStream buffered(byte[] data) {
        return new BufferedInputStream(new ByteArrayInputStream(data));
    }

    private static byte[] box(String brand) {
        return new byte[]{0, 0, 0, 16, 'f', 't', 'y', 'p', (byte) brand.charAt(0), (byte) brand.charAt(1),
                (byte) brand.charAt(2), (byte) brand.charAt(3), 0, 0, 0, 0};
    }

    private static byte[] ebml(String kind) {
        byte[] tag = kind.getBytes(StandardCharsets.US_ASCII);
        byte[] header = new byte[7 + tag.length];
        header[0] = 0x1a;
        header[1] = 0x45;
        header[2] = (byte) 0xdf;
        header[3] = (byte) 0xa3;
        header[4] = 0x42;
        header[5] = (byte) 0x82;
        header[6] = (byte) (0x80 | tag.length);
        System.arraycopy(tag, 0, header, 7, tag.length);
        return header;
    }

    private static void write(File file) throws IOException {
        try (FileOutputStream output = new FileOutputStream(file)) { output.write(1); }
    }
}
