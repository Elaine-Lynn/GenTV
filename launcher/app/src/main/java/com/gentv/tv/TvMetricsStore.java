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
import java.util.regex.Pattern;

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
    private static final Pattern UUID = Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private static final Pattern VERSION = Pattern.compile("[0-9]+(\\.[0-9]+){0,2}(-[A-Za-z0-9.]+)?");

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

    long delayUntilDue(long now) {
        if (pending.size() >= BATCH_TRIGGER) return 0;
        long oldest = Long.MAX_VALUE;
        for (Entry entry : pending) {
            oldest = Math.min(oldest, entry.at);
        }
        return Math.max(0, oldest - (now - WAIT_TRIGGER_MS));
    }

    Batch nextBatch() {
        Envelope envelope = pending.getFirst().envelope;
        int bytes = envelope.prefix.length + BATCH_END.length;
        List<Entry> entries = new ArrayList<>();
        for (Entry entry : pending) {
            if (entries.size() == MAX_BATCH_EVENTS || !Arrays.equals(envelope.prefix, entry.envelope.prefix)) break;
            int comma = entries.isEmpty() ? 0 : 1;
            if (bytes + comma + entry.event.length > MAX_BATCH_BYTES) break;
            bytes += comma + entry.event.length;
            entries.add(entry);
        }
        return new Batch(entries);
    }

    Batch retainPending(Batch batch) {
        List<Entry> remaining = new ArrayList<>();
        for (Entry entry : batch.entries) {
            if (pending.contains(entry)) remaining.add(entry);
        }
        if (remaining.isEmpty()) return null;
        return remaining.size() == batch.size() ? batch : new Batch(remaining);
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

        private Batch(List<Entry> entries) {
            this.entries = entries;
            byte[] prefix = entries.get(0).envelope.prefix;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.write(prefix, 0, prefix.length);
            for (int i = 0; i < entries.size(); i++) {
                if (i > 0) out.write(',');
                byte[] event = entries.get(i).event;
                out.write(event, 0, event.length);
            }
            out.write(BATCH_END, 0, BATCH_END.length);
            body = out.toByteArray();
        }

        int size() { return entries.size(); }

        Batch slice(int from, int to) { return new Batch(entries.subList(from, to)); }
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
            if (integer(json, "schema_version", 0, Integer.MAX_VALUE) != 3 || !"gentv_tv".equals(json.get("app"))
                    || events.length() != 1) throw new JSONException("Invalid analytics record");
            String version = string(json, "app_version");
            String traffic = string(json, "traffic");
            if (version.length() > 40 || !VERSION.matcher(version).matches()
                    || !("test".equals(traffic) || "production".equals(traffic))) {
                throw new JSONException("Invalid analytics envelope");
            }
            Envelope envelope = new Envelope(uuid(json, "session_id"), version,
                    (int) integer(json, "android_sdk", 17, 100), uuid(json, "install_id"),
                    string(json, "mac_address"), traffic);
            JSONObject event = events.getJSONObject(0);
            String name = string(event, "name");
            int maxSeconds = "heartbeat".equals(name) || "session_duration".equals(name) ? 120 : 0;
            if (name.isEmpty()) throw new JSONException("Missing analytics event name");
            return new Entry(envelope, uuid(event, "event_id"), integer(event, "occurred_at", 1, Long.MAX_VALUE),
                    (int) integer(event, "sequence", 0, Integer.MAX_VALUE), name, string(event, "value"),
                    (int) integer(event, "foreground_seconds", 0, maxSeconds));
        }

        private static String string(JSONObject json, String field) throws JSONException {
            Object value = json.get(field);
            if (!(value instanceof String)) throw new JSONException("Invalid analytics text");
            return (String) value;
        }

        private static String uuid(JSONObject json, String field) throws JSONException {
            String value = string(json, field);
            if (!UUID.matcher(value).matches()) throw new JSONException("Invalid analytics identifier");
            return value;
        }

        private static long integer(JSONObject json, String field, long min, long max) throws JSONException {
            Object value = json.get(field);
            if (!(value instanceof Integer || value instanceof Long)) throw new JSONException("Invalid analytics number");
            long number = ((Number) value).longValue();
            if (number < min || number > max) throw new JSONException("Analytics number out of range");
            return number;
        }

        int bodySize() {
            return envelope.prefix.length + event.length + BATCH_END.length;
        }

        int diskSize() {
            return bodySize() + 1;
        }
    }
}
