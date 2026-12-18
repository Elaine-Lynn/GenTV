package com.gentv.tv;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.ComponentInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.os.SystemClock;
import android.util.Log;
import android.widget.Toast;
import java.lang.ref.WeakReference;
import java.util.function.Consumer;
import java.util.*;

/** Opens firmware settings through the standard or vendor entry points. */
final class SystemSettings {
    private static final String TAG = "GenTV.SystemSettings";
    static final String USAGE_ACCESS = "android.settings.USAGE_ACCESS_SETTINGS";
    static final String NOTIFICATION_ACCESS = "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS";
    private static final Map<Context, SettingsFallback<Intent>> PENDING = new WeakHashMap<>();
    // Only the latest network launch on the affected firmware may claim a guarded Home return.
    private static WeakReference<Context> networkOwner = new WeakReference<>(null);

    private SystemSettings() {}

    static void open(Context context, String action) {
        open(context, action, target -> {
            if (!(context instanceof Activity)) target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            DesktopGuard.allowIntent(context, target);
            context.startActivity(target);
        });
    }

    static void open(Context context, String action, Consumer<Intent> start) {
        cancelNetworkReturn();
        PENDING.remove(context);
        Consumer<Intent> tracked = target -> {
            start.accept(target);
            ActivityInfo info = resolve(context, target);
            if (Settings.ACTION_SETTINGS.equals(action) && info != null
                    && "com.xiaomi.mitv.settings".equals(info.packageName)) {
                PENDING.put(context, new SettingsFallback<>(Collections.singletonList(
                        new Intent("com.xiaomi.intent.action.show.globalsetting").setPackage(info.packageName)),
                        SystemClock.uptimeMillis()));
            }
        };
        if (DeviceNativeRoutes.openSettings(context, action, tracked)
                || tryLaunch(context, new Intent(action), tracked)) return;
        for (String value : context.getResources().getStringArray(R.array.settings_fallback_components)) {
            ComponentName component = ComponentName.unflattenFromString(value);
            if (component != null && tryLaunch(context, new Intent().setComponent(component), tracked)) return;
        }
        if (!Settings.ACTION_SETTINGS.equals(action)
                && (DeviceNativeRoutes.openSettings(context, Settings.ACTION_SETTINGS, tracked)
                || tryLaunch(context, new Intent(Settings.ACTION_SETTINGS), tracked))) return;
        Toast.makeText(context, R.string.not_available, Toast.LENGTH_SHORT).show();
    }

    static boolean tryLaunch(Context context, Intent target, Consumer<Intent> start) {
        return tryActivity(context, target, start, false);
    }

    static boolean trySystemActivity(Context context, Intent target, Consumer<Intent> start) {
        return tryActivity(context, target, start, true);
    }

    static ActivityInfo systemActivity(Context context, Intent target) {
        ActivityInfo info = resolve(context, target);
        return blockedBy(context, info, info == null ? null : info.permission, true) == null ? info : null;
    }

    static boolean openNetworkCandidates(Context context, Consumer<Intent> start, List<Intent> candidates) {
        List<Intent> pages = new ArrayList<>();
        Set<ComponentName> seen = new HashSet<>();
        for (Intent candidate : candidates) {
            ActivityInfo info = systemActivity(context, candidate);
            if (info == null) continue;
            ComponentName component = new ComponentName(info.packageName, info.name);
            if (seen.add(component)) pages.add(new Intent(candidate).setComponent(component));
        }
        for (int index = 0; index < pages.size(); index++) {
            long launchedAt = SystemClock.uptimeMillis();
            if (!trySystemActivity(context, pages.get(index), start)) continue;
            boolean watchStockHome = context instanceof Activity && DeviceNativeRoutes.brokenMiTvEthernet(
                    Build.DEVICE, Build.VERSION.INCREMENTAL, Build.VERSION.SDK_INT);
            PENDING.put(context, new SettingsFallback<>(pages.subList(index + 1, pages.size()),
                    launchedAt, watchStockHome));
            if (watchStockHome) networkOwner = new WeakReference<>(context);
            return true;
        }
        return false;
    }

    static boolean watchingNetworkReturn(long eventAt) {
        SettingsFallback<Intent> pending = PENDING.get(networkOwner.get());
        long now = SystemClock.uptimeMillis();
        return pending != null && eventAt <= now && pending.acceptsStockHome(eventAt) && pending.acceptsStockHome(now);
    }

    static void stockHomeSeen(long eventAt) {
        SettingsFallback<Intent> pending = PENDING.get(networkOwner.get());
        if (pending != null) pending.stockHomeSeen(eventAt);
    }

    static void cancelNetworkReturn() {
        Context owner = networkOwner.get();
        if (owner != null) PENDING.remove(owner);
        networkOwner.clear();
    }

    /** The original Activity owns normal returns. Guarded returns can land on Home over the toolbox. */
    static boolean onResume(Context context) {
        SettingsFallback<Intent> pending = PENDING.get(context);
        Context owner = networkOwner.get();
        if (context instanceof MainActivity && owner != null && owner != context) {
            SettingsFallback<Intent> guarded = PENDING.get(owner);
            if (guarded != null && guarded.returningFromStockHome(SystemClock.uptimeMillis())) {
                PENDING.remove(owner);
                PENDING.put(context, pending = guarded);
                networkOwner = new WeakReference<>(context);
            }
        }
        if (pending == null) return false;
        if (networkOwner.get() == context && ChildLock.locked(context)) {
            cancelNetworkReturn();
            return false;
        }
        Intent next;
        while ((next = pending.next(SystemClock.uptimeMillis())) != null) {
            if ("com.xiaomi.intent.action.show.globalsetting".equals(next.getAction())) {
                PENDING.remove(context);
                return DeviceNativeRoutes.xiaomiSettingsPopup(context);
            }
            if (trySystemActivity(context, next, target -> {
                if (!(context instanceof Activity)) target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                DesktopGuard.allowIntent(context, target);
                context.startActivity(target);
            })) return true;
        }
        PENDING.remove(context);
        if (networkOwner.get() == context) networkOwner.clear();
        return false;
    }

    static boolean authorizationPage(String action) {
        return Settings.ACTION_HOME_SETTINGS.equals(action)
                || Settings.ACTION_ACCESSIBILITY_SETTINGS.equals(action)
                || USAGE_ACCESS.equals(action) || NOTIFICATION_ACCESS.equals(action);
    }

    private static boolean tryActivity(Context context, Intent target, Consumer<Intent> start, boolean systemOnly) {
        if (target == null) return false;
        ActivityInfo info = resolve(context, target);
        String route = target.getAction() + " " + (info == null
                ? target.getComponent() : info.packageName + "/" + info.name);
        String reason = blockedBy(context, info, info == null ? null : info.permission, systemOnly);
        if (reason != null) {
            Log.d(TAG, "Skipped " + route + ": " + reason);
            return false;
        }
        if (Settings.ACTION_SETTINGS.equals(target.getAction())
                && HaierYunOs.isSourcePage(new ComponentName(info.packageName, info.name))
                && HaierYunOs.matches(context)) return false;
        try {
            // Pin firmware and permission routes to the exact activity we checked.
            Intent launch = systemOnly ? new Intent(target).setComponent(new ComponentName(info.packageName, info.name))
                    : target;
            start.accept(launch);
            Log.i(TAG, "Activity start accepted " + route);
            return true;
        } catch (RuntimeException failure) {
            Log.w(TAG, "Activity launch failed " + route, failure);
            return false;
        }
    }

    static boolean canOpen(Context context, Intent intent) {
        ActivityInfo info = resolve(context, intent);
        return info != null && blockedBy(context, info, info.permission, false) == null;
    }

    private static ActivityInfo resolve(Context context, Intent intent) {
        try {
            PackageManager pm = context.getPackageManager();
            ComponentName component = intent.getComponent();
            if (component != null) {
                // An explicit Intent can resolve to its own ComponentName even when the activity is absent.
                return pm.getActivityInfo(component, 0);
            }
            ResolveInfo resolved = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY);
            return resolved == null ? null : resolved.activityInfo;
        } catch (PackageManager.NameNotFoundException missing) {
            return null;
        } catch (RuntimeException failure) {
            Log.w(TAG, "Could not check firmware settings entry " + intent.getAction() + " " + intent.getComponent(), failure);
            return null;
        }
    }

    static boolean isSystemComponent(ComponentInfo info) {
        return info != null && info.applicationInfo != null && !userInstalled(info.applicationInfo.flags);
    }

    static String blockedBy(Context context, ComponentInfo info, String permission, boolean systemOnly) {
        if (info == null) return "component missing";
        if (!isUsableSettingsActivity(info.name) || !info.enabled
                || info.applicationInfo == null || !info.applicationInfo.enabled) return "disabled or stub component";
        if (systemOnly && !isSystemComponent(info)) return "not a system component";
        if (context.getPackageName().equals(info.packageName)) return null;
        if (!info.exported) return "component is not exported";
        try {
            if (permission == null || permission.isEmpty()
                    || context.checkCallingOrSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) return null;
            return "launch permission denied";
        } catch (RuntimeException refused) {
            Log.w(TAG, "Could not check permissions for " + info.name, refused);
            return "permission check failed";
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
