package com.gentv.tv;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

/** Handles market://launch?id=<package> (Android TV Remote "launch app" by package name), which the
 *  stock launcher normally serves: opens the app's TV launch intent, then the phone launch intent. */
public class AppLaunchActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        CompatApi.releaseOrientation(this);
        super.onCreate(state);
        try {
            if (ChildLock.locked(this)) {
                startActivity(new Intent(this, MainActivity.class));
                return;
            }
            Uri data = getIntent().getData();
            // Only market://launch?id=… carries a query; an opaque market:launch… would make getQueryParameter throw.
            String pkg = data == null || !data.isHierarchical() ? null : data.getQueryParameter("id");
            if (pkg != null) {
                Intent launch = CompatApi.leanbackLaunch(getPackageManager(), pkg);
                if (launch == null) launch = getPackageManager().getLaunchIntentForPackage(pkg);
                if (launch != null) startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            }
        } catch (RuntimeException ignored) {   // ActivityNotFound, Security and anything a sender's intent provokes
        } finally {
            finish();
        }
    }
}
