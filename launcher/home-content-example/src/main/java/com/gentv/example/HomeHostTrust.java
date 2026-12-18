package com.gentv.example;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

/** Checks desktop eligibility for public GHCP content. Private content needs separate authorization. */
final class HomeHostTrust {
    private HomeHostTrust() {}

    static String resolveTrustedHostPackage(Context context, int callingUid) {
        if (callingUid <= 0) return null;
        PackageManager pm = context.getPackageManager();
        try {
            String[] packages = pm.getPackagesForUid(callingUid);
            if (packages == null || packages.length != 1) return null;

            String callerPackage = packages[0];
            PackageInfo caller = pm.getPackageInfo(callerPackage, 0);
            ApplicationInfo app = caller.applicationInfo;
            if (caller.sharedUserId != null || app == null || !app.enabled || app.uid != callingUid) {
                return null;
            }

            // Flags 0 excludes disabled components and considers every matching Home activity.
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            for (ResolveInfo match : pm.queryIntentActivities(home, 0)) {
                ActivityInfo activity = match.activityInfo;
                if (activity != null && activity.exported && callerPackage.equals(activity.packageName)
                        && activity.applicationInfo != null && activity.applicationInfo.uid == callingUid) {
                    return callerPackage;
                }
            }
        } catch (PackageManager.NameNotFoundException | SecurityException ignored) {
            // The package was removed or could not be inspected.
        }
        return null;
    }
}
