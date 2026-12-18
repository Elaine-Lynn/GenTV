package com.gentv.weather;

import android.content.ComponentName;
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
            return app == null ? null : new HomeHostTrust.PackageState(app.enabled, caller.sharedUserId);
        } catch (PackageManager.NameNotFoundException ignored) {
            return null;
        }
    }

    @Override
    public List<HomeHostTrust.HomeActivity> homeActivities(HomeHostTrust.HomeCategory category) {
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(category.intentCategory);
        List<HomeHostTrust.HomeActivity> activities = new ArrayList<>();
        for (ResolveInfo match : pm.queryIntentActivities(home, 0)) {
            ActivityInfo activity = match.activityInfo;
            if (activity != null && activity.name != null) {
                activities.add(new HomeHostTrust.HomeActivity(
                        activity.packageName, activity.name, activity.exported, activity.enabled));
            }
        }
        return activities;
    }

    @Override
    public HomeHostTrust.ComponentState componentState(HomeHostTrust.HomeActivity activity) {
        ComponentName component = new ComponentName(activity.packageName(), activity.name());
        try {
            return switch (pm.getComponentEnabledSetting(component)) {
                case PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> HomeHostTrust.ComponentState.DEFAULT;
                case PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> HomeHostTrust.ComponentState.ENABLED;
                default -> HomeHostTrust.ComponentState.DISABLED;
            };
        } catch (IllegalArgumentException disappeared) {
            return HomeHostTrust.ComponentState.DISABLED;
        }
    }
}
