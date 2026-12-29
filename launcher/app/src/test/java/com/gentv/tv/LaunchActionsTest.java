package com.gentv.tv;

import org.junit.Test;
import java.util.Collections;

import static org.junit.Assert.*;

public class LaunchActionsTest {
    @Test public void configuredActionOverridesDefaultOnlyForItsPackage() {
        Object normal = new Object(), featured = new Object();
        Object result = LaunchActions.select("store", Collections.singletonMap("store", "FEATURED_LAUNCH"), normal,
                (pkg, action) -> {
                    assertEquals("store", pkg);
                    assertEquals("FEATURED_LAUNCH", action);
                    return featured;
                });
        assertSame(featured, result);
    }

    @Test public void unresolvedActionRetainsNormalEntry() {
        Object normal = new Object();
        assertSame(normal, LaunchActions.select("store", Collections.singletonMap("store", "MISSING"), normal,
                (pkg, action) -> null));
    }

    @Test public void unconfiguredPackageDoesNotTryOtherAppsAction() {
        Object normal = new Object();
        assertSame(normal, LaunchActions.select("other", Collections.singletonMap("store", "FEATURED_LAUNCH"), normal,
                (pkg, action) -> { throw new AssertionError("No action configured for this package"); }));
    }

    @Test public void emptyConfigurationRetainsNormalEntryWithoutResolving() {
        Object normal = new Object();
        assertSame(normal, LaunchActions.select("store", Collections.emptyMap(), normal,
                (pkg, action) -> { throw new AssertionError("Unnecessary resolution"); }));
    }
}
