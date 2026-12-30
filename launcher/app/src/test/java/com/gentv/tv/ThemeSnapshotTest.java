package com.gentv.tv;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.*;

public class ThemeSnapshotTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test public void pendingDirectoryRetainsCachedThemeAndPreferences() throws Exception {
        File copy = temp.newFile("config.json");
        Files.write(copy.toPath(), "{\"columns\":6}".getBytes(StandardCharsets.UTF_8));
        ThemeSnapshot pending = ThemeSnapshot.load(copy, null);
        assertEquals(6, pending.overlay.getInt("columns"));
        assertTrue(copy.isFile());
        assertFalse(pending.resetsChoices("old:revision"));
    }

    @Test public void accessibleDirectoryRefreshesThemeAndDetectsRealRemoval() throws Exception {
        File directory = temp.newFolder();
        File config = new File(directory, "config.json");
        File copy = temp.newFile("config.json");
        Files.write(config.toPath(), "{\"columns\":5}".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(directory, "theme_revision").toPath(), "new".getBytes(StandardCharsets.UTF_8));
        ThemeSnapshot loaded = ThemeSnapshot.load(copy, directory);
        assertTrue(loaded.differsFrom(ThemeSnapshot.cached(copy)));
        assertTrue(loaded.resetsChoices("old:revision"));
        assertFalse(loaded.resetsChoices(loaded.signature));
        assertEquals(5, ThemeSnapshot.cached(copy).overlay.getInt("columns"));

        Files.delete(config.toPath());
        ThemeSnapshot removed = ThemeSnapshot.load(copy, directory);
        assertTrue(removed.resetsChoices(loaded.signature));
        assertNull(removed.overlay);
        assertFalse(copy.exists());
    }

    @Test public void emptyDirectoryWithoutPreviousThemeNeedsNoRebuild() throws Exception {
        File directory = temp.newFolder();
        File copy = new File(temp.newFolder(), "config.json");
        ThemeSnapshot firstFrame = ThemeSnapshot.cached(copy);
        ThemeSnapshot ready = ThemeSnapshot.load(copy, directory);
        assertFalse(ready.differsFrom(firstFrame));
        assertFalse(ready.resetsChoices(null));
        assertTrue(ready.resetsChoices("old:revision"));
    }

    @Test public void explicitResetRevisionDiffersEvenWhenBothOverlaysAreEmpty() throws Exception {
        File directory = temp.newFolder();
        File copy = new File(temp.newFolder(), "config.json");
        ThemeSnapshot cached = ThemeSnapshot.cached(copy);
        Files.write(new File(directory, "theme_revision").toPath(), "reset".getBytes(StandardCharsets.US_ASCII));
        ThemeSnapshot reset = ThemeSnapshot.load(copy, directory);
        assertTrue(reset.differsFrom(cached));
        assertFalse(reset.differsFrom(ThemeSnapshot.load(copy, directory)));
    }

    @Test public void unreadableDirectoryAndIncompleteThemeKeepLastGoodCopy() throws Exception {
        File directory = temp.newFolder();
        File copy = temp.newFile("config.json");
        Files.write(copy.toPath(), "{\"columns\":7}".getBytes(StandardCharsets.UTF_8));
        assertFalse(ThemeSnapshot.load(copy, new File(directory, "missing")).resetsChoices("old"));
        Files.write(new File(directory, "config.json").toPath(), new byte[]{'{'});
        ThemeSnapshot incomplete = ThemeSnapshot.load(copy, directory);
        assertEquals(7, incomplete.overlay.getInt("columns"));
        assertFalse(incomplete.resetsChoices("old"));
        assertTrue(copy.isFile());
    }
}
