package com.gentv.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class UmengMetricsTest {
    private static final class FakeHooks implements UmengMetrics.Startup.Hooks {
        boolean available = true;
        boolean unlocked = true;
        boolean consented = true;
        boolean watchResult = true;
        boolean unlockDuringWatch;
        boolean preInitResult = true;
        boolean initResult = true;
        int watchCalls;
        int unwatchCalls;
        int preInitCalls;
        int initCalls;
        int onInitializedCalls;
        boolean readyDuringOnInitialized;
        Runnable unlockCallback;
        UmengMetrics.Startup startup;

        @Override public boolean available() { return available; }
        @Override public boolean unlocked() { return unlocked; }
        @Override public boolean consented() { return consented; }
        @Override public boolean watchUnlock(Runnable onUnlocked) {
            watchCalls++;
            if (!watchResult) return false;
            unlockCallback = onUnlocked;
            if (unlockDuringWatch) unlocked = true;
            return true;
        }
        @Override public void unwatchUnlock() {
            unwatchCalls++;
            unlockCallback = null;
        }
        @Override public boolean preInit() {
            preInitCalls++;
            return preInitResult;
        }
        @Override public boolean init() {
            initCalls++;
            return initResult;
        }
        @Override public void onInitialized() {
            onInitializedCalls++;
            readyDuringOnInitialized = startup != null && startup.ready();
        }
    }

    @Test public void waitsForUnlockBeforeTouchingUmengInDirectBoot() {
        UmengMetrics.Startup startup = new UmengMetrics.Startup();
        FakeHooks hooks = new FakeHooks();
        hooks.startup = startup;
        hooks.unlocked = false;

        startup.start(hooks);
        assertFalse(startup.ready());
        assertEquals(1, hooks.watchCalls);
        assertEquals(0, hooks.preInitCalls);
        assertEquals(0, hooks.initCalls);
        assertNotNull(hooks.unlockCallback);

        // Repeated calls while still locked do not register a second receiver or initialize Umeng.
        startup.start(hooks);
        assertEquals(1, hooks.watchCalls);
        assertEquals(0, hooks.preInitCalls);

        // User unlocks and ACTION_USER_UNLOCKED fires.
        hooks.unlocked = true;
        hooks.unlockCallback.run();
        assertTrue(startup.ready());
        assertEquals(1, hooks.unwatchCalls);
        assertEquals(1, hooks.preInitCalls);
        assertEquals(1, hooks.initCalls);
        assertEquals(1, hooks.onInitializedCalls);
        assertTrue(hooks.readyDuringOnInitialized);

        // Subsequent resumes are idempotent.
        startup.start(hooks);
        assertEquals(1, hooks.preInitCalls);
        assertEquals(1, hooks.initCalls);
    }

    @Test public void handlesUnlockRacingBetweenCheckAndReceiverRegistration() {
        UmengMetrics.Startup startup = new UmengMetrics.Startup();
        FakeHooks hooks = new FakeHooks();
        hooks.startup = startup;
        hooks.unlocked = false;
        hooks.unlockDuringWatch = true;

        startup.start(hooks);
        assertTrue(startup.ready());
        assertEquals(1, hooks.watchCalls);
        assertEquals(1, hooks.unwatchCalls);
        assertEquals(1, hooks.preInitCalls);
        assertEquals(1, hooks.initCalls);
        assertTrue(hooks.readyDuringOnInitialized);
    }

    @Test public void initializesOnActivityResumeWhenReceiverRegistrationFailed() {
        UmengMetrics.Startup startup = new UmengMetrics.Startup();
        FakeHooks hooks = new FakeHooks();
        hooks.startup = startup;
        hooks.unlocked = false;
        hooks.watchResult = false;

        startup.start(hooks);
        assertFalse(startup.ready());
        assertEquals(1, hooks.watchCalls);
        assertEquals(0, hooks.unwatchCalls);
        assertEquals(0, hooks.preInitCalls);

        hooks.unlocked = true;
        startup.start(hooks);
        assertTrue(startup.ready());
        assertEquals(0, hooks.unwatchCalls);
        assertEquals(1, hooks.preInitCalls);
        assertEquals(1, hooks.initCalls);
    }

    @Test public void retriesAfterPreInitFailureAndSkipsWhenUnavailable() {
        UmengMetrics.Startup unavailable = new UmengMetrics.Startup();
        FakeHooks off = new FakeHooks();
        off.available = false;
        off.unlocked = false;
        unavailable.start(off);
        assertEquals(0, off.watchCalls);
        assertEquals(0, off.preInitCalls);

        UmengMetrics.Startup startup = new UmengMetrics.Startup();
        FakeHooks hooks = new FakeHooks();
        hooks.startup = startup;
        hooks.preInitResult = false;
        startup.start(hooks);
        assertFalse(startup.ready());
        assertEquals(1, hooks.preInitCalls);
        assertEquals(0, hooks.initCalls);

        hooks.preInitResult = true;
        startup.start(hooks);
        assertTrue(startup.ready());
        assertEquals(2, hooks.preInitCalls);
        assertEquals(1, hooks.initCalls);
        assertEquals(1, hooks.onInitializedCalls);
    }
}
