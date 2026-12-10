package com.gentv.tv;

import java.util.ArrayDeque;
import java.util.Collection;

/** Consume each fallback once, only when firmware immediately returns to the caller. */
final class SettingsFallback<T> {
    static final long BOUNCE_MS = 800;
    private final ArrayDeque<T> remaining;
    private long launchedAt;

    SettingsFallback(Collection<T> remaining, long now) {
        this.remaining = new ArrayDeque<>(remaining);
        launchedAt = now;
    }

    T next(long now) {
        if (now < launchedAt || now - launchedAt > BOUNCE_MS) remaining.clear();
        launchedAt = now;
        return remaining.pollFirst();
    }
}
