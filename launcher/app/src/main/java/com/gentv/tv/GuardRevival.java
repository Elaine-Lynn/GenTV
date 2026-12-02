package com.gentv.tv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.UserManager;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import androidx.annotation.RequiresApi;

/**
 * Starts this launcher's process after the firmware has killed it.
 *
 * A notification listener keeps its approval across a force stop, and the system binds it again
 * once the process is gone. That rebind is what brings Home back on TCL and Xiaomi. No notification
 * is read. Enable with {@code cmd notification allow_listener com.gentv.tv/.GuardRevival}.
 */
@RequiresApi(18)
public class GuardRevival extends NotificationListenerService {
    private BroadcastReceiver unlocked;
    private final android.os.Handler recovery = new android.os.Handler(android.os.Looper.getMainLooper());
    private int attempt;
    private boolean closed;
    private final Runnable retry = new Runnable() {
        @Override public void run() {
            if (closed || !DesktopGuard.enabled(GuardRevival.this) || HomeKeyService.isRunning()) return;
            GuardKeep.ensureHomeKey(GuardRevival.this);
            if (DesktopGuard.interactive(GuardRevival.this)) {
                if (attempt == 2 && DesktopGuard.securePermission(GuardRevival.this) && DesktopGuard.homeKeyEnabled(GuardRevival.this)) {
                    DesktopGuard.writeOwnService(GuardRevival.this, false);
                    recovery.postDelayed(() -> {
                        if (!closed && DesktopGuard.enabled(GuardRevival.this) && DesktopGuard.interactive(GuardRevival.this))
                            DesktopGuard.writeOwnService(GuardRevival.this, true);
                    }, 1000);
                }
            }
            if (++attempt < 6) recovery.postDelayed(this, Math.min(16000, 1000L << attempt));
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        startRecovery();
    }

    private void startRecovery() {
        recovery.removeCallbacks(retry);attempt = 0;
        if (!closed) recovery.post(retry);
    }

    @Override public void onNotificationPosted(StatusBarNotification notification) { }
    @Override public void onNotificationRemoved(StatusBarNotification notification) { }

    @Override
    public void onListenerConnected() {
        startRecovery();
        UserManager users = CompatApi.service(this, UserManager.class);
        if (users != null && !CompatApi.userUnlocked(users)) {
            if (unlocked != null) return;
            unlocked = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    stopWaiting();
                    GuardKeep.ensureHomeKey(GuardRevival.this);
                    startRecovery();
                }
            };
            registerReceiver(unlocked, new IntentFilter(Intent.ACTION_USER_UNLOCKED));
            if (CompatApi.userUnlocked(users)) {
                stopWaiting();
                GuardKeep.ensureHomeKey(this);
            }
            return;
        }
        GuardKeep.ensureHomeKey(this);
    }

    private void stopWaiting() {
        if (unlocked == null) return;
        try {
            unregisterReceiver(unlocked);
        } catch (RuntimeException ignored) {
        }
        unlocked = null;
    }

    @Override
    public void onDestroy() {
        closed = true;
        recovery.removeCallbacksAndMessages(null);
        stopWaiting();
        super.onDestroy();
    }
}
