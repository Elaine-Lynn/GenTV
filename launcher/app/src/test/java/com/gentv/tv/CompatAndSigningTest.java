package com.gentv.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.EOFException;
import java.io.IOException;
import java.net.ProtocolException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

public class CompatAndSigningTest {
    @Test public void leanbackLaunchHandlesNullAndBlankInputs() {
        assertNull(CompatApi.leanbackLaunch(null, "com.example.tv"));
        assertNull(CompatApi.leanbackLaunch(null, ""));
        assertNull(CompatApi.leanbackLaunch(null, null));
    }

    @Test public void singleSignerBytesHandlesNullPackageInfo() {
        assertNull(UpdatePackage.singleSignerBytes(null));
    }

    @Test public void sha256HexProducesLowercaseDigest() throws Exception {
        assertEquals(
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                UpdatePackage.sha256Hex("abc".getBytes(StandardCharsets.UTF_8)));
    }

    @Test public void wallpaperRetryIncludesTruncatedProtocolStreams() {
        assertTrue(WallpaperGalleryActivity.retryableDownloadFailure(new ProtocolException("unexpected end of stream")));
        assertTrue(WallpaperGalleryActivity.retryableDownloadFailure(new SocketTimeoutException("timeout")));
        assertTrue(WallpaperGalleryActivity.retryableDownloadFailure(new SocketException("reset")));
        assertTrue(WallpaperGalleryActivity.retryableDownloadFailure(new EOFException("eof")));
        assertFalse(WallpaperGalleryActivity.retryableDownloadFailure(new HttpStatusException(404, "HTTP 404")));
        assertFalse(WallpaperGalleryActivity.retryableDownloadFailure(new IOException("disk full")));
    }
}
