package com.gentv.tv;

import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** UI-thread ownership of wallpaper requests and their single terminal result. */
final class WallpaperLoad<T> {
    private final Executor ui;
    private volatile long requestId;
    private volatile boolean active;

    WallpaperLoad(Executor ui) { this.ui = ui; }

    long begin() {
        requestId++;
        active = true;
        return requestId;
    }

    boolean current(long request) { return active && requestId == request; }

    void invalidate() { active = false; }

    boolean finish(long request) {
        if (!current(request)) return false;
        invalidate();
        return true;
    }

    void publish(long request, Runnable update) {
        ui.execute(() -> { if (current(request)) update.run(); });
    }

    void run(long request, Callable<T> work, BiConsumer<T, Throwable> completed) {
        run(request, work, completed, unused -> { });
    }

    void run(long request, Callable<T> work, BiConsumer<T, Throwable> completed, Consumer<T> discarded) {
        if (!current(request)) return;
        T value = null;
        Throwable failure = null;
        try { value = work.call(); }
        catch (Throwable error) { failure = error; }
        T result = value;
        Throwable error = failure;
        ui.execute(() -> {
            if (finish(request)) completed.accept(result, error);
            else if (result != null) discarded.accept(result);
        });
    }
}
