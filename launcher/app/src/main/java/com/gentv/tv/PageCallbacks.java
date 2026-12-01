package com.gentv.tv;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import java.lang.ref.WeakReference;

/** A slow request may outlive cancellation (notably DNS); it must not own the page. */
final class PageCallbacks<T extends Activity> {
    interface Result<T> { void show(T page); }
    private final WeakReference<T> target;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile boolean closed;

    PageCallbacks(T page) { target = new WeakReference<>(page); }

    void post(Result<T> result) {
        if (closed) return;
        handler.post(() -> {
            T page = target.get();
            if (!closed && page != null && !page.isFinishing() && !page.isDestroyed()) result.show(page);
        });
    }

    void close() {
        closed = true;
        target.clear();
        handler.removeCallbacksAndMessages(null);
    }
}
