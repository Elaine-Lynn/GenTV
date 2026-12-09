package com.gentv.tv;

import org.junit.Test;
import static org.junit.Assert.*;

public class DesktopGuardSetupTest {
    @Test public void aSavedSwitchDoesNotMeanTheGuardIsRunning() {
        assertEquals(DesktopGuardState.Status.NEED_SERVICE,
                DesktopGuardState.status(true, false, false, false, true, true, true));
        assertEquals(DesktopGuardState.Status.OFF,
                DesktopGuardState.status(false, true, true, true, true, true, true));
    }
    @Test public void listenerApprovalAndConnectionAreDifferentStates() {
        assertEquals(DesktopGuardState.Status.NEED_RECOVERY,
                DesktopGuardState.status(true, true, true, true, true, false, false));
        assertEquals(DesktopGuardState.Status.CONNECTING,
                DesktopGuardState.status(true, true, true, true, true, true, false));
        assertEquals(DesktopGuardState.Status.READY,
                DesktopGuardState.status(true, true, true, true, true, true, true));
    }
    @Test public void aBoundGuardCanWorkWithoutAutomaticRecoveryPermission() {
        assertEquals(DesktopGuardState.Status.BASIC,
                DesktopGuardState.status(true, true, true, false, true, true, true));
        assertEquals(DesktopGuardState.Status.STARTING,
                DesktopGuardState.status(true, true, false, true, true, true, true));
    }
    @Test public void setupCanAdvanceThroughPermissionsWithoutAddingMainRows() {
        assertEquals(DesktopGuardState.Step.ACCESSIBILITY, DesktopGuardState.nextStep(true, false, false, true, false, false));
        assertEquals(DesktopGuardState.Step.REPAIR, DesktopGuardState.nextStep(true, true, false, true, false, false));
        assertEquals(DesktopGuardState.Step.NOTIFICATION, DesktopGuardState.nextStep(true, true, true, true, false, false));
        assertEquals(DesktopGuardState.Step.NONE, DesktopGuardState.nextStep(true, true, true, true, true, true));
        assertEquals(DesktopGuardState.Step.NONE, DesktopGuardState.nextStep(true, true, true, false, false, false));
    }
    @Test public void disabledGuardDoesNotRequestPermissions() {
        assertEquals(DesktopGuardState.Step.NONE, DesktopGuardState.nextStep(false, false, false, true, false, false));
        assertEquals(DesktopGuardState.Step.NONE, DesktopGuardState.nextStep(false, true, true, true, true, true));
    }
    @Test public void android42CanSetUpBasicGuardWithoutNotificationRecovery() {
        assertEquals(DesktopGuardState.Step.ACCESSIBILITY,
                DesktopGuardState.nextStep(true, false, false, false, false, false));
        assertEquals(DesktopGuardState.Status.BASIC,
                DesktopGuardState.status(true, true, true, false, false, false, false));
        assertEquals(DesktopGuardState.Step.NONE,
                DesktopGuardState.nextStep(true, true, false, false, false, false));
    }
    @Test public void securePermissionDoesNotMakeAnUnboundHomeServiceReady() {
        assertEquals(DesktopGuardState.Step.ACCESSIBILITY, DesktopGuardState.nextStep(true, false, true, true, true, true));
    }
    @Test public void anAuthorizedListenerNeedsRebindingRatherThanAnotherPermissionPage() {
        assertEquals(DesktopGuardState.Step.CONNECTION, DesktopGuardState.nextStep(true, true, true, true, true, false));
    }
    @Test public void closingGuardOnlyReleasesItsOwnUnsharedHelper() {
        assertTrue(DesktopGuardState.releaseService(true, false));
        assertFalse(DesktopGuardState.releaseService(false, false));
        assertFalse(DesktopGuardState.releaseService(true, true));
    }
}
