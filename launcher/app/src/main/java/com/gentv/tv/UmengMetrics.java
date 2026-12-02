package com.gentv.tv;

import android.app.Activity;
import android.content.Context;
import android.util.Log;

import com.umeng.analytics.MobclickAgent;
import com.umeng.commonsdk.UMConfigure;

/** U-App metrics, always on alongside the GenTV-hosted metrics endpoint when the build carries an AppKey. */
final class UmengMetrics {
    private static final String CHANNEL = "GenTV_TV";
    private static final String TAG = "GenTV/Umeng";
    private static boolean prepared;
    private static boolean initialized;
    private static Activity reportedActivity;

    /** Builds without an AppKey (local and CI builds) leave Umeng off instead of initializing it with an empty key. */
    static boolean available() {
        return !BuildConfig.UMENG_APP_KEY.isEmpty();
    }

    static boolean consented(Context context) {
        return true;
    }

    static void prepare(Context context) {
        if (!available()) return;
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
        } catch (RuntimeException | LinkageError error) {
            Log.w(TAG, "Umeng initialization failed", error);
        }
    }

    static void onActivityResumed(Activity activity, String screen) {
        if (activity == null || !consented(activity)) return;
        initialize(activity);
        if (!initialized || reportedActivity == activity) return;
        try {
            MobclickAgent.onResume(activity);
            reportedActivity = activity;
            MobclickAgent.onEvent(activity, "gentv_screen", screen);
        } catch (RuntimeException | LinkageError error) {
            Log.w(TAG, "Umeng screen event failed", error);
        }
    }

    static void onActivityPaused(Activity activity) {
        if (activity == null || reportedActivity != activity) return;
        reportedActivity = null;
        try {
            MobclickAgent.onPause(activity);
        } catch (RuntimeException | LinkageError error) {
            Log.w(TAG, "Umeng pause failed", error);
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
