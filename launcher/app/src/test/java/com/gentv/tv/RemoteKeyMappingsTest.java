package com.gentv.tv;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public class RemoteKeyMappingsTest {
    @Test public void profileIsolatedAndMalformedEntriesIgnored() {
        String stored = "{\"model\":\"TCL C655\",\"entries\":["
                + "{\"key\":0,\"scan\":491,\"package\":\"com.example.tv\"},"
                + "{\"key\":203,\"scan\":0,\"package\":\"com.example.video\"},"
                + "{\"key\":1,\"scan\":0,\"package\":\"com.bad;command\"}]}";
        List<RemoteKeyMappings.Entry> entries = RemoteKeyMappings.parse(stored, "TCL C655");
        assertEquals(2, entries.size());
        assertEquals("scan:491:com.example.tv", entries.get(0).route());
        assertEquals("203:com.example.video", entries.get(1).route());
        assertTrue(RemoteKeyMappings.parse(stored, "Other model").isEmpty());
    }

    @Test public void rejectsInvalidButtonsAndTargets() {
        assertFalse(RemoteKeyMappings.valid(0, 0, "com.example.tv"));
        assertFalse(RemoteKeyMappings.valid(203, 0, "com.example;stop"));
        assertFalse(RemoteKeyMappings.valid(203, 0, "onlyone"));
        assertFalse(RemoteKeyMappings.valid(0, 1000000, "com.example.tv"));
        assertTrue(RemoteKeyMappings.valid(0, 491, "com.example.tv"));
    }
}
