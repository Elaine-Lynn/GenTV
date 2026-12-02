package com.gentv.tv;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

/** One-shot activation through this TV's existing ADB daemon; never opens adbd or copies host keys. */
final class HomeKeyLocalAdb {
    enum Result { CONNECTED, UNAVAILABLE, FAILED, UNBOUND }
    interface Callback { void finished(Result result); }

    static final class Task {
        private volatile boolean canceled;
        private final LocalAdbConnection connection = new LocalAdbConnection();
        void cancel() {
            canceled = true;
            try { connection.close(); } catch (java.io.IOException ignored) { }
        }
    }

    static Task start(Context context, Callback callback) {
        return start(context, true, callback);
    }

    static Task startForMapping(Context context, Callback callback) {
        return start(context, false, callback);
    }

    private static Task start(Context context, boolean requiresGuard, Callback callback) {
        Context app = context.getApplicationContext();
        Task task = new Task();
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            Result result = Result.FAILED;
            String phase = "connect";
            try (LocalAdbConnection adb = task.connection) {
                if (task.canceled || requiresGuard && !DesktopGuard.enabled(app)) return;
                if (!DesktopGuard.securePermission(app)) {
                    int port = ChildLocalAdb.reportedPort();
                    if (port == 0) { result = Result.UNAVAILABLE; }
                    else {
                        adb.connect(port, LocalAdbIdentity.key(app));
                        phase = "authorize";
                        if (task.canceled || requiresGuard && !DesktopGuard.enabled(app)) return;
                        String uid = adb.shell("id -u");
                        if (!MemoryCleanup.adbShell(uid)) throw new SecurityException("ADB shell unavailable");
                        adb.shell("pm grant " + ChildServiceSettings.quote(app.getPackageName())
                                + " android.permission.WRITE_SECURE_SETTINGS");
                        if (!DesktopGuard.securePermission(app)) throw new SecurityException("Permission not granted");
                    }
                }
                if (!task.canceled && DesktopGuard.securePermission(app)) {
                    phase = "bind";
                    main.post(() -> {
                        if (!task.canceled && (!requiresGuard || DesktopGuard.enabled(app))) {
                            if (DesktopGuard.enabled(app)) DesktopGuard.requestRecovery(app);
                            else DesktopGuard.writeOwnService(app, true, false);
                        }
                    });
                    for (int i = 0; i < 60 && !task.canceled && (!requiresGuard || DesktopGuard.enabled(app)) && !HomeKeyService.isRunning(); i++)
                        Thread.sleep(200);
                    result = HomeKeyService.isRunning() ? Result.CONNECTED : Result.UNBOUND;
                }
            } catch (Exception failure) {
                // No commands, shell output, authorization tokens or keys in logs.
                android.util.Log.w("GenTV.GuardAdb", phase + ": " + failure.getClass().getSimpleName());
            }
            Result outcome = result;
            main.post(() -> { if (!task.canceled) callback.finished(outcome); });
        }, "GenTVGuardLocalAdb").start();
        return task;
    }
}
