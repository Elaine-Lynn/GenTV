package com.gentv.tv;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;

/** Serializes reads and writes of the same playlist, including AtomicFile backup recovery. Worker threads only. */
final class WallpaperManifest {
    private static final ConcurrentHashMap<String, Object> LOCKS = new ConcurrentHashMap<>();

    interface Reader { byte[] read() throws IOException; }
    interface Writer { void write() throws IOException; }

    final File file;

    WallpaperManifest(File file) {
        this.file = file;
    }

    private Object lock() throws IOException {
        return LOCKS.computeIfAbsent(file.getCanonicalPath(), path -> new Object());
    }

    byte[] read(Reader reader) throws IOException {
        synchronized (lock()) { return reader.read(); }
    }

    void write(Writer writer) throws IOException {
        synchronized (lock()) { writer.write(); }
    }
}
