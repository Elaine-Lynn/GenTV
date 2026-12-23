package com.gentv.tv;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import androidx.multidex.MultiDex;
import org.json.JSONArray;
import org.json.JSONObject;
import java.net.HttpURLConnection;
import java.nio.charset.Charset;
import java.util.ArrayDeque;
import java.util.UUID;

/** Schema 3, always on when the GenTV API is configured: optional factory MAC, installation ID fallback, no app names or input text. */
public final class TvMetrics extends Application implements Application.ActivityLifecycleCallbacks {
    private static TvMetrics instance;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final MetricsClock clock = new MetricsClock();
    private final ArrayDeque<JSONObject> pending = new ArrayDeque<>();
    private Activity visible;
    private volatile String session = UUID.randomUUID().toString();
    private int sequence;
    private long lastPause;
    private boolean sending;
    private boolean aerialCleanupStarted;
    private final Runnable heartbeat = new Runnable() {
        @Override public void run() {
            if (visible == null) return;
            duration("heartbeat"); flush();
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
        instance = this;
        // One crash handler at a time (Umeng's advice): U-APM takes over where it runs.
        if (!UmengMetrics.apmEnabled()) CrashRecorder.install(this);
        LegacyTrust.install(this);
        TvHttp.initialize(this);
        UmengMetrics.prepare(this);
        registerActivityLifecycleCallbacks(this);
        startAerialCleanup();
    }

    /** Reclaim old aerial caches once credential-encrypted storage is readable. */
    private void startAerialCleanup() {
        if (aerialCleanupStarted
                || !CompatApi.userUnlocked(CompatApi.service(this, android.os.UserManager.class))) return;
        aerialCleanupStarted = true;
        Thread cacheCleanup = new Thread(() -> {
            try { new AerialCache(new java.io.File(getFilesDir(), "aerial-cache")).trim(); }
            catch (java.io.IOException | RuntimeException failure) {
                android.util.Log.w("GenTV.Aerial", "Cannot trim screensaver cache", failure);
            }
        }, "GenTV-aerial-cleanup");
        cacheCleanup.setDaemon(true);
        cacheCleanup.start();
    }
    static boolean enabled(Context c) { return TvCloud.enabled(); }
    static boolean emulator() {
        return Build.FINGERPRINT.startsWith("generic") || Build.FINGERPRINT.contains("emulator")
                || Build.MODEL.contains("sdk_gphone") || Build.MODEL.contains("Emulator") || Build.PRODUCT.contains("sdk");
    }
    static void action(Context c, String value) {
        UmengMetrics.action(c, value);
        if (instance != null && enabled(c)) { instance.event("action", value, 0); instance.flush(); }
    }
    private static String screen(Activity a) {
        if (a instanceof MainActivity) return "home";
        if (a instanceof LauncherSettingsActivity || a instanceof HomeSettingsActivity) return "launcher_settings";
        if (a instanceof QuickSettingsActivity) return "quick_settings";
        if (a instanceof CloudSettingsActivity) return "update";
        return "other";
    }

    private void event(String name, String value, int seconds) {
        if (!enabled(this)) return;
        try {
            while (pending.size() >= 100) pending.removeFirst();
            pending.addLast(new JSONObject().put("event_id", UUID.randomUUID().toString())
                    .put("occurred_at", System.currentTimeMillis()).put("sequence", sequence++)
                    .put("name", name).put("value", value).put("foreground_seconds", seconds));
        } catch (Exception ignored) { }
    }
    private void duration(String name) { if (enabled(this)) event(name, "", clock.sample(SystemClock.elapsedRealtime())); }
    private void flush() {
        if (sending || pending.isEmpty() || !enabled(this)) return;
        try {
            while (!pending.isEmpty() && System.currentTimeMillis()-pending.peekFirst().optLong("occurred_at") > 86400000L) pending.removeFirst();
            if (pending.isEmpty()) return;
            String install = TvCloud.prefs(this).getString("metrics_install", "");
            if (install.isEmpty()) {
                install = UUID.randomUUID().toString();
                TvCloud.prefs(this).edit().putString("metrics_install", install).apply();
            }
            JSONArray events = new JSONArray();
            for (JSONObject e : pending) { if (events.length() >= 50) break; events.put(e); }
            String current = session;
            String body = new JSONObject().put("schema_version", 3).put("app", "gentv_tv")
                    .put("app_version", BuildConfig.VERSION_NAME).put("android_sdk", Build.VERSION.SDK_INT)
                    .put("install_id", install).put("mac_address", DeviceMac.read()).put("session_id", current)
                    .put("traffic", BuildConfig.DEBUG || emulator() ? "test" : "production")
                    .put("events", events).toString();
            sending = true;
            TvCloud.IO.execute(() -> {
                boolean accepted = false;
                if (enabled(this) && current.equals(session)) {
                    HttpURLConnection c = null;
                    try {
                        c = TvCloud.open(TvCloud.BASE + "analytics"); c.setRequestMethod("POST"); c.setDoOutput(true);
                        c.setRequestProperty("Content-Type", "application/json");
                        try (java.io.OutputStream out = c.getOutputStream()) { out.write(body.getBytes(Charset.forName("UTF-8"))); }
                        try (HttpResponse response = new HttpResponse(c)) {
                            accepted = response.status() == 204;
                        }
                    } catch (Exception ignored) { }
                    finally { if (c != null) c.disconnect(); }
                }
                boolean ok = accepted;
                handler.post(() -> {
                    sending = false;
                    if (ok && current.equals(session)) {
                        for (int i = 0; i < events.length(); i++) pending.remove(events.optJSONObject(i));
                        flush();
                    } else if (!current.equals(session)) flush();
                });
            });
        } catch (Exception ignored) { sending = false; }
    }
    @Override public void onActivityResumed(Activity a) {
        if (a instanceof ScreensaverActivity) return; // passive playback is not active usage
        // Home waiting for the user's unlock at boot: no usage yet, and the user's storage is not readable.
        if (a instanceof MainActivity && ((MainActivity) a).waitingForUnlock()) return;
        startAerialCleanup();
        visible = a;
        UmengMetrics.onActivityResumed(a);
        if (enabled(this)) {
            if (lastPause == 0 || SystemClock.elapsedRealtime()-lastPause >= 1800000) {
                pending.clear(); session = UUID.randomUUID().toString(); sequence = 0; event("app_open", "", 0);
            }
            clock.start(SystemClock.elapsedRealtime()); event("screen_view", screen(a), 0); flush();
        }
        handler.removeCallbacks(heartbeat); handler.postDelayed(heartbeat, 60000);
    }
    @Override public void onActivityPaused(Activity a) {
        if (visible != a) return;
        UmengMetrics.onActivityPaused(a);
        duration("session_duration"); clock.stop(); lastPause = SystemClock.elapsedRealtime(); visible = null;
        handler.removeCallbacks(heartbeat); flush();
    }
    @Override public void onActivityCreated(Activity a, Bundle b) { }
    @Override public void onActivityStarted(Activity a) { }
    @Override public void onActivityStopped(Activity a) { }
    @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
    @Override public void onActivityDestroyed(Activity a) { }
}
