package com.gentv.tv;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.os.UserManager;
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
    private static final Startup STARTUP = new Startup();
    private static BroadcastReceiver unlockReceiver;
    private static Activity reportedActivity;
    private static String reportedPage;

    /** Coordinates deferred Umeng startup while Direct Boot keeps credential-encrypted SharedPreferences locked. */
    static final class Startup {
        interface Hooks {
            boolean available();
            boolean unlocked();
            boolean consented();
            boolean watchUnlock(Runnable onUnlocked);
            void unwatchUnlock();
            boolean preInit();
            boolean init();
            void onInitialized();
        }

        private boolean waiting;
        private boolean prepared;
        private boolean initialized;

        synchronized boolean ready() {
            return initialized;
        }

        synchronized void start(Hooks hooks) {
            if (initialized || !hooks.available()) return;
            if (!hooks.unlocked()) {
                if (waiting) return;
                waiting = true;
                if (!hooks.watchUnlock(() -> start(hooks))) {
                    waiting = false;
                    return;
                }
                if (initialized) return;
                // The unlock may have happened between the check and the registration.
                if (!hooks.unlocked()) return;
                waiting = false;
                hooks.unwatchUnlock();
            } else if (waiting) {
                waiting = false;
                hooks.unwatchUnlock();
            }
            if (!prepared) {
                if (!hooks.preInit()) return;
                prepared = true;
            }
            if (hooks.consented() && hooks.init()) {
                initialized = true;
                hooks.onInitialized();
            }
        }
    }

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

    private static boolean userUnlocked(Context context) {
        return context != null && CompatApi.userUnlocked(CompatApi.service(context, UserManager.class));
    }

    private static Context appContext(Context context) {
        Context app = context.getApplicationContext();
        return app != null ? app : context;
    }

    private static boolean watchUnlock(Context app, Runnable onUnlocked) {
        if (Build.VERSION.SDK_INT < 24 || unlockReceiver != null) return unlockReceiver != null;
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                onUnlocked.run();
            }
        };
        IntentFilter filter = new IntentFilter(Intent.ACTION_USER_UNLOCKED);
        try {
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
            else app.registerReceiver(receiver, filter);
            unlockReceiver = receiver;
            return true;
        } catch (RuntimeException error) {
            Log.w(TAG, "Cannot watch user unlock for Umeng", error);
            return false;
        }
    }

    private static void unwatchUnlock(Context app) {
        BroadcastReceiver receiver = unlockReceiver;
        if (receiver == null) return;
        unlockReceiver = null;
        try {
            app.unregisterReceiver(receiver);
        } catch (RuntimeException ignored) { }
    }

    static void prepare(Context context) {
        if (context == null || !available()) return;
        Context app = appContext(context);
        // directBootAware services (HomeKeyService, GuardRevival) can start this process before user unlock;
        // Umeng's background work_thread reads credential-encrypted SharedPreferences and crashes if started early.
        STARTUP.start(new Startup.Hooks() {
            @Override public boolean available() { return UmengMetrics.available(); }
            @Override public boolean unlocked() { return userUnlocked(app); }
            @Override public boolean consented() { return UmengMetrics.consented(app); }
            @Override public boolean watchUnlock(Runnable onUnlocked) { return UmengMetrics.watchUnlock(app, onUnlocked); }
            @Override public void unwatchUnlock() { UmengMetrics.unwatchUnlock(app); }
            @Override public boolean preInit() { return preInitialize(app); }
            @Override public boolean init() { return initialize(app); }
            @Override public void onInitialized() { CrashRecorder.reportPending(app); }
        });
    }

    private static boolean preInitialize(Context app) {
        configureApm();
        try {
            UMConfigure.setLogEnabled(BuildConfig.DEBUG);
            UMConfigure.preInit(app, BuildConfig.UMENG_APP_KEY, CHANNEL);
            return true;
        } catch (RuntimeException | LinkageError error) {
            Log.w(TAG, "Umeng pre-initialization failed", error);
            return false;
        }
    }

    private static boolean initialize(Context app) {
        try {
            UMConfigure.init(app, BuildConfig.UMENG_APP_KEY, CHANNEL, UMConfigure.DEVICE_TYPE_BOX, null);
            MobclickAgent.setPageCollectionMode(MobclickAgent.PageMode.MANUAL);
            return true;
        } catch (RuntimeException | LinkageError error) {
            Log.w(TAG, "Umeng initialization failed", error);
            return false;
        }
    }

    static void onActivityResumed(Activity activity) {
        if (activity == null || !consented(activity)) return;
        if (!STARTUP.ready()) prepare(activity);
        if (!STARTUP.ready() || reportedActivity == activity) return;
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
        if (!consented(context) || !STARTUP.ready()) return;
        try {
            MobclickAgent.onEventObject(context, id, attributes);
        } catch (RuntimeException | LinkageError error) {
            Log.w(TAG, "Umeng event failed", error);
        }
    }

    static void action(Context context, String action) {
        if (consented(context) && STARTUP.ready()) {
            try {
                MobclickAgent.onEvent(context, "gentv_action", action);
            } catch (RuntimeException | LinkageError error) {
                Log.w(TAG, "Umeng action event failed", error);
            }
        }
    }
}
