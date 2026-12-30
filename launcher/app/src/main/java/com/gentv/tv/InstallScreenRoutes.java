package com.gentv.tv;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Select actual system installers before trying the semantic INSTALL_PACKAGE intent implicitly. */
final class InstallScreenRoutes {
    static final class Candidate {
        final String packageName, className;
        final boolean system, privileged, view;

        Candidate(String packageName, String className, boolean system, boolean privileged, boolean view) {
            this.packageName = packageName;
            this.className = className;
            this.system = system;
            this.privileged = privileged;
            this.view = view;
        }
    }

    static List<Candidate> select(List<Candidate> candidates) {
        Set<String> installers = new HashSet<>();
        for (Candidate candidate : candidates) {
            if (candidate.system && !candidate.view) {
                installers.add(candidate.packageName);
            }
        }
        List<Candidate> routes = new ArrayList<>();
        // Keep VIEW first for vendor install screens that mishandle INSTALL_PACKAGE. Being a system app
        // alone does not qualify: a file manager may also advertise VIEW for every APK.
        for (boolean view : new boolean[]{true, false}) {
            for (Candidate candidate : candidates) {
                if (candidate.system && candidate.view == view && installers.contains(candidate.packageName)) {
                    routes.add(candidate);
                }
            }
        }
        // A privileged VIEW-only vendor screen remains a compatibility fallback. Do not put it ahead of
        // a declared installer: privileged file managers may themselves hold INSTALL_PACKAGES as well.
        for (Candidate candidate : candidates) {
            if (candidate.system && candidate.view && candidate.privileged
                    && !installers.contains(candidate.packageName)) routes.add(candidate);
        }
        return routes;
    }

    /** Only the preferred verified file VIEW handler can opt the device out of sessions. */
    static Candidate zmInstaller(List<Candidate> candidates) {
        List<Candidate> routes = select(candidates);
        if (routes.isEmpty()) return null;
        Candidate route = routes.get(0);
        // Z2 ships the vendor activity inside the stock-named system package.
        return verifiedZm(route) && "com.zm.packageinstaller.PkgInstallerAct".equals(route.className)
                ? route : null;
    }

    private static boolean verifiedZm(Candidate route) {
        return route.system && route.privileged && route.view
                && ("com.android.packageinstaller".equals(route.packageName)
                    || "com.zm.packageinstaller".equals(route.packageName));
    }

    /** Z2 advertises a different activity for content URIs. Never assume the file handler accepts them. */
    static Candidate zmContent(Candidate installer, List<Candidate> handlers) {
        for (Candidate handler : handlers) {
            if (verifiedZm(handler) && installer.packageName.equals(handler.packageName)
                    && ("com.zm.packageinstaller.InstallStaging".equals(handler.className)
                        || installer.className.equals(handler.className))) return handler;
        }
        return null;
    }

    private InstallScreenRoutes() { }
}
