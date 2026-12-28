package com.gentv.tv;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.Executor;

import static org.junit.Assert.*;

public class TvMetricsQueueTest {
    private static final long TEN_MINUTES = 600_000L;
    private static final long ONE_DAY = 86_400_000L;
    private static final String INSTALL = "20000000-0000-0000-0000-000000000001";

    @Rule public final TemporaryFolder directory = new TemporaryFolder();

    @Test public void nineteenEventsWaitAndTheTwentiethPostsOnce() throws Exception {
        Harness h = new Harness();
        h.addActions(19);
        assertEquals(19, h.diskCount());
        assertTrue(h.network.isEmpty());
        h.addActions(1);
        assertEquals(1, h.network.size());

        h.reply(204);
        assertEquals(20, h.events(0).length());
        assertEquals(0, h.diskCount());
        h.check();
        assertTrue(h.network.isEmpty());
        assertEquals(1, h.requests.size());
    }

    @Test public void sendsBelowTwentyWhenOldestEventHasWaitedExactlyTenMinutes() throws Exception {
        Harness h = new Harness();
        h.addActions(1);
        h.advance(TEN_MINUTES - 1);
        h.addActions(1);
        h.check();
        assertTrue(h.network.isEmpty());

        h.advance(1);
        h.reply(204);
        assertEquals(2, h.events(0).length());
        assertEquals(TEN_MINUTES - 1, h.events(0).getJSONObject(1).getLong("occurred_at")
                - h.events(0).getJSONObject(0).getLong("occurred_at"));
    }

    @Test public void startupCheckSchedulesOneWakeupForRecoveredEventsAndStopsWhenEmpty() throws Exception {
        Harness h = new Harness();
        h.seedActions(1);
        h.advance(120_000);
        h.check();
        h.check();
        assertEquals(1, h.scheduledCount);
        h.advance(479_999);
        assertTrue(h.network.isEmpty());
        h.advance(1);
        h.reply(204);
        assertEquals(1, h.events(0).length());
        assertNull(h.scheduled);
        h.advance(TEN_MINUTES);
        assertTrue(h.network.isEmpty());
    }

    @Test public void discardsNonPositivePauseDurationsAndKeepsValidDeltas() throws Exception {
        Harness h = new Harness();
        h.check();
        h.record("session_duration", "", -1);
        assertFalse(h.file.exists());
        h.record("heartbeat", "", 0);
        h.record("session_duration", "", 3);
        h.advance(TEN_MINUTES);
        h.check();
        h.reply(204);

        JSONArray events = h.events(0);
        assertEquals(2, events.length());
        assertEquals("heartbeat", events.getJSONObject(0).getString("name"));
        assertEquals("session_duration", events.getJSONObject(1).getString("name"));
        assertEquals(3, events.getJSONObject(1).getInt("foreground_seconds"));
        assertEquals(1, events.getJSONObject(1).getInt("sequence"));
    }

    @Test public void retainsEarlierSessionAndPostsEachSessionInFifoOrder() throws Exception {
        Harness h = new Harness();
        h.startSession();
        h.addActions(11);
        h.startSession();
        h.addActions(7);
        assertEquals(20, h.diskCount());
        h.reply(204);
        assertEquals(12, h.events(0).length());
        assertEquals(8, h.diskCount());
        assertTrue(h.network.isEmpty());

        h.advance(TEN_MINUTES);
        h.check();
        h.reply(204);
        assertEquals(8, h.events(1).length());
        assertNotEquals(h.body(0).getString("session_id"), h.body(1).getString("session_id"));
        assertEquals(11, h.events(0).getJSONObject(11).getInt("sequence"));
        assertEquals(0, h.events(1).getJSONObject(0).getInt("sequence"));
        assertEquals("app_open", h.events(1).getJSONObject(0).getString("name"));
    }

    @Test public void restartAndVersionChangeKeepOriginalPayloadUntilAcknowledged() throws Exception {
        Harness h = new Harness();
        h.startSession();
        h.addActions(1);
        JSONObject original = new JSONObject(Files.readAllLines(h.file.toPath()).get(0));
        h.version = "3.7.38";
        h.restart();
        h.advance(TEN_MINUTES);
        h.startSession();
        assertEquals(3, h.diskCount());
        h.reply(204);

        assertEquals(original.getString("session_id"), h.body(0).getString("session_id"));
        assertEquals("3.7.37", h.body(0).getString("app_version"));
        assertEquals(original.getJSONArray("events").getJSONObject(0).toString(),
                h.events(0).getJSONObject(0).toString());
        assertEquals(1, h.diskCount());
        assertTrue(h.network.isEmpty());
        h.advance(TEN_MINUTES);
        h.check();
        h.reply(204);
        assertEquals("3.7.38", h.body(1).getString("app_version"));
    }

    @Test public void expiresOnlyEventsStrictlyOlderThanTwentyFourHoursBeforePost() throws Exception {
        Harness h = new Harness();
        h.addActions(1);
        h.advance(1);
        h.addActions(1);
        h.restart();
        h.advance(ONE_DAY);
        h.check();
        assertEquals(1, h.diskCount());
        h.reply(204);

        assertEquals(1, h.events(0).length());
        assertEquals(1, h.events(0).getJSONObject(0).getInt("sequence"));
        assertEquals(h.wall - ONE_DAY, h.events(0).getJSONObject(0).getLong("occurred_at"));
    }

    @Test public void acknowledgedBatchRechecksThresholdForRemainingEvents() throws Exception {
        Harness h = new Harness();
        h.seedActions(89);
        h.check();
        h.reply(204);
        assertEquals(50, h.events(0).length());
        assertEquals(39, h.diskCount());
        h.reply(204);
        assertEquals(39, h.events(1).length());
        assertEquals(50, h.events(1).getJSONObject(0).getInt("sequence"));
        assertEquals(0, h.diskCount());
        assertTrue(h.network.isEmpty());
    }

    @Test public void diskWorkWaitsForWorkerAndContinuesWhilePostIsInFlight() throws Exception {
        Harness h = new Harness();
        ArrayDeque<Runnable> worker = new ArrayDeque<>();
        h.queue = h.create(worker::add);
        h.addActions(20);
        assertFalse(h.file.exists());
        assertTrue(h.network.isEmpty());
        while (!worker.isEmpty()) worker.removeFirst().run();
        assertEquals(20, h.diskCount());
        assertEquals(1, h.network.size());

        h.addActions(1);
        worker.removeFirst().run();
        assertEquals(21, h.diskCount());
        h.reply(204);
        assertEquals(21, h.diskCount());
        worker.removeFirst().run();
        assertEquals(1, h.diskCount());
        assertTrue(h.network.isEmpty());
    }

    @Test public void acknowledgementAfterCapacityEvictionRemovesOnlySentEvents() throws Exception {
        Harness h = new Harness();
        h.seedActions(499);
        h.check();
        h.addActions(11);
        assertEquals(500, h.diskCount());
        h.reply(204);
        assertEquals(460, h.diskCount());
        h.reply(204);
        assertEquals(50, h.events(1).getJSONObject(0).getInt("sequence"));
    }

    @Test public void retriesServerErrorsAtEscalatingDelaysCappedAtThirtyMinutes() throws Exception {
        Harness h = new Harness();
        h.addActions(20);
        long[] delays = {30_000, 60_000, 120_000, 300_000, 900_000, 1_800_000, 1_800_000};
        for (long delay : delays) {
            h.reply(503);
            assertEquals(20, h.diskCount());
            h.expectRetryAfter(delay);
        }
        h.reply(204);
        assertEquals(8, h.requests.size());
        for (String body : h.requests) assertEquals(h.requests.get(0), body);
        assertEquals(0, h.diskCount());
    }

    @Test public void appliesJitterAndUsesMonotonicElapsedTimeForRetry() throws Exception {
        Harness h = new Harness();
        h.jitter = 0.5;
        h.addActions(20);
        h.reply(503);
        h.wall += 7_200_000;
        h.expectRetryAfter(33_000);
        h.reply(204);
    }

    @Test public void honorsRateLimitRetryAfterInsteadOfLocalDelay() throws Exception {
        Harness h = new Harness();
        h.jitter = 0.5;
        h.addActions(20);
        h.reply(429, " 75 ");
        assertEquals(20, h.diskCount());
        h.expectRetryAfter(75_000);
        h.reply(204);
        assertEquals(h.requests.get(0), h.requests.get(1));
    }

    @Test public void retriesAutomaticallyAfterZeroHeaderAndCapsHugeValues() throws Exception {
        Harness h = new Harness();
        h.addActions(20);
        h.reply(429, "9999999999999999999");
        h.expectRetryAfter(1_800_000);
        h.reply(429, "0");
        h.advance(999);
        assertTrue(h.network.isEmpty());
        h.advance(1);
        h.reply(204);
    }

    @Test public void parsesHttpDateAndRetriesByElapsedTimeWithoutNewEvents() throws Exception {
        Harness h = new Harness();
        h.addActions(20);
        h.reply(429, dateHeader("EEE, dd MMM yyyy HH:mm:ss 'GMT'", h.wall + 81_000));
        h.wall += TEN_MINUTES;
        h.advance(80_999);
        assertTrue(h.network.isEmpty());
        h.advance(1);
        h.reply(204);
        assertEquals(h.requests.get(0), h.requests.get(1));
        assertNull(h.scheduled);
    }

    @Test public void acceptsLegacyHttpDatesAndCapsAbsoluteRetryDelay() throws Exception {
        Harness h = new Harness();
        h.addActions(20);
        h.reply(503, dateHeader("EEEE, dd-MMM-yy HH:mm:ss 'GMT'", h.wall + 5_400_000));
        h.advance(1_799_999);
        assertTrue(h.network.isEmpty());
        h.advance(1);
        h.reply(503, dateHeader("EEE MMM d HH:mm:ss yyyy", h.wall + 55_000));
        h.advance(54_999);
        assertTrue(h.network.isEmpty());
        h.advance(1);
        h.reply(204);
    }

    @Test public void backsOffOnNetworkErrorAndTimeoutWithInvalidRetryAfter() throws Exception {
        Harness h = new Harness();
        h.addActions(20);
        h.reply(0);
        h.expectRetryAfter(30_000);
        h.reply(408, "1801x");
        h.expectRetryAfter(60_000);
        h.reply(204);
        assertEquals(h.requests.get(0), h.requests.get(2));
    }

    @Test public void acknowledgementClearsRetryEscalationAndDeletesPendingEvents() throws Exception {
        Harness h = new Harness();
        h.addActions(20);
        h.reply(500);
        h.expectRetryAfter(30_000);
        h.reply(500);
        h.expectRetryAfter(60_000);
        h.reply(204);
        assertEquals(0, h.diskCount());

        h.addActions(20);
        h.reply(500);
        assertEquals(20, h.diskCount());
        h.expectRetryAfter(30_000);
        h.reply(204);
        assertEquals(0, h.diskCount());
    }

    @Test public void dropsPermanentClientErrorsAndContinuesWithNextSession() throws Exception {
        Harness h = new Harness();
        h.addActions(19);
        h.startSession();
        h.reply(401);
        assertEquals(19, h.events(0).length());
        assertEquals(1, h.diskCount());
        h.reply(413);
        assertEquals(1, h.events(1).length());
        assertEquals("app_open", h.events(1).getJSONObject(0).getString("name"));
        assertNotEquals(h.body(0).getString("session_id"), h.body(1).getString("session_id"));
        assertEquals(0, h.diskCount());
        h.check();
        assertTrue(h.network.isEmpty());
    }

    @Test public void bisectsBadRequestsAndAcknowledgesEveryValidOriginalEvent() throws Exception {
        Harness h = new Harness();
        h.addActions(20);
        h.reply(400);
        JSONArray original = h.events(0);
        Set<Integer> accepted = new HashSet<>();
        int[] replies = {400, 204, 400, 204, 400, 400, 204, 204};
        for (int i = 0; i < replies.length; i++) {
            h.reply(replies[i]);
            JSONArray events = h.events(i + 1);
            boolean containsBad = false;
            for (int j = 0; j < events.length(); j++) {
                JSONObject event = events.getJSONObject(j);
                int seq = event.getInt("sequence");
                assertEquals(original.getJSONObject(seq).toString(), event.toString());
                containsBad |= seq == 7;
                if (replies[i] == 204) assertTrue(accepted.add(seq));
            }
            assertEquals(replies[i] == 400, containsBad);
        }
        assertEquals(19, accepted.size());
        assertFalse(accepted.contains(7));
        assertEquals(0, h.diskCount());
        assertTrue(h.network.isEmpty());
        assertNull(h.scheduled);
    }

    @Test public void splitsPayloadTooLargeAndRetriesOnlyTheFailedHalfAfterBackoff() throws Exception {
        Harness h = new Harness();
        h.addActions(20);
        h.reply(413);
        h.reply(503);
        assertEquals(20, h.diskCount());
        h.advance(30_000);
        h.reply(204);
        assertEquals(10, h.diskCount());
        h.reply(204);
        assertEquals(h.requests.get(1), h.requests.get(2));
        assertEquals(10, h.events(1).length());
        assertEquals(0, h.events(1).getJSONObject(0).getInt("sequence"));
        assertEquals(10, h.events(3).length());
        assertEquals(10, h.events(3).getJSONObject(0).getInt("sequence"));
        assertEquals(0, h.diskCount());
        assertNull(h.scheduled);
    }

    @Test public void snapshotWriteFailureKeepsCommittedFileAndStillSendsAndRetries() throws Exception {
        Harness h = new Harness();
        h.addActions(19);
        byte[] committed = Files.readAllBytes(h.file.toPath());
        File temporary = new File(h.file.getPath() + ".tmp");
        assertTrue(temporary.mkdir());

        h.addActions(1);
        h.reply(503);
        assertArrayEquals(committed, Files.readAllBytes(h.file.toPath()));
        h.advance(30_000);
        h.reply(204);
        assertEquals(20, h.events(1).length());
        assertEquals(h.requests.get(0), h.requests.get(1));
        assertArrayEquals(committed, Files.readAllBytes(h.file.toPath()));
        assertNull(h.scheduled);

        assertTrue(temporary.delete());
        h.check();
        assertEquals(0, h.diskCount());
        assertTrue(h.network.isEmpty());
    }

    @Test public void unexpectedSuccessStatusDoesNotDeleteEvents() throws Exception {
        Harness h = new Harness();
        h.addActions(20);
        h.reply(200);
        assertEquals(20, h.diskCount());
        h.expectRetryAfter(30_000);
        h.reply(204);
        assertEquals(h.requests.get(0), h.requests.get(1));
    }

    private static String dateHeader(String pattern, long at) {
        SimpleDateFormat format = new SimpleDateFormat(pattern, Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("GMT"));
        return format.format(new Date(at));
    }

    private final class Harness {
        final File file = new File(directory.getRoot(), "queue");
        final ArrayDeque<Runnable> network = new ArrayDeque<>();
        final List<String> requests = new ArrayList<>();
        long wall = 1_800_000_000_000L;
        long elapsed = 10_000;
        double jitter;
        String version = "3.7.37";
        Runnable scheduled;
        long scheduledAt;
        int scheduledCount;
        TvMetricsQueue queue = create(Runnable::run);
        TvMetricsQueue.Response nextResponse;

        TvMetricsQueue create(Executor worker) {
            return new TvMetricsQueue(() -> file,
                    session -> new TvMetricsStore.Envelope(session, version, 17, INSTALL, "", "test"),
                    worker, (task, delay) -> {
                        assertNull(scheduled);
                        scheduledCount++;
                        scheduledAt = elapsed + delay;
                        scheduled = () -> worker.execute(task);
                        return () -> scheduled = null;
                    }, network::add, body -> {
                        requests.add(new String(body, StandardCharsets.UTF_8));
                        if (nextResponse.status == 0) throw new IOException("offline");
                        return nextResponse;
                    }, () -> wall, () -> elapsed, () -> jitter);
        }

        void restart() {
            scheduled = null;
            queue = create(Runnable::run);
        }
        void startSession() { queue.startSession(wall); }

        void seedActions(int count) throws Exception {
            TvMetricsStore store = new TvMetricsStore(file);
            TvMetricsStore.Envelope envelope = new TvMetricsStore.Envelope(
                    UUID.randomUUID().toString(), version, 17, INSTALL, "", "test");
            for (int i = 0; i < count; i++) {
                store.append(envelope, UUID.randomUUID().toString(), wall, i, "action", "launch_app", 0);
            }
            store.save();
        }

        void addActions(int count) {
            for (int i = 0; i < count; i++) record("action", "launch_app", 0);
        }

        void check() { queue.check(); }

        void record(String name, String value, int seconds) { queue.record(wall, name, value, seconds); }

        void advance(long millis) {
            wall += millis;
            elapsed += millis;
            if (scheduled != null && elapsed >= scheduledAt) {
                Runnable due = scheduled;
                scheduled = null;
                due.run();
            }
        }

        void expectRetryAfter(long millis) {
            advance(millis - 1);
            check();
            assertTrue(network.isEmpty());
            advance(1);
            check();
            assertEquals(1, network.size());
        }

        void reply(int status) { reply(status, null); }

        void reply(int status, String retryAfter) {
            assertEquals(1, network.size());
            nextResponse = new TvMetricsQueue.Response(status, retryAfter);
            network.removeFirst().run();
        }

        int diskCount() throws IOException { return Files.readAllLines(file.toPath()).size(); }
        JSONObject body(int index) throws Exception { return new JSONObject(requests.get(index)); }
        JSONArray events(int index) throws Exception { return body(index).getJSONArray("events"); }
    }

    @Test public void constructorAvoidsDesugaredSecondaryDexTypesForPreLollipopApplicationVerification() {
        for (java.lang.reflect.Constructor<?> ctor : TvMetricsQueue.class.getDeclaredConstructors()) {
            for (Class<?> param : ctor.getParameterTypes()) {
                String name = param.getName();
                assertFalse("Application.onCreate must not synthesize pre-MultiDex lambdas for " + name,
                        name.startsWith("java.util.function.") || name.startsWith("java.time.")
                                || name.startsWith("java.nio.file."));
            }
        }
    }
}
