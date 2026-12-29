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
import java.io.BufferedReader;
import java.io.FileReader;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** User-enabled Home takeover and recovery, sharing the existing accessibility helper. */
final class DesktopGuard {
    private static final String PREFS = "desktop_watchdog";
    private static final long RETURN_VERIFY_WINDOW_MS = 10_000L;
    private static String bootId;
    private static long previousReturn, retryAfter, homeSeenAt;
    private static String homeSeen = "";
    private static final DesktopGuardPatience patience = new DesktopGuardPatience();
    private static final PendingReturn pendingReturn = new PendingReturn();
    private DesktopGuard() { }

    /** Pairs a dispatched guard Home launch with the subsequent MainActivity resume within a short window. */
    static final class PendingReturn {
        private String source;
        private long dispatchedAt;

        synchronized void record(String source, long now) {
            if (source == null || source.isEmpty()) return;
            this.source = source;
            this.dispatchedAt = now;
        }

        synchronized String consume(long now) {
            if (source == null) return null;
            String current = source;
            long at = dispatchedAt;
            source = null;
            dispatchedAt = 0;
            return now >= at && (now - at) <= RETURN_VERIFY_WINDOW_MS ? current : null;
        }
    }

    /** Notes a dispatched guard Home launch so MainActivity.onResume() can report return_verified once visible. */
    static void noteReturnDispatched(String source) {
        pendingReturn.record(source, SystemClock.elapsedRealtime());
    }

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
                .putBoolean("home_visible", false).remove("visit_package")
                .remove("home_request_at").remove("home_request_boot").commit();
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
        return homeKeyEnabled(context, HomeGuardConflict.enabledServices(context));
    }
    static boolean homeKeyEnabled(Context context, String enabledServices) {
        return contains(enabledServices, new ComponentName(context, HomeKeyService.class));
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

    /** Every other app's Home, sorted by when the guard returns from it. Asks the package manager each time. */
    static DesktopGuardTargets homeTargets(Context context) { return homeTargets(context, ""); }

    /** front: the app on screen right now, looked at by itself in case the firmware keeps it off the list of Homes. */
    static DesktopGuardTargets homeTargets(Context context, String front) {
        Set<ComponentName> always = new HashSet<>(), atBoot = new HashSet<>(), installed = new HashSet<>();
        ComponentName chooser = null;
        boolean rival = false;
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        try {
            PackageManager packages = context.getPackageManager();
            List<ResolveInfo> homes = packages.queryIntentActivities(home, PackageManager.MATCH_DISABLED_COMPONENTS);
            ResolveInfo current = packages.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
            String defaultPackage = current != null && current.activityInfo != null ? current.activityInfo.packageName : "";
            Set<String> homePackages = new HashSet<>(), homeActivities = new HashSet<>();
            for (ResolveInfo resolved : homes) if (resolved.activityInfo != null) {
                homePackages.add(resolved.activityInfo.packageName);
                homeActivities.add(resolved.activityInfo.packageName + "/" + resolved.activityInfo.name);
            }
            // With no default Home, Android (or the firmware's own version of it) resolves Home to a chooser.
            boolean choosing = !defaultPackage.isEmpty() && DesktopGuardPolicy.choosing(
                    defaultPackage + "/" + current.activityInfo.name, homeActivities, context.getPackageName());
            if (choosing) chooser = new ComponentName(defaultPackage, current.activityInfo.name);
            Set<String> services = DesktopGuardPolicy.servicePackages(Settings.Secure.getString(
                    context.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES));
            for (ResolveInfo resolved : homes) {
                if (resolved.activityInfo == null || context.getPackageName().equals(resolved.activityInfo.packageName)) continue;
                if (DesktopGuardPolicy.firmwareSetup(resolved.priority, resolved.activityInfo.packageName,
                        resolved.activityInfo.name + "/" + resolved.activityInfo.targetActivity)) continue;
                boolean system = (resolved.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                Set<ComponentName> found = new HashSet<>();
                found.add(new ComponentName(resolved.activityInfo.packageName, resolved.activityInfo.name));
                if (resolved.activityInfo.targetActivity != null)
                    found.add(new ComponentName(resolved.activityInfo.packageName, resolved.activityInfo.targetActivity));
                String alias = DesktopGuardPolicy.stockHomeAlias(resolved.activityInfo.packageName);
                if (!alias.isEmpty()) {
                    ComponentName actualHome = new ComponentName(resolved.activityInfo.packageName, alias);
                    try {
                        if (packages.getActivityInfo(actualHome, 0).enabled) found.add(actualHome);
                    } catch (PackageManager.NameNotFoundException unavailable) { }
                }
                if (!system) installed.addAll(found);
                rival |= !system && services.contains(resolved.activityInfo.packageName);
                if (DesktopGuardPolicy.homeTarget(system, defaultPackage, resolved.activityInfo.packageName,
                        context.getPackageName(), choosing, services.contains(resolved.activityInfo.packageName))) always.addAll(found);
                else atBoot.addAll(found);
            }
            Set<String> unlisted = new HashSet<>(services);
            if (!front.isEmpty()) unlisted.add(front);
            unlisted.removeAll(homePackages);
            unlisted.remove(context.getPackageName());
            for (String pkg : unlisted) {
                Set<ComponentName> found = DeclaredHomes.of(context, pkg);
                installed.addAll(found);
                rival |= !found.isEmpty() && services.contains(pkg);
                if (DesktopGuardPolicy.homeTarget(false, defaultPackage, pkg, context.getPackageName(), choosing,
                        services.contains(pkg))) always.addAll(found);
                else atBoot.addAll(found);
            }
            for (String[] name : DesktopGuardPolicy.UNDECLARED_HOMES) {
                ComponentName undeclared = new ComponentName(name[0], name[1]);
                try {
                    if (SystemSettings.isSystemComponent(packages.getActivityInfo(undeclared, 0))) {
                        always.add(undeclared);
                        installed.add(undeclared);
                    }
                } catch (PackageManager.NameNotFoundException otherFirmware) { }
            }
        } catch (RuntimeException unavailable) { android.util.Log.w("GenTV.Guard", "Homes could not be listed", unavailable); }
        return new DesktopGuardTargets(always, atBoot, installed, chooser, rival);
    }

    static void allowIntent(Context context, Intent intent) {
        if (!enabled(context)) return;
        try {
            ComponentName component = intent.getComponent();
            if (component == null) component = intent.resolveActivity(context.getPackageManager());
            if (component != null && !context.getPackageName().equals(component.getPackageName())) {
                SharedPreferences.Editor change = prefs(context).edit().putBoolean("home_visible", false)
                        .remove("home_request_at").remove("home_request_boot");
                if (homeTargets(context, component.getPackageName()).isHome(component)) change.putString("visit_package", component.getPackageName()).putString("visit_boot", boot(context));
                else change.remove("visit_package");
                // Readers share this process, so they see the change at once. Waiting for the disk here froze Home on
                // slow storage; Android flushes the write when Home stops, before the process can be reclaimed.
                change.apply();
            }
        } catch (RuntimeException unavailable) { }
    }
    static void homePressed(Context context) {
        SystemSettings.cancelNetworkReturn();
        patience.reset();
        if (enabled(context)) prefs(context).edit().remove("visit_package").apply();
        endScreensaver(context);
    }

    /**
     * A Home key taken by a guard never reaches the system, which is what ends the screensaver on that key. Up to
     * Android 11 the Home screen would then open underneath it. Does nothing while the screen is on without one, or off.
     */
    private static void endScreensaver(Context context) {
        PowerManager power = CompatApi.service(context, PowerManager.class);
        if (power == null || !CompatApi.interactive(power)) return;
        try {
            power.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP, "GenTV:home").acquire(500);
        } catch (RuntimeException refused) { android.util.Log.w("GenTV.Guard", "Screensaver could not be ended", refused); }
    }

    static void requestHomeReturn(Context context) {
        if (enabled(context)) prefs(context).edit().putLong("home_request_at", SystemClock.elapsedRealtime())
                .putString("home_request_boot", boot(context)).remove("visit_package").commit();
    }

    /** Whether to return from this screen now. retryAfter tells when to ask again after a refusal. */
    static boolean onHomeComponent(Context context, ComponentName component, DesktopGuardTargets targets, long eventAt,
                                   boolean untouchedBoot) {
        retryAfter = 0;
        String pkg = component.getPackageName();
        if (DesktopGuardPolicy.sonyTvInput(android.os.Build.MANUFACTURER, pkg)) return false;
        boolean stock = targets.contains(component, untouchedBoot);
        boolean networkCover = isMiTvNetworkCover(context, component, stock, eventAt);
        long seen = SystemClock.elapsedRealtime();
        if (stock) { homeSeen = pkg; homeSeenAt = seen; }
        // A splash or guide declared as Home opens the real one a moment later, over the GenTV just brought back.
        boolean handedOver = !stock && DesktopGuardPolicy.handedOver(pkg, homeSeen, seen - homeSeenAt)
                && !homeVisibleThisBoot(context) && isActivity(context, component);
        if (!stock && !networkCover && !handedOver) return false;
        boolean intentional = pkg.equals(prefs(context).getString("visit_package", ""))
                && boot(context).equals(prefs(context).getString("visit_boot", ""));
        long now = SystemClock.elapsedRealtime();
        if (!DesktopGuardPolicy.redirect(enabled(context), interactive(context), true, intentional, now, previousReturn)) {
            if (!intentional && enabled(context) && interactive(context))
                retryAfter = DesktopGuardPolicy.retryAfter(now, previousReturn);
            return false;
        }
        if (targets.isLimited(component)) {
            if (!patience.allows(now)) {
                if (patience.consumeExhaustedReport()) {
                    ProductEvents.send(context, "desktop_guard", "action", "patience_stop");
                }
                return false;
            }
            patience.returned();
        }
        previousReturn = now;
        if (networkCover) SystemSettings.stockHomeSeen(eventAt);
        android.util.Log.i("GenTV.Guard", "Returning from the system Home");
        return true;
    }

    private static boolean isActivity(Context context, ComponentName component) {
        try {
            return context.getPackageManager().getActivityInfo(component, 0) != null;
        } catch (PackageManager.NameNotFoundException | RuntimeException notAnActivity) { return false; }
    }

    /** How long until the Home that onHomeComponent just refused may be returned from; 0 when it is not a target. */
    static long retryAfter() { return retryAfter; }

    private static boolean isMiTvNetworkCover(Context context, ComponentName component, boolean stock, long eventAt) {
        if (!"com.mitv.tvhome".equals(component.getPackageName()) || !SystemSettings.watchingNetworkReturn(eventAt)
                || (!stock && !"com.mitv.tvhome.BootActivity".equals(component.getClassName()))) return false;
        try {
            return SystemSettings.isSystemComponent(context.getPackageManager().getActivityInfo(component, 0));
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            return false;
        }
    }

    /** Give the default Home one chance to open after unlock when another launcher was started first. */
    static synchronized boolean homeAfterBoot(Context context) {
        if (SystemClock.elapsedRealtime() >= HomeKeyService.BOOT_WINDOW_MS || !unlocked(context)
                || MainActivity.alive() || !interactive(context) || !HomeSettingsActivity.isDefaultHome(context)) return false;
        SharedPreferences state = prefs(context);
        String id = boot(context);
        if ("unknown".equals(id) || id.equals(state.getString("boot_home", ""))) return false;
        state.edit().putString("boot_home", id).apply();
        try {
            context.startActivity(new Intent(context, MainActivity.class).setAction(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            if (enabled(context)) {
                noteReturnDispatched("boot_home");
                ProductEvents.send(context, "desktop_guard", "action", "boot_home", "result", "requested");
            }
            android.util.Log.i("GenTV.Guard", "Opened Home after boot");
            return true;
        } catch (RuntimeException refused) {
            if (enabled(context)) {
                ProductEvents.send(context, "desktop_guard", "action", "boot_home", "result", "fail");
            }
            android.util.Log.w("GenTV.Guard", "Home after boot was refused");
            return false;
        }
    }

    static void homeVisible(Context context, boolean visible) {
        if (!enabled(context)) return;
        if (visible) {
            String verifiedSource = pendingReturn.consume(SystemClock.elapsedRealtime());
            if (verifiedSource != null) {
                ProductEvents.send(context, "desktop_guard", "action", "return_verified", "source", verifiedSource);
            }
        }
        SharedPreferences.Editor change = prefs(context).edit().putBoolean("home_visible", visible)
                .putString("visible_boot", boot(context)).putLong("visible_at", SystemClock.elapsedRealtime());
        // A fulfilled request must not reopen Home after the user has subsequently entered another app.
        if (visible) change.remove("home_request_at").remove("home_request_boot").remove("visit_package");
        // Runs in onResume and onPause: waiting for a slow disk here froze Home until Android reported an ANR.
        change.apply();
    }

    static boolean homeVisibleThisBoot(Context context) {
        String currentBoot = boot(context);
        SharedPreferences state = prefs(context);
        return !"unknown".equals(currentBoot) && state.getBoolean("home_visible", false)
                && currentBoot.equals(state.getString("visible_boot", ""));
    }
    static void recoverHome(AccessibilityService service) {
        SharedPreferences state = prefs(service);
        String currentBoot = boot(service);
        boolean recentRequest = DesktopGuardPolicy.pendingHomeReturn(enabled(service), interactive(service), unlocked(service),
                !"unknown".equals(currentBoot) && currentBoot.equals(state.getString("home_request_boot", "")),
                SystemClock.elapsedRealtime() - state.getLong("home_request_at", -1));
        if (recentRequest || DesktopGuardPolicy.recover(enabled(service), interactive(service), unlocked(service), state.getBoolean("home_visible", false),
                !"unknown".equals(currentBoot) && currentBoot.equals(state.getString("visible_boot", "")), SystemClock.elapsedRealtime() - state.getLong("visible_at", -1))) {
            // Consume before launching: a firmware rejection must not create an endless resurrection loop.
            state.edit().putBoolean("home_visible", false).remove("home_request_at").remove("home_request_boot").commit();
            try {
                service.startActivity(new Intent(service, MainActivity.class).setAction(HomeKeyService.ACTION_RETURN_HOME)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
                noteReturnDispatched("recover_home");
                ProductEvents.send(service, "desktop_guard", "action", "recover_home", "result", "requested");
            } catch (RuntimeException unavailable) {
                ProductEvents.send(service, "desktop_guard", "action", "recover_home", "result", "fail");
                android.util.Log.w("GenTV.Guard", "Home recovery was refused");
            }
        }
    }

    /** A number that stays the same until the next boot, or -1. */
    static int bootNumber(Context context) {
        String id = boot(context);
        return "unknown".equals(id) ? -1 : id.hashCode() & Integer.MAX_VALUE;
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
