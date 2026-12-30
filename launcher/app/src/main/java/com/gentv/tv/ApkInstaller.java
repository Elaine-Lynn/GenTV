package com.gentv.tv;

import android.annotation.TargetApi;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ComponentName;
import android.content.pm.ResolveInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StrictMode;
import android.provider.Settings;
import android.util.Log;
import android.widget.Toast;
import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * The launcher's one way to hand an APK to Android. Updates, files from a phone, share codes and Gen extensions all
 * install through here, and every install tries the routes below in turn, because TV vendors break different ones:
 *
 * <ol>
 * <li>A PackageInstaller session (Android 5.0+). It skips the vendor's file-based install screen, some of which crash
 *     in their own recommendation feeds. Its result arrives as a broadcast: {@link #retryOnScreen(int)} says when a
 *     failed session should go on to the screen. Without the permission to install apps the session is skipped: its
 *     confirmation only says that GenTV is blocked.</li>
 * <li>A verified system installer, using {@code ACTION_VIEW} first for vendor compatibility, then
 *     {@code ACTION_INSTALL_PACKAGE}. An arbitrary system APK viewer is not an installer.</li>
 * <li>For the screen, the APK's address: a FileProvider {@code content://} URI on 7.0+, {@code file://} below 7.0,
 *     whose installers cannot open {@code content://}. If the address cannot be used (the provider does not cover
 *     the file, or a private file cannot be opened for the installer to read), the APK is copied somewhere it can
 *     be, and the copy is offered instead.</li>
 * </ol>
 *
 * Pages that follow the screen's result ({@link #openScreen}) fall back to a session when no screen opens; pages
 * that follow a session ({@link #install}) fall back to the screen.
 */
final class ApkInstaller {
    static final String ACTION_RESULT = "com.gentv.tv.action.APK_SESSION_RESULT";
    static final String MIME = "application/vnd.android.package-archive";
    private static final String ACTION_FALLBACK_RESULT = "com.gentv.tv.action.APK_FALLBACK_RESULT";
    private static final String TAG = "GenTVInstall";
    private static final String COPY_DIRECTORY = "install";
    private static final String COPY_NAME = "install.apk";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private ApkInstaller() { }

    /** Android 8.0+ asks the user once to let GenTV install apps. */
    static boolean needsPermission(Context context) {
        if (Build.VERSION.SDK_INT < 26) return false;
        try { return !context.getPackageManager().canRequestPackageInstalls(); }
        catch (SecurityException denied) {
            // Some vendor app-ops implementations throw instead of returning false, even with the manifest grant.
            Log.w(TAG, "Cannot query install permission", denied);
            return true;
        }
    }

    /**
     * Asks for the permission to install apps when it is missing: true once the system page is open, and the caller
     * waits for the user to come back. False means go on and install, also when the TV has no such page: firmware
     * without it (Dangbei, for one) decides in its own install screen, by the TV-wide unknown sources switch.
     * {@code source} names the asking page in the event that counts such TVs.
     */
    static boolean askPermission(Activity activity, String source) {
        if (!needsPermission(activity)) return false;
        try {
            activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + activity.getPackageName())));
            return true;
        } catch (RuntimeException unavailable) {
            Log.w(TAG, "No install permission page, installing without it: " + unavailable);
            ProductEvents.send(activity, "install_page_missing", "source", source, "model", ProductEvents.model());
            return false;
        }
    }

    static boolean sessionsSupported() {
        return Build.VERSION.SDK_INT >= 21;
    }

    /**
     * Session first, then the install screen. Call on the main thread; copying runs on {@code worker}. The session
     * reports to {@code resultAction}. The page forwards results and lifecycle changes to the returned attempt;
     * {@code screenFallback} runs on the main thread if a session cannot hand off to the installer UI.
     */
    static SessionAttempt install(Activity activity, File apk, Executor worker, String resultAction,
                                  Runnable screenFallback, Runnable screenClosed) {
        SessionAttempt attempt = new SessionAttempt(activity, worker, screenFallback, screenClosed);
        Context app = activity.getApplicationContext();
        worker.execute(() -> {
            if (sessionsSupported() && !needsPermission(app) && zmInstaller(app, apk) == null) {
                try {
                    commitSession(app, apk, resultAction, id -> MAIN.post(() -> attempt.committed(id)));
                    return;
                } catch (Exception | OutOfMemoryError unavailable) {
                    Log.w(TAG, "Session unavailable, opening the install screen: " + unavailable);
                }
            }
            MAIN.post(attempt::screenRequired);
        });
        return attempt;
    }

    /** A commit returning successfully is not proof that the vendor installer ever opened. */
    static final class SessionAttempt {
        private static final long HANDOFF_TIMEOUT_MS = 15_000;
        private final Activity activity;
        private final Executor worker;
        private final Runnable screenFallback, screenClosed;
        private final Runnable returned = this::returnedWithoutResult;
        private final InstallSessionState state = new InstallSessionState();
        private boolean closed, needsScreen;
        private final Runnable deadline = this::fallback;

        SessionAttempt(Activity activity, Executor worker, Runnable screenFallback, Runnable screenClosed) {
            this.activity = activity;
            this.worker = worker;
            this.screenFallback = screenFallback;
            this.screenClosed = screenClosed;
        }
        void committed(int id) {
            boolean ended = state.ended();
            state.committed(id);
            if (ended) abandon(id);
            else arm();
        }
        boolean result(Intent intent) {
            int id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1);
            boolean pending = intent.getIntExtra(PackageInstaller.EXTRA_STATUS,
                    PackageInstaller.STATUS_FAILURE) == PackageInstaller.STATUS_PENDING_USER_ACTION;
            if (!state.result(id, pending)) return false;
            MAIN.removeCallbacks(deadline);
            MAIN.removeCallbacks(returned);
            if (pending) arm();
            return true;
        }
        void pause() {
            state.pause();
            MAIN.removeCallbacks(deadline);
            MAIN.removeCallbacks(returned);
        }
        void resume() {
            if (closed) return;
            if (state.returnedFromConfirmation()) {
                // A vendor can close confirmation without its final broadcast. Allow a queued result to arrive,
                // then clear the waiting UI; do not reopen an installer the user may have cancelled.
                MAIN.removeCallbacks(returned);
                MAIN.postDelayed(returned, 600);
            } else {
                state.resume();
                if (needsScreen) fallback();
                else arm();
            }
        }
        private void returnedWithoutResult() {
            if (closed || !state.returnedFromConfirmation()) return;
            state.close();
            screenClosed.run();
        }
        void close() {
            closed = true;
            MAIN.removeCallbacks(deadline);
            MAIN.removeCallbacks(returned);
            if (state.close() && state.id() >= 0) abandon(state.id());
        }
        private void arm() {
            MAIN.removeCallbacks(deadline);
            if (state.waiting()) MAIN.postDelayed(deadline, HANDOFF_TIMEOUT_MS);
        }
        private void abandon(int id) {
            Context app = activity.getApplicationContext();
            TvCloud.IO.execute(() -> abandon(app, id));
        }
        private static void abandon(Context app, int id) {
            if (Build.VERSION.SDK_INT < 21) return;
            try { app.getPackageManager().getPackageInstaller().abandonSession(id); }
            catch (RuntimeException unavailable) { Log.w(TAG, "Cannot abandon session " + id, unavailable); }
        }
        private void screenRequired() {
            // A session-less handoff has no timeout to re-arm if the page paused during resolution.
            needsScreen = true;
            fallback();
        }
        private void fallback() {
            if (closed || !state.fallback()) return;
            needsScreen = false;
            MAIN.removeCallbacks(deadline);
            Log.w(TAG, "Session did not hand off to installer UI; trying the APK screen");
            Context app = activity.getApplicationContext();
            int id = state.id();
            worker.execute(() -> {
                if (id >= 0) abandon(app, id);
                MAIN.post(() -> {
                    if (!closed && !activity.isFinishing() && !activity.isDestroyed()) screenFallback.run();
                });
            });
        }
    }

    /**
     * The install screen first, then a session. Call on the main thread; {@code requestCode} >= 0 starts the screen
     * for a result. {@code failed} runs on the main thread when no route could start.
     */
    static void openScreen(Activity activity, File apk, int requestCode, Executor worker, Runnable failed) {
        Context app = activity.getApplicationContext();
        worker.execute(() -> screenFromWorker(activity, app, apk, requestCode, worker, failed, true, Runnable::run));
    }

    /** As {@link #openScreen}, for a page whose session already failed: the screen only, no session after it. */
    static void openScreenOnly(Activity activity, File apk, Executor worker, Runnable failed) {
        openScreenOnly(activity, apk, worker, Runnable::run, failed);
    }

    static void openScreenOnly(Activity activity, File apk, Executor worker, Consumer<Runnable> handoff,
                               Runnable failed) {
        Context app = activity.getApplicationContext();
        worker.execute(() -> screenFromWorker(activity, app, apk, -1, worker, failed, false, handoff));
    }

    private static void screenFromWorker(Activity activity, Context app, File apk, int requestCode,
                                         Executor worker, Runnable failed, boolean sessionAfter,
                                         Consumer<Runnable> handoff) {
        InstallScreenRoutes.Candidate zm = zmInstaller(app, apk);
        if (zm != null) {
            // ZMPackageInstaller crashes in CONFIRM_PERMISSIONS and sends content URIs to InstallStaging.
            // Never fall through to a session, or offer a file URI to an implicit handler.
            try {
                Uri file = zmAddress(app, apk);
                MAIN.post(() -> handoff.accept(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    if (!startZmInstaller(activity, zm, file, requestCode)) failed.run();
                }));
            } catch (IOException | RuntimeException unavailable) {
                Log.w(TAG, "Cannot prepare APK for system installer", unavailable);
                MAIN.post(() -> handoff.accept(() -> {
                    if (!activity.isFinishing() && !activity.isDestroyed()) failed.run();
                }));
            }
            return;
        }
        Uri uri = null;
        try {
            uri = address(app, apk);
        } catch (IOException | RuntimeException direct) {
            Log.w(TAG, "APK address unusable, copying it: " + direct);
            try {
                uri = address(app, copy(app, apk));
            } catch (IOException | RuntimeException copied) {
                Log.w(TAG, "APK copy unusable: " + copied);
            }
        }
        Uri ready = uri;
        MAIN.post(() -> handoff.accept(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            if (ready != null && start(activity, ready, requestCode)) return;
            if (!sessionAfter || !sessionsSupported()) { failed.run(); return; }
            worker.execute(() -> {
                try {
                    sessionWithOwnHandling(app, apk);
                } catch (Exception | OutOfMemoryError unavailable) {
                    Log.w(TAG, "No install route: " + unavailable);
                    MAIN.post(failed);
                }
            });
        }));
    }

    private static InstallScreenRoutes.Candidate zmInstaller(Context context, File apk) {
        return Build.VERSION.SDK_INT < 21 ? null : InstallScreenRoutes.zmInstaller(
                candidates(context.getPackageManager(), Uri.fromFile(apk), -1));
    }

    private static List<InstallScreenRoutes.Candidate> candidates(PackageManager packages, Uri uri, int requestCode) {
        List<InstallScreenRoutes.Candidate> candidates = new ArrayList<>();
        for (boolean view : new boolean[]{true, false}) {
            Intent intent = screenIntent(uri, requestCode, view);
            try {
                for (ResolveInfo handler : packages.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)) {
                    if (handler.activityInfo == null || handler.activityInfo.applicationInfo == null
                            || !handler.activityInfo.exported || !handler.activityInfo.enabled) continue;
                    String pkg = handler.activityInfo.packageName;
                    candidates.add(new InstallScreenRoutes.Candidate(pkg, handler.activityInfo.name,
                            (handler.activityInfo.applicationInfo.flags
                                    & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0,
                            packages.checkPermission("android.permission.INSTALL_PACKAGES", pkg)
                                    == PackageManager.PERMISSION_GRANTED, view));
                }
            } catch (RuntimeException unavailable) {
                Log.w(TAG, "Cannot resolve system installer for " + intent.getAction(), unavailable);
            }
        }
        return candidates;
    }

    private static boolean start(Activity activity, Uri uri, int requestCode) {
        for (InstallScreenRoutes.Candidate candidate : InstallScreenRoutes.select(
                candidates(activity.getPackageManager(), uri, requestCode))) {
            Intent explicit = screenIntent(uri, requestCode, candidate.view).setComponent(
                    new ComponentName(candidate.packageName, candidate.className));
            try {
                if (requestCode >= 0) activity.startActivityForResult(explicit, requestCode);
                else activity.startActivity(explicit);
                Log.i(TAG, "Install screen " + explicit.getAction() + " " + explicit.getComponent().flattenToShortString());
                return true;
            } catch (RuntimeException unavailable) {
                Log.w(TAG, "System installer rejected " + explicit.getComponent(), unavailable);
            }
        }
        // Package visibility or vendor resolvers can hide a component. INSTALL_PACKAGE still asks for an
        // installer; implicit VIEW could silently open the same file manager we deliberately excluded above.
        try {
            Intent intent = screenIntent(uri, requestCode, false);
            if (requestCode >= 0) activity.startActivityForResult(intent, requestCode);
            else activity.startActivity(intent);
            Log.i(TAG, "Install screen " + intent.getAction() + " " + uri.getScheme());
            return true;
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            Log.w(TAG, "No install screen: " + unavailable);
            return false;
        }
    }

    private static boolean startZmInstaller(Activity activity, InstallScreenRoutes.Candidate zm, Uri file,
                                            int requestCode) {
        Intent view = screenIntent(file, requestCode, true)
                .setComponent(new ComponentName(zm.packageName, zm.className));
        // File URI checks are VM-wide. Restrict the exception to this explicit main-thread handoff.
        StrictMode.VmPolicy previous = StrictMode.getVmPolicy();
        try {
            if (Build.VERSION.SDK_INT >= 24) StrictMode.setVmPolicy(StrictMode.VmPolicy.LAX);
            if (requestCode >= 0) activity.startActivityForResult(view, requestCode);
            else activity.startActivity(view);
            return true;
        } catch (RuntimeException rejected) {
            Log.w(TAG, "Vendor installer rejected APK", rejected);
            return false;
        } finally {
            if (Build.VERSION.SDK_INT >= 24) StrictMode.setVmPolicy(previous);
        }
    }

    /** Received files are already shared. Stage private downloads without opening up internal storage. */
    private static Uri zmAddress(Context app, File apk) throws IOException {
        File source = apk.getCanonicalFile();
        if (!source.isFile() || !source.canRead() || source.length() == 0) throw new IOException("Missing APK");
        File external = app.getExternalFilesDir(null);
        if (external == null) throw new IOException("Shared storage unavailable");
        if (source.getPath().startsWith(external.getCanonicalPath() + File.separator)) return Uri.fromFile(source);
        File directory = new File(external, COPY_DIRECTORY);
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Cannot stage APK");
        // Keep in-flight installations separate, and reap old copies on the next install.
        File[] old = directory.listFiles((dir, name) -> name.startsWith("zm-") && name.endsWith(".apk"));
        long cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000;
        if (old != null) for (File copy : old) if (copy.lastModified() < cutoff) copy.delete();
        File staged = File.createTempFile("zm-", ".apk", directory);
        try {
            copyBytes(source, staged);
            return Uri.fromFile(staged);
        } catch (IOException | RuntimeException error) {
            staged.delete();
            throw error;
        }
    }

    @SuppressWarnings("deprecation")
    private static Intent screenIntent(Uri uri, int requestCode, boolean view) {
        Intent intent = new Intent(view ? Intent.ACTION_VIEW : Intent.ACTION_INSTALL_PACKAGE)
                .setDataAndType(uri, MIME).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if ("content".equals(uri.getScheme())) intent.setClipData(ClipData.newRawUri("apk", uri));
        if (requestCode >= 0) {
            if (!view) intent.putExtra(Intent.EXTRA_RETURN_RESULT, true);
        } else {
            // Keep a crashing vendor installer out of the launcher's task.
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        return intent;
    }

    /** The address the install screen reads the APK from. */
    static Uri address(Context context, File apk) throws IOException {
        if (Build.VERSION.SDK_INT >= 24) {
            return FileProvider.getUriForFile(context, context.getPackageName() + ".updates", apk);
        }
        // The installers of Android 4.2-6.0 read the file as another user.
        File file = apk.getCanonicalFile();
        File data = context.getFilesDir().getParentFile();
        String root = data == null ? null : data.getCanonicalPath();
        if (root != null && file.getPath().startsWith(root + File.separator)) {
            // Private storage: open the APK for reading and the folders above it for traversal (no listing).
            for (File dir = file.getParentFile(); dir != null && !dir.getPath().equals(root); dir = dir.getParentFile()) {
                dir.setExecutable(true, false);
            }
            if (!file.setReadable(true, false)) throw new IOException("APK not readable by the installer");
        } else {
            // Shared storage has its own permissions, and its file systems (sdcardfs, FUSE) refuse chmod.
            file.setReadable(true, false);
            if (!file.canRead()) throw new IOException("APK not readable");
        }
        return Uri.fromFile(file);
    }

    /** A copy the install screen can read: shared storage below 7.0, the provider's cache folder from 7.0. */
    private static File copy(Context context, File apk) throws IOException {
        File directory = null;
        if (Build.VERSION.SDK_INT < 24 && Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState())) {
            File external = context.getExternalFilesDir(null);
            if (external != null) directory = new File(external, COPY_DIRECTORY);
        }
        if (directory == null) directory = new File(context.getCacheDir(), COPY_DIRECTORY);
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("No folder for the APK copy");
        File target = new File(directory, COPY_NAME);
        if (target.getCanonicalPath().equals(apk.getCanonicalPath())) throw new IOException("Already the copy");
        File partial = new File(directory, COPY_NAME + ".part");
        copyBytes(apk, partial);
        if (!partial.renameTo(target)) {
            partial.delete();
            throw new IOException("APK copy incomplete");
        }
        return target;
    }

    private static void copyBytes(File apk, File partial) throws IOException {
        try (InputStream in = new FileInputStream(apk); OutputStream out = new FileOutputStream(partial)) {
            byte[] buffer = new byte[256 * 1024];
            for (int read; (read = in.read(buffer)) > 0; ) out.write(buffer, 0, read);
        }
        if (partial.length() != apk.length()) {
            partial.delete();
            throw new IOException("APK copy incomplete");
        }
    }

    /** Removes the copy {@link #address} fell back to, once nothing is installing from it. */
    static void clearCopies(Context context) {
        File[] roots = {Build.VERSION.SDK_INT < 24 ? context.getExternalFilesDir(null) : null, context.getCacheDir()};
        for (File root : roots) {
            if (root == null) continue;
            new File(new File(root, COPY_DIRECTORY), COPY_NAME).delete();
        }
    }

    /** A session that failed this way may still install through the screen (vendors that block or break sessions). */
    @TargetApi(21)
    static boolean retryOnScreen(int status) {
        return status == PackageInstaller.STATUS_FAILURE || status == PackageInstaller.STATUS_FAILURE_BLOCKED;
    }

    /** Shows a session's confirmation screen; false when it cannot be shown. */
    @SuppressWarnings("deprecation")
    static boolean confirm(Context context, Intent result) {
        Intent confirm = result.getParcelableExtra(Intent.EXTRA_INTENT);
        if (confirm == null) return false;
        try {
            context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    /** Copies the APK into a new session and commits it; the result arrives as {@code resultAction}. Worker thread. */
    @TargetApi(21)
    static int commitSession(Context context, File apk, String resultAction) throws IOException {
        return commitSession(context, apk, resultAction, null);
    }

    @TargetApi(21)
    private static int commitSession(Context context, File apk, String resultAction,
                                     java.util.function.IntConsumer beforeCommit) throws IOException {
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setSize(apk.length());
        int id = installer.createSession(params);
        boolean committed = false;
        PackageInstaller.Session session = null;
        try {
            session = installer.openSession(id);
            try (InputStream in = new FileInputStream(apk);
                 OutputStream out = session.openWrite("base.apk", 0, apk.length())) {
                byte[] buffer = new byte[256 * 1024];
                for (int read; (read = in.read(buffer)) > 0; ) out.write(buffer, 0, read);
                session.fsync(out);
            }
            // The system fills in the status extras, so the result intent has to stay mutable on Android 12+.
            int flags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            Intent result = new Intent(resultAction).setPackage(context.getPackageName());
            PendingIntent sender = PendingIntent.getBroadcast(context, id, result, flags);
            // Bind the ID on the main queue before the system can deliver a result for this session.
            if (beforeCommit != null) beforeCommit.accept(id);
            session.commit(sender.getIntentSender());
            committed = true;
            return id;
        } finally {
            if (session != null) session.close();
            if (!committed) installer.abandonSession(id);
        }
    }

    /** The last route for screen-first pages: a session whose confirmation and failure are handled here. */
    @TargetApi(21)
    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    private static void sessionWithOwnHandling(Context app, File apk) throws IOException {
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION && confirm(app, intent)) return;
                app.unregisterReceiver(this);
                if (status != PackageInstaller.STATUS_SUCCESS && status != PackageInstaller.STATUS_FAILURE_ABORTED) {
                    Log.w(TAG, "Fallback session failed: " + intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
                    Toast.makeText(app, R.string.share_code_install_failed, Toast.LENGTH_LONG).show();
                }
            }
        };
        IntentFilter filter = new IntentFilter(ACTION_FALLBACK_RESULT);
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else app.registerReceiver(receiver, filter);
        try {
            commitSession(app, apk, ACTION_FALLBACK_RESULT);
        } catch (IOException | RuntimeException failed) {
            app.unregisterReceiver(receiver);
            throw failed;
        }
    }
}
