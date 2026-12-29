package com.gentv.tv;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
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

    @Test public void defaultMotionEnablesSpotlightBlurWithoutAdvancedEffects() throws Exception {
        String defaults = read("src/main/res/values/config.xml");
        assertTrue(defaults.contains("<bool name=\"animations\">true</bool>"));
        assertTrue(defaults.contains("<bool name=\"advanced_effects\">false</bool>"));
        assertTrue(TileSpotlight.blurEnabled(28, true));
        assertTrue(TileSpotlight.blurEnabled(21, true));
        assertTrue(TileSpotlight.blurEnabled(34, true));
        assertFalse(TileSpotlight.blurEnabled(28, false));
        assertFalse(TileSpotlight.blurEnabled(20, true));
        assertTrue(source("AppMenuDialog").contains("setFullscreenContent(layer)"));
        assertTrue(source("TvDialog").contains(
                "DialogBackdrop.spotlight(fullscreen, host.getWindow(), fullscreen::setFrame)"));
        assertTrue(source("DialogBackdrop").contains("TileSpotlight.blurEnabled(Build.VERSION.SDK_INT, animations)"));
    }

    @Test public void spotlightBlurSoftensEdgesWellPastTheRegularDialogRadius() {
        int width = DialogBlur.sampleSize(1920, TileSpotlight.BLUR_SAMPLE);
        assertEquals(240, width);
        assertEquals(135, DialogBlur.sampleSize(1080, TileSpotlight.BLUR_SAMPLE));
        int[] edge = new int[width];
        Arrays.fill(edge, 0, width / 2, 0xFF000000);
        Arrays.fill(edge, width / 2, width, 0xFFFFFFFF);
        DialogBlur.blur(edge, width, 1, TileSpotlight.BLUR_RADIUS);
        assertEquals(0xFF000000, edge[105]);
        assertEquals(0xFF0B0B0B, edge[109]);
        assertEquals(0xFFF3F3F3, edge[130]);
        assertEquals(0xFFFFFFFF, edge[134]);
    }

    @Test public void captureWorkspaceReusesArraysAcrossThumbnailSizes() {
        DialogBlur.Workspace workspace = new DialogBlur.Workspace();
        int[] large = workspace.pixels(12);
        Arrays.fill(large, 0xFFFFFFFF);
        large[0] = large[1] = 0xFF000000;
        int[] expected = Arrays.copyOf(large, 6);
        DialogBlur.blur(expected, 3, 2, 4);

        assertSame(large, workspace.pixels(6));
        workspace.blur(large, 3, 2, 4);
        assertArrayEquals(expected, Arrays.copyOf(large, 6));
        assertEquals(0xFFFFFFFF, large[11]);
    }

    @Test public void closingReleasesTheDisplayedFrameAndDiscardsAnyLateCapture() {
        List<String> displayed = new ArrayList<>();
        List<String> discarded = new ArrayList<>();
        DialogBlur.Snapshot<String> snapshot = new DialogBlur.Snapshot<>(displayed::add, discarded::add);
        int stale = snapshot.begin();
        int current = snapshot.begin();
        snapshot.finish(stale, "superseded", true);
        snapshot.finish(current, "shown", true);
        snapshot.finish(snapshot.begin(), "failed", false);
        int pending = snapshot.begin();
        snapshot.close();
        snapshot.close();
        assertFalse(snapshot.isCurrent(pending));
        snapshot.finish(pending, "late", true);
        assertEquals(Arrays.asList("shown", null), displayed);
        assertEquals(Arrays.asList("superseded", "failed", "late"), discarded);
    }

    @Test public void fullscreenBackdropDrawsBelowTheSharpTileAndMenuAndClearsOnDetach() throws Exception {
        String menu = source("AppMenuDialog");
        String backdrop = source("FullscreenBackdrop");
        assertTrue(menu.contains("MenuLayer extends FullscreenBackdrop"));
        assertTrue(menu.contains("addView(sheet)"));
        int blur = backdrop.indexOf("frame.draw(this, canvas, bounds, 0, blur)");
        assertTrue(blur >= 0 && backdrop.indexOf("canvas.drawColor(", blur) > blur);
        int background = menu.indexOf("super.onDraw(canvas)");
        assertTrue(background >= 0 && menu.indexOf("spotlight.draw(canvas", background) > background);
        assertTrue(menu.contains("spotlight = null;"));
        assertTrue(menu.contains("onDetachedFromWindow() {\n            release();"));
    }

    @Test public void folderGridBindsFullscreenCaptureBeforeShowAndReleasesItWithHome() throws Exception {
        String folder = source("FolderSheet");
        assertTrue(folder.contains("FolderSheet s = new FolderSheet(activity, 640, true)"));
        assertTrue(folder.contains("layer.addView(sheet, new FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))"));
        assertTrue(folder.contains("dialog.setFullscreenContent(layer)"));
        String dialog = source("TvDialog");
        assertTrue(dialog.contains("window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)"));
        int show = dialog.indexOf("@Override public void show()");
        int start = dialog.indexOf("startFullscreenCapture()", show);
        int attach = dialog.indexOf("super.show()", show);
        assertTrue(show >= 0 && start > show && attach > start);
        int captureMethod = dialog.indexOf("private void startFullscreenCapture()");
        int bind = dialog.indexOf("fullscreen.bindCapture(this::closeBackdrop)", captureMethod);
        int capture = dialog.indexOf("DialogBackdrop.spotlight(fullscreen, host.getWindow(), fullscreen::setFrame)", captureMethod);
        assertTrue(captureMethod >= 0 && bind > captureMethod && capture > bind);
        assertTrue(dialog.contains("onStop() {\n        releaseBackdrop();"));
        assertTrue(dialog.contains("backdrop.close();\n            backdrop = null;"));
        assertTrue(source("DialogBackdrop").contains("onViewDetachedFromWindow(View view) { close(); }"));
        String home = source("MainActivity");
        assertTrue(home.contains("onPause() {\n        DialogBackdrop.dismissFullscreen(this);"));
    }

    private static FolderSheet.Row row(boolean destructive) {
        return new FolderSheet.Row(null, true, "App action", null, destructive);
    }

    private static String source(String type) throws Exception {
        return read("src/main/java/com/gentv/tv/" + type + ".java");
    }

    private static String read(String path) throws Exception {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }
}
