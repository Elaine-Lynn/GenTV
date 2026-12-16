package com.gentv.tv;

import java.util.Locale;

/** Decisions are separate from privileged Android settings and foreground activity launches. */
final class DesktopGuardPolicy {
    static boolean pendingHomeReturn(boolean enabled, boolean interactive, boolean unlocked, boolean sameBoot, long age) {
        // Firmware may defer notification-listener rebinding for about 11 seconds after clearing apps.
        return enabled && interactive && unlocked && sameBoot && age >= 0 && age <= 30_000;
    }
    static String stockHomeAlias(String pkg) {
        return "com.dangbei.leard.leradlauncher".equals(pkg)
                ? "com.dangbei.leard.leradlauncher.ui.main.MainActivity" : "";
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
                && (previous == 0 || now - previous >= 1000);
    }

    /**
     * Whether another app's Home activity counts as the stock Home the guard returns from: a firmware Home, the
     * default Home when it is not GenTV, and, once GenTV is the default Home, any other app's Home too (an installed
     * launcher such as Aerial can otherwise take over at boot or after the Home key).
     */
    static boolean homeTarget(boolean system, String defaultPackage, String homePackage, String ownPackage) {
        if (homePackage == null || homePackage.equals(ownPackage)) return false;
        return system || homePackage.equals(defaultPackage) || ownPackage.equals(defaultPackage);
    }

    static boolean recover(boolean enabled, boolean interactive, boolean unlocked, boolean wasHome,
                           boolean sameBoot, long age) {
        return enabled && interactive && unlocked && wasHome && sameBoot && age >= 0;
    }
}
