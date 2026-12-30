package com.gentv.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.getField;
import static org.robolectric.util.ReflectionHelpers.getStaticField;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.Signature;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowLooper;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = 34, qualifiers = "zh-rCN-w1280dp-h720dp-land-mdpi", application = Application.class,
        instrumentedPackages = "com.gentv.tv",
        shadows = {AutoUpdatePromptsFlowTest.ManifestService.class, AutoUpdatePromptsFlowTest.OfflineTransport.class})
public class AutoUpdatePromptsFlowTest {
    private static final String SWITCH = "auto_update_prompts";
    private static final long PENDING_VERSION = (long) BuildConfig.VERSION_CODE + 1;
    private static final long NEW_VERSION = PENDING_VERSION + 1;
    private static final byte[] APK = {1, 2, 3, 4};
    private static final String VERSION_NAME = "99.1.0";
    private static final String NOTES = "Release notes for the test update";

    private Application app;
    private SharedPreferences choices;
    private ShadowLooper main;

    @SuppressWarnings("deprecation")
    @Before public void setUp() throws Exception {
        app = RuntimeEnvironment.getApplication();
        choices = app.getSharedPreferences("launcher_settings", Context.MODE_PRIVATE);
        main = shadowOf(Looper.getMainLooper());
        // Robolectric starts near the epoch. Home's daily interval needs a realistic wall clock.
        assertTrue(SystemClock.setCurrentTimeMillis(1_700_000_000_000L));
        ManifestService.requests.set(0);
        ManifestService.level = UpdatePolicy.STANDARD;
        ManifestService.forceUpdate = false;
        ManifestService.minimum = 0;
        ManifestService.held = null;
        ManifestService.hash = UpdatePackage.sha256Hex(APK);
        assertTrue(TvCloud.enabled());

        // The app validates the response against its installed signer.
        PackageInfo installed = shadowOf(app.getPackageManager()).getInternalMutablePackageInfo(app.getPackageName());
        installed.signatures = new Signature[]{new Signature(new byte[]{1, 2, 3})};
        ManifestService.certificate = UpdatePackage.certificate(app);
    }

    @Test public void freshInstallShowsOnAndHomeOpensTheNewVersion() throws Exception {
        assertFalse(choices.contains(SWITCH));
        assertTrue(com.gentv.tv.Config.autoUpdatePrompts(choices));
        try (ActivityController<LauncherSettingsActivity> settings =
                     Robolectric.buildActivity(LauncherSettingsActivity.class).setup()) {
            assertSwitch(settings.get(), "开启");
        }
        assertFalse(choices.contains(SWITCH));
        assertStandardHomePrompt();
    }

    @Test public void switchingOffPersistsAcrossSettingsRecreation() {
        try (ActivityController<LauncherSettingsActivity> settings =
                     Robolectric.buildActivity(LauncherSettingsActivity.class).setup()) {
            assertSwitch(settings.get(), "开启");
            clickSwitch(settings.get());
            assertSwitch(settings.get(), "关闭");
            assertTrue(choices.contains(SWITCH));
            assertFalse(choices.getBoolean(SWITCH, true));
            settings.recreate();
            assertSwitch(settings.get(), "关闭");
            assertFalse(com.gentv.tv.Config.autoUpdatePrompts(choices));
        }
    }

    @Test public void disabledHomeStillDiscoversStandardReleasesWithoutPrompting() throws Exception {
        assertDisabledHomeDiscovery(UpdatePolicy.STANDARD);
    }

    @Test public void disabledHomeStillDiscoversPersistentReleasesWithoutPrompting() throws Exception {
        assertDisabledHomeDiscovery(UpdatePolicy.PERSISTENT);
    }

    @Test public void onlyMandatoryManifestsBypassThePromptSwitch() {
        assertTrue(TvCloud.mayPromptForLevel(app, UpdatePolicy.STANDARD));
        disablePrompts();
        assertFalse(TvCloud.mayPromptForLevel(app, UpdatePolicy.STANDARD));
        assertFalse(TvCloud.mayPromptForLevel(app, UpdatePolicy.PERSISTENT));
        assertTrue(TvCloud.mayPromptForLevel(app, UpdatePolicy.FORCE));
    }

    @Test public void disabledHomeDoesNotPromptForCachedPersistentReleaseAtBoot() throws Exception {
        disablePrompts();
        TvCloud.rememberValidated(app, NEW_VERSION, UpdatePolicy.PERSISTENT);
        try (ActivityController<MainActivity> home = Robolectric.buildActivity(MainActivity.class).setup()) {
            home.windowFocusChanged(true);
            finishHomeCheck();
            assertEquals(0, ManifestService.requests.get());
            assertNull(shadowOf(home.get()).getNextStartedActivity());
        }
    }

    @Test public void disabledHomeStillOpensForcedUpdateWhenFocusArrives() throws Exception {
        disablePrompts();
        TvCloud.skip(app, NEW_VERSION);
        ManifestService.level = UpdatePolicy.FORCE;
        try (ActivityController<MainActivity> home = Robolectric.buildActivity(MainActivity.class).setup()) {
            waitForUnfocusedHomePrompt(home);
            assertTrue(TvCloud.required(app));
            home.windowFocusChanged(true);
            main.idleFor(500, TimeUnit.MILLISECONDS);
            assertUpgrade(takeUpdateIntent(home.get(), true), false);
        }
    }

    @Test public void disabledHomeStillOpensCachedForcedUpdate() throws Exception {
        disablePrompts();
        TvCloud.rememberValidated(app, NEW_VERSION, UpdatePolicy.FORCE);
        ManifestService.level = UpdatePolicy.FORCE;
        assertTrue(TvCloud.required(app));
        try (ActivityController<MainActivity> home = Robolectric.buildActivity(MainActivity.class).setup()) {
            home.windowFocusChanged(true);
            finishHomeCheck();
            assertEquals(0, ManifestService.requests.get());
            assertUpgrade(takeUpdateIntent(home.get(), true), false);
        }
    }

    @Test public void forceUpdateOverridesBadgeWithPromptsDisabled() throws Exception {
        ManifestService.level = UpdatePolicy.BADGE;
        ManifestService.forceUpdate = true;
        assertMandatoryHomePrompt();
    }

    @Test public void minimumVersionOverridesStandardWithPromptsDisabled() throws Exception {
        ManifestService.minimum = NEW_VERSION;
        assertMandatoryHomePrompt();
    }

    private void assertMandatoryHomePrompt() throws Exception {
        disablePrompts();
        try (ActivityController<MainActivity> home = Robolectric.buildActivity(MainActivity.class).setup()) {
            home.windowFocusChanged(true);
            finishHomeCheck();
            main.idleFor(500, TimeUnit.MILLISECONDS);
            assertTrue(TvCloud.required(app));
            assertUpgrade(takeUpdateIntent(home.get(), true), false);
            assertEquals(2, ManifestService.requests.get());
        }
    }

    @Test public void mandatoryUpdateOpensOnceWhenFocusReturnsAfterLongDelay() throws Exception {
        disablePrompts();
        ManifestService.level = UpdatePolicy.FORCE;
        try (ActivityController<MainActivity> home = Robolectric.buildActivity(MainActivity.class).setup()) {
            waitForUnfocusedHomePrompt(home);
            main.idleFor(7, TimeUnit.SECONDS);
            assertNull(shadowOf(home.get()).getNextStartedActivity());
            home.windowFocusChanged(true);
            main.idle();
            Intent prompt = takeUpdateIntent(home.get(), true);
            home.windowFocusChanged(false).windowFocusChanged(true);
            main.idleFor(1, TimeUnit.SECONDS);
            assertNull(shadowOf(home.get()).getNextStartedActivity());
            assertEquals(1, ManifestService.requests.get());
            assertUpgrade(prompt, false);
        }
    }

    @Test public void focusedReplacementHomeReceivesItsPredecessorsLateMandatoryResult() throws Exception {
        disablePrompts();
        ManifestService.level = UpdatePolicy.FORCE;
        try (HeldResponse first = new HeldResponse();
             ActivityController<MainActivity> home = Robolectric.buildActivity(MainActivity.class).setup()) {
            first.awaitRequest();
            MainActivity original = home.get();
            home.recreate().windowFocusChanged(true);
            assertTrue(original.isDestroyed());
            assertTrue(home.get().hasWindowFocus());
            assertNull(shadowOf(home.get()).getNextStartedActivity());
            first.release();
            finishHomeCheck();
            assertTrue(TvCloud.required(app));
            assertEquals(1, ManifestService.requests.get());
            assertUpgrade(takeUpdateIntent(home.get(), true), false);
        }
    }

    @Test public void lateHomeResultCannotClearANewerForegroundRequirement() throws Exception {
        try (HeldResponse first = new HeldResponse();
             ActivityController<MainActivity> home = Robolectric.buildActivity(MainActivity.class).setup()) {
            first.awaitRequest();
            home.windowFocusChanged(true);
            ManifestService.level = UpdatePolicy.FORCE;
            try (ActivityController<CloudSettingsActivity> update =
                         Robolectric.buildActivity(CloudSettingsActivity.class).create()) {
                awaitUpdateResult(update.get());
                main.idle();
                update.start().resume().visible();
                assertTrue(TvCloud.required(app));
                first.release();
                finishHomeCheck();
                assertEquals(2, ManifestService.requests.get());
                assertEquals(UpdatePolicy.FORCE, TvCloud.prefs(app).getInt("promptLevel", -1));
                assertNull(shadowOf(home.get()).getNextStartedActivity());
                assertMandatoryAction(update.get(), R.string.cloud_upgrade_now);
            }
        }
    }

    @Test public void lateForegroundResultCannotClearANewerHomeRequirement() throws Exception {
        try (HeldResponse first = new HeldResponse();
             ActivityController<CloudSettingsActivity> update =
                     Robolectric.buildActivity(CloudSettingsActivity.class).create()) {
            first.awaitRequest();
            ManifestService.level = UpdatePolicy.FORCE;
            try (ActivityController<MainActivity> home = Robolectric.buildActivity(MainActivity.class).setup()) {
                waitForUnfocusedHomePrompt(home);
                assertTrue(TvCloud.required(app));
                first.release();
                awaitUpdateResult(update.get());
                main.idle();
                assertEquals(2, ManifestService.requests.get());
                assertTrue(TvCloud.required(app));
                assertEquals(UpdatePolicy.FORCE, TvCloud.prefs(app).getInt("promptLevel", -1));
                home.windowFocusChanged(true);
                main.idleFor(500, TimeUnit.MILLISECONDS);
                assertUpgrade(takeUpdateIntent(home.get(), true), false);
            }
        }
    }

    @Test public void disablingWhileHomeWaitsForFocusDropsTheScheduledPrompt() throws Exception {
        try (ActivityController<MainActivity> home = Robolectric.buildActivity(MainActivity.class).setup()) {
            waitForUnfocusedHomePrompt(home);
            disablePrompts();
            home.windowFocusChanged(true);
            main.idleFor(500, TimeUnit.MILLISECONDS);
            assertFalse(getStaticField(TvCloud.class, "promptPending"));
            assertNull(shadowOf(home.get()).getNextStartedActivity());
        }
    }

    @Test public void disabledHomeDoesNotReplayADeferredPromptOnResume() throws Exception {
        try (ActivityController<MainActivity> home = Robolectric.buildActivity(MainActivity.class).setup()) {
            waitForUnfocusedHomePrompt(home);
            main.idleFor(6, TimeUnit.SECONDS);
            assertTrue(getStaticField(TvCloud.class, "promptPending"));
            home.pause();
            disablePrompts();
            home.resume().windowFocusChanged(true);
            finishHomeCheck();
            assertFalse(getStaticField(TvCloud.class, "promptPending"));
            assertNull(shadowOf(home.get()).getNextStartedActivity());
        }
    }

    @Test public void disabledAutomaticUpdatePageFinishesBeforeStartingACheck() {
        disablePrompts();
        try (ActivityController<CloudSettingsActivity> update =
                     Robolectric.buildActivity(CloudSettingsActivity.class, automaticIntent()).create()) {
            assertTrue(update.get().isFinishing());
            assertNull(getField(update.get(), "sheet"));
            assertNull(getField(update.get(), "updateCheck"));
            assertEquals(0, ManifestService.requests.get());
        }
    }

    @Test public void disablingAfterAutomaticResultIsQueuedDropsTheResult() throws Exception {
        try (ActivityController<CloudSettingsActivity> update =
                     Robolectric.buildActivity(CloudSettingsActivity.class, automaticIntent()).create()) {
            CloudSettingsActivity page = update.get();
            awaitUpdateResult(page);
            assertEquals(1, ManifestService.requests.get());
            disablePrompts();
            main.idle();
            assertTrue(page.isFinishing());
            assertNull(getField(page, "updateCheck"));
            View versionPath = getField(page, "versionPath");
            assertEquals(View.GONE, versionPath.getVisibility());
            assertFalse(TvCloud.updateAvailable(app));
        }
    }

    @Test public void disablingAfterForcedResultIsQueuedStillShowsRequiredUpdate() throws Exception {
        ManifestService.level = UpdatePolicy.FORCE;
        try (ActivityController<CloudSettingsActivity> update =
                     Robolectric.buildActivity(CloudSettingsActivity.class, automaticIntent()).create()) {
            CloudSettingsActivity page = update.get();
            awaitUpdateResult(page);
            disablePrompts();
            main.idle();
            update.start().resume().visible();
            assertMandatoryAction(page, R.string.cloud_upgrade_now);
        }
    }

    @Test public void disabledPromptsStaySilentWhenServerRevokesForcedUpdate() throws Exception {
        disablePrompts();
        TvCloud.rememberValidated(app, NEW_VERSION, UpdatePolicy.FORCE);
        assertSilentRevocation();
    }

    @Test public void revokedForceHonorsThePreviouslySkippedStandardVersion() throws Exception {
        TvCloud.skip(app, NEW_VERSION);
        TvCloud.rememberValidated(app, NEW_VERSION, UpdatePolicy.FORCE);
        assertSilentRevocation();
        assertEquals(NEW_VERSION, TvCloud.prefs(app).getLong("skippedVersion", 0));
    }

    @Test public void revokedForceReturnsToBadgeOnlyEvenWithPromptsEnabled() throws Exception {
        TvCloud.rememberValidated(app, NEW_VERSION, UpdatePolicy.FORCE);
        ManifestService.level = UpdatePolicy.BADGE;
        assertSilentRevocation();
    }

    @Test public void pendingApkDoesNotBypassMandatoryRevocationCheck() throws Exception {
        disablePrompts();
        cacheMandatoryApk(NEW_VERSION, APK);
        assertSilentRevocation();
    }

    private void assertSilentRevocation() throws Exception {
        assertTrue(TvCloud.required(app));
        try (ActivityController<CloudSettingsActivity> update =
                     Robolectric.buildActivity(CloudSettingsActivity.class, automaticIntent()).create()) {
            CloudSettingsActivity page = update.get();
            awaitUpdateResult(page);
            main.idle();
            assertEquals(1, ManifestService.requests.get());
            assertTrue(page.isFinishing());
            assertFalse(TvCloud.required(app));
            assertTrue(TvCloud.updateAvailable(app));
            assertEquals(ManifestService.level, TvCloud.prefs(app).getInt("promptLevel", -1));
        }
    }

    @Test public void newerMandatoryTargetInvalidatesAnOlderPendingApk() throws Exception {
        cacheMandatoryApk(PENDING_VERSION, APK);
        assertPendingApkReplaced();
    }

    @Test public void upgradeDownloadsTheNewMandatoryTargetAndRejectsTheOldInstallHandoff() throws Exception {
        cacheMandatoryApk(PENDING_VERSION, APK);
        UpdatePackage old = UpdatePackage.pending(app);
        File oldFile = old.verifiedFile(app);
        ManifestService.level = UpdatePolicy.FORCE;
        registerArchive(new File(oldFile.getParentFile(), "gentv.apk.part"), NEW_VERSION);
        File newFile = UpdatePackage.cachedFile(oldFile.getParentFile(), NEW_VERSION, ManifestService.hash);
        registerArchive(newFile, NEW_VERSION);
        try (ActivityController<CloudSettingsActivity> update =
                     Robolectric.buildActivity(CloudSettingsActivity.class, automaticIntent()).create()) {
            CloudSettingsActivity page = update.get();
            awaitUpdateResult(page);
            main.idle();
            Button primary = getField(page, "primary");
            assertEquals(page.getString(R.string.cloud_upgrade_now), primary.getText().toString());
            assertTrue(primary.performClick());
            ExecutorService work = getStaticField(CloudSettingsActivity.class, "WORK");
            work.submit(() -> { }).get(5, TimeUnit.SECONDS);
            main.idle();
            assertEquals(NEW_VERSION, UpdatePackage.pending(app).version);
            assertEquals(newFile, UpdatePackage.verified(app));
            TvCloud.discardPending(app, old);
            assertEquals(NEW_VERSION, UpdatePackage.pending(app).version);

            // The verified download is waiting for resume. A newer requirement arrives before handoff.
            TvCloud.rememberValidated(app, NEW_VERSION + 1, UpdatePolicy.FORCE, ManifestService.hash);
            update.start().resume();
            assertNotNull(getField(page, "updateCheck"));
            assertNull(shadowOf(page).getNextStartedActivity());
        }
    }

    @Test public void changedChecksumInvalidatesAPendingApkOfTheSameVersion() throws Exception {
        cacheMandatoryApk(NEW_VERSION, new byte[]{5, 6, 7});
        assertPendingApkReplaced();
    }

    private void assertPendingApkReplaced() throws Exception {
        disablePrompts();
        UpdatePackage obsolete = UpdatePackage.pending(app);
        ManifestService.level = UpdatePolicy.FORCE;
        assertUpgrade(automaticIntent(), false);
        assertEquals(NEW_VERSION, TvCloud.prefs(app).getLong("requiredVersion", 0));
        assertFalse("A late download must not republish the old APK", TvCloud.savePending(app, obsolete));
        assertFalse(TvCloud.prefs(app).contains("pendingVersion"));
        assertFalse(TvCloud.prefs(app).contains("pendingHash"));
        // Simulate an old writer restoring stale metadata. The installer still has to reject that APK.
        TvCloud.prefs(app).edit().putLong("pendingVersion", obsolete.version).putString("pendingHash", obsolete.hash).apply();
        assertThrows(IOException.class, () -> UpdatePackage.verified(app));
    }

    @Test public void matchingMandatoryApkOffersInstallOnlyAfterRevalidation() throws Exception {
        disablePrompts();
        cacheMandatoryApk(NEW_VERSION, APK);
        ManifestService.level = UpdatePolicy.FORCE;
        try (ActivityController<CloudSettingsActivity> update =
                     Robolectric.buildActivity(CloudSettingsActivity.class, automaticIntent()).create()) {
            CloudSettingsActivity page = update.get();
            awaitUpdateResult(page);
            main.idle();
            update.start().resume().visible();
            assertEquals(1, ManifestService.requests.get());
            assertEquals(NEW_VERSION, TvCloud.prefs(app).getLong("pendingVersion", 0));
            assertEquals(ManifestService.hash, TvCloud.prefs(app).getString("pendingHash", ""));
            assertMandatoryAction(page, R.string.update_install_now);
        }
    }

    private void cacheMandatoryApk(long version, byte[] content) throws Exception {
        String hash = UpdatePackage.sha256Hex(content);
        File directory = new File(app.getCacheDir(), "updates");
        Files.createDirectories(directory.toPath());
        File apk = UpdatePackage.cachedFile(directory, version, hash);
        Files.write(apk.toPath(), content);
        registerArchive(apk, version);
        TvCloud.rememberValidated(app, version, UpdatePolicy.FORCE);
        TvCloud.prefs(app).edit().putLong("pendingVersion", version).putString("pendingHash", hash).apply();
    }

    @SuppressWarnings("deprecation")
    private void registerArchive(File apk, long version) {
        PackageInfo archive = new PackageInfo();
        archive.packageName = app.getPackageName();
        archive.versionCode = (int) version;
        archive.signatures = shadowOf(app.getPackageManager()).getInternalMutablePackageInfo(app.getPackageName()).signatures;
        shadowOf(app.getPackageManager()).setPackageArchiveInfo(apk.getPath(), archive);
    }

    @Test public void disabledPromptsStillAllowSoftwareUpdateFromControlCenter() throws Exception {
        disablePrompts();
        try (ActivityController<QuickSettingsActivity> control =
                     Robolectric.buildActivity(QuickSettingsActivity.class).setup()) {
            QuickSettingsActivity center = control.get();
            View entry = (View) findLabel(center.getWindow().getDecorView(), R.string.cloud_settings).getParent();
            assertTrue(entry.performClick());
            assertUpgrade(takeUpdateIntent(center, false), false);
        }
    }

    @Test public void disabledPromptsStillAllowCheckForUpdatesFromAbout() throws Exception {
        disablePrompts();
        try (ActivityController<QuickSettingsActivity> control =
                     Robolectric.buildActivity(QuickSettingsActivity.class).setup()) {
            QuickSettingsActivity center = control.get();
            View entry = (View) findLabel(center.getWindow().getDecorView(), R.string.quick_about).getParent();
            assertTrue(entry.performClick());
            DialogSlot<?> slot = getField(center, "infoDialog");
            Dialog about = getField(slot, "current");
            assertTrue(about.isShowing());
            assertTrue(findLabel(about.getWindow().getDecorView(), R.string.about_check_updates).performClick());
            assertFalse(about.isShowing());
            assertUpgrade(takeUpdateIntent(center, false), false);
        }
    }

    @Test public void switchingBackOnRestoresStandardPrompts() throws Exception {
        disablePrompts();
        enablePromptsInSettings();
        assertStandardHomePrompt();
    }

    @Test public void switchingBackOnKeepsCachedForcedUpdatesMandatory() throws Exception {
        disablePrompts();
        TvCloud.rememberValidated(app, NEW_VERSION, UpdatePolicy.FORCE);
        ManifestService.level = UpdatePolicy.FORCE;
        enablePromptsInSettings();
        try (ActivityController<MainActivity> home = Robolectric.buildActivity(MainActivity.class).setup()) {
            assertEquals(0, ManifestService.requests.get());
            assertUpgrade(takeUpdateIntent(home.get(), true), false);
        }
    }

    private void assertStandardHomePrompt() throws Exception {
        try (ActivityController<MainActivity> home = Robolectric.buildActivity(MainActivity.class).setup()) {
            home.windowFocusChanged(true);
            finishHomeCheck();
            assertFalse(TvCloud.required(app));
            assertEquals(NEW_VERSION, TvCloud.prefs(app).getLong("availableVersion", 0));
            // The prompt can defer once if its first focus check runs before Home settles.
            main.idleFor(500, TimeUnit.MILLISECONDS);
            assertUpgrade(takeUpdateIntent(home.get(), true), true);
        }
    }

    private void assertDisabledHomeDiscovery(int level) throws Exception {
        disablePrompts();
        ManifestService.level = level;
        try (ActivityController<MainActivity> home = Robolectric.buildActivity(MainActivity.class).setup()) {
            home.windowFocusChanged(true);
            finishHomeCheck();
            assertEquals(1, ManifestService.requests.get());
            assertEquals(NEW_VERSION, TvCloud.prefs(app).getLong("availableVersion", 0));
            assertEquals(level, TvCloud.prefs(app).getInt("promptLevel", -1));
            assertFalse(getStaticField(TvCloud.class, "promptPending"));
            assertNull(shadowOf(home.get()).getNextStartedActivity());
        }
    }

    private void waitForUnfocusedHomePrompt(ActivityController<MainActivity> home) throws Exception {
        home.windowFocusChanged(false);
        finishHomeCheck();
        assertTrue(getStaticField(TvCloud.class, "promptPending"));
        assertNull(shadowOf(home.get()).getNextStartedActivity());
    }

    private void finishHomeCheck() throws Exception {
        TvCloud.IO.submit(() -> { }).get(5, TimeUnit.SECONDS);
        main.idle();
    }

    private void disablePrompts() {
        choices.edit().putBoolean(SWITCH, false).apply();
    }

    private void enablePromptsInSettings() {
        try (ActivityController<LauncherSettingsActivity> settings =
                     Robolectric.buildActivity(LauncherSettingsActivity.class).setup()) {
            assertSwitch(settings.get(), "关闭");
            clickSwitch(settings.get());
            assertSwitch(settings.get(), "开启");
            assertTrue(choices.getBoolean(SWITCH, false));
        }
    }

    private static void assertSwitch(LauncherSettingsActivity settings, String value) {
        findLabel(settings.findViewById(R.id.updatePromptsChoice), value);
    }

    private static void clickSwitch(LauncherSettingsActivity settings) {
        assertTrue(settings.findViewById(R.id.updatePromptsChoice).performClick());
    }

    private static TextView findLabel(View root, int resource) {
        return findLabel(root, root.getResources().getString(resource));
    }

    private static TextView findLabel(View root, String label) {
        ArrayList<View> matches = new ArrayList<>();
        root.findViewsWithText(matches, label, View.FIND_VIEWS_WITH_TEXT);
        for (View match : matches) {
            if (match instanceof TextView && label.contentEquals(((TextView) match).getText()) && match.isShown()) {
                return (TextView) match;
            }
        }
        throw new AssertionError("Missing visible label: " + label);
    }

    private Intent automaticIntent() {
        return new Intent(app, CloudSettingsActivity.class).putExtra(CloudSettingsActivity.EXTRA_AUTOMATIC_CHECK, true);
    }

    private static Intent takeUpdateIntent(Activity source, boolean automatic) {
        Intent intent = shadowOf(source).getNextStartedActivity();
        assertNotNull(intent);
        assertEquals(new ComponentName(source, CloudSettingsActivity.class), intent.getComponent());
        assertEquals(automatic, intent.getBooleanExtra(CloudSettingsActivity.EXTRA_AUTOMATIC_CHECK, false));
        assertNull(shadowOf(source).getNextStartedActivity());
        return intent;
    }

    private static void awaitUpdateResult(CloudSettingsActivity page) throws Exception {
        assertFalse(page.isFinishing());
        assertNotNull(getField(page, "checking"));
        UpdateCheck request = getField(page, "updateCheck");
        assertNotNull(request);
        Future<?> task = getField(request, "task");
        task.get(5, TimeUnit.SECONDS);
    }

    private void assertUpgrade(Intent intent, boolean skippable) throws Exception {
        int previousRequests = ManifestService.requests.get();
        try (ActivityController<CloudSettingsActivity> update =
                     Robolectric.buildActivity(CloudSettingsActivity.class, intent).create()) {
            CloudSettingsActivity page = update.get();
            awaitUpdateResult(page);
            main.idle();
            update.start().resume().visible();
            assertEquals(previousRequests + 1, ManifestService.requests.get());
            assertFalse(page.isFinishing());
            assertNull(getField(page, "checking"));
            assertEquals(NEW_VERSION, TvCloud.prefs(app).getLong("availableVersion", 0));
            findLabel(page.getWindow().getDecorView(), R.string.cloud_upgrade_now);
            findLabel(page.getWindow().getDecorView(), BuildConfig.VERSION_NAME + " → " + VERSION_NAME);
            findLabel(page.getWindow().getDecorView(), NOTES);
            TextView headline = getField(page, "headline");
            assertEquals(page.getString(R.string.update_available_title, "\n" + VERSION_NAME), headline.getText().toString());
            Button skip = getField(page, "skip");
            assertEquals(skippable ? View.VISIBLE : View.GONE, skip.getVisibility());
            if (ManifestService.level == UpdatePolicy.FORCE || ManifestService.forceUpdate
                    || ManifestService.minimum > BuildConfig.VERSION_CODE) {
                assertMandatoryAction(page, R.string.cloud_upgrade_now);
            }
        }
    }

    private void assertMandatoryAction(CloudSettingsActivity page, int action) {
        assertTrue(TvCloud.required(app));
        findLabel(page.getWindow().getDecorView(), action);
        Button later = getField(page, "later");
        Button skip = getField(page, "skip");
        assertEquals(View.GONE, later.getVisibility());
        assertEquals(View.GONE, skip.getVisibility());
        page.onBackPressed();
        assertFalse(page.isFinishing());
    }

    /** Hold only the first response after its bytes are fixed. Other checks can finish in the meantime. */
    private static final class HeldResponse implements AutoCloseable {
        private final CountDownLatch requested = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);

        HeldResponse() { ManifestService.held = this; }
        void awaitRequest() throws InterruptedException {
            assertTrue("First manifest was not requested", requested.await(5, TimeUnit.SECONDS));
        }
        void waitForRelease() throws InterruptedException, IOException {
            requested.countDown();
            if (!released.await(15, TimeUnit.SECONDS)) throw new IOException("Test response timed out");
        }
        void release() { released.countDown(); }
        @Override public void close() { release(); }
    }

    /** Supplies an HTTP response so manifest parsing and validation run in both update paths. */
    @Implements(value = TvCloud.class, isInAndroidSdk = false)
    public static class ManifestService {
        private static final AtomicInteger requests = new AtomicInteger();
        private static volatile int level;
        private static volatile boolean forceUpdate;
        private static volatile long minimum;
        private static volatile String hash;
        private static volatile HeldResponse held;
        private static volatile String certificate;

        @Implementation protected static boolean enabled() {
            return true;
        }

        @Implementation protected static HttpURLConnection open(String url) throws Exception {
            if (!(TvCloud.BASE + "update?platform=tv").equals(url)) throw new IOException("No response fixture");
            int number = requests.incrementAndGet();
            byte[] body = new JSONObject()
                    .put("packageName", BuildConfig.APPLICATION_ID)
                    .put("versionCode", NEW_VERSION)
                    .put("versionName", VERSION_NAME)
                    .put("updatePrompt", UpdatePolicy.name(level))
                    .put("forceUpdate", forceUpdate)
                    .put("minSupportedVersionCode", minimum)
                    .put("url", "https://github.com/Elaine-Lynn/GenTV/releases/download/v" + VERSION_NAME
                            + "/gentv-tv-" + VERSION_NAME + ".apk")
                    .put("sha256", hash)
                    .put("signingCertificateSha256", certificate)
                    .put("releaseNotes", new JSONObject().put("en", NOTES))
                    .toString().getBytes(StandardCharsets.UTF_8);
            if (number == 1 && held != null) held.waitForRelease();
            return response(body);
        }

        @Implementation protected static HttpURLConnection openUpdate(String route) throws IOException {
            if (!route.endsWith("/gentv-tv-" + VERSION_NAME + ".apk")) throw new IOException("Unexpected download");
            return response(APK);
        }

        private static HttpURLConnection response(byte[] body) throws IOException {
            return new HttpURLConnection(new URL("https://updates.example.invalid/update?platform=tv")) {
                @Override public int getResponseCode() { return HTTP_OK; }
                @Override public InputStream getInputStream() { return new ByteArrayInputStream(body); }
                @Override public void connect() { }
                @Override public void disconnect() { }
                @Override public boolean usingProxy() { return false; }
            };
        }
    }

    @Implements(value = TvHttp.class, isInAndroidSdk = false)
    public static class OfflineTransport {
        @Implementation protected static HttpURLConnection open(URL url) throws IOException {
            throw new IOException("No response fixture");
        }
    }
}
