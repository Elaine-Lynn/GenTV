package com.gentv.tv;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;

/** A FIFO snapshot of Schema 3 events. Access only from the metrics worker. */
final class TvMetricsStore {
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final int MAX_EVENTS = 500;
    private static final int MAX_BYTES = 1024 * 1024;
    private static final long MAX_AGE_MS = 24 * 60 * 60 * 1000L;
    private static final int BATCH_TRIGGER = 20;
    private static final long WAIT_TRIGGER_MS = 600_000L;
    private static final int MAX_BATCH_EVENTS = 50;
    private static final int MAX_BATCH_BYTES = 60 * 1024;
    private static final byte[] BATCH_END = {']', '}'};

    private final File file;
    private final ArrayDeque<Entry> pending = new ArrayDeque<>();
    private int bytes;
    private boolean dirty;

    TvMetricsStore(File file) throws IOException {
        this.file = file;
        if (!file.exists()) return;
        if (file.length() > MAX_BYTES) {
            dirty = true;
            return;
        }
        // Each line is an independent Schema 3 request with exactly one event.
        // Skip malformed records without losing intact neighbours.
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), UTF8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                try {
                    Entry entry = Entry.decode(line);
                    if (entry.bodySize() <= MAX_BATCH_BYTES) {
                        add(entry);
                        continue;
                    }
                } catch (JSONException | StackOverflowError malformed) {
                    // A corrupt line may also exhaust the JSON parser's stack through nesting.
                }
                dirty = true;
            }
        }
    }

    void append(Envelope envelope, String id, long at, int sequence, String name, String value, int seconds)
            throws JSONException {
        Entry entry = new Entry(envelope, id, at, sequence, name, value, seconds);
        // A single event larger than a request cannot be delivered even on its own.
        if (entry.bodySize() > MAX_BATCH_BYTES) return;
        add(entry);
        dirty = true;
    }

    private void add(Entry entry) {
        pending.addLast(entry);
        bytes += entry.diskSize();
        while (pending.size() > MAX_EVENTS || bytes > MAX_BYTES) {
            bytes -= pending.removeFirst().diskSize();
            dirty = true;
        }
    }

    void expire(long now) {
        for (Iterator<Entry> iterator = pending.iterator(); iterator.hasNext();) {
            Entry entry = iterator.next();
            if (entry.at < now - MAX_AGE_MS) {
                iterator.remove();
                bytes -= entry.diskSize();
                dirty = true;
            }
        }
    }

    boolean isEmpty() {
        return pending.isEmpty();
    }

    boolean isDue(long now) {
        if (pending.size() >= BATCH_TRIGGER) return true;
        for (Entry entry : pending) {
            if (entry.at <= now - WAIT_TRIGGER_MS) return true;
        }
        return false;
    }

    Batch nextBatch() {
        Envelope envelope = pending.getFirst().envelope;
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(envelope.prefix, 0, envelope.prefix.length);
        List<Entry> entries = new ArrayList<>();
        for (Entry entry : pending) {
            if (entries.size() == MAX_BATCH_EVENTS || !Arrays.equals(envelope.prefix, entry.envelope.prefix)) break;
            int comma = entries.isEmpty() ? 0 : 1;
            if (body.size() + comma + entry.event.length + BATCH_END.length > MAX_BATCH_BYTES) break;
            if (comma != 0) body.write(',');
            body.write(entry.event, 0, entry.event.length);
            entries.add(entry);
        }
        body.write(BATCH_END, 0, BATCH_END.length);
        return new Batch(body.toByteArray(), entries);
    }

    void remove(Batch batch) {
        // Capacity eviction may already have removed some of the in-flight entries.
        for (Entry entry : batch.entries) {
            if (pending.removeFirstOccurrence(entry)) {
                bytes -= entry.diskSize();
                dirty = true;
            }
        }
    }

    void save() throws IOException {
        if (!dirty) return;
        File temporary = new File(file.getPath() + ".tmp");
        try (FileOutputStream stream = new FileOutputStream(temporary);
             BufferedOutputStream out = new BufferedOutputStream(stream)) {
            for (Entry entry : pending) {
                out.write(entry.envelope.prefix);
                out.write(entry.event);
                out.write(BATCH_END);
                out.write('\n');
            }
            out.flush();
            stream.getFD().sync();
        }
        // The snapshot and temporary file share a directory and filesystem.
        if (!temporary.renameTo(file)) throw new IOException("Cannot replace analytics queue");
        dirty = false;
    }

    static final class Envelope {
        private final byte[] prefix;

        Envelope(String session, String version, int sdk, String install, String mac, String traffic)
                throws JSONException {
            String json = new JSONObject().put("schema_version", 3).put("app", "gentv_tv")
                    .put("app_version", version).put("android_sdk", sdk).put("install_id", install)
                    .put("mac_address", mac).put("session_id", session).put("traffic", traffic).toString();
            prefix = (json.substring(0, json.length() - 1) + ",\"events\":[").getBytes(UTF8);
        }
    }

    static final class Batch {
        final byte[] body;
        private final List<Entry> entries;

        private Batch(byte[] body, List<Entry> entries) {
            this.body = body;
            this.entries = entries;
        }
    }

    private static final class Entry {
        final Envelope envelope;
        final long at;
        final byte[] event;

        Entry(Envelope envelope, String id, long at, int sequence, String name, String value, int seconds)
                throws JSONException {
            this.envelope = envelope;
            this.at = at;
            event = new JSONObject().put("event_id", id).put("occurred_at", at).put("sequence", sequence)
                    .put("name", name).put("value", value).put("foreground_seconds", seconds)
                    .toString().getBytes(UTF8);
        }

        static Entry decode(String line) throws JSONException {
            JSONObject json = new JSONObject(line);
            JSONArray events = json.getJSONArray("events");
            if (json.getInt("schema_version") != 3 || !"gentv_tv".equals(json.getString("app"))
                    || events.length() != 1) throw new JSONException("Invalid analytics record");
            Envelope envelope = new Envelope(json.getString("session_id"), json.getString("app_version"),
                    json.getInt("android_sdk"), json.getString("install_id"), json.getString("mac_address"),
                    json.getString("traffic"));
            JSONObject event = events.getJSONObject(0);
            return new Entry(envelope, event.getString("event_id"), event.getLong("occurred_at"),
                    event.getInt("sequence"), event.getString("name"), event.getString("value"),
                    event.getInt("foreground_seconds"));
        }

        int bodySize() {
            return envelope.prefix.length + event.length + BATCH_END.length;
        }

        int diskSize() {
            return bodySize() + 1;
        }
    }
}
