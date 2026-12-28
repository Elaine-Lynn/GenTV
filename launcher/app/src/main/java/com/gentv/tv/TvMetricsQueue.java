package com.gentv.tv;

import org.json.JSONException;

import java.io.File;
import java.io.IOException;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.logging.Logger;

/** Owns the queue and retry state on one worker while POSTs run on the network executor. */
final class TvMetricsQueue {
    private static final int[] RETRY_SECONDS = {30, 60, 120, 300, 900, 1800};
    private static final int MAX_RETRY_SECONDS = RETRY_SECONDS[RETRY_SECONDS.length - 1];
    private static final long MAX_RETRY_MS = MAX_RETRY_SECONDS * 1000L;

    interface QueueFile { File get() throws IOException; }
    interface SessionMetadata { TvMetricsStore.Envelope create(String session) throws JSONException; }
    interface Transport { Response post(byte[] body) throws IOException; }
    /** Schedules on the queue worker and returns a cancellation action. */
    interface Wakeup { Runnable schedule(Runnable task, long delayMs); }
    /** Local functional interfaces keep Application (TvMetrics) free of secondary-dex desugared types on API 17-20. */
    interface Clock { long now(); }
    interface Jitter { double next(); }

    static final class Response {
        final int status;
        final String retryAfter;

        Response(int status, String retryAfter) {
            this.status = status;
            this.retryAfter = retryAfter;
        }

        boolean permanentError() {
            return status >= 400 && status < 500 && status != 408 && status != 429;
        }
    }

    private final QueueFile file;
    private final SessionMetadata metadata;
    private final Executor worker;
    private final Wakeup wakeup;
    private final Executor network;
    private final Transport transport;
    private final Clock wallTime;
    private final Clock elapsedTime;
    private final Jitter jitter;
    private final ArrayDeque<TvMetricsStore.Batch> outstanding = new ArrayDeque<>();
    private TvMetricsStore store;
    private TvMetricsStore.Envelope envelope;
    private int sequence;
    private boolean sending;
    private int failures;
    private long retryAt;
    private Runnable cancelWakeup;
    private long wakeupAt;

    TvMetricsQueue(QueueFile file, SessionMetadata metadata, Executor worker, Wakeup wakeup, Executor network,
                   Transport transport, Clock wallTime, Clock elapsedTime, Jitter jitter) {
        this.file = file;
        this.metadata = metadata;
        this.worker = worker;
        this.wakeup = wakeup;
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

    void check() {
        worker.execute(() -> {
            if (loadStore()) flush(false);
        });
    }

    private boolean loadStore() {
        if (store != null) return true;
        try {
            store = new TvMetricsStore(file.get());
            return true;
        } catch (IOException failure) {
            logStorageFailure();
            return false;
        }
    }

    private void enqueue(long occurredAt, String name, String value, int seconds) {
        if (!loadStore()) return;
        try {
            if (!("session_duration".equals(name) && seconds <= 0)) {
                if (envelope == null) envelope = metadata.create(UUID.randomUUID().toString());
                store.append(envelope, UUID.randomUUID().toString(), occurredAt, sequence++, name, value, seconds);
            }
        } catch (JSONException failure) {
            logStorageFailure();
        }
        flush(false);
    }

    private void flush(boolean afterRejection) {
        long now = wallTime.now();
        store.expire(now);
        try {
            store.save();
        } catch (IOException failure) {
            // The atomic snapshot is unchanged and remains dirty. In-memory events can still be sent.
            logStorageFailure();
        }
        if (store.isEmpty()) {
            outstanding.clear();
            cancelWakeup();
            return;
        }
        if (sending) return;

        TvMetricsStore.Batch next = nextOutstanding();
        long elapsed = elapsedTime.now();
        long batchDelay = next != null || afterRejection ? 0 : store.delayUntilDue(now);
        long delay = Math.max(retryAt - elapsed, batchDelay);
        if (delay > 0) {
            scheduleWakeup(elapsed, delay);
            return;
        }
        cancelWakeup();
        if (next != null) outstanding.removeFirst();
        TvMetricsStore.Batch batch = next != null ? next : store.nextBatch();
        sending = true;
        network.execute(() -> {
            Response response = post(batch);
            worker.execute(() -> finish(batch, response));
        });
    }

    private TvMetricsStore.Batch nextOutstanding() {
        while (!outstanding.isEmpty()) {
            TvMetricsStore.Batch batch = store.retainPending(outstanding.getFirst());
            if (batch != null) return batch;
            outstanding.removeFirst();
        }
        return null;
    }

    private void scheduleWakeup(long elapsed, long delay) {
        long at = elapsed + delay;
        if (cancelWakeup != null && wakeupAt == at) return;
        cancelWakeup();
        wakeupAt = at;
        cancelWakeup = wakeup.schedule(() -> {
            cancelWakeup = null;
            flush(false);
        }, delay);
    }

    private void cancelWakeup() {
        if (cancelWakeup == null) return;
        cancelWakeup.run();
        cancelWakeup = null;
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
        boolean rejected = response.permanentError();
        if ((response.status == 400 || response.status == 413) && batch.size() > 1) {
            // Disjoint halves are processed oldest first. A batch of N events takes at most 2N-1
            // requests to isolate, including the original, apart from transient retries.
            int middle = batch.size() / 2;
            outstanding.addFirst(batch.slice(middle, batch.size()));
            outstanding.addFirst(batch.slice(0, middle));
        } else if (response.status == 204 || rejected) {
            store.remove(batch);
            if (!rejected) {
                failures = 0;
                retryAt = 0;
            }
        } else {
            outstanding.addFirst(batch);
            long retryAfter = retryAfterMillis(response.retryAfter, wallTime.now());
            long baseDelay = RETRY_SECONDS[failures] * 1000L;
            // A zero or elapsed Retry-After still yields briefly before another automatic attempt.
            long delay = retryAfter >= 0 ? Math.max(1000L, retryAfter)
                    : Math.min(MAX_RETRY_MS, baseDelay + (long) (baseDelay * 0.2 * jitter.next()));
            retryAt = elapsedTime.now() + delay;
            failures = Math.min(failures + 1, RETRY_SECONDS.length - 1);
        }
        flush(rejected);
    }

    private static long retryAfterMillis(String header, long now) {
        if (header == null) return -1;
        String value = header.trim();
        if (value.isEmpty()) return -1;
        int delay = 0;
        for (int i = 0; i < value.length(); i++) {
            char digit = value.charAt(i);
            if (digit < '0' || digit > '9') return retryDateMillis(value, now);
            delay = Math.min(MAX_RETRY_SECONDS, delay * 10 + digit - '0');
        }
        return delay * 1000L;
    }

    private static long retryDateMillis(String value, long now) {
        String[] patterns = {"EEE, dd MMM yyyy HH:mm:ss 'GMT'", "EEEE, dd-MMM-yy HH:mm:ss 'GMT'",
                "EEE MMM d HH:mm:ss yyyy"};
        TimeZone gmt = TimeZone.getTimeZone("GMT");
        for (String pattern : patterns) {
            SimpleDateFormat format = new SimpleDateFormat(pattern, Locale.US);
            format.setTimeZone(gmt);
            format.setLenient(false);
            if (pattern.contains("-yy")) {
                Calendar window = Calendar.getInstance(gmt, Locale.US);
                window.setTimeInMillis(now);
                window.add(Calendar.YEAR, -50);
                format.set2DigitYearStart(window.getTime());
            }
            ParsePosition position = new ParsePosition(0);
            Date parsed = format.parse(value, position);
            if (parsed != null && position.getIndex() == value.length()) {
                return Math.max(0, Math.min(MAX_RETRY_MS, parsed.getTime() - now));
            }
        }
        return -1;
    }

    private static void logStorageFailure() {
        Logger.getLogger(TvMetricsQueue.class.getName()).warning("Cannot persist TV analytics queue");
    }
}
