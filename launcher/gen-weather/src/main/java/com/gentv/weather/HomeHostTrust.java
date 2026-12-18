package com.gentv.weather;

import java.util.List;

/** Checks desktop eligibility for public GHCP content. Private content needs separate authorization. */
final class HomeHostTrust {
    private HomeHostTrust() {}

    interface PackageQuery {
        String[] packagesForUid(int uid);
        PackageState packageState(String packageName);
        List<HomeActivity> enabledHomeActivities();
    }

    record PackageState(int uid, boolean enabled, String sharedUserId) {}
    record HomeActivity(String packageName, int uid, boolean exported) {}

    static String resolveTrustedHostPackage(PackageQuery query, int callingUid) {
        if (callingUid <= 0) return null;
        try {
            String[] packages = query.packagesForUid(callingUid);
            if (packages == null || packages.length != 1) return null;

            String callerPackage = packages[0];
            PackageState caller = query.packageState(callerPackage);
            if (caller == null || caller.sharedUserId() != null || !caller.enabled() || caller.uid() != callingUid) {
                return null;
            }

            for (HomeActivity activity : query.enabledHomeActivities()) {
                if (activity.exported() && callerPackage.equals(activity.packageName()) && activity.uid() == callingUid) {
                    return callerPackage;
                }
            }
        } catch (SecurityException ignored) {
            // Package information could not be inspected.
        }
        return null;
    }
}
