package com.gentv.tv;

/** Decisions are separate from privileged Android settings and foreground activity launches. */
final class DesktopGuardPolicy {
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
