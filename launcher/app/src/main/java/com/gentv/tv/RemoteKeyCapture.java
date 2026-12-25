package com.gentv.tv;

import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;

/** A short-lived, in-process capture shared by the settings screen and the two key services. */
final class RemoteKeyCapture {
    interface Listener { void captured(int keyCode, int scanCode); }
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Listener listener;
    private static int consumedKey;
    private static int consumedScan;
    private static long consumedAt;

    private RemoteKeyCapture() { }

    static synchronized void arm(Listener target) {
        listener = target;
        consumedKey = 0;
        consumedScan = 0;
        consumedAt = 0;
    }

    static synchronized void cancel(Listener target) {
        if (listener == target) listener = null;
    }

    static synchronized boolean active() { return listener != null; }

    static synchronized boolean handle(KeyEvent event) {
        int key = event.getKeyCode();
        long now = android.os.SystemClock.uptimeMillis();
        if (listener == null) return consumedAt != 0 && key == consumedKey
                && event.getScanCode() == consumedScan && now - consumedAt < 1000;
        if (!RemoteKeyMappings.safeButton(event)) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN) return true;
        if (event.getAction() != KeyEvent.ACTION_UP) return true;
        if (event.isCanceled()) return true;
        Listener done = listener;
        listener = null;
        consumedKey = key;
        consumedScan = event.getScanCode();
        consumedAt = now;
        int scan = event.getScanCode();
        MAIN.post(() -> done.captured(key, scan));
        return true;
    }
}
