package com.gentv.tv;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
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
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;

import java.io.IOException;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w1280dp-h720dp-land-mdpi", application = Application.class)
public class NewBadgesTest {
    @Test public void settingsClickClearsNewAcrossRecreationAndNextRevisionCanShowAgain() {
        NewBadges state = NewBadges.get(RuntimeEnvironment.getApplication());
        try (ActivityController<QuickSettingsActivity> controller =
                     Robolectric.buildActivity(QuickSettingsActivity.class).setup()) {
            QuickSettingsActivity panel = controller.get();
            NewBadgeView badge = ReflectionHelpers.getField(panel, "settingsBadge");
            assertVisibleLabel(badge, "NEW");
            assertTrue(((View) badge.getParent()).performClick());
            assertEquals(LauncherSettingsActivity.class.getName(),
                    shadowOf(panel).getNextStartedActivityForResult().intent.getComponent().getClassName());
            assertEquals(View.GONE, badge.getVisibility());
        }

        NewBadges restarted = new NewBadges(state.prefs, TvCloud.BASE);
        assertFalse(restarted.isNew("gentv_settings", 1));
        assertTrue(restarted.isNew("gentv_settings", 2));
        try (ActivityController<QuickSettingsActivity> controller =
                     Robolectric.buildActivity(QuickSettingsActivity.class).setup()) {
            NewBadgeView badge = ReflectionHelpers.getField(controller.get(), "settingsBadge");
            assertEquals(View.GONE, badge.getVisibility());
            badge.showNew(restarted.isNew("gentv_settings", 2));
            assertVisibleLabel(badge, "NEW");
        }
    }

    @Test public void wallpaperAndExtensionCatalogsPersistExactAdditionsAndCapOnlyTheLabel() throws Exception {
        NewBadges state = testState();
        verifyAdditions(state.wallpapers, true);
        verifyAdditions(state.extensions, false);
        NewBadges restarted = new NewBadges(state.prefs, "test-endpoint");
        assertEquals(1, restarted.wallpapers.newCount());
        assertEquals(1, restarted.extensions.newCount());
    }

    private static void verifyAdditions(NewBadges.Catalog catalog, boolean wallpapers) throws Exception {
        NewBadgeView badge = new NewBadgeView(RuntimeEnvironment.getApplication());
        catalog.loaded(catalog.beginRequest(), ids(wallpapers, 50), false);
        assertEquals(0, catalog.newCount());
        badge.showCount(catalog.newCount());
        assertEquals(View.GONE, badge.getVisibility());

        catalog.loaded(catalog.beginRequest(), ids(wallpapers, 52), false);
        badge.showCount(catalog.newCount());
        assertVisibleLabel(badge, "+2");
        catalog.loaded(catalog.beginRequest(), ids(wallpapers, 160), false);
        assertEquals(110, catalog.newCount());
        badge.showCount(catalog.newCount());
        assertVisibleLabel(badge, "+99");

        catalog.markSeen();
        assertEquals(0, catalog.newCount());
        // One more item arrives with the visited page's successful load.
        catalog.loaded(catalog.beginRequest(), ids(wallpapers, 161), true);
        badge.showCount(catalog.newCount());
        assertEquals(View.GONE, badge.getVisibility());
        catalog.loaded(catalog.beginRequest(), ids(wallpapers, 162), false);
        badge.showCount(catalog.newCount());
        assertVisibleLabel(badge, "+1");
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

    @Test public void failedBackgroundRefreshIsThrottled() throws Exception {
        NewBadges.Catalog catalog = testState().extensions;
        AtomicInteger fetches = new AtomicInteger();
        catalog.refreshInBackground(() -> {
            fetches.incrementAndGet();
            throw new IOException("Offline");
        });
        TvCloud.IO.submit(() -> {}).get(5, TimeUnit.SECONDS);
        catalog.refreshInBackground(() -> {
            fetches.incrementAndGet();
            return Collections.singleton("welcome");
        });
        TvCloud.IO.submit(() -> {}).get(5, TimeUnit.SECONDS);
        assertEquals(1, fetches.get());
        assertEquals(0, catalog.newCount());
    }

    @Test public void inlineBadgesFollowFocusAndFitBetweenOtherContentAt720p() throws Exception {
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
            LinearLayout wallpaperCard = (LinearLayout) wallpapers.getParent();
            LinearLayout extensionCard = (LinearLayout) extensions.getParent();
            View thumbnail = wallpaperCard.getChildAt(3);
            View arrow = wallpaperCard.getChildAt(4);
            View title = wallpaperCard.getChildAt(1);
            assertEquals(View.GONE, wallpapers.getVisibility());
            assertEquals(View.GONE, extensions.getVisibility());

            state.wallpapers.loaded(state.wallpapers.beginRequest(), ids(true, 3), false);
            state.extensions.loaded(state.extensions.beginRequest(), ids(false, 101), false);
            ShadowLooper.idleMainLooper();
            layoutPanel(panel);
            assertVisibleLabel(wallpapers, "+2");
            assertVisibleLabel(extensions, "+99");
            assertEquals(56, wallpaperCard.getHeight());
            assertEquals(45, extensionCard.getHeight());
            assertTrue(title.getRight() <= wallpapers.getLeft());
            assertTrue(wallpapers.getRight() <= thumbnail.getLeft());
            assertTrue(thumbnail.getRight() <= arrow.getLeft());
            assertEquals(extensionCard.getWidth() - extensionCard.getPaddingRight(), extensions.getRight());
            assertNull(wallpapers.getBackground());
            View dot = wallpapers.getChildAt(0);
            assertEquals(6, dot.getWidth());
            assertEquals(6, dot.getHeight());
            assertEquals(5, label(wallpapers).getLeft() - dot.getRight());
            assertEquals(0xFFFF5E57, ((GradientDrawable) dot.getBackground()).getColor().getDefaultColor());
            assertEquals(0.06f, label(wallpapers).getLetterSpacing(), 0f);
            assertEquals(0xC7FFFFFF, label(wallpapers).getCurrentTextColor());
            assertTrue(wallpaperCard.requestFocusFromTouch());
            assertEquals(0xFF374151, label(wallpapers).getCurrentTextColor());
            assertTrue(extensionCard.requestFocusFromTouch());
            assertEquals(0xC7FFFFFF, label(wallpapers).getCurrentTextColor());
            assertEquals(0xFF374151, label(extensions).getCurrentTextColor());

            wallpaperCard.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            extensionCard.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            layoutPanel(panel);
            assertTrue(title.getLeft() >= wallpapers.getRight());
            assertTrue(wallpapers.getLeft() >= thumbnail.getRight());
            assertTrue(thumbnail.getLeft() >= arrow.getRight());
            assertEquals(extensionCard.getPaddingLeft(), extensions.getLeft());
            assertEquals(View.TEXT_DIRECTION_LTR, label(extensions).getTextDirection());

            assertTrue(wallpaperCard.performClick());
            assertEquals(WallpaperGalleryActivity.class.getName(),
                    shadowOf(panel).getNextStartedActivityForResult().intent.getComponent().getClassName());
            assertEquals(View.GONE, wallpapers.getVisibility());
            assertTrue(extensionCard.performClick());
            assertEquals(HomeContentSettingsActivity.class.getName(),
                    shadowOf(panel).getNextStartedActivityForResult().intent.getComponent().getClassName());
            assertEquals(View.GONE, extensions.getVisibility());
        }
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
}
