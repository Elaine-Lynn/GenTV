package com.gentv.tv;

import android.app.Application;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Looper;
import android.os.UserManager;
import android.provider.Settings;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowPackageManager;

import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 34, qualifiers = "w1280dp-h720dp-land-mdpi", application = Application.class)
public class OpenOnStartFlowTest {
    private static final String PKG = "test.tv.player";
    private final Application app = RuntimeEnvironment.getApplication();
    private final SharedPreferences boot = app.getSharedPreferences(OpenOnStart.BOOT_PREFS, Context.MODE_PRIVATE);

    private ComponentName register(String name, String category, boolean exported) {
        ShadowPackageManager pm = shadowOf(app.getPackageManager());
        ComponentName component = new ComponentName(PKG, PKG + "." + name);
        pm.addActivityIfNotPresent(component).exported = exported;
        IntentFilter filter = new IntentFilter(Intent.ACTION_MAIN);
        if (category != null) filter.addCategory(category);
        pm.addIntentFilterForActivity(component, filter);
        return component;
    }

    private void prepare() {
        Settings.Global.putInt(app.getContentResolver(), Settings.Global.BOOT_COUNT, 42);
        app.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE)
                .edit().putString(OpenOnStart.KEY, PKG).putBoolean(Config.AUTO_UPDATE_PROMPTS_KEY, false).commit();
    }

    @Test public void resolvesOnlyAnExportedMainThenPrefersPhoneAndTvLaunchers() {
        register("Private", null, false);
        assertNull(OpenOnStart.intent(app.getPackageManager(), PKG));
        ComponentName main = register("Main", null, true);
        Intent fallback = OpenOnStart.intent(app.getPackageManager(), PKG);
        assertEquals(Intent.ACTION_MAIN, fallback.getAction());
        assertEquals(main, fallback.getComponent());
        assertNull(OpenOnStart.intent(app.getPackageManager(), "other.package"));
        ComponentName phone = register("Phone", Intent.CATEGORY_LAUNCHER, true);
        assertEquals(phone, OpenOnStart.intent(app.getPackageManager(), PKG).getComponent());
        ComponentName tv = register("Tv", Intent.CATEGORY_LEANBACK_LAUNCHER, true);
        assertEquals(tv, OpenOnStart.intent(app.getPackageManager(), PKG).getComponent());
    }

    @Test public void latePackageAfterFocusLaunchesOnceAndReturningHomeDoesNotRepeat() {
        prepare();
        try (ActivityController<MainActivity> home = Robolectric.buildActivity(MainActivity.class).setup()) {
            assertFalse(boot.contains(OpenOnStart.BOOT_KEY));
            home.windowFocusChanged(true);
            shadowOf(Looper.getMainLooper()).idle();
            assertFalse(boot.contains(OpenOnStart.BOOT_KEY));
            ComponentName main = register("Main", null, true);
            shadowOf(Looper.getMainLooper()).idleFor(1100, TimeUnit.MILLISECONDS);
            assertEquals(main, shadowOf(home.get()).getNextStartedActivity().getComponent());
            assertEquals(42, boot.getInt(OpenOnStart.BOOT_KEY, -1));
            home.windowFocusChanged(false).pause().resume().windowFocusChanged(true);
            shadowOf(Looper.getMainLooper()).idle();
            assertNull(shadowOf(home.get()).getNextStartedActivity());
        }
    }

    @Test public void directBootStandInNeverConsumesTheLaunch() {
        prepare();
        register("Main", null, true);
        UserManager users = (UserManager) app.getSystemService(Context.USER_SERVICE);
        shadowOf(users).setUserUnlocked(false);
        try (ActivityController<MainActivity> home = Robolectric.buildActivity(MainActivity.class).setup()) {
            home.windowFocusChanged(true);
            shadowOf(Looper.getMainLooper()).idle();
            assertTrue(home.get().waitingForUnlock());
            assertFalse(boot.contains(OpenOnStart.BOOT_KEY));
            assertNull(shadowOf(home.get()).getNextStartedActivity());
        } finally {
            shadowOf(users).setUserUnlocked(true);
        }
        try (ActivityController<MainActivity> home = Robolectric.buildActivity(MainActivity.class).setup()) {
            home.windowFocusChanged(true);
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(PKG, shadowOf(home.get()).getNextStartedActivity().getComponent().getPackageName());
        }
    }

    @Test public void choosingAnAppMarksThisBootAndSurvivesTemporarySignalLoss() {
        prepare();
        assertTrue(OpenOnStart.save(app, PKG));
        OpenOnStart.Boot now = OpenOnStart.current(app);
        assertFalse(now.due(boot, PKG, app.getPackageName()));
        assertFalse(new OpenOnStart.Boot(-1, "", now.elapsed + 100000).due(boot, PKG, app.getPackageName()));
        assertTrue(new OpenOnStart.Boot(42, "next", 1).due(boot, PKG, app.getPackageName()));
    }

    public static class BlockedHome extends MainActivity {
        boolean blocked = true;
        @Override public void startActivity(Intent intent) {
            if (blocked && intent.getComponent() != null && PKG.equals(intent.getComponent().getPackageName())) {
                throw new SecurityException("App not ready");
            }
            super.startActivity(intent);
        }
    }

    @Test public void rejectedStartLeavesBootPendingUntilNextFocus() {
        prepare();
        register("Main", null, true);
        try (ActivityController<BlockedHome> home = Robolectric.buildActivity(BlockedHome.class).setup()) {
            home.windowFocusChanged(true);
            shadowOf(Looper.getMainLooper()).idle();
            assertFalse(boot.contains(OpenOnStart.BOOT_KEY));
            home.get().blocked = false;
            home.windowFocusChanged(false).windowFocusChanged(true);
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(42, boot.getInt(OpenOnStart.BOOT_KEY, -1));
            assertEquals(PKG, shadowOf(home.get()).getNextStartedActivity().getComponent().getPackageName());
        }
    }
}
