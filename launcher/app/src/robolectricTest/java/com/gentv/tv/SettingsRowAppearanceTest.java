package com.gentv.tv;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Application;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w1280dp-h720dp-land-mdpi", application = Application.class)
public class SettingsRowAppearanceTest {
    @Test public void musicControlsApplyFocusScaleImmediatelyWhenAnimationsAreOff() throws Exception {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            HomeMusicPanel.Labels labels = new HomeMusicPanel.Labels(new JSONObject()
                    .put("start", "Start").put("play", "Play").put("pause", "Pause")
                    .put("previous", "Previous").put("next", "Next"));
            HomeMusicPanel panel = new HomeMusicPanel(activity, 320, labels, null);
            activity.setContentView(panel);
            activity.getSharedPreferences(com.gentv.tv.Config.SETTINGS_NAME, Activity.MODE_PRIVATE)
                    .edit().putBoolean("animations", false).apply();
            View previous = ReflectionHelpers.getField(panel, "previous");
            View next = ReflectionHelpers.getField(panel, "next");
            View toggle = panel.target();
            assertTrue(toggle.requestFocus());
            for (View button : new View[] {previous, next, toggle}) {
                assertTrue(button.requestFocus());
                for (View control : new View[] {previous, next, toggle}) {
                    float expected = control == button ? 1.28f : 1f;
                    assertEquals(expected, control.getScaleX(), 0f);
                    assertEquals(expected, control.getScaleY(), 0f);
                }
            }
        }
    }

    @Test public void actionToggleAndStepperTitlesStartWithTheSameUnfocusedInk() {
        try (ActivityController<LauncherSettingsActivity> controller = Robolectric.buildActivity(LauncherSettingsActivity.class).setup()) {
            LauncherSettingsActivity activity = controller.get();
            View removedApps = activity.findViewById(R.id.moreAppsChoice);
            assertEquals(View.VISIBLE, removedApps.getVisibility());
            assertTrue(activity.findViewById(R.id.animationsChoice).requestFocus());
            int[] rows = {R.id.moreAppsChoice, R.id.systemFolderChoice, R.id.updatePromptsChoice, R.id.shapeChoice};
            for (int id : rows) {
                LauncherSettingRow row = activity.findViewById(id);
                TextView title = (TextView) row.getChildAt(0);
                assertFalse(row.isFocused());
                assertEquals(0xfff6f7fa, title.getCurrentTextColor());
                assertEquals(1f, title.getAlpha(), 0f);
            }
            for (int id : rows) {
                LauncherSettingRow row = activity.findViewById(id);
                TextView title = (TextView) row.getChildAt(0);
                assertTrue(row.requestFocus());
                assertEquals(0xff0d1421, title.getCurrentTextColor());
                assertEquals(1f, title.getAlpha(), 0f);
            }
        }
    }

    @Test public void repeatedCheckedUpdatesKeepBothAnimationsRunningAndDetachSettlesThem() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            activity.getSharedPreferences(com.gentv.tv.Config.SETTINGS_NAME, Activity.MODE_PRIVATE)
                    .edit().putBoolean("animations", true).apply();
            LinearLayout group = new LinearLayout(activity);
            activity.setContentView(group);
            GuardToggleButton guard;
            // Keep the host's automatic low-memory policy from selecting reduced motion in this test.
            Boolean limited = ReflectionHelpers.getStaticField(DesktopStore.class, "limitedDevice");
            ReflectionHelpers.setStaticField(DesktopStore.class, "limitedDevice", false);
            try {
                guard = new GuardToggleButton(activity);
            } finally {
                ReflectionHelpers.setStaticField(DesktopStore.class, "limitedDevice", limited);
            }
            LauncherSettingRow row = new LauncherSettingRow(activity, null);
            row.bindToggle(v -> { });
            row.setAnimateFocus(true);
            row.showChecked(false);
            group.addView(guard, new LinearLayout.LayoutParams(36, 20));
            group.addView(row, new LinearLayout.LayoutParams(320, 46));
            group.measure(exactly(400), exactly(60));
            group.layout(0, 0, 400, 60);
            assertNotNull(guard.getWindowToken());

            assertSmoothUpdate(guard, guard::setChecked);
            assertSmoothUpdate(row, row::showChecked);

            ToggleMotion motion = ReflectionHelpers.getField(row, "switchMotion");
            ValueAnimator animator = ReflectionHelpers.getField(motion, "animator");
            float before = motion.progress();
            row.showChecked(false);
            assertEquals(before, motion.progress(), 0.0001f);
            animator.setCurrentPlayTime(60);
            assertTrue(motion.progress() > 0f && motion.progress() < before);

            group.removeAllViews();
            assertFalse(animator.isStarted());
            assertEquals(0f, motion.progress(), 0f);
            ToggleMotion guardMotion = ReflectionHelpers.getField(guard, "switchMotion");
            ValueAnimator guardAnimator = ReflectionHelpers.getField(guardMotion, "animator");
            assertFalse(guardAnimator.isStarted());
            assertEquals(1f, guardMotion.progress(), 0f);
        }
    }

    @Test public void trackColorFollowsTheSameProgressOnLightAndDarkBackgrounds() {
        ArgbEvaluator evaluator = new ArgbEvaluator();
        float progress = 128 / 255f;
        for (boolean focused : new boolean[]{false, true}) {
            int off = ToggleAppearance.trackColor(false, focused);
            int on = ToggleAppearance.trackColor(true, focused);
            assertEquals(off, ToggleAppearance.trackColor(0f, focused));
            assertEquals(evaluator.evaluate(progress, off, on), ToggleAppearance.trackColor(progress, focused));
            assertEquals(on, ToggleAppearance.trackColor(1f, focused));
        }
    }

    private static void assertSmoothUpdate(View view, java.util.function.Consumer<Boolean> setChecked) {
        setChecked.accept(true);
        ToggleMotion motion = ReflectionHelpers.getField(view, "switchMotion");
        ValueAnimator animator = ReflectionHelpers.getField(motion, "animator");
        assertNotNull(animator);
        assertEquals(220L, animator.getDuration());

        animator.setCurrentPlayTime(20);
        float first = motion.progress();
        assertTrue(first > 20f / 220f && first < 1f);
        setChecked.accept(true);
        assertSame(animator, ReflectionHelpers.getField(motion, "animator"));
        assertTrue(animator.isStarted());
        assertEquals(20L, animator.getCurrentPlayTime());
        assertEquals(first, motion.progress(), 0f);

        animator.setCurrentPlayTime(65);
        assertTrue(motion.progress() > first && motion.progress() < 1f);
    }

    private static int exactly(int size) { return View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY); }
}
