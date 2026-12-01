package com.gentv.tv;

import android.annotation.TargetApi;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Installs a received APK through a PackageInstaller session instead of handing the file to the
 * system installer's file-based screen. Some vendor installers fetch a recommendation feed on that
 * screen and crash when the feed changes; the session confirmation does not need it.
 */
@TargetApi(21)
final class ApkSessionInstaller {
    static final String ACTION_RESULT = "com.gentv.tv.action.APK_SESSION_RESULT";

    private ApkSessionInstaller() { }

    /** Copies the APK into a new session and commits it; the result arrives as {@link #ACTION_RESULT}. */
    static void commit(Context context, File apk) throws IOException {
        commit(context, apk, ACTION_RESULT);
    }

    /** As {@link #commit(Context, File)}, with the result broadcast as {@code resultAction} for one page to hear. */
    static void commit(Context context, File apk, String resultAction) throws IOException {
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setSize(apk.length());
        int id = installer.createSession(params);
        boolean committed = false;
        PackageInstaller.Session session = installer.openSession(id);
        try {
            InputStream in = new FileInputStream(apk);
            try {
                OutputStream out = session.openWrite("base.apk", 0, apk.length());
                try {
                    byte[] buffer = new byte[256 * 1024];
                    for (int read; (read = in.read(buffer)) > 0; ) out.write(buffer, 0, read);
                    session.fsync(out);
                } finally {
                    out.close();
                }
            } finally {
                in.close();
            }
            // The system fills in the status extras, so the result intent has to stay mutable on Android 12+.
            int flags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            Intent result = new Intent(resultAction).setPackage(context.getPackageName());
            PendingIntent sender = PendingIntent.getBroadcast(context, id, result, flags);
            session.commit(sender.getIntentSender());
            committed = true;
        } finally {
            session.close();
            if (!committed) installer.abandonSession(id);
        }
    }
}
