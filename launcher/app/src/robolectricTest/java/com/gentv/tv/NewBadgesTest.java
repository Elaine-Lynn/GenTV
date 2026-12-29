package com.gentv.tv;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowContextImpl;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "en-rUS-w1280dp-h720dp-land-mdpi", application = Application.class)
public class NewBadgesTest {
    @Test public void settingsImageClearsOnClickAndStaysHiddenUntilNextRevision() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        app.getApplicationInfo().flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
        NewBadges state = NewBadges.get(app);
        int revision = ReflectionHelpers.getStaticField(QuickSettingsActivity.class, "SETTINGS_REVISION");
        try (ActivityController<QuickSettingsActivity> controller =
                     Robolectric.buildActivity(QuickSettingsActivity.class).setup()) {
            QuickSettingsActivity panel = controller.get();
            NewBadgeView badge = ReflectionHelpers.getField(panel, "settingsBadge");
            LinearLayout card = (LinearLayout) badge.getParent();
            View title = card.getChildAt(1);
            layoutPanel(panel);
            assertEquals(badge, card.getChildAt(2));
            assertTrue(title.getRight() < badge.getLeft());
            assertSettingsImage(badge);

            card.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            layoutPanel(panel);
            assertTrue(badge.getRight() < title.getLeft());
            assertTrue(card.requestFocusFromTouch());
            assertSettingsImage(badge);
            assertTrue(card.performClick());
            assertEquals(LauncherSettingsActivity.class.getName(),
                    shadowOf(panel).getNextStartedActivityForResult().intent.getComponent().getClassName());
            assertEquals(View.GONE, badge.getVisibility());
        }

        // Flush apply() and clear both caches to simulate a process restart from disk.
        ReflectionHelpers.callStaticMethod(Class.forName("android.app.QueuedWork"), "waitToFinish");
        ShadowContextImpl.reset();
        ReflectionHelpers.setStaticField(NewBadges.class, "instance", null);
        NewBadges restarted = NewBadges.get(app);
        assertNotSame(state.prefs, restarted.prefs);
        assertFalse(restarted.isNew("gentv_settings", revision));
        try (ActivityController<QuickSettingsActivity> controller =
                     Robolectric.buildActivity(QuickSettingsActivity.class).setup()) {
            QuickSettingsActivity panel = controller.get();
            NewBadgeView badge = ReflectionHelpers.getField(panel, "settingsBadge");
            assertEquals(View.GONE, badge.getVisibility());
            badge.showNew(restarted.isNew("gentv_settings", revision + 1));
            layoutPanel(panel);
            assertSettingsImage(badge);
        }
    }

    private static void assertSettingsImage(NewBadgeView badge) {
        assertEquals(View.VISIBLE, badge.getVisibility());
        assertEquals(1, badge.getChildCount());
        assertNull(badge.getBackground());
        ImageView image = (ImageView) badge.getChildAt(0);
        assertEquals(ImageView.ScaleType.FIT_CENTER, image.getScaleType());
        assertEquals(42, image.getWidth());
        assertEquals(18, image.getHeight());
        assertEquals("NEW", image.getContentDescription());
        assertNull(image.getBackground());
        assertNull(image.getImageTintList());
        assertNotNull(image.getDrawable());
        assertEquals(R.drawable.ic_badge_new, shadowOf(image.getDrawable()).getCreatedFromResId());
        assertFalse(image.getDrawable().isAutoMirrored());
    }

    @Test public void wallpaperAndExtensionCatalogsPersistExactAdditions() throws Exception {
        NewBadges state = testState();
        verifyAdditions(state.wallpapers, true);
        verifyAdditions(state.extensions, false);
        NewBadges restarted = new NewBadges(state.prefs, "test-endpoint");
        assertEquals(1, restarted.wallpapers.newCount());
        assertEquals(1, restarted.extensions.newCount());
    }

    private static void verifyAdditions(NewBadges.Catalog catalog, boolean wallpapers) throws Exception {
        catalog.loaded(catalog.beginRequest(), ids(wallpapers, 50), false);
        assertEquals(0, catalog.newCount());

        catalog.loaded(catalog.beginRequest(), ids(wallpapers, 52), false);
        assertEquals(2, catalog.newCount());
        catalog.loaded(catalog.beginRequest(), ids(wallpapers, 160), false);
        assertEquals(110, catalog.newCount());

        catalog.markSeen();
        assertEquals(0, catalog.newCount());
        // One more item arrives with the visited page's successful load.
        catalog.loaded(catalog.beginRequest(), ids(wallpapers, 161), true);
        assertEquals(0, catalog.newCount());
        catalog.loaded(catalog.beginRequest(), ids(wallpapers, 162), false);
        assertEquals(1, catalog.newCount());
    }

    @Test public void slowResponseCannotReplaceNewerCatalogAndEmptyBaselineStillCounts() {
        NewBadges.Catalog catalog = testState().wallpapers;
        catalog.loaded(catalog.beginRequest(), Collections.emptySet(), false);
        catalog.loaded(catalog.beginRequest(), Collections.singleton("new"), false);
        assertEquals(1, catalog.newCount());
        long slow = catalog.beginRequest();
        catalog.loaded(catalog.beginRequest(), Collections.singleton("new"), true);
        catalog.loaded(slow, Collections.singleton("stale"), false);
        assertEquals(0, catalog.newCount());
        catalog.loaded(catalog.beginRequest(), Collections.singleton("stale"), false);
        assertEquals(1, catalog.newCount());
    }

    @Config(shadows = CatalogSummaryService.class)
    @Test public void failedBackgroundRefreshIsThrottled() throws Exception {
        NewBadges state = testState();
        AtomicInteger wallpaperCalls = new AtomicInteger();
        AtomicInteger extensionCalls = new AtomicInteger();
        CatalogSummaryService.respond(503, "");
        Callable<Set<String>> offlineWallpapers = () -> {
            wallpaperCalls.incrementAndGet();
            throw new IOException("Offline");
        };
        Callable<Set<String>> extensions = () -> {
            extensionCalls.incrementAndGet();
            return Collections.emptySet();
        };
        state.refreshInBackground(false, offlineWallpapers, extensions);
        awaitRefresh();
        state.refreshInBackground(false, offlineWallpapers, extensions);
        awaitRefresh();
        assertEquals(1, CatalogSummaryService.requests.get());
        assertEquals(1, wallpaperCalls.get());
        assertEquals(0, extensionCalls.get());
        assertEquals(0, state.wallpapers.newCount());
    }

    @Config(shadows = CatalogSummaryService.class)
    @Test public void summaryParsesBothCatalogsAndSkipsLegacyRequests() throws Exception {
        NewBadges state = stateWithBaselines();
        AtomicInteger legacyCalls = new AtomicInteger();
        Callable<Set<String>> legacy = () -> {
            legacyCalls.incrementAndGet();
            return Collections.emptySet();
        };
        CatalogSummaryService.respond(200, "{\"wallpaper_ids\":[\"item-0\",\"item-1\",\"item-1\"],"
                + "\"wallpaper_count\":2,\"extension_ids\":[\"item-0\",\"item-1\",\"item-2\"],"
                + "\"extension_count\":3}");
        state.refreshInBackground(true, legacy, legacy);
        awaitRefresh();
        assertEquals(1, CatalogSummaryService.requests.get());
        assertEquals(0, legacyCalls.get());
        assertEquals(1, state.wallpapers.newCount());
        assertEquals(2, state.extensions.newCount());
    }

    @Config(shadows = CatalogSummaryService.class)
    @Test public void summary404FallsBackToBothLegacyCatalogs() throws Exception {
        assertLegacyFallback(404, "");
    }

    @Config(shadows = CatalogSummaryService.class)
    @Test public void summaryServerErrorFallsBackToBothLegacyCatalogs() throws Exception {
        assertLegacyFallback(503, "");
    }

    @Config(shadows = CatalogSummaryService.class)
    @Test public void malformedSummaryFallsBackWithoutApplyingEitherList() throws Exception {
        assertLegacyFallback(200, "{\"wallpaper_ids\":[\"unexpected\"],\"extension_ids\":[42]}");
    }

    private static void assertLegacyFallback(int status, String body) throws Exception {
        NewBadges state = stateWithBaselines();
        AtomicInteger wallpaperCalls = new AtomicInteger(), extensionCalls = new AtomicInteger();
        AtomicInteger pendingBeforeFallback = new AtomicInteger(-1);
        CatalogSummaryService.respond(status, body);
        state.refreshInBackground(true, () -> {
            wallpaperCalls.incrementAndGet();
            pendingBeforeFallback.set(state.wallpapers.newCount());
            return ids(true, 2);
        }, () -> {
            extensionCalls.incrementAndGet();
            return ids(false, 4);
        });
        awaitRefresh();
        assertEquals(1, CatalogSummaryService.requests.get());
        assertEquals(1, wallpaperCalls.get());
        assertEquals(1, extensionCalls.get());
        assertEquals(0, pendingBeforeFallback.get());
        assertEquals(1, state.wallpapers.newCount());
        assertEquals(3, state.extensions.newCount());
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void catalogSubtitlesFollowFocusAndFitBelowTitlesAt720p() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        app.getApplicationInfo().flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
        NewBadges state = NewBadges.get(app);
        state.wallpapers.loaded(state.wallpapers.beginRequest(), ids(true, 1), false);
        state.extensions.loaded(state.extensions.beginRequest(), ids(false, 1), false);
        try (ActivityController<QuickSettingsActivity> controller =
                     Robolectric.buildActivity(QuickSettingsActivity.class).setup()) {
            QuickSettingsActivity panel = controller.get();
            NewBadgeView wallpapers = ReflectionHelpers.getField(panel, "wallpapersBadge");
            NewBadgeView extensions = ReflectionHelpers.getField(panel, "extensionsBadge");
            LinearLayout wallpaperText = (LinearLayout) wallpapers.getParent();
            LinearLayout extensionText = (LinearLayout) extensions.getParent();
            LinearLayout wallpaperCard = (LinearLayout) wallpaperText.getParent();
            LinearLayout extensionCard = (LinearLayout) extensionText.getParent();
            assertEquals(4, wallpaperCard.getChildCount());
            assertEquals(2, extensionCard.getChildCount());
            assertEquals(wallpaperText, wallpaperCard.getChildAt(1));
            assertEquals(extensionText, extensionCard.getChildAt(1));
            View thumbnail = wallpaperCard.getChildAt(2);
            View arrow = wallpaperCard.getChildAt(3);
            layoutPanel(panel);
            assertEquals(View.GONE, wallpapers.getVisibility());
            assertEquals(View.GONE, extensions.getVisibility());
            assertCentered(wallpaperCard, wallpaperText);
            assertCentered(extensionCard, extensionText);
            assertEquals(wallpaperText.getHeight(), wallpaperText.getChildAt(0).getHeight());
            assertEquals(extensionText.getHeight(), extensionText.getChildAt(0).getHeight());
            int thumbnailStart = thumbnail.getLeft();
            int arrowStart = arrow.getLeft();

            state.wallpapers.loaded(state.wallpapers.beginRequest(), ids(true, 3), false);
            state.extensions.loaded(state.extensions.beginRequest(), ids(false, 101), false);
            ShadowLooper.idleMainLooper();
            layoutPanel(panel);
            assertVisibleLabel(wallpapers, "2 new wallpapers");
            assertVisibleLabel(extensions, "100 new extensions");
            assertEquals(56, wallpaperCard.getHeight());
            assertEquals(45, extensionCard.getHeight());
            assertSubtitleFits(wallpaperCard, wallpaperText, wallpapers);
            assertSubtitleFits(extensionCard, extensionText, extensions);
            assertTrue(wallpaperText.getRight() <= thumbnail.getLeft());
            assertTrue(thumbnail.getRight() <= arrow.getLeft());
            assertEquals(thumbnailStart, thumbnail.getLeft());
            assertEquals(arrowStart, arrow.getLeft());
            assertEquals(0x9EFFFFFF, label(wallpapers).getCurrentTextColor());
            assertEquals(0x9EFFFFFF, label(extensions).getCurrentTextColor());
            assertTrue(wallpaperCard.requestFocusFromTouch());
            assertEquals(0xFF4B5563, label(wallpapers).getCurrentTextColor());
            assertDot(wallpapers);
            assertTrue(extensionCard.requestFocusFromTouch());
            assertEquals(0x9EFFFFFF, label(wallpapers).getCurrentTextColor());
            assertEquals(0xFF4B5563, label(extensions).getCurrentTextColor());
            assertDot(extensions);

            wallpaperCard.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            extensionCard.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            layoutPanel(panel);
            assertTrue(wallpaperText.getLeft() >= thumbnail.getRight());
            assertTrue(thumbnail.getLeft() >= arrow.getRight());
            assertEquals(extensionText.getWidth(), extensions.getRight());
            assertTrue(label(extensions).getRight() <= extensions.getChildAt(0).getLeft());

            assertTrue(wallpaperCard.performClick());
            assertEquals(WallpaperGalleryActivity.class.getName(),
                    shadowOf(panel).getNextStartedActivityForResult().intent.getComponent().getClassName());
            assertEquals(View.GONE, wallpapers.getVisibility());
            assertEquals(0, state.wallpapers.newCount());
            assertTrue(extensionCard.performClick());
            assertEquals(HomeContentSettingsActivity.class.getName(),
                    shadowOf(panel).getNextStartedActivityForResult().intent.getComponent().getClassName());
            assertEquals(View.GONE, extensions.getVisibility());
            assertEquals(0, state.extensions.newCount());
            layoutPanel(panel);
            assertCentered(wallpaperCard, wallpaperText);
            assertCentered(extensionCard, extensionText);
        }
    }

    @Test public void catalogSubtitlesUseLocalizedQuantities() {
        Context app = RuntimeEnvironment.getApplication();
        NewBadgeView english = new NewBadgeView(app, R.plurals.quick_new_wallpapers);
        english.showCount(1);
        assertVisibleLabel(english, "1 new wallpaper");
        Configuration config = new Configuration(app.getResources().getConfiguration());
        config.setLocale(Locale.SIMPLIFIED_CHINESE);
        Context chinese = app.createConfigurationContext(config);
        NewBadgeView wallpapers = new NewBadgeView(chinese, R.plurals.quick_new_wallpapers);
        NewBadgeView extensions = new NewBadgeView(chinese, R.plurals.quick_new_extensions);
        wallpapers.showCount(3);
        extensions.showCount(2);
        assertVisibleLabel(wallpapers, "新增 3 张壁纸");
        assertVisibleLabel(extensions, "新增 2 个扩展");
    }

    private static NewBadges stateWithBaselines() throws Exception {
        NewBadges state = testState();
        state.wallpapers.loaded(state.wallpapers.beginRequest(), ids(true, 1), false);
        state.extensions.loaded(state.extensions.beginRequest(), ids(false, 1), false);
        state.prefs.edit().remove("wallpapers:test-endpoint:checked")
                .remove("extensions:test-endpoint:checked").apply();
        return state;
    }

    private static void awaitRefresh() throws Exception {
        TvCloud.IO.submit(() -> {}).get(5, TimeUnit.SECONDS);
    }

    private static void assertCentered(LinearLayout card, LinearLayout text) {
        assertTrue(Math.abs(text.getTop() + text.getBottom() - card.getHeight()) <= 1);
    }

    private static void assertSubtitleFits(LinearLayout card, LinearLayout text, NewBadgeView subtitle) {
        assertCentered(card, text);
        assertEquals(subtitle, text.getChildAt(1));
        assertTrue(text.getChildAt(0).getBottom() < subtitle.getTop());
        assertTrue(subtitle.getBottom() <= text.getHeight());
        TextView hint = label(subtitle);
        assertTrue(hint.getText() + " needs " + hint.getLayout().getHeight() + " px, has " + hint.getHeight(),
                hint.getLayout().getHeight() <= hint.getHeight());
        assertEquals(0, subtitle.getLeft());
        assertNull(subtitle.getBackground());
        View dot = subtitle.getChildAt(0);
        assertEquals(6, dot.getWidth());
        assertEquals(6, dot.getHeight());
        assertEquals(5, label(subtitle).getLeft() - dot.getRight());
        assertDot(subtitle);
    }

    private static void assertDot(NewBadgeView badge) {
        assertEquals(0xFFFF5E57,
                ((GradientDrawable) badge.getChildAt(0).getBackground()).getColor().getDefaultColor());
    }

    private static NewBadges testState() {
        Context app = RuntimeEnvironment.getApplication();
        SharedPreferences prefs = app.getSharedPreferences("test-new-badges", Context.MODE_PRIVATE);
        return new NewBadges(prefs, "test-endpoint");
    }

    private static Set<String> ids(boolean wallpapers, int count) throws Exception {
        JSONArray items = new JSONArray();
        for (int i = 0; i < count; i++) {
            items.put(new JSONObject().put("id", "item-" + i).put("kind", "image"));
        }
        if (count > 0) items.put(new JSONObject().put("id", "item-0").put("kind", "image"));
        if (!wallpapers) return ExtensionCatalog.ids(items);
        items.put(new JSONObject().put("id", "shuffle-all").put("kind", "shuffle"));
        JSONArray groups = new JSONArray().put(new JSONObject().put("id", "groups").put("items", items));
        return WallpaperCatalogSnapshot.ids(
                WallpaperCatalogSnapshot.categories(new JSONObject().put("categories", groups)));
    }

    private static void layoutPanel(QuickSettingsActivity panel) {
        ViewGroup root = panel.findViewById(android.R.id.content);
        root.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 1280, 720);
    }

    private static TextView label(NewBadgeView badge) {
        return (TextView) badge.getChildAt(1);
    }

    private static void assertVisibleLabel(NewBadgeView badge, String expected) {
        assertEquals(View.VISIBLE, badge.getVisibility());
        assertEquals(expected, label(badge).getText().toString());
    }

    @Implements(value = TvCloud.class, isInAndroidSdk = false)
    public static class CatalogSummaryService {
        private static final AtomicInteger requests = new AtomicInteger();
        private static int status;
        private static byte[] body;

        static void respond(int code, String json) {
            requests.set(0);
            status = code;
            body = json.getBytes(StandardCharsets.UTF_8);
        }

        @Implementation protected static HttpURLConnection open(String url) throws IOException {
            if (!url.equals(TvCloud.BASE + "catalog-summary")) throw new IOException("Unexpected API path");
            requests.incrementAndGet();
            return new HttpURLConnection(new URL("https://catalog.example.invalid/tv/catalog-summary")) {
                @Override public int getResponseCode() { return status; }
                @Override public InputStream getInputStream() { return new ByteArrayInputStream(body); }
                @Override public void connect() { }
                @Override public void disconnect() { }
                @Override public boolean usingProxy() { return false; }
            };
        }
    }
}
