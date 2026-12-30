package com.gentv.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.leanback.widget.VerticalGridView;
import androidx.recyclerview.widget.RecyclerView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.RealObject;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowPackageManager;
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w1280dp-h720dp-land-mdpi", application = Application.class)
public class LeanbackDialogLayoutTest {
    private ActivityController<Activity> host;
    private Activity activity;

    @Before public void setUp() {
        host = Robolectric.buildActivity(Activity.class).setup();
        activity = host.get();
        ReflectionHelpers.setStaticField(LaunchableAppCatalog.class, "instance", null);
    }

    @After public void tearDown() throws Exception {
        host.close();
        // Finish outstanding dialog copies before Robolectric discards this test's main queue.
        shadowOf(Looper.getMainLooper()).idle();
        ExecutorService filters = ReflectionHelpers.getStaticField(DialogBackdrop.class, "WORKER");
        filters.submit(() -> { }).get(5, TimeUnit.SECONDS);
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void keyMappingProfileLaysOutGlassOptions() {
        KeyMappingDialog mapping = new KeyMappingDialog(activity, intent -> false);
        mapping.show();
        try {
            ArrayList<View> profiles = new ArrayList<>();
            mapping.getWindow().getDecorView().findViewsWithText(profiles,
                    activity.getText(R.string.key_mapping_profile_label),
                    View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
            assertEquals(1, profiles.size());
            assertTrue(profiles.get(0).performClick());
            assertGridLayout(ShadowDialog.getLatestDialog(), 3);
        } finally {
            mapping.dismiss();
        }
    }

    @Test public void keyMappingTimelineKeepsTheRemoteFocusOrderAcrossServiceChanges() {
        assertTrue(RemoteKeyMappings.save(activity, Arrays.asList(
                new RemoteKeyMappings.Entry(100, 0, "com.example.player"),
                new RemoteKeyMappings.Entry(101, 0, "com.example.player"))));
        KeyMappingDialog mapping = new KeyMappingDialog(activity, intent -> false);
        mapping.show();
        try {
            measureDecor(mapping);
            CompactSettingsSheet sheet = ReflectionHelpers.getField(mapping, "sheet");
            assertEquals(585, sheet.getWidth());
            assertEquals("✓", stepNode(sheet, 1));
            assertEquals("2", stepNode(sheet, 2));
            assertEquals("✓", stepNode(sheet, 3));
            ViewGroup profileRail = (ViewGroup) ((ViewGroup) sheet.column.getChildAt(1)).getChildAt(0);
            assertTrue(profileRail.getChildAt(1).getHeight() > 0);

            View model = mapping.getCurrentFocus();
            assertNotNull(model);
            View service = model.focusSearch(View.FOCUS_DOWN);
            View toggle = service.focusSearch(View.FOCUS_DOWN);
            View firstRule = toggle.focusSearch(View.FOCUS_DOWN);
            View secondRule = firstRule.focusSearch(View.FOCUS_DOWN);
            List<View> rows = Arrays.asList(model, service, toggle, firstRule, secondRule);
            assertEquals(rows, sheet.getFocusables(View.FOCUS_DOWN));
            assertEquals(secondRule, secondRule.focusSearch(View.FOCUS_DOWN));

            ReflectionHelpers.setStaticField(InputKeyService.class, "running", new InputKeyService());
            HomeKeyService.keyServiceConnectionChanged();
            assertEquals("✓", stepNode(sheet, 2));
            assertEquals("✓", stepNode(sheet, 3));
            View add = secondRule.focusSearch(View.FOCUS_DOWN);
            List<View> enabledRows = new ArrayList<>(rows);
            enabledRows.add(add);
            assertEquals(enabledRows, sheet.getFocusables(View.FOCUS_DOWN));
            for (int i = 0; i < enabledRows.size(); i++) {
                View row = enabledRows.get(i);
                assertEquals(enabledRows.get(Math.max(0, i - 1)), row.focusSearch(View.FOCUS_UP));
                assertEquals(enabledRows.get(Math.min(enabledRows.size() - 1, i + 1)), row.focusSearch(View.FOCUS_DOWN));
                assertEquals(row, row.focusSearch(View.FOCUS_LEFT));
                assertEquals(row, row.focusSearch(View.FOCUS_RIGHT));
            }

            ReflectionHelpers.setStaticField(InputKeyService.class, "running", null);
            HomeKeyService.keyServiceConnectionChanged();
            assertEquals("2", stepNode(sheet, 2));
            assertEquals(rows, sheet.getFocusables(View.FOCUS_DOWN));

            ReflectionHelpers.setStaticField(InputKeyService.class, "running", new InputKeyService());
            HomeKeyService.keyServiceConnectionChanged();
            assertTrue(RemoteKeyMappings.save(activity, Collections.emptyList()));
            ReflectionHelpers.callInstanceMethod(mapping, "render");
            assertEquals("3", stepNode(sheet, 3));
        } finally {
            ReflectionHelpers.setStaticField(InputKeyService.class, "running", null);
            mapping.dismiss();
        }
    }

    @Test public void failedEnumerationRetriesOnNextObservationButRealEmptyResultIsCached() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        Context flaky = new ContextWrapper(activity.getApplicationContext()) {
            @Override public Context getApplicationContext() { return this; }
            @Override public Context createConfigurationContext(Configuration configuration) {
                if (attempts.incrementAndGet() == 1) throw new IllegalStateException("Package service restarting");
                return super.createConfigurationContext(configuration);
            }
        };
        LaunchableAppCatalog catalog = LaunchableAppCatalog.get(flaky);
        List<Map<String, String>> results = new ArrayList<>();
        Runnable first = catalog.observe(activity, results::add);
        drainAppCatalog();
        first.run();
        assertEquals(1, results.size());
        assertNull(results.get(0));
        assertNull(catalog.cached(activity));
        assertTrue(new OpenOnStartDialog.PickerItems(results.get(0), "saved.app").isPending());
        Runnable second = catalog.observe(activity, results::add);
        drainAppCatalog();
        second.run();
        assertEquals(2, attempts.get());
        assertTrue(results.get(1).isEmpty());
        assertSame(results.get(1), catalog.cached(activity));
        assertTrue(new OpenOnStartDialog.PickerItems(results.get(1), "saved.app").isHomeSelected());
    }

    @Implements(ResolveInfo.class)
    public static class BrokenLabel {
        @RealObject ResolveInfo info;
        @Implementation protected CharSequence loadLabel(PackageManager packages) {
            if ("example.broken".equals(info.activityInfo.packageName))
                throw new android.content.res.Resources.NotFoundException("Label");
            return "Player";
        }
    }

    @Test @Config(shadows = BrokenLabel.class)
    public void badLabelFallsBackToPackageAndKeepsTheOtherLaunchableApps() throws Exception {
        ShadowPackageManager packages = shadowOf(activity.getPackageManager());
        IntentFilter launch = new IntentFilter(Intent.ACTION_MAIN);
        launch.addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        for (String pkg : Arrays.asList("example.broken", "example.player")) {
            ComponentName component = new ComponentName(pkg, pkg + ".Main");
            packages.addActivityIfNotPresent(component);
            packages.addIntentFilterForActivity(component, launch);
        }
        LaunchableAppCatalog catalog = LaunchableAppCatalog.get(activity);
        Runnable stop = catalog.observe(activity, apps -> { });
        drainAppCatalog();
        stop.run();
        Map<String, String> snapshot = catalog.cached(activity);
        assertEquals("example.broken", snapshot.get("example.broken"));
        assertEquals("Player", snapshot.get("example.player"));
    }

    private void drainAppCatalog() throws Exception {
        shadowOf(Looper.getMainLooper()).idle();
        ExecutorService worker = ReflectionHelpers.getField(LaunchableAppCatalog.get(activity), "worker");
        worker.submit(() -> { }).get(5, TimeUnit.SECONDS);
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static String stepNode(CompactSettingsSheet sheet, int step) {
        ViewGroup section = (ViewGroup) sheet.column.getChildAt(step);
        ViewGroup rail = (ViewGroup) section.getChildAt(0);
        return ((TextView) rail.getChildAt(0)).getText().toString();
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void startupPickerLaysOutTenAppsInTwoColumnsWithLeanbackParams() throws Exception {
        ShadowPackageManager packages = shadowOf(activity.getPackageManager());
        IntentFilter launch = new IntentFilter(Intent.ACTION_MAIN);
        launch.addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        for (int i = 0; i < 12; i++) {
            String pkg = "com.example.player" + i;
            ComponentName component = new ComponentName(pkg, pkg + ".Player");
            packages.addActivityIfNotPresent(component);
            packages.addIntentFilterForActivity(component, launch);
        }
        Dialog dialog = OpenOnStartDialog.create(activity);
        try {
            dialog.show();
            VerticalGridView grid = findGrid(measureDecor(dialog));
            assertNotNull(grid);
            assertEquals(0, grid.getAdapter().getItemCount());
            drainAppCatalog();
            measureDecor(dialog);
            assertEquals(12, grid.getAdapter().getItemCount());
            RecyclerView.LayoutManager layout = grid.getLayoutManager();
            Class<?> leanbackParams = layout.generateDefaultLayoutParams().getClass();
            for (int position = 0; position < 10; position++) {
                LinearLayout child = (LinearLayout) layout.findViewByPosition(position);
                assertNotNull("Missing grid item " + position, child);
                assertEquals(leanbackParams, child.getLayoutParams().getClass());
                assertEquals(View.GONE, child.getChildAt(2).getVisibility());
            }
            View first = layout.findViewByPosition(0);
            View second = layout.findViewByPosition(1);
            assertEquals(first.getTop(), second.getTop());
            assertTrue(second.getLeft() > first.getLeft());
            assertTrue(layout.findViewByPosition(2).getTop() > first.getTop());

            LinearLayout panel = (LinearLayout) grid.getParent();
            LinearLayout home = (LinearLayout) panel.getChildAt(1);
            assertEquals(615, panel.getWidth());
            assertEquals(View.VISIBLE, home.getChildAt(2).getVisibility());
            assertTrue(panel.getChildAt(2).getFocusables(View.FOCUS_DOWN).isEmpty());
            assertTrue(second.requestFocusFromTouch());
            assertTrue(grid.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP)));
            assertTrue(home.isFocused());
        } finally {
            dialog.dismiss();
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void startupPickerSavesAppAndHomeChoicesInPlaceUntilBack() throws Exception {
        String firstPackage = "com.example.alpha";
        String secondPackage = "com.example.beta";
        ShadowPackageManager packages = shadowOf(activity.getPackageManager());
        IntentFilter launch = new IntentFilter(Intent.ACTION_MAIN);
        launch.addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        for (String pkg : Arrays.asList(firstPackage, secondPackage)) {
            ComponentName player = new ComponentName(pkg, pkg + ".Player");
            packages.addActivityIfNotPresent(player).nonLocalizedLabel = pkg;
            packages.addIntentFilterForActivity(player, launch);
        }
        SharedPreferences settings = activity.getSharedPreferences(com.gentv.tv.Config.SETTINGS_NAME, Activity.MODE_PRIVATE);
        settings.edit().putString(OpenOnStart.KEY, firstPackage).commit();

        Dialog dialog = OpenOnStartDialog.create(activity);
        try {
            dialog.show();
            VerticalGridView list = findGrid(measureDecor(dialog));
            drainAppCatalog();
            measureDecor(dialog);
            RecyclerView.LayoutManager layout = list.getLayoutManager();
            LinearLayout first = (LinearLayout) layout.findViewByPosition(0);
            LinearLayout second = (LinearLayout) layout.findViewByPosition(1);
            LinearLayout panel = (LinearLayout) list.getParent();
            LinearLayout home = (LinearLayout) panel.getChildAt(1);
            ViewGroup header = (ViewGroup) panel.getChildAt(0);
            TextView status = (TextView) ((ViewGroup) header.getChildAt(1)).getChildAt(1);
            assertEquals(firstPackage, status.getText().toString());
            assertEquals(View.VISIBLE, first.getChildAt(2).getVisibility());

            List<Integer> changedRows = new ArrayList<>();
            list.getAdapter().registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
                @Override public void onChanged() { throw new AssertionError("Unexpected full grid refresh"); }

                @Override public void onItemRangeChanged(int positionStart, int itemCount, Object payload) {
                    assertEquals(1, itemCount);
                    assertNotNull(payload);
                    changedRows.add(positionStart);
                }
            });

            assertTrue(second.performClick());
            measureDecor(dialog);
            assertEquals(secondPackage, settings.getString(OpenOnStart.KEY, null));
            assertEquals(secondPackage, status.getText().toString());
            assertEquals(Arrays.asList(0, 1), changedRows);
            assertEquals(View.GONE, first.getChildAt(2).getVisibility());
            assertEquals(View.VISIBLE, second.getChildAt(2).getVisibility());
            assertEquals(View.GONE, home.getChildAt(2).getVisibility());
            assertSame(second, dialog.getCurrentFocus());
            assertTrue(dialog.isShowing());

            changedRows.clear();
            assertTrue(home.performClick());
            measureDecor(dialog);
            assertEquals("", settings.getString(OpenOnStart.KEY, null));
            assertEquals(activity.getString(R.string.open_on_start_off_row), status.getText().toString());
            assertEquals(Collections.singletonList(1), changedRows);
            assertEquals(View.GONE, second.getChildAt(2).getVisibility());
            assertEquals(View.VISIBLE, home.getChildAt(2).getVisibility());
            assertSame(home, dialog.getCurrentFocus());
            assertTrue(dialog.isShowing());

            dialog.onBackPressed();
            assertFalse(dialog.isShowing());
            assertEquals("", settings.getString(OpenOnStart.KEY, null));
        } finally {
            dialog.dismiss();
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void disablingTheSelectedStartupAppRefreshesTheOpenPickerAndMovesFocusHome() throws Exception {
        String packageName = "com.example.startup";
        ComponentName player = new ComponentName(packageName, packageName + ".Player");
        PackageManager pm = activity.getPackageManager();
        ShadowPackageManager packages = shadowOf(pm);
        IntentFilter launch = new IntentFilter(Intent.ACTION_MAIN);
        launch.addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        packages.addActivityIfNotPresent(player);
        packages.addIntentFilterForActivity(player, launch);
        activity.getSharedPreferences(com.gentv.tv.Config.SETTINGS_NAME, Activity.MODE_PRIVATE)
                .edit().putString(OpenOnStart.KEY, packageName).apply();

        Dialog dialog = OpenOnStartDialog.create(activity);
        try {
            dialog.show();
            VerticalGridView list = findGrid(measureDecor(dialog));
            drainAppCatalog();
            measureDecor(dialog);
            assertNotNull(LaunchableAppCatalog.get(activity).cached(activity));
            assertTrue(LaunchableAppCatalog.get(activity).cached(activity).containsKey(packageName));
            assertEquals(1, list.getAdapter().getItemCount());
            assertTrue(list.hasFocus());
            pm.setComponentEnabledSetting(player, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
            activity.sendBroadcast(new Intent(Intent.ACTION_PACKAGE_CHANGED, Uri.fromParts("package", packageName, null)));
            drainAppCatalog();

            LinearLayout panel = (LinearLayout) list.getParent();
            LinearLayout home = (LinearLayout) panel.getChildAt(1);
            assertEquals(0, list.getAdapter().getItemCount());
            assertTrue(home.isFocused());
            assertEquals(View.VISIBLE, home.getChildAt(2).getVisibility());
            ArrayList<View> status = new ArrayList<>();
            panel.getChildAt(0).findViewsWithText(status, activity.getText(R.string.open_on_start_off_row), View.FIND_VIEWS_WITH_TEXT);
            assertEquals(1, status.size());
        } finally {
            dialog.dismiss();
        }
    }

    @Test public void folderChooseLaysOutCheckableRows() {
        List<FolderSheet.AppChoice> choices = Arrays.asList(
                new FolderSheet.AppChoice("Player", () -> null, true),
                new FolderSheet.AppChoice("Weather", () -> null, false));
        assertGridLayout(FolderSheet.choose(activity, "Choose apps", "", choices, () -> { }), 2);
    }

    @Test public void folderGridLaysOutTilesAcrossRows() {
        List<FolderSheet.AppTile> tiles = Arrays.asList(
                new FolderSheet.AppTile("Player", banner -> null),
                new FolderSheet.AppTile("Weather", banner -> null),
                new FolderSheet.AppTile("Gallery", banner -> null),
                new FolderSheet.AppTile("Radio", banner -> null),
                new FolderSheet.AppTile("Clock", banner -> null));
        assertGridLayout(FolderSheet.grid(activity, "Apps", "", tiles, position -> { },
                null, null, null, null, TileStyle.BANNER, 12), 5);
    }

    @Test public void decorMeasurementResolvesNonPositiveWidthsToTheDisplayWidth() {
        Dialog dialog = new Dialog(activity);
        try {
            dialog.show();
            int displayWidth = activity.getResources().getDisplayMetrics().widthPixels;
            for (int width : new int[]{ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 480}) {
                dialog.getWindow().setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
                assertEquals(width > 0 ? width : displayWidth, measureDecor(dialog).getMeasuredWidth());
            }
        } finally {
            dialog.dismiss();
        }
    }

    private View measureDecor(Dialog dialog) {
        // Let the dialog attach its decor before laying out a fullscreen window by hand.
        shadowOf(Looper.getMainLooper()).idleFor(16, TimeUnit.MILLISECONDS);
        View decor = dialog.getWindow().getDecorView();
        int width = dialog.getWindow().getAttributes().width;
        if (width <= 0) width = activity.getResources().getDisplayMetrics().widthPixels;
        int maxHeight = activity.getResources().getDisplayMetrics().heightPixels;
        decor.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST));
        decor.layout(0, 0, decor.getMeasuredWidth(), decor.getMeasuredHeight());
        return decor;
    }

    private void assertGridLayout(Dialog dialog, int itemCount) {
        try {
            if (!dialog.isShowing()) dialog.show();
            View decor = measureDecor(dialog);

            VerticalGridView grid = findGrid(decor);
            assertNotNull(grid);
            RecyclerView.LayoutManager layout = grid.getLayoutManager();
            Class<?> paramsType = layout.generateDefaultLayoutParams().getClass();
            assertEquals(itemCount, grid.getChildCount());
            for (int position = 0; position < itemCount; position++) {
                View child = layout.findViewByPosition(position);
                assertNotNull("Missing grid item " + position, child);
                assertTrue(child.getWidth() > 0 && child.getHeight() > 0);
                assertEquals(paramsType, child.getLayoutParams().getClass());
            }
        } finally {
            dialog.dismiss();
        }
    }

    private static VerticalGridView findGrid(View view) {
        if (view instanceof VerticalGridView) return (VerticalGridView) view;
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int index = 0; index < group.getChildCount(); index++) {
            VerticalGridView grid = findGrid(group.getChildAt(index));
            if (grid != null) return grid;
        }
        return null;
    }
}
