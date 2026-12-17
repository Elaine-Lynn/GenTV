package com.gentv.tv;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import okhttp3.Dns;

/** Resolves the configured API host. The last successful answer is reserved for an outage. */
final class FallbackDns implements Dns {
    interface Cache {
        List<InetAddress> load(String host);
        void save(String host, List<InetAddress> addresses);
    }

    interface Clock { long elapsedMillis(); }

    static final long SYSTEM_TIMEOUT_MS = 2500;
    static final long DOH_PREFERENCE_MS = TimeUnit.MINUTES.toMillis(5);

    private final String apiHost;
    private final Dns system;
    private final Dns primary;
    private final Dns secondary;
    private final Cache cache;
    private final Clock clock;
    private final long systemTimeoutMs;
    // A native DNS lookup can ignore interrupts. Bound the worker and discard expired queued work.
    private final ThreadPoolExecutor systemWorker = new ThreadPoolExecutor(0, 1, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1), work -> {
                Thread thread = new Thread(work, "GenTV-system-dns");
                thread.setDaemon(true);
                return thread;
            });

    private FutureTask<List<InetAddress>> inFlight;
    // These are updated only by the owner of the in-flight lookup.
    private Dns preferredDoh;
    private long preferUntil;
    private List<InetAddress> lastAnswer = Collections.emptyList();

    FallbackDns(String apiHost, Dns system, Dns primary, Dns secondary, Cache cache,
                Clock clock, long systemTimeoutMs) {
        this.apiHost = apiHost;
        this.system = system;
        this.primary = primary;
        this.secondary = secondary;
        this.cache = cache;
        this.clock = clock;
        this.systemTimeoutMs = systemTimeoutMs;
    }

    @Override public List<InetAddress> lookup(String host) throws UnknownHostException {
        if (!apiHost.equalsIgnoreCase(host)) return system.lookup(host);
        FutureTask<List<InetAddress>> lookup;
        boolean owner;
        synchronized (this) {
            owner = inFlight == null;
            if (owner) inFlight = new FutureTask<>(this::resolve);
            lookup = inFlight;
        }
        if (owner) {
            try { lookup.run(); }
            finally {
                synchronized (this) { inFlight = null; }
            }
        }
        try {
            return lookup.get();
        } catch (InterruptedException stopped) {
            throw interrupted(stopped);
        } catch (ExecutionException failed) {
            Throwable cause = failed.getCause();
            if (cause instanceof UnknownHostException) throw (UnknownHostException) cause;
            if (cause instanceof RuntimeException) throw (RuntimeException) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw unresolved(cause);
        }
    }

    private List<InetAddress> resolve() throws UnknownHostException {
        checkInterrupted();
        boolean dohFirst = preferredDoh != null && clock.elapsedMillis() < preferUntil;
        if (!dohFirst) {
            List<InetAddress> addresses = lookupSystem();
            if (!addresses.isEmpty()) return remember(addresses);
        }

        Dns first = dohFirst ? preferredDoh : primary;
        Dns second = first == primary ? secondary : primary;
        List<InetAddress> addresses = lookupDoh(first);
        Dns successful = first;
        if (addresses.isEmpty()) {
            addresses = lookupDoh(second);
            successful = second;
        }
        if (!addresses.isEmpty()) {
            preferredDoh = successful;
            // A fixed window leaves room to probe for system recovery even under continuous use.
            if (!dohFirst) preferUntil = clock.elapsedMillis() + DOH_PREFERENCE_MS;
            return remember(addresses);
        }

        if (dohFirst) {
            addresses = lookupSystem();
            if (!addresses.isEmpty()) {
                preferredDoh = null;
                return remember(addresses);
            }
        }
        if (lastAnswer.isEmpty()) lastAnswer = cache.load(apiHost);
        if (!lastAnswer.isEmpty()) return lastAnswer;
        throw unresolved(null);
    }

    private List<InetAddress> lookupSystem() throws UnknownHostException {
        FutureTask<List<InetAddress>> lookup = new FutureTask<>(() -> system.lookup(apiHost));
        systemWorker.execute(lookup);
        try {
            return lookup.get(systemTimeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException failed) {
            return Collections.emptyList();
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof Error) throw (Error) failed.getCause();
            return Collections.emptyList();
        } catch (InterruptedException stopped) {
            throw interrupted(stopped);
        } finally {
            lookup.cancel(true);
            systemWorker.remove(lookup);
        }
    }

    private List<InetAddress> lookupDoh(Dns provider) throws UnknownHostException {
        checkInterrupted();
        try {
            List<InetAddress> addresses = provider.lookup(apiHost);
            checkInterrupted();
            return addresses;
        } catch (UnknownHostException failed) {
            if (failed.getCause() instanceof InterruptedException) throw interrupted(failed.getCause());
            checkInterrupted();
            return Collections.emptyList();
        }
    }

    private List<InetAddress> remember(List<InetAddress> addresses) {
        lastAnswer = Collections.unmodifiableList(new ArrayList<>(addresses));
        cache.save(apiHost, lastAnswer);
        return lastAnswer;
    }

    private void checkInterrupted() throws UnknownHostException {
        if (Thread.currentThread().isInterrupted()) throw unresolved(new InterruptedException());
    }

    private UnknownHostException interrupted(Throwable cause) {
        Thread.currentThread().interrupt();
        return unresolved(cause);
    }

    private UnknownHostException unresolved(Throwable cause) {
        UnknownHostException error = new UnknownHostException("Unable to resolve " + apiHost);
        if (cause != null) error.initCause(cause);
        return error;
    }
}
