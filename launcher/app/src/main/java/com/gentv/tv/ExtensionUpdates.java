package com.gentv.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import java.io.File;

/**
 * Whether the catalogue offers another build of an installed extension. Adapted apps are sometimes released again
 * under the same version code and only another release name, so then the installed APK itself is compared with the
 * catalogue's.
 */
final class ExtensionUpdates {
    private static final String PREFS = "extension-builds";

    enum State { CURRENT, UPDATE, /** The same version code: only the installed file's hash can tell. */ UNKNOWN }

    /** What is installed now. */
    static final class Build {
        final String packageName, versionName;
        final int versionCode;
        final long size;
        private final String path;
        private final long updatedAt;

        Build(String packageName, String versionName, int versionCode, String path, long size, long updatedAt) {
            this.packageName = packageName; this.versionName = versionName; this.versionCode = versionCode;
            this.path = path; this.size = size; this.updatedAt = updatedAt;
        }

        private String stamp() { return updatedAt + ":" + size + ":"; }
    }

    private ExtensionUpdates() { }

    @SuppressWarnings("deprecation")
    static Build installed(Context context, String packageName) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(packageName, 0);
            String path = info.applicationInfo.sourceDir, name = info.versionName;
            return new Build(packageName, name == null || name.length() > 32 ? "" : name, info.versionCode,
                    path, new File(path).length(), info.lastUpdateTime);
        } catch (PackageManager.NameNotFoundException | RuntimeException gone) {
            return null;
        }
    }

    /** An app signed by anyone else is never offered the catalogue's build: Android would refuse to install it. */
    static State state(ExtensionCatalog.Apk listed, String signer, Build installed, String installedSha256) {
        if (listed == null || installed == null || listed.versionCode <= 0
                || !listed.certificate.equals(signer) || listed.versionCode < installed.versionCode) return State.CURRENT;
        if (listed.versionCode > installed.versionCode) return State.UPDATE;
        // The same version by both names: another build of it, such as a developer's, may well be the newer one.
        if (label(listed.versionName).equals(label(installed.versionName))) return State.CURRENT;
        if (listed.size != installed.size) return State.UPDATE;
        if (installedSha256 == null) return State.UNKNOWN;
        return listed.sha256.equals(installedSha256) ? State.CURRENT : State.UPDATE;
    }

    /** The installed APK's hash if it was worked out since the app last changed. */
    static String savedHash(Context context, Build build) {
        if (build == null) return null;
        String saved = prefs(context).getString(build.packageName, "");
        return saved.startsWith(build.stamp()) ? saved.substring(build.stamp().length()) : null;
    }

    /** Reads the whole installed APK; off the main thread only. */
    static void hash(Context context, Build build) {
        String sha256 = ShareCodeApkRepository.sha256(new File(build.path), build.size);
        if (sha256 != null) prefs(context).edit().putString(build.packageName, build.stamp() + sha256).apply();
    }

    /** "v1.2" and "1.2" name the same version; the release tag's prefix is not shown beside an installed version. */
    static String label(String version) {
        return version.length() > 1 && version.charAt(0) == 'v' && Character.isDigit(version.charAt(1))
                ? version.substring(1) : version;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
