package com.gentv.tv;

import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** Completed local transfers, with partial files kept out of the list and names never overwritten. */
final class ReceivedFiles {
    static final long MAX_BYTES = 2_000_000_000L;
    static final long RESERVE_BYTES = 32L * 1024 * 1024;
    private static final Object COMMIT = new Object();
    private final File directory;

    ReceivedFiles(File directory) throws IOException {
        this.directory = directory.getCanonicalFile();
        if (!this.directory.isDirectory() && !this.directory.mkdirs()) throw new IOException("storage");
    }

    File directory() { return directory; }

    static String checkedName(String name) throws IOException {
        if (name == null || name.trim().isEmpty() || name.startsWith(".")
                || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0
                || name.getBytes(Charset.forName("UTF-8")).length > 240) throw new IOException("name");
        for (int i = 0; i < name.length(); i++) {
            char character = name.charAt(i);
            if (Character.isISOControl(character) || Character.getType(character) == Character.FORMAT)
                throw new IOException("name");
        }
        return name;
    }

    boolean hasSpace(long bytes) { return bytes >= 0 && bytes <= directory.getUsableSpace() - RESERVE_BYTES; }

    File begin() throws IOException { return File.createTempFile(".incoming-", ".part", directory); }

    File complete(File partial, String name) throws IOException {
        checkedName(name);
        synchronized (COMMIT) {
            if (!directory.equals(partial.getCanonicalFile().getParentFile()) || !partial.getName().endsWith(".part"))
                throw new IOException("storage");
            int dot = name.lastIndexOf('.');
            String stem = dot > 0 ? name.substring(0, dot) : name;
            String extension = dot > 0 ? name.substring(dot) : "";
            File result = new File(directory, name);
            for (int suffix = 1; result.exists(); suffix++) {
                if (suffix > 10_000) throw new IOException("storage");
                result = new File(directory, stem + " (" + suffix + ")" + extension);
            }
            if (!directory.equals(result.getCanonicalFile().getParentFile()) || !partial.renameTo(result))
                throw new IOException("storage");
            return result;
        }
    }

    /** Delete only a completed file directly in this receiver's storage, never an alias or directory. */
    boolean delete(File file) throws IOException {
        synchronized (COMMIT) {
            checkedName(file.getName());
            File target = file.getAbsoluteFile();
            if (!directory.equals(target.getParentFile()) || !target.equals(target.getCanonicalFile()))
                throw new IOException("storage");
            if (!target.exists()) return false;
            if (!target.isFile() || !target.delete()) throw new IOException("storage");
            return true;
        }
    }

    /** Clear every completed upload, including files beyond the 100-row display limit. */
    void clear() throws IOException {
        synchronized (COMMIT) {
            File[] files = directory.listFiles(file -> file.isFile() && !file.getName().startsWith("."));
            if (files == null) throw new IOException("storage");
            IOException failure = null;
            for (File file : files) {
                try { delete(file); }
                catch (IOException | SecurityException unavailable) { failure = new IOException("storage", unavailable); }
            }
            if (failure != null) throw failure;
        }
    }

    List<File> recent() {
        File[] files = directory.listFiles(file -> file.isFile() && !file.getName().startsWith("."));
        if (files == null) return new ArrayList<>();
        Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed().thenComparing(File::getName));
        return new ArrayList<>(Arrays.asList(files).subList(0, Math.min(100, files.length)));
    }
}
