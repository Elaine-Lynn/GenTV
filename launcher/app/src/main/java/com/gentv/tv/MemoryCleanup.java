package com.gentv.tv;

import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import java.util.HashSet;
import java.util.Set;

/**
 * One user-initiated cleanup using Android's own safe-to-kill background process policy.
 *
 * Android 13 and earlier let an app holding KILL_BACKGROUND_PROCESSES stop other apps' background processes, so
 * no ADB is needed there. Android 14 limits that call to the caller's own package; there the cleanup runs
 * {@code am kill-all} over the TV's own ADB, which needs network debugging and this device's key allowed.
 */
final class MemoryCleanup {
    /** {@code exitedProcesses} is {@link #UNCOUNTED} when the cleanup could not see other apps' processes. */
    interface Callback { void finished(boolean success, long freedMb, int exitedProcesses); }

    static final int UNCOUNTED = -1;
    private static final String TAG = "GenTVMemory";

    static boolean needsAdb() {
        return Build.VERSION.SDK_INT >= 34;
    }

    /** Every installed app may lose its background processes except GenTV itself and the system's persistent ones. */
    static boolean cleanable(String packageName, String own, int applicationFlags) {
        return !packageName.equals(own) && (applicationFlags & ApplicationInfo.FLAG_PERSISTENT) == 0;
    }

    /** Asks Android to stop each app's background processes; foreground, visible and bound processes stay. */
    private static void withoutAdb(Context app, Task task, Callback callback) {
        long begun = android.os.SystemClock.uptimeMillis();
        try {
            ActivityManager manager = CompatApi.service(app, ActivityManager.class);
            long before = availableMemory(app);
            int asked = 0;
            for (ApplicationInfo info : app.getPackageManager().getInstalledApplications(0)) {
                if (task.cancelled) return;
                if (!cleanable(info.packageName, app.getPackageName(), info.flags)) continue;
                manager.killBackgroundProcesses(info.packageName);
                asked++;
            }
            // Exits and memory accounting finish within the animation's own minimum wait.
            Thread.sleep(250);
            long freed = Math.max(0, availableMemory(app) - before) / (1024L * 1024L);
            android.util.Log.i(TAG, "without ADB: " + asked + " apps asked, " + freed + " MB, "
                    + (android.os.SystemClock.uptimeMillis() - begun) + "ms");
            if (!task.cancelled) callback.finished(true, freed, UNCOUNTED);
        } catch (Exception failure) {
            android.util.Log.w(TAG, "without ADB: " + failure.getClass().getSimpleName());
            if (!task.cancelled) callback.finished(false, 0, UNCOUNTED);
        }
    }

    static final class Task {
        volatile boolean cancelled;
        final LocalAdbConnection connection = new LocalAdbConnection();
        void cancel() {
            cancelled = true;
            try { connection.close(); } catch (java.io.IOException ignored) { }
        }
    }

    static Task start(Context context, int port, Callback callback) {
        Task task = new Task();
        Context app = context.getApplicationContext();
        new Thread(() -> {
            if (!needsAdb()) {
                withoutAdb(app, task, callback);
                return;
            }
            String phase = "connect";
            // Step durations only: they show which part of a slow cleanup took the time.
            StringBuilder timing = new StringBuilder();
            long[] mark = {android.os.SystemClock.uptimeMillis()};
            Runnable lap = () -> {
                long now = android.os.SystemClock.uptimeMillis();
                timing.append(timing.length() == 0 ? "" : ", ").append(now - mark[0]).append("ms");
                mark[0] = now;
            };
            long begun = mark[0];
            try (LocalAdbConnection adb = task.connection) {
                int actualPort = ChildLocalAdb.reportedPort();
                if (actualPort == 0) actualPort = port;
                if (actualPort < 1 || actualPort > 65535) throw new java.io.IOException("ADB unavailable");
                adb.connect(actualPort, LocalAdbIdentity.key(app));
                lap.run();
                phase = "identity";
                if (!adbShell(adb.shell("id -u"))) throw new java.io.IOException("Not an ADB shell");
                lap.run();
                phase = "snapshot";
                Set<String> before = appProcesses(adb.shell("ps -A -o USER,PID,NAME"));
                long memoryBefore = availableMemory(app);
                if (task.cancelled) return;
                lap.run();
                phase = "kill";
                String result = adb.shell("am kill-all && echo GENTV_MEMORY_KILL_OK");
                lap.run();
                if (!"GENTV_MEMORY_KILL_OK".equals(result)) throw new java.io.IOException("Cleanup refused");
                phase = "verify";
                Set<String> after = appProcesses(adb.shell("ps -A -o USER,PID,NAME"));
                lap.run();
                android.util.Log.i("GenTVMemory", "connect, identity, snapshot, kill, verify: " + timing
                        + "; total " + (android.os.SystemClock.uptimeMillis() - begun) + "ms");
                before.removeAll(after);
                long freed = reclaimedMb(memoryBefore, availableMemory(app), before.size());
                if (!task.cancelled) callback.finished(true, freed, before.size());
            } catch (Exception failure) {
                // No shell output, keys or authentication material enter logs or UI.
                android.util.Log.w("GenTVMemory", phase + ": " + failure.getClass().getSimpleName());
                if (!task.cancelled) callback.finished(false, 0, 0);
            }
        }, "gentv-background-cleanup").start();
        return task;
    }

    /**
     * The TV's own adbd answers as the shell user, or as root on userdebug firmware after {@code adb root}
     * (Dangbei boxes, for one). Either can stop background apps; anything else is not this TV's ADB.
     */
    static boolean adbShell(String uid) {
        return "2000".equals(uid) || "0".equals(uid);
    }

    private static long availableMemory(Context app) {
        ActivityManager manager = CompatApi.service(app, ActivityManager.class);
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        manager.getMemoryInfo(info);
        return info.availMem;
    }

    static long reclaimedMb(long before, long after, int exitedProcesses) {
        // Idle memory fluctuation without an observed application exit is not a cleanup result.
        return exitedProcesses > 0 ? Math.max(0, after - before) / (1024L * 1024L) : 0;
    }

    /** PID + process name avoids counting a reused PID as an unchanged process. */
    static Set<String> appProcesses(String output) {
        Set<String> result = new HashSet<>();
        for (String line : output.split("\\r?\\n")) {
            String[] fields = line.trim().split("\\s+");
            if (fields.length == 3 && fields[0].matches("u[0-9]+_a[0-9]+")
                    && fields[1].matches("[0-9]+")) result.add(fields[1] + ":" + fields[2]);
        }
        return result;
    }
}
