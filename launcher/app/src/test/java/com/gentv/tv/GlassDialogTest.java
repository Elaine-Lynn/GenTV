package com.gentv.tv;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class GlassDialogTest {
    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";

    @Test public void blurChoosesNativeOnlyForAnEnabledWindowSurface() {
        assertEquals(DialogBlur.GLASS, DialogBlur.mode(16, false, true, true, false));
        for (int sdk = 17; sdk <= 25; sdk++) {
            assertEquals(DialogBlur.SNAPSHOT, DialogBlur.mode(sdk, false, true, true, false));
            assertEquals(DialogBlur.GLASS, DialogBlur.mode(sdk, true, true, false, false));
            assertEquals(DialogBlur.GLASS, DialogBlur.mode(sdk, false, true, false, true));
        }
        assertEquals(DialogBlur.SNAPSHOT, DialogBlur.mode(30, false, true, true, false));
        assertEquals(DialogBlur.SNAPSHOT, DialogBlur.mode(31, false, true, false, false));
        assertEquals(DialogBlur.SNAPSHOT, DialogBlur.mode(36, false, false, true, false));
        assertEquals(DialogBlur.NATIVE, DialogBlur.mode(31, false, true, true, false));
        assertEquals(DialogBlur.GLASS, DialogBlur.mode(36, true, true, true, false));
        assertEquals(DialogBlur.GLASS, DialogBlur.mode(23, true, false, false, false));
        for (int sdk = 17; sdk <= 34; sdk++) {
            assertEquals(sdk >= 26, DialogBlur.usesPixelCopy(sdk, true));
            assertFalse(DialogBlur.usesPixelCopy(sdk, false));
        }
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

    @Test public void defaultAndShareCodePromptsUseCompactDimensions() {
        assertEquals(380, GlassInfoDialog.Size.STANDARD.widthDp);
        assertEquals(42, GlassInfoDialog.Size.STANDARD.actionHeightDp);
        assertEquals(320, GlassInfoDialog.Size.COMPACT.widthDp);
        assertEquals(36, GlassInfoDialog.Size.COMPACT.actionHeightDp);
        assertEquals(17.5f, GlassInfoDialog.TITLE_SP, 0f);
        assertEquals(13.5f, GlassInfoDialog.BODY_SP, 0f);
        assertEquals(14f, GlassInfoDialog.ACTION_SP, 0f);
        assertEquals(21f, OpenOnStartDialog.TITLE_SP, 0f);
        assertEquals(40, OpenOnStartDialog.ROW_DP);
        assertEquals(615, OpenOnStartDialog.WIDTH_DP);
        assertEquals(280, AppLibraryDialog.CATALOG_HEIGHT_DP);
        assertEquals(340, WallpaperGalleryActivity.USER_MENU_WIDTH_DP);
    }

    @Test public void shareCodeConfirmationUsesEntryScaleOnA480DpScreen() throws Exception {
        float scale = ShareCodeEntryView.scale(854, 480);
        assertEquals(.8f, scale, 0f);
        assertEquals(1f, ShareCodeEntryView.scale(1280, 720), 0f);
        GlassInfoDialog.Size compact = GlassInfoDialog.Size.COMPACT;
        assertEquals(256, GlassInfoDialog.dp(scale, compact.widthDp));
        assertEquals(67, GlassInfoDialog.dp(scale, compact.actionWidthDp));
        assertEquals(29, GlassInfoDialog.dp(scale, compact.actionHeightDp));
        String activity = source("ShareCodeActivity");
        assertTrue(activity.contains("destructive, entry.layoutScale(), onConfirm::accept"));
        String dialog = source("GlassInfoDialog");
        assertTrue(dialog.contains("float density = displayDensity * scale"));
        assertTrue(dialog.contains("title.setTextSize(TITLE_SP * scale)"));
        assertTrue(dialog.contains("body.setTextSize(BODY_SP * scale)"));
        assertTrue(dialog.contains("view.setTextSize(ACTION_SP * scale)"));
    }

    private static String source(String type) throws Exception {
        return new String(Files.readAllBytes(Paths.get("src/main/java/com/gentv/tv", type + ".java")), StandardCharsets.UTF_8);
    }

    @Test public void optionsViewportFitsShortAndWrappedListsAndCapsLongLists() {
        assertEquals(520, GlassOptionsDialog.WIDTH_DP);
        assertEquals(21, GlassOptionsDialog.TITLE_SP);
        assertEquals(16, GlassOptionsDialog.LABEL_SP);
        assertEquals(16, GlassOptionsDialog.LIST_TOP_DP);
        int inset = GlassOptionsDialog.LIST_INSET_DP;
        int gap = GlassOptionsDialog.ROW_GAP_DP;
        int cap = GlassOptionsDialog.MAX_LIST_HEIGHT_DP;
        int row = GlassOptionsDialog.ROW_DP;
        assertEquals(6, gap);
        assertEquals(0, GlassOptionsDialog.listHeight(0, inset, gap, cap, i -> row));
        assertEquals(58, GlassOptionsDialog.listHeight(1, inset, gap, cap, i -> row));
        assertEquals(126, GlassOptionsDialog.listHeight(2, inset, gap, cap, i -> i == 0 ? row : 62));
        assertEquals(340, GlassOptionsDialog.listHeight(10, inset, gap, cap, i -> row));
    }

    @Test public void popupLayoutsKeepCompactInsetsAndRowsInBothDirections() throws Exception {
        Document inputs = layout("layout/popup_inputs.xml");
        Document cards = layout("layout/popup_cards.xml");
        for (Document popup : new Document[]{inputs, cards}) {
            Element rows = byId(popup, "rows");
            Element scroll = (Element) rows.getParentNode();
            assertEquals("com.gentv.tv.FocusScrollView", scroll.getTagName());
            allowsFocusOverflow(popup.getDocumentElement());
            allowsFocusOverflow(scroll);
            allowsFocusOverflow(rows);
            assertEquals("@dimen/glass_focus_clearance", attr(rows, "padding"));
        }
        assertEquals("2dp", attr(inputs.getDocumentElement(), "padding"));
        Element cardsPanel = cards.getDocumentElement();
        assertEquals("2dp", attr(cardsPanel, "paddingStart"));
        assertEquals("6dp", attr(cardsPanel, "paddingTop"));
        assertEquals("2dp", attr(cardsPanel, "paddingEnd"));
        assertEquals("2dp", attr(cardsPanel, "paddingBottom"));
        Element heading = (Element) cards.getElementsByTagName("TextView").item(0);
        assertEquals("11sp", attr(heading, "textSize"));
        assertEquals("2dp", attr(heading, "paddingBottom"));
        for (String directory : new String[]{"layout", "layout-iw"}) {
            Document input = layout(directory + "/item_input.xml");
            assertEquals("42dp", attr(input.getDocumentElement(), "layout_height"));
            assertEquals("", attr(input.getDocumentElement(), "layout_marginBottom"));
            assertEquals("true", attr(byId(input, "title"), "singleLine"));
        }
        Element card = layout("layout/item_card_row.xml").getDocumentElement();
        assertEquals("42dp", attr(card, "minHeight"));
        assertEquals("", attr(card, "layout_marginBottom"));
    }

    @Test public void sharedDownloadLayoutRestoresInsetsTitleAndCancelHeight() throws Exception {
        Document download = layout("layout/share_code_download_dialog.xml");
        Element panel = download.getDocumentElement();
        allowsFocusOverflow(panel);
        assertEquals("26dp", attr(panel, "paddingStart"));
        assertEquals("28dp", attr(panel, "paddingTop"));
        assertEquals("26dp", attr(panel, "paddingEnd"));
        assertEquals("24dp", attr(panel, "paddingBottom"));
        assertEquals("17sp", attr(byId(download, "share_download_name"), "textSize"));
        assertEquals("38dp", attr(byId(download, "share_download_cancel"), "layout_height"));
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
        assertEquals(6, Math.round(dp.get("glass_focus_clearance") * density));
        assertEquals(69, Math.round(dp.get("glass_row_height") * density));
        assertEquals(12, Math.round(dp.get("glass_item_gap") * density));
        assertEquals(63, Math.round(dp.get("glass_button_height") * density));
        assertEquals(1.5f, QuickSettingsGlass.RIM_PX, 0f);
        assertEquals(1.02f, QuickSettingsGlass.FOCUS_SCALE, 0f);
        assertEquals(0xFFFFFFFF, QuickSettingsGlass.WHITE);
    }

    @Test public void folderFocusCanGrowThroughTheSheetAndItsControlRows() throws Exception {
        String folder = source("FolderSheet");
        for (String container : new String[]{"sheet", "chips", "actions", "footer"}) {
            allowsFocusOverflow(folder, container);
        }
        assertFalse(folder.contains("sheet.setClipChildren(true)"));
        assertTrue(folder.contains("QuickSettingsGlass.input(field)"));
        assertTrue(folder.contains("class FolderGrid extends FocusVerticalGrid"));
        assertTrue(folder.contains("grid.setPadding(inset, inset, inset, inset)"));
        assertEquals(40, FolderSheet.ACTION_HEIGHT_DP);
        assertEquals(38, FolderSheet.SUGGESTION_HEIGHT_DP);
        assertEquals(38, FolderSheet.MANAGE_HEIGHT_DP);
    }

    @Test public void dialogAndListWrappersAllowOverflowUpToTheViewport() throws Exception {
        String dialog = source("TvDialog");
        allowsFocusOverflow(dialog, "frame");
        assertTrue(dialog.contains("glass instanceof ViewGroup ? (ViewGroup) glass : glass.getParent()"));
        assertTrue(source("WallpaperGalleryActivity").contains("sheet.setGlassContent(body)"));
        allowsFocusOverflow(source("GlassInfoDialog"), "container");
        allowsFocusOverflow(source("GlassInfoDialog"), "actions");
        allowsFocusOverflow(source("FocusVerticalGrid"), "");
        assertTrue(source("GlassOptionsDialog").contains("new FocusVerticalGrid(host)"));
        assertEquals(4, GlassOptionsDialog.LIST_INSET_DP);
        String openOnStart = source("OpenOnStartDialog");
        assertTrue(openOnStart.contains("new FocusVerticalGrid(activity)"));
        assertTrue(openOnStart.contains("list.setPadding(dp(4), dp(6), dp(4), dp(6))"));
        assertFalse(openOnStart.contains("RecyclerView.LayoutParams"));
        String library = source("AppLibraryDialog");
        allowsFocusOverflow(library, "list");
        allowsFocusOverflow(library, "shelf");
        assertTrue(library.contains("int gutter = dp(picker ? PICKER_FADE_DP + 8 : 10)"));
        assertTrue(library.contains("int verticalInset = dp(picker ? 9 : 8)"));
        assertTrue(library.contains("list.setPadding(gutter, verticalInset, gutter, verticalInset)"));
    }

    @Test public void glassOptionsRowsLetLeanbackCreateCompatibleLayoutParams() throws Exception {
        assertFalse(source("GlassOptionsDialog").contains("new RecyclerView.LayoutParams("));
    }

    @Test public void settingsKeepFocusClearanceAtBothEndsOfTheScroll() throws Exception {
        String focusScroll = source("FocusScrollView");
        allowsFocusOverflow(focusScroll, "");
        assertTrue(focusScroll.contains("R.dimen.glass_focus_clearance"));
        assertTrue(focusScroll.contains("target.inset(0, -clearance)"));
        assertTrue(source("CompactSettingsSheet").contains("extends FocusScrollView"));
        allowsFocusOverflow(source("KeyMappingDialog"), "mappings");
        Document quick = layout("layout/activity_quick_settings.xml");
        Document launcher = layout("layout/activity_launcher_settings.xml");
        Element quickScroll = byId(quick, "panelScroll");
        Element launcherScroll = byId(launcher, "settingsList");
        for (Element scroll : new Element[]{quickScroll, launcherScroll}) {
            assertEquals("com.gentv.tv.FocusScrollView", scroll.getTagName());
            allowsFocusOverflow(scroll);
        }
        assertEquals("4dp", attr(byId(quick, "rows"), "padding"));
        assertEquals("8dp", attr(launcherScroll, "paddingTop"));
        assertEquals("8dp", attr(launcherScroll, "paddingBottom"));
        allowsFocusOverflow(layout("layout/launcher_settings_rows.xml").getDocumentElement());
    }

    private static void allowsFocusOverflow(String source, String view) {
        String prefix = view.isEmpty() ? "" : view + ".";
        assertTrue(prefix + "setClipChildren(false)", source.contains(prefix + "setClipChildren(false)"));
        assertTrue(prefix + "setClipToPadding(false)", source.contains(prefix + "setClipToPadding(false)"));
    }

    private static void allowsFocusOverflow(Element element) {
        assertEquals("false", attr(element, "clipChildren"));
        assertEquals("false", attr(element, "clipToPadding"));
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

    private static Document layout(String path) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(new File("src/main/res", path));
    }

    private static String attr(Element element, String name) {
        return element.getAttributeNS(ANDROID_NS, name);
    }

    private static Element byId(Document document, String id) {
        NodeList elements = document.getElementsByTagName("*");
        for (int i = 0; i < elements.getLength(); i++) {
            Element element = (Element) elements.item(i);
            if (attr(element, "id").equals("@+id/" + id)) return element;
        }
        throw new AssertionError("Missing view: " + id);
    }
}
