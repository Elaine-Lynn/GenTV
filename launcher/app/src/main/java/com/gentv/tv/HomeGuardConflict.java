package com.gentv.tv;

import android.Manifest;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.accessibility.AccessibilityManager;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Offers an explicit handover from another user-installed Home app's enabled accessibility service. */
final class HomeGuardConflict {
    private static final String ACCESSIBILITY_LIST = "enabled_accessibility_services";

    static final class Candidate {
        final String packageName, service, appName, serviceName;
        final boolean securePermission;
        Candidate(String packageName, String service, String appName, String serviceName, boolean securePermission) {
            this.packageName = packageName;
            this.service = service;
            this.appName = appName;
            this.serviceName = serviceName;
            this.securePermission = securePermission;
        }
    }

    enum Result { DONE, ALREADY_OFF, UNAVAILABLE, FAILED }
    interface Callback { void finished(Result result); }

    private HomeGuardConflict() {}

    /** Number of distinct conflicting launcher packages represented by the found services. */
    static int distinctPackageCount(List<Candidate> candidates) {
        if (candidates == null || candidates.isEmpty()) return 0;
        Set<String> packages = new HashSet<>();
        for (Candidate candidate : candidates) {
            if (candidate != null && candidate.packageName != null && !candidate.packageName.isEmpty()) {
                packages.add(candidate.packageName);
            }
        }
        return packages.size();
    }

    static String enabledServices(Context context) {
        return Settings.Secure.getString(context.getContentResolver(), ACCESSIBILITY_LIST);
    }

    private static boolean stillEnabled(Context context, Candidate candidate) {
        for (Candidate current : find(context, enabledServices(context))) {
            if (current.packageName.equals(candidate.packageName)
                    && canonical(current.service).equals(canonical(candidate.service))) return true;
        }
        return false;
    }

    static List<Candidate> find(Context context, String enabledServices) {
        if (android.os.Build.VERSION.SDK_INT < 18) return Collections.emptyList();
        PackageManager pm = context.getPackageManager();
        Set<String> homes = new HashSet<>();
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        for (ResolveInfo match : pm.queryIntentActivities(home, 0)) {
            if (match.activityInfo != null && !context.getPackageName().equals(match.activityInfo.packageName))
                homes.add(match.activityInfo.packageName);
        }
        AccessibilityManager manager = (AccessibilityManager) context.getSystemService(Context.ACCESSIBILITY_SERVICE);
        if (manager == null) return Collections.emptyList();
        List<Candidate> conflicts = new ArrayList<>();
        for (AccessibilityServiceInfo service : manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
            ResolveInfo resolve = service.getResolveInfo();
            if (resolve == null || resolve.serviceInfo == null) continue;
            String pkg = resolve.serviceInfo.packageName;
            if (!homes.contains(pkg)) continue;
            ApplicationInfo app = resolve.serviceInfo.applicationInfo;
            if (app == null || (app.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;
            String id = service.getId();
            if (id == null || !containsService(enabledServices, id))
                continue;
            conflicts.add(new Candidate(pkg, id, pm.getApplicationLabel(app).toString(),
                    resolve.serviceInfo.loadLabel(pm).toString(),
                    pm.checkPermission(Manifest.permission.WRITE_SECURE_SETTINGS, pkg) == PackageManager.PERMISSION_GRANTED));
        }
        Collections.sort(conflicts, (left, right) -> left.appName.compareToIgnoreCase(right.appName));
        return conflicts;
    }

    static void disable(Context context, Candidate candidate, Callback callback) {
        Context app = context.getApplicationContext();
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            Result result;
            try {
                result = stillEnabled(app, candidate) ? disableWithAdb(app, candidate) : Result.ALREADY_OFF;
            } catch (RuntimeException unavailable) {
                result = Result.FAILED;
            }
            Result completed = result;
            main.post(() -> callback.finished(completed));
        }, "GenTVHomeConflict").start();
    }

    private static Result disableWithAdb(Context app, Candidate candidate) {
        int port = ChildLocalAdb.reportedPort();
        if (port == 0) return Result.UNAVAILABLE;
        PackageManager pm = app.getPackageManager();
        boolean revoked = false;
        try (LocalAdbConnection adb = new LocalAdbConnection()) {
            adb.connect(port, LocalAdbIdentity.key(app));
            if (!MemoryCleanup.adbShell(adb.shell("id -u"))) return Result.FAILED;
            String before = adb.shell("settings get secure " + ACCESSIBILITY_LIST);
            if (!containsService(before, candidate.service)) return Result.ALREADY_OFF;
            if (pm.checkPermission(Manifest.permission.WRITE_SECURE_SETTINGS, candidate.packageName)
                    == PackageManager.PERMISSION_GRANTED) {
                adb.shell("pm revoke " + ChildServiceSettings.quote(candidate.packageName)
                        + " android.permission.WRITE_SECURE_SETTINGS");
                if (pm.checkPermission(Manifest.permission.WRITE_SECURE_SETTINGS, candidate.packageName)
                        == PackageManager.PERMISSION_GRANTED) return Result.FAILED;
                revoked = true;
            }
            for (int attempt = 0; attempt < 3; attempt++) {
                before = adb.shell("settings get secure " + ACCESSIBILITY_LIST);
                if (!containsService(before, candidate.service)) return Result.DONE;
                String after = withoutService(before, candidate.service);
                String command = "if [ \"$(settings get secure " + ACCESSIBILITY_LIST + ")\" = "
                        + ChildServiceSettings.quote(before) + " ]; then settings put secure " + ACCESSIBILITY_LIST
                        + " " + ChildServiceSettings.quote(after) + " && echo GENTV_GUARD_REMOVED; fi";
                adb.shell(command);
                if (!containsService(adb.shell("settings get secure " + ACCESSIBILITY_LIST), candidate.service))
                    return Result.DONE;
            }
            if (revoked) adb.shell("pm grant " + ChildServiceSettings.quote(candidate.packageName)
                    + " android.permission.WRITE_SECURE_SETTINGS");
            return Result.FAILED;
        } catch (Exception failure) {
            // A failed connection or a changed service list must not turn into a broad settings write.
            android.util.Log.w("GenTV.HomeConflict", failure.getClass().getSimpleName());
            return Result.FAILED;
        }
    }

    static boolean containsService(String list, String target) {
        String canonical = canonical(target);
        if (canonical == null || list == null) return false;
        for (String item : list.split(":")) if (canonical.equals(canonical(item))) return true;
        return false;
    }

    static String withoutService(String list, String target) {
        if (list == null || list.equals("null")) return "";
        String canonical = canonical(target);
        List<String> kept = new ArrayList<>();
        for (String item : list.split(":")) {
            if (!item.isEmpty() && (canonical == null || !canonical.equals(canonical(item)))) kept.add(item);
        }
        StringBuilder result = new StringBuilder();
        for (String item : kept) {
            if (result.length() > 0) result.append(':');
            result.append(item);
        }
        return result.toString();
    }

    private static String canonical(String value) {
        if (value == null) return null;
        int slash = value.indexOf('/');
        if (slash <= 0 || slash == value.length() - 1) return null;
        String pkg = value.substring(0, slash);
        String cls = value.substring(slash + 1);
        return pkg + "/" + (cls.startsWith(".") ? pkg + cls : cls);
    }
}
