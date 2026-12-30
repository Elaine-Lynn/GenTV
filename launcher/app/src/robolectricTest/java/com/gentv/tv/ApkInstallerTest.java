package com.gentv.tv;

import android.app.Activity;
import android.app.Application;
import android.content.ComponentName;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.Looper;
import android.os.StrictMode;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowPackageManager;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
public class ApkInstallerTest {
    private static final ComponentName ZM = new ComponentName(
            "com.android.packageinstaller", "com.zm.packageinstaller.PkgInstallerAct");
    private static final ComponentName STAGING = new ComponentName(
            "com.android.packageinstaller", "com.zm.packageinstaller.InstallStaging");

    private static void register(Activity activity, ComponentName installer) throws Exception {
        ShadowPackageManager pm = shadowOf(activity.getPackageManager());
        pm.setCanRequestPackageInstalls(true);
        ActivityInfo info = pm.addActivityIfNotPresent(installer);
        info.exported = true;
        info.applicationInfo.flags |= ApplicationInfo.FLAG_SYSTEM;
        PackageInfo installed = pm.getInternalMutablePackageInfo(installer.getPackageName());
        installed.requestedPermissions = new String[]{"android.permission.INSTALL_PACKAGES"};
        installed.requestedPermissionsFlags = new int[]{PackageInfo.REQUESTED_PERMISSION_GRANTED};
        IntentFilter filter = new IntentFilter(Intent.ACTION_VIEW);
        filter.addAction(Intent.ACTION_INSTALL_PACKAGE);
        filter.addCategory(Intent.CATEGORY_DEFAULT);
        filter.addDataScheme(installer.equals(STAGING) ? "content" : "file");
        filter.addDataType(ApkInstaller.MIME);
        pm.addIntentFilterForActivity(installer, filter);
    }

    private static InstallHandoff foreground() {
        InstallHandoff handoff = new InstallHandoff();
        handoff.resume();
        return handoff;
    }

    private static File extension(Activity activity) throws Exception {
        // AndroidX caches roots by authority, while each Robolectric application gets a new directory.
        ReflectionHelpers.<java.util.Map<?, ?>>getStaticField(
                androidx.core.content.FileProvider.class, "sCache").clear();
        File apk = new File(activity.getCacheDir(), "gen-extensions-apk/extension.apk");
        assertTrue(apk.getParentFile().isDirectory() || apk.getParentFile().mkdirs());
        Files.write(apk.toPath(), new byte[]{1, 2, 3});
        return apk;
    }

    @Test public void zmBypassesSessionAndSharesVerifiedExtensionOnlyViaPrivateProvider() throws Exception {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            register(activity, ZM);
            register(activity, STAGING);
            File apk = extension(activity);
            assertEquals("content", ApkInstaller.address(activity, apk).getScheme());
            StrictMode.VmPolicy original = StrictMode.getVmPolicy();
            StrictMode.VmPolicy strict = new StrictMode.VmPolicy.Builder().detectFileUriExposure().penaltyDeath().build();
            StrictMode.setVmPolicy(strict);
            try {
                ApkInstaller.SessionAttempt attempt = ApkInstaller.install(activity, apk, Runnable::run, ApkInstaller.ACTION_RESULT,
                        () -> ApkInstaller.openScreenOnly(activity, apk, ApkInstaller.Source.VERIFIED,
                                Runnable::run, foreground().dispatcher(), () -> fail("No screen")),
                        () -> fail("No session expected"));
                attempt.pause();
                shadowOf(Looper.getMainLooper()).idle();
                assertNull(shadowOf(activity).getNextStartedActivity());
                attempt.resume();
                shadowOf(Looper.getMainLooper()).idle();
                Intent view = shadowOf(activity).getNextStartedActivity();
                assertNotNull(view);
                assertEquals(STAGING, view.getComponent());
                assertEquals(Intent.ACTION_VIEW, view.getAction());
                assertEquals(ApkInstaller.MIME, view.getType());
                assertEquals("content", view.getScheme());
                assertEquals(activity.getPackageName() + ".updates", view.getData().getAuthority());
                assertEquals(view.getData(), view.getClipData().getItemAt(0).getUri());
                assertTrue((view.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0);
                assertEquals(0, view.getFlags() & Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                assertFalse(new File(activity.getExternalFilesDir(null), "install").exists());
                assertTrue(activity.getPackageManager().getPackageInstaller().getAllSessions().isEmpty());
                assertSame(strict, StrictMode.getVmPolicy());
            } finally {
                StrictMode.setVmPolicy(original);
            }
        }
    }

    @Test public void fileOnlyZmRefusesVerifiedApkWithoutCreatingAnExternalCopy() throws Exception {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            register(activity, ZM);
            File apk = extension(activity);
            boolean[] failed = {false};
            ApkInstaller.openScreenOnly(activity, apk, ApkInstaller.Source.VERIFIED, Runnable::run,
                    foreground().dispatcher(), () -> failed[0] = true);
            shadowOf(Looper.getMainLooper()).idle();
            assertTrue(failed[0]);
            assertNull(shadowOf(activity).getNextStartedActivity());
            assertFalse(new File(activity.getExternalFilesDir(null), "install").exists());
            assertTrue(apk.exists());
        }
    }

    @Test public void receivedFileWaitsForForegroundAndCancelledCopyIsReaped() throws Exception {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            register(activity, ZM);
            InstallHandoff handoff = foreground();
            File privateFile = new File(activity.getFilesDir(), "received.apk");
            Files.write(privateFile.toPath(), new byte[]{1});
            ApkInstaller.openScreenOnly(activity, privateFile, ApkInstaller.Source.RECEIVED, Runnable::run,
                    handoff.dispatcher(), () -> fail("cancelled"));
            handoff.pause();
            shadowOf(Looper.getMainLooper()).idle();
            File copies = new File(activity.getExternalFilesDir(null), "install");
            assertEquals(1, copies.list().length);
            assertNull(shadowOf(activity).getNextStartedActivity());
            handoff.cancel();
            assertEquals(0, copies.list().length);
            File received = new File(activity.getExternalFilesDir(null), "received.apk");
            Files.write(received.toPath(), new byte[]{2});
            ApkInstaller.openScreenOnly(activity, received, ApkInstaller.Source.RECEIVED, Runnable::run,
                    handoff.dispatcher(), () -> fail("no installer"));
            shadowOf(Looper.getMainLooper()).idle();
            assertNull(shadowOf(activity).getNextStartedActivity());
            handoff.resume();
            Intent view = shadowOf(activity).getNextStartedActivity();
            assertEquals(ZM, view.getComponent());
            assertEquals("file", view.getScheme());
            assertEquals(received.getCanonicalPath(), view.getData().getPath());
            assertNull(shadowOf(activity).getNextStartedActivity());
        }
    }

    @Test public void maintenanceRemovesOnlyExpiredInstallerCopies() throws Exception {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            File copies = new File(activity.getExternalFilesDir(null), "install");
            assertTrue(copies.mkdirs());
            File old = File.createTempFile("zm-", ".apk", copies);
            File fresh = File.createTempFile("zm-", ".apk", copies);
            File other = File.createTempFile("user-", ".apk", copies);
            assertTrue(old.setLastModified(1000));
            assertTrue(other.setLastModified(1000));
            ApkInstaller.clearCopies(activity);
            assertFalse(old.exists());
            assertTrue(fresh.exists());
            assertTrue(other.exists());
        }
    }

    public static class RejectingActivity extends Activity {
        Intent rejected;
        @Override public void startActivity(Intent intent) {
            rejected = intent;
            throw new SecurityException("Installer unavailable");
        }
    }

    @Test public void rejectedContentViewCannotFallBackToAFileOrSession() throws Exception {
        try (ActivityController<RejectingActivity> controller = Robolectric.buildActivity(RejectingActivity.class).setup()) {
            RejectingActivity activity = controller.get();
            register(activity, ZM);
            register(activity, STAGING);
            boolean[] failed = {false};
            ApkInstaller.openScreen(activity, extension(activity), -1, Runnable::run, () -> failed[0] = true);
            shadowOf(Looper.getMainLooper()).idle();
            assertTrue(failed[0]);
            assertEquals("content", activity.rejected.getScheme());
            assertEquals(STAGING, activity.rejected.getComponent());
            assertFalse(new File(activity.getExternalFilesDir(null), "install").exists());
            assertTrue(activity.getPackageManager().getPackageInstaller().getAllSessions().isEmpty());
        }
    }

    @Test public void transferPageInvalidatesPreparedScreenOnReplacementAndWaitsForResume() throws Exception {
        try (ActivityController<FileTransferActivity> controller =
                     Robolectric.buildActivity(FileTransferActivity.class).setup()) {
            FileTransferActivity page = controller.get();
            register(page, ZM);
            PageWorker disk = ReflectionHelpers.getField(page, "disk");
            controller.pause();
            File latest = null;
            for (String name : new String[]{"old.apk", "new.apk"}) {
                latest = new File(page.getExternalFilesDir(null), name);
                Files.write(latest.toPath(), new byte[]{1, 2, 3});
                ReflectionHelpers.setField(page, "sessionApk", latest);
                ReflectionHelpers.callInstanceMethod(page, "installOnScreen");
                CountDownLatch done = new CountDownLatch(1);
                disk.execute(done::countDown);
                assertTrue(done.await(10, TimeUnit.SECONDS));
                shadowOf(Looper.getMainLooper()).idle();
                assertNull(shadowOf(page).getNextStartedActivity());
            }
            controller.resume();
            Intent only = shadowOf(page).getNextStartedActivity();
            assertEquals(latest.getCanonicalPath(), only.getData().getPath());
            assertNull(shadowOf(page).getNextStartedActivity());
            assertNull(ReflectionHelpers.getField(page, "sessionApk"));
        }
    }

    @Test public void zmRejectionRestoresPolicyAndNeverFallsBackToSession() throws Exception {
        try (ActivityController<RejectingActivity> controller = Robolectric.buildActivity(RejectingActivity.class).setup()) {
            RejectingActivity activity = controller.get();
            register(activity, ZM);
            File apk = new File(activity.getFilesDir(), "received.apk");
            Files.write(apk.toPath(), new byte[]{1});
            StrictMode.VmPolicy before = StrictMode.getVmPolicy();
            boolean[] failed = {false};
            ApkInstaller.openScreenOnly(activity, apk, ApkInstaller.Source.RECEIVED, Runnable::run,
                    foreground().dispatcher(), () -> failed[0] = true);
            shadowOf(Looper.getMainLooper()).idle();
            assertTrue(failed[0]);
            assertFalse(new File(activity.rejected.getData().getPath()).exists());
            assertTrue(apk.exists());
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
