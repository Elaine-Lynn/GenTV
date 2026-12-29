package com.gentv.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.callInstanceMethod;
import static org.robolectric.util.ReflectionHelpers.getField;
import static org.robolectric.util.ReflectionHelpers.setField;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Looper;
import android.widget.Button;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

@RunWith(RobolectricTestRunner.class)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = 34, qualifiers = "w1280dp-h720dp-land-mdpi", application = Application.class)
public class CloudUpdateCancellationTest {
    @Test public void updateSwitchDefaultsOnAndSuppressesOnlyAutomaticPages() {
        SharedPreferences choices = RuntimeEnvironment.getApplication()
                .getSharedPreferences(com.gentv.tv.Config.SETTINGS_NAME, Context.MODE_PRIVATE);
        assertTrue(com.gentv.tv.Config.autoUpdatePrompts(choices));
        try (ActivityController<LauncherSettingsActivity> settings = Robolectric.buildActivity(LauncherSettingsActivity.class).setup()) {
            assertEquals(0, settings.get().getResources()
                    .getIdentifier("tvSettingsChoice", "id", settings.get().getPackageName()));
            assertTrue(settings.get().findViewById(R.id.updatePromptsChoice).performClick());
        }
        assertFalse(com.gentv.tv.Config.autoUpdatePrompts(choices));
        Intent automatic = new Intent().putExtra(CloudSettingsActivity.EXTRA_AUTOMATIC_CHECK, true);
        try (ActivityController<CloudSettingsActivity> update = Robolectric.buildActivity(CloudSettingsActivity.class, automatic).create()) {
            assertTrue(update.get().isFinishing());
            assertNull(getField(update.get(), "checking"));
        }

        Intent manual = new Intent().putExtra(CloudSettingsActivity.EXTRA_FOCUS_TEST, true);
        try (ActivityController<CloudSettingsActivity> update = Robolectric.buildActivity(CloudSettingsActivity.class, manual).setup()) {
            CloudSettingsActivity page = update.get();
            assertFalse(page.isFinishing());
            assertTrue(TvCloud.mayShowUpdate(page, false));
            callInstanceMethod(page, "showCheckingCard");
            assertNotNull(getField(page, "checking"));
            UpdateCheck request = new UpdateCheck();
            setField(page, "updateCheck", request);
            Runnable available = () -> callInstanceMethod(page, "showAvailable",
                    ClassParameter.from(long.class, (long) BuildConfig.VERSION_CODE + 1),
                    ClassParameter.from(String.class, "3.8"), ClassParameter.from(int.class, UpdatePolicy.STANDARD),
                    ClassParameter.from(String.class, "Release notes"), ClassParameter.from(Runnable.class, () -> { }));
            callInstanceMethod(page, "deliverCheck", ClassParameter.from(UpdateCheck.class, request),
                    ClassParameter.from(Runnable.class, available));
            shadowOf(Looper.getMainLooper()).idle();
            assertNull(getField(page, "checking"));
            TextView headline = getField(page, "headline");
            assertEquals(page.getString(R.string.update_available_title, "3.8"), headline.getText().toString());
            assertFalse(page.isFinishing());
        }
    }

    @Test public void cancelButtonDropsAResultAlreadyQueuedForTheUi() throws Exception {
        assertCancelled(true);
    }

    @Test public void backDropsAResultAlreadyQueuedForTheUi() throws Exception {
        assertCancelled(false);
    }

    private static void assertCancelled(boolean useButton) throws Exception {
        Intent intent = new Intent().putExtra(CloudSettingsActivity.EXTRA_FOCUS_TEST, true);
        try (ActivityController<CloudSettingsActivity> controller =
                     Robolectric.buildActivity(CloudSettingsActivity.class, intent).setup()) {
            CloudSettingsActivity page = controller.get();
            UpdateCheck request = new UpdateCheck();
            setField(page, "updateCheck", request);
            callInstanceMethod(page, "showCheckingCard");

            FutureTask<Void> send = new FutureTask<>(() -> {
                Runnable result = () -> TvCloud.rememberValidated(page, BuildConfig.VERSION_CODE + 1, UpdatePolicy.STANDARD);
                callInstanceMethod(page, "deliverCheck", ClassParameter.from(UpdateCheck.class, request),
                        ClassParameter.from(Runnable.class, result));
            }, null);
            new Thread(send).start();
            send.get(5, TimeUnit.SECONDS);

            if (useButton) {
                UpdateCheckCard card = getField(page, "checking");
                Button cancel = getField(card, "cancel");
                assertTrue(cancel.performClick());
            } else {
                page.onBackPressed();
            }
            shadowOf(Looper.getMainLooper()).idle();
            assertTrue(request.isCancelled());
            assertNull(getField(page, "updateCheck"));
            assertEquals(0L, TvCloud.prefs(page).getLong("availableVersion", 0));
        }
    }
}
