package com.gentv.tv;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import java.io.*;
import java.security.MessageDigest;

/** Recheck private cached APKs after permission settings and process recreation. */
final class UpdatePackage {
    static final long MAX_APK_BYTES = 128L * 1024 * 1024;
    static String hex(byte[] bytes) {
        StringBuilder value=new StringBuilder();
        for(byte b:bytes) value.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
        return value.toString();
    }
    @SuppressWarnings("deprecation")
    static String certificate(Context context) throws Exception {
        return hex(MessageDigest.getInstance("SHA-256").digest(context.getPackageManager()
                .getPackageInfo(context.getPackageName(),PackageManager.GET_SIGNATURES).signatures[0].toByteArray()));
    }
    static File cachedFile(File directory, long version, String hash) throws IOException {
        if (!hash.matches("[a-fA-F0-9]{64}")) throw new IOException("Missing update checksum");
        return new File(directory, "gentv-" + version + "-" + hash.toLowerCase(java.util.Locale.ROOT) + ".apk");
    }

    /** Verify a pending download before handing it to the installer. Worker thread only. */
    static File verified(Context context) throws Exception {
        android.content.SharedPreferences prefs = TvCloud.prefs(context);
        String hash = prefs.getString("pendingHash", "");
        long version = prefs.getLong("pendingVersion", 0);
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

    @SuppressWarnings("deprecation")
    static void verifyArchive(Context context, File file, long version) throws Exception {
        PackageManager pm = context.getPackageManager();
        PackageInfo apk = pm.getPackageArchiveInfo(file.getPath(), PackageManager.GET_SIGNATURES);
        PackageInfo own = pm.getPackageInfo(context.getPackageName(), PackageManager.GET_SIGNATURES);
        if (apk == null || !context.getPackageName().equals(apk.packageName) || apk.versionCode <= BuildConfig.VERSION_CODE
                || apk.versionCode != version || apk.signatures == null
                || !java.util.Arrays.equals(own.signatures, apk.signatures)) throw new IOException("Invalid update package");
    }
}
