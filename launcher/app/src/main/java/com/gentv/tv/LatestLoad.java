package com.gentv.tv;

/** Main-thread ownership of asynchronous app scans: only the newest live request may publish. */
final class LatestLoad {
    private volatile int generation;
    private volatile boolean closed;

    int begin() { return ++generation; }
    boolean current(int request) { return !closed && generation == request; }
    void close() { closed = true; generation++; }
}
