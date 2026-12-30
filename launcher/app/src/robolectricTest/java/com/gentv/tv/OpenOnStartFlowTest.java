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
import static com.gentv.tv.OpenOnStart.Decision.*;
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

    @Test public void bareMainSkipsHomeSetupAndActivitiesWithUnheldPermissions() {
        register("Home", Intent.CATEGORY_HOME, true);
        register("Wizard", "android.intent.category.SETUP_WIZARD", true);
        register("SetupWizard", null, true);
        ComponentName locked = register("Locked", null, true);
        shadowOf(app.getPackageManager()).addActivityIfNotPresent(locked).permission = "test.signature.only";
        assertNull(OpenOnStart.intent(app.getPackageManager(), PKG));
        ComponentName regular = register("Normal", null, true);
        assertEquals(regular, OpenOnStart.intent(app.getPackageManager(), PKG).getComponent());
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
        assertEquals(HANDLED, now.decision(boot, PKG, app.getPackageName()));
        assertEquals(WAIT, new OpenOnStart.Boot(-1, "", now.elapsed + 100000).decision(boot, PKG, app.getPackageName()));
        assertEquals(LAUNCH, new OpenOnStart.Boot(42, "next", 1).decision(boot, PKG, app.getPackageName()));
    }

    private OpenOnStart.Decision decision(OpenOnStart.Boot reading) {
        return reading.decision(boot, PKG, app.getPackageName());
    }

    @Test public void rollbackAndDelayedCountAreOneBootEvenAcrossProcessRecreation() {
        new OpenOnStart.Boot(7, "", 90000, 1000000, 1).mark(boot).commit();
        OpenOnStart.Boot early = new OpenOnStart.Boot(7, "", 10000, 1200000, 2);
        assertEquals(LAUNCH, decision(early));
        early.mark(boot).commit();
        assertEquals(HANDLED, decision(new OpenOnStart.Boot(-1, "", 11000, 1200000, 2)));
        assertEquals(HANDLED, decision(new OpenOnStart.Boot(8, "", 13000, 1200000, 3)));
        assertEquals(8, boot.getInt(OpenOnStart.BOOT_KEY, -1));
        assertEquals(HANDLED, decision(new OpenOnStart.Boot(8, "", 30000, 1200000, 3)));
        assertEquals(LAUNCH, decision(new OpenOnStart.Boot(8, "", 9000, 1300000, 4)));
    }

    @Test public void unavailableBootSignalsAreRetriedWithoutConsumingTheLaunch() {
        assertEquals(WAIT, decision(new OpenOnStart.Boot(-1, "", 12000)));
        assertTrue(boot.getAll().isEmpty());
        assertEquals(LAUNCH, decision(new OpenOnStart.Boot(4, "", 13000)));
    }

    @Test public void laterHomeAfterShortPreviousBootDoesNotWaitForCounter() {
        new OpenOnStart.Boot(4, "", 10000, 1000000, 1).mark(boot).commit();
        OpenOnStart.Boot restarted = new OpenOnStart.Boot(4, "", 12000, 1020000, 2);
        assertEquals(LAUNCH, decision(restarted));
        restarted.mark(boot).commit();
        assertEquals(HANDLED, decision(new OpenOnStart.Boot(5, "", 14000, 1020000, 2)));
        assertEquals(HANDLED, decision(new OpenOnStart.Boot(5, "", 15000, 1020000, 3)));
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
