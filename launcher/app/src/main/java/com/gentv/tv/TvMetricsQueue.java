package com.gentv.tv;

import org.json.JSONException;

import java.io.File;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.DoubleSupplier;
import java.util.function.LongSupplier;
import java.util.logging.Logger;

/** Owns the queue and retry state on one worker while POSTs run on the network executor. */
final class TvMetricsQueue {
    private static final int[] RETRY_SECONDS = {30, 60, 120, 300, 900, 1800};
    private static final int MAX_RETRY_SECONDS = RETRY_SECONDS[RETRY_SECONDS.length - 1];

    interface QueueFile { File get() throws IOException; }
    interface SessionMetadata { TvMetricsStore.Envelope create(String session) throws JSONException; }
    interface Transport { Response post(byte[] body) throws IOException; }

    static final class Response {
        final int status;
        final String retryAfter;

        Response(int status, String retryAfter) {
            this.status = status;
            this.retryAfter = retryAfter;
        }

        boolean rejected() {
            return status >= 400 && status < 500 && status != 408 && status != 429;
        }
    }

    private final QueueFile file;
    private final SessionMetadata metadata;
    private final Executor worker;
    private final Executor network;
    private final Transport transport;
    private final LongSupplier wallTime;
    private final LongSupplier elapsedTime;
    private final DoubleSupplier jitter;
    private TvMetricsStore store;
    private TvMetricsStore.Envelope envelope;
    private int sequence;
    private boolean sending;
    private int failures;
    private long retryAt;

    TvMetricsQueue(QueueFile file, SessionMetadata metadata, Executor worker, Executor network, Transport transport,
                   LongSupplier wallTime, LongSupplier elapsedTime, DoubleSupplier jitter) {
        this.file = file;
        this.metadata = metadata;
        this.worker = worker;
        this.network = network;
        this.transport = transport;
        this.wallTime = wallTime;
        this.elapsedTime = elapsedTime;
        this.jitter = jitter;
    }

    void startSession(long occurredAt) {
        worker.execute(() -> {
            envelope = null;
            sequence = 0;
            enqueue(occurredAt, "app_open", "", 0);
        });
    }

    void record(long occurredAt, String name, String value, int seconds) {
        worker.execute(() -> enqueue(occurredAt, name, value, seconds));
    }

    private void enqueue(long occurredAt, String name, String value, int seconds) {
        try {
            if (store == null) store = new TvMetricsStore(file.get());
            if (!("session_duration".equals(name) && seconds <= 0)) {
                if (envelope == null) envelope = metadata.create(UUID.randomUUID().toString());
                store.append(envelope, UUID.randomUUID().toString(), occurredAt, sequence++, name, value, seconds);
            }
            flush(false);
        } catch (IOException | JSONException failure) {
            logStorageFailure();
        }
    }

    private void flush(boolean afterRejection) throws IOException {
        long now = wallTime.getAsLong();
        store.expire(now);
        store.save();
        if (sending || elapsedTime.getAsLong() < retryAt || store.isEmpty()
                || !(afterRejection || store.isDue(now))) return;
        TvMetricsStore.Batch batch = store.nextBatch();
        sending = true;
        network.execute(() -> {
            Response response = post(batch);
            worker.execute(() -> finish(batch, response));
        });
    }

    private Response post(TvMetricsStore.Batch batch) {
        try {
            return transport.post(batch.body);
        } catch (IOException | RuntimeException failure) {
            return new Response(0, null);
        }
    }

    private void finish(TvMetricsStore.Batch batch, Response response) {
        sending = false;
        boolean rejected = response.rejected();
        if (response.status == 204 || rejected) {
            store.remove(batch);
            if (!rejected) {
                failures = 0;
                retryAt = 0;
            }
            try {
                flush(rejected);
            } catch (IOException failure) {
                logStorageFailure();
            }
        } else {
            int retrySeconds = retryAfterSeconds(response.retryAfter);
            long baseDelay = RETRY_SECONDS[failures] * 1000L;
            long delay = retrySeconds >= 0 ? retrySeconds * 1000L
                    : Math.min(MAX_RETRY_SECONDS * 1000L, baseDelay + (long) (baseDelay * 0.2 * jitter.getAsDouble()));
            retryAt = elapsedTime.getAsLong() + delay;
            failures = Math.min(failures + 1, RETRY_SECONDS.length - 1);
        }
    }

    private static int retryAfterSeconds(String header) {
        if (header == null) return -1;
        String seconds = header.trim();
        if (seconds.isEmpty()) return -1;
        int delay = 0;
        for (int i = 0; i < seconds.length(); i++) {
            char digit = seconds.charAt(i);
            if (digit < '0' || digit > '9') return -1;
            delay = Math.min(MAX_RETRY_SECONDS, delay * 10 + digit - '0');
        }
        return delay;
    }

    private static void logStorageFailure() {
        Logger.getLogger(TvMetricsQueue.class.getName()).warning("Cannot persist TV analytics queue");
    }
}
