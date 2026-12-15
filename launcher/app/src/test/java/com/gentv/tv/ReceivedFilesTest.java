package com.gentv.tv;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.*;

public class ReceivedFilesTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void interruptedFilesNeverAppearInTheReceivedList() throws Exception {
        ReceivedFiles files = new ReceivedFiles(temporary.getRoot());
        Files.write(files.begin().toPath(), new byte[]{1, 2, 3});
        assertTrue(files.recent().isEmpty());
    }

    @Test public void duplicateUploadsPreserveBothFilesAndExtensions() throws Exception {
        ReceivedFiles first = new ReceivedFiles(temporary.getRoot());
        ReceivedFiles second = new ReceivedFiles(temporary.getRoot());
        File a = first.begin(), b = second.begin();
        Files.write(a.toPath(), new byte[]{1});
        Files.write(b.toPath(), new byte[]{2});
        assertEquals("report.txt", first.complete(a, "report.txt").getName());
        assertEquals("report (1).txt", second.complete(b, "report.txt").getName());
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(new File(temporary.getRoot(), "report.txt").toPath()));
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(new File(temporary.getRoot(), "report (1).txt").toPath()));
    }

    @Test public void acceptsUnicodeSpacesAndPlusSigns() throws Exception {
        String name = "你好 world+1.txt";
        ReceivedFiles files = new ReceivedFiles(temporary.getRoot());
        assertEquals(name, files.complete(files.begin(), name).getName());
    }

    @Test public void rejectsTraversalAndInvisibleControlNames() throws Exception {
        for (String name : new String[]{"", " ", "../outside.txt", "..", "/outside.txt", "a\\b.txt", ".hidden", "bad\nname", "\u202etxt.apk"}) {
            try { ReceivedFiles.checkedName(name); fail(name); }
            catch (IOException expected) { }
        }
    }

    @Test public void refusesPartialFilesFromOutsideItsOwnDirectory() throws Exception {
        ReceivedFiles files = new ReceivedFiles(temporary.newFolder());
        File elsewhere = temporary.newFile("elsewhere.part");
        try { files.complete(elsewhere, "other.txt"); fail("Outside staging file accepted"); }
        catch (IOException expected) { assertTrue(elsewhere.exists()); }
    }

    @Test public void listSurvivesReopeningAndShowsNewestFirst() throws Exception {
        ReceivedFiles files = new ReceivedFiles(temporary.getRoot());
        File old = files.complete(files.begin(), "old.txt");
        assertTrue(old.setLastModified(2000));
        File recent = files.complete(files.begin(), "new.txt");
        assertTrue(recent.setLastModified(4000));
        List<File> reopened = new ReceivedFiles(temporary.getRoot()).recent();
        assertEquals(recent, reopened.get(0));
        assertEquals(old, reopened.get(1));
    }

    @Test public void deletingAReceivedFileRemovesItFromStorageAndTheReopenedList() throws Exception {
        ReceivedFiles files = new ReceivedFiles(temporary.getRoot());
        File removed = files.complete(files.begin(), "remove.txt");
        File kept = files.complete(files.begin(), "keep.txt");
        assertTrue(files.delete(removed));
        assertFalse(removed.exists());
        assertEquals(java.util.Collections.singletonList(kept), new ReceivedFiles(temporary.getRoot()).recent());
        assertTrue(files.delete(kept));
        assertTrue(files.recent().isEmpty());
    }

    @Test public void deletingAnAlreadyRemovedFileIsHarmless() throws Exception {
        ReceivedFiles files = new ReceivedFiles(temporary.getRoot());
        File file = files.complete(files.begin(), "removed.txt");
        assertTrue(files.delete(file));
        assertFalse(files.delete(file));
    }

    @Test public void deletionCannotReachOtherDirectoriesOrIncompleteTransfers() throws Exception {
        ReceivedFiles files = new ReceivedFiles(temporary.newFolder("received"));
        File outside = temporary.newFile("outside.txt");
        File partial = files.begin();
        File folder = new File(files.directory(), "folder");
        assertTrue(folder.mkdir());
        File child = new File(folder, "child.txt");
        assertTrue(child.createNewFile());
        for (File file : new File[]{outside, partial, folder, child,
                new File(files.directory(), "../outside.txt")}) {
            try { files.delete(file); fail("Unsafe delete accepted: " + file); }
            catch (IOException expected) { assertTrue(file.exists()); }
        }
    }

    @Test public void deletionDoesNotFollowSymbolicLinks() throws Exception {
        ReceivedFiles files = new ReceivedFiles(temporary.newFolder("received"));
        File outside = temporary.newFile("outside.txt");
        File alias = new File(files.directory(), "alias.txt");
        try { Files.createSymbolicLink(alias.toPath(), outside.toPath()); }
        catch (IOException | UnsupportedOperationException unavailable) {
            org.junit.Assume.assumeNoException(unavailable);
        }
        try { files.delete(alias); fail("Symbolic link accepted"); }
        catch (IOException expected) {
            assertTrue(outside.exists());
            assertTrue(Files.isSymbolicLink(alias.toPath()));
        }
    }

    @Test public void clearRemovesFilesBeyondTheDisplayLimitButPreservesPartialTransfers() throws Exception {
        ReceivedFiles files = new ReceivedFiles(temporary.newFolder("received"));
        File partial = files.begin();
        for (int i = 0; i < 105; i++) files.complete(files.begin(), "upload-" + i + ".txt");
        assertEquals(100, files.recent().size());
        File folder = new File(files.directory(), "folder");
        assertTrue(folder.mkdir());
        File nested = new File(folder, "keep.txt");
        assertTrue(nested.createNewFile());
        files.clear();
        assertTrue(files.recent().isEmpty());
        assertTrue(partial.exists());
        assertTrue(nested.exists());
        assertEquals(2, files.directory().list().length);
        files.clear();
        assertTrue(files.recent().isEmpty());
    }
}
