package com.gentv.tv;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.util.Log;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Discovers source pickers exposed by older LeTV and MStar firmware without the TV input framework. */
final class FirmwareInputRoutes {
    static final String MSTAR_FOXCONN_PICKER =
            "com.mstar.tvsetting/com.foxconn.etvg.inputsource.FxcInputSourceActitvity";
    static final String MSTAR_SOURCE_LIST =
            "com.mstar.tvsetting/com.mstar.tvsetting.hotkey.InputSourceListViewActivity";

    private static final String TAG = "GenTV.DeviceRoutes";
    private static final String LETV_SOURCE = "com.letv.action.source";
    private static final String LETV_NEXT_SOURCE = "eui.intent.action.NEXT_SOURCE";
    private static final String MSTAR_INPUT_SOURCE = "com.mstar.tv.tvplayer.ui.intent.action.INPUT_SOURCE";
    private static final String MSTAR_SOURCE_INFO = "com.mstar.tv.tvplayer.ui.intent.action.SOURCE_INFO";
    private static final String LETV_MANAGER = "com.android.letvmanager";
    private static final String[] LETV_SOURCE_PACKAGES = {
        "com.stv.signalsourcemanager", "com.stv.signalsource", "com.letv.signalsource", "com.letv.signalsourcemanager"
    };
    private static final String[] LETV_MARKERS = {
        LETV_MANAGER, "com.stv.logreport", "com.stv.globalsetting", "com.stv.t2.globalsetting",
        "com.stv.signalsourcemanager"
    };

    enum LetvSource {
        NATIVE_PANEL(R.string.native_source_panel, null, null),
        HDMI_1(0, "HDMI 1", "HDMI 1"),
        HDMI_2(0, "HDMI 2", "HDMI 2"),
        HDMI_3(0, "HDMI 3", "HDMI 3"),
        AV(0, "AV", "Composite"),
        ANALOG_TV(R.string.source_analog_tv, null, "Analog TV"),
        DIGITAL_TV(R.string.source_digital_tv, null, "Digital TV");

        final int labelRes;
        final String label;
        final String port;

        LetvSource(int labelRes, String label, String port) {
            this.labelRes = labelRes;
            this.label = label;
            this.port = port;
        }
    }

    private final Context context;
    private final PackageManager packages;
    private final String ownPackage;
    private final Set<String> discovered = new LinkedHashSet<>();
    private Set<ComponentName> homes;
    private boolean checkedHomes;
    private List<String> firmwarePackages;

    FirmwareInputRoutes(Context context) {
        this.context = context;
        packages = context.getPackageManager();
        ownPackage = context.getPackageName();
    }

    static List<LetvSource> legacyLetvMenu(int sdk, BooleanSupplier canOpen) {
        return sdk >= 17 && sdk < 21 && canOpen.getAsBoolean()
                ? Arrays.asList(LetvSource.values()) : Collections.emptyList();
    }

    static void addLetvPort(String port, BiConsumer<String, String> putExtra) {
        if (port != null) putExtra.accept("extraPort", port);
    }

    boolean openLetvActivities(Consumer<Intent> start) {
        Predicate<Intent> launch = intent -> SystemSettings.trySystemActivity(context, intent, start);
        for (Intent action : Arrays.asList(new Intent(LETV_SOURCE), new Intent("com.letv.tv.action.SOURCE"),
                new Intent("com.stv.action.SOURCE"), new Intent(Intent.ACTION_VIEW, Uri.parse("letv://signalsource")))) {
            if (tryAction(action, launch, FirmwareInputRoutes::isLetvTarget)) return true;
        }
        for (String name : LETV_SOURCE_PACKAGES) {
            if (trySourcePackage(name, launch)) return true;
        }
        return false;
    }

    boolean openDiscoveredActivities(Consumer<Intent> start) {
        return tryDiscoveredActivities(intent -> SystemSettings.trySystemActivity(context, intent, start), name -> true);
    }

    private boolean tryDiscoveredActivities(Predicate<Intent> target, Predicate<String> acceptedPackage) {
        if (tryAction(new Intent(MSTAR_INPUT_SOURCE), target, FirmwareInputRoutes::isMstarPackage)) return true;
        for (String name : firmwarePackages()) {
            if (!acceptedPackage.test(name)) continue;
            if (hasSourceName(name, "") && trySourcePackage(name, target)) return true;
            if (tryNamedActivities(name, target)) return true;
        }
        return false;
    }

    boolean openSourceInfo(Consumer<Intent> start) {
        return tryAction(new Intent(MSTAR_SOURCE_INFO),
                intent -> SystemSettings.trySystemActivity(context, intent, start), name -> true);
    }

    /** The header probes the same MStar routes as the picker without starting an Activity. */
    boolean hasMstarInputPicker() {
        Predicate<Intent> available = intent -> SystemSettings.systemActivity(context, intent) != null;
        return available.test(DeviceNativeRoutes.main(MSTAR_FOXCONN_PICKER))
                || available.test(DeviceNativeRoutes.main(MSTAR_SOURCE_LIST))
                || tryDiscoveredActivities(available, FirmwareInputRoutes::isMstarPackage)
                || tryAction(new Intent(MSTAR_SOURCE_INFO), available, name -> true);
    }

    private boolean tryAction(Intent intent, Predicate<Intent> target, Predicate<String> acceptedPackage) {
        try {
            // The checked Activity is launched explicitly, so a vendor filter need not declare DEFAULT.
            for (ResolveInfo resolved : packages.queryIntentActivities(intent, 0)) {
                ActivityInfo info = resolved.activityInfo;
                if (info != null && acceptedPackage.test(info.packageName) && tryActivity(intent, info, target)) return true;
            }
        } catch (RuntimeException unavailable) {
            Log.d(TAG, "Could not query source action " + intent.getAction(), unavailable);
        }
        return false;
    }

    private boolean trySourcePackage(String name, Predicate<Intent> target) {
        if (tryPackageEntries(name, target)) return true;
        // Some signal managers expose their main Activity without advertising a launcher entry.
        return !"com.stv.signalsourcemanager".equals(name)
                && tryPackageEntry(new Intent().setClassName(name, name + ".MainActivity"), target);
    }

    private boolean tryPackageEntries(String name, Predicate<Intent> target) {
        try {
            Intent leanback = CompatApi.leanbackLaunch(packages, name);
            if (tryPackageEntry(leanback, target)) return true;
            Intent regular = packages.getLaunchIntentForPackage(name);
            return regular != null && (leanback == null || !regular.filterEquals(leanback))
                    && tryPackageEntry(regular, target);
        } catch (RuntimeException unavailable) {
            Log.d(TAG, "Could not query source launcher " + name, unavailable);
            return false;
        }
    }

    private boolean tryPackageEntry(Intent intent, Predicate<Intent> target) {
        if (intent == null || intent.getComponent() == null) return false;
        try {
            return tryActivity(intent, packages.getActivityInfo(intent.getComponent(), 0), target);
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            return false;
        }
    }

    private boolean tryNamedActivities(String packageName, Predicate<Intent> target) {
        try {
            ActivityInfo[] activities = packages.getPackageInfo(packageName, PackageManager.GET_ACTIVITIES).activities;
            if (activities == null) return false;
            for (ActivityInfo info : activities) {
                // A source package's launch entry was checked above. Its other classes still need a source name.
                if (hasSourceActivityName(packageName, info.name) && tryActivity(new Intent(), info, target)) return true;
            }
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            Log.d(TAG, "Could not inspect source package " + packageName, unavailable);
        }
        return false;
    }

    private boolean tryActivity(Intent intent, ActivityInfo info, Predicate<Intent> target) {
        ComponentName component = new ComponentName(info.packageName, info.name);
        Set<ComponentName> homeEntries = homeComponents();
        if (homeEntries == null) return false;
        boolean home = "com.stv.launcher/.activity.Launcher".equals(component.flattenToShortString())
                || homeEntries.contains(component) || (info.targetActivity != null
                && homeEntries.contains(new ComponentName(info.packageName, info.targetActivity)));
        if (!eligible(info, home)) return false;
        discovered.add(component.flattenToShortString());
        return target.test(new Intent(intent).setComponent(component));
    }

    private Set<ComponentName> homeComponents() {
        if (checkedHomes) return homes;
        checkedHomes = true;
        try {
            Set<ComponentName> entries = new HashSet<>();
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            for (ResolveInfo resolved : packages.queryIntentActivities(home, 0)) {
                ActivityInfo info = resolved.activityInfo;
                if (info == null) continue;
                entries.add(new ComponentName(info.packageName, info.name));
                if (info.targetActivity != null) entries.add(new ComponentName(info.packageName, info.targetActivity));
            }
            homes = entries;
        } catch (RuntimeException unavailable) {
            Log.d(TAG, "Could not query Home components", unavailable);
        }
        return homes;
    }

    boolean openLetvBroadcasts() {
        boolean confirmed = confirmedLetv(Build.MANUFACTURER, Build.BRAND, this::installedSystemPackage);
        List<String> candidates = firmwarePackages();
        if (confirmed || !candidates.isEmpty()) {
            Log.i(TAG, "Source firmware packages " + summarize(candidates) + ", callable activities " + summarize(discovered)
                    + ", LeTV firmware " + confirmed);
        }
        return tryLetvBroadcasts(() -> sendToManifestReceivers(LETV_SOURCE) || sendToManifestReceivers(LETV_NEXT_SOURCE),
                confirmed, candidates, this::sendToDynamicReceivers);
    }

    private boolean sendToManifestReceivers(String action) {
        Intent target = new Intent(action);
        try {
            for (ResolveInfo resolved : packages.queryBroadcastReceivers(target, 0)) {
                ActivityInfo info = resolved.activityInfo;
                if (info == null || !eligibleManifestReceiver(info.packageName, () -> eligible(info, false))) continue;
                Intent explicit = new Intent(target).setComponent(new ComponentName(info.packageName, info.name));
                DesktopGuard.allowIntent(context, explicit);
                if (send(explicit)) return true;
            }
        } catch (RuntimeException unavailable) {
            Log.d(TAG, "Could not query LeTV source receivers for " + action, unavailable);
        }
        return false;
    }

    private boolean sendToDynamicReceivers(String packageName) {
        // Registered receivers are invisible to PackageManager. Scope delivery to a checked system package.
        return installedSystemPackage(packageName) && send(new Intent(LETV_SOURCE).setPackage(packageName));
    }

    private boolean send(Intent target) {
        try {
            context.sendBroadcast(target);
            Log.i(TAG, "LeTV source broadcast dispatched " + target.getAction() + " "
                    + (target.getComponent() == null ? target.getPackage() : target.getComponent()));
            return true;
        } catch (RuntimeException unavailable) {
            Log.w(TAG, "LeTV source broadcast rejected " + target.getAction(), unavailable);
            return false;
        }
    }

    private boolean eligible(ActivityInfo info, boolean home) {
        return eligibleComponent(ownPackage, info.packageName, home, info.exported,
                SystemSettings.isSystemComponent(info),
                () -> SystemSettings.blockedBy(context, info, info.permission, true) == null);
    }

    private boolean installedSystemPackage(String name) {
        if (ownPackage.equals(name)) return false;
        try {
            ApplicationInfo app = packages.getApplicationInfo(name, 0);
            return app.enabled && !SystemSettings.userInstalled(app.flags);
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            return false;
        }
    }

    private List<String> firmwarePackages() {
        if (firmwarePackages != null) return firmwarePackages;
        firmwarePackages = new ArrayList<>();
        try {
            for (ApplicationInfo app : packages.getInstalledApplications(0)) {
                String name = app.packageName;
                if ((isLetvTarget(name) || isMstarPackage(name)) && !ownPackage.equals(name) && app.enabled
                        && !SystemSettings.userInstalled(app.flags)) firmwarePackages.add(name);
            }
        } catch (RuntimeException unavailable) {
            Log.d(TAG, "Could not list firmware source packages", unavailable);
        }
        Collections.sort(firmwarePackages);
        return firmwarePackages;
    }

    static boolean eligibleComponent(String ownPackage, String packageName, boolean home, boolean exported,
                                     boolean system, BooleanSupplier callable) {
        return !ownPackage.equals(packageName) && !home && exported && system && callable.getAsBoolean();
    }

    static boolean eligibleManifestReceiver(String packageName, BooleanSupplier callable) {
        return isLetvPackage(packageName) && callable.getAsBoolean();
    }

    static boolean hasSourceName(String packageName, String className) {
        String name = (packageName + "/" + className).toLowerCase(Locale.ROOT);
        return name.contains("signalsource") || name.contains("inputsource");
    }

    static boolean hasSourceActivityName(String packageName, String className) {
        String prefix = packageName + ".";
        return hasSourceName("", className.startsWith(prefix) ? className.substring(prefix.length()) : className);
    }

    static boolean confirmedLetv(String manufacturer, String brand, Predicate<String> installedSystemPackage) {
        if (letvBrand(manufacturer) || letvBrand(brand)) return true;
        for (String marker : LETV_MARKERS) if (installedSystemPackage.test(marker)) return true;
        return false;
    }

    static boolean tryLetvBroadcasts(BooleanSupplier manifest, boolean confirmed, List<String> systemPackages,
                                    Predicate<String> sendDynamic) {
        if (manifest.getAsBoolean()) return true;
        if (!confirmed) return false;
        boolean dispatched = false;
        for (String name : systemPackages) {
            if (isLetvTarget(name) && sendDynamic.test(name)) dispatched = true;
        }
        return dispatched;
    }

    private static boolean letvBrand(String value) {
        if (value == null) return false;
        String name = value.toLowerCase(Locale.ROOT);
        return name.contains("letv") || name.contains("leeco");
    }

    private static boolean isLetvPackage(String name) {
        return name.startsWith("com.stv.") || name.startsWith("com.letv.");
    }

    private static boolean isLetvTarget(String name) {
        return isLetvPackage(name) || LETV_MANAGER.equals(name);
    }

    private static boolean isMstarPackage(String name) {
        return name.startsWith("com.mstar.");
    }

    private static List<String> summarize(Iterable<String> values) {
        List<String> summary = new ArrayList<>();
        for (String value : values) {
            if (summary.size() == 12) {
                summary.add("…");
                break;
            }
            summary.add(value);
        }
        return summary;
    }
}
