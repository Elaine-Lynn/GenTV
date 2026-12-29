package com.gentv.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.callInstanceMethod;
import static org.robolectric.util.ReflectionHelpers.getField;
import static org.robolectric.util.ReflectionHelpers.setField;

import android.app.Application;
import android.content.Intent;
import android.os.Looper;
import android.widget.Button;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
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
