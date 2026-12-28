package com.gentv.tv;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class GlassDialogTest {
    @Test public void blurChoosesNativeOnlyForAnEnabledWindowSurface() {
        for (int sdk = 17; sdk <= 20; sdk++) {
            assertEquals(DialogBlur.GLASS, DialogBlur.mode(sdk, false, true, true, false));
        }
        assertEquals(DialogBlur.SNAPSHOT, DialogBlur.mode(21, false, true, false, false));
        assertEquals(DialogBlur.SNAPSHOT, DialogBlur.mode(30, false, true, true, false));
        assertEquals(DialogBlur.SNAPSHOT, DialogBlur.mode(31, false, true, false, false));
        assertEquals(DialogBlur.SNAPSHOT, DialogBlur.mode(36, false, false, true, false));
        assertEquals(DialogBlur.NATIVE, DialogBlur.mode(31, false, true, true, false));
        assertEquals(DialogBlur.GLASS, DialogBlur.mode(36, true, true, true, false));
        assertEquals(DialogBlur.GLASS, DialogBlur.mode(23, true, false, false, false));
    }

    @Test public void nestedGlassSkipsBothBlurPaths() {
        assertEquals(DialogBlur.GLASS, DialogBlur.mode(30, false, false, false, true));
        assertEquals(DialogBlur.GLASS, DialogBlur.mode(36, false, true, false, true));
        assertEquals(DialogBlur.GLASS, DialogBlur.mode(36, false, true, true, true));
    }

    @Test public void nativeListenerStartsOnAttachAndIsReleasedOnce() {
        DialogBlur.Attachment attachment = new DialogBlur.Attachment();
        AtomicInteger starts = new AtomicInteger();
        AtomicInteger stops = new AtomicInteger();
        DialogBlur.Attachment.Register register = () -> {
            starts.incrementAndGet();
            return stops::incrementAndGet;
        };
        assertEquals(0, starts.get());
        attachment.attach(register);
        attachment.attach(register);
        assertEquals(1, starts.get());
        attachment.release();
        attachment.release();
        attachment.attach(register);
        assertEquals(1, starts.get());
        assertEquals(1, stops.get());
    }

    @Test public void failedOrDismissedOpeningCannotRegisterOnALateAttach() {
        DialogBlur.Attachment attachment = new DialogBlur.Attachment();
        attachment.release();
        attachment.attach(() -> { throw new AssertionError("released surface registered for blur"); });
    }

    @Test public void releaseDuringAttachmentImmediatelyUnregisters() {
        DialogBlur.Attachment attachment = new DialogBlur.Attachment();
        AtomicInteger stops = new AtomicInteger();
        attachment.attach(() -> {
            attachment.release();
            return stops::incrementAndGet;
        });
        attachment.release();
        assertEquals(1, stops.get());
    }

    @Test public void samplingRoundsUpEvenForAnOddSizedHost() {
        assertEquals(175, DialogBlur.sampleSize(1920));
        assertEquals(99, DialogBlur.sampleSize(1080));
        assertEquals(117, DialogBlur.sampleSize(1280));
        assertEquals(66, DialogBlur.sampleSize(720));
        assertEquals(1, DialogBlur.sampleSize(7));
    }

    @Test public void cropUsesScreenOriginsAndClipsAllFourEdges() {
        int[] clip = new int[4];
        assertTrue(DialogBlur.clip(20, 10, 1920, 1080, 1800, 1040, 0, 0, 300, 100, clip));
        assertArrayEquals(new int[]{0, 0, 140, 50}, clip);
        assertTrue(DialogBlur.clip(20, 10, 1920, 1080, -30, -40, 4, 6, 150, 112, clip));
        assertArrayEquals(new int[]{50, 50, 150, 112}, clip);
        assertFalse(DialogBlur.clip(20, 10, 1920, 1080, 1940, 20, 0, 0, 300, 100, clip));
        assertTrue(DialogBlur.clip(35, 40, 300, 200, 0, 0, 100, 90, 400, 250, clip));
        assertArrayEquals(new int[]{100, 90, 335, 240}, clip);
    }

    @Test public void stackBlurUsesTriangularWeightsAndExtendsEdges() {
        int black = 0xFF000000, white = 0xFFFFFFFF;
        int[] row = {black, black, white, black, black, black, black};
        DialogBlur.blur(row, row.length, 1);
        assertArrayEquals(new int[]{0xFF1E1E1E, 0xFF282828, 0xFF333333, 0xFF282828,
                0xFF1E1E1E, 0xFF141414, 0xFF0A0A0A}, row);
        int[] edge = {white, black, black};
        DialogBlur.blur(edge, 1, edge.length);
        assertArrayEquals(new int[]{0xFF999999, 0xFF666666, 0xFF3D3D3D}, edge);
        int[] tiny = {0xFF1688A3};
        DialogBlur.blur(tiny, 1, 1);
        assertEquals(0xFF1688A3, tiny[0]);
    }

    @Test public void translucentSampleKeepsColorWithoutADarkHalo() {
        int[] pixels = {0, 0xFFFF0000, 0};
        DialogBlur.blur(pixels, 3, 1);
        assertArrayEquals(new int[]{0x28FF0000, 0x33FF0000, 0x28FF0000}, pixels);
    }

    @Test public void explicitCancelFocusAlsoWorksForOrdinaryConfirmations() {
        assertTrue(GlassInfoDialog.startsOnCancel(GlassInfoDialog.InitialAction.CANCEL, true));
        assertFalse(GlassInfoDialog.startsOnCancel(GlassInfoDialog.InitialAction.CONFIRM, true));
        assertFalse(GlassInfoDialog.startsOnCancel(GlassInfoDialog.InitialAction.CANCEL, false));
    }

    @Test public void selectionRemembersTheValidCheckedIndex() {
        assertEquals(2, GlassOptionsDialog.initialPosition(2, 3));
        assertEquals(0, GlassOptionsDialog.initialPosition(-1, 5));
        assertEquals(0, GlassOptionsDialog.initialPosition(5, 5));
        assertEquals(-1, GlassOptionsDialog.initialPosition(-1, 0));
    }

    @Test public void glassTokensScaleFromTheTvDesignTo1080p() throws Exception {
        NodeList values = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new File("src/main/res/values/glass_dimensions.xml")).getElementsByTagName("dimen");
        Map<String, Float> dp = new HashMap<>();
        for (int i = 0; i < values.getLength(); i++) {
            Element value = (Element) values.item(i);
            String dimen = value.getTextContent().trim();
            assertTrue(dimen.endsWith("dp"));
            dp.put(value.getAttribute("name"), Float.parseFloat(dimen.substring(0, dimen.length() - 2)));
        }
        float density = 1920f / TvScreen.DESIGN_WIDTH;
        assertEquals(1280, TvScreen.DESIGN_WIDTH);
        assertEquals(720, TvScreen.DESIGN_HEIGHT);
        assertEquals(36, Math.round(dp.get("glass_panel_corner_radius") * density));
        assertEquals(21, Math.round(dp.get("glass_control_radius") * density));
        assertEquals(30, Math.round(dp.get("glass_panel_padding") * density));
        assertEquals(69, Math.round(dp.get("glass_row_height") * density));
        assertEquals(12, Math.round(dp.get("glass_item_gap") * density));
        assertEquals(63, Math.round(dp.get("glass_button_height") * density));
        float sixRows = 6 * dp.get("glass_row_height") + 5 * dp.get("glass_item_gap");
        assertEquals(356f, sixRows + 2 * dp.get("glass_panel_padding"), 0f);
        assertEquals(1.5f, QuickSettingsGlass.RIM_PX, 0f);
        assertEquals(1.02f, QuickSettingsGlass.FOCUS_SCALE, 0f);
        assertEquals(0xFFFFFFFF, QuickSettingsGlass.WHITE);
    }

    @Test public void appMenuStaysCenteredUnlessItWouldCoverTheClockOrDock() {
        assertEquals(0, FolderSheet.menuCenterOffset(720, 388, 120, 575));
        assertEquals(-29, FolderSheet.menuCenterOffset(720, 388, 120, 525));
        assertEquals(14, FolderSheet.menuCenterOffset(720, 388, 180, 580));
    }

    @Test public void brightnessSliderMapsEachVendorRangeAndClampsWithoutWriting() {
        DisplayBacklight.Panel panel = new DisplayBacklight.Panel(1, 100, 72, level -> {
            throw new AssertionError("Mapping must be read-only");
        });
        assertEquals(99, panel.sliderMax());
        assertEquals(71, panel.sliderProgress());
        assertEquals(72, panel.levelAt(71));
        assertEquals(1, panel.levelAt(-1));
        assertEquals(100, panel.levelAt(110));
        DisplayBacklight.Panel projector = new DisplayBacklight.Panel(0, 9, 10, level -> true);
        assertEquals(9, projector.sliderProgress());
        assertEquals(0, projector.levelAt(0));
    }
}
