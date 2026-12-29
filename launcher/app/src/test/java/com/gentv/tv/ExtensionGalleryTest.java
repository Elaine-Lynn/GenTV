package com.gentv.tv;

import com.gentv.tv.ExtensionCatalog.Shot;
import android.view.KeyEvent;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.*;

public class ExtensionGalleryTest {
    @Test public void managementStatePreservesSetupStepsAndPause() {
        for (boolean allowed : new boolean[]{false, true}) {
            for (boolean firstRow : new boolean[]{false, true}) {
                assertEquals(R.string.ext_blocked,
                        HomeContentSettingsActivity.statusLabel(true, false, allowed, firstRow));
                assertEquals(R.string.ext_blocked,
                        HomeContentSettingsActivity.installedAction(true, true, allowed, firstRow));
                assertEquals(R.string.ext_paused,
                        HomeContentSettingsActivity.statusLabel(false, false, allowed, firstRow));
            }
        }
        assertEquals(R.string.ext_pending_both, HomeContentSettingsActivity.statusLabel(false, true, false, false));
        assertEquals(R.string.ext_pending_allow, HomeContentSettingsActivity.statusLabel(false, true, false, true));
        assertEquals(R.string.ext_pending_row, HomeContentSettingsActivity.statusLabel(false, true, true, false));
        assertEquals(R.string.ext_badge_enabled, HomeContentSettingsActivity.statusLabel(false, true, true, true));
        assertEquals(R.string.ext_both, HomeContentSettingsActivity.installedAction(false, true, false, false));
        assertEquals(R.string.ext_action_allow, HomeContentSettingsActivity.installedAction(false, true, false, true));
        assertEquals(R.string.ext_row, HomeContentSettingsActivity.installedAction(false, false, true, false));
        assertEquals(R.string.ext_action_view, HomeContentSettingsActivity.installedAction(false, true, true, true));
        assertEquals(R.string.ext_restore, HomeContentSettingsActivity.installedAction(false, false, true, true));
    }

    @Test public void singleColumnLeavesFirstAndLastEdgesToTheGallery() {
        assertFalse(ExtensionGallery.singleColumnHasNeighbor(KeyEvent.KEYCODE_DPAD_UP, 0, 3));
        assertTrue(ExtensionGallery.singleColumnHasNeighbor(KeyEvent.KEYCODE_DPAD_DOWN, 0, 3));
        assertTrue(ExtensionGallery.singleColumnHasNeighbor(KeyEvent.KEYCODE_DPAD_UP, 2, 3));
        assertFalse(ExtensionGallery.singleColumnHasNeighbor(KeyEvent.KEYCODE_DPAD_DOWN, 2, 3));
        assertFalse(ExtensionGallery.singleColumnHasNeighbor(KeyEvent.KEYCODE_DPAD_DOWN, 0, 1));
        assertFalse(ExtensionGallery.singleColumnHasNeighbor(KeyEvent.KEYCODE_DPAD_LEFT, 1, 3));
    }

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

    @Test public void theCatalogueDecidesTheTab() {
        assertSame(ExtensionGroup.VIDEO, ExtensionGroup.forCategory("entertainment"));
        assertSame(ExtensionGroup.LIBRARY, ExtensionGroup.forCategory("home-media"));
        assertSame(ExtensionGroup.TOOLS, ExtensionGroup.forCategory("tools"));
        for (String unknown : new String[]{"", "games", "ALL", "MINE"}) {
            assertSame(unknown, ExtensionGroup.ALL, ExtensionGroup.forCategory(unknown));
        }
    }
}
