package com.gentv.tv;

import com.gentv.tv.ExtensionCatalog.Shot;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.*;

public class ExtensionGalleryTest {
    @Test public void prefersRealHomeOverAppInBothLanguages() throws Exception {
        String base = "https://example.invalid/tv/";
        String data = "{\"extensions\":[{\"id\":\"custom\",\"name\":\"Example\",\"package\":\"app.example\","
                + "\"source\":\"community\",\"screenshots\":["
                + "{\"url\":\"" + base + "extensions/home.jpg\",\"caption\":\"应用内：推荐内容\",\"captionEn\":\"In the app: Home\"},"
                + "{\"url\":\"" + base + "extensions/second.webp\",\"caption\":\"桌面内容：播放控制\",\"captionEn\":\"On Home: controls\"}]}]}";
        for (boolean chinese : new boolean[]{true, false}) {
            ExtensionCatalog.Entry entry = ExtensionCatalog.parse(data, base, chinese).get(0);
            assertEquals(Shot.Surface.APP, entry.screenshots.get(0).surface);
            assertEquals(Shot.Surface.HOME, entry.screenshots.get(1).surface);
            assertEquals(1, Shot.preferred(entry.screenshots));
        }
    }

    @Test public void legacyCaptionsAndExplicitMetadata() throws Exception {
        assertEquals(Shot.Surface.HOME, Shot.surface(new JSONObject().put("caption", "GenTV 首页九卡")));
        assertEquals(Shot.Surface.APP, Shot.surface(new JSONObject().put("surface", "app").put("captionEn", "On Home")));
        assertEquals(Shot.Surface.UNKNOWN, Shot.surface(new JSONObject().put("captionEn", "Home page")));
        assertEquals(0, Shot.preferred(Collections.emptyList()));
        assertEquals(0, Shot.preferred(Arrays.asList(new Shot("a", "", Shot.Surface.APP),
                new Shot("b", "", Shot.Surface.UNKNOWN))));
    }

    @Test public void bundledCoversAreUniqueAndEditorialCopyIsPaired() {
        Set<Integer> covers = new HashSet<>();
        for (ExtensionArt art : ExtensionArt.values()) {
            if (art.cover != 0) assertTrue(art.id, covers.add(art.cover));
            if (art.cover == 0 || art == ExtensionArt.STREAMYFIN) {
                assertEquals(0, art.headline);
                assertEquals(0, art.intro);
            } else {
                assertNotEquals(0, art.headline);
                assertNotEquals(0, art.intro);
            }
        }
    }

    @Test public void miniKartTvUsesEntertainmentAndRemoteArtwork() {
        ExtensionArt art = ExtensionArt.forId("minikart-tv");
        assertSame(ExtensionArt.MINIKART_TV, art);
        assertSame(ExtensionArt.Group.VIDEO, art.group);
        assertEquals(0, art.cover);
    }

    @Test public void tvBeeStoreShowsItsOwnArtworkAndCatalogueText() {
        ExtensionArt art = ExtensionArt.forId("xingxuan-tv");
        assertSame(ExtensionArt.XINGXUAN_TV, art);
        assertSame(ExtensionArt.Group.TOOLS, art.group);
        assertEquals(0, art.cover);
    }

    @Test public void knownArtworkHasUniqueIdsAndUnknownAppsStayDiscoverable() {
        Set<String> ids = new HashSet<>();
        for (ExtensionArt art : ExtensionArt.values()) {
            assertTrue(ids.add(art.id));
            assertSame(art, ExtensionArt.forId(art.id));
            if (art != ExtensionArt.OTHER) assertNotEquals(ExtensionArt.Group.ALL, art.group);
        }
        assertSame(ExtensionArt.Group.ALL, ExtensionArt.forId("new-extension").group);
        assertSame(ExtensionArt.Group.TOOLS, ExtensionArt.forId("gen-weather").group);
        assertSame(ExtensionArt.Group.LIBRARY, ExtensionArt.forId("jellyfin").group);
        assertSame(ExtensionArt.Group.VIDEO, ExtensionArt.forId("qishui-music-tv").group);
    }
}
