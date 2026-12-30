package com.gentv.tv;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.SystemClock;
import android.provider.Settings;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;

/** The one app Home opens on its first appearance after each boot. */
final class OpenOnStart {
    /** The picked package in Config.SETTINGS_NAME; empty means Off, absent permits theme defaults. */
    static final String KEY = "open_on_start";
    /** The boot whose first Home has been handled, shared with boot_to_live_tv. */
    static final String BOOT_PREFS = "boot";
    static final String BOOT_KEY = "live_tv_boot";
    private static final String ID = "live_tv_boot_id", ELAPSED = "live_tv_elapsed";
    private static final String START = "live_tv_start_ms", PROCESS = "live_tv_process";
    private static final String AWAIT_COUNT = "live_tv_await_count";
    private static final long INSTANCE = System.nanoTime();
    private static final long STARTUP_WINDOW = 5 * 60_000L;

    private OpenOnStart() {
    }

    /** Shows the startup-app sheet. TV and phone launchable apps are listed; OK on one saves it, and the pick takes
     *  effect from the next boot. */
    static android.app.Dialog createPicker(Activity activity) {
        return OpenOnStartDialog.create(activity);
    }

    enum Decision { LAUNCH, WAIT, HANDLED }

    static final class Boot {
        final int count;
        final String id;
        final long elapsed, startedAt, process;

        Boot(int count, String id, long elapsed) {
            this(count, id, elapsed, 0, 0);
        }

        Boot(int count, String id, long elapsed, long startedAt, long process) {
            this.count = count;
            this.id = id;
            this.elapsed = elapsed;
            this.startedAt = startedAt;
            this.process = process;
        }

        private boolean sameProcess(Boot previous) {
            return process != 0 && process == previous.process;
        }

        // Home can appear at 12s after the previous run only recorded 10s. For a cold process
        // in the startup window, compare estimated boot time with the last observed wall time.
        // A clock correction in a live process cannot itself indicate a reboot.
        private boolean restarted(Boot previous) {
            if (elapsed < previous.elapsed) return true;
            if (!id.isEmpty() && !previous.id.isEmpty()) return !id.equals(previous.id);
            return !sameProcess(previous) && elapsed <= STARTUP_WINDOW && previous.startedAt > 0
                    && startedAt - previous.startedAt >= Math.max(2_000L, previous.elapsed - 1_000L);
        }

        boolean changedSince(Boot previous) {
            return changedSince(previous, false);
        }

        private boolean changedSince(Boot previous, boolean pending) {
            if (restarted(previous)) return true;
            if (!id.isEmpty() && !previous.id.isEmpty()) return false;
            if (previous.elapsed < 0) {
                // Older installations saved just the count, or a hash when it was unavailable.
                if (!id.isEmpty() && previous.count == (id.hashCode() & Integer.MAX_VALUE)) return false;
                return count >= 0 ? count != previous.count : !id.isEmpty();
            }
            if (sameProcess(previous) || count < 0 || previous.count < 0 || count == previous.count) return false;
            boolean aligned = startedAt > 0 && Math.abs(startedAt - previous.startedAt) < 2_000L;
            return !(pending && (aligned || elapsed <= STARTUP_WINDOW));
        }

        SharedPreferences.Editor mark(SharedPreferences prefs) {
            // A successful launch on rollback can precede the firmware's counter update.
            int last = prefs.getInt(BOOT_KEY, -1);
            return write(prefs, count < 0 ? last : count, count < 0 || count == last);
        }

        private SharedPreferences.Editor write(SharedPreferences prefs, int observedCount, boolean pending) {
            return prefs.edit().putInt(BOOT_KEY, observedCount).putString(ID, id).putLong(ELAPSED, elapsed)
                    .putLong(START, startedAt).putLong(PROCESS, process).putBoolean(AWAIT_COUNT, pending);
        }

        Decision decision(SharedPreferences prefs, String pkg, String self) {
            if (!validTarget(pkg, self)) return Decision.HANDLED;
            Boot previous = new Boot(prefs.getInt(BOOT_KEY, -1), prefs.getString(ID, ""),
                    prefs.getLong(ELAPSED, -1), prefs.getLong(START, 0), prefs.getLong(PROCESS, 0));
            boolean pending = prefs.getBoolean(AWAIT_COUNT, false);
            boolean newCount = count >= 0 && count != previous.count;
            if (changedSince(previous, pending)) return Decision.LAUNCH;
            // A transient read failure must never consume the first launch or erase usable evidence.
            if (id.isEmpty() && count < 0 && !sameProcess(previous)) return Decision.WAIT;
            if (id.isEmpty() && !sameProcess(previous) && previous.startedAt == 0 && !pending
                    && !newCount && elapsed <= STARTUP_WINDOW) return Decision.WAIT;
            if (previous.elapsed < 0 || elapsed - previous.elapsed >= 60_000 || newCount
                    || (!id.isEmpty() && previous.id.isEmpty()) || process != previous.process) {
                int observed = count >= 0 ? count : previous.count;
                new Boot(observed, id.isEmpty() ? previous.id : id, elapsed, startedAt, process)
                        .write(prefs, observed, pending && !newCount).apply();
            }
            return Decision.HANDLED;
        }
    }

    static boolean validTarget(String pkg, String self) {
        return pkg != null && !pkg.isEmpty() && !pkg.equals(self);
    }

    static Boot current(Context context) {
        long elapsed = SystemClock.elapsedRealtime();
        return new Boot(bootCount(context), bootId(), elapsed, System.currentTimeMillis() - elapsed, INSTANCE);
    }

    static int bootCount(Context context) {
        try { return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1); }
        catch (RuntimeException unavailable) { return -1; }
    }

    private static String bootId() {
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/sys/kernel/random/boot_id"))) {
            String id = reader.readLine();
            return id == null ? "" : id.trim();
        } catch (IOException | SecurityException ignored) {
            return "";
        }
    }

    /** Preserve the numeric boot token used by the child rest timer. */
    static int boot(Context ctx) {
        int count = bootCount(ctx);
        if (count >= 0) return count;
        String id = bootId();
        return id.isEmpty() ? -1 : id.hashCode() & Integer.MAX_VALUE;
    }

    /** A pick takes effect from the next boot: the Home that follows the pick stays Home. */
    static boolean save(Context ctx, String pkg) {
        if (!current(ctx).mark(ctx.getSharedPreferences(BOOT_PREFS, Context.MODE_PRIVATE)).commit()) return false;
        return ctx.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE).edit()
                .putString(KEY, pkg == null ? "" : pkg).commit();
    }

    /** Some TV firmware lists MAIN activities but neither launch-intent helper can resolve them. */
    static Intent intent(PackageManager pm, String pkg) {
        if (pm == null || pkg == null || pkg.isEmpty()) return null;
        Intent tv = CompatApi.leanbackLaunch(pm, pkg);
        if (tv != null) return tv;
        try {
            Intent phone = pm.getLaunchIntentForPackage(pkg);
            if (phone != null) return phone;
        } catch (RuntimeException unavailable) {
            // Try the package-scoped query independently.
        }
        Intent main = new Intent(Intent.ACTION_MAIN).setPackage(pkg);
        try {
            for (ResolveInfo match : pm.queryIntentActivities(main, PackageManager.GET_RESOLVED_FILTER)) {
                ActivityInfo info = match.activityInfo;
                if (info != null && info.enabled && info.exported && pkg.equals(info.packageName)
                        && info.name != null && (info.applicationInfo == null || info.applicationInfo.enabled)
                        && launchableMain(pm, match)) {
                    return main.setClassName(pkg, info.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                }
            }
        } catch (RuntimeException unavailable) {
            // The package service can still be starting up immediately after unlock.
        }
        return null;
    }

    private static boolean launchableMain(PackageManager pm, ResolveInfo match) {
        ActivityInfo info = match.activityInfo;
        if (info.permission != null && !info.permission.isEmpty()
                && pm.checkPermission(info.permission, BuildConfig.APPLICATION_ID) != PackageManager.PERMISSION_GRANTED)
            return false;
        // A bare MAIN query also matches HOME, device initialization and other special-purpose filters.
        if (match.filter == null) return false;
        for (int i = 0; i < match.filter.countCategories(); i++) {
            String category = match.filter.getCategory(i);
            if (!Intent.CATEGORY_DEFAULT.equals(category) && !Intent.CATEGORY_LAUNCHER.equals(category)
                    && !"android.intent.category.LEANBACK_LAUNCHER".equals(category)) return false;
        }
        String name = (info.packageName + "/" + info.name + "/" + info.targetActivity)
                .toLowerCase(java.util.Locale.ROOT);
        return !name.contains("setupwizard") && !name.contains("setupactivity") && !name.contains("provision")
                && !DesktopGuardPolicy.firmwareSetup(match.priority, info.packageName, name);
    }
}
