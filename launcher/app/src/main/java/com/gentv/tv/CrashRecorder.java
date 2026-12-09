package com.gentv.tv;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Java crash counts for Umeng where U-APM does not run (Android 4.x, see {@link UmengMetrics#apmEnabled()}). A crash
 * writes the exception type and the first GenTV frame (class, method and line; release builds are not obfuscated) and
 * is reported as {@code app_crash} once Umeng starts on the next launch. No message, stack text or app data leaves the
 * TV.
 */
final class CrashRecorder {
    private static final String PREFS = "crash_record";

    private CrashRecorder() { }

    static void install(Context context) {
        Context app = context.getApplicationContext();
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                record(app, error, thread == android.os.Looper.getMainLooper().getThread());
            } catch (Throwable ignored) { }
            if (previous != null) previous.uncaughtException(thread, error);
        });
    }

    private static void record(Context app, Throwable error, boolean main) {
        Throwable root = error;
        for (int i = 0; i < 8 && root.getCause() != null && root.getCause() != root; i++) root = root.getCause();
        // commit(): the process is about to die, apply() would not reach the disk.
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("type", token(root.getClass().getName()))
                .putString("site", site(root))
                .putString("thread", main ? "main" : "background")
                .putInt("version", BuildConfig.VERSION_CODE)
                .commit();
    }

    /** The first stack frame in GenTV's own code, as {@code class.method.line}; {@code unknown} when there is none. */
    static String site(Throwable error) {
        for (StackTraceElement frame : error.getStackTrace()) {
            String type = frame.getClassName();
            if (!type.startsWith("com.gentv.")) continue;
            String name = type.substring(type.lastIndexOf('.') + 1) + "." + frame.getMethodName()
                    + (frame.getLineNumber() > 0 ? "." + frame.getLineNumber() : "");
            return token(name);
        }
        return "unknown";
    }

    /** Lower-case event-safe form of a class or frame name, at most 48 characters. */
    static String token(String name) {
        String clean = name.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9_.]", "_").replaceAll("^[^a-z0-9]+", "");
        if (clean.isEmpty()) return "unknown";
        return clean.length() <= 48 ? clean : clean.substring(clean.length() - 48).replaceAll("^[^a-z0-9]+", "x");
    }

    static void reportPending(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String type = prefs.getString("type", null);
        if (type == null) return;
        ProductEvents.send(context, "app_crash", "type", type, "site", prefs.getString("site", "unknown"),
                "thread", prefs.getString("thread", "main"), "version", prefs.getInt("version", 0));
        prefs.edit().clear().apply();
    }
}
