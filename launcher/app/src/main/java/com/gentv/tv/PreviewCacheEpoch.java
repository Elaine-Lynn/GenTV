package com.gentv.tv;

/** Prevent a decode already in flight from repopulating a cache after a memory trim. */
final class PreviewCacheEpoch {
    private long generation;

    synchronized long ticket() { return generation; }

    synchronized boolean publish(long ticket, Runnable write) {
        if (ticket != generation) return false;
        write.run();
        return true;
    }

    synchronized void trim(Runnable trim) {
        generation++;
        trim.run();
    }
}
