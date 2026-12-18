package com.gentv.tv;

/** A single current component, never a retained browsing history. Unknown/paused means no takeover. */
final class DesktopGuardUsageState {
    private long latest = -1;
    private String pkg, activity;

    void event(int type, long at, String packageName, String className, long now) {
        if ((type != 1 && type != 2) || at < latest || at > now + 5000
                || packageName == null || className == null) return;
        if (type == 1) {
            latest = at; pkg = packageName; activity = className;
        } else if (packageName.equals(pkg) && className.equals(activity)) {
            latest = at; pkg = null; activity = null;
        }
    }

    String packageName() { return pkg; }
    String className() { return activity; }

    long eventUptime(long wallNow, long uptimeNow) {
        long age = wallNow - latest;
        return pkg == null || age < 0 || age > SettingsFallback.STOCK_RETURN_MS ? -1 : uptimeNow - age;
    }
}
