package com.gentv.tv;

import android.annotation.TargetApi;
import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.ComponentName;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import java.util.function.BiConsumer;

/** Background fallback for stock launchers that omit accessibility window events. API 21+. */
@TargetApi(21)
final class DesktopGuardUsageProbe {
    private final Context app;
    private final BiConsumer<ComponentName, Long> callback;
    private final HandlerThread thread = new HandlerThread("GenTVHomeUsage");
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Handler worker;
    private volatile boolean closed;
    private long previousQuery;
    private DesktopGuardUsageState state = new DesktopGuardUsageState();

    static boolean allowed(Context context) {
        if (Build.VERSION.SDK_INT < 21) return false;
        try {
            AppOpsManager ops = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
            return ops != null && ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(), context.getPackageName()) == AppOpsManager.MODE_ALLOWED;
        } catch (RuntimeException unavailable) { return false; }
    }

    DesktopGuardUsageProbe(Context context, BiConsumer<ComponentName, Long> callback) {
        app = context.getApplicationContext(); this.callback = callback;
        thread.start(); worker = new Handler(thread.getLooper()); worker.post(poll);
    }

    void stop() {
        closed = true; worker.removeCallbacksAndMessages(null); main.removeCallbacksAndMessages(null);
        thread.quitSafely();
    }

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (closed) return;
            try {
                if (DesktopGuard.enabled(app) && DesktopGuard.interactive(app) && DesktopGuard.unlocked(app) && allowed(app)) {
                    long now = System.currentTimeMillis();
                    if (now < previousQuery) { previousQuery = 0; state = new DesktopGuardUsageState(); }
                    long from = previousQuery == 0 ? Math.max(0, now - 86_400_000L) : Math.max(0, previousQuery - 2000);
                    UsageStatsManager usage = (UsageStatsManager) app.getSystemService(Context.USAGE_STATS_SERVICE);
                    if (usage != null) {
                        // Some TV clocks/buckets return nothing with a wall-clock upper bound.
                        UsageEvents events;
                        try { events = usage.queryEvents(from, Long.MAX_VALUE); }
                        catch (RuntimeException unsupportedUpperBound) { events = null; }
                        if (events == null || !events.hasNextEvent()) events = usage.queryEvents(from, now);
                        if (events != null) {
                            UsageEvents.Event event = new UsageEvents.Event();
                            while (!closed && events.hasNextEvent()) {
                                events.getNextEvent(event);
                                state.event(event.getEventType(), event.getTimeStamp(), event.getPackageName(), event.getClassName(), now);
                            }
                            previousQuery = now;
                            if (state.packageName() != null) {
                                ComponentName current = new ComponentName(state.packageName(), state.className());
                                long eventAt = state.eventUptime(System.currentTimeMillis(), SystemClock.uptimeMillis());
                                main.post(() -> { if (!closed) callback.accept(current, eventAt); });
                            }
                        }
                    }
                } else { previousQuery = 0; state = new DesktopGuardUsageState(); }
            } catch (RuntimeException unavailable) {
                // No foreground evidence means no redirect; a later poll may succeed after unlock/grant.
                previousQuery = 0; state = new DesktopGuardUsageState();
            } finally { if (!closed) worker.postDelayed(this, 1000); }
        }
    };
}
