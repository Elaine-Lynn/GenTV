package com.gentv.tv;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CompactSettingsSheetTest {
    @Test public void bothDialogsFitTheTvCanvasAndTheHostViewport() {
        assertEquals(585, KeyMappingDialog.WIDTH_DP);
        assertEquals(548, DesktopGuardDialog.WIDTH_DP);
        assertEquals(24, CompactSettingsSheet.PANEL_PADDING_DP);
        assertEquals(21, CompactSettingsSheet.TITLE_SP);
        assertEquals(20, CompactSettingsSheet.STEP_NODE_DP);
        assertEquals(46, CompactSettingsSheet.ROW_DP);
        assertEquals(46, DesktopGuardDialog.ROW_DP);
        assertEquals(8, CompactSettingsSheet.ROW_GAP_DP);
        assertEquals(54, KeyMappingDialog.SERVICE_ROW_DP);
        assertEquals(42, KeyMappingDialog.ADD_BUTTON_DP);
        assertEquals(10, CompactSettingsSheet.BANNER_RADIUS_DP);
        assertEquals(840, CompactSettingsSheet.windowWidth(1920, 840, 72));
        assertEquals(452, CompactSettingsSheet.windowWidth(500, 560, 48));
        assertEquals(672, CompactSettingsSheet.viewportHeight(720, 48, Integer.MAX_VALUE));
        assertEquals(500, CompactSettingsSheet.viewportHeight(720, 48, 500));
    }

    @Test public void timelineFollowsProfileAndServiceReadiness() {
        assertEquals(CompactSettingsSheet.StepState.PENDING, KeyMappingDialog.profileStepState(false));
        assertEquals(CompactSettingsSheet.StepState.COMPLETE, KeyMappingDialog.profileStepState(true));
        assertEquals(CompactSettingsSheet.StepState.CURRENT, KeyMappingDialog.serviceStepState(false));
        assertEquals(CompactSettingsSheet.StepState.COMPLETE, KeyMappingDialog.serviceStepState(true));
        assertEquals(CompactSettingsSheet.StepState.PENDING, KeyMappingDialog.mappingStepState(false, false, 0));
        assertEquals(CompactSettingsSheet.StepState.PENDING, KeyMappingDialog.mappingStepState(true, false, 0));
        assertEquals(CompactSettingsSheet.StepState.PENDING, KeyMappingDialog.mappingStepState(false, true, 0));
        assertEquals(CompactSettingsSheet.StepState.COMPLETE, KeyMappingDialog.mappingStepState(true, true, 1));
        assertEquals(CompactSettingsSheet.StepState.COMPLETE, KeyMappingDialog.mappingStepState(true, false, 2));
        assertEquals(CompactSettingsSheet.StepState.CURRENT, KeyMappingDialog.mappingStepState(true, true, 0));
    }

    @Test public void mappingTimelineFollowsTheSingleColumnAndSkipsDisabledAdd() throws Exception {
        String dialog = source("KeyMappingDialog");
        inOrder(dialog, "sheet.add(header", "sheet.addStep(1, R.string.key_mapping_choose_model", "profileStep.add(modelChoice.row",
                "sheet.addStep(2, R.string.key_mapping_service_step", "serviceStep.add(serviceButton.row",
                "serviceStep.add(globalSettingsKey", "sheet.addStep(3, R.string.key_mapping_rules",
                "mappingStep.add(mappings", "mappingStep.add(add");
        inOrder(dialog, "boolean connected = keysConnected()", "serviceStep.setState(serviceStepState(connected))",
                "mappingStep.setState(mappingStepState(hasModelProfile, connected, mappingCount))", "add.setEnabled(connected)",
                "add.setFocusable(connected)", "linkRows()");
        inOrder(dialog, "rows.add(modelChoice.row)", "rows.add(serviceButton.row)", "rows.add(globalSettingsKey)",
                "rows.add(mappings.getChildAt(i))", "if (add.isEnabled()) rows.add(add)", "setNextFocusUpId", "setNextFocusDownId");
        String sheet = source("CompactSettingsSheet");
        inOrder(sheet, "Step(int number", "rail.setFocusable(false)", "rail.setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS)",
                "heading.setFocusable(false)", "heading.setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS)");
        assertTrue(dialog.contains("sheet.addChevron(row)"));
        assertTrue(dialog.contains("globalSwitch.setChecked(intercept)"));
        assertTrue(sheet.contains("smoothScrollBy(0, delta)"));
    }

    @Test public void guardKeepsThreeMainRowsAndTheConditionalConflictAction() throws Exception {
        String dialog = source("DesktopGuardDialog");
        inOrder(dialog, "sheet.title(R.string.watchdog_title)", "sheet.new Status(true)",
                "home = row(R.string.quick_default_home", "sheet.addSection(R.string.watchdog_fallback_section",
                "toggle = toggleRow()", "conflict = row(",
                "revival = row(R.string.watchdog_revival");
        assertTrue(dialog.contains("conflict.row.setVisibility(hasConflict ? View.VISIBLE : View.GONE)"));
        assertTrue(dialog.contains("if (toggleButton.isChecked() != enabled) toggleButton.setChecked(enabled)"));
        assertTrue(dialog.contains("if (updatingToggle) return;"));
        assertTrue(dialog.contains("DesktopGuard.setEnabled(host, checked)"));
        assertEquals(CompactSettingsSheet.Tone.GREEN, DesktopGuardDialog.bannerTone(DesktopGuardState.Status.NEED_RECOVERY));
        assertEquals(CompactSettingsSheet.Tone.GREEN, DesktopGuardDialog.bannerTone(DesktopGuardState.Status.READY));
        assertEquals(CompactSettingsSheet.Tone.AMBER, DesktopGuardDialog.bannerTone(DesktopGuardState.Status.NEED_SERVICE));
        assertEquals(CompactSettingsSheet.Tone.AMBER, DesktopGuardDialog.bannerTone(DesktopGuardState.Status.OFF));
    }

    @Test public void defaultHomeTakesPriorityOverEveryGuardPrompt() {
        for (DesktopGuardState.Status status : DesktopGuardState.Status.values()) {
            assertEquals(R.string.watchdog_default_ready, DesktopGuardDialog.bannerMessage(true, status, true, true));
            assertEquals(R.string.watchdog_default_ready, DesktopGuardDialog.bannerMessage(true, status, false, false));
        }
        assertEquals(R.string.watchdog_need_recovery,
                DesktopGuardDialog.bannerMessage(false, DesktopGuardState.Status.NEED_RECOVERY, true, false));
        assertEquals(R.string.watchdog_legacy_needs_access,
                DesktopGuardDialog.bannerMessage(false, DesktopGuardState.Status.NEED_SERVICE, false, false));
        assertEquals(R.string.watchdog_need_usage,
                DesktopGuardDialog.bannerMessage(false, DesktopGuardState.Status.READY, true, true));
    }

    @Test public void compactDialogsUseTheFullscreenLifecycle() throws Exception {
        assertTrue(source("DesktopGuardDialog").contains("sheet.attachTo(this, WIDTH_DP)"));
        assertTrue(source("KeyMappingDialog").contains("sheet.attachTo(this, WIDTH_DP)"));
        inOrder(source("CompactSettingsSheet"), "new FullscreenBackdrop(", "layer.addView(this", "dialog.setFullscreenContent(layer)");
        inOrder(source("QuickSettingsActivity"), "void onPause()", "desktopGuardDialog.pauseFullscreenBackdrop()",
                "keyMappingDialog.pauseFullscreenBackdrop()", "void onDestroy()", "DialogBackdrop.dismissFullscreen(this)");
        inOrder(source("TvDialog"), "void pauseFullscreenBackdrop()", "fullscreen.clearFrame()");
    }

    @Test public void switchesUseGreenWhenOnAndBackgroundSpecificGraysWhenOff() {
        assertEquals(0xFF2FC66B, ToggleAppearance.trackColor(true, false));
        assertEquals(0xFFFFFFFF, ToggleAppearance.thumbColor(true, false));
        assertEquals(0xFF2FC66B, ToggleAppearance.trackColor(true, true));
        assertEquals(0xFFFFFFFF, ToggleAppearance.thumbColor(true, true));

        assertEquals(0x38FFFFFF, ToggleAppearance.trackColor(false, false));
        assertEquals(0x26FFFFFF, ToggleAppearance.trackStrokeColor(false));
        assertEquals(0xD8FFFFFF, ToggleAppearance.thumbColor(false, false));
        assertEquals(0xFFD1D7E2, ToggleAppearance.trackColor(false, true));
        assertEquals(0x1A000000, ToggleAppearance.trackStrokeColor(true));
        assertEquals(0xFFFFFFFF, ToggleAppearance.thumbColor(false, true));
    }

    @Test public void bothSwitchWidgetsUseTheSharedRendererAndTheirRowFocus() throws Exception {
        inOrder(source("GuardToggleButton"), "ToggleAppearance.draw(",
                "switchMotion.progress(), getLayoutDirection() == LAYOUT_DIRECTION_RTL, rowFocused)");
        inOrder(source("LauncherSettingRow"), "private void drawSwitch(", "ToggleAppearance.draw(",
                "switchMotion.progress(), getLayoutDirection() == LAYOUT_DIRECTION_RTL, isFocused())");
    }

    @Test public void switchKeepsItsSizeAndMirrorsItsThumbForRtl() {
        assertEquals(36, GuardToggleButton.WIDTH_DP);
        assertEquals(20, GuardToggleButton.HEIGHT_DP);
        assertEquals(0f, ToggleAppearance.thumbPosition(0f, false), 0f);
        assertEquals(1f, ToggleAppearance.thumbPosition(1f, false), 0f);
        assertEquals(1f, ToggleAppearance.thumbPosition(0f, true), 0f);
        assertEquals(0f, ToggleAppearance.thumbPosition(1f, true), 0f);
    }

    @Test public void switchThumbStretchesOnlyInTransitAndSettlesRound() {
        assertEquals(1f, ToggleAppearance.thumbScale(0f), 0f);
        assertEquals(1.17f, ToggleAppearance.thumbScale(0.5f), 0.0001f);
        assertEquals(ToggleAppearance.thumbScale(0.25f), ToggleAppearance.thumbScale(0.75f), 0.0001f);
        assertEquals(1f, ToggleAppearance.thumbScale(1f), 0f);
    }

    @Test public void focusFollowsBothCodesWhenAnEditedMappingMoves() {
        List<RemoteKeyMappings.Entry> rebuilt = Arrays.asList(mapping(1, 20), mapping(2, 10), mapping(1, 10));
        assertEquals(2, KeyMappingDialog.rowAfterChange(rebuilt, 1, 10, 0));
    }

    @Test public void removingAMappingChoosesTheNextRowOrThePreviousAtTheEnd() throws Exception {
        List<RemoteKeyMappings.Entry> remaining = Arrays.asList(mapping(1, 10), mapping(3, 30));
        assertEquals(0, KeyMappingDialog.rowAfterChange(remaining, 2, 20, 0));
        assertEquals(1, KeyMappingDialog.rowAfterChange(remaining, 2, 20, 1));
        assertEquals(1, KeyMappingDialog.rowAfterChange(remaining, 2, 20, 2));
        assertEquals(-1, KeyMappingDialog.rowAfterChange(Collections.emptyList(), 2, 20, 0));
        String dialog = source("KeyMappingDialog");
        assertTrue(dialog.contains("add.isEnabled() ? add : serviceButton.row"));
        assertTrue(dialog.contains("previous.getWindowToken() != null"));
    }

    @Test public void connectionListenersRefreshUntilUnregistered() throws Exception {
        AtomicInteger refreshes = new AtomicInteger();
        Runnable listener = refreshes::incrementAndGet;
        HomeKeyService.addConnectionListener(listener);
        try {
            HomeKeyService.addConnectionListener(listener);
            HomeKeyService.keyServiceConnectionChanged();
            HomeKeyService.keyServiceConnectionChanged();
            assertEquals(2, refreshes.get());
        } finally {
            HomeKeyService.removeConnectionListener(listener);
        }
        HomeKeyService.keyServiceConnectionChanged();
        assertEquals(2, refreshes.get());

        String dialog = source("KeyMappingDialog");
        inOrder(dialog, "onStart()", "addConnectionListener(connectionListener)", "refreshStatus()",
                "onStop()", "removeConnectionListener(connectionListener)");
        for (String type : new String[]{"HomeKeyService", "InputKeyService"}) {
            String service = source(type);
            inOrder(service, "onServiceConnected()", "if (!connected)", "keyServiceConnectionChanged()");
            inOrder(service, "onUnbind(", "clearConnection()");
            inOrder(service, "onDestroy()", "clearConnection()");
        }
    }

    @Test public void arrowsAndSwitchInheritTheActualRowDirection() throws Exception {
        String sheet = source("CompactSettingsSheet");
        assertTrue(sheet.contains("row.setLayoutDirection(LAYOUT_DIRECTION_INHERIT)"));
        inOrder(sheet, "void addTrailing(", "view.setLayoutDirection(LAYOUT_DIRECTION_INHERIT)",
                "row.addView(view, params)");
        assertTrue(sheet.contains("directionalArrow(\"›\", \"‹\""));
        assertTrue(sheet.contains("directionalArrow(\"→\", \"←\""));
        inOrder(sheet, "onRtlPropertiesChanged(int direction)", "direction == LAYOUT_DIRECTION_RTL ? rtl : ltr");
        assertFalse(sheet.contains("getConfiguration().getLayoutDirection()"));
        assertTrue(source("KeyMappingDialog").contains("sheet.addMappingArrow(row)"));
        assertTrue(source("GuardToggleButton").contains("getLayoutDirection() == LAYOUT_DIRECTION_RTL"));
    }

    private static RemoteKeyMappings.Entry mapping(int key, int scan) {
        return new RemoteKeyMappings.Entry(key, scan, "example.tv");
    }

    private static void inOrder(String source, String... markers) {
        int from = 0;
        for (String marker : markers) {
            int next = source.indexOf(marker, from);
            assertTrue("Missing or out of order: " + marker, next >= from);
            from = next + marker.length();
        }
    }

    private static String source(String type) throws Exception {
        return new String(Files.readAllBytes(Paths.get("src/main/java/com/gentv/tv", type + ".java")), StandardCharsets.UTF_8);
    }
}
