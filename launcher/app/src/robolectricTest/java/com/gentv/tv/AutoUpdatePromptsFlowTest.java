package com.gentv.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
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
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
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
    private static final long NEW_VERSION = (long) BuildConfig.VERSION_CODE + 1;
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
            assertMandatoryUpgrade(page);
        }
    }

    @Test public void disabledPromptsStaySilentWhenServerRevokesForcedUpdate() throws Exception {
        disablePrompts();
        TvCloud.rememberValidated(app, NEW_VERSION, UpdatePolicy.FORCE);
        try (ActivityController<CloudSettingsActivity> update =
                     Robolectric.buildActivity(CloudSettingsActivity.class, automaticIntent()).create()) {
            CloudSettingsActivity page = update.get();
            awaitUpdateResult(page);
            main.idle();
            assertTrue(page.isFinishing());
            assertFalse(TvCloud.required(app));
            assertTrue(TvCloud.updateAvailable(app));
        }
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
            if (ManifestService.level == UpdatePolicy.FORCE) assertMandatoryUpgrade(page);
        }
    }

    private void assertMandatoryUpgrade(CloudSettingsActivity page) {
        assertTrue(TvCloud.required(app));
        findLabel(page.getWindow().getDecorView(), R.string.cloud_upgrade_now);
        Button later = getField(page, "later");
        Button skip = getField(page, "skip");
        assertEquals(View.GONE, later.getVisibility());
        assertEquals(View.GONE, skip.getVisibility());
        page.onBackPressed();
        assertFalse(page.isFinishing());
    }

    /** Supplies an HTTP response so manifest parsing and validation run in both update paths. */
    @Implements(value = TvCloud.class, isInAndroidSdk = false)
    public static class ManifestService {
        private static final AtomicInteger requests = new AtomicInteger();
        private static volatile int level;
        private static volatile String certificate;

        @Implementation protected static boolean enabled() {
            return true;
        }

        @Implementation protected static HttpURLConnection open(String url) throws Exception {
            if (!(TvCloud.BASE + "update?platform=tv").equals(url)) throw new IOException("No response fixture");
            requests.incrementAndGet();
            byte[] body = new JSONObject()
                    .put("packageName", BuildConfig.APPLICATION_ID)
                    .put("versionCode", NEW_VERSION)
                    .put("versionName", VERSION_NAME)
                    .put("updatePrompt", UpdatePolicy.name(level))
                    .put("url", "https://github.com/Elaine-Lynn/GenTV/releases/download/v" + VERSION_NAME
                            + "/gentv-tv-" + VERSION_NAME + ".apk")
                    .put("sha256", "0000000000000000000000000000000000000000000000000000000000000000")
                    .put("signingCertificateSha256", certificate)
                    .put("releaseNotes", new JSONObject().put("en", NOTES))
                    .toString().getBytes(StandardCharsets.UTF_8);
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
