package com.gentv.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.os.Build;
import java.io.*;
import java.security.MessageDigest;

/** Recheck private cached APKs after permission settings and process recreation. */
final class UpdatePackage {
    static final long MAX_APK_BYTES = 128L * 1024 * 1024;
    final long version;
    final String hash;

    UpdatePackage(long version, String hash) {
        this.version = version;
        this.hash = hash;
    }

    static UpdatePackage pending(Context context) {
        SharedPreferences prefs = TvCloud.prefs(context);
        return new UpdatePackage(prefs.getLong("pendingVersion", 0), prefs.getString("pendingHash", ""));
    }

    boolean isPending(Context context) {
        SharedPreferences prefs = TvCloud.prefs(context);
        return version == prefs.getLong("pendingVersion", 0) && hash.equalsIgnoreCase(prefs.getString("pendingHash", ""));
    }

    /** Old installs may have a pending APK but no cached manifest hash. */
    boolean matchesPolicy(Context context) {
        SharedPreferences prefs = TvCloud.prefs(context);
        if (version <= BuildConfig.VERSION_CODE) return false;
        if (TvCloud.required(context) && version != prefs.getLong("requiredVersion", 0)) return false;
        String expected = prefs.getString("availableHash", null);
        return expected == null || (version == prefs.getLong("availableVersion", 0) && hash.equalsIgnoreCase(expected));
    }

    static String hex(byte[] bytes) {
        StringBuilder value=new StringBuilder();
        for(byte b:bytes) value.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
        return value.toString();
    }

    /** Single APK signer bytes, preferring GET_SIGNING_CERTIFICATES on Android 9+ (APK v2/v3) with legacy fallback. */
    @SuppressWarnings("deprecation")
    static byte[] singleSignerBytes(PackageInfo info) {
        if (info == null) return null;
        if (Build.VERSION.SDK_INT >= 28 && info.signingInfo != null) {
            SigningInfo signing = info.signingInfo;
            if (signing.hasMultipleSigners()) return null;
            Signature[] signers = signing.getApkContentsSigners();
            if (signers != null && signers.length == 1 && signers[0] != null) return signers[0].toByteArray();
            Signature[] history = signing.getSigningCertificateHistory();
            if (history != null && history.length > 0 && history[history.length - 1] != null) {
                return history[history.length - 1].toByteArray();
            }
        }
        if (info.signatures != null && info.signatures.length == 1 && info.signatures[0] != null) {
            return info.signatures[0].toByteArray();
        }
        return null;
    }

    @SuppressWarnings("deprecation")
    private static PackageInfo packageInfoWithSigners(PackageManager pm, String packageName) throws PackageManager.NameNotFoundException {
        if (Build.VERSION.SDK_INT >= 28) {
            PackageInfo modern = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES);
            if (singleSignerBytes(modern) != null) return modern;
        }
        return pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES);
    }

    @SuppressWarnings("deprecation")
    private static PackageInfo archiveInfoWithSigners(PackageManager pm, String apkPath) {
        if (Build.VERSION.SDK_INT >= 28) {
            PackageInfo modern = pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNING_CERTIFICATES);
            if (modern != null && singleSignerBytes(modern) != null) return modern;
        }
        return pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNATURES);
    }

    static String sha256Hex(byte[] signerBytes) throws Exception {
        return hex(MessageDigest.getInstance("SHA-256").digest(signerBytes));
    }

    static String certificate(Context context) throws Exception {
        byte[] signer = singleSignerBytes(packageInfoWithSigners(context.getPackageManager(), context.getPackageName()));
        if (signer == null) throw new IOException("Missing signing certificate");
        return sha256Hex(signer);
    }

    /** True when the archive has the expected package name and its single signer matches the expected SHA-256 hex. */
    static boolean matchesCertificate(Context context, File apk, String packageName, String expectedCertificate) {
        if (apk == null || packageName == null || expectedCertificate == null || expectedCertificate.isEmpty()) return false;
        PackageInfo archive;
        try {
            archive = archiveInfoWithSigners(context.getPackageManager(), apk.getPath());
        } catch (RuntimeException unavailable) {
            return false;
        }
        if (archive == null || !packageName.equals(archive.packageName)) return false;
        byte[] signer = singleSignerBytes(archive);
        if (signer == null) return false;
        try {
            return expectedCertificate.equalsIgnoreCase(sha256Hex(signer));
        } catch (Exception unavailable) {
            return false;
        }
    }

    static File cachedFile(File directory, long version, String hash) throws IOException {
        if (!hash.matches("[a-fA-F0-9]{64}")) throw new IOException("Missing update checksum");
        return new File(directory, "gentv-" + version + "-" + hash.toLowerCase(java.util.Locale.ROOT) + ".apk");
    }

    /** Verify a pending download before handing it to the installer. Worker thread only. */
    static File verified(Context context) throws Exception {
        return pending(context).verifiedFile(context);
    }

    File verifiedFile(Context context) throws Exception {
        if (!isPending(context) || !matchesPolicy(context)) throw new IOException("Superseded update");
        File directory = new File(context.getCacheDir(), "updates");
        File file = cachedFile(directory, version, hash);
        if (!file.isFile()) file = new File(directory, "gentv.apk"); // Pending updates from previous versions.
        verifyChecksum(file, hash);
        verifyArchive(context, file, version);
        return file;
    }

    static void verifyChecksum(File file, String hash) throws Exception {
        long size = file.length();
        if (!file.isFile() || size == 0 || size > MAX_APK_BYTES) throw new IOException("Missing update");
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[8192];
            long total = 0;
            int count;
            while ((count = in.read(buffer)) != -1) {
                total += count;
                if (total > size) throw new IOException("Changed update");
                digest.update(buffer, 0, count);
            }
            if (total != size || !hex(digest.digest()).equalsIgnoreCase(hash)) throw new IOException("Changed update");
        }
    }

    static void verifyArchive(Context context, File file, long version) throws Exception {
        PackageManager pm = context.getPackageManager();
        PackageInfo apk = archiveInfoWithSigners(pm, file.getPath());
        PackageInfo own = packageInfoWithSigners(pm, context.getPackageName());
        byte[] apkSigner = singleSignerBytes(apk);
        byte[] ownSigner = singleSignerBytes(own);
        if (apk == null || !context.getPackageName().equals(apk.packageName) || apk.versionCode <= BuildConfig.VERSION_CODE
                || apk.versionCode != version || apkSigner == null || ownSigner == null
                || !java.util.Arrays.equals(ownSigner, apkSigner)) throw new IOException("Invalid update package");
    }
}
