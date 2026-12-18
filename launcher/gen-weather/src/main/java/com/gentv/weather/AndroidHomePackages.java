package com.gentv.weather;

import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import java.util.ArrayList;
import java.util.List;

final class AndroidHomePackages implements HomeHostTrust.PackageQuery {
    private final PackageManager pm;

    AndroidHomePackages(PackageManager pm) {
        this.pm = pm;
    }

    @Override
    public String[] packagesForUid(int uid) {
        return pm.getPackagesForUid(uid);
    }

    @Override
    public HomeHostTrust.PackageState packageState(String packageName) {
        try {
            PackageInfo caller = pm.getPackageInfo(packageName, 0);
            ApplicationInfo app = caller.applicationInfo;
            return app == null ? null : new HomeHostTrust.PackageState(app.uid, app.enabled, caller.sharedUserId);
        } catch (PackageManager.NameNotFoundException ignored) {
            return null;
        }
    }

    @Override
    public List<HomeHostTrust.HomeActivity> enabledHomeActivities() {
        // Flags 0 excludes disabled components and includes non-default Home candidates.
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        List<HomeHostTrust.HomeActivity> activities = new ArrayList<>();
        for (ResolveInfo match : pm.queryIntentActivities(home, 0)) {
            ActivityInfo activity = match.activityInfo;
            if (activity != null && activity.applicationInfo != null) {
                activities.add(new HomeHostTrust.HomeActivity(
                        activity.packageName, activity.applicationInfo.uid, activity.exported));
            }
        }
        return activities;
    }
}
