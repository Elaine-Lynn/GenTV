package com.gentv.tv;

import android.os.Looper;
import java.net.HttpURLConnection;

/**
 * Cancels a request from any thread. On Android 5.x HttpURLConnection.disconnect() drains the unread body over
 * the socket, which throws NetworkOnMainThreadException when Home pauses mid-download; off the main thread
 * the same call is harmless, so a main-thread cancel hands it to a short-lived thread.
 */
final class ConnectionAbort {
    private ConnectionAbort() {}

    static void abort(HttpURLConnection connection) {
        if (connection == null) return;
        if (!onMainThread()) {
            disconnect(connection);
            return;
        }
        Thread worker = new Thread(() -> disconnect(connection), "GenTV-abort");
        worker.setDaemon(true);
        worker.start();
    }

    private static boolean onMainThread() {
        try { return Looper.myLooper() == Looper.getMainLooper(); }
        catch (RuntimeException plainJvm) { return false; }   // local unit tests have no Looper
    }

    private static void disconnect(HttpURLConnection connection) {
        try { connection.disconnect(); } catch (RuntimeException ignored) { }
    }
}
