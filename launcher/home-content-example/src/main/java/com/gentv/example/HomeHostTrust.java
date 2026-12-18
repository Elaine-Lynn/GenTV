package com.gentv.example;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

/** Checks desktop eligibility for public GHCP content. Private content needs separate authorization. */
final class HomeHostTrust {
    private static final String[] HOME_CATEGORIES = {
            Intent.CATEGORY_HOME,
            "android.intent.category.COMMON_HOME",
            "android.intent.category.HOME.CC"
    };

    private HomeHostTrust() {}

    static String resolveTrustedHostPackage(Context context, int callingUid) {
        if (callingUid <= 0) return null;
        PackageManager pm = context.getPackageManager();
        try {
            String[] packages = pm.getPackagesForUid(callingUid);
            if (packages == null || packages.length != 1) return null;

            String callerPackage = packages[0];
            if (callerPackage == null || callerPackage.isEmpty()) return null;
            PackageInfo caller = pm.getPackageInfo(callerPackage, 0);
            ApplicationInfo app = caller.applicationInfo;
            if (caller.sharedUserId != null || app == null || !app.enabled) {
                return null;
            }
            if ("com.gentv.tv".equals(callerPackage)) return callerPackage;

            for (String category : HOME_CATEGORIES) {
                Intent home = new Intent(Intent.ACTION_MAIN).addCategory(category);
                for (ResolveInfo match : pm.queryIntentActivities(home, 0)) {
                    ActivityInfo activity = match.activityInfo;
                    if (activity != null && activity.name != null && activity.exported
                            && callerPackage.equals(activity.packageName) && enabled(pm, activity)) {
                        return callerPackage;
                    }
                }
            }
        } catch (PackageManager.NameNotFoundException | SecurityException ignored) {
            // The package was removed or could not be inspected.
        }
        return null;
    }

    private static boolean enabled(PackageManager pm, ActivityInfo activity) {
        try {
            int state = pm.getComponentEnabledSetting(new ComponentName(activity.packageName, activity.name));
            return state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    || (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && activity.enabled);
        } catch (IllegalArgumentException disappeared) {
            return false;
        }
    }
}
