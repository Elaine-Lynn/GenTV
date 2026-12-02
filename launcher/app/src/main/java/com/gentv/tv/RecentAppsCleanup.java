package com.gentv.tv;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.Settings;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One-shot, user-initiated closing of recent user apps through this TV's authorised local ADB. */
final class RecentAppsCleanup {
    private static final Pattern RECENT = Pattern.compile(
            "(?m)^\\s*\\*?\\s*Recent\\s+#\\d+:.*?\\bA=([A-Za-z_][A-Za-z0-9_.]+)(?=\\s|[}])");
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)+");
    private static final String CLOSED = "GENTV_RECENT_CLOSED";

    static final class App {
        final String packageName;
        final String label;

        App(String packageName, String label) {
            this.packageName = packageName;
            this.label = label;
        }
    }

    private RecentAppsCleanup() { }

    /** The recent-task dump is deliberately parsed only from task headers, never from nested activity lines. */
    static List<String> packages(String dump) {
        LinkedHashSet<String> packages = new LinkedHashSet<>();
        Matcher matcher = RECENT.matcher(dump);
        while (matcher.find() && packages.size() < 50) {
            String name = matcher.group(1);
            if (PACKAGE.matcher(name).matches()) packages.add(name);
        }
        return new ArrayList<>(packages);
    }

    static Set<String> runningPackages(String processList) {
        Set<String> running = new HashSet<>();
        for (String line : processList.split("\\r?\\n")) {
            String[] fields = line.trim().split("\\s+");
            if (fields.length < 2) continue;
            String name = fields[fields.length - 1].split(":", 2)[0];
            if (PACKAGE.matcher(name).matches()) running.add(name);
        }
        return running;
    }

    static boolean canClose(String packageName, String ownPackage, int flags,
                            Set<String> homes, Set<String> protectedPackages) {
        return PACKAGE.matcher(packageName).matches()
                && !packageName.equals(ownPackage)
                && !homes.contains(packageName)
                && !protectedPackages.contains(packageName)
                // System, updated-system and persistent processes include TV inputs, vendor controls and Settings.
                && (flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
                        | ApplicationInfo.FLAG_PERSISTENT)) == 0;
    }

    static List<App> list(Context context, LocalAdbConnection adb) throws Exception {
        String dump = adb.shell("dumpsys activity recents");
        if (dump.isEmpty() || dump.startsWith("Error") || dump.contains("Can't find service"))
            throw new IOException("Recent tasks unavailable");
        String processes = adb.shell("ps");
        if (processes.isEmpty()) throw new IOException("Process list unavailable");
        Set<String> running = runningPackages(processes);
        PackageManager manager = context.getPackageManager();
        Set<String> homes = new HashSet<>();
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        for (ResolveInfo info : manager.queryIntentActivities(home, 0)) {
            if (info.activityInfo != null) homes.add(info.activityInfo.packageName);
        }
        Set<String> protectedPackages = new HashSet<>();
        protectedPackages.add("com.android.systemui");
        String keyboard = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        if (keyboard != null && keyboard.contains("/")) protectedPackages.add(keyboard.substring(0, keyboard.indexOf('/')));
        String services = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (services != null) {
            for (String service : services.split(":")) {
                int slash = service.indexOf('/');
                if (slash > 0) protectedPackages.add(service.substring(0, slash));
            }
        }
        List<App> result = new ArrayList<>();
        for (String packageName : packages(dump)) {
            if (!running.contains(packageName)) continue;
            try {
                ApplicationInfo info = manager.getApplicationInfo(packageName, 0);
                if (!canClose(packageName, context.getPackageName(), info.flags, homes, protectedPackages)) continue;
                CharSequence label = manager.getApplicationLabel(info);
                result.add(new App(packageName, label == null ? packageName : label.toString()));
            } catch (PackageManager.NameNotFoundException ignored) {
                // A removed app can leave a stale task behind; never issue a shell command for it.
            }
        }
        return Collections.unmodifiableList(result);
    }

    static int close(Context context, LocalAdbConnection adb, List<App> apps) throws IOException {
        int closed = 0;
        for (App app : apps) {
            // Re-check the installed package and its flags immediately before the destructive command.
            try {
                ApplicationInfo info = context.getPackageManager().getApplicationInfo(app.packageName, 0);
                if (info == null || (info.flags & (ApplicationInfo.FLAG_SYSTEM
                        | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP | ApplicationInfo.FLAG_PERSISTENT)) != 0
                        || app.packageName.equals(context.getPackageName())) continue;
            } catch (PackageManager.NameNotFoundException ignored) { continue; }
            if (!PACKAGE.matcher(app.packageName).matches()) continue;
            String response = adb.shell("am force-stop " + app.packageName + " && echo " + CLOSED);
            if (!response.endsWith(CLOSED)) throw new IOException("App close failed");
            closed++;
        }
        return closed;
    }

    static LocalAdbConnection connect(Context context, int port) throws Exception {
        if (port < 1 || port > 65535) throw new IOException("ADB port unavailable");
        LocalAdbConnection adb = new LocalAdbConnection();
        try {
            adb.connect(port, LocalAdbIdentity.key(context));
            if (!MemoryCleanup.adbShell(adb.shell("id -u"))) throw new IOException("Not the TV's ADB shell");
            return adb;
        } catch (Exception failure) {
            adb.close();
            throw failure;
        }
    }
}
