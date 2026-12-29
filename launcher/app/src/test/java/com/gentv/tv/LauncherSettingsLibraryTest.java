package com.gentv.tv;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LauncherSettingsLibraryTest {
    @Test public void removedAppsClickOpensThePopupFromSettingsWithoutFinishing() throws Exception {
        String settings = source("LauncherSettingsActivity");
        assertTrue(settings.contains("removedApps.bindLink(v -> showRemovedApps(config))"));
        String opening = between(settings, "private void showRemovedApps(", "private void refocusRemovedApps(");
        assertTrue(opening.contains("AppLibraryDialog.fromSettings(this,"));
        assertTrue(opening.contains("removedAppsLibrary.show()"));
        assertFalse(opening.contains("finish("));
        assertFalse(opening.contains("setResult("));
        assertFalse(opening.contains("startActivity("));
        assertTrue(opening.contains("removedAppsLibrary = null"));
        assertTrue(opening.contains("refocusRemovedApps()"));
        assertTrue(settings.contains("findViewById(R.id.moreAppsChoice).requestFocus()"));
        assertFalse(source("MainActivity").contains("EXTRA_MORE_APPS"));
        assertFalse(source("QuickSettingsActivity").contains("EXTRA_MORE_APPS"));
    }

    @Test public void dialogUsesFullscreenHostGlassAndHomeReloadsThePersistedChanges() throws Exception {
        String library = source("AppLibraryDialog");
        assertTrue(library.contains("dialog.setFullscreenPanel(panel, catalogWidth, dp(pick == null ? CATALOG_HEIGHT_DP : PICKER_HEIGHT_DP))"));
        assertTrue(library.contains("dialog.show()"));
        assertTrue(library.contains("if (dialog.isShowing()) dialog.dismiss()"));
        assertTrue(source("AboutSheet").contains("dialog.setFullscreenPanel(sheet,"));
        assertTrue(source("QuickSettingsActivity").contains("infoDialog.dismiss()"));
        String change = between(library, "private void changeHome(", "private void updateSelectionFocus(");
        assertTrue(change.contains("LibraryApps.save(activity, pkg, add)"));
        assertTrue(change.contains("refresh()"));
        assertTrue(library.contains("SystemSettings.uninstall(activity, pkg)"));
        String home = source("MainActivity");
        assertTrue(between(home, "protected void onResume()", "private void refreshUpdateDot()")
                .contains("applyDesktopChange()"));
        String reload = between(home, "private void applyDesktopChange()", "private void restoreFocus()");
        assertTrue(reload.contains("DesktopStore.revision(this)"));
        assertTrue(reload.contains("reloadApps(false)"));
    }

    @Test public void savedCardStaysLockedUntilTheLatestCatalogueRefresh() throws Exception {
        String library = source("AppLibraryDialog");
        String change = between(library, "private void changeHome(", "private void updateSelectionFocus(");
        int guard = change.indexOf("if (pendingHomeChanges.contains(pkg)) return;");
        int save = change.indexOf("LibraryApps.save(activity, pkg, add)");
        int lock = change.indexOf("pendingHomeChanges.add(pkg)");
        assertTrue(guard >= 0 && guard < save && save < lock && lock < change.indexOf("changed.run()"));
        String result = between(library, "KNOWN.keySet().retainAll", "private static void addLaunchers");
        assertTrue(result.indexOf("!loads.isLatest(load)") < result.indexOf("pendingHomeChanges.clear()"));
        assertTrue(result.contains("if (!waitingForHome) pendingHomeChanges.clear()"));
        assertTrue(library.contains("waitingForHome = false;\n            refresh();"));
    }

    private static String between(String source, String start, String end) {
        int from = source.indexOf(start);
        int to = source.indexOf(end, from);
        assertTrue(from >= 0 && to > from);
        return source.substring(from, to);
    }

    private static String source(String className) throws Exception {
        File file = new File("src/main/java/com/gentv/tv", className + ".java");
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }
}
