package com.gentv.tv;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.service.notification.NotificationListenerService;

/** Restore the opted-in helper and recheck the visible Home after a real boot. */
public final class DesktopGuardReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action) && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) return;
        PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                if (!DesktopGuard.enabled(context)) return;
                GuardKeep.ensureHomeKey(context);
                if (Build.VERSION.SDK_INT >= 24 && DesktopGuard.revivalEnabled(context))
                    NotificationListenerService.requestRebind(new ComponentName(context, GuardRevival.class));
                if (Intent.ACTION_BOOT_COMPLETED.equals(action)) HomeKeyService.checkBootHome();
            } catch (RuntimeException refused) { android.util.Log.w("GenTV.Guard", "System declined guard recovery"); }
            finally { pending.finish(); }
        }, "DesktopGuardBoot").start();
    }
}
