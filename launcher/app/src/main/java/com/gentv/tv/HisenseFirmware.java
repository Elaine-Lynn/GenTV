package com.gentv.tv;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.SystemClock;

import java.io.File;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/** Android-based Hisense MSD6A648 firmware as documented in Aerial TV (MIT, copyright 2026 pengchujin). */
final class HisenseFirmware {
    private static final File MIDDLEWARE = new File("/system/lib/hsmwlibs/libhs_dtv_middleware.so");
    private static final String TRANSITION = "com.hisense.tv.tiletransition/.TileTransitionService";
    private static final int ANDROID_CUSTOM = 0x0A02;
    private static final int ANDROID_STORAGE = 0x0901;
    private static final long INPUT_QUIET_MS = 3000;
    private static final int BACKLIGHT_MODE = 0x03000016;
    private static final int BACKLIGHT_VALUE = 0x03000017;
    private static final String SOURCE_INTERFACE = "com.jamdeo.tv.service.ISourceRemoteService";
    private static final FirmwareBinder SOURCE = new FirmwareBinder("com.jamdeo.tv.service/.SourceService",
            SOURCE_INTERFACE);
    private static final FirmwareBinder CONFIG = new FirmwareBinder("com.jamdeo.tv.service/.ConfigurationService",
            "com.jamdeo.tv.service.IConfigurationRemoteService");
    private static final ExecutorService INPUT_WORKER = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean RELEASING = new AtomicBoolean();
    private static volatile long lastInputOpened = -INPUT_QUIET_MS;

    private HisenseFirmware() {}

    static boolean hasBacklight(Context context) {
        return hasMiddleware() && SOURCE.present(context) && CONFIG.present(context);
    }

    private static boolean hasMiddleware() {
        try { return MIDDLEWARE.exists(); }
        catch (SecurityException unavailable) { return false; }
    }

    private static boolean canRelease(Context context) {
        if (!hasMiddleware() || !SOURCE.present(context)) return false;
        try {
            ServiceInfo info = context.getPackageManager().getServiceInfo(ComponentName.unflattenFromString(TRANSITION), 0);
            return SystemSettings.isSystemComponent(info) && info.enabled && info.applicationInfo.enabled;
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            return false;
        }
    }

    static void inputOpened() { lastInputOpened = SystemClock.elapsedRealtime(); }

    static boolean isExternalInput(int source) {
        int group = source & 0xFF00;
        return source > 0 && group != 0x0900 && group != 0x0A00;
    }

    private static void release(Context context, BooleanSupplier stillHome) {
        if (!mayRelease(stillHome)) return;
        IBinder source = SOURCE.get(context);
        if (source == null || !mayRelease(stillHome)) return;
        Integer current = FirmwareBinder.transact(source, SOURCE_INTERFACE, 2, null, Parcel::readInt);
        if (current == null || !isExternalInput(current) || !mayRelease(stillHome)) return;
        if (!select(source, ANDROID_CUSTOM) && mayRelease(stillHome)) select(source, ANDROID_STORAGE);
    }

    private static boolean mayRelease(BooleanSupplier stillHome) {
        return stillHome.getAsBoolean() && SystemClock.elapsedRealtime() - lastInputOpened >= INPUT_QUIET_MS;
    }

    private static boolean select(IBinder target, int source) {
        return Boolean.TRUE.equals(FirmwareBinder.transact(target, SOURCE_INTERFACE, 1,
                data -> data.writeInt(source), reply -> reply.readInt() != 0));
    }

    static Integer backlight(Context context) {
        Integer level = getConfig(context, pictureSource(context), BACKLIGHT_VALUE);
        return level != null && level >= 0 && level <= 30 ? level : null;
    }

    static boolean setBacklight(Context context, int value) {
        int source = pictureSource(context);
        Integer mode = getConfig(context, source, BACKLIGHT_MODE);
        if (mode == null || (mode != 0 && !setConfig(context, source, BACKLIGHT_MODE, 0))) return false;
        if (setConfig(context, source, BACKLIGHT_VALUE, Math.max(0, Math.min(value, 30)))) return true;
        if (mode != 0) setConfig(context, source, BACKLIGHT_MODE, mode);
        return false;
    }

    private static int pictureSource(Context context) {
        Integer current = SOURCE.call(context, 2, null, Parcel::readInt);
        return current == null || current <= 0 ? ANDROID_CUSTOM : current;
    }

    private static Integer getConfig(Context context, int source, int option) {
        return CONFIG.call(context, 2, data -> {
            data.writeInt(source);
            data.writeInt(option);
            data.writeInt(1);
        }, reply -> {
            if (reply.readInt() == 0) return null;
            int type = reply.readInt();
            return type == 1 || type == 7 || type == 14 || type == 128 ? reply.readInt() : null;
        });
    }

    private static boolean setConfig(Context context, int source, int option, int value) {
        return Boolean.TRUE.equals(CONFIG.call(context, 1, data -> {
            data.writeInt(source);
            data.writeInt(option);
            data.writeInt(1);
            data.writeInt(1);
            data.writeInt(value);
        }, reply -> reply.readInt() != 0));
    }

    static final class HomePicture {
        private final Handler handler = new Handler(Looper.getMainLooper());
        private volatile int generation;

        void enter(Context context) {
            leave();
            Context app = context.getApplicationContext();
            if (!canRelease(app)) return;
            int active = generation;
            Runnable attempt = () -> {
                if (active != generation || !RELEASING.compareAndSet(false, true)) return;
                INPUT_WORKER.execute(() -> {
                    try { release(app, () -> active == generation); }
                    finally { RELEASING.set(false); }
                });
            };
            long delay = Math.max(150, INPUT_QUIET_MS - (SystemClock.elapsedRealtime() - lastInputOpened) + 50);
            handler.postDelayed(attempt, delay);
            handler.postDelayed(attempt, delay + 700);
        }

        void leave() {
            generation++;
            handler.removeCallbacksAndMessages(null);
        }
    }
}
