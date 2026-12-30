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

    private OpenOnStart() {
    }

    /** Shows the startup-app sheet. TV and phone launchable apps are listed; OK on one saves it, and the pick takes
     *  effect from the next boot. */
    static android.app.Dialog createPicker(Activity activity) {
        return OpenOnStartDialog.create(activity);
    }

    static final class Boot {
        final int count;
        final String id;
        final long elapsed;

        Boot(int count, String id, long elapsed) {
            this.count = count;
            this.id = id;
            this.elapsed = elapsed;
        }

        boolean changedSince(Boot previous) {
            // Some ROMs freeze BOOT_COUNT or increment it only after Home has already run.
            if (elapsed < previous.elapsed) return true;
            if (!id.isEmpty() && !previous.id.isEmpty()) return !id.equals(previous.id);
            if (previous.elapsed < 0) {
                // Older installations saved just the count, or a hash when it was unavailable.
                if (!id.isEmpty() && previous.count == (id.hashCode() & Integer.MAX_VALUE)) return false;
                return count >= 0 ? count != previous.count : !id.isEmpty();
            }
            return count >= 0 && previous.count >= 0 && count != previous.count;
        }

        SharedPreferences.Editor mark(SharedPreferences prefs) {
            return prefs.edit().putInt(BOOT_KEY, count).putString(ID, id).putLong(ELAPSED, elapsed);
        }

        boolean due(SharedPreferences prefs, String pkg, String self) {
            if (!validTarget(pkg, self)) return false;
            Boot previous = new Boot(prefs.getInt(BOOT_KEY, -1), prefs.getString(ID, ""), prefs.getLong(ELAPSED, -1));
            if (changedSince(previous)) return true;
            // Upgrade old markers and retain a recent uptime when firmware hides both identifiers.
            // Losing access to an identifier temporarily must not erase the last good value.
            if (previous.elapsed < 0 || elapsed - previous.elapsed >= 60_000
                    || (!id.isEmpty() && previous.id.isEmpty()) || (count >= 0 && previous.count < 0)) {
                new Boot(count >= 0 ? count : previous.count, id.isEmpty() ? previous.id : id, elapsed)
                        .mark(prefs).apply();
            }
            return false;
        }
    }

    static boolean validTarget(String pkg, String self) {
        return pkg != null && !pkg.isEmpty() && !pkg.equals(self);
    }

    static Boot current(Context context) {
        return new Boot(bootCount(context), bootId(), SystemClock.elapsedRealtime());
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
            for (ResolveInfo match : pm.queryIntentActivities(main, 0)) {
                ActivityInfo info = match.activityInfo;
                if (info != null && info.enabled && info.exported && pkg.equals(info.packageName)
                        && info.name != null && (info.applicationInfo == null || info.applicationInfo.enabled)) {
                    return main.setClassName(pkg, info.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                }
            }
        } catch (RuntimeException unavailable) {
            // The package service can still be starting up immediately after unlock.
        }
        return null;
    }
}
