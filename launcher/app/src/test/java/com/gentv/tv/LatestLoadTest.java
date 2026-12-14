package com.gentv.tv;

import org.junit.Test;
import static org.junit.Assert.*;

public class LatestLoadTest {
    @Test public void lateOldScanCannotReplaceTheNewerAppList() {
        LatestLoad loads = new LatestLoad();
        int beforeInstall = loads.begin();
        int afterInstall = loads.begin();
        assertTrue(loads.current(afterInstall));
        assertFalse(loads.current(beforeInstall));
    }

    @Test public void destroyedPageRejectsBothInFlightAndLateRequests() {
        LatestLoad loads = new LatestLoad();
        int running = loads.begin();
        loads.close();
        assertFalse(loads.current(running));
        assertFalse(loads.current(loads.begin()));
    }

    @Test public void memoryTrimInvalidatesTheOldArtworkScan() {
        LatestLoad loads = new LatestLoad();
        int running = loads.begin();
        loads.begin();
        assertFalse(loads.current(running));
        int afterResume = loads.begin();
        assertTrue(loads.current(afterResume));
    }
}
