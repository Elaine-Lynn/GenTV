package com.gentv.tv;

import java.util.ArrayDeque;
import java.util.Collection;

/** Consume each fallback once, with a longer return window only after an observed stock Home. */
final class SettingsFallback<T> {
    static final long BOUNCE_MS = 800;
    static final long STOCK_RETURN_MS = 2500;
    private final ArrayDeque<T> remaining;
    private final boolean watchStockHome;
    private long launchedAt;
    private boolean coveredByStockHome;

    SettingsFallback(Collection<T> remaining, long now) {
        this(remaining, now, false);
    }

    SettingsFallback(Collection<T> remaining, long now, boolean watchStockHome) {
        this.remaining = new ArrayDeque<>(remaining);
        this.watchStockHome = watchStockHome;
        launchedAt = now;
    }

    void stockHomeSeen(long eventAt) {
        if (acceptsStockHome(eventAt)) coveredByStockHome = true;
    }

    boolean acceptsStockHome(long eventAt) {
        return watchStockHome && !remaining.isEmpty() && within(eventAt, STOCK_RETURN_MS);
    }

    boolean returningFromStockHome(long now) {
        return coveredByStockHome && within(now, STOCK_RETURN_MS);
    }

    private boolean within(long now, long limit) {
        return now >= launchedAt && now - launchedAt <= limit;
    }

    T next(long now) {
        if (!within(now, BOUNCE_MS) && !returningFromStockHome(now)) remaining.clear();
        launched(now);
        return remaining.pollFirst();
    }

    void launched(long now) {
        launchedAt = now;
        coveredByStockHome = false;
    }
}
