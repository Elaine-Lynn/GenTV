package com.gentv.tv;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.security.MessageDigest;

import static org.junit.Assert.*;

public class UpdatePackageTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test public void cachedApkChecksumRejectsChangesAndOutOfBoundsFiles() throws Exception {
        File file = temp.newFile("update.apk");
        byte[] content = {1, 2, 3};
        String hash = UpdatePackage.hex(MessageDigest.getInstance("SHA-256").digest(content));
        assertThrows(IOException.class, () -> UpdatePackage.verifyChecksum(file, hash));
        Files.write(file.toPath(), content);
        UpdatePackage.verifyChecksum(file, hash);
        Files.write(file.toPath(), new byte[]{1, 2, 4});
        assertThrows(IOException.class, () -> UpdatePackage.verifyChecksum(file, hash));
        try (RandomAccessFile oversized = new RandomAccessFile(file, "rw")) {
            oversized.setLength(UpdatePackage.MAX_APK_BYTES + 1);
        }
        assertThrows(IOException.class, () -> UpdatePackage.verifyChecksum(file, hash));
    }

    @Test public void pendingReleasesKeepDistinctFilesAndRejectInvalidCacheKeys() throws Exception {
        File directory = temp.newFolder();
        String hash = TestSupport.repeat("ab", 32);
        assertNotEquals(UpdatePackage.cachedFile(directory, 10, hash), UpdatePackage.cachedFile(directory, 11, hash));
        assertEquals(UpdatePackage.cachedFile(directory, 10, hash), UpdatePackage.cachedFile(directory, 10, TestSupport.repeat("AB", 32)));
        assertThrows(IOException.class, () -> UpdatePackage.cachedFile(directory, 10, "../gentv.apk"));
    }
}
