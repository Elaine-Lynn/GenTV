package com.gentv.tv;

import android.content.Context;
import android.net.Uri;
import android.os.Build;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.IOException;

/**
 * The address the system installer reads an APK from. Android 7.0+ take a FileProvider content:// URI; the
 * installers of Android 4.2-6.0 resolve only file:// (a content:// install intent finds no activity), and they
 * read the file as another user, so the APK and the private folders above it are opened to others for reading
 * (folders: traverse only, no listing). The APK is a public release already checked against its hash.
 */
final class InstallerUri {
    private InstallerUri() {}

    static Uri forApk(Context context, File apk) throws IOException {
        if (Build.VERSION.SDK_INT >= 24) return FileProvider.getUriForFile(context, context.getPackageName() + ".updates", apk);
        File data = context.getFilesDir().getParentFile();
        String root = data == null ? null : data.getCanonicalPath();
        File file = apk.getCanonicalFile();
        if (root != null && file.getPath().startsWith(root + File.separator)) {
            for (File dir = file.getParentFile(); dir != null && !dir.getPath().equals(root); dir = dir.getParentFile()) {
                dir.setExecutable(true, false);
            }
        }
        if (!file.setReadable(true, false)) throw new IOException("APK not readable by the installer");
        return Uri.fromFile(file);
    }
}
