package com.gentv.tv;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class HomeSetupFlowTest {
    private static class Tv implements HomeSetupFlow.Platform {
        boolean home;
        final EnumSet<HomeSetupFlow.Route> available = EnumSet.noneOf(HomeSetupFlow.Route.class);
        final List<HomeSetupFlow.Route> attempts = new ArrayList<>();
        public boolean isDefaultHome() { return home; }
        public boolean open(HomeSetupFlow.Route route) { attempts.add(route); return available.contains(route); }
    }

    @Test public void alreadyDefaultDoesNotOpenAnotherScreen() {
        Tv tv = new Tv(); tv.home = true;
        assertEquals(HomeSetupFlow.Result.DEFAULT, new HomeSetupFlow(tv, 0).advance());
        assertTrue(tv.attempts.isEmpty());
    }

    @Test public void oldTvSkipsUnavailableRoleAndOpensHomeSettings() {
        Tv tv = new Tv(); tv.available.add(HomeSetupFlow.Route.HOME_SETTINGS);
        HomeSetupFlow flow = new HomeSetupFlow(tv, 0);
        assertEquals(HomeSetupFlow.Result.OPENED, flow.advance());
        assertEquals(2, tv.attempts.size());
        assertFalse(flow.verified());
    }

    @Test public void successfulLaunchOrCancelledChoiceIsNotReportedAsDefault() {
        Tv tv = new Tv(); tv.available.add(HomeSetupFlow.Route.ROLE);
        HomeSetupFlow flow = new HomeSetupFlow(tv, 0);
        assertEquals(HomeSetupFlow.Result.OPENED, flow.advance());
        assertFalse(flow.verified());
        tv.home = true;
        assertTrue(flow.verified());
        tv.home = false;
        assertFalse(flow.verified());
    }

    @Test public void retryUsesNextRouteWithoutReopeningRoleRequest() {
        Tv tv = new Tv(); tv.available.addAll(EnumSet.allOf(HomeSetupFlow.Route.class));
        HomeSetupFlow flow = new HomeSetupFlow(tv, 0);
        flow.advance();
        assertFalse(flow.verified());
        assertEquals(1, tv.attempts.size());
        flow.advance();
        assertEquals(HomeSetupFlow.Route.HOME_SETTINGS, tv.attempts.get(1));
    }

    @Test public void recreatedControllerContinuesAfterAlreadyTriedRoutes() {
        Tv tv = new Tv(); tv.available.add(HomeSetupFlow.Route.ANDROID_PICKER);
        HomeSetupFlow before = new HomeSetupFlow(tv, 0); before.advance();
        HomeSetupFlow after = new HomeSetupFlow(tv, before.nextRoute());
        tv.available.add(HomeSetupFlow.Route.HUAWEI_PICKER);
        assertEquals(HomeSetupFlow.Result.OPENED, after.advance());
        assertEquals(HomeSetupFlow.Route.HUAWEI_PICKER, tv.attempts.get(tv.attempts.size() - 1));
    }

    @Test public void missingOrProtectedPickersExhaustOnceWithoutLooping() {
        Tv tv = new Tv(); HomeSetupFlow flow = new HomeSetupFlow(tv, 0);
        assertEquals(HomeSetupFlow.Result.UNAVAILABLE, flow.advance());
        assertEquals(4, tv.attempts.size());
        assertEquals(HomeSetupFlow.Result.UNAVAILABLE, flow.advance());
        assertEquals(4, tv.attempts.size());
    }

    @Test public void pendingHomeConfirmationWindowRespectsBounds() {
        assertFalse(HomeSettingsActivity.withinPendingWindow(0, 1000));
        assertTrue(HomeSettingsActivity.withinPendingWindow(1000, 1000));
        assertTrue(HomeSettingsActivity.withinPendingWindow(1000, 121_000));
        assertFalse(HomeSettingsActivity.withinPendingWindow(1000, 121_001));
        assertFalse(HomeSettingsActivity.withinPendingWindow(5000, 4999));
    }

    @Test public void pendingHomeAttemptIsConsumedExactlyOnce() {
        HomeSettingsActivity.Pending pending = new HomeSettingsActivity.Pending();
        int[] resolverCalls = {0};

        // Ordinary resumes without an active setup attempt must not touch PackageManager.
        assertFalse(pending.confirmFromHome(1_000, () -> { resolverCalls[0]++; return true; }));
        assertEquals(0, resolverCalls[0]);

        long first = pending.start(1_000);
        assertTrue(pending.consume(first));
        assertFalse(pending.consume(first));
        assertFalse(pending.confirmFromHome(2_000, () -> { resolverCalls[0]++; return true; }));
        assertEquals(0, resolverCalls[0]);

        long second = pending.start(10_000);
        assertFalse(pending.confirmFromHome(11_000, () -> { resolverCalls[0]++; return false; }));
        assertEquals(1, resolverCalls[0]);
        assertTrue(pending.confirmFromHome(12_000, () -> { resolverCalls[0]++; return true; }));
        assertEquals(2, resolverCalls[0]);
        assertFalse(pending.consume(second));
        assertFalse(pending.confirmFromHome(13_000, () -> { resolverCalls[0]++; return true; }));
        assertEquals(2, resolverCalls[0]);

        long third = pending.start(20_000);
        assertFalse(pending.confirmFromHome(200_000, () -> { resolverCalls[0]++; return true; }));
        assertEquals(2, resolverCalls[0]);
        assertFalse(pending.consume(third));

        long fourth = pending.start(300_000);
        long fifth = pending.start(301_000);
        assertFalse(pending.consume(fourth));
        pending.clear(fourth);
        assertTrue(pending.consume(fifth));
    }

    @Test public void pendingHomeRestoresOnlyAfterProcessRecreation() {
        HomeSettingsActivity.Pending freshProcess = new HomeSettingsActivity.Pending();
        freshProcess.restoreIfProcessRecreated(7, 50_000);
        assertTrue(freshProcess.consume(7));
        assertFalse(freshProcess.consume(7));

        // Same process already consumed the attempt; a configuration-change restore must not resurrect it.
        HomeSettingsActivity.Pending sameProcess = new HomeSettingsActivity.Pending();
        long attempt = sameProcess.start(50_000);
        assertTrue(sameProcess.confirmFromHome(51_000, () -> true));
        sameProcess.restoreIfProcessRecreated(attempt, 50_000);
        assertFalse(sameProcess.consume(attempt));
    }
}
