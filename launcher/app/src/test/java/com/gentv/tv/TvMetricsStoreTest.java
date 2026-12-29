package com.gentv.tv;

import java.util.Arrays;
import java.util.Collections;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class TvMetricsStoreTest {
    private static final long NOW = 1_800_000_000_000L;
    private static final int MIB = 1024 * 1024;
    private static final int BODY_LIMIT = 60 * 1024;
    private static final String SESSION = "10000000-0000-0000-0000-000000000001";
    private static final String INSTALL = "20000000-0000-0000-0000-000000000001";
    private static final String EVENT = "30000000-0000-0000-0000-000000000001";

    @Rule public final TemporaryFolder directory = new TemporaryFolder();

    @Test public void savesAndRecoversExactSchema3MetadataAndEvents() throws Exception {
        File file = file("queue");
        TvMetricsStore original = new TvMetricsStore(file);
        original.append(envelope(), EVENT, NOW, 42, "session_duration", "", 19);
        original.save();

        assertTrue(file.isFile());
        assertFalse(file("queue.tmp").exists());
        TvMetricsStore recovered = new TvMetricsStore(file);
        assertArrayEquals(original.nextBatch().body, recovered.nextBatch().body);
        JSONObject body = json(recovered.nextBatch());
        assertEquals(9, body.length());
        assertEquals(3, body.getInt("schema_version"));
        assertEquals("gentv_tv", body.getString("app"));
        assertEquals(SESSION, body.getString("session_id"));
        assertEquals("3.7.37", body.getString("app_version"));
        assertEquals(17, body.getInt("android_sdk"));
        assertEquals(INSTALL, body.getString("install_id"));
        assertEquals("10:12:34:56:78:9a", body.getString("mac_address"));
        assertEquals("production", body.getString("traffic"));
        JSONObject event = body.getJSONArray("events").getJSONObject(0);
        assertEquals(6, event.length());
        assertEquals(EVENT, event.getString("event_id"));
        assertEquals(NOW, event.getLong("occurred_at"));
        assertEquals(42, event.getInt("sequence"));
        assertEquals("session_duration", event.getString("name"));
        assertEquals("", event.getString("value"));
        assertEquals(19, event.getInt("foreground_seconds"));
    }

    @Test public void recoversValidRecordsAroundCorruptionAndIgnoresUncommittedSnapshot() throws Exception {
        File file = file("queue");
        TvMetricsStore store = new TvMetricsStore(file);
        append(store, envelope(), 0, "launch_app");
        append(store, envelope(), 1, "launch_app");
        store.save();
        List<String> valid = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        String nested = "{\"events\":" + TestSupport.repeat("[", 20_000) + "0" + TestSupport.repeat("]", 20_000) + "}";
        write(file, valid.get(0) + "\n{corrupt\n" + nested + "\n" + valid.get(1) + "\n{truncated");
        write(file("queue.tmp"), "{unfinished snapshot");

        TvMetricsStore recovered = new TvMetricsStore(file);
        recovered.save();
        assertEquals(valid, Files.readAllLines(file.toPath(), StandardCharsets.UTF_8));
        assertFalse(file("queue.tmp").exists());
        assertEquals(Arrays.asList(0, 1), drainSequences(new TvMetricsStore(file)));
    }

    @Test public void recoversWhenEntireSnapshotIsUnreadableJson() throws Exception {
        File file = file("queue");
        write(file, "not an analytics record");
        TvMetricsStore recovered = new TvMetricsStore(file);
        assertTrue(recovered.isEmpty());
        append(recovered, envelope(), 3, "launch_app");
        recovered.save();
        assertEquals(Collections.singletonList(3), drainSequences(new TvMetricsStore(file)));
    }

    @Test public void recoveryDropsInvalidTypesDurationsAndMissingIdentifiersBeforeBatching() throws Exception {
        File file = file("queue");
        TvMetricsStore store = new TvMetricsStore(file);
        store.append(envelope(), EVENT, NOW, 0, "heartbeat", "", 60);
        store.save();
        String valid = Files.readAllLines(file.toPath()).get(0);
        List<String> lines = new ArrayList<>();
        for (Object invalid : Arrays.asList(-1, 121, "60", 1.5, true)) {
            JSONObject row = new JSONObject(valid);
            row.getJSONArray("events").getJSONObject(0).put("foreground_seconds", invalid);
            lines.add(row.toString());
        }
        lines.add(new JSONObject(valid).put("session_id", "").toString());
        JSONObject invalidAction = new JSONObject(valid);
        invalidAction.getJSONArray("events").getJSONObject(0).put("name", "action").put("value", "launch_app");
        lines.add(invalidAction.toString());
        lines.add(valid);
        Files.write(file.toPath(), lines, StandardCharsets.UTF_8);

        TvMetricsStore recovered = new TvMetricsStore(file);
        recovered.save();
        assertEquals(Collections.singletonList(valid), Files.readAllLines(file.toPath()));
        assertEquals(Collections.singletonList(0), drainSequences(recovered));
    }

    @Test public void failedSnapshotWriteRetainsLastCommitAndCanBeRetried() throws Exception {
        File file = file("queue");
        TvMetricsStore store = new TvMetricsStore(file);
        append(store, envelope(), 0, "launch_app");
        store.save();

        File temporary = file("queue.tmp");
        assertTrue(temporary.mkdir());
        append(store, envelope(), 1, "launch_app");
        assertThrows(IOException.class, store::save);
        assertEquals(Collections.singletonList(0), drainSequences(new TvMetricsStore(file)));
        assertTrue(temporary.delete());

        store.save();
        assertEquals(Arrays.asList(0, 1), drainSequences(new TvMetricsStore(file)));
    }

    @Test public void evictsOldestRecordAtFiveHundredEvents() throws Exception {
        File file = file("queue");
        TvMetricsStore store = new TvMetricsStore(file);
        TvMetricsStore.Envelope envelope = envelope();
        for (int i = 0; i <= 500; i++) append(store, envelope, i, "launch_app");
        store.save();

        assertTrue(file.length() < MIB);
        List<Integer> remaining = drainSequences(new TvMetricsStore(file));
        assertEquals(500, remaining.size());
        for (int i = 0; i < remaining.size(); i++) assertEquals(i + 1, remaining.get(i).intValue());
    }

    @Test public void evictsOldestRecordsAtOneMiBOfActualSnapshotBytes() throws Exception {
        File file = file("queue");
        TvMetricsStore store = new TvMetricsStore(file);
        TvMetricsStore.Envelope envelope = envelope();
        String value = TestSupport.repeat("雪", 12_000);
        for (int i = 0; i < 35; i++) append(store, envelope, i, value);
        store.save();

        List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        assertTrue(file.length() <= MIB);
        assertTrue(file.length() + lines.get(0).getBytes(StandardCharsets.UTF_8).length + 1 > MIB);
        List<Integer> remaining = drainSequences(new TvMetricsStore(file));
        assertTrue(remaining.size() < 35);
        assertEquals(lines.size(), remaining.size());
        for (int i = 0; i < remaining.size(); i++) {
            assertEquals(35 - remaining.size() + i, remaining.get(i).intValue());
        }
    }

    @Test public void splitsAtFiftyEvents() throws Exception {
        TvMetricsStore store = new TvMetricsStore(file("queue"));
        TvMetricsStore.Envelope envelope = envelope();
        for (int i = 0; i < 51; i++) append(store, envelope, i, "launch_app");
        TvMetricsStore.Batch first = store.nextBatch();
        JSONArray events = json(first).getJSONArray("events");
        assertEquals(50, events.length());
        assertEquals(0, events.getJSONObject(0).getInt("sequence"));
        assertEquals(49, events.getJSONObject(49).getInt("sequence"));
        store.remove(first);
        assertEquals(Collections.singletonList(50), drainSequences(store));
    }

    @Test public void fitsExactlySixtyKiBAndSplitsBeforeServerLimitUsingUtf8Bytes() throws Exception {
        TvMetricsStore.Envelope envelope = envelope();
        TvMetricsStore emptyValues = new TvMetricsStore(file("baseline"));
        append(emptyValues, envelope, 0, "");
        append(emptyValues, envelope, 1, "");
        int room = BODY_LIMIT - emptyValues.nextBatch().body.length;
        String multibyte = TestSupport.repeat("雪", room / 3) + TestSupport.repeat("x", room % 3);

        TvMetricsStore store = new TvMetricsStore(file("queue"));
        append(store, envelope, 0, multibyte);
        append(store, envelope, 1, "");
        append(store, envelope, 2, TestSupport.repeat("雪", 2_000));
        TvMetricsStore.Batch first = store.nextBatch();
        assertEquals(BODY_LIMIT, first.body.length);
        assertEquals(2, json(first).getJSONArray("events").length());
        assertEquals(multibyte, json(first).getJSONArray("events").getJSONObject(0).getString("value"));
        store.remove(first);
        assertEquals(Collections.singletonList(2), drainSequences(store));
    }

    @Test public void skipsIndividuallyOversizedEventAndKeepsDeliverableNeighbours() throws Exception {
        TvMetricsStore store = new TvMetricsStore(file("queue"));
        TvMetricsStore.Envelope envelope = envelope();
        append(store, envelope, 0, "launch_app");
        append(store, envelope, 1, TestSupport.repeat("雪", BODY_LIMIT / 3));
        append(store, envelope, 2, "launch_app");
        assertEquals(Arrays.asList(0, 2), drainSequences(store));
    }

    private File file(String name) {
        return new File(directory.getRoot(), name);
    }

    private static void write(File file, String contents) throws IOException {
        Files.write(file.toPath(), contents.getBytes(StandardCharsets.UTF_8));
    }

    private static TvMetricsStore.Envelope envelope() throws Exception {
        return new TvMetricsStore.Envelope(SESSION, "3.7.37", 17, INSTALL, "10:12:34:56:78:9a", "production");
    }

    private static void append(TvMetricsStore store, TvMetricsStore.Envelope envelope, int sequence, String value)
            throws Exception {
        store.append(envelope, EVENT, NOW + sequence, sequence, "action", value, 0);
    }

    private static JSONObject json(TvMetricsStore.Batch batch) throws Exception {
        return new JSONObject(new String(batch.body, StandardCharsets.UTF_8));
    }

    private static List<Integer> drainSequences(TvMetricsStore store) throws Exception {
        List<Integer> sequences = new ArrayList<>();
        while (!store.isEmpty()) {
            TvMetricsStore.Batch batch = store.nextBatch();
            JSONArray events = json(batch).getJSONArray("events");
            assertTrue(events.length() > 0);
            for (int i = 0; i < events.length(); i++) sequences.add(events.getJSONObject(i).getInt("sequence"));
            store.remove(batch);
        }
        return sequences;
    }
}
