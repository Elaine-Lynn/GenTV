package com.gentv.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.gentv.tv.ExtensionUpdates.State;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;

public class ExtensionUpdatesTest {
    private static final String SIGNER = "signer", SHA = "sha";
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private static ExtensionCatalog.Apk listed(int code, long size) {
        return new ExtensionCatalog.Apk("https://example.com/a.apk", "a.apk", "v2", code, 0, "", size, SHA, SIGNER);
    }

    private static ExtensionUpdates.Build installed(int code, long size) {
        return new ExtensionUpdates.Build("com.example", "1", code, "/a.apk", size, 1);
    }

    @Test public void offersOnlyAHigherVersionCode() {
        assertEquals(State.UPDATE, ExtensionUpdates.state(listed(3, 9), SIGNER, installed(2, 9), null));
        assertEquals(State.CURRENT, ExtensionUpdates.state(listed(2, 9), SIGNER, installed(3, 8), "other"));
    }

    @Test public void tellsARebuildWithTheSameVersionCodeByItsFile() {
        assertEquals(State.UPDATE, ExtensionUpdates.state(listed(2, 9), SIGNER, installed(2, 8), null));
        assertEquals(State.UNKNOWN, ExtensionUpdates.state(listed(2, 9), SIGNER, installed(2, 9), null));
        assertEquals(State.CURRENT, ExtensionUpdates.state(listed(2, 9), SIGNER, installed(2, 9), SHA));
        assertEquals(State.UPDATE, ExtensionUpdates.state(listed(2, 9), SIGNER, installed(2, 9), "other"));
    }

    /** A developer's build on a TV differs from the published one, and may be newer. */
    @Test public void leavesAnotherBuildOfTheSameVersionAlone() {
        ExtensionUpdates.Build same = new ExtensionUpdates.Build("com.example", "2", 2, "/a.apk", 8, 1);
        assertEquals(State.CURRENT, ExtensionUpdates.state(listed(2, 9), SIGNER, same, null));
        assertEquals(State.CURRENT, ExtensionUpdates.state(listed(2, 8), SIGNER, same, "other"));
        assertEquals(State.UPDATE, ExtensionUpdates.state(listed(3, 9), SIGNER, same, null));
    }

    @Test public void offersNothingItCouldNotInstall() {
        assertEquals(State.CURRENT, ExtensionUpdates.state(listed(3, 9), "someone else", installed(2, 9), null));
        assertEquals(State.CURRENT, ExtensionUpdates.state(listed(0, 9), SIGNER, installed(2, 8), null));
        assertEquals(State.CURRENT, ExtensionUpdates.state(null, SIGNER, installed(2, 9), null));
        assertEquals(State.CURRENT, ExtensionUpdates.state(listed(3, 9), SIGNER, null, null));
    }

    @Test public void hashesTheWholeFileOrNothing() throws Exception {
        File file = folder.newFile();
        Files.write(file.toPath(), "abc".getBytes("UTF-8"));
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                ShareCodeApkRepository.sha256(file, 3));
        assertNull(ShareCodeApkRepository.sha256(file, 2));
        assertNull(ShareCodeApkRepository.sha256(new File(folder.getRoot(), "missing"), 3));
    }

    @Test public void dropsTheReleaseTagPrefix() {
        assertEquals("0.3.15", ExtensionUpdates.label("v0.3.15"));
        assertEquals("1.0.0", ExtensionUpdates.label("1.0.0"));
        assertEquals("vNext", ExtensionUpdates.label("vNext"));
        assertEquals("", ExtensionUpdates.label(""));
    }
}
