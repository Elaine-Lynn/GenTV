package com.gentv.tv;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CompactSettingsSheetTest {
    @Test public void bothDialogsFitTheTvCanvasAndTheHostViewport() {
        assertEquals(560, KeyMappingDialog.WIDTH_DP);
        assertEquals(548, DesktopGuardDialog.WIDTH_DP);
        assertEquals(24, CompactSettingsSheet.PANEL_PADDING_DP);
        assertEquals(21, CompactSettingsSheet.TITLE_SP);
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

    @Test public void mappingSectionsFollowTheSingleColumnAndSkipDisabledAdd() throws Exception {
        String dialog = source("KeyMappingDialog");
        inOrder(dialog, "sheet.add(header", "section(R.string.key_mapping_device_service", "sheet.add(modelChoice.row",
                "sheet.add(serviceButton.row", "sheet.add(globalSettingsKey", "section(R.string.key_mapping_rules",
                "sheet.add(mappings", "sheet.add(add");
        inOrder(dialog, "rows.add(modelChoice.row)", "rows.add(serviceButton.row)", "rows.add(globalSettingsKey)",
                "rows.add(mappings.getChildAt(i))", "if (add.isEnabled()) rows.add(add)", "setNextFocusUpId", "setNextFocusDownId");
        assertTrue(dialog.contains("heading.setFocusable(false)"));
        assertTrue(dialog.contains("sheet.addChevron(row)"));
        assertTrue(dialog.contains("globalSwitch.setChecked(intercept)"));
        assertTrue(source("CompactSettingsSheet").contains("smoothScrollBy(0, delta)"));
        assertFalse(dialog.contains("R.string.key_mapping_step_"));
    }

    @Test public void guardKeepsThreeMainRowsAndTheConditionalConflictAction() throws Exception {
        String dialog = source("DesktopGuardDialog");
        inOrder(dialog, "sheet.title(R.string.watchdog_title)", "sheet.new Status(true)",
                "home = row(R.string.quick_default_home", "toggle = toggleRow()", "conflict = row(",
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

    @Test public void switchUsesMonochromeStatesAndMirrorsItsThumbForRtl() {
        assertEquals(36, GuardToggleButton.WIDTH_DP);
        assertEquals(20, GuardToggleButton.HEIGHT_DP);
        assertEquals(QuickSettingsGlass.LIGHT, GuardToggleButton.trackColor(true, false));
        assertEquals(QuickSettingsGlass.DARK, GuardToggleButton.thumbColor(true, false));
        assertEquals(0x36FFFFFF, GuardToggleButton.trackColor(false, false));
        assertEquals(0xFFC5CAD3, GuardToggleButton.thumbColor(false, false));
        assertEquals(QuickSettingsGlass.DARK, GuardToggleButton.trackColor(true, true));
        assertEquals(QuickSettingsGlass.LIGHT, GuardToggleButton.thumbColor(true, true));
        assertEquals(0xFFC5CBD2, GuardToggleButton.trackColor(false, true));
        assertEquals(QuickSettingsGlass.DARK, GuardToggleButton.thumbColor(false, true));
        assertEquals(0f, GuardToggleButton.thumbPosition(0f, false), 0f);
        assertEquals(1f, GuardToggleButton.thumbPosition(1f, false), 0f);
        assertEquals(1f, GuardToggleButton.thumbPosition(0f, true), 0f);
        assertEquals(0f, GuardToggleButton.thumbPosition(1f, true), 0f);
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
