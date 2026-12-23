package com.gentv.tv;

import android.app.ActivityManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Process;
import android.os.SystemClock;
import android.os.UserManager;
import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.util.List;

/**
 * Android starts the key helper before the unlock. Dangbei's Android 14 (S7 Ultra Max) then freezes the process as
 * if it were unused and never thaws it, so the helper misses the unlock and the guard does nothing after a restart.
 * A frozen process can't help itself: this receiver runs in a process of its own (:thaw) for the first minute after
 * boot and ends a frozen one. Android then binds the helper again, in a new process that does work.
 */
public final class BootThaw extends BroadcastReceiver {
    static final String PROCESS = ":thaw";
    private static final long WATCH_MS = 50_000, STEP_MS = 1500;
    private static final int RESTARTS = 2;

    @Override public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(intent.getAction())) return;
        PendingResult pending = goAsync();
        new Thread(() -> {
            try { watch(context.getApplicationContext()); }
            catch (RuntimeException unavailable) { android.util.Log.w("GenTV.Guard", "Boot watch ended", unavailable); }
            finally { pending.finish(); }
        }, "GenTVBootThaw").start();
    }

    private static void watch(Context context) {
        long until = SystemClock.elapsedRealtime() + WATCH_MS;
        int suspect = 0, restarts = 0;
        while (SystemClock.elapsedRealtime() < until && restarts < RESTARTS) {
            SystemClock.sleep(STEP_MS);
            // Before the unlock a new process could be frozen just the same.
            if (!CompatApi.userUnlocked(CompatApi.service(context, UserManager.class))) continue;
            int frozen = frozenProcess(context);
            // Twice in a row: a process on its way in or out of the freezer is left alone.
            if (frozen != 0 && frozen == suspect) {
                android.util.Log.i("GenTV.Guard", "Restarting the frozen key helper");
                Process.killProcess(frozen);
                restarts++;
                suspect = 0;
            } else suspect = frozen;
        }
    }

    /** This app's main process while it sits in the kernel's freezer, else 0. */
    private static int frozenProcess(Context context) {
        ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        List<ActivityManager.RunningAppProcessInfo> running = manager == null ? null : manager.getRunningAppProcesses();
        if (running != null) for (ActivityManager.RunningAppProcessInfo process : running) {
            if (process.uid == Process.myUid() && process.pid != Process.myPid()
                    && context.getPackageName().equals(process.processName)
                    && frozen(firstLine("/proc/" + process.pid + "/wchan"))) return process.pid;
        }
        return 0;
    }

    /** The kernel function a stopped process waits in: do_freezer_trap (cgroup v2) or __refrigerator (v1). */
    static boolean frozen(String waitingIn) {
        return waitingIn.contains("freezer") || waitingIn.contains("refrigerator");
    }

    /** Whether this process is the one above: it needs none of what the app sets up for its screens. */
    static boolean isCurrentProcess() { return firstLine("/proc/self/cmdline").trim().endsWith(PROCESS); }

    private static String firstLine(String file) {
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line = reader.readLine();
            return line == null ? "" : line;
        } catch (IOException unreadable) { return ""; }
    }
}
