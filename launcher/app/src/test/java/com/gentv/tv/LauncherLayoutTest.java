package com.gentv.tv;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public class LauncherLayoutTest {
    private static final String ANDROID = "http://schemas.android.com/apk/res/android";

    @Test public void quickSettingsKeepsItsOwnGeometry() throws Exception {
        Element layout = resource("layout/activity_quick_settings.xml");
        Element panel = withId(layout, "panel");
        Element scroll = withId(layout, "panelScroll");
        Element rows = withId(layout, "rows");
        int rowPadding = dp(rows, "padding");
        assertEquals(4, rowPadding);
        assertEquals(16, dp(scroll, "paddingStart") + rowPadding);
        assertEquals(18, dp(scroll, "paddingTop") + rowPadding);
        assertEquals(16, dp(scroll, "paddingEnd") + rowPadding);
        assertEquals(16, dp(scroll, "paddingBottom") + rowPadding);
        assertEquals(428, dp(panel, "layout_width"));
        assertEquals(396, dp(panel, "layout_width") - dp(scroll, "paddingStart")
                - dp(scroll, "paddingEnd") - 2 * rowPadding);
        assertFalse(scroll.hasAttributeNS(ANDROID, "padding"));

        Map<String, String> dimensions = new HashMap<>();
        NodeList values = resource("values/quick_settings_dimensions.xml").getElementsByTagName("dimen");
        for (int i = 0; i < values.getLength(); i++) {
            Element value = (Element) values.item(i);
            dimensions.put(value.getAttribute("name"), value.getTextContent());
        }
        assertEquals("30dp", dimensions.get("quick_settings_panel_radius"));
        assertEquals("56dp", dimensions.get("quick_settings_wallpaper_height"));
        assertEquals("14dp", dimensions.get("quick_settings_wallpaper_margin_top"));
        assertEquals("16dp", dimensions.get("quick_settings_wallpaper_radius"));
        assertEquals("45dp", dimensions.get("quick_settings_feature_height"));
        assertEquals("15dp", dimensions.get("quick_settings_feature_radius"));
        assertEquals("38dp", dimensions.get("quick_settings_tool_height"));
        assertEquals("12dp", dimensions.get("quick_settings_tool_radius"));
        for (String name : new String[]{"quick_settings_panel", "quick_settings_panel_fallback"}) {
            Element corners = (Element) resource("drawable/" + name + ".xml").getElementsByTagName("corners").item(0);
            assertEquals("@dimen/quick_settings_panel_radius", corners.getAttributeNS(ANDROID, "radius"));
        }
    }

    @Test public void remoteFocusMovesBetweenRowsAndSkipsTheOtherShortcutsHeading() throws Exception {
        Element rows = resource("layout/launcher_settings_rows.xml");
        NodeList settings = rows.getElementsByTagName("com.gentv.tv.LauncherSettingRow");
        assertEquals(10, settings.getLength());
        Element systemFolder = (Element) settings.item(7);
        Element removed = (Element) settings.item(8);
        Element systemSettings = (Element) settings.item(9);
        Element heading = withId(rows, "settingsOtherEntries");
        List<Element> order = new ArrayList<>();
        for (Node child = rows.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element) order.add((Element) child);
        }
        assertEquals(systemFolder, order.get(7));
        assertEquals(heading, order.get(8));
        assertEquals(removed, order.get(9));
        assertEquals(systemSettings, order.get(10));
        assertEquals(16, dp(heading, "layout_marginTop"));
        assertEquals(0, dp(systemFolder, "layout_marginBottom"));
        assertEquals("false", heading.getAttributeNS(ANDROID, "focusable"));
        assertEquals("blocksDescendants", heading.getAttributeNS(ANDROID, "descendantFocusability"));
        assertEquals("false", withId(rows, "settingsOtherEntriesLine").getAttributeNS(ANDROID, "focusable"));
        assertEquals("@+id/moreAppsChoice", systemFolder.getAttributeNS(ANDROID, "nextFocusDown"));
        assertEquals("@id/systemFolderChoice", removed.getAttributeNS(ANDROID, "nextFocusUp"));
        assertEquals("@+id/tvSettingsChoice", removed.getAttributeNS(ANDROID, "nextFocusDown"));
        assertEquals("@id/moreAppsChoice", systemSettings.getAttributeNS(ANDROID, "nextFocusUp"));
    }

    private static Element resource(String path) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(new File("src/main/res", path)).getDocumentElement();
    }

    private static Element withId(Element root, String id) {
        NodeList children = root.getElementsByTagName("*");
        for (int i = 0; i < children.getLength(); i++) {
            Element element = (Element) children.item(i);
            if (("@+id/" + id).equals(element.getAttributeNS(ANDROID, "id"))) return element;
        }
        throw new AssertionError("Missing view " + id);
    }

    private static int dp(Element element, String name) {
        String value = element.getAttributeNS(ANDROID, name);
        return Integer.parseInt(value.substring(0, value.length() - 2));
    }
}
