package com.gentv.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;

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
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowPackageManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w1280dp-h720dp-land-mdpi", application = Application.class)
public class LeanbackDialogLayoutTest {
    private ActivityController<Activity> host;
    private Activity activity;

    @Before public void setUp() {
        host = Robolectric.buildActivity(Activity.class).setup();
        activity = host.get();
    }

    @After public void tearDown() {
        host.close();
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

    @Test public void openOnStartLaysOutOffSectionAndAppRows() {
        ShadowPackageManager packages = shadowOf(activity.getPackageManager());
        ComponentName component = new ComponentName("com.example.player", "com.example.player.Player");
        packages.addActivityIfNotPresent(component);
        IntentFilter launch = new IntentFilter(Intent.ACTION_MAIN);
        launch.addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        packages.addIntentFilterForActivity(component, launch);

        assertGridLayout(OpenOnStartDialog.create(activity), 3);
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
