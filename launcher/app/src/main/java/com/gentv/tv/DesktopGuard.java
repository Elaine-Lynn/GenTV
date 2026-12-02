package com.gentv.tv;

import android.Manifest;
import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.UserManager;
import android.provider.Settings;
import android.view.accessibility.AccessibilityEvent;
import java.io.BufferedReader;
import java.io.FileReader;
import java.util.HashSet;
import java.util.Set;

/** User-enabled Home takeover and recovery, sharing the existing accessibility helper. */
final class DesktopGuard {
    private static final String PREFS = "desktop_watchdog";
    private static String bootId;
    private static long previousReturn;
    private DesktopGuard() { }

    private static SharedPreferences prefs(Context context) { return context.getSharedPreferences(PREFS, 0); }
    static boolean unlocked(Context context) {
        UserManager users = CompatApi.service(context, UserManager.class);
        return users == null || CompatApi.userUnlocked(users);
    }
    static boolean enabled(Context context) { return unlocked(context) && prefs(context).getBoolean("enabled", true); }
    static boolean securePermission(Context context) { return CompatApi.permissionGranted(context, Manifest.permission.WRITE_SECURE_SETTINGS); }
    static boolean interactive(Context context) {
        PowerManager power = CompatApi.service(context, PowerManager.class);
        return power != null && CompatApi.interactive(power);
    }

    static void setEnabled(Context context, boolean value) {
        SharedPreferences preferences = prefs(context);
        boolean owned = preferences.getBoolean("owns_home_service", false);
        preferences.edit().putBoolean("enabled", value)
                .putBoolean("home_visible", false).remove("visit_package").commit();
        if (value) requestRecovery(context);
        else {
            if (android.os.Build.VERSION.SDK_INT >= 18) GuardRevival.stopRecovery();
        }
        if (!value && DesktopGuardState.releaseService(owned, neededElsewhere(context))) {
            ServiceRepair.disconnected(context, HomeKeyService.class);
            if (securePermission(context)) {
                if (writeOwnService(context, false)) preferences.edit().remove("owns_home_service").commit();
            } else HomeKeyService.disableOwnedWatchdog();
        }
        HomeKeyService.refreshDesktopGuard();
    }

    private static boolean neededElsewhere(Context context) {
        Config config = Config.load(context);
        return GuardKeep.offInStandby(context) || config.restoreKeyServices || config.keyFilter
                || config.settingsKeycodes.length > 0 || !config.appKeys.isEmpty()
                || !config.stockHomeRedirect.isEmpty() || config.powerOnHome || config.homeLongPressHome
                || config.powerOnHomeAlways || config.consumeVolumeKeys || config.gamepadPassthrough;
    }

    static void requestRecovery(Context context) {
        if (!enabled(context)) return;
        GuardKeep.ensureHomeKey(context);
        if (android.os.Build.VERSION.SDK_INT >= 18) GuardRevival.requestRecovery(context);
    }

    static boolean homeKeyEnabled(Context context) {
        return contains(Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
                new ComponentName(context, HomeKeyService.class));
    }
    static boolean revivalEnabled(Context context) {
        if (android.os.Build.VERSION.SDK_INT < 18) return false;
        return contains(Settings.Secure.getString(context.getContentResolver(), "enabled_notification_listeners"),
                new ComponentName(context, GuardRevival.class));
    }
    private static boolean contains(String value, ComponentName mine) {
        if (value != null) for (String entry : value.split(":")) if (mine.equals(ComponentName.unflattenFromString(entry))) return true;
        return false;
    }

    /** Preserve every other service; do not overwrite settings changed since the read. */
    static boolean writeOwnService(Context context, boolean include) {
        return writeOwnService(context, include, true);
    }

    static void restoreSharedService(Context context) {
        if (unlocked(context) && (!prefs(context).getBoolean("owns_home_service", false) || neededElsewhere(context)))
            writeOwnService(context, true, false);
    }

    static boolean writeOwnService(Context context, boolean include, boolean trackOwnership) {
        if (!unlocked(context) || !securePermission(context)) return false;
        try {
            ComponentName mine = new ComponentName(context, HomeKeyService.class);
            String original = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            String result = DesktopGuardServices.merge(original, mine.getPackageName(), mine.getClassName(), include);
            String current = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (!(original == null ? current == null : original.equals(current))) return false;
            // Record ownership before the write can bind the service, including the default-on path.
            boolean claimed = trackOwnership && include && enabled(context) && !contains(original, mine)
                    && !prefs(context).getBoolean("owns_home_service", false);
            if (claimed && !prefs(context).edit().putBoolean("owns_home_service", true).commit()) return false;
            if (!Settings.Secure.putString(context.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, result)) {
                if (claimed) prefs(context).edit().remove("owns_home_service").commit();
                return false;
            }
            if (include) Settings.Secure.putInt(context.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            return true;
        } catch (RuntimeException refused) { return false; }
    }

    static Set<ComponentName> stockHomes(Context context) {
        Set<ComponentName> targets = new HashSet<>();
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        try {
            ResolveInfo current = context.getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
            String defaultPackage = current != null && current.activityInfo != null ? current.activityInfo.packageName : "";
            for (ResolveInfo resolved : context.getPackageManager().queryIntentActivities(home, PackageManager.MATCH_DISABLED_COMPONENTS)) {
                if (resolved.activityInfo == null || context.getPackageName().equals(resolved.activityInfo.packageName)) continue;
                boolean system = (resolved.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                if (system || defaultPackage.equals(resolved.activityInfo.packageName)) {
                    targets.add(new ComponentName(resolved.activityInfo.packageName, resolved.activityInfo.name));
                    if (resolved.activityInfo.targetActivity != null)
                        targets.add(new ComponentName(resolved.activityInfo.packageName, resolved.activityInfo.targetActivity));
                }
            }
        } catch (RuntimeException unavailable) { }
        return targets;
    }

    static void allowIntent(Context context, Intent intent) {
        if (!enabled(context)) return;
        try {
            ComponentName component = intent.getComponent();
            if (component == null) component = intent.resolveActivity(context.getPackageManager());
            if (component != null && !context.getPackageName().equals(component.getPackageName())) {
                SharedPreferences.Editor change = prefs(context).edit().putBoolean("home_visible", false);
                if (stockHomes(context).contains(component)) change.putString("visit_package", component.getPackageName()).putString("visit_boot", boot(context));
                else change.remove("visit_package");
                change.commit();
            }
        } catch (RuntimeException unavailable) { }
    }
    static void homePressed(Context context) { if (enabled(context)) prefs(context).edit().remove("visit_package").apply(); }

    static boolean onWindow(Context context, AccessibilityEvent event, Set<ComponentName> targets) {
        if (!enabled(context)) return false;
        if (event.getPackageName() == null || event.getClassName() == null) return false;
        String pkg = event.getPackageName().toString();
        boolean stock = targets.contains(new ComponentName(pkg, event.getClassName().toString()));
        boolean intentional = pkg.equals(prefs(context).getString("visit_package", ""))
                && boot(context).equals(prefs(context).getString("visit_boot", ""));
        long now = SystemClock.elapsedRealtime();
        if (!DesktopGuardPolicy.redirect(enabled(context), interactive(context), stock, intentional, now, previousReturn)) return false;
        previousReturn = now;
        android.util.Log.i("GenTV.Guard", "Returning from the system Home");
        return true;
    }

    static void homeVisible(Context context, boolean visible) {
        if (!enabled(context)) return;
        prefs(context).edit().putBoolean("home_visible", visible).putString("visible_boot", boot(context))
                .putLong("visible_at", SystemClock.elapsedRealtime()).commit();
        if (visible) homePressed(context);
    }
    static void recoverHome(AccessibilityService service) {
        SharedPreferences state = prefs(service);
        if (DesktopGuardPolicy.recover(enabled(service), interactive(service), unlocked(service), state.getBoolean("home_visible", false),
                !"unknown".equals(boot(service)) && boot(service).equals(state.getString("visible_boot", "")), SystemClock.elapsedRealtime() - state.getLong("visible_at", -1))) {
            state.edit().putBoolean("home_visible", false).apply();
            try { service.startActivity(new Intent(service, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)); }
            catch (RuntimeException unavailable) { android.util.Log.w("GenTV.Guard", "Home recovery was refused"); }
        }
    }

    private static synchronized String boot(Context context) {
        if (bootId == null) {
            try (BufferedReader reader = new BufferedReader(new FileReader("/proc/sys/kernel/random/boot_id"))) { bootId = reader.readLine(); }
            catch (Exception unavailable) {
                int count = Settings.Global.getInt(context.getContentResolver(), "boot_count", -1);
                bootId = count >= 0 ? "boot-" + count : "unknown";
            }
            if (bootId == null) bootId = "unknown";
        }
        return bootId;
    }
}
