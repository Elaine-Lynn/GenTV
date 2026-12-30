package com.gentv.tv;

import android.app.Activity;
import android.app.Application;
import android.content.ComponentName;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.os.Looper;
import android.os.StrictMode;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowPackageManager;

import java.io.File;
import java.nio.file.Files;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
public class ApkInstallerTest {
    private static final ComponentName ZM = new ComponentName(
            "com.android.packageinstaller", "com.zm.packageinstaller.PkgInstallerAct");

    private static void register(Activity activity, ComponentName installer) throws Exception {
        ShadowPackageManager pm = shadowOf(activity.getPackageManager());
        pm.setCanRequestPackageInstalls(true);
        ActivityInfo info = pm.addActivityIfNotPresent(installer);
        info.exported = true;
        info.applicationInfo.flags |= ApplicationInfo.FLAG_SYSTEM;
        IntentFilter filter = new IntentFilter(Intent.ACTION_VIEW);
        filter.addAction(Intent.ACTION_INSTALL_PACKAGE);
        filter.addCategory(Intent.CATEGORY_DEFAULT);
        filter.addDataScheme("file");
        filter.addDataType(ApkInstaller.MIME);
        pm.addIntentFilterForActivity(installer, filter);
    }

    @Test public void zmBypassesSessionAndStagesPrivateExtensionsForExplicitView() throws Exception {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            register(activity, ZM);
            File apk = new File(activity.getCacheDir(), "extension.apk");
            Files.write(apk.toPath(), new byte[]{1, 2, 3});
            StrictMode.VmPolicy original = StrictMode.getVmPolicy();
            StrictMode.VmPolicy strict = new StrictMode.VmPolicy.Builder().detectFileUriExposure().penaltyDeath().build();
            StrictMode.setVmPolicy(strict);
            try {
                ApkInstaller.SessionAttempt attempt = ApkInstaller.install(activity, apk, Runnable::run, ApkInstaller.ACTION_RESULT,
                        () -> ApkInstaller.openScreenOnly(activity, apk, Runnable::run, () -> fail("No screen")),
                        () -> fail("No session expected"));
                attempt.pause();
                shadowOf(Looper.getMainLooper()).idle();
                assertNull(shadowOf(activity).getNextStartedActivity());
                attempt.resume();
                shadowOf(Looper.getMainLooper()).idle();
                Intent view = shadowOf(activity).getNextStartedActivity();
                assertNotNull(view);
                assertEquals(ZM, view.getComponent());
                assertEquals(Intent.ACTION_VIEW, view.getAction());
                assertEquals(ApkInstaller.MIME, view.getType());
                assertEquals("file", view.getScheme());
                File staged = new File(view.getData().getPath());
                assertTrue(staged.getCanonicalPath().startsWith(activity.getExternalFilesDir(null).getCanonicalPath() + "/"));
                assertArrayEquals(Files.readAllBytes(apk.toPath()), Files.readAllBytes(staged.toPath()));
                assertTrue(activity.getPackageManager().getPackageInstaller().getAllSessions().isEmpty());
                assertSame(strict, StrictMode.getVmPolicy());
            } finally {
                StrictMode.setVmPolicy(original);
            }
        }
    }

    public static class RejectingActivity extends Activity {
        Intent rejected;
        @Override public void startActivity(Intent intent) {
            rejected = intent;
            throw new SecurityException("Installer unavailable");
        }
    }

    @Test public void zmRejectionRestoresPolicyAndNeverFallsBackToSession() throws Exception {
        try (ActivityController<RejectingActivity> controller = Robolectric.buildActivity(RejectingActivity.class).setup()) {
            RejectingActivity activity = controller.get();
            register(activity, ZM);
            File apk = new File(activity.getExternalFilesDir(null), "received.apk");
            Files.write(apk.toPath(), new byte[]{1});
            StrictMode.VmPolicy before = StrictMode.getVmPolicy();
            boolean[] failed = {false};
            ApkInstaller.openScreen(activity, apk, -1, Runnable::run, () -> failed[0] = true);
            shadowOf(Looper.getMainLooper()).idle();
            assertTrue(failed[0]);
            assertEquals(apk.getCanonicalPath(), activity.rejected.getData().getPath());
            assertSame(before, StrictMode.getVmPolicy());
            assertTrue(activity.getPackageManager().getPackageInstaller().getAllSessions().isEmpty());
        }
    }

    @Test @Config(sdk = {28, 34})
    public void regularInstallerStillUsesSession() throws Exception {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            register(activity, new ComponentName("com.android.packageinstaller", "com.android.packageinstaller.InstallStart"));
            File apk = new File(activity.getCacheDir(), "regular.apk");
            Files.write(apk.toPath(), new byte[]{1, 2, 3});
            ApkInstaller.SessionAttempt attempt = ApkInstaller.install(activity, apk, Runnable::run,
                    ApkInstaller.ACTION_RESULT, () -> fail("Unexpected screen"), () -> fail("Unexpected close"));
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(1, activity.getPackageManager().getPackageInstaller().getAllSessions().size());
            assertNull(shadowOf(activity).getNextStartedActivity());
            attempt.close();
        }
    }
}
