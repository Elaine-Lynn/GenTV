package com.gentv.tv;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class HomeGuardConflictTest {
    @Test public void removesOnlyTheChosenServiceAndPreservesAllOthers() {
        String enabled = "app.orchard.tv/.guard.HomeGuardService:com.gentv.tv/.HomeKeyService:"
                + "com.reader/.TalkBack:app.orchard.tv/.OtherService";
        assertEquals("com.gentv.tv/.HomeKeyService:com.reader/.TalkBack:app.orchard.tv/.OtherService",
                HomeGuardConflict.withoutService(enabled,
                        "app.orchard.tv/app.orchard.tv.guard.HomeGuardService"));
        assertFalse(HomeGuardConflict.containsService(
                HomeGuardConflict.withoutService(enabled, "app.orchard.tv/.guard.HomeGuardService"),
                "app.orchard.tv/.guard.HomeGuardService"));
    }

    @Test public void matchesFullAndShortComponentNamesWithoutMatchingAnotherPackage() {
        String enabled = "app.orchard.tv/.guard.HomeGuardService:app.orchard.tv.copy/.guard.HomeGuardService";
        assertTrue(HomeGuardConflict.containsService(enabled, "app.orchard.tv/app.orchard.tv.guard.HomeGuardService"));
        assertEquals("app.orchard.tv.copy/.guard.HomeGuardService",
                HomeGuardConflict.withoutService(enabled, "app.orchard.tv/.guard.HomeGuardService"));
        assertEquals("", HomeGuardConflict.withoutService("null", "app.orchard.tv/.guard.HomeGuardService"));
    }
}
