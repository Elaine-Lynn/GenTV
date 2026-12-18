package com.gentv.weather;

import java.util.List;

/** Checks desktop eligibility for public GHCP content. Private content needs separate authorization. */
final class HomeHostTrust {
    private HomeHostTrust() {}

    interface PackageQuery {
        String[] packagesForUid(int uid);
        PackageState packageState(String packageName);
        List<HomeActivity> homeActivities(HomeCategory category);
        ComponentState componentState(HomeActivity activity);
    }

    enum HomeCategory {
        HOME("android.intent.category.HOME"),
        COMMON_HOME("android.intent.category.COMMON_HOME"),
        HOME_CC("android.intent.category.HOME.CC");

        final String intentCategory;

        HomeCategory(String intentCategory) {
            this.intentCategory = intentCategory;
        }
    }

    enum ComponentState { DEFAULT, ENABLED, DISABLED }

    record PackageState(boolean enabled, String sharedUserId) {}
    record HomeActivity(String packageName, String name, boolean exported, boolean enabled) {}

    static String resolveTrustedHostPackage(PackageQuery query, int callingUid) {
        if (callingUid <= 0) return null;
        try {
            String[] packages = query.packagesForUid(callingUid);
            if (packages == null || packages.length != 1) return null;

            String callerPackage = packages[0];
            if (callerPackage == null || callerPackage.isEmpty()) return null;
            PackageState caller = query.packageState(callerPackage);
            if (caller == null || caller.sharedUserId() != null || !caller.enabled()) {
                return null;
            }
            if ("com.gentv.tv".equals(callerPackage)) return callerPackage;

            for (HomeCategory category : HomeCategory.values()) {
                for (HomeActivity activity : query.homeActivities(category)) {
                    if (!activity.exported() || !callerPackage.equals(activity.packageName())) continue;
                    ComponentState state = query.componentState(activity);
                    if (state == ComponentState.ENABLED || (state == ComponentState.DEFAULT && activity.enabled())) {
                        return callerPackage;
                    }
                }
            }
        } catch (SecurityException ignored) {
            // Package information could not be inspected.
        }
        return null;
    }
}
