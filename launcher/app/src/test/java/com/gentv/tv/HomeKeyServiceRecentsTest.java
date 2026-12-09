package com.gentv.tv;

import static android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class HomeKeyServiceRecentsTest {
    @Test public void requestsAndroidRecentsOnceWhenAvailable() {
        assertRequestsRecentsOnce(true);
    }

    @Test public void anUnavailableActionEndsTheGestureWithoutRetrying() {
        assertRequestsRecentsOnce(false);
    }

    @Test public void aSystemExceptionDoesNotEscapeTheGesture() {
        HomeKeyService.openGuardRecents(action -> {
            assertEquals(GLOBAL_ACTION_RECENTS, action);
            throw new SecurityException("Action denied");
        });
        HomeKeyService.openGuardRecents(action -> {
            throw new IllegalStateException("Service disconnected");
        });
    }

    private static void assertRequestsRecentsOnce(boolean available) {
        List<Integer> actions = new ArrayList<>();
        HomeKeyService.openGuardRecents(action -> {
            actions.add(action);
            return available;
        });
        assertEquals(Collections.singletonList(GLOBAL_ACTION_RECENTS), actions);
    }
}
