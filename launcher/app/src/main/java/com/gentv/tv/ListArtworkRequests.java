package com.gentv.tv;

import androidx.collection.LruCache;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/** UI-owned cache and request fan-out. Local reads service the newest attached rows first. */
final class ListArtworkRequests<K, V> {
    private static final int LOCAL_QUEUE_LIMIT = 16;

    interface Load<V> { V run() throws Exception; }
    interface LocalLoad<V> { V run(Validity validity) throws Exception; }
    interface Validity { boolean current(); }
    interface Receive<V> { void show(V value); }

    static final class Binding<V> {
        private final Receive<V> receiver;
        private volatile long generation;

        Binding(Receive<V> receiver) { this.receiver = receiver; }

        void reset() { generation++; }

        private void deliver(long request, V value) {
            if (request == generation) receiver.show(value);
        }
    }

    private final LruCache<K, V> cache;
    private final Executor worker, ui;
    private final int queueLimit;
    private final Map<K, Request> pending = new HashMap<>();
    private final ArrayDeque<Request> waiting = new ArrayDeque<>();
    private boolean running;
    private volatile boolean closed;

    static <K, V> ListArtworkRequests<K, V> local(LruCache<K, V> cache, Executor worker, Executor ui) {
        return new ListArtworkRequests<>(cache, worker, ui, LOCAL_QUEUE_LIMIT);
    }

    ListArtworkRequests(LruCache<K, V> cache, Executor worker, Executor ui) {
        this(cache, worker, ui, 0);
    }

    ListArtworkRequests(LruCache<K, V> cache, Executor worker, Executor ui, int queueLimit) {
        this.cache = cache;
        this.worker = worker;
        this.ui = ui;
        this.queueLimit = queueLimit;
    }

    /** Returns true when the target received a cached value during the call. */
    boolean load(K key, Binding<V> target, Load<V> load) {
        return load(key, target, validity -> load.run());
    }

    boolean load(K key, Binding<V> target, LocalLoad<V> load) {
        if (closed) return false;
        V hit = cache.get(key);
        if (hit != null) {
            target.deliver(target.generation, hit);
            return true;
        }
        Request request = pending.get(key);
        if (request != null && request.add(target)) {
            if (waiting.remove(request)) waiting.addFirst(request);
            return false;
        }
        request = new Request(key, load);
        request.add(target);
        pending.put(key, request);
        if (queueLimit == 0) {
            if (!submit(request)) pending.remove(key);
        } else {
            waiting.addFirst(request);
            if (waiting.size() > queueLimit) {
                Request dropped = waiting.removeLast();
                pending.remove(dropped.key);
            }
            dispatchLocal();
        }
        return false;
    }

    private void dispatchLocal() {
        while (!closed && !running && !waiting.isEmpty()) {
            Request request = waiting.removeFirst();
            if (request.current()) {
                running = true;
                if (submit(request)) return;
                running = false;
            }
            pending.remove(request.key);
        }
    }

    private boolean submit(Request request) {
        try {
            worker.execute(() -> {
                V value = read(request);
                ui.execute(() -> finish(request, value));
            });
            return true;
        } catch (RejectedExecutionException busy) {
            return false;
        }
    }

    private V read(Request request) {
        if (queueLimit != 0 && !request.current()) return null;
        try {
            return request.load.run(request);
        } catch (Exception | OutOfMemoryError | LinkageError unavailable) {
            return null;
        }
    }

    private void finish(Request request, V value) {
        if (pending.get(request.key) == request) pending.remove(request.key);
        if (!closed && value != null) {
            cache.put(request.key, value);
            request.deliver(value);
        }
        if (queueLimit != 0) {
            running = false;
            dispatchLocal();
        }
    }

    void close() {
        closed = true;
        waiting.clear();
        pending.clear();
        cache.evictAll();
    }

    private final class Request implements Validity {
        final K key;
        final LocalLoad<V> load;
        private final Map<Binding<V>, Long> listeners = new WeakHashMap<>();
        private boolean abandoned;

        Request(K key, LocalLoad<V> load) {
            this.key = key;
            this.load = load;
        }

        synchronized boolean add(Binding<V> target) {
            if (abandoned) return false;
            listeners.put(target, target.generation);
            return true;
        }

        @Override public synchronized boolean current() {
            if (closed || abandoned) return false;
            for (Map.Entry<Binding<V>, Long> entry : listeners.entrySet()) {
                Binding<V> target = entry.getKey();
                if (target != null && target.generation == entry.getValue()) return true;
            }
            // A holder returning after the worker abandoned this read needs a fresh request.
            abandoned = true;
            return false;
        }

        void deliver(V value) {
            // Only the UI adds bindings. Once read() completes the worker no longer accesses this map.
            for (Map.Entry<Binding<V>, Long> entry : listeners.entrySet()) {
                Binding<V> target = entry.getKey();
                if (target != null) target.deliver(entry.getValue(), value);
            }
        }
    }
}
