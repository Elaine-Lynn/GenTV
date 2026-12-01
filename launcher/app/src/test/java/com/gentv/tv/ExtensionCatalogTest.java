package com.gentv.tv;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class ExtensionCatalogTest {
    private static final String BASE = "https://api.example.com/tv/";
    private static final String SHOT = BASE + "extensions/gen-weather-home.jpg?v=0123456789abcdef";

    private static String catalog(String extra) {
        return "{\"extensions\":[{\"id\":\"gen-weather\",\"package\":\"com.gentv.weather\",\"source\":\"official\","
                + "\"name\":\"Gen 天气\",\"nameEn\":\"Gen Weather\",\"summary\":\"摘要\",\"summaryEn\":\"Summary\","
                + "\"description\":\"介绍\",\"descriptionEn\":\"About\",\"author\":\"GenTV 出品\",\"authorEn\":\"By GenTV\","
                + "\"tags\":[\"免费\"],\"tagsEn\":[\"Free\"],\"versionName\":\"1.0.0\","
                + "\"screenshots\":[{\"url\":\"" + SHOT + "\",\"caption\":\"桌面\",\"captionEn\":\"Home\"}]}" + extra + "]}";
    }

    @Test public void parsesLocalizedEntries() throws Exception {
        ExtensionCatalog.Entry zh = ExtensionCatalog.parse(catalog(""), BASE, true).get(0);
        assertEquals("Gen 天气", zh.name);
        assertEquals("免费", zh.tags.get(0));
        assertEquals("桌面", zh.screenshots.get(0).caption);
        assertTrue(zh.official);
        ExtensionCatalog.Entry en = ExtensionCatalog.parse(catalog(""), BASE, false).get(0);
        assertEquals("Gen Weather", en.name);
        assertEquals("By GenTV", en.author);
        assertEquals("Free", en.tags.get(0));
        assertEquals("1.0.0", en.versionName);
        assertEquals(SHOT, en.screenshots.get(0).url);
    }

    @Test public void skipsEntriesWithoutUsableScreenshotsOrSource() throws Exception {
        String foreign = ",{\"id\":\"x\",\"package\":\"com.example.x\",\"source\":\"community\",\"name\":\"X\","
                + "\"screenshots\":[{\"url\":\"https://elsewhere.example/x.jpg\"}]}";
        String unknownSource = ",{\"id\":\"y\",\"package\":\"com.example.y\",\"source\":\"verified\",\"name\":\"Y\","
                + "\"screenshots\":[{\"url\":\"" + SHOT + "\"}]}";
        String duplicate = ",{\"id\":\"z\",\"package\":\"com.gentv.weather\",\"source\":\"community\",\"name\":\"Z\","
                + "\"screenshots\":[{\"url\":\"" + SHOT + "\"}]}";
        List<ExtensionCatalog.Entry> entries = ExtensionCatalog.parse(catalog(foreign + unknownSource + duplicate), BASE, true);
        assertEquals(1, entries.size());
        assertEquals("gen-weather", entries.get(0).id);
    }

    @Test public void screenshotsMustBeFilesUnderTheExtensionsPath() {
        assertTrue(ExtensionCatalog.allowedImage(SHOT, BASE));
        assertTrue(ExtensionCatalog.allowedImage(BASE + "extensions/tivplay-home.png", BASE));
        for (String value : new String[]{"http://api.example.com/tv/extensions/a.jpg",
                "https://other.example/tv/extensions/a.jpg", BASE + "wallpapers/a.jpg",
                BASE + "extensions/../update", BASE + "extensions/%2e%2e%2fupdate", BASE + "extensions/a.jpg#x",
                BASE + "extensions/a.jpg?redirect=x", BASE + "extensions/catalog.json",
                "https://user@api.example.com/tv/extensions/a.jpg", BASE + "extensions/"}) {
            assertFalse(value, ExtensionCatalog.allowedImage(value, BASE));
        }
        assertFalse(ExtensionCatalog.allowedImage(SHOT, ""));
    }
}
