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
}
