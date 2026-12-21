package com.gentv.tv;

import android.app.Activity;
import android.app.Dialog;

import java.util.function.Consumer;

/** Owns one transient window on the activity's main thread. */
final class DialogSlot<T> {
    private final Consumer<T> dismiss;
    private T current;
    private boolean closed;

    DialogSlot(Consumer<T> dismiss) {
        this.dismiss = dismiss;
    }

    boolean replace(T next) {
        if (closed) return false;
        dismiss();
        current = next;
        return true;
    }

    boolean clear(T old) {
        if (current != old) return false;
        current = null;
        return true;
    }

    void dismiss() {
        T old = current;
        current = null;
        if (old != null) dismiss.accept(old);
    }

    void close() {
        closed = true;
        dismiss();
    }

    static <D extends Dialog> boolean show(Activity activity, DialogSlot<D> slot, D dialog) {
        return show(activity, slot, dialog, null);
    }

    static <D extends Dialog> boolean show(Activity activity, DialogSlot<D> slot, D dialog, Runnable onDismiss) {
        if (activity.isFinishing() || activity.isDestroyed() || !slot.replace(dialog)) return false;
        dialog.setOnDismissListener(ignored -> {
            if (slot.clear(dialog) && onDismiss != null && !activity.isFinishing() && !activity.isDestroyed()) {
                onDismiss.run();
            }
        });
        dialog.show();
        return true;
    }
}
