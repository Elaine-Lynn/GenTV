package com.gentv.tv;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;

import com.umeng.analytics.MobclickAgent;
import com.umeng.commonsdk.UMConfigure;
import com.umeng.umcrash.UMCrash;

import java.util.Map;

/**
 * U-App metrics, always on alongside the GenTV-hosted metrics endpoint when the build carries an AppKey, plus U-APM
 * crash, ANR and jank reports on Android 5.0+.
 */
final class UmengMetrics {
    /** Debug builds report under their own channel so test traffic can be filtered out in the Umeng console. */
    private static final String CHANNEL = BuildConfig.DEBUG ? "GenTV_TV_debug" : BuildConfig.CHANNEL;
    private static final String TAG = "GenTV/Umeng";
    private static boolean prepared;
    private static boolean initialized;
    private static Activity reportedActivity;
    private static String reportedPage;

    /** Builds without an AppKey (local and CI builds) leave Umeng off instead of initializing it with an empty key. */
    static boolean available() {
        return !BuildConfig.UMENG_APP_KEY.isEmpty();
    }

    /**
     * U-APM (crash, ANR and jank) runs only on Android 5.0+, the minimum its AAR declares. UMConfigure.init starts it
     * reflectively on every version, so older systems get every collector switched off and keep {@link CrashRecorder}.
     */
    static boolean apmEnabled() {
        return available() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP;
    }

    /** Must run before UMConfigure.init. Network, memory, leak, page and power collectors stay off everywhere. */
    private static void configureApm() {
        boolean on = apmEnabled();
        Bundle config = new Bundle();
        config.putBoolean(UMCrash.KEY_ENABLE_CRASH_JAVA, on);
        config.putBoolean(UMCrash.KEY_ENABLE_CRASH_NATIVE, on);
        config.putBoolean(UMCrash.KEY_ENABLE_ANR, on);
        config.putBoolean(UMCrash.KEY_ENABLE_PA, on);
        config.putBoolean(UMCrash.KEY_ENABLE_CRASH_UNEXP, false);
        config.putBoolean(UMCrash.KEY_ENABLE_LAUNCH, false);
        config.putBoolean(UMCrash.KEY_ENABLE_MEM, false);
        config.putBoolean(UMCrash.KEY_ENABLE_NET, false);
        config.putBoolean(UMCrash.KEY_ENABLE_H5PAGE, false);
        config.putBoolean(UMCrash.KEY_ENABLE_PAGE, false);
        config.putBoolean(UMCrash.KEY_ENABLE_CODE_LOG, false);
        config.putBoolean(UMCrash.KEY_ENABLE_POWER, false);
        config.putBoolean(UMCrash.KEY_ENABLE_FLUTTER, false);
        config.putBoolean(UMCrash.KEY_ENABLE_MEMLEAK, false);
        try {
            UMCrash.initConfig(config);
            UMCrash.enableMemoryMonitor(false);
            if (!on) {
                UMCrash.enableNativeLog(false);
                UMCrash.enableANRLog(false);
            }
        } catch (RuntimeException | LinkageError error) {
            Log.w(TAG, "U-APM configuration failed", error);
        }
    }

    static boolean consented(Context context) {
        return true;
    }

    static void prepare(Context context) {
        if (!available()) return;
        configureApm();
        try {
            UMConfigure.setLogEnabled(BuildConfig.DEBUG);
            UMConfigure.preInit(context, BuildConfig.UMENG_APP_KEY, CHANNEL);
            prepared = true;
        } catch (RuntimeException | LinkageError error) {
            Log.w(TAG, "Umeng pre-initialization failed", error);
            return;
        }
        if (consented(context)) initialize(context);
    }

    private static void initialize(Context context) {
        if (initialized || !available() || !prepared) return;
        try {
            UMConfigure.init(context, BuildConfig.UMENG_APP_KEY, CHANNEL, UMConfigure.DEVICE_TYPE_BOX, null);
            MobclickAgent.setPageCollectionMode(MobclickAgent.PageMode.MANUAL);
            initialized = true;
            CrashRecorder.reportPending(context);
        } catch (RuntimeException | LinkageError error) {
            Log.w(TAG, "Umeng initialization failed", error);
        }
    }

    static void onActivityResumed(Activity activity) {
        if (activity == null || !consented(activity)) return;
        initialize(activity);
        if (!initialized || reportedActivity == activity) return;
        try {
            String page = page(activity);
            MobclickAgent.onPageStart(page);
            MobclickAgent.onResume(activity);
            reportedActivity = activity;
            reportedPage = page;
            MobclickAgent.onEvent(activity, "gentv_screen", page);
        } catch (RuntimeException | LinkageError error) {
            Log.w(TAG, "Umeng screen event failed", error);
        }
    }

    static void onActivityPaused(Activity activity) {
        if (activity == null || reportedActivity != activity) return;
        reportedActivity = null;
        try {
            if (reportedPage != null) MobclickAgent.onPageEnd(reportedPage);
            reportedPage = null;
            MobclickAgent.onPause(activity);
        } catch (RuntimeException | LinkageError error) {
            Log.w(TAG, "Umeng pause failed", error);
        }
    }

    /** Umeng page name for each screen (docs/analytics-events.md); trampolines and probes are "other". */
    static String page(Activity a) {
        if (a instanceof MainActivity) return "home";
        if (a instanceof LauncherSettingsActivity) return "launcher_settings";
        if (a instanceof HomeSettingsActivity) return "home_settings";
        if (a instanceof QuickSettingsActivity) return "quick_settings";
        if (a instanceof CloudSettingsActivity) return "update";
        if (a instanceof ShareCodeActivity) return "share_code";
        if (a instanceof FileTransferActivity) return "file_transfer";
        if (a instanceof HomeContentSettingsActivity) return "extensions";
        if (a instanceof WallpaperGalleryActivity) return "wallpaper_gallery";
        if (a instanceof LocalWallpaperPickerActivity) return "wallpaper_local";
        if (a instanceof ChildSettingsActivity) return "child_settings";
        if (a instanceof ChildChallengeActivity) return "child_challenge";
        if (a instanceof ClockActivity) return "clock";
        return "other";
    }

    /** A product event with typed attributes (see {@link ProductEvents}). */
    static void event(Context context, String id, Map<String, Object> attributes) {
        if (!consented(context) || !initialized) return;
        try {
            MobclickAgent.onEventObject(context, id, attributes);
        } catch (RuntimeException | LinkageError error) {
            Log.w(TAG, "Umeng event failed", error);
        }
    }

    static void action(Context context, String action) {
        if (consented(context) && initialized) {
            try {
                MobclickAgent.onEvent(context, "gentv_action", action);
            } catch (RuntimeException | LinkageError error) {
                Log.w(TAG, "Umeng action event failed", error);
            }
        }
    }
}
