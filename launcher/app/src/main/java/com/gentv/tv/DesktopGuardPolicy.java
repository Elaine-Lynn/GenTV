package com.gentv.tv;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Decisions are separate from privileged Android settings and foreground activity launches. */
final class DesktopGuardPolicy {
    static boolean pendingHomeReturn(boolean enabled, boolean interactive, boolean unlocked, boolean sameBoot, long age) {
        // Firmware may defer notification-listener rebinding for about 11 seconds after clearing apps.
        return enabled && interactive && unlocked && sameBoot && age >= 0 && age <= 30_000;
    }
    /** The screen a firmware Home hands over to at once, where that is not the one declared as Home; else "". */
    static String stockHomeAlias(String pkg) {
        if ("com.dangbei.leard.leradlauncher".equals(pkg)) return "com.dangbei.leard.leradlauncher.ui.main.MainActivity";
        if ("com.ktcp.launcher".equals(pkg)) return "com.ktcp.launcher.activity.LauncherHomeSingleTaskActivity";
        return "";
    }
    /** Firmware Homes that are not declared as Android Homes: the TV's own key handling opens them by name (Coocaa). */
    static final String[][] UNDECLARED_HOMES = {
            {"com.tianci.movieplatform", "com.coocaa.homepage.vast.HomePageActivity"},
            {"com.tianci.movieplatform", "com.ccos.cooui.movieplatform.MainActivity"}};

    /** How long after another app's Home came to the front its next screen still counts as part of that Home. */
    static final long HAND_OVER_MS = 3000;

    /** Whether this package's Home was in front so recently that its new screen is what that Home opened. */
    static boolean handedOver(String pkg, String homePackage, long sinceHome) {
        return !homePackage.isEmpty() && homePackage.equals(pkg) && sinceHome >= 0 && sinceHome < HAND_OVER_MS;
    }

    static boolean firmwareSetup(int priority, String packageName, String activity) {
        if (priority <= 0) return false;
        String name = (packageName + "/" + activity).toLowerCase(Locale.ROOT);
        return name.contains("setup") || name.contains("provision");
    }
    static boolean sonyTvInput(String manufacturer, CharSequence packageName) {
        return "sony".equalsIgnoreCase(manufacturer) && packageName != null
                && "com.sony.dtv.tvx".contentEquals(packageName);
    }
    static boolean redirect(boolean enabled, boolean interactive, boolean stockHome, boolean intentionalVisit,
                            long now, long previous) {
        return enabled && interactive && stockHome && !intentionalVisit && now >= previous
                && (previous == 0 || now - previous >= RETURN_INTERVAL_MS);
    }

    /** Returns closer together than this are one: a Home reports several windows while it opens. */
    static final long RETURN_INTERVAL_MS = 1000;

    /** A launcher that opened itself right after a return sends no further window event, so it is looked at again. */
    static long retryAfter(long now, long previous) {
        return previous == 0 || now < previous ? 0 : Math.max(0, previous + RETURN_INTERVAL_MS - now);
    }

    /** How soon after a Home broadcast GenTV opens. */
    static final long HOME_DELAY_MS = 250, HOME_DELAY_REPEATED_MS = 1800;

    /**
     * Another launcher's guard may press Home by itself again when Android's chooser gives way to GenTV, every half
     * second and without end. It only looks for 1.5 s after a press, so where one is running and Android shows its
     * chooser (contested) GenTV answers later than that; so it does for a press that quickly follows another.
     */
    static long homeDelay(long sincePreviousBroadcast, boolean contested) {
        return contested || sincePreviousBroadcast >= 0 && sincePreviousBroadcast < 1500 ? HOME_DELAY_REPEATED_MS : HOME_DELAY_MS;
    }

    /** Home resolves to something that is no launcher: the chooser Android shows while there is no default Home. */
    static boolean choosing(String defaultActivity, Set<String> homeActivities, String ownPackage) {
        return !defaultActivity.isEmpty() && !defaultActivity.startsWith(ownPackage + "/") && !homeActivities.contains(defaultActivity);
    }

    /**
     * Whether another app's Home activity always counts as a Home the guard returns from: a firmware Home, the
     * default Home when it is not GenTV, any other app's Home while GenTV is the default Home or there is no
     * default at all (choosing), and a launcher whose own guard is running (rival): it takes the Home key first and
     * opens itself, and on some firmware this service then never sees the key. An installed launcher such as Aerial
     * also opens itself at boot, whoever is the default; without a guard of its own it counts only then
     * (DesktopGuardTargets.contains).
     */
    static boolean homeTarget(boolean system, String defaultPackage, String homePackage, String ownPackage,
                              boolean choosing, boolean rival) {
        if (homePackage == null || homePackage.equals(ownPackage)) return false;
        return system || choosing || rival || homePackage.equals(defaultPackage) || ownPackage.equals(defaultPackage);
    }

    /** Packages in Android's list of enabled accessibility services ("pkg/class:pkg/class"). */
    static Set<String> servicePackages(String enabledServices) {
        Set<String> packages = new HashSet<>();
        if (enabledServices != null) for (String entry : enabledServices.split(":")) {
            int slash = entry.indexOf('/');
            if (slash > 0) packages.add(entry.substring(0, slash));
        }
        return packages;
    }

    static boolean recover(boolean enabled, boolean interactive, boolean unlocked, boolean wasHome,
                           boolean sameBoot, long age) {
        return enabled && interactive && unlocked && wasHome && sameBoot && age >= 0;
    }
}
