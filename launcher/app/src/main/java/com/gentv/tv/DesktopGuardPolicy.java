package com.gentv.tv;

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
    static boolean redirect(boolean enabled, boolean interactive, boolean stockHome, boolean intentionalVisit,
                            long now, long previous) {
        return enabled && interactive && stockHome && !intentionalVisit && now >= previous
                && (previous == 0 || now - previous >= 1000);
    }

    static boolean recover(boolean enabled, boolean interactive, boolean unlocked, boolean wasHome,
                           boolean sameBoot, long age) {
        return enabled && interactive && unlocked && wasHome && sameBoot && age >= 0;
    }
}
