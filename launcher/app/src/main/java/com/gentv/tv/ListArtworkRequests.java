package com.gentv.tv;

import androidx.collection.LruCache;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/** UI-owned cache and request fan-out. Only the load itself runs off the UI thread. */
final class ListArtworkRequests<K, V> {
    interface Load<V> { V run() throws Exception; }
    interface Receive<V> { void show(V value); }

    static final class Binding<V> {
        private final Receive<V> receiver;
        private long generation;

        Binding(Receive<V> receiver) { this.receiver = receiver; }

        void reset() { generation++; }

        private void deliver(long request, V value) {
            if (request == generation) receiver.show(value);
        }
    }

    private final LruCache<K, V> cache;
    private final Executor worker, ui;
    private final Map<K, Map<Binding<V>, Long>> pending = new HashMap<>();
    private boolean closed;

    ListArtworkRequests(LruCache<K, V> cache, Executor worker, Executor ui) {
        this.cache = cache;
        this.worker = worker;
        this.ui = ui;
    }

    /** Returns true when the target received a cached value during the call. */
    boolean load(K key, Binding<V> target, Load<V> load) {
        if (closed) return false;
        V hit = cache.get(key);
        if (hit != null) {
            target.deliver(target.generation, hit);
            return true;
        }
        Map<Binding<V>, Long> listeners = pending.get(key);
        if (listeners != null) {
            listeners.put(target, target.generation);
            return false;
        }
        listeners = new WeakHashMap<>();
        listeners.put(target, target.generation);
        pending.put(key, listeners);
        try {
            worker.execute(() -> {
                V value = read(load);
                ui.execute(() -> finish(key, value));
            });
        } catch (RejectedExecutionException busy) {
            pending.remove(key);
        }
        return false;
    }

    private V read(Load<V> load) {
        try {
            return load.run();
        } catch (Exception | OutOfMemoryError | LinkageError unavailable) {
            return null;
        }
    }

    private void finish(K key, V value) {
        Map<Binding<V>, Long> listeners = pending.remove(key);
        if (closed || value == null) return;
        cache.put(key, value);
        for (Map.Entry<Binding<V>, Long> request : listeners.entrySet()) {
            Binding<V> target = request.getKey();
            if (target != null) target.deliver(request.getValue(), value);
        }
    }

    void close() {
        closed = true;
        pending.clear();
        cache.evictAll();
    }
}
