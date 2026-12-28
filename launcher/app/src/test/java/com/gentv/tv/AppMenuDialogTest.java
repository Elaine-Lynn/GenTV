package com.gentv.tv;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AppMenuDialogTest {
    @Test public void addsOneDividerBeforeTheDangerGroup() {
        List<FolderSheet.Row> rows = Arrays.asList(row(false), row(false), row(true), row(true));
        assertFalse(AppMenuDialog.startsDangerGroup(rows, 0));
        assertFalse(AppMenuDialog.startsDangerGroup(rows, 1));
        assertTrue(AppMenuDialog.startsDangerGroup(rows, 2));
        assertFalse(AppMenuDialog.startsDangerGroup(rows, 3));
        assertFalse(AppMenuDialog.startsDangerGroup(Arrays.asList(row(true), row(true)), 0));
    }

    @Test public void dividerIsDecorativeAndDpadLinksOnlyAdjacentActions() throws Exception {
        // These View contracts are checked at their bindings, since the launcher unit tests run on the JVM.
        String menu = source("AppMenuDialog");
        String divider = menu.substring(menu.indexOf("private View divider()"), menu.indexOf("private View actionRow("));
        assertTrue(divider.contains("divider.setFocusable(false)"));
        assertTrue(divider.contains("divider.setClickable(false)"));
        assertTrue(divider.contains("View.IMPORTANT_FOR_ACCESSIBILITY_NO"));
        assertTrue(divider.contains("ViewGroup.LayoutParams.MATCH_PARENT, 1)"));
        assertFalse(divider.contains("setId("));
        int insert = menu.indexOf("column.addView(divider(), dividerParams())");
        int bindAction = menu.indexOf("View action = actionRow", insert);
        int linkDown = menu.indexOf("previous.setNextFocusDownId(action.getId())", bindAction);
        int linkUp = menu.indexOf("action.setNextFocusUpId(previous.getId())", bindAction);
        assertTrue(insert >= 0 && bindAction > insert && linkDown > bindAction && linkUp > bindAction);
        assertTrue(menu.indexOf("previous = action;", linkUp) > linkUp);
        assertTrue(menu.contains("row.setId(View.generateViewId())"));
        assertTrue(menu.contains("row.setFocusable(true)"));
    }

    @Test public void compactListLeavesSpaceAroundTheFocusedCapsule() throws Exception {
        assertEquals(272, AppMenuDialog.WIDTH_DP);
        assertEquals(37, AppMenuDialog.ROW_DP);
        String menu = source("AppMenuDialog");
        assertTrue(menu.contains("new FocusScrollView(getContext())"));
        assertTrue(menu.contains("column.setClipChildren(false)"));
        assertTrue(menu.contains("column.setClipToPadding(false)"));
        assertTrue(menu.contains("column.setPadding(px(2), px(4), px(2), px(4))"));
        assertTrue(menu.contains("allowFocusOverflow(sheet)"));
    }

    @Test public void folderLongPressesForwardTheTileToTheSameSpotlightAsApps() throws Exception {
        String activity = source("MainActivity");
        assertTrue(activity.contains("DesktopFolders.edit(this, key, card); return;"));
        assertTrue(activity.contains("manageSystemFolder(card); return;"));
        assertTrue(activity.contains("FolderSheet.list(this, name, getString(R.string.folder_manage), rows, anchor,"));
        assertTrue(source("DesktopFolders").contains(
                "FolderSheet.list(ctx, name, ctx.getString(R.string.folder_manage), rows, anchor,"));
        assertTrue(source("FolderSheet").contains("new AppMenuDialog(activity, title, subtitle, rows, anchor, pick)"));
        assertTrue(source("AppMenuDialog").contains("TileSpotlight.capture(anchor, density)"));
    }

    @Test public void theFolderGridManageButtonsStillOpenWithoutAnchors() throws Exception {
        String adapter = source("AppAdapter");
        assertTrue(adapter.contains("()->DesktopFolders.edit((Activity)ctx,key)"));
        assertTrue(adapter.contains("home::manageSystemFolder"));
        assertTrue(source("DesktopFolders").contains("edit(ctx, key, null);"));
        assertTrue(source("MainActivity").contains("manageSystemFolder(null);"));
    }

    private static FolderSheet.Row row(boolean destructive) {
        return new FolderSheet.Row(null, true, "App action", null, destructive);
    }

    private static String source(String type) throws Exception {
        return new String(Files.readAllBytes(Paths.get("src/main/java/com/gentv/tv", type + ".java")),
                StandardCharsets.UTF_8);
    }
}
