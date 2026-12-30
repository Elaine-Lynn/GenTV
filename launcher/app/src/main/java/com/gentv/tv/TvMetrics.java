package com.gentv.tv;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import androidx.multidex.MultiDex;
import org.json.JSONException;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.util.UUID;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Schema 3, always on when the GenTV API is configured: optional factory MAC, installation ID fallback, no app names or input text. */
public final class TvMetrics extends Application implements Application.ActivityLifecycleCallbacks {
    private static volatile TvMetrics instance;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final MetricsClock clock = new MetricsClock();
    private TvMetricsQueue queue;
    private Activity visible;
    private long lastPause;
    private boolean aerialCleanupStarted;
    private final Runnable heartbeat = new Runnable() {
        @Override public void run() {
            if (visible == null) return;
            duration("heartbeat");
            handler.postDelayed(this, 60000);
        }
    };
    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        MultiDex.install(this);
    }
    @Override public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= 30 && BootThaw.isCurrentProcess()) return;
        TvScreen.initialize(this);
        if (TvCloud.enabled()) {
            ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1,
                    PageWorker.daemonThreads("GenTV-analytics-queue"));
            queue = new TvMetricsQueue(this::queueFile, this::sessionMetadata, worker, (task, delayMs) -> {
                ScheduledFuture<?> future = worker.schedule(task, delayMs, TimeUnit.MILLISECONDS);
                return () -> {
                    future.cancel(false);
                    worker.purge();
                };
            },
                    TvCloud.IO, TvMetrics::post, System::currentTimeMillis, SystemClock::elapsedRealtime, Math::random);
        }
        instance = this;
        // One crash handler at a time (Umeng's advice): U-APM takes over where it runs.
        if (!UmengMetrics.apmEnabled()) CrashRecorder.install(this);
        LegacyTrust.install(this);
        TvHttp.initialize(this);
        UmengMetrics.prepare(this);
        registerActivityLifecycleCallbacks(this);
        if (CompatApi.userUnlocked(CompatApi.service(this, android.os.UserManager.class))) {
            NewBadges.get(this);   // Start loading the local badge preferences before opening Control Center.
            if (queue != null) queue.check();
        }
        startAerialCleanup();
    }

    /** Reclaim old screensaver and gallery videos once credential-encrypted storage is readable. */
    private void startAerialCleanup() {
        if (aerialCleanupStarted
                || !CompatApi.userUnlocked(CompatApi.service(this, android.os.UserManager.class))) return;
        aerialCleanupStarted = true;
        Thread cacheCleanup = new Thread(() -> {
            ApkInstaller.clearCopies(this);
            try { new AerialCache(this).trim(); }
            catch (java.io.IOException | RuntimeException failure) {
                android.util.Log.w("GenTV.Aerial", "Cannot trim screensaver cache", failure);
            }
        }, "GenTV-aerial-cleanup");
        cacheCleanup.setDaemon(true);
        cacheCleanup.start();
    }
    static boolean emulator() {
        return Build.FINGERPRINT.startsWith("generic") || Build.FINGERPRINT.contains("emulator")
                || Build.MODEL.contains("sdk_gphone") || Build.MODEL.contains("Emulator") || Build.PRODUCT.contains("sdk");
    }
    static void action(Context c, String value) {
        UmengMetrics.action(c, value);
        TvMetrics metrics = instance;
        if (metrics != null) metrics.event("action", value, 0);
    }
    private static String screen(Activity a) {
        if (a instanceof MainActivity) return "home";
        if (a instanceof LauncherSettingsActivity || a instanceof HomeSettingsActivity) return "launcher_settings";
        if (a instanceof QuickSettingsActivity) return "quick_settings";
        if (a instanceof CloudSettingsActivity) return "update";
        return "other";
    }

    private void event(String name, String value, int seconds) {
        if (queue != null) queue.record(System.currentTimeMillis(), name, value, seconds);
    }
    private void duration(String name) {
        if (queue != null) event(name, "", clock.sample(SystemClock.elapsedRealtime()));
    }

    private File queueFile() throws IOException {
        File directory = getFilesDir();
        if (directory == null) throw new IOException("Analytics storage unavailable");
        return new File(directory, "tv-analytics.jsonl");
    }

    // This runs on the queue worker. Android can wait for apply() writes during lifecycle transitions.
    @SuppressLint("ApplySharedPref")
    private TvMetricsStore.Envelope sessionMetadata(String session) throws JSONException {
        SharedPreferences prefs = TvCloud.prefs(this);
        String install = prefs.getString("metrics_install", "");
        if (install.isEmpty()) {
            install = UUID.randomUUID().toString();
            prefs.edit().putString("metrics_install", install).commit();
        }
        return new TvMetricsStore.Envelope(session, BuildConfig.VERSION_NAME, Build.VERSION.SDK_INT, install,
                DeviceMac.read(), BuildConfig.DEBUG || emulator() ? "test" : "production");
    }

    private static TvMetricsQueue.Response post(byte[] body) throws IOException {
        HttpURLConnection connection = TvCloud.open(TvCloud.BASE + "analytics");
        try (HttpResponse response = new HttpResponse(connection)) {
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setFixedLengthStreamingMode(body.length);
            try (OutputStream out = connection.getOutputStream()) { out.write(body); }
            return new TvMetricsQueue.Response(response.status(), connection.getHeaderField("Retry-After"));
        } finally {
            connection.disconnect();
        }
    }
    @Override public void onActivityResumed(Activity a) {
        if (a instanceof ScreensaverActivity) return; // passive playback is not active usage
        // Home waiting for the user's unlock at boot: no usage yet, and the user's storage is not readable.
        if (a instanceof MainActivity && ((MainActivity) a).waitingForUnlock()) return;
        startAerialCleanup();
        visible = a;
        UmengMetrics.onActivityResumed(a);
        if (queue != null) {
            if (lastPause == 0 || SystemClock.elapsedRealtime()-lastPause >= 1800000) {
                queue.startSession(System.currentTimeMillis());
            }
            clock.start(SystemClock.elapsedRealtime());
            event("screen_view", screen(a), 0);
            handler.removeCallbacks(heartbeat);
            handler.postDelayed(heartbeat, 60000);
        }
    }
    @Override public void onActivityPaused(Activity a) {
        FocusBoundaryMotion.clear(a.getWindow());
        if (visible != a) return;
        UmengMetrics.onActivityPaused(a);
        duration("session_duration"); clock.stop(); lastPause = SystemClock.elapsedRealtime(); visible = null;
        handler.removeCallbacks(heartbeat);
    }
    @Override public void onActivityCreated(Activity a, Bundle b) { FocusBoundaryMotion.install(a.getWindow(), a); }
    @Override public void onActivityStarted(Activity a) { }
    @Override public void onActivityStopped(Activity a) { }
    @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
    @Override public void onActivityDestroyed(Activity a) { FocusBoundaryMotion.clear(a.getWindow()); }
}
