package com.gentv.tv;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.provider.Settings;
import android.util.Log;
import android.widget.Toast;
import java.util.function.Consumer;

/** Opens firmware settings through the standard or vendor entry points. */
final class SystemSettings {
    private static final String TAG = "GenTV.SystemSettings";

    private SystemSettings() {}

    static void open(Context context, String action) {
        open(context, action, target -> {
            if (!(context instanceof Activity)) target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            DesktopGuard.allowIntent(context, target);
            context.startActivity(target);
        });
    }

    static void open(Context context, String action, Consumer<Intent> start) {
        if (tryLaunch(context, new Intent(action), start)) return;
        for (String value : context.getResources().getStringArray(R.array.settings_fallback_components)) {
            ComponentName component = ComponentName.unflattenFromString(value);
            if (component != null && tryLaunch(context, new Intent().setComponent(component), start)) return;
        }
        if (!Settings.ACTION_SETTINGS.equals(action)
                && tryLaunch(context, new Intent(Settings.ACTION_SETTINGS), start)) return;
        Toast.makeText(context, R.string.not_available, Toast.LENGTH_SHORT).show();
    }

    static boolean tryLaunch(Context context, Intent target, Consumer<Intent> start) {
        if (!canOpen(context, target)) return false;
        try {
            start.accept(target);
            return true;
        } catch (RuntimeException failure) {
            Log.w(TAG, "Firmware refused to open " + target.getAction() + " " + target.getComponent(), failure);
            return false;
        }
    }

    private static boolean canOpen(Context context, Intent intent) {
        if (intent == null) return false;
        try {
            PackageManager pm = context.getPackageManager();
            ComponentName component = intent.getComponent();
            ActivityInfo info;
            if (component != null) {
                // An explicit Intent can resolve to its own ComponentName even when the activity is absent.
                info = pm.getActivityInfo(component, 0);
            } else {
                ResolveInfo resolved = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY);
                info = resolved == null ? null : resolved.activityInfo;
            }
            if (info == null || !isUsableSettingsActivity(info.name)
                    || !info.enabled || info.applicationInfo == null || !info.applicationInfo.enabled) return false;
            if (context.getPackageName().equals(info.packageName)) return true;
            return info.exported && (info.permission == null
                    || context.checkCallingOrSelfPermission(info.permission) == PackageManager.PERMISSION_GRANTED);
        } catch (PackageManager.NameNotFoundException missing) {
            return false;
        } catch (RuntimeException failure) {
            Log.w(TAG, "Could not check firmware settings entry " + intent.getAction() + " " + intent.getComponent(), failure);
            return false;
        }
    }

    /** Some Fire OS builds resolve settings to a CTS stub that cannot open the settings UI. */
    static boolean isUsableSettingsActivity(String activityName) {
        return activityName != null && !activityName.isEmpty() && !activityName.contains("CTSDummy");
    }

    /** The first usable vendor settings entry from settings_fallback_components, or null
     *  when none is. China-market firmware keeps pages the AOSP TV settings has no row for -
     *  Xiaomi's Account & Security, where the ADB switch lives - in the vendor's own settings app;
     *  MainActivity's Settings menu offers it as "Native settings" while one is installed. */
    static Intent vendorIntent(Context context) {
        for (String value : context.getResources().getStringArray(R.array.settings_fallback_components)) {
            ComponentName component = ComponentName.unflattenFromString(value);
            if (component == null) continue;
            Intent candidate = new Intent().setComponent(component);
            if (canOpen(context, candidate)) return candidate;
        }
        return null;
    }

    /**
     * The system's uninstall confirmation for an app the user installed, or null for preinstalled apps (an update
     * could only be rolled back, not removed) and on firmware with no uninstall screen.
     */
    static Intent uninstall(Context context, String pkg) {
        try {
            if (!userInstalled(context.getPackageManager().getApplicationInfo(pkg, 0).flags)) return null;
        } catch (PackageManager.NameNotFoundException | RuntimeException gone) {
            return null;
        }
        Intent delete = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg));
        return canOpen(context, delete) ? delete : null;
    }

    static boolean userInstalled(int applicationFlags) {
        return (applicationFlags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0;
    }

    /** The TV's App info page for pkg, or null where the firmware has none. */
    static Intent appInfo(Context context, String pkg) {
        Intent info = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg));
        return canOpen(context, info) ? info : null;
    }
}
