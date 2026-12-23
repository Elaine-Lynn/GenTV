package com.gentv.tv;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.XmlResourceParser;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.xmlpull.v1.XmlPullParser;

/**
 * The Home activities in an installed app's own manifest. Some firmware (Dangbei X5 and H3) leaves installed launchers
 * out of every answer about Home, so Android can't tell that Aerial is one while it takes the screen at boot.
 */
final class DeclaredHomes {
    private static final String ANDROID = "http://schemas.android.com/apk/res/android";
    private static final Map<String, Set<ComponentName>> known = new HashMap<>();
    private DeclaredHomes() { }

    /** Empty for a firmware app: those are always listed. Read once per installed version. */
    static synchronized Set<ComponentName> of(Context context, String pkg) {
        try {
            PackageManager packages = context.getPackageManager();
            ApplicationInfo app = packages.getApplicationInfo(pkg, 0);
            if ((app.flags & ApplicationInfo.FLAG_SYSTEM) != 0) return Collections.emptySet();
            String key = pkg + "@" + packages.getPackageInfo(pkg, 0).lastUpdateTime;
            Set<ComponentName> homes = known.get(key);
            if (homes == null) {
                XmlResourceParser manifest = context.createPackageContext(pkg, 0).getAssets()
                        .openXmlResourceParser("AndroidManifest.xml");
                try {
                    homes = read(manifest, pkg);
                } finally {
                    manifest.close();   // no AutoCloseable before Android 4.4
                }
                known.put(key, homes);
            }
            return homes;
        } catch (Exception unreadable) {
            return Collections.emptySet();
        }
    }

    static Set<ComponentName> read(XmlPullParser manifest, String pkg) throws Exception {
        Set<ComponentName> homes = new HashSet<>();
        String name = null, target = null;
        for (int event = manifest.getEventType(); event != XmlPullParser.END_DOCUMENT; event = manifest.next()) {
            if (event != XmlPullParser.START_TAG) continue;
            String tag = manifest.getName();
            if ("manifest".equals(tag) && !pkg.equals(manifest.getAttributeValue(null, "package"))) return homes;
            if ("activity".equals(tag) || "activity-alias".equals(tag)) {
                name = manifest.getAttributeValue(ANDROID, "name");
                target = manifest.getAttributeValue(ANDROID, "targetActivity");
            } else if ("service".equals(tag) || "receiver".equals(tag) || "provider".equals(tag)) {
                name = null;
                target = null;
            } else if ("category".equals(tag) && name != null
                    && Intent.CATEGORY_HOME.equals(manifest.getAttributeValue(ANDROID, "name"))) {
                homes.add(new ComponentName(pkg, className(pkg, name)));
                if (target != null) homes.add(new ComponentName(pkg, className(pkg, target)));
            }
        }
        return homes;
    }

    static String className(String pkg, String name) {
        return name.startsWith(".") ? pkg + name : name.indexOf('.') < 0 ? pkg + "." + name : name;
    }
}
