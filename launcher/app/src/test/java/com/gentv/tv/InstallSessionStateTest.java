package com.gentv.tv;

import org.junit.Test;
import static org.junit.Assert.*;

public class InstallSessionStateTest {
    @Test public void missingCallbackFallsBackOnlyOnceAndRejectsItsLateResult() {
        InstallSessionState state = new InstallSessionState();
        assertTrue(state.committed(41));
        assertTrue(state.waiting());
        assertTrue(state.fallback());
        assertFalse(state.fallback());
        assertFalse(state.result(41, false));
    }
    @Test public void pendingConfirmationStillWaitsUntilThePageActuallyLeaves() {
        InstallSessionState state = new InstallSessionState();
        state.committed(42);
        assertTrue(state.result(42, true));
        assertTrue(state.waiting());
        assertTrue(state.fallback());
    }
    @Test public void userConfirmationHasNoDeadlineAndCancelDoesNotReopenInstaller() {
        InstallSessionState state = new InstallSessionState();
        state.committed(43);
        state.result(43, true);
        state.pause();
        assertFalse(state.waiting());
        assertFalse(state.fallback());
        assertTrue(state.returnedFromConfirmation());
        state.resume();
        assertFalse(state.waiting());
        assertTrue(state.result(43, false));
        assertFalse(state.fallback());
    }
    @Test public void returningFromAnUnrelatedPageRearmsAnUnansweredSession() {
        InstallSessionState state = new InstallSessionState();
        state.committed(44);
        state.pause();
        assertFalse(state.waiting());
        state.resume();
        assertTrue(state.waiting());
    }
    @Test public void successFailureAndForeignSessionsCannotTriggerAnotherInstall() {
        InstallSessionState state = new InstallSessionState();
        assertFalse(state.result(40, true));
        state.committed(45);
        assertFalse(state.result(44, false));
        assertTrue(state.waiting());
        assertTrue(state.result(45, false));
        assertFalse(state.fallback());
        assertFalse(state.waiting());
    }
    @Test public void confirmationReturningWithoutResultCanCloseWithoutAbandoningOrRetrying() {
        InstallSessionState state = new InstallSessionState();
        state.committed(47);
        state.result(47, true);
        state.pause();
        assertTrue(state.returnedFromConfirmation());
        assertFalse(state.close());
        assertFalse(state.fallback());
        assertFalse(state.result(47, false));
    }

    @Test public void cancelledPageCannotBeRearmedByALateCommit() {
        InstallSessionState state = new InstallSessionState();
        assertTrue(state.close());
        assertFalse(state.committed(46));
        assertFalse(state.fallback());
        assertFalse(state.result(46, true));
    }
}
