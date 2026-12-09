package com.gentv.tv;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import androidx.annotation.RequiresApi;
import java.io.FileDescriptor;
import java.io.PrintWriter;

/** Empty notification listener: Android's binding can revive the process; no notification is read. */
@RequiresApi(18)
public class GuardRevival extends NotificationListenerService {
    private static volatile GuardRevival running;
    private volatile boolean connected;
    private BroadcastReceiver unlocked;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final DesktopGuardRecovery recovery = new DesktopGuardRecovery(new DesktopGuardRecovery.Queue() {
        public void post(Runnable work, long delay) { handler.postDelayed(work, delay); }
        public void cancel(Runnable work) { handler.removeCallbacks(work); }
    }, new DesktopGuardRecovery.Platform() {
        public boolean enabled() { return !DesktopGuard.unlocked(GuardRevival.this) || DesktopGuard.enabled(GuardRevival.this); }
        public boolean unlocked() { return DesktopGuard.unlocked(GuardRevival.this); }
        public boolean interactive() { return DesktopGuard.interactive(GuardRevival.this); }
        public boolean bound() { return HomeKeyService.isRunning(); }
        public void ensure() { GuardKeep.ensureHomeKey(GuardRevival.this); }
        public boolean canRebind() { return DesktopGuard.securePermission(GuardRevival.this) && DesktopGuard.homeKeyEnabled(GuardRevival.this); }
        public boolean remove() { return DesktopGuard.writeOwnService(GuardRevival.this, false, false); }
        public void add() { DesktopGuard.writeOwnService(GuardRevival.this, true, false); }
        public void cancelledRebind() { DesktopGuard.restoreSharedService(GuardRevival.this); }
    });

    static boolean connected() { GuardRevival service = running; return service != null && service.connected; }
    static void requestRecovery(Context context) {
        GuardRevival service = running;
        if (service != null) service.handler.post(service.recovery::start);
        if (Build.VERSION.SDK_INT >= 24 && !connected() && DesktopGuard.revivalEnabled(context)) {
            try { requestRebind(new ComponentName(context, GuardRevival.class)); }
            catch (RuntimeException refused) { android.util.Log.w("GenTV.Guard", "Listener rebind declined"); }
        }
    }
    static void stopRecovery() {
        GuardRevival service = running;
        if (service != null) service.handler.post(service.recovery::stop);
    }

    @Override public void onCreate() {
        super.onCreate();
        running = this;
        // Watch from creation: some firmwares omit onListenerConnected while the user is locked.
        if (Build.VERSION.SDK_INT >= 24) {
            unlocked = new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    GuardKeep.ensureHomeKey(GuardRevival.this);
                    recovery.start();
                }
            };
            try { registerReceiver(unlocked, new IntentFilter(Intent.ACTION_USER_UNLOCKED)); }
            catch (RuntimeException refused) { unlocked = null; }
        }
        recovery.start();
    }
    @Override public IBinder onBind(Intent intent) {
        IBinder binder = super.onBind(intent);
        // API 18–20 have a system binding, but no onListenerConnected callback.
        if (Build.VERSION.SDK_INT < 21) connected = binder != null;
        return binder;
    }
    @Override public boolean onUnbind(Intent intent) {
        if (Build.VERSION.SDK_INT < 21) connected = false;
        return super.onUnbind(intent);
    }
    @Override public void onListenerConnected() {
        connected = true;
        GuardKeep.ensureHomeKey(this);
        recovery.start();
    }
    @Override public void onListenerDisconnected() {
        connected = false;
        recovery.stop();
        if (DesktopGuard.enabled(this)) requestRecovery(this);
    }
    @Override public void onNotificationPosted(StatusBarNotification notification) { }
    @Override public void onNotificationRemoved(StatusBarNotification notification) { }
    @Override protected void dump(FileDescriptor fd, PrintWriter writer, String[] args) {
        writer.println("GenTV guard: enabled=" + DesktopGuard.enabled(this) + " bound=" + HomeKeyService.isRunning()
                + " listenerConnected=" + connected + " recovering=" + recovery.active() + " attempts=" + recovery.attempts());
    }
    @Override public void onDestroy() {
        if (running == this) running = null;
        connected = false;
        recovery.stop();
        handler.removeCallbacksAndMessages(null);
        if (unlocked != null) try { unregisterReceiver(unlocked); } catch (RuntimeException ignored) { }
        super.onDestroy();
    }
}
