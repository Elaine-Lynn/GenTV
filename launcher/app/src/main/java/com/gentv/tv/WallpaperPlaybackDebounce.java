package com.gentv.tv;

import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Moving between rows changes the backdrop immediately, but only a settled row changes playback. */
final class WallpaperPlaybackDebounce {
    private static final long SETTLE_MS = 180;
    private final BiConsumer<Runnable, Long> post;
    private final Consumer<Runnable> remove;
    private Runnable pending;

    WallpaperPlaybackDebounce(BiConsumer<Runnable, Long> post, Consumer<Runnable> remove) {
        this.post = post;
        this.remove = remove;
    }

    void change(Runnable action) {
        cancel();
        pending = () -> {
            pending = null;
            action.run();
        };
        post.accept(pending, SETTLE_MS);
    }

    void cancel() {
        if (pending != null) remove.accept(pending);
        pending = null;
    }
}
