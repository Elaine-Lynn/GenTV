package com.gentv.tv;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class BootThawTest {
    @Test public void onlyAFrozenProcessCounts() {
        assertTrue(BootThaw.frozen("do_freezer_trap"));
        assertTrue(BootThaw.frozen("__refrigerator"));
        assertFalse(BootThaw.frozen("do_epoll_wait"));
        assertFalse(BootThaw.frozen("0"));
        assertFalse(BootThaw.frozen(""));
    }
}
