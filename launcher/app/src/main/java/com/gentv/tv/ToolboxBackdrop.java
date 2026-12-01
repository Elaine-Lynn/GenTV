package com.gentv.tv;

import java.lang.ref.WeakReference;

/** Main-thread visibility signal for the translucent toolbox; never retains an Activity. */
final class ToolboxBackdrop {
    private static boolean visible;
    private static WeakReference<Object> owner = new WeakReference<>(null);
    private static WeakReference<Runnable> observer = new WeakReference<>(null);

    static boolean visible() { return visible; }
    static void observe(Runnable listener) { observer = new WeakReference<>(listener); listener.run(); }
    static void stopObserving(Runnable listener) { if (observer.get() == listener) observer.clear(); }
    static void visible(Object source, boolean value) {
        if (value) owner = new WeakReference<>(source);
        else {
            // A replaced panel can be destroyed after its replacement became visible.
            if (owner.get() != source) return;
            owner.clear();
        }
        if (visible == value) return;
        visible = value;
        Runnable listener = observer.get();
        if (listener != null) listener.run();
    }
}
