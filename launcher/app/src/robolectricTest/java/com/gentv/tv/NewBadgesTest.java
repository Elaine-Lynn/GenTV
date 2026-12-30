package com.gentv.tv;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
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
    private static final String SETTINGS = "gentv_settings";
    private static final String KEY_MAPPING = "key_mapping";

    @Before @After public void resetBadgeSingleton() {
        ReflectionHelpers.setStaticField(NewBadges.class, "instance", null);
    }

    @Test public void allTenConfiguredEntriesAreWiredWithOnlyGentvSettingsVisibleByDefault() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        Map<String, Integer> expected = new LinkedHashMap<>();
        expected.put(SETTINGS, 1);
        for (String key : new String[]{"tv_system_settings", "share_code", "file_transfer", "open_on_start",
                "desktop_guard", "child_lock", KEY_MAPPING, "software_update", "about_gentv"}) {
            expected.put(key, 0);
        }
        assertEquals(expected, NewBadges.parseFeatureVersions(featureConfig(app).toString()));

        try (ActivityController<QuickSettingsActivity> controller =
                     Robolectric.buildActivity(QuickSettingsActivity.class).setup()) {
            Map<String, NewBadgeView> badges = featureBadges(controller.get());
            assertEquals(expected.keySet(), badges.keySet());
            assertVisibleFeatures(badges, SETTINGS);
        }
    }

    @Test public void malformedOrUnsupportedConfigSafelyDisablesBadges() {
        assertTrue(NewBadges.parseFeatureVersions("{").isEmpty());
        assertTrue(NewBadges.parseFeatureVersions("{\"schema_version\":2,\"items\":{}}").isEmpty());
        assertTrue(NewBadges.parseFeatureVersions("{\"schema_version\":1,\"items\":[]}").isEmpty());
        Map<String, Integer> versions = NewBadges.parseFeatureVersions("{\"schema_version\":1,\"items\":{"
                + "\"disabled\":{\"enabled\":false,\"version\":2},"
                + "\"invalid\":{\"enabled\":\"true\",\"version\":2},"
                + "\"negative\":{\"enabled\":true,\"version\":-2},"
                + "\"string_version\":{\"enabled\":true,\"version\":\"2\"}}}");
        assertEquals(4, versions.size());
        for (int version : versions.values()) assertEquals(0, version);
    }

    @Test public void settingsImageFollowsFocusAndClearsOnClickAcrossRestarts() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        app.getApplicationInfo().flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
        NewBadges state = NewBadges.get(app);
        try (ActivityController<QuickSettingsActivity> controller =
                     Robolectric.buildActivity(QuickSettingsActivity.class).setup()) {
            QuickSettingsActivity panel = controller.get();
            Map<String, NewBadgeView> badges = featureBadges(panel);
            NewBadgeView badge = badges.get(SETTINGS);
            LinearLayout card = (LinearLayout) badge.getParent();
            View title = card.getChildAt(1);
            layoutPanel(panel);
            assertEquals(badge, card.getChildAt(2));
            assertTrue(title.getRight() < badge.getLeft());
            assertBadgeImage(badge, R.drawable.ic_badge_new, 42, 18);
            int left = badge.getLeft();
            int top = badge.getTop();
            assertTrue(card.requestFocusFromTouch());
            layoutPanel(panel);
            assertBadgeImage(badge, R.drawable.ic_badge_new_focused, 42, 18);
            assertEquals(left, badge.getLeft());
            assertEquals(top, badge.getTop());
            View otherCard = (View) badges.get("tv_system_settings").getParent();
            assertTrue(otherCard.requestFocusFromTouch());
            assertBadgeImage(badge, R.drawable.ic_badge_new, 42, 18);

            card.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            layoutPanel(panel);
            assertTrue(badge.getRight() < title.getLeft());
            assertTrue(card.performClick());
            assertEquals(LauncherSettingsActivity.class.getName(),
                    shadowOf(panel).getNextStartedActivityForResult().intent.getComponent().getClassName());
            assertEquals(View.GONE, badge.getVisibility());
        }

        // Wait for apply() to reach disk before clearing the process caches.
        assertEquals(1, state.prefs.getInt("feature:" + SETTINGS, 0));
        assertTrue(state.prefs.edit().commit());
        ShadowContextImpl.reset();
        resetBadgeSingleton();
        NewBadges restarted = NewBadges.get(app);
        assertNotSame(state.prefs, restarted.prefs);
        assertEquals(1, restarted.prefs.getInt("feature:" + SETTINGS, 0));
        assertFalse(restarted.isNew(SETTINGS));
        try (ActivityController<QuickSettingsActivity> controller =
                     Robolectric.buildActivity(QuickSettingsActivity.class).setup()) {
            assertVisibleFeatures(featureBadges(controller.get()));
        }
    }

    @Test public void compactBadgeClearsOnlyItsOwnVersionAndReturnsForTheNextVersion() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        NewBadges state = withFeatureVersions(app, KEY_MAPPING, 2);
        state.wallpapers.loaded(state.wallpapers.beginRequest(), ids(true, 1));
        state.wallpapers.loaded(state.wallpapers.beginRequest(), ids(true, 2));
        state.extensions.loaded(state.extensions.beginRequest(), ids(false, 1));
        state.extensions.loaded(state.extensions.beginRequest(), ids(false, 2));
        try (ActivityController<QuickSettingsActivity> controller =
                     Robolectric.buildActivity(QuickSettingsActivity.class).setup()) {
            QuickSettingsActivity panel = controller.get();
            Map<String, NewBadgeView> badges = featureBadges(panel);
            NewBadgeView badge = badges.get(KEY_MAPPING);
            LinearLayout item = (LinearLayout) badge.getParent();
            layoutPanel(panel);
            assertVisibleFeatures(badges, SETTINGS, KEY_MAPPING);
            assertBadgeImage(badge, R.drawable.ic_badge_new, 34, 15);
            assertTrue(item.requestFocusFromTouch());
            assertBadgeImage(badge, R.drawable.ic_badge_new_focused, 34, 15);
            assertTrue(item.performClick());
            assertTrue(((KeyMappingDialog) ReflectionHelpers.getField(panel, "keyMappingDialog")).isShowing());
            assertVisibleFeatures(badges, SETTINGS);
            assertEquals(2, state.prefs.getInt("feature:" + KEY_MAPPING, 0));
            assertEquals(1, state.wallpapers.newCount());
            assertEquals(1, state.extensions.newCount());
        }

        assertFalse(withFeatureVersions(app, KEY_MAPPING, 2).isNew(KEY_MAPPING));
        assertTrue(withFeatureVersions(app, KEY_MAPPING, 3).isNew(KEY_MAPPING));
        try (ActivityController<QuickSettingsActivity> controller =
                     Robolectric.buildActivity(QuickSettingsActivity.class).setup()) {
            QuickSettingsActivity panel = controller.get();
            layoutPanel(panel);
            Map<String, NewBadgeView> badges = featureBadges(panel);
            assertVisibleFeatures(badges, SETTINGS, KEY_MAPPING);
            assertBadgeImage(badges.get(KEY_MAPPING), R.drawable.ic_badge_new, 34, 15);
        }
    }

    @Test public void compactUpdateBadgeFitsBesideTheRedDotWithoutChangingTheColumns() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        withFeatureVersions(app, "software_update", 1);
        try (ActivityController<QuickSettingsActivity> controller =
                     Robolectric.buildActivity(QuickSettingsActivity.class).setup()) {
            QuickSettingsActivity panel = controller.get();
            NewBadgeView badge = featureBadges(panel).get("software_update");
            LinearLayout item = (LinearLayout) badge.getParent();
            View title = item.getChildAt(1);
            View dot = ReflectionHelpers.getField(panel, "updateDot");
            dot.setVisibility(View.VISIBLE);
            layoutPanel(panel);
            LinearLayout row = (LinearLayout) item.getParent();
            int columnWidth = item.getWidth();
            assertEquals(2, row.getChildCount());
            assertTrue(Math.abs(columnWidth - row.getChildAt(1).getWidth()) <= 1);
            assertEquals(16, item.getChildAt(0).getWidth());
            assertTrue(title.getWidth() > 0);
            assertTrue(title.getRight() < dot.getLeft());
            assertTrue(dot.getRight() < badge.getLeft());
            assertEquals(item.getWidth() - item.getPaddingRight(), badge.getRight());
            assertBadgeImage(badge, R.drawable.ic_badge_new, 34, 15);

            assertTrue(item.performClick());
            assertEquals(View.GONE, badge.getVisibility());
            assertEquals(View.VISIBLE, dot.getVisibility());
            layoutPanel(panel);
            assertEquals(columnWidth, item.getWidth());
            assertEquals(item.getWidth() - item.getPaddingRight(), dot.getRight());
        }
    }

    private static JSONObject featureConfig(Context context) throws Exception {
        byte[] bytes = TvCloud.read(context.getAssets().open("feature_new_badges.json"), 64 * 1024);
        return new JSONObject(new String(bytes, StandardCharsets.UTF_8));
    }

    private static NewBadges withFeatureVersions(Context app, String key, int version) throws Exception {
        JSONObject config = featureConfig(app);
        config.getJSONObject("items").getJSONObject(key).put("enabled", true).put("version", version);
        NewBadges state = new NewBadges(NewBadges.get(app).prefs, TvCloud.BASE,
                NewBadges.parseFeatureVersions(config.toString()));
        ReflectionHelpers.setStaticField(NewBadges.class, "instance", state);
        return state;
    }

    private static Map<String, NewBadgeView> featureBadges(QuickSettingsActivity panel) {
        return ReflectionHelpers.getField(panel, "featureBadges");
    }

    private static void assertVisibleFeatures(Map<String, NewBadgeView> badges, String... visibleKeys) {
        Set<String> visible = new HashSet<>();
        Collections.addAll(visible, visibleKeys);
        for (Map.Entry<String, NewBadgeView> entry : badges.entrySet()) {
            assertEquals(entry.getKey(), visible.contains(entry.getKey()) ? View.VISIBLE : View.GONE,
                    entry.getValue().getVisibility());
        }
    }

    private static void assertBadgeImage(NewBadgeView badge, int resId, int width, int height) {
        assertEquals(View.VISIBLE, badge.getVisibility());
        assertEquals(1, badge.getChildCount());
        assertNull(badge.getBackground());
        ImageView image = (ImageView) badge.getChildAt(0);
        assertEquals(ImageView.ScaleType.FIT_CENTER, image.getScaleType());
        assertEquals(width, image.getWidth());
        assertEquals(height, image.getHeight());
        assertEquals("NEW", image.getContentDescription());
        assertNull(image.getBackground());
        assertNull(image.getImageTintList());
        StateListDrawable art = (StateListDrawable) image.getDrawable();
        assertNotNull(art.getCurrent());
        assertEquals(resId, shadowOf(art.getCurrent()).getCreatedFromResId());
        assertFalse(image.getDrawable().isAutoMirrored());
    }

    @Test public void wallpaperAndExtensionCatalogsPersistExactAdditions() throws Exception {
        NewBadges state = testState();
        verifyAdditions(state.wallpapers, true);
        verifyAdditions(state.extensions, false);
        NewBadges restarted = new NewBadges(state.prefs, "test-endpoint", Collections.emptyMap());
        assertEquals(1, restarted.wallpapers.newCount());
        assertEquals(1, restarted.extensions.newCount());
    }

    private static void verifyAdditions(NewBadges.Catalog catalog, boolean wallpapers) throws Exception {
        catalog.loaded(catalog.beginRequest(), ids(wallpapers, 50));
        assertEquals(0, catalog.newCount());

        catalog.loaded(catalog.beginRequest(), ids(wallpapers, 52));
        assertEquals(2, catalog.newCount());
        catalog.loaded(catalog.beginRequest(), ids(wallpapers, 160));
        assertEquals(110, catalog.newCount());

        catalog.markSeen(ids(wallpapers, 160));
        assertEquals(0, catalog.newCount());
        // One more item arrives with the visited page's successful load.
        catalog.loaded(catalog.beginRequest(), ids(wallpapers, 161));
        assertEquals(1, catalog.newCount());
        catalog.markSeen(ids(wallpapers, 161));
        assertEquals(0, catalog.newCount());
        catalog.loaded(catalog.beginRequest(), ids(wallpapers, 162));
        assertEquals(1, catalog.newCount());
    }

    @Test public void slowResponseCannotReplaceNewerCatalogAndEmptyBaselineStillCounts() {
        NewBadges.Catalog catalog = testState().wallpapers;
        catalog.loaded(catalog.beginRequest(), Collections.emptySet());
        catalog.loaded(catalog.beginRequest(), Collections.singleton("new"));
        assertEquals(1, catalog.newCount());
        long slow = catalog.beginRequest();
        catalog.loaded(catalog.beginRequest(), Collections.singleton("new"));
        catalog.markSeen(Collections.singleton("new"));
        catalog.loaded(slow, Collections.singleton("stale"));
        assertEquals(0, catalog.newCount());
        catalog.loaded(catalog.beginRequest(), Collections.singleton("stale"));
        assertEquals(1, catalog.newCount());
    }

    @Config(shadows = CatalogSummaryService.class)
    @Test public void lateSuccessCannotTurnANewerFailureIntoAFourHourWait() throws Exception {
        NewBadges state = testState();
        NewBadges.Catalog catalog = state.wallpapers;
        String key = "wallpapers:test-endpoint:";
        catalog.loaded(catalog.beginRequest(), Collections.singleton("seen"));
        catalog.loaded(catalog.beginRequest(), Collections.singleton("pending"));
        long oldSummary = catalog.beginRequest();
        long oldPage = catalog.beginRequest();
        catalog.failed(catalog.beginRequest());
        long failedAt = state.prefs.getLong(key + "failed", 0);
        assertTrue(failedAt > 0);
        catalog.loaded(oldSummary, Collections.emptySet());
        catalog.pageLoaded(oldPage, Collections.singleton("seen"));
        assertEquals(failedAt, state.prefs.getLong(key + "failed", 0));
        assertEquals(1, catalog.newCount());

        CatalogSummaryService.respond(200, "{\"wallpaper_ids\":[\"seen\"],\"extension_ids\":[]}");
        state.refreshInBackground(false, Collections::emptySet, Collections::emptySet);
        awaitRefresh();
        assertEquals(0, CatalogSummaryService.requests.get());
        state.prefs.edit().putLong(key + "failed", failedAt - TimeUnit.MINUTES.toMillis(5)).apply();
        state.refreshInBackground(false, Collections::emptySet, Collections::emptySet);
        awaitRefresh();
        assertEquals(1, CatalogSummaryService.requests.get());
        assertEquals(0, catalog.newCount());
        catalog.failed(oldPage);
        assertFalse(state.prefs.contains(key + "failed"));
    }

    @Test public void firstPageFetchDoesNotSeedUnseenIdsOrThrottleAnUnshownPage() {
        NewBadges state = testState();
        NewBadges.Catalog catalog = state.extensions;
        long slow = catalog.beginRequest();
        catalog.pageLoaded(catalog.beginRequest(), Collections.singleton("unshown"));
        catalog.loaded(slow, Collections.singleton("older"));
        assertFalse(state.prefs.contains("extensions:test-endpoint:seen"));
        assertFalse(state.prefs.contains("extensions:test-endpoint:checked"));
        catalog.markSeen(Collections.singleton("shown"));
        catalog.pageLoaded(catalog.beginRequest(), Collections.singleton("unshown"));
        assertEquals(1, catalog.newCount());
    }

    @Test public void stalePresentationAcknowledgesOnlyItsOwnIds() throws Exception {
        NewBadges.Catalog catalog = testState().extensions;
        catalog.loaded(catalog.beginRequest(), ids(false, 1));
        catalog.loaded(catalog.beginRequest(), ids(false, 3));
        catalog.markSeen(Collections.singleton("item-1"));
        assertEquals(1, catalog.newCount());
        catalog.loaded(catalog.beginRequest(), ids(false, 3));
        assertEquals(1, catalog.newCount());
        catalog.markSeen(Collections.singleton("item-2"));
        assertEquals(0, catalog.newCount());
    }

    @Config(shadows = CatalogSummaryService.class)
    @Test public void ambiguousEmptyFallbackAndFailurePreservePendingUntilShortRetry() throws Exception {
        NewBadges state = testState();
        state.wallpapers.loaded(state.wallpapers.beginRequest(), ids(true, 1));
        state.wallpapers.loaded(state.wallpapers.beginRequest(), ids(true, 3));
        String wallpaper = "wallpapers:test-endpoint:", extension = "extensions:test-endpoint:";
        state.prefs.edit().remove(wallpaper + "checked").apply();
        CatalogSummaryService.respond(503, "");
        state.refreshInBackground(true, Collections::emptySet, () -> { throw new IOException("Offline"); });
        awaitRefresh();
        assertEquals(2, state.wallpapers.newCount());
        assertEquals(ids(true, 1), state.prefs.getStringSet(wallpaper + "seen", null));
        assertFalse(state.prefs.contains(extension + "seen"));
        assertFalse(state.prefs.contains(extension + "checked"));
        assertFalse(state.prefs.contains(wallpaper + "checked"));
        long earlier = System.currentTimeMillis() - TimeUnit.MINUTES.toMillis(6);
        state.prefs.edit().putLong(wallpaper + "failed", earlier).putLong(extension + "failed", earlier).apply();
        CatalogSummaryService.respond(200, "{\"wallpaper_ids\":[\"item-0\",\"item-2\"],\"extension_ids\":[\"a\"]}");
        state.refreshInBackground(true, Collections::emptySet, Collections::emptySet);
        awaitRefresh();
        assertEquals(1, CatalogSummaryService.requests.get());
        assertEquals(1, state.wallpapers.newCount());
        assertEquals(0, state.extensions.newCount());
        assertEquals(Collections.singleton("a"), state.prefs.getStringSet(extension + "seen", null));
        assertFalse(state.prefs.contains(wallpaper + "failed"));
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

    @Config(shadows = CatalogSummaryService.class)
    @Test public void inconsistentCountCannotClearTheBaseline() throws Exception {
        assertLegacyFallback(200, "{\"wallpaper_ids\":[],\"wallpaper_count\":1,\"extension_ids\":[]}");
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
        state.wallpapers.loaded(state.wallpapers.beginRequest(), ids(true, 1));
        state.extensions.loaded(state.extensions.beginRequest(), ids(false, 1));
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

            state.wallpapers.loaded(state.wallpapers.beginRequest(), ids(true, 3));
            state.extensions.loaded(state.extensions.beginRequest(), ids(false, 101));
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
            assertEquals(View.VISIBLE, wallpapers.getVisibility());
            assertEquals(2, state.wallpapers.newCount());
            assertTrue(extensionCard.performClick());
            assertEquals(HomeContentSettingsActivity.class.getName(),
                    shadowOf(panel).getNextStartedActivityForResult().intent.getComponent().getClassName());
            assertEquals(View.VISIBLE, extensions.getVisibility());
            assertEquals(100, state.extensions.newCount());
            state.wallpapers.markSeen(ids(true, 3));
            state.extensions.markSeen(ids(false, 101));
            ShadowLooper.idleMainLooper();
            assertEquals(View.GONE, wallpapers.getVisibility());
            assertEquals(View.GONE, extensions.getVisibility());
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
        state.wallpapers.loaded(state.wallpapers.beginRequest(), ids(true, 1));
        state.extensions.loaded(state.extensions.beginRequest(), ids(false, 1));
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
        return new NewBadges(prefs, "test-endpoint", Collections.emptyMap());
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
